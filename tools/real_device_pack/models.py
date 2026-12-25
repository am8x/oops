"""Typed dataclasses for inventory, runtime, evidence, and report entities."""

from __future__ import annotations

from dataclasses import asdict, dataclass, field
from typing import Any

from .models_base import *  # noqa: F401,F403
from .models_base import _as_list, _unknown


# Section 2.3/2.4 ScenarioStep, SystemSurfaceProcedure
# ---------------------------------------------------------------------------

@dataclass
class AllowedSurfaceAction:
    action: str  # tap | press_key | wait | observe
    target: Selector | None = None
    key: KeyName | None = None
    label: str | None = None
    timeout_ms: int | None = None

    @classmethod
    def from_dict(cls, data: Any, ctx: str) -> "AllowedSurfaceAction":
        if isinstance(data, str):
            return cls(action=data)
        if not isinstance(data, dict):
            raise ValueError(f"{ctx}: allowed action must be string or object")
        allowed = {"action", "target", "key", "label", "timeout_ms"}
        errors = _unknown(data, allowed, ctx)
        if errors:
            raise ValueError("; ".join(errors))
        action = data.get("action")
        if action not in ("tap", "press_key", "wait", "observe"):
            raise ValueError(f"{ctx}: invalid allowed action '{action}'")
        target = Selector.from_dict(data["target"], f"{ctx}.target") if data.get("target") else None
        key = KeyName(data["key"]) if data.get("key") else None
        if key is None and "key" in data and data["key"] is not None:
            raise ValueError(f"{ctx}: invalid key '{data['key']}'")
        return cls(
            action=action,
            target=target,
            key=key,
            label=data.get("label"),
            timeout_ms=data.get("timeout_ms"),
        )

    def to_dict(self) -> dict[str, Any]:
        out: dict[str, Any] = {"action": self.action}
        if self.target:
            out["target"] = self.target.to_dict()
        if self.key:
            out["key"] = self.key.value
        if self.label:
            out["label"] = self.label
        if self.timeout_ms is not None:
            out["timeout_ms"] = self.timeout_ms
        return out


@dataclass
class SystemSurfaceProcedure:
    name: str
    trigger_step: str
    allowed_packages: list[str]
    expected_marker: list[StatePredicate]
    allowed_actions: list[AllowedSurfaceAction]
    return_expectation: list[StatePredicate]
    max_attempts: int = 2

    @classmethod
    def from_dict(cls, data: dict[str, Any], ctx: str = "surface_procedure") -> "SystemSurfaceProcedure":
        if not isinstance(data, dict):
            raise ValueError(f"{ctx}: expected object")
        allowed = {"name", "trigger_step", "allowed_packages", "expected_marker",
                   "allowed_actions", "return_expectation", "max_attempts"}
        errors = _unknown(data, allowed, ctx)
        if errors:
            raise ValueError("; ".join(errors))
        for key in ("name", "trigger_step", "allowed_packages", "expected_marker",
                    "allowed_actions", "return_expectation"):
            if key not in data:
                raise ValueError(f"{ctx}: missing required field '{key}'")
        packages = data["allowed_packages"]
        if not isinstance(packages, list) or not packages or not all(isinstance(p, str) and p for p in packages):
            raise ValueError(f"{ctx}.allowed_packages: non-empty string array required")
        forbidden = {"com.android.launcher", "com.android.systemui", "com.android.settings"}
        if any(p in forbidden for p in packages):
            raise ValueError(f"{ctx}.allowed_packages: forbidden package declared")
        marker = [StatePredicate.from_dict(p, f"{ctx}.expected_marker[{i}]") for i, p in enumerate(_as_list(data["expected_marker"]))]
        if not marker:
            raise ValueError(f"{ctx}: expected_marker must be non-empty")
        return_exp = [StatePredicate.from_dict(p, f"{ctx}.return_expectation[{i}]") for i, p in enumerate(_as_list(data["return_expectation"]))]
        if not return_exp:
            raise ValueError(f"{ctx}: return_expectation must be non-empty")
        actions = [AllowedSurfaceAction.from_dict(a, f"{ctx}.allowed_actions[{i}]") for i, a in enumerate(data["allowed_actions"])]
        if not actions:
            raise ValueError(f"{ctx}: allowed_actions must be non-empty")
        for action in actions:
            if action.action == "key" or (action.key is not None and action.key.value not in {k.value for k in KeyName}):
                raise ValueError(f"{ctx}: invalid key in allowed_actions")
        max_attempts = int(data.get("max_attempts", 2))
        if not 1 <= max_attempts <= 3:
            raise ValueError(f"{ctx}: max_attempts must be 1..3")
        return cls(
            name=str(data["name"]),
            trigger_step=str(data["trigger_step"]),
            allowed_packages=[str(p) for p in packages],
            expected_marker=marker,
            allowed_actions=actions,
            return_expectation=return_exp,
            max_attempts=max_attempts,
        )

    def to_dict(self) -> dict[str, Any]:
        return {
            "name": self.name,
            "trigger_step": self.trigger_step,
            "allowed_packages": list(self.allowed_packages),
            "expected_marker": [p.to_dict() for p in self.expected_marker],
            "allowed_actions": [a.to_dict() for a in self.allowed_actions],
            "return_expectation": [p.to_dict() for p in self.return_expectation],
            "max_attempts": self.max_attempts,
        }


@dataclass
class ScenarioStep:
    label: str = ""
    action: str = "assert"
    target: Selector | None = None
    point: list[int] | None = None
    path: list[list[int]] | None = None
    direction: str | None = None
    distance: int | None = None
    duration_ms: int | None = None
    speed: int | None = None
    repeat_count: int | None = None
    text: str | None = None
    key: KeyName | None = None
    expect_before: list[StatePredicate] = field(default_factory=list)
    expect_after: list[StatePredicate] = field(default_factory=list)
    timeout_ms: int | None = None
    surface_procedure: SystemSurfaceProcedure | None = None
    mid_action_screenshot: Any = None
    reproduction_checkpoint: bool = False
    steps: list["ScenarioStep"] = field(default_factory=list)
    notes: str | None = None

    @classmethod
    def from_dict(cls, data: dict[str, Any], ctx: str = "step") -> "ScenarioStep":
        if not isinstance(data, dict):
            raise ValueError(f"{ctx}: expected object")
        errors = _unknown(data, STEP_FIELDS, ctx)
        if errors:
            raise ValueError("; ".join(errors))
        if "label" not in data:
            raise ValueError(f"{ctx}: missing required field 'label'")
        if "action" not in data:
            raise ValueError(f"{ctx}: missing required field 'action'")
        action = data["action"]
        if action not in ACTION_TYPES:
            raise ValueError(f"{ctx}: invalid action '{action}'")
        label = str(data["label"])
        target = Selector.from_dict(data["target"], f"{ctx}.target") if data.get("target") is not None else None
        key = None
        if data.get("key") is not None:
            try:
                key = KeyName(data["key"])
            except ValueError as exc:
                raise ValueError(f"{ctx}: invalid key '{data['key']}'") from exc
        before = [StatePredicate.from_dict(p, f"{ctx}.expect_before[{i}]") for i, p in enumerate(_as_list(data.get("expect_before")))]
        after = [StatePredicate.from_dict(p, f"{ctx}.expect_after[{i}]") for i, p in enumerate(_as_list(data.get("expect_after")))]
        proc = None
        if data.get("surface_procedure") is not None:
            proc = SystemSurfaceProcedure.from_dict(data["surface_procedure"], f"{ctx}.surface_procedure")
        children: list[ScenarioStep] = []
        if data.get("steps") is not None:
            if not isinstance(data["steps"], list):
                raise ValueError(f"{ctx}.steps: must be array")
            children = [ScenarioStep.from_dict(s, f"{ctx}.steps[{i}]") for i, s in enumerate(data["steps"])]
        point = data.get("point")
        if point is not None:
            if not isinstance(point, list) or len(point) != 2:
                raise ValueError(f"{ctx}.point: expected [x,y]")
            point = [int(point[0]), int(point[1])]
        path = data.get("path")
        if path is not None:
            if not isinstance(path, list) or not path or not all(isinstance(p, list) and len(p) == 2 for p in path):
                raise ValueError(f"{ctx}.path: expected [[x,y], ...]")
            path = [[int(p[0]), int(p[1])] for p in path]
        step = cls(
            label=label,
            action=action,
            target=target,
            point=point,
            path=path,
            direction=data.get("direction"),
            distance=data.get("distance"),
            duration_ms=data.get("duration_ms"),
            speed=data.get("speed"),
            repeat_count=data.get("repeat_count"),
            text=data.get("text"),
            key=key,
            expect_before=before,
            expect_after=after,
            timeout_ms=data.get("timeout_ms"),
            surface_procedure=proc,
            mid_action_screenshot=data.get("mid_action_screenshot"),
            reproduction_checkpoint=bool(data.get("reproduction_checkpoint", False)),
            steps=children,
            notes=data.get("notes"),
        )
        step.validate(ctx)
        return step

    def validate(self, ctx: str = "step") -> None:
        if not re.match(r"^s\d{2}-[a-z0-9][a-z0-9-]*$", self.label):
            raise ValueError(f"{ctx}: label '{self.label}' must match s<NN>-<slug>")
        if self.timeout_ms is not None:
            if not isinstance(self.timeout_ms, int) or self.timeout_ms <= 0 or self.timeout_ms > 30000:
                raise ValueError(f"{ctx}: timeout_ms must be 1..30000")
        if self.action in ("tap", "long_press"):
            if self.target is None and self.point is None:
                raise ValueError(f"{ctx}: {self.action} requires target or point")
            if self.target is not None and self.target.match != "single":
                raise ValueError(f"{ctx}: action target must use match=single")
        if self.action == "type_text":
            if self.text is None or not isinstance(self.text, str):
                raise ValueError(f"{ctx}: type_text requires text")
            if self.target is None:
                raise ValueError(f"{ctx}: type_text requires target")
        if self.action == "press_key" and self.key is None:
            raise ValueError(f"{ctx}: press_key requires key")
        if self.action == "swipe":
            if not self.direction and not self.path:
                raise ValueError(f"{ctx}: swipe requires direction or path")
        if self.action == "drag":
            if not self.path and self.target is None:
                raise ValueError(f"{ctx}: drag requires path or target")
        if self.action == "scroll_until":
            if self.target is None and not self.expect_after:
                raise ValueError(f"{ctx}: scroll_until requires target or expect_after")
        if self.action == "wait_for":
            if self.timeout_ms is None:
                raise ValueError(f"{ctx}: wait_for requires timeout_ms")
            if not self.expect_after and not self.expect_before:
                raise ValueError(f"{ctx}: wait_for requires expectation")
        if self.action == "assert" and not (self.expect_after or self.expect_before):
            raise ValueError(f"{ctx}: assert requires expectation")
        if self.action == "system_surface_action":
            if self.surface_procedure is None:
                raise ValueError(f"{ctx}: system_surface_action requires surface_procedure")
        elif self.surface_procedure is not None:
            raise ValueError(f"{ctx}: surface_procedure only allowed on system_surface_action")
        if self.action == "repeat":
            if not isinstance(self.repeat_count, int) or self.repeat_count < 1 or self.repeat_count > 100:
                raise ValueError(f"{ctx}: repeat requires repeat_count 1..100")
            if not self.steps:
                raise ValueError(f"{ctx}: repeat requires child steps")
        elif self.steps:
            raise ValueError(f"{ctx}: steps only allowed on repeat action")
        if self.action in ("launch_app", "tap", "long_press", "swipe", "drag", "type_text", "press_key", "scroll_until"):
            if not self.expect_after:
                raise ValueError(f"{ctx}: action {self.action} requires at least one expect_after predicate")
        if self.action == "system_surface_action" and not self.expect_after:
            raise ValueError(f"{ctx}: system_surface_action requires expect_after predicates")
        if self.action == "capture_checkpoint" and not (self.expect_after or self.expect_before):
            raise ValueError(f"{ctx}: capture_checkpoint requires expectation")
        if self.duration_ms is not None and (not isinstance(self.duration_ms, int) or self.duration_ms < 0 or self.duration_ms > 10000):
            raise ValueError(f"{ctx}: duration_ms must be 0..10000")
        if self.mid_action_screenshot is not None and not isinstance(self.mid_action_screenshot, (bool, int, dict)):
            raise ValueError(f"{ctx}: invalid mid_action_screenshot")
        for child in self.steps:
            child.validate(f"{ctx}.steps.{child.label}")

    def to_dict(self) -> dict[str, Any]:
        out = {
            "label": self.label,
            "action": self.action,
        }
        if self.target:
            out["target"] = self.target.to_dict()
        for key in ("point", "path", "direction", "distance", "duration_ms", "speed",
                    "repeat_count", "text", "timeout_ms", "mid_action_screenshot",
                    "notes"):
            value = getattr(self, key)
            if value is not None:
                out[key] = value
        if self.key:
            out["key"] = self.key.value
        if self.expect_before:
            out["expect_before"] = [p.to_dict() for p in self.expect_before]
        if self.expect_after:
            out["expect_after"] = [p.to_dict() for p in self.expect_after]
        if self.surface_procedure:
            out["surface_procedure"] = self.surface_procedure.to_dict()
        if self.reproduction_checkpoint:
            out["reproduction_checkpoint"] = True
        if self.steps:
            out["steps"] = [s.to_dict() for s in self.steps]
        return out


@dataclass
class CoordinateRegion:
    reason: str
    bounds: list[int]
    contains_selector: Selector | None = None

    @classmethod
    def from_dict(cls, data: dict[str, Any], ctx: str = "allow_coordinate_region") -> "CoordinateRegion":
        if not isinstance(data, dict):
            raise ValueError(f"{ctx}: expected object")
        errors = _unknown(data, {"reason", "bounds", "contains_selector"}, ctx)
        if errors:
            raise ValueError("; ".join(errors))
        if not data.get("reason"):
            raise ValueError(f"{ctx}: reason required")
        bounds = data.get("bounds")
        if not isinstance(bounds, list) or len(bounds) != 4:
            raise ValueError(f"{ctx}.bounds: expected [x1,y1,x2,y2]")
        bounds = [int(v) for v in bounds]
        if bounds[2] <= bounds[0] or bounds[3] <= bounds[1]:
            raise ValueError(f"{ctx}.bounds: invalid rectangle")
        selector = Selector.from_dict(data["contains_selector"], f"{ctx}.contains_selector") if data.get("contains_selector") else None
        return cls(reason=str(data["reason"]), bounds=bounds, contains_selector=selector)

    def to_dict(self) -> dict[str, Any]:
        out = {"reason": self.reason, "bounds": list(self.bounds)}
        if self.contains_selector:
            out["contains_selector"] = self.contains_selector.to_dict()
        return out


@dataclass
class CoverageInventoryItem:
    id: str
    area: str
    title: str
    priority: str
    source_expectation: str
    baseline: str
    requirements: list[str]
    preconditions: list[StatePredicate]
    steps: list[ScenarioStep]
    cleanup_steps: list[ScenarioStep]
    allow_coordinate_region: CoordinateRegion | None
    max_repro_attempts: int
    inventory_version: str
    evidence_requirements: list[str] = field(default_factory=list)
    notes: str | None = None

    @classmethod
    def from_dict(cls, data: dict[str, Any], ctx: str = "item") -> "CoverageInventoryItem":
        if not isinstance(data, dict):
            raise ValueError(f"{ctx}: expected object")
        errors = _unknown(data, ITEM_FIELDS, ctx)
        if errors:
            raise ValueError("; ".join(errors))
        for key in ("id", "area", "title", "priority", "source_expectation", "baseline",
                    "requirements", "preconditions", "steps", "inventory_version"):
            if key not in data:
                raise ValueError(f"{ctx}: missing required field '{key}'")
        item_id = str(data["id"])
        if not re.match(r"^[A-Z]{2,}(-[A-Z0-9]+)+-\d{3}$", item_id):
            raise ValueError(f"{ctx}: invalid id '{item_id}'")
        area = data["area"]
        if area not in AREAS:
            raise ValueError(f"{ctx}: invalid area '{area}'")
        if data["priority"] not in ("P1", "P2", "P3"):
            raise ValueError(f"{ctx}: invalid priority '{data['priority']}'")
        baseline = data["baseline"]
        try:
            BaselineProfileId(baseline)
        except ValueError as exc:
            raise ValueError(f"{ctx}: invalid baseline '{baseline}'") from exc
        requirements = data["requirements"]
        if not isinstance(requirements, list):
            raise ValueError(f"{ctx}.requirements: must be array")
        for req in requirements:
            if req not in REQUIREMENTS:
                raise ValueError(f"{ctx}: unknown requirement '{req}'")
        before = [StatePredicate.from_dict(p, f"{ctx}.preconditions[{i}]") for i, p in enumerate(_as_list(data["preconditions"]))]
        if not isinstance(data["steps"], list) or not data["steps"]:
            raise ValueError(f"{ctx}.steps: at least one step required")
        steps = [ScenarioStep.from_dict(s, f"{ctx}.steps[{i}]") for i, s in enumerate(data["steps"])]
        labels = [s.label for s in steps]
        if len(set(labels)) != len(labels):
            raise ValueError(f"{ctx}: duplicate step labels")
        cleanup = [ScenarioStep.from_dict(s, f"{ctx}.cleanup_steps[{i}]") for i, s in enumerate(_as_list(data.get("cleanup_steps")))]
        region = CoordinateRegion.from_dict(data["allow_coordinate_region"], f"{ctx}.allow_coordinate_region") if data.get("allow_coordinate_region") else None
        attempts = int(data.get("max_repro_attempts", 2))
        if not 1 <= attempts <= 3:
            raise ValueError(f"{ctx}: max_repro_attempts must be 1..3")
        ev = data.get("evidence_requirements", [])
        if not isinstance(ev, list):
            raise ValueError(f"{ctx}.evidence_requirements: must be array")
        item = cls(
            id=item_id,
            area=area,
            title=str(data["title"]),
            priority=data["priority"],
            source_expectation=str(data["source_expectation"]),
            baseline=baseline,
            requirements=list(requirements),
            preconditions=before,
            steps=steps,
            cleanup_steps=cleanup,
            allow_coordinate_region=region,
            max_repro_attempts=attempts,
            inventory_version=str(data["inventory_version"]),
            evidence_requirements=[str(e) for e in ev],
            notes=data.get("notes"),
        )
        item.validate(ctx)
        return item

    def validate(self, ctx: str = "") -> None:
        prefix = f"{ctx or self.id}"
        if not self.title.strip():
            raise ValueError(f"{prefix}: title must be non-empty")
        if not self.source_expectation.strip():
            raise ValueError(f"{prefix}: source_expectation must be non-empty")
        if not self.preconditions:
            raise ValueError(f"{prefix}: at least one precondition required")
        missing = any(p.kind in ("element_absent", "foreground_app") for p in self.preconditions)
        if not missing and all(p.kind == "foreground_app" for p in self.preconditions):
            raise ValueError(f"{prefix}: preconditions must verify app screen/state")
        if not any(p.kind not in ("foreground_app",) for p in self.preconditions):
            raise ValueError(f"{prefix}: preconditions require expected screen/state predicate")
        has_expectation = any(s.expect_after or s.expect_before for s in walk_steps(self.steps))
        if not has_expectation:
            raise ValueError(f"{prefix}: at least one expectation predicate required")
        if "fixture_server" in self.requirements and self.baseline != "fixture_ready" and not any("fixture" in p.kind or "fixture" in (p.path_prefix or "") for s in walk_steps(self.steps) for p in s.expect_after + s.expect_before):
            # allowed only when the item explicitly sets up its own fixture state; keep lenient
            pass
        for step in walk_steps(self.steps):
            self._validate_step_coordinates(step, prefix)
            if step.action == "system_surface_action":
                proc = step.surface_procedure
                assert proc is not None
                if proc.trigger_step not in {s.label for s in self.steps}:
                    raise ValueError(f"{prefix}: surface_procedure trigger_step '{proc.trigger_step}' not found")
                if step.target and step.target.package not in proc.allowed_packages:
                    raise ValueError(f"{prefix}: surface target package must be in allowed_packages")
                for action in proc.allowed_actions:
                    if action.target and action.target.package not in proc.allowed_packages:
                        raise ValueError(f"{prefix}: allowed action target package must be in allowed_packages")
                    if action.action == "tap" and action.target is None:
                        raise ValueError(f"{prefix}: allowed tap action requires target")
            for pred in step.expect_before + step.expect_after:
                if pred.kind in ("fixture_request_seen", "fixture_request_absent"):
                    if "fixture_server" not in self.requirements:
                        raise ValueError(f"{prefix}: fixture predicate requires fixture_server requirement")
                    if not any(pred.path_prefix.startswith(ep) for ep in FIXTURE_ENDPOINTS):
                        raise ValueError(f"{prefix}: unknown fixture endpoint '{pred.path_prefix}'")
                if pred.kind == "pixel_color" and pred.expected_rgb is None:
                    raise ValueError(f"{prefix}: pixel_color requires expected_rgb")
            if step.action in ("tap", "long_press") and step.point is not None:
                self._require_coordinate_region(step, prefix)

    def _require_coordinate_region(self, step: ScenarioStep, prefix: str) -> None:
        if self.allow_coordinate_region is None:
            raise ValueError(f"{prefix}: coordinate action '{step.label}' requires allow_coordinate_region")
        x, y = step.point or [0, 0]
        x1, y1, x2, y2 = self.allow_coordinate_region.bounds
        if not (x1 <= x <= x2 and y1 <= y <= y2):
            raise ValueError(f"{prefix}: coordinate '{step.point}' outside allow_coordinate_region bounds")
        if self.allow_coordinate_region.contains_selector is not None:
            # validated at runtime against layout
            pass

    def _validate_step_coordinates(self, step: ScenarioStep, prefix: str) -> None:
        coordinate_actions = {"tap", "swipe", "drag"}
        if step.point is not None and step.action in coordinate_actions and step.action != "swipe":
            self._require_coordinate_region(step, prefix)
        if step.path is not None and step.action in ("swipe", "drag"):
            if self.allow_coordinate_region is None:
                raise ValueError(f"{prefix}: coordinate path in '{step.label}' requires allow_coordinate_region")
            for pt in step.path:
                x1, y1, x2, y2 = self.allow_coordinate_region.bounds
                if not (x1 <= pt[0] <= x2 and y1 <= pt[1] <= y2):
                    raise ValueError(f"{prefix}: path point {pt} outside allow_coordinate_region bounds")
        if step.action in ("tap", "long_press") and step.point is not None:
            if step.target is not None:
                raise ValueError(f"{prefix}: '{step.label}' cannot use both target and point")

    def target_signatures(self) -> set[str]:
        sigs: set[str] = set()
        for step in walk_steps(self.steps + self.cleanup_steps):
            if step.target:
                sigs.add(step.target.signature())
            for pred in step.expect_before + step.expect_after:
                for sel in (pred.selector, pred.selector_a, pred.selector_b, pred.target):
                    if sel:
                        sigs.add(sel.signature())
            if step.surface_procedure:
                for pred in step.surface_procedure.expected_marker + step.surface_procedure.return_expectation:
                    for sel in (pred.selector, pred.selector_a, pred.selector_b, pred.target):
                        if sel:
                            sigs.add(sel.signature())
                for action in step.surface_procedure.allowed_actions:
                    if action.target:
                        sigs.add(action.target.signature())
        return sigs

    def to_dict(self) -> dict[str, Any]:
        out: dict[str, Any] = {
            "id": self.id,
            "area": self.area,
            "title": self.title,
            "priority": self.priority,
            "source_expectation": self.source_expectation,
            "baseline": self.baseline,
            "requirements": list(self.requirements),
            "preconditions": [p.to_dict() for p in self.preconditions],
            "steps": [s.to_dict() for s in self.steps],
            "cleanup_steps": [s.to_dict() for s in self.cleanup_steps],
            "max_repro_attempts": self.max_repro_attempts,
            "inventory_version": self.inventory_version,
        }
        if self.allow_coordinate_region:
            out["allow_coordinate_region"] = self.allow_coordinate_region.to_dict()
        if self.evidence_requirements:
            out["evidence_requirements"] = list(self.evidence_requirements)
        if self.notes:
            out["notes"] = self.notes
        return out


def walk_steps(steps: list[ScenarioStep]) -> list[ScenarioStep]:
    out: list[ScenarioStep] = []
    for step in steps:
        out.append(step)
        if step.steps:
            out.extend(walk_steps(step.steps))
    return out


# ---------------------------------------------------------------------------
# Section 2.5 Baseline
# ---------------------------------------------------------------------------

@dataclass
class BaselineProfile:
    profile: BaselineProfileId
    definition: str


@dataclass
class BaselineTransition:
    profile: str
    applied_at_iso: str
    status: str = "ok"
    evidence_refs: list[str] = field(default_factory=list)
    detail: str = ""

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


# ---------------------------------------------------------------------------
# Section 2.6 Snapshots & Gate
# ---------------------------------------------------------------------------

@dataclass
class StateSnapshot:
    snapshot_id: str
    captured_at_iso: str
    window_state: dict[str, Any]
    layout_path: str
    screenshot_path: str
    layout_sha256: str
    screenshot_sha256: str
    screen_size_px: list[int]
    density_dpi: int
    interactive_elements: list[dict[str, Any]]
    settled: bool
    capture_status: str = "ok"

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


@dataclass
class GateCheck:
    name: str
    passed: bool
    reason: str = ""
    detail: str = ""

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


@dataclass
class PreActionGateResult:
    item_id: str
    step_index: int
    step_label: str
    snapshot_ref: str
    checks: list[GateCheck]
    passed: bool
    failure_reason: str | None
    decided_at_iso: str

    def to_dict(self) -> dict[str, Any]:
        out = asdict(self)
        out["checks"] = [c.to_dict() if isinstance(c, GateCheck) else c for c in self.checks]
        return out


# ---------------------------------------------------------------------------
# Section 2.7 Evidence
# ---------------------------------------------------------------------------

@dataclass
class EvidenceArtifact:
    evidence_id: str
    run_id: str
    item_id: str
    step_index: int | None
    checkpoint_label: str | None
    kind: str
    path: str
    captured_at_iso: str
    video_offset_ms: int | None
    sha256: str
    bytes: int
    width: int | None = None
    height: int | None = None
    duration_ms: int | None = None
    capture_status: str = "ok"
    limitation_reason: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


@dataclass
class EvidenceManifest:
    run_id: str
    artifacts: list[EvidenceArtifact] = field(default_factory=list)
    recording_state: dict[str, Any] = field(default_factory=dict)
    limitations: list[dict[str, Any]] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "run_id": self.run_id,
            "artifacts": [a.to_dict() for a in self.artifacts],
            "recording_state": self.recording_state,
            "limitations": self.limitations,
        }


# ---------------------------------------------------------------------------
# Section 2.8 TestRun / RunManifest
# ---------------------------------------------------------------------------

@dataclass
class RunManifest:
    run_id: str
    pack_version: str
    inventory_version: str
    started_at_iso: str
    ended_at_iso: str | None
    status: str
    repo_root: str
    repo_commit_or_dirty: str
    device_environment: dict[str, Any]
    app_build: dict[str, Any]
    tool_versions: dict[str, Any]
    baselines_applied: list[dict[str, Any]] = field(default_factory=list)
    selection: dict[str, Any] = field(default_factory=dict)
    counts: dict[str, int] = field(default_factory=dict)
    artifacts: dict[str, Any] = field(default_factory=dict)
    cleanup: dict[str, Any] = field(default_factory=dict)
    abort_reason: str | None = None
    fixture: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


# ---------------------------------------------------------------------------
# Section 2.9 Coverage Matrix
# ---------------------------------------------------------------------------

@dataclass
class CoverageMatrixEntry:
    item_id: str
    area: str
    title: str
    baseline: str
    outcome: str
    attempts: int
    checkpoints_total: int
    checkpoints_passed: int
    checkpoints_failed: int
    defect_ids: list[str]
    blind_spot_ids: list[str]
    evidence_refs: list[str]
    started_at_iso: str
    ended_at_iso: str
    notes: str = ""

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    def csv_row(self) -> dict[str, Any]:
        row = self.to_dict()
        return {
            "item_id": row["item_id"],
            "area": row["area"],
            "title": row["title"],
            "baseline": row["baseline"],
            "outcome": row["outcome"],
            "attempts": row["attempts"],
            "checkpoints_total": row["checkpoints_total"],
            "checkpoints_passed": row["checkpoints_passed"],
            "checkpoints_failed": row["checkpoints_failed"],
            "defect_ids": ";".join(row["defect_ids"]),
            "blind_spot_ids": ";".join(row["blind_spot_ids"]),
            "started_at": row["started_at_iso"],
            "ended_at": row["ended_at_iso"],
            "notes": row["notes"],
        }


# ---------------------------------------------------------------------------
# Section 2.10 DefectEntry
# ---------------------------------------------------------------------------

@dataclass
class DefectEntry:
    defect_id: str
    signature: str
    title: str
    severity: str
    area: str
    classification: str
    preconditions: list[str]
    steps: list[str]
    expected_result: str
    actual_result: str
    evidence_refs: list[str]
    reproducibility: dict[str, Any]
    affected_items: list[str]
    impact: str
    notes: str
    first_seen_at_iso: str

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


# ---------------------------------------------------------------------------
# Section 2.11 BlindSpotEntry
# ---------------------------------------------------------------------------

@dataclass
class BlindSpotEntry:
    blind_spot_id: str
    item_id: str
    topic: str
    area: str
    reason: str
    reason_detail: str
    what_was_verified: str
    evidence_refs: list[str]
    residual_risk: str
    recommended_followup: str
    created_at_iso: str

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


# ---------------------------------------------------------------------------
# Section 2.12 FixtureRequestRecord
# ---------------------------------------------------------------------------

@dataclass
class FixtureRequestRecord:
    request_id: str
    received_at_iso: str
    method: str
    path: str
    query: str
    status_code: int
    bytes_sent: int
    client_label: str | None = None
    item_hint: str | None = None
    scenario_endpoint: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


# ---------------------------------------------------------------------------
# Section 2.13 CleanupAction / DeviceStateBaseline
# ---------------------------------------------------------------------------

@dataclass
class CleanupAction:
    action: str
    target: str
    before_value: Any
    after_value: Any
    status: str
    error: str | None
    executed_at_iso: str

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


@dataclass
class DeviceStateBaseline:
    accelerometer_rotation: Any = None
    user_rotation: Any = None
    font_scale: Any = None
    stay_awake: Any = None
    stay_on_while_plugged_in: Any = None
    screen_timeout: Any = None
    app_runtime_permissions: dict[str, Any] = field(default_factory=dict)
    installed_package_version: dict[str, Any] = field(default_factory=dict)
    adb_reverse_mappings: list[str] = field(default_factory=list)
    screenrecord_temp_files: list[str] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)
