"""Coverage inventory loading and load-time validation."""

from __future__ import annotations

from dataclasses import dataclass, field
import json
from pathlib import Path
from typing import Any

from . import INVENTORY_VERSION
from .models import (
    AREA_FILES, AREAS, CoverageInventoryItem, FIXTURE_ENDPOINTS, Selector,
    walk_steps,
)

DEFAULT_INVENTORY_DIR = Path(__file__).resolve().parent / "inventory"


class InventoryValidationError(ValueError):
    def __init__(self, errors: list[str]):
        self.errors = list(errors)
        super().__init__("\n".join(self.errors))


@dataclass
class SurfaceEntry:
    surface_id: str
    area: str
    parent: str | None
    control_or_destination: str
    expected_item_ids: list[str]


@dataclass
class SurfaceManifest:
    inventory_version: str
    surfaces: list[SurfaceEntry] = field(default_factory=list)
    incidental_selectors: list[Selector] = field(default_factory=list)


@dataclass
class Inventory:
    inventory_version: str
    items: list[CoverageInventoryItem]
    surface_manifest: SurfaceManifest | None
    errors: list[str] = field(default_factory=list)

    @property
    def valid(self) -> bool:
        return not self.errors

    def by_id(self) -> dict[str, CoverageInventoryItem]:
        return {item.id: item for item in self.items}

    def item_ids(self) -> list[str]:
        return [item.id for item in self.items]

    def items_for_areas(self, areas: list[str] | None) -> list[CoverageInventoryItem]:
        if not areas:
            return list(self.items)
        wanted = set(areas)
        return [item for item in self.items if item.area in wanted]

    def incidental_signatures(self) -> set[str]:
        if not self.surface_manifest:
            return set()
        return {sel.signature() for sel in self.surface_manifest.incidental_selectors}


def _load_json(path: Path, errors: list[str]) -> Any:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:
        errors.append(f"{path.name}: JSON parse error: {exc}")
        return None


def _validate_surface_manifest(data: Any, item_ids: set[str], errors: list[str], source: str) -> SurfaceManifest | None:
    if not isinstance(data, dict):
        errors.append(f"{source}: expected object")
        return None
    allowed_root = {"inventory_version", "surfaces", "incidental_selectors"}
    for key in sorted(set(data) - allowed_root):
        errors.append(f"{source}: unknown field '{key}'")
    version = data.get("inventory_version")
    if version != INVENTORY_VERSION:
        errors.append(f"{source}: inventory_version {version!r} != {INVENTORY_VERSION!r}")
    surfaces_raw = data.get("surfaces")
    if not isinstance(surfaces_raw, list) or not surfaces_raw:
        errors.append(f"{source}: surfaces must be a non-empty array")
        surfaces_raw = []
    entries: list[SurfaceEntry] = []
    seen_ids: set[str] = set()
    mapped_items: set[str] = set()
    allowed_entry = {"surface_id", "area", "parent", "control_or_destination", "expected_item_ids"}
    for idx, raw in enumerate(surfaces_raw):
        ctx = f"{source}.surfaces[{idx}]"
        if not isinstance(raw, dict):
            errors.append(f"{ctx}: expected object")
            continue
        for key in sorted(set(raw) - allowed_entry):
            errors.append(f"{ctx}: unknown field '{key}'")
        sid = raw.get("surface_id")
        if not isinstance(sid, str) or not sid.strip():
            errors.append(f"{ctx}: surface_id must be a non-empty string")
            continue
        if sid in seen_ids:
            errors.append(f"{ctx}: duplicate surface_id '{sid}'")
            continue
        seen_ids.add(sid)
        area = raw.get("area")
        if area not in AREAS:
            errors.append(f"{ctx}: invalid area {area!r}")
        parent = raw.get("parent")
        if parent is not None and (not isinstance(parent, str) or not parent.strip()):
            errors.append(f"{ctx}: parent must be a non-empty string or null")
            parent = None
        desc = raw.get("control_or_destination")
        if not isinstance(desc, str) or not desc.strip():
            errors.append(f"{ctx}: control_or_destination must be non-empty")
        expected = raw.get("expected_item_ids")
        if not isinstance(expected, list) or not expected:
            errors.append(f"{ctx}: expected_item_ids must map to at least one item ID")
            expected = []
        clean_ids: list[str] = []
        for item_id in expected:
            if item_id not in item_ids:
                errors.append(f"{ctx}: expected item ID '{item_id}' does not exist")
            else:
                clean_ids.append(item_id)
                mapped_items.add(item_id)
        entries.append(SurfaceEntry(
            surface_id=sid,
            area=str(area),
            parent=parent if isinstance(parent, str) else None,
            control_or_destination=str(desc or ""),
            expected_item_ids=clean_ids,
        ))
    # parent existence and cycles
    by_surface = {e.surface_id: e for e in entries}
    for entry in entries:
        if entry.parent and entry.parent not in by_surface:
            errors.append(f"{source}: surface '{entry.surface_id}' parent '{entry.parent}' does not exist")
    for entry in entries:
        seen_chain: set[str] = set()
        current: SurfaceEntry | None = entry
        while current is not None and current.parent:
            if current.surface_id in seen_chain:
                errors.append(f"{source}: cycle in parent refs at '{entry.surface_id}'")
                break
            seen_chain.add(current.surface_id)
            current = by_surface.get(current.parent)
    for item_id in sorted(item_ids - mapped_items):
        errors.append(f"{source}: orphan inventory item '{item_id}' is not mapped to any surface")
    incidental: list[Selector] = []
    raw_incidental = data.get("incidental_selectors", [])
    if raw_incidental is not None:
        if not isinstance(raw_incidental, list):
            errors.append(f"{source}.incidental_selectors: must be array")
        else:
            for idx, raw_sel in enumerate(raw_incidental):
                ctx = f"{source}.incidental_selectors[{idx}]"
                try:
                    incidental.append(Selector.from_dict(raw_sel, ctx))
                except ValueError as exc:
                    errors.append(str(exc))
    return SurfaceManifest(
        inventory_version=str(version or ""),
        surfaces=entries,
        incidental_selectors=incidental,
    )


def load_inventory(inventory_dir: str | Path | None = None) -> Inventory:
    root = Path(inventory_dir) if inventory_dir else DEFAULT_INVENTORY_DIR
    errors: list[str] = []
    items: list[CoverageInventoryItem] = []
    if not root.is_dir():
        return Inventory(INVENTORY_VERSION, [], None, [f"inventory directory not found: {root}"])
    present_files = {p.name for p in root.glob("*.json")}
    for required in list(AREA_FILES) + ["surface_manifest.json"]:
        if required not in present_files:
            errors.append(f"missing required inventory file '{required}'")
    for name in sorted(present_files):
        if name != "surface_manifest.json" and name not in AREA_FILES:
            errors.append(f"unexpected inventory file '{name}'")

    seen_ids: set[str] = set()
    for filename, allowed_areas in AREA_FILES.items():
        path = root / filename
        if not path.exists():
            continue
        data = _load_json(path, errors)
        if data is None:
            continue
        if not isinstance(data, dict):
            errors.append(f"{filename}: expected object")
            continue
        allowed_root = {"inventory_version", "area", "items"}
        for key in sorted(set(data) - allowed_root):
            errors.append(f"{filename}: unknown field '{key}'")
        version = data.get("inventory_version")
        if version != INVENTORY_VERSION:
            errors.append(f"{filename}: inventory_version {version!r} != {INVENTORY_VERSION!r}")
        declared_area = data.get("area")
        if isinstance(declared_area, str):
            declared_areas = [declared_area]
        elif isinstance(declared_area, list):
            declared_areas = declared_area
        else:
            errors.append(f"{filename}: missing/invalid area header")
            declared_areas = []
        for area in declared_areas:
            if area not in allowed_areas:
                errors.append(f"{filename}: area '{area}' not valid for this file")
        raw_items = data.get("items")
        if not isinstance(raw_items, list) or not raw_items:
            errors.append(f"{filename}: items must be a non-empty array")
            continue
        for idx, raw in enumerate(raw_items):
            ctx = f"{filename}.items[{idx}]"
            if isinstance(raw, dict) and raw.get("id"):
                ctx = f"{filename}:{raw['id']}"
            try:
                item = CoverageInventoryItem.from_dict(raw, ctx)
            except ValueError as exc:
                errors.append(str(exc))
                continue
            if item.area not in allowed_areas:
                errors.append(f"{ctx}: area '{item.area}' not allowed in {filename}")
            if item.area not in declared_areas:
                errors.append(f"{ctx}: area '{item.area}' missing from file header area list")
            if item.inventory_version != (version or ""):
                errors.append(f"{ctx}: item inventory_version mismatch")
            if item.id in seen_ids:
                errors.append(f"{ctx}: duplicate item ID '{item.id}'")
            seen_ids.add(item.id)
            for step in walk_steps(item.cleanup_steps):
                try:
                    item._validate_step_coordinates(step, item.id)
                except ValueError as exc:
                    errors.append(str(exc))
            items.append(item)

    manifest = None
    manifest_path = root / "surface_manifest.json"
    if manifest_path.exists():
        raw_manifest = _load_json(manifest_path, errors)
        if raw_manifest is not None:
            manifest = _validate_surface_manifest(raw_manifest, seen_ids, errors, "surface_manifest.json")

    return Inventory(
        inventory_version=INVENTORY_VERSION,
        items=items,
        surface_manifest=manifest,
        errors=errors,
    )


def require_valid_inventory(inventory_dir: str | Path | None = None) -> Inventory:
    inv = load_inventory(inventory_dir)
    if not inv.valid:
        raise InventoryValidationError(inv.errors)
    return inv


def validate_fixture_reference(path_prefix: str) -> bool:
    return any(path_prefix.startswith(ep) for ep in FIXTURE_ENDPOINTS)
