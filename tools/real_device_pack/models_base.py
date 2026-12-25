"""Typed enums and dataclasses for the real-device verification pack."""

from __future__ import annotations

from dataclasses import asdict, dataclass, field
from enum import Enum
import re
from typing import Any


class StrEnum(str, Enum):
    def __str__(self) -> str:  # pragma: no cover - convenience
        return self.value


# ---------------------------------------------------------------------------
# Section 1 Core Enums
# ---------------------------------------------------------------------------

class ItemOutcome(StrEnum):
    pending = "pending"
    running = "running"
    passed = "passed"
    failed = "failed"
    blocked = "blocked"
    partial = "partial"
    not_applicable = "not_applicable"


class RunStatus(StrEnum):
    running = "running"
    completed = "completed"
    aborted = "aborted"


class CheckStatus(StrEnum):
    passed = "passed"
    failed = "failed"
    blocked = "blocked"
    skipped = "skipped"


class CaptureStatus(StrEnum):
    ok = "ok"
    missing = "missing"
    unreadable = "unreadable"
    truncated = "truncated"
    limitation = "limitation"


class Severity(StrEnum):
    critical = "critical"
    high = "high"
    medium = "medium"
    low = "low"


class DefectClassification(StrEnum):
    confirmed_app_defect = "confirmed_app_defect"
    platform_behavior = "platform_behavior"
    environment_issue = "environment_issue"
    ambiguous_unconfirmed = "ambiguous_unconfirmed"


class ReproducibilityStatus(StrEnum):
    reproducible = "reproducible"
    intermittent = "intermittent"
    unconfirmed = "unconfirmed"


class BlindSpotReason(StrEnum):
    environment_unavailable = "environment_unavailable"
    hardware_unavailable = "hardware_unavailable"
    external_app_unavailable = "external_app_unavailable"
    device_configuration_unavailable = "device_configuration_unavailable"
    os_surface_unobservable = "os_surface_unobservable"
    private_capture_blocked = "private_capture_blocked"
    precondition_blocked = "precondition_blocked"
    recovery_failed = "recovery_failed"
    ambiguous_expectation = "ambiguous_expectation"
    inventory_drift_candidate = "inventory_drift_candidate"
    unmapped_interactive_element = "unmapped_interactive_element"
    capture_incomplete = "capture_incomplete"
    aborted_before_execution = "aborted_before_execution"
    not_applicable_scope = "not_applicable_scope"


class BaselineProfileId(StrEnum):
    fresh_install = "fresh_install"
    onboarded = "onboarded"
    fixture_ready = "fixture_ready"


class EvidenceKind(StrEnum):
    video = "video"
    screenshot_pre = "screenshot_pre"
    screenshot_post = "screenshot_post"
    screenshot_checkpoint = "screenshot_checkpoint"
    layout_pre = "layout_pre"
    layout_post = "layout_post"
    layout_snapshot = "layout_snapshot"
    state_dump = "state_dump"
    fixture_request_log = "fixture_request_log"
    logcat_excerpt = "logcat_excerpt"


class ActionType(StrEnum):
    launch_app = "launch_app"
    wait_for = "wait_for"
    tap = "tap"
    long_press = "long_press"
    swipe = "swipe"
    drag = "drag"
    scroll_until = "scroll_until"
    type_text = "type_text"
    press_key = "press_key"
    system_surface_action = "system_surface_action"
    assert_ = "assert"
    capture_checkpoint = "capture_checkpoint"
    repeat = "repeat"


ACTION_TYPES = [
    "launch_app", "wait_for", "tap", "long_press", "swipe", "drag",
    "scroll_until", "type_text", "press_key", "system_surface_action",
    "assert", "capture_checkpoint", "repeat",
]


class KeyName(StrEnum):
    back = "back"
    enter = "enter"
    delete = "delete"
    tab = "tab"


class PackageRole(StrEnum):
    target_app = "target_app"
    declared_system_surface = "declared_system_surface"


AREAS = [
    "onboarding", "home_search", "address", "web_navigation", "downloads",
    "tabs", "private_mode", "bottom_pill", "archive", "settings_root",
    "settings_privacy", "settings_search", "settings_connections",
    "settings_appearance", "settings_addressbar", "settings_sitesettings",
    "settings_tabslinks", "settings_about", "overlays", "lifecycle_config",
    "live_web_smoke",
]

AREA_FILES = {
    "onboarding.json": ["onboarding"],
    "home_search_address.json": ["home_search", "address"],
    "web_navigation.json": ["web_navigation"],
    "downloads.json": ["downloads"],
    "tabs_private_pill.json": ["tabs", "private_mode", "bottom_pill"],
    "archive.json": ["archive"],
    "settings_root_search.json": ["settings_root", "settings_search"],
    "settings_privacy_security.json": ["settings_privacy"],
    "settings_search_connections.json": ["settings_search", "settings_connections"],
    "settings_appearance_addressbar.json": ["settings_appearance", "settings_addressbar"],
    "settings_sitesettings_tabslinks.json": ["settings_sitesettings", "settings_tabslinks"],
    "settings_about_feedback.json": ["settings_about"],
    "overlays_lifecycle_config.json": ["overlays", "lifecycle_config"],
    "live_web_smoke.json": ["live_web_smoke"],
}

REQUIREMENTS = [
    "physical_device", "fixture_server", "network_live", "camera", "microphone",
    "location", "external_email_client", "external_messaging_app",
    "external_file_picker", "enabled_ime",
]

FIXTURE_ENDPOINTS = [
    "/health", "/page/", "/second", "/third", "/search", "/bang/", "/slow",
    "/download/", "/media", "/fullscreen", "/permissions", "/permission-denied",
    "/file-input", "/link-target", "/pill-hit-test", "/beacon", "/error/404",
    "/error/500", "/empty", "/redirect",
    "/long-scroll-anchors", "/anchor-target", "/cross-page-link", "/cacheable",
    "/non-page-actions",
]

SELECTOR_FIELDS = {
    "package", "text", "text_contains", "text_regex", "content_desc",
    "content_desc_contains", "resource_id", "class", "clickable",
    "long_clickable", "checkable", "scrollable", "focusable", "checked",
    "selected", "enabled", "focused", "bounds_constraint", "match",
}

PREDICATE_FIELDS = {
    "kind", "selector", "selector_a", "selector_b", "expected", "regex",
    "texts", "min_count", "checked", "selected", "enabled", "expanded",
    "package", "visible", "point", "region", "expected_rgb", "tolerance",
    "max_luminance", "method", "path_prefix", "query_contains", "count",
    "min_dp", "target", "mode",
}

STEP_FIELDS = {
    "label", "action", "target", "point", "path", "direction", "distance",
    "duration_ms", "speed", "repeat_count", "text", "key", "expect_before",
    "expect_after", "timeout_ms", "surface_procedure", "mid_action_screenshot",
    "reproduction_checkpoint", "steps", "notes",
}

ITEM_FIELDS = {
    "id", "area", "title", "priority", "source_expectation", "baseline",
    "requirements", "preconditions", "steps", "cleanup_steps",
    "allow_coordinate_region", "max_repro_attempts", "inventory_version",
    "evidence_requirements", "notes",
}


def _unknown(data: dict[str, Any], allowed: set[str], ctx: str) -> list[str]:
    return [f"{ctx}: unknown field '{k}'" for k in sorted(set(data) - allowed)]


def _as_list(value: Any) -> list[Any]:
    if value is None:
        return []
    if isinstance(value, list):
        return value
    return [value]


# ---------------------------------------------------------------------------
# Section 2.2 Selector & StatePredicate
# ---------------------------------------------------------------------------

@dataclass
class Selector:
    package: str = "target"
    text: str | None = None
    text_contains: str | None = None
    text_regex: str | None = None
    content_desc: str | None = None
    content_desc_contains: str | None = None
    resource_id: str | None = None
    cls: str | None = None
    clickable: bool | None = None
    long_clickable: bool | None = None
    checkable: bool | None = None
    scrollable: bool | None = None
    focusable: bool | None = None
    checked: bool | None = None
    selected: bool | None = None
    enabled: bool | None = None
    focused: bool | None = None
    bounds_constraint: str | None = None
    match: str = "single"

    @classmethod
    def from_dict(cls, data: dict[str, Any], ctx: str = "selector") -> "Selector":
        if not isinstance(data, dict):
            raise ValueError(f"{ctx}: expected object")
        errors = _unknown(data, SELECTOR_FIELDS, ctx)
        if errors:
            raise ValueError("; ".join(errors))
        kwargs: dict[str, Any] = {}
        for key, value in data.items():
            if key == "class":
                kwargs["cls"] = value
            else:
                kwargs[key] = value
        sel = cls(**kwargs)
        sel.validate(ctx)
        return sel

    def validate(self, ctx: str = "selector") -> None:
        if self.match not in ("single", "first", "all"):
            raise ValueError(f"{ctx}: invalid match '{self.match}'")
        criteria = [
            self.text, self.text_contains, self.text_regex, self.content_desc,
            self.content_desc_contains, self.resource_id, self.cls,
            self.clickable, self.long_clickable, self.checkable, self.scrollable,
            self.focusable, self.checked, self.selected, self.enabled,
            self.focused, self.bounds_constraint,
        ]
        if all(c is None for c in criteria) and self.package == "target":
            raise ValueError(f"{ctx}: selector has no matching criteria")
        for attr in ("text_regex",):
            value = getattr(self, attr)
            if value is not None:
                try:
                    re.compile(value)
                except re.error as exc:
                    raise ValueError(f"{ctx}: invalid regex {value!r}: {exc}") from exc
        allowed_constraints = {
            "above_ime", "within_viewport", "contains_point", "within_bounds",
            "min_touch_target_dp",
        }
        if self.bounds_constraint and self.bounds_constraint not in allowed_constraints:
            raise ValueError(f"{ctx}: invalid bounds_constraint '{self.bounds_constraint}'")
        if self.bounds_constraint == "min_touch_target_dp" and not self.resource_id and not self.text and not self.content_desc:
            # still allowed; selector must have criteria already
            pass

    def to_dict(self) -> dict[str, Any]:
        out = asdict(self)
        out["class"] = out.pop("cls")
        return {k: v for k, v in out.items() if v is not None}

    def signature(self) -> str:
        return repr(sorted(self.to_dict().items()))


PREDICATE_KINDS = {
    "element_visible": {"selector"},
    "element_absent": {"selector"},
    "element_text": {"selector"},
    "element_state": {"selector"},
    "screen_contains": {"texts"},
    "screen_absent": {"texts"},
    "foreground_app": set(),
    "bottom_sheet_visible": {"visible"},
    "ime_visible": {"visible"},
    "pixel_color": {"expected_rgb"},
    "screenshot_black": set(),
    "screenshot_not_blank": set(),
    "fixture_request_seen": {"path_prefix"},
    "fixture_request_absent": {"path_prefix"},
    "touch_target_min_dp": {"selector"},
    "no_overlap": {"selector_a", "selector_b"},
    "accessibility_named": {"selector"},
}


@dataclass
class StatePredicate:
    kind: str
    selector: Selector | None = None
    selector_a: Selector | None = None
    selector_b: Selector | None = None
    expected: Any = None
    regex: str | None = None
    texts: list[str] | None = None
    min_count: int | None = None
    checked: bool | None = None
    selected: bool | None = None
    enabled: bool | None = None
    expanded: bool | None = None
    package: str | None = None
    visible: bool | None = None
    point: list[int] | None = None
    region: list[int] | None = None
    expected_rgb: Any = None
    tolerance: int = 8
    max_luminance: int = 16
    method: str | None = None
    path_prefix: str | None = None
    query_contains: str | None = None
    count: int | None = None
    min_dp: int | None = None
    target: Selector | None = None
    mode: str | None = None
    delta: bool = False

    @classmethod
    def from_dict(cls, data: dict[str, Any], ctx: str = "predicate") -> "StatePredicate":
        if not isinstance(data, dict):
            raise ValueError(f"{ctx}: expected object")
        errors = _unknown(data, PREDICATE_FIELDS, ctx)
        if errors:
            raise ValueError("; ".join(errors))
        raw = dict(data)
        kind = raw.pop("kind", None)
        if kind not in PREDICATE_KINDS:
            raise ValueError(f"{ctx}: unknown predicate kind '{kind}'")
        required = set(PREDICATE_KINDS[kind])
        for key in required:
            if key not in raw:
                raise ValueError(f"{ctx}: {kind} requires {key}")
        if kind == "element_text" and "expected" not in raw and "regex" not in raw:
            raise ValueError(f"{ctx}: element_text requires expected or regex")
        if kind == "element_state" and not any(k in raw for k in ("checked", "selected", "enabled", "expanded")):
            raise ValueError(f"{ctx}: element_state requires a state field")
        if kind == "pixel_color" and "point" not in raw and "region" not in raw:
            raise ValueError(f"{ctx}: pixel_color requires point or region")
        if kind == "screenshot_black" and "region" in raw and raw["region"] is not None:
            if not isinstance(raw["region"], list) or len(raw["region"]) != 4:
                raise ValueError(f"{ctx}.region: must be [x1,y1,x2,y2]")
        kwargs: dict[str, Any] = {"kind": kind}
        for key, value in raw.items():
            if key in ("selector", "selector_a", "selector_b", "target"):
                if value is not None:
                    kwargs[key] = Selector.from_dict(value, f"{ctx}.{key}")
            elif key == "texts":
                if not isinstance(value, list) or not value:
                    raise ValueError(f"{ctx}.texts: must be non-empty array")
                kwargs[key] = [str(v) for v in value]
            elif key == "regex":
                if value is not None:
                    try:
                        re.compile(value)
                    except re.error as exc:
                        raise ValueError(f"{ctx}.regex: invalid regex: {exc}") from exc
                kwargs[key] = value
            elif key == "expected_rgb":
                kwargs[key] = value
            elif key in ("min_count", "tolerance", "max_luminance", "count", "min_dp"):
                if value is not None:
                    if not isinstance(value, int) or value < 0:
                        raise ValueError(f"{ctx}.{key}: must be non-negative integer")
                kwargs[key] = value
            elif key in ("point", "region"):
                if value is not None:
                    if not isinstance(value, list) or len(value) not in (2, 4):
                        raise ValueError(f"{ctx}.{key}: must be [x,y] or [x1,y1,x2,y2]")
                    kwargs[key] = [int(v) for v in value]
            else:
                kwargs[key] = value
        pred = cls(**kwargs)
        pred.validate(ctx)
        return pred

    def validate(self, ctx: str = "predicate") -> None:
        if self.kind not in PREDICATE_KINDS:
            raise ValueError(f"{ctx}: unknown predicate kind '{self.kind}'")
        if self.kind == "pixel_color" and not (self.point or self.region):
            raise ValueError(f"{ctx}: pixel_color requires point or region")
        if self.kind in ("screen_contains", "screen_absent"):
            if not self.texts:
                raise ValueError(f"{ctx}: {self.kind} requires texts")
        if self.kind in ("fixture_request_seen", "fixture_request_absent"):
            if not self.path_prefix:
                raise ValueError(f"{ctx}: {self.kind} requires path_prefix")
            if not self.path_prefix.startswith("/"):
                raise ValueError(f"{ctx}: path_prefix must start with '/'")

    def to_dict(self) -> dict[str, Any]:
        out: dict[str, Any] = {"kind": self.kind}
        for key, value in asdict(self).items():
            if key == "kind" or value is None:
                continue
            if key in ("selector", "selector_a", "selector_b", "target"):
                out[key] = value
            else:
                out[key] = value
        return out


# ---------------------------------------------------------------------------
