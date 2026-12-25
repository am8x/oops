"""Android `layout --flat --full` JSON parsing, selectors, predicates, geometry."""

from __future__ import annotations

from dataclasses import dataclass, field
import io
import json
import re
import unicodedata
from typing import Any

from .models import Selector, StatePredicate


_BOUNDS_RE = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def normalize_text(value: Any) -> str:
    if value is None:
        return ""
    return unicodedata.normalize("NFKC", str(value)).strip()


def parse_bounds(value: Any) -> tuple[int, int, int, int] | None:
    if value is None:
        return None
    if isinstance(value, (list, tuple)) and len(value) == 4:
        return tuple(int(v) for v in value)  # type: ignore[return-value]
    if isinstance(value, str):
        m = _BOUNDS_RE.search(value)
        if m:
            return tuple(int(v) for v in m.groups())  # type: ignore[return-value]
    return None


def parse_point(value: Any) -> tuple[int, int] | None:
    if value is None:
        return None
    if isinstance(value, (list, tuple)) and len(value) == 2:
        return int(value[0]), int(value[1])
    if isinstance(value, str):
        m = re.search(r"\[(-?\d+),(-?\d+)\]", value)
        if m:
            return int(m.group(1)), int(m.group(2))
    return None


def rect_contains(rect: tuple[int, int, int, int], point: tuple[int, int]) -> bool:
    x1, y1, x2, y2 = rect
    x, y = point
    return x1 <= x <= x2 and y1 <= y <= y2


def rects_overlap(a: tuple[int, int, int, int], b: tuple[int, int, int, int]) -> bool:
    return min(a[2], b[2]) > max(a[0], b[0]) and min(a[3], b[3]) > max(a[1], b[1])


def rect_center(rect: tuple[int, int, int, int]) -> tuple[int, int]:
    return (rect[0] + rect[2]) // 2, (rect[1] + rect[3]) // 2


@dataclass
class LayoutWindow:
    package: str
    title: str
    window_type: str
    layer: int
    bounds: tuple[int, int, int, int]
    active: bool = False
    focused: bool = False
    nodes: list["LayoutNode"] = field(default_factory=list)

    @property
    def is_ime(self) -> bool:
        text = f"{self.package} {self.window_type} {self.title}".lower()
        return ("inputmethod" in text or "input_method" in text or "keyboard" in text
                or "ime" in self.window_type.lower())


@dataclass
class LayoutNode:
    window_package: str
    cls: str = ""
    resource_id: str = ""
    text: str = ""
    content_desc: str = ""
    bounds: tuple[int, int, int, int] | None = None
    center: tuple[int, int] | None = None
    clickable: bool = False
    long_clickable: bool = False
    checkable: bool = False
    scrollable: bool = False
    focusable: bool = False
    editable: bool = False
    checked: bool = False
    selected: bool = False
    enabled: bool = True
    focused: bool = False
    expanded: bool | None = None
    hidden: bool = False
    off_screen: bool = False

    def signature(self) -> tuple[Any, ...]:
        return (
            self.window_package, self.cls, self.resource_id, self.text,
            self.content_desc, self.bounds, self.clickable, self.long_clickable,
            self.checkable, self.scrollable, self.focusable, self.checked,
            self.selected, self.enabled, self.focused, self.hidden, self.off_screen,
        )

    def to_interactive_dict(self) -> dict[str, Any]:
        return {
            "text": self.text,
            "desc": self.content_desc,
            "resource_id": self.resource_id,
            "class": self.cls,
            "bounds": list(self.bounds) if self.bounds else None,
            "center": list(self.center) if self.center else None,
            "clickable": self.clickable,
            "long_clickable": self.long_clickable,
            "checkable": self.checkable,
            "scrollable": self.scrollable,
            "focusable": self.focusable,
            "selected": self.selected,
            "checked": self.checked,
            "enabled": self.enabled,
        }

    @property
    def accessible_name(self) -> str:
        return normalize_text(self.text) or normalize_text(self.content_desc)


def _parse_node(raw: dict[str, Any], window_package: str) -> LayoutNode:
    interactions = {str(i).upper() for i in (raw.get("interactions") or [])}
    state = {str(i).upper() for i in (raw.get("state") or [])}
    bounds = parse_bounds(raw.get("bounds"))
    center = parse_point(raw.get("center"))
    if center is None and bounds is not None:
        center = rect_center(bounds)
    cls = str(raw.get("class") or raw.get("className") or "")
    resource_id = str(raw.get("resource-id") or raw.get("resourceId") or "")
    raw_checked = raw.get("checked")
    if raw_checked is None:
        raw_checked = "CHECKED" in state or "CHECKED" in interactions
    raw_selected = raw.get("selected")
    if raw_selected is None:
        raw_selected = "SELECTED" in state or "SELECTED" in interactions
    raw_focused = raw.get("focused")
    if raw_focused is None:
        raw_focused = "FOCUSED" in state or "FOCUSED" in interactions
    raw_enabled = raw.get("enabled")
    if raw_enabled is None:
        raw_enabled = not bool(raw.get("disabled", False))
    hidden = bool(raw.get("hidden", False))
    off_screen = bool(raw.get("off-screen", raw.get("offscreen", False)))
    if bounds is None and (hidden or off_screen):
        pass
    return LayoutNode(
        window_package=window_package,
        cls=cls,
        resource_id=resource_id,
        text=normalize_text(raw.get("text")),
        content_desc=normalize_text(raw.get("content-desc") or raw.get("contentDescription")),
        bounds=bounds,
        center=center,
        clickable=bool(raw.get("clickable", False)) or "CLICKABLE" in interactions,
        long_clickable=bool(raw.get("long-clickable", False)) or "LONG_CLICKABLE" in interactions,
        checkable=bool(raw.get("checkable", False)) or "CHECKABLE" in interactions,
        scrollable=bool(raw.get("scrollable", False)) or "SCROLLABLE" in interactions,
        focusable=bool(raw.get("focusable", False)) or "FOCUSABLE" in interactions,
        editable=bool(raw.get("editable", False)) or "EDITABLE" in interactions or "EditText" in cls,
        checked=bool(raw_checked),
        selected=bool(raw_selected),
        enabled=bool(raw_enabled),
        focused=bool(raw_focused),
        expanded=raw.get("expanded"),
        hidden=hidden,
        off_screen=off_screen,
    )


def _flatten_content(raw: dict[str, Any], window_package: str) -> list[LayoutNode]:
    nodes: list[LayoutNode] = []
    raw_nodes = raw.get("content")
    if raw_nodes is None:
        raw_nodes = raw.get("nodes") or raw.get("children") or []
    if not isinstance(raw_nodes, list):
        return nodes

    def walk(entries: list[Any]) -> None:
        for entry in entries:
            if not isinstance(entry, dict):
                continue
            nodes.append(_parse_node(entry, window_package))
            for child_key in ("content", "children", "nodes"):
                children = entry.get(child_key)
                if isinstance(children, list):
                    walk(children)

    walk(raw_nodes)
    return nodes


def parse_layout(raw: Any) -> "LayoutSnapshot":
    if isinstance(raw, str):
        if not raw.strip():
            raise ValueError("empty layout JSON")
        raw = json.loads(raw)
    if isinstance(raw, dict):
        if "windows" in raw and isinstance(raw["windows"], list):
            entries = raw["windows"]
        elif "content" in raw or "package" in raw:
            entries = [raw]
        else:
            entries = list(raw.values()) if all(isinstance(v, dict) for v in raw.values()) else [raw]
    elif isinstance(raw, list):
        entries = raw
    else:
        raise ValueError("layout JSON must be object or array")

    windows: list[LayoutWindow] = []
    for idx, entry in enumerate(entries):
        if not isinstance(entry, dict):
            continue
        package = str(entry.get("package") or entry.get("appPackage") or "")
        bounds = parse_bounds(entry.get("bounds")) or (0, 0, 0, 0)
        title = str(entry.get("window-title") or entry.get("title") or "")
        window_type = str(entry.get("type") or "")
        layer = int(entry.get("layer") or 0)
        nodes = _flatten_content(entry, package)
        if not nodes and entry.get("class"):
            nodes = [_parse_node(entry, package)]
        windows.append(LayoutWindow(
            package=package,
            title=title,
            window_type=window_type,
            layer=layer,
            bounds=bounds,
            active=bool(entry.get("active", False)) or bool(entry.get("isActive", False)),
            focused=bool(entry.get("focused", False)) or bool(entry.get("isFocused", False)),
            nodes=nodes,
        ))
    return LayoutSnapshot(windows=windows)


@dataclass
class LayoutSnapshot:
    windows: list[LayoutWindow] = field(default_factory=list)

    @property
    def nodes(self) -> list[LayoutNode]:
        return [n for w in self.windows for n in w.nodes]

    def active_window(self) -> LayoutWindow | None:
        for w in self.windows:
            if w.focused:
                return w
        for w in self.windows:
            if w.active:
                return w
        # highest layer application window
        apps = [w for w in self.windows if w.window_type.upper() in ("APPLICATION", "") and w.package]
        return apps[-1] if apps else (self.windows[-1] if self.windows else None)

    @property
    def focused_package(self) -> str:
        w = self.active_window()
        return w.package if w else ""

    @property
    def ime_windows(self) -> list[LayoutWindow]:
        return [w for w in self.windows if w.is_ime]

    @property
    def ime_visible(self) -> bool:
        return any(w.bounds[3] - w.bounds[1] > 80 for w in self.ime_windows)

    def ime_bounds(self) -> tuple[int, int, int, int] | None:
        rects = [w.bounds for w in self.ime_windows if w.bounds[3] > w.bounds[1]]
        if not rects:
            return None
        return (
            min(r[0] for r in rects),
            min(r[1] for r in rects),
            max(r[2] for r in rects),
            max(r[3] for r in rects),
        )

    def windows_for_package(self, package: str) -> list[LayoutWindow]:
        return [w for w in self.windows if w.package == package]

    def app_window_rect(self, target_package: str) -> tuple[int, int, int, int]:
        ws = self.windows_for_package(target_package)
        focused = [w for w in ws if w.focused or w.active]
        chosen = focused[0] if focused else (ws[0] if ws else None)
        return chosen.bounds if chosen else (0, 0, 0, 0)

    def overlay_rects(self, target_package: str) -> list[tuple[str, tuple[int, int, int, int]]]:
        overlays: list[tuple[str, tuple[int, int, int, int]]] = []
        ime = self.ime_bounds()
        if ime:
            overlays.append(("ime", ime))
        app_layers = [w.layer for w in self.windows_for_package(target_package)]
        max_app_layer = max(app_layers) if app_layers else 0
        for w in self.windows:
            if w.package == target_package or w.is_ime:
                continue
            if not w.package:
                continue
            if w.package == "com.android.systemui" and w.window_type.upper() == "SYSTEM" and w.layer <= max_app_layer:
                # status/navigation bars normally present; only count if above app layer
                continue
            if w.bounds[2] - w.bounds[0] <= 0 or w.bounds[3] - w.bounds[1] <= 0:
                continue
            overlays.append((w.package or w.window_type, w.bounds))
        return overlays

    @property
    def bottom_sheet_visible(self) -> bool:
        for node in self.nodes:
            lowered = (node.cls + " " + node.resource_id + " " + node.text).lower()
            if "bottomsheet" in lowered or "bottom_sheet" in lowered or "modal sheet" in lowered:
                if not node.hidden and not node.off_screen:
                    return True
        return False

    def app_fingerprint(self, target_package: str) -> tuple[Any, ...]:
        sig: list[Any] = []
        for w in self.windows_for_package(target_package):
            sig.append((w.package, w.title, w.window_type, w.bounds))
            for n in w.nodes:
                if n.hidden or n.off_screen:
                    continue
                sig.append(n.signature())
        return tuple(sig)

    def interactive_elements(self, target_package: str) -> list[dict[str, Any]]:
        out: list[dict[str, Any]] = []
        for w in self.windows_for_package(target_package):
            for n in w.nodes:
                if n.hidden or n.off_screen or n.bounds is None:
                    continue
                if n.clickable or n.long_clickable or n.checkable or n.focusable or n.selected:
                    out.append(n.to_interactive_dict())
        return out

    def all_text(self, target_package: str) -> list[str]:
        texts: list[str] = []
        for w in self.windows_for_package(target_package):
            for n in w.nodes:
                if n.hidden or n.off_screen:
                    continue
                if n.text:
                    texts.append(n.text)
                if n.content_desc:
                    texts.append(n.content_desc)
        return texts

    def to_window_state(self, extra_device: dict[str, Any] | None = None) -> dict[str, Any]:
        active = self.active_window()
        state: dict[str, Any] = {
            "focused_package": active.package if active else "",
            "focused_window": active.title if active else "",
            "focused_window_type": active.window_type if active else "",
            "active_packages": [w.package for w in self.windows if w.active],
            "window_count": len(self.windows),
            "ime_visible": self.ime_visible,
            "ime_bounds": list(self.ime_bounds()) if self.ime_bounds() else None,
            "bottom_sheet_visible": self.bottom_sheet_visible,
        }
        if extra_device:
            state.update(extra_device)
        return state


# ---------------------------------------------------------------------------
# Selector matching
# ---------------------------------------------------------------------------

@dataclass
class MatchResult:
    selector: Selector
    matches: list[LayoutNode] = field(default_factory=list)
    structural_matches: list[LayoutNode] = field(default_factory=list)
    reason: str = "ok"
    detail: str = ""

    @property
    def ok(self) -> bool:
        return self.reason == "ok"

    @property
    def node(self) -> LayoutNode | None:
        return self.matches[0] if self.matches else None


def _class_matches(node_cls: str, wanted: str) -> bool:
    return node_cls == wanted or node_cls.endswith("." + wanted) or node_cls.endswith(wanted) and len(wanted) > 3 and node_cls.endswith("." + wanted)


def _resource_matches(node_id: str, wanted: str) -> bool:
    if node_id == wanted:
        return True
    if "/" in wanted:
        return node_id == wanted or node_id.endswith("/" + wanted.split("/", 1)[1])
    if ":id/" in node_id:
        return node_id.split(":id/", 1)[1] == wanted or node_id.endswith(wanted)
    return False


def _structural_match(node: LayoutNode, sel: Selector, target_package: str, snapshot: LayoutSnapshot) -> bool:
    if sel.package == "target":
        if node.window_package != target_package:
            return False
    elif node.window_package != sel.package:
        return False
    if sel.text is not None and node.text != normalize_text(sel.text):
        return False
    if sel.text_contains is not None and normalize_text(sel.text_contains) not in node.text:
        return False
    if sel.text_regex is not None and not re.search(sel.text_regex, node.text):
        return False
    if sel.content_desc is not None and node.content_desc != normalize_text(sel.content_desc):
        return False
    if sel.content_desc_contains is not None and normalize_text(sel.content_desc_contains) not in node.content_desc:
        return False
    if sel.resource_id is not None and not _resource_matches(node.resource_id, sel.resource_id):
        return False
    if sel.cls is not None and not (node.cls == sel.cls or node.cls.endswith("." + sel.cls) or node.cls.endswith(sel.cls)):
        return False
    for attr in ("clickable", "long_clickable", "checkable", "scrollable", "focusable",
                 "checked", "selected", "focused"):
        wanted = getattr(sel, attr)
        if wanted is not None and getattr(node, attr) != wanted:
            return False
    if sel.bounds_constraint == "above_ime":
        ime = snapshot.ime_bounds()
        if ime and node.center and node.center[1] >= ime[1]:
            return False
    if sel.bounds_constraint in ("within_viewport", "within_bounds"):
        rect = snapshot.app_window_rect(target_package if sel.package == "target" else sel.package)
        if node.bounds is None or not (node.bounds[0] >= rect[0] and node.bounds[1] >= rect[1]
                                       and node.bounds[2] <= rect[2] and node.bounds[3] <= rect[3]):
            return False
    return True


def resolve_selector(snapshot: LayoutSnapshot, sel: Selector, target_package: str) -> MatchResult:
    result = MatchResult(selector=sel)
    package = target_package if sel.package == "target" else sel.package
    if sel.package != "target":
        pkg_windows = snapshot.windows_for_package(package)
        if not pkg_windows:
            result.reason = "foreign_package"
            result.detail = f"declared package '{package}' has no window"
            return result
    structural: list[LayoutNode] = []
    for w in snapshot.windows:
        if w.package != package:
            continue
        for node in w.nodes:
            if _structural_match(node, sel, target_package, snapshot):
                structural.append(node)
    result.structural_matches = structural
    if not structural:
        result.reason = "element_not_found"
        result.detail = f"no element matched selector {sel.to_dict()}"
        return result

    visible: list[LayoutNode] = []
    hidden_or_offscreen = False
    for node in structural:
        if node.hidden or node.off_screen or node.bounds is None:
            hidden_or_offscreen = True
            continue
        visible.append(node)

    if sel.enabled is None:
        enabled_nodes = [n for n in visible if n.enabled]
        disabled_nodes = [n for n in visible if not n.enabled]
    else:
        enabled_nodes = visible
        disabled_nodes = []
    if not enabled_nodes:
        if disabled_nodes:
            result.reason = "disabled" if sel.enabled is None else "state_mismatch"
            result.detail = "matching elements are disabled"
        elif hidden_or_offscreen:
            result.reason = "hidden"
            result.detail = "matching elements are hidden or off-screen"
        else:
            result.reason = "element_not_found"
            result.detail = "no visible matching element"
        return result

    unobstructed: list[LayoutNode] = []
    occluded_node: LayoutNode | None = None
    occluder = ""
    overlays = snapshot.overlay_rects(package)
    min_dp = 48
    for node in enabled_nodes:
        if node.bounds is None or node.center is None:
            continue
        hit = next(((name, rect) for name, rect in overlays if rect_contains(rect, node.center)), None)
        if hit is not None:
            occluded_node = node
            occluder = hit[0]
            continue
        if sel.bounds_constraint == "min_touch_target_dp":
            # density supplied via selector bounds check happens in predicate; keep geometry check simple
            pass
        unobstructed.append(node)
    if not unobstructed:
        if occluded_node is not None:
            result.reason = "covered_by_ime" if occluder == "ime" else "target_occluded"
            result.detail = f"target center covered by {occluder}"
        else:
            result.reason = "hidden"
            result.detail = "matching element has no usable bounds"
        return result

    if sel.match == "single":
        if len(unobstructed) > 1:
            result.matches = unobstructed
            result.reason = "multiple_matches"
            result.detail = f"{len(unobstructed)} elements matched selector"
            return result
        result.matches = unobstructed
        result.reason = "ok"
        return result
    if sel.match == "first":
        result.matches = [unobstructed[0]]
        result.reason = "ok"
        return result
    result.matches = unobstructed
    result.reason = "ok"
    return result


# ---------------------------------------------------------------------------
# Predicates
# ---------------------------------------------------------------------------

@dataclass
class PredicateResult:
    passed: bool
    reason: str
    detail: str
    kind: str

    def to_dict(self) -> dict[str, Any]:
        return {"kind": self.kind, "passed": self.passed, "reason": self.reason, "detail": self.detail}


def _parse_rgb(value: Any) -> tuple[int, int, int]:
    if isinstance(value, str):
        s = value.strip().lstrip("#")
        if len(s) == 6:
            return int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16)
    if isinstance(value, (list, tuple)) and len(value) == 3:
        return int(value[0]), int(value[1]), int(value[2])
    raise ValueError(f"invalid expected_rgb {value!r}")


def _rgb_from_tuple(value: tuple[int, ...]) -> tuple[int, int, int]:
    return int(value[0]), int(value[1]), int(value[2])


def _load_image(image: Any) -> Any:
    from PIL import Image  # local import keeps parser import light
    if image is None:
        return None
    if hasattr(image, "convert"):
        return image
    if isinstance(image, (bytes, bytearray)):
        return Image.open(io.BytesIO(bytes(image)))
    if isinstance(image, str):
        return Image.open(image)
    raise ValueError("unsupported screenshot object")


def _region(image: Any, region: list[int] | None) -> Any:
    if region:
        x1, y1, x2, y2 = region
        return image.crop((x1, y1, x2, y2))
    return image


def evaluate_predicate(pred: StatePredicate, ctx: dict[str, Any]) -> PredicateResult:
    snapshot: LayoutSnapshot = ctx["snapshot"]
    target_package: str = ctx.get("target_package", "")
    kind = pred.kind

    def fail(reason: str, detail: str) -> PredicateResult:
        return PredicateResult(False, reason, detail, kind)

    def ok(detail: str = "") -> PredicateResult:
        return PredicateResult(True, "ok", detail, kind)

    try:
        if kind == "element_visible":
            res = resolve_selector(snapshot, pred.selector, target_package)  # type: ignore[arg-type]
            return ok("element visible") if res.ok else fail(res.reason, res.detail)
        if kind == "element_absent":
            res = resolve_selector(snapshot, pred.selector, target_package)  # type: ignore[arg-type]
            if res.ok:
                return fail("element_present", f"unexpected element matched: {res.detail}")
            if res.reason in ("hidden",):
                return ok("element hidden/absent")
            return ok("element absent")
        if kind == "element_text":
            res = resolve_selector(snapshot, pred.selector, target_package)  # type: ignore[arg-type]
            if not res.ok:
                return fail(res.reason, res.detail)
            for node in res.matches:
                candidates = [normalize_text(node.text), normalize_text(node.content_desc)]
                if pred.expected is not None:
                    wanted = normalize_text(pred.expected)
                    if not any(c == wanted for c in candidates):
                        return fail("text_mismatch", f"expected {wanted!r}, observed {candidates!r}")
                if pred.regex is not None:
                    if not any(re.search(pred.regex, c) for c in candidates):
                        return fail("text_mismatch", f"regex {pred.regex!r} not matched in {candidates!r}")
            return ok("element text matches")
        if kind == "element_state":
            res = resolve_selector(snapshot, pred.selector, target_package)  # type: ignore[arg-type]
            if not res.ok:
                return fail(res.reason, res.detail)
            for node in res.matches:
                for attr in ("checked", "selected", "enabled", "expanded"):
                    wanted = getattr(pred, attr)
                    if wanted is None:
                        continue
                    observed = getattr(node, attr)
                    if observed != wanted:
                        return fail("state_mismatch", f"{attr}: expected {wanted}, observed {observed}")
            return ok("element state matches")
        if kind == "screen_contains":
            all_text = snapshot.all_text(target_package)
            joined = "\n".join(all_text)
            for text in pred.texts or []:
                wanted = normalize_text(text)
                if wanted not in joined:
                    return fail("text_missing", f"screen missing expected text {wanted!r}")
            if pred.min_count is not None:
                total = sum(joined.count(normalize_text(t)) for t in (pred.texts or []))
                if total < pred.min_count:
                    return fail("count_mismatch", f"expected >= {pred.min_count} occurrences, observed {total}")
            return ok("screen texts present")
        if kind == "screen_absent":
            joined = "\n".join(snapshot.all_text(target_package))
            for text in pred.texts or []:
                wanted = normalize_text(text)
                if wanted in joined:
                    return fail("text_present", f"screen unexpectedly contains {wanted!r}")
            return ok("forbidden screen texts absent")
        if kind == "foreground_app":
            expected = pred.package or target_package
            observed = snapshot.focused_package
            if observed != expected:
                reason = "foreign_package" if observed != target_package else "foreground_mismatch"
                return fail(reason, f"focused package {observed!r}, expected {expected!r}")
            return ok("target package foreground")
        if kind == "bottom_sheet_visible":
            observed = snapshot.bottom_sheet_visible
            return ok("bottom sheet state matches") if observed == pred.visible else fail("state_mismatch", f"bottom_sheet_visible={observed}")
        if kind == "ime_visible":
            observed = snapshot.ime_visible
            return ok("ime state matches") if observed == pred.visible else fail("state_mismatch", f"ime_visible={observed}")
        if kind in ("pixel_color", "screenshot_black", "screenshot_not_blank"):
            image = _load_image(ctx.get("screenshot"))
            if image is None:
                return fail("capture_missing", "screenshot unavailable for pixel predicate")
            crop = _region(image.convert("RGB"), pred.region)
            if kind == "pixel_color":
                expected = _parse_rgb(pred.expected_rgb)
                if pred.point:
                    x, y = pred.point
                    px = image.convert("RGB").getpixel((int(x), int(y)))
                    observed_rgb = _rgb_from_tuple(px if isinstance(px, tuple) else (px, px, px))
                else:
                    stat = crop.resize((1, 1)).getpixel((0, 0))
                    observed_rgb = _rgb_from_tuple(stat if isinstance(stat, tuple) else (stat, stat, stat))
                diff = max(abs(a - b) for a, b in zip(observed_rgb, expected))
                if diff > pred.tolerance:
                    return fail("pixel_mismatch", f"expected {expected}, observed {observed_rgb} tolerance {pred.tolerance}")
                return ok(f"pixel color {observed_rgb}")
            if kind == "screenshot_black":
                gray = crop.convert("L")
                pixels = list(gray.getdata()) if gray.width * gray.height <= 250000 else None
                mean = (sum(pixels) / len(pixels)) if pixels else gray.resize((1, 1)).getpixel((0, 0))
                if mean <= pred.max_luminance:
                    return ok(f"blackout mean luminance {mean:.1f}")
                return fail("not_black", f"mean luminance {mean:.1f} > {pred.max_luminance}")
            if kind == "screenshot_not_blank":
                extrema = crop.convert("L").getextrema()
                if extrema and extrema[0] != extrema[1]:
                    return ok("screenshot not blank")
                return fail("blank_screenshot", "screenshot region is uniform")
        if kind in ("fixture_request_seen", "fixture_request_absent"):
            records = ctx.get("fixture_records") or []
            matches = []
            for rec in records:
                method = rec.get("method") if isinstance(rec, dict) else getattr(rec, "method", None)
                path = rec.get("path") if isinstance(rec, dict) else getattr(rec, "path", None)
                query = rec.get("query") if isinstance(rec, dict) else getattr(rec, "query", None)
                if pred.method and str(method).upper() != pred.method.upper():
                    continue
                if not str(path or "").startswith(pred.path_prefix or ""):
                    continue
                if pred.query_contains and normalize_text(pred.query_contains) not in str(query or ""):
                    continue
                matches.append(rec)
            if kind == "fixture_request_seen":
                needed = pred.count if pred.count is not None else 1
                if len(matches) >= needed:
                    return ok(f"{len(matches)} fixture request(s) observed")
                return fail("fixture_request_missing", f"expected >= {needed} matching request(s), observed {len(matches)}")
            if pred.count is not None:
                if len(matches) < pred.count:
                    return ok(f"{len(matches)} matching request(s) below limit {pred.count}")
                return fail("fixture_request_unexpected", f"observed {len(matches)} matching request(s), limit {pred.count}")
            if matches:
                return fail("fixture_request_unexpected", f"observed {len(matches)} forbidden request(s)")
            return ok("forbidden fixture request absent")
        if kind == "touch_target_min_dp":
            res = resolve_selector(snapshot, pred.selector, target_package)  # type: ignore[arg-type]
            density = int(ctx.get("density_dpi") or 420)
            min_dp = pred.min_dp if pred.min_dp is not None else 48
            if not res.ok or res.node is None or res.node.bounds is None:
                return fail(res.reason if not res.ok else "element_not_found", res.detail or "no element bounds")
            l, t, r, b = res.node.bounds
            w_dp = (r - l) * 160.0 / density
            h_dp = (b - t) * 160.0 / density
            if w_dp >= min_dp and h_dp >= min_dp:
                return ok(f"touch target {w_dp:.1f}x{h_dp:.1f}dp")
            return fail("touch_target_too_small", f"touch target {w_dp:.1f}x{h_dp:.1f}dp < {min_dp}dp")
        if kind == "no_overlap":
            ra = resolve_selector(snapshot, pred.selector_a, target_package)  # type: ignore[arg-type]
            rb = resolve_selector(snapshot, pred.selector_b, target_package)  # type: ignore[arg-type]
            if not ra.ok or not rb.ok:
                return fail(ra.reason if not ra.ok else rb.reason, ra.detail or rb.detail)
            for na in ra.matches:
                for nb in rb.matches:
                    if na.bounds and nb.bounds and rects_overlap(na.bounds, nb.bounds):
                        return fail("elements_overlap", f"bounds {na.bounds} overlap {nb.bounds}")
            return ok("elements do not overlap")
        if kind == "accessibility_named":
            res = resolve_selector(snapshot, pred.selector, target_package)  # type: ignore[arg-type]
            if not res.ok or res.node is None:
                return fail(res.reason, res.detail)
            if not res.node.accessible_name:
                return fail("unnamed_element", "element has empty text and content-desc")
            return ok(f"accessible name {res.node.accessible_name!r}")
    except Exception as exc:  # pragma: no cover - defensive
        return fail("predicate_error", str(exc))
    return fail("unknown_predicate", f"unsupported predicate kind {kind}")


def selector_matches_interactive(element: dict[str, Any], sel: Selector, target_package: str,
                                 snapshot: LayoutSnapshot | None = None) -> bool:
    node = LayoutNode(
        window_package=target_package if sel.package == "target" else sel.package,
        cls=str(element.get("class") or ""),
        resource_id=str(element.get("resource_id") or ""),
        text=normalize_text(element.get("text")),
        content_desc=normalize_text(element.get("desc")),
        bounds=tuple(element["bounds"]) if element.get("bounds") else None,
        center=tuple(element["center"]) if element.get("center") else None,
        clickable=bool(element.get("clickable")),
        long_clickable=bool(element.get("long_clickable")),
        checkable=bool(element.get("checkable")),
        scrollable=bool(element.get("scrollable")),
        focusable=bool(element.get("focusable")),
        selected=bool(element.get("selected")),
        checked=bool(element.get("checked")),
        enabled=bool(element.get("enabled", True)),
    )
    snap = snapshot or LayoutSnapshot()
    return _structural_match(node, sel, target_package, snap)


def evaluate_predicates(predicates: list[StatePredicate], ctx: dict[str, Any]) -> list[PredicateResult]:
    return [evaluate_predicate(p, ctx) for p in predicates]
