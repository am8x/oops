"""Typed enums, shared value objects, and measurement records for 043.

Implements the shared/measurement schema in
``specs/043-extreme-perf-optimization/data-model.md`` sections 1 and 3.
Validation functions return a list of human-readable error strings; an empty
list means valid.  Evidence references are shape-validated here; raw file
resolution/hash verification happens through :func:`verify_evidence_refs`.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, datetime
from decimal import Decimal, ROUND_HALF_UP
from enum import Enum
import hashlib
import re
from pathlib import Path
from statistics import median
from typing import Any, Iterable

from ..latency import percentile

PRIMARY_DEVICE_SERIAL = "0005534CU001577"
ID_PATTERN = re.compile(r"^[A-Z0-9][A-Z0-9._-]{2,}$")
SHA256_PATTERN = re.compile(r"^[0-9a-f]{64}$")
RESOLUTION_PATTERN = re.compile(r"^\d+x\d+$")

EVIDENCE_KINDS = {
    "trace", "video", "screenshot", "layout", "logcat", "fixture_log",
    "benchmark_json", "profile", "capture_validity", "report", "samples", "approval",
}
NETWORK_MODES = {"fixture_local", "live_web"}
BUILD_VARIANTS = {"benchmark", "debug", "release"}
COMPILATION_MODES = {"speed-profile", "partial", "none"}
WORKLOAD_START_STATES = {
    "empty", "active_page", "restored", "install_update", "fixture_ready", "seeded_stress",
}
SCREEN_PREDICATE_KINDS = {
    "element_visible", "element_absent", "element_text", "element_state",
    "screen_contains", "screen_absent", "foreground_app", "bottom_sheet_visible",
    "ime_visible", "pixel_color", "screenshot_black", "screenshot_not_blank",
    "fixture_request_seen", "fixture_request_absent", "touch_target_min_dp",
    "no_overlap", "accessibility_named",
}
ATTRIBUTION_METHODS = {"additive_breakdown", "trace_slice_attribution", "counter_split", "peak_attribution"}
TIME_UNITS = {"ns", "ms", "cpu_ms", "frame_work_ms"}


class StrEnum(str, Enum):
    def __str__(self) -> str:  # pragma: no cover - convenience
        return self.value


class ScopeKind(StrEnum):
    primary_journey = "primary_journey"
    startup_resume = "startup_resume"
    background_idle = "background_idle"
    resource_memory = "resource_memory"
    prior_unresolved_target = "prior_unresolved_target"


class JourneyClass(StrEnum):
    onboarding = "onboarding"
    search_address = "search_address"
    web_navigation = "web_navigation"
    tabs_overview = "tabs_overview"
    browser_chrome = "browser_chrome"
    settings = "settings"
    archive = "archive"
    downloads = "downloads"
    startup_resume = "startup_resume"
    background_idle = "background_idle"
    resource_memory = "resource_memory"


class OwnerLayer(StrEnum):
    app_ui = "app_ui"
    app_state = "app_state"
    app_data = "app_data"
    browser_integration = "browser_integration"
    platform_background = "platform_background"
    cross_layer = "cross_layer"


class TargetTier(StrEnum):
    extreme_50x_200x = "extreme_50x_200x"


class CostDimension(StrEnum):
    app_controlled = "app_controlled"
    end_to_end = "end_to_end"


class CostUnit(StrEnum):
    ns = "ns"
    ms = "ms"
    cpu_ms = "cpu_ms"
    bytes = "bytes"
    count = "count"
    wakeups = "wakeups"
    frame_work_ms = "frame_work_ms"


class CaptureResult(StrEnum):
    valid = "valid"
    wrong_screen = "wrong_screen"
    out_of_app = "out_of_app"
    not_foreground = "not_foreground"
    stale_state = "stale_state"
    capture_tooling_error = "capture_tooling_error"


class CapturePhase(StrEnum):
    baseline = "baseline"
    wave_after = "wave_after"
    exit_after = "exit_after"
    low_overhead_confirmation = "low_overhead_confirmation"


class MeasurementPhase(StrEnum):
    baseline = "baseline"
    wave_after = "wave_after"
    exit_after = "exit_after"
    low_overhead_confirmation = "low_overhead_confirmation"


class InstrumentationKind(StrEnum):
    traced = "traced"
    clean = "clean"


class LimitingLayer(StrEnum):
    runtime_language = "runtime_language"
    ui_framework = "ui_framework"
    browser_engine = "browser_engine"
    operating_system = "operating_system"
    hardware = "hardware"
    product_constraint = "product_constraint"
    knowledge_tooling_gap = "knowledge_tooling_gap"


class BoundaryLayer(StrEnum):
    external_network = "external_network"
    server_response = "server_response"
    browser_engine = "browser_engine"
    operating_system = "operating_system"
    hardware = "hardware"
    runtime_language = "runtime_language"
    ui_framework = "ui_framework"
    product_constraint = "product_constraint"


class BeliefOutcome(StrEnum):
    refuted = "refuted"
    supported = "supported"
    unresolved = "unresolved"


class BeliefStatus(StrEnum):
    planned = "planned"
    completed = "completed"


class ApprovalDecision(StrEnum):
    pending = "pending"
    approved = "approved"
    rejected = "rejected"


class OpportunityStatus(StrEnum):
    proposed = "proposed"
    approved = "approved"
    in_progress = "in_progress"
    measured = "measured"
    target_met = "target_met"
    fallback_10x_with_clarification = "fallback_10x_with_clarification"
    below_10x_exception_approved = "below_10x_exception_approved"
    unresolved_failing = "unresolved_failing"


class DimensionStatus(StrEnum):
    target_met = "target_met"
    negligible_with_evidence = "negligible_with_evidence"
    fallback_10x_requires_explanation = "fallback_10x_requires_explanation"
    below_10x_requires_exception = "below_10x_requires_exception"
    eliminated = "eliminated"


class AttributionMethod(StrEnum):
    additive_breakdown = "additive_breakdown"
    trace_slice_attribution = "trace_slice_attribution"
    counter_split = "counter_split"
    peak_attribution = "peak_attribution"


ATTRIBUTION_METHODS_ENUM = AttributionMethod


# ---------------------------------------------------------------------------
# Primitive helpers
# ---------------------------------------------------------------------------

def is_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def is_number(value: Any) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def non_empty_str(value: Any) -> bool:
    return isinstance(value, str) and bool(value.strip())


def str_errors(value: Any, ctx: str) -> list[str]:
    if not non_empty_str(value):
        return [f"{ctx}: must be a non-empty string"]
    return []


def id_errors(value: Any, ctx: str) -> list[str]:
    if not isinstance(value, str) or not ID_PATTERN.match(value):
        return [f"{ctx}: must match {ID_PATTERN.pattern}"]
    return []


def enum_errors(value: Any, enum_cls: Any, ctx: str) -> list[str]:
    allowed = {item.value for item in enum_cls}
    if isinstance(value, Enum):
        value = value.value
    if value not in allowed:
        return [f"{ctx}: invalid value '{value}' (expected one of {sorted(allowed)})"]
    return []


def non_empty_list_str_errors(value: Any, ctx: str, *, allow_empty: bool = False) -> list[str]:
    if not isinstance(value, list):
        return [f"{ctx}: must be an array"]
    if not allow_empty and not value:
        return [f"{ctx}: must be non-empty"]
    errors: list[str] = []
    for idx, item in enumerate(value):
        if not non_empty_str(item):
            errors.append(f"{ctx}[{idx}]: must be a non-empty string")
    return errors


def iso_date_errors(value: Any, ctx: str, *, allow_future: bool = True,
                    today: date | None = None) -> list[str]:
    if not isinstance(value, str) or len(value) != 10:
        return [f"{ctx}: must be an ISO date (YYYY-MM-DD)"]
    try:
        parsed = date.fromisoformat(value)
    except ValueError:
        return [f"{ctx}: must be an ISO date (YYYY-MM-DD)"]
    if not allow_future and parsed > (today or date.today()):
        return [f"{ctx}: must not be future-dated"]
    return []


def iso_timestamp_errors(value: Any, ctx: str) -> list[str]:
    if not isinstance(value, str) or not value.strip() or ("T" not in value and " " not in value):
        return [f"{ctx}: must be an ISO-8601 timestamp"]
    try:
        datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return [f"{ctx}: must be an ISO-8601 timestamp"]
    return []


def _get_str(data: dict[str, Any], key: str) -> str:
    value = data.get(key)
    return value if isinstance(value, str) else ""


def _get_int(data: dict[str, Any], key: str, default: int = 0) -> int:
    value = data.get(key)
    return value if is_int(value) else default


def _get_number(data: dict[str, Any], key: str, default: float = 0.0) -> float:
    value = data.get(key)
    return float(value) if is_number(value) else default


def _get_list(data: dict[str, Any], key: str) -> list[Any]:
    value = data.get(key)
    return list(value) if isinstance(value, list) else []


def _get_dict(data: dict[str, Any], key: str) -> dict[str, Any]:
    value = data.get(key)
    return dict(value) if isinstance(value, dict) else {}


def _get_optional_str(data: dict[str, Any], key: str) -> str | None:
    value = data.get(key)
    return value if isinstance(value, str) and value != "" else None


def _to_enum_value(value: Any) -> Any:
    return value.value if isinstance(value, Enum) else value


# ---------------------------------------------------------------------------
# EvidenceReference & shared objects
# ---------------------------------------------------------------------------

@dataclass
class EvidenceReference:
    path: str
    sha256: str
    run_id: str
    kind: str
    description: str

    def validate(self) -> list[str]:
        errors: list[str] = []
        errors.extend(str_errors(self.path, "evidence.path"))
        errors.extend(str_errors(self.run_id, "evidence.run_id"))
        errors.extend(str_errors(self.description, "evidence.description"))
        if not isinstance(self.sha256, str) or not SHA256_PATTERN.match(self.sha256):
            errors.append("evidence.sha256: must be a 64-character lowercase hex digest")
        if self.kind not in EVIDENCE_KINDS:
            errors.append(f"evidence.kind: invalid value '{self.kind}'")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "path": self.path, "sha256": self.sha256, "run_id": self.run_id,
            "kind": self.kind, "description": self.description,
        }

    @classmethod
    def from_dict(cls, data: Any) -> "EvidenceReference":
        data = data if isinstance(data, dict) else {}
        return cls(
            path=_get_str(data, "path"), sha256=_get_str(data, "sha256"),
            run_id=_get_str(data, "run_id"), kind=_get_str(data, "kind"),
            description=_get_str(data, "description"),
        )


def evidence_ref_errors(ref: Any, ctx: str) -> list[str]:
    if isinstance(ref, EvidenceReference):
        return [f"{ctx}: {e}" for e in ref.validate()]
    if not isinstance(ref, dict):
        return [f"{ctx}: must be an evidence reference object"]
    return [f"{ctx}: {e}" for e in EvidenceReference.from_dict(ref).validate()]


def evidence_refs_shape_errors(refs: Any, ctx: str, *, allow_empty: bool = False) -> list[str]:
    if not isinstance(refs, list):
        return [f"{ctx}: must be an array of evidence references"]
    if not allow_empty and not refs:
        return [f"{ctx}: at least one evidence reference is required"]
    errors: list[str] = []
    for idx, ref in enumerate(refs):
        errors.extend(evidence_ref_errors(ref, f"{ctx}[{idx}]"))
    return errors


def _resolve_evidence_candidates(ref_path: str, run_id: str, roots: Iterable[Path]) -> list[Path]:
    if not non_empty_str(ref_path) or Path(ref_path).is_absolute():
        return []
    if any(part == ".." for part in Path(ref_path).parts):
        return []
    candidates: list[Path] = []
    for root in roots:
        root_path = Path(root)
        candidates.append(root_path / ref_path)
        if run_id:
            candidates.append(root_path / run_id / ref_path)
            candidates.append(root_path / "artifacts" / "real-device-runs" / run_id / ref_path)
    return candidates


def verify_evidence_refs(refs: Iterable[Any], roots: Iterable[str | Path], *,
                         ctx: str = "evidence_refs", allow_empty: bool = False) -> list[str]:
    """Resolve every reference inside ``roots`` and confirm its exact sha256."""
    ref_list = list(refs)
    errors = evidence_refs_shape_errors(ref_list, ctx, allow_empty=allow_empty)
    if errors:
        return errors
    root_paths = [Path(root).resolve() for root in roots]
    if not root_paths:
        return [f"{ctx}: no evidence roots supplied for hash verification"]
    for idx, raw in enumerate(ref_list):
        ref = raw if isinstance(raw, EvidenceReference) else EvidenceReference.from_dict(raw)
        if Path(ref.path).is_absolute():
            candidate = Path(ref.path).resolve()
        else:
            if any(part == ".." for part in Path(ref.path).parts):
                errors.append(f"{ctx}[{idx}]: path traversal is not allowed: {ref.path}")
                continue
            found: Path | None = None
            # Prefer run-scoped resolution first: multiple bundle roots can share
            # relative evidence paths (e.g. evidence/mandate_extra/...), and a
            # generic root/path probe must not pick another run's file.
            if ref.run_id:
                for root in root_paths:
                    for probe in (
                        (root / ref.run_id / ref.path).resolve(),
                        (root / "artifacts" / "real-device-runs" / ref.run_id / ref.path).resolve(),
                    ):
                        if probe.is_file():
                            found = probe
                            break
                    if found is not None:
                        break
            if found is None:
                for root in root_paths:
                    probe = (root / ref.path).resolve()
                    if probe.is_file():
                        found = probe
                        break
            candidate = found
        if candidate is None:
            errors.append(f"{ctx}[{idx}]: evidence file not found: {ref.path}")
            continue
        if not any(_is_within(candidate, root) for root in root_paths):
            errors.append(f"{ctx}[{idx}]: evidence path escapes evidence roots: {ref.path}")
            continue
        try:
            digest = hashlib.sha256(candidate.read_bytes()).hexdigest()
        except OSError as exc:
            errors.append(f"{ctx}[{idx}]: cannot read evidence file {ref.path}: {exc}")
            continue
        if digest != ref.sha256:
            errors.append(
                f"{ctx}[{idx}]: sha256 mismatch for {ref.path}: expected {ref.sha256}, got {digest}")
    return errors


def _is_within(path: Path, root: Path) -> bool:
    try:
        path.relative_to(root)
        return True
    except ValueError:
        return False


def _token(data: Any, factory: Any) -> Any:
    if isinstance(data, factory):
        return data
    if isinstance(data, dict):
        return factory.from_dict(data)
    return factory.from_dict({})


def _coerce_evidence_refs(data: Any) -> list[EvidenceReference]:
    if not isinstance(data, list):
        return []
    return [item if isinstance(item, EvidenceReference) else EvidenceReference.from_dict(item)
            for item in data]


@dataclass
class EnvironmentFingerprint:
    device_serial: str = ""
    device_model: str = ""
    android_release: str = ""
    sdk_int: int = 0
    refresh_hz: float = 0.0
    resolution: str = ""
    density_dpi: int = 0
    locale: str = ""
    font_scale: float = 0.0
    network_mode: str = ""
    build_variant: str = ""
    compilation_mode: str = ""
    profile_state: str = ""
    instrumentation: InstrumentationKind | str = InstrumentationKind.traced

    def validate(self) -> list[str]:
        errors: list[str] = []
        if self.device_serial != PRIMARY_DEVICE_SERIAL:
            errors.append(
                f"environment.device_serial: must be primary device {PRIMARY_DEVICE_SERIAL} for headline evidence")
        for name in ("device_model", "android_release", "locale", "profile_state"):
            value = getattr(self, name)
            if not non_empty_str(value):
                errors.append(f"environment.{name}: must be a non-empty string")
        if not is_int(self.sdk_int) or self.sdk_int < 1:
            errors.append("environment.sdk_int: must be a positive integer")
        if not is_number(self.refresh_hz) or self.refresh_hz <= 0:
            errors.append("environment.refresh_hz: must be a positive number")
        if not isinstance(self.resolution, str) or not RESOLUTION_PATTERN.match(self.resolution):
            errors.append("environment.resolution: must look like WIDTHxHEIGHT")
        if not is_int(self.density_dpi) or self.density_dpi < 1:
            errors.append("environment.density_dpi: must be a positive integer")
        if not is_number(self.font_scale) or self.font_scale <= 0:
            errors.append("environment.font_scale: must be a positive number")
        if self.network_mode not in NETWORK_MODES:
            errors.append(f"environment.network_mode: invalid value '{self.network_mode}'")
        if self.build_variant not in BUILD_VARIANTS:
            errors.append(f"environment.build_variant: invalid value '{self.build_variant}'")
        if self.compilation_mode not in COMPILATION_MODES:
            errors.append(f"environment.compilation_mode: invalid value '{self.compilation_mode}'")
        errors.extend(enum_errors(self.instrumentation, InstrumentationKind, "environment.instrumentation"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        out["instrumentation"] = _to_enum_value(self.instrumentation)
        return out

    @classmethod
    def from_dict(cls, data: Any) -> "EnvironmentFingerprint":
        data = data if isinstance(data, dict) else {}
        return cls(
            device_serial=_get_str(data, "device_serial"),
            device_model=_get_str(data, "device_model"),
            android_release=_get_str(data, "android_release"),
            sdk_int=_get_int(data, "sdk_int"),
            refresh_hz=_get_number(data, "refresh_hz"),
            resolution=_get_str(data, "resolution"),
            density_dpi=_get_int(data, "density_dpi"),
            locale=_get_str(data, "locale"),
            font_scale=_get_number(data, "font_scale"),
            network_mode=_get_str(data, "network_mode"),
            build_variant=_get_str(data, "build_variant"),
            compilation_mode=_get_str(data, "compilation_mode"),
            profile_state=_get_str(data, "profile_state"),
            instrumentation=_get_str(data, "instrumentation"),
        )


def environment_mismatch_errors(base: EnvironmentFingerprint, after: EnvironmentFingerprint,
                                ctx: str, *, allow_instrumentation_diff: bool = False) -> list[str]:
    errors: list[str] = []
    base_dict = base.to_dict()
    after_dict = after.to_dict()
    for key in sorted(set(base_dict) | set(after_dict)):
        if key == "instrumentation" and allow_instrumentation_diff:
            continue
        if base_dict.get(key) != after_dict.get(key):
            errors.append(f"{ctx}.environment.{key}: cohort mismatch ({base_dict.get(key)!r} != {after_dict.get(key)!r})")
    return errors


@dataclass
class WorkloadSignature:
    workload_id: str = ""
    fixture_version: str = ""
    fixture_routes: list[str] = field(default_factory=list)
    start_state: str = ""
    seed_dataset: dict[str, int] = field(default_factory=dict)
    test_data_id: str = ""
    repetitions: int = 0
    trigger_sequence: list[str] = field(default_factory=list)

    def validate(self) -> list[str]:
        errors: list[str] = []
        for name in ("workload_id", "fixture_version", "test_data_id"):
            if not non_empty_str(getattr(self, name)):
                errors.append(f"workload.{name}: must be a non-empty string")
        if self.start_state not in WORKLOAD_START_STATES:
            errors.append(f"workload.start_state: invalid value '{self.start_state}'")
        if not isinstance(self.fixture_routes, list):
            errors.append("workload.fixture_routes: must be an array")
        else:
            for idx, route in enumerate(self.fixture_routes):
                if not non_empty_str(route):
                    errors.append(f"workload.fixture_routes[{idx}]: must be a non-empty string")
        if not isinstance(self.trigger_sequence, list):
            errors.append("workload.trigger_sequence: must be an array")
        else:
            for idx, action in enumerate(self.trigger_sequence):
                if not non_empty_str(action):
                    errors.append(f"workload.trigger_sequence[{idx}]: must be a non-empty string")
        if not isinstance(self.seed_dataset, dict):
            errors.append("workload.seed_dataset: must be an object")
        else:
            for key, value in self.seed_dataset.items():
                if not non_empty_str(key):
                    errors.append("workload.seed_dataset: keys must be non-empty strings")
                if not is_int(value) or value < 0:
                    errors.append(f"workload.seed_dataset.{key}: must be a non-negative integer")
        if not is_int(self.repetitions) or self.repetitions < 1:
            errors.append("workload.repetitions: must be a positive integer")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "workload_id": self.workload_id, "fixture_version": self.fixture_version,
            "fixture_routes": list(self.fixture_routes), "start_state": self.start_state,
            "seed_dataset": dict(self.seed_dataset), "test_data_id": self.test_data_id,
            "repetitions": self.repetitions, "trigger_sequence": list(self.trigger_sequence),
        }

    @classmethod
    def from_dict(cls, data: Any) -> "WorkloadSignature":
        data = data if isinstance(data, dict) else {}
        seed = _get_dict(data, "seed_dataset")
        return cls(
            workload_id=_get_str(data, "workload_id"),
            fixture_version=_get_str(data, "fixture_version"),
            fixture_routes=[str(x) if isinstance(x, str) else x for x in _get_list(data, "fixture_routes")],
            start_state=_get_str(data, "start_state"),
            seed_dataset={str(k): (v if is_int(v) else 0) for k, v in seed.items()},
            test_data_id=_get_str(data, "test_data_id"),
            repetitions=_get_int(data, "repetitions"),
            trigger_sequence=[str(x) if isinstance(x, str) else x for x in _get_list(data, "trigger_sequence")],
        )

    def matches(self, other: "WorkloadSignature") -> bool:
        return self.to_dict() == other.to_dict()


def workload_mismatch_errors(base: WorkloadSignature, after: WorkloadSignature, ctx: str) -> list[str]:
    base_dict = base.to_dict()
    after_dict = after.to_dict()
    errors: list[str] = []
    for key in sorted(set(base_dict) | set(after_dict)):
        if base_dict.get(key) != after_dict.get(key):
            errors.append(f"{ctx}.workload.{key}: cohort mismatch ({base_dict.get(key)!r} != {after_dict.get(key)!r})")
    return errors


def start_screen_predicate_errors(predicates: Any, ctx: str) -> list[str]:
    if not isinstance(predicates, list) or not predicates:
        return [f"{ctx}: must be a non-empty array of declarative predicates"]
    errors: list[str] = []
    has_foreground = False
    has_marker = False
    for idx, pred in enumerate(predicates):
        if not isinstance(pred, dict):
            errors.append(f"{ctx}[{idx}]: must be an object")
            continue
        kind = pred.get("kind")
        if kind not in SCREEN_PREDICATE_KINDS:
            errors.append(f"{ctx}[{idx}].kind: invalid predicate kind '{kind}'")
            continue
        if kind == "foreground_app":
            has_foreground = True
            package = pred.get("package")
            if package is not None and not non_empty_str(package):
                errors.append(f"{ctx}[{idx}].package: must be a non-empty string when present")
        else:
            has_marker = True
    if not has_foreground:
        errors.append(f"{ctx}: must include a foreground_app predicate")
    if not has_marker:
        errors.append(f"{ctx}: must include at least one expected screen/state marker predicate")
    return errors


# ---------------------------------------------------------------------------
# Measurement entities
# ---------------------------------------------------------------------------

@dataclass
class MeasurementScenario:
    id: str = ""
    opportunity_id: str = ""
    title: str = ""
    trigger_event: str = ""
    completion_event: str = ""
    metric_name: str = ""
    metric_unit: CostUnit | str = CostUnit.ms
    attribution_method: AttributionMethod | str = AttributionMethod.additive_breakdown
    capture_tool: str = ""
    expected_foreground_package: str = ""
    start_screen_predicate: list[dict[str, Any]] = field(default_factory=list)
    workload: WorkloadSignature = field(default_factory=WorkloadSignature)
    min_valid_samples: int = 10
    app_controlled_components: list[str] = field(default_factory=list)
    external_floor_components: list[str] = field(default_factory=list)
    component_tolerance_ratio: float = 0.02
    requires_low_overhead_confirmation: bool = False
    notes: str = ""

    def validate(self) -> list[str]:
        errors: list[str] = []
        errors.extend(id_errors(self.id, "scenario.id"))
        errors.extend(id_errors(self.opportunity_id, "scenario.opportunity_id"))
        for name in ("title", "trigger_event", "completion_event", "metric_name", "capture_tool",
                     "expected_foreground_package"):
            if not non_empty_str(getattr(self, name)):
                errors.append(f"scenario.{name}: must be a non-empty string")
        errors.extend(enum_errors(self.metric_unit, CostUnit, "scenario.metric_unit"))
        errors.extend(enum_errors(self.attribution_method, ATTRIBUTION_METHODS_ENUM, "scenario.attribution_method"))
        errors.extend(start_screen_predicate_errors(self.start_screen_predicate, "scenario.start_screen_predicate"))
        workload = _token(self.workload, WorkloadSignature)
        errors.extend(workload.validate())
        if not is_int(self.min_valid_samples) or self.min_valid_samples < 10:
            errors.append("scenario.min_valid_samples: must be >= 10")
        for list_name in ("app_controlled_components", "external_floor_components"):
            values = getattr(self, list_name)
            if not isinstance(values, list) or not values:
                errors.append(f"scenario.{list_name}: must be a non-empty array")
                continue
            if any(not non_empty_str(v) for v in values):
                errors.append(f"scenario.{list_name}: entries must be non-empty strings")
                continue
            if len(set(values)) != len(values):
                errors.append(f"scenario.{list_name}: duplicate component names are not allowed")
        if isinstance(self.app_controlled_components, list) and isinstance(self.external_floor_components, list):
            overlap = set(self.app_controlled_components) & set(self.external_floor_components)
            if overlap:
                errors.append(f"scenario components: app-controlled and external-floor lists overlap: {sorted(overlap)}")
        if not is_number(self.component_tolerance_ratio) or not (0 <= self.component_tolerance_ratio <= 0.1):
            errors.append("scenario.component_tolerance_ratio: must be between 0 and 0.1")
        if not isinstance(self.requires_low_overhead_confirmation, bool):
            errors.append("scenario.requires_low_overhead_confirmation: must be a boolean")
        return errors

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        out["metric_unit"] = _to_enum_value(self.metric_unit)
        out["attribution_method"] = _to_enum_value(self.attribution_method)
        out["workload"] = _token(self.workload, WorkloadSignature).to_dict()
        out["start_screen_predicate"] = list(self.start_screen_predicate)
        return out

    @classmethod
    def from_dict(cls, data: Any) -> "MeasurementScenario":
        data = data if isinstance(data, dict) else {}
        return cls(
            id=_get_str(data, "id"), opportunity_id=_get_str(data, "opportunity_id"),
            title=_get_str(data, "title"), trigger_event=_get_str(data, "trigger_event"),
            completion_event=_get_str(data, "completion_event"),
            metric_name=_get_str(data, "metric_name"), metric_unit=_get_str(data, "metric_unit"),
            attribution_method=_get_str(data, "attribution_method"),
            capture_tool=_get_str(data, "capture_tool"),
            expected_foreground_package=_get_str(data, "expected_foreground_package"),
            start_screen_predicate=list(_get_list(data, "start_screen_predicate")),
            workload=WorkloadSignature.from_dict(_get_dict(data, "workload")),
            min_valid_samples=_get_int(data, "min_valid_samples"),
            app_controlled_components=_get_list(data, "app_controlled_components"),
            external_floor_components=_get_list(data, "external_floor_components"),
            component_tolerance_ratio=_get_number(data, "component_tolerance_ratio"),
            requires_low_overhead_confirmation=bool(data.get("requires_low_overhead_confirmation", False)),
            notes=_get_str(data, "notes"),
        )


@dataclass
class CaptureValidityRecord:
    capture_id: str = ""
    run_id: str = ""
    scenario_id: str = ""
    opportunity_id: str = ""
    phase: CapturePhase | str = CapturePhase.baseline
    captured_at: str = ""
    device_serial: str = ""
    expected_foreground_package: str = ""
    observed_foreground_package: str = ""
    start_screen_predicate: list[dict[str, Any]] = field(default_factory=list)
    observed_screen_markers: list[str] = field(default_factory=list)
    layout_fingerprint_sha256: str = ""
    result: CaptureResult | str = CaptureResult.valid
    invalid_reason: str = ""
    superseded_by_capture_id: str | None = None
    rerun_of_capture_id: str | None = None
    evidence_refs: list[EvidenceReference] = field(default_factory=list)
    validated_by: str = ""

    def validate(self) -> list[str]:
        errors: list[str] = []
        for name in ("capture_id", "run_id", "scenario_id", "opportunity_id", "device_serial",
                     "expected_foreground_package", "observed_foreground_package", "validated_by"):
            if not non_empty_str(getattr(self, name)):
                errors.append(f"capture.{name}: must be a non-empty string")
        errors.extend(enum_errors(self.phase, CapturePhase, "capture.phase"))
        errors.extend(enum_errors(self.result, CaptureResult, "capture.result"))
        errors.extend(iso_timestamp_errors(self.captured_at, "capture.captured_at"))
        errors.extend(start_screen_predicate_errors(self.start_screen_predicate, "capture.start_screen_predicate"))
        if not isinstance(self.observed_screen_markers, list) or any(
                not non_empty_str(m) for m in self.observed_screen_markers):
            errors.append("capture.observed_screen_markers: must be an array of non-empty strings")
        if self.layout_fingerprint_sha256 and not SHA256_PATTERN.match(str(self.layout_fingerprint_sha256)):
            errors.append("capture.layout_fingerprint_sha256: must be a 64-character lowercase hex digest")
        if self.invalid_reason is None:
            self.invalid_reason = ""
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "capture.evidence_refs"))
        result = _to_enum_value(self.result)
        if result == CaptureResult.valid.value:
            if self.observed_foreground_package != self.expected_foreground_package:
                errors.append("capture: valid capture requires observed foreground package == expected package")
            if not self.observed_screen_markers:
                errors.append("capture.observed_screen_markers: valid capture requires observed screen markers")
            if not SHA256_PATTERN.match(str(self.layout_fingerprint_sha256)):
                errors.append("capture.layout_fingerprint_sha256: valid capture requires a 64-character lowercase hex digest")
            if self.invalid_reason:
                errors.append("capture.invalid_reason: must be empty for a valid capture")
            if self.superseded_by_capture_id not in (None, ""):
                errors.append("capture.superseded_by_capture_id: must be null for a valid capture")
        else:
            if not non_empty_str(self.invalid_reason):
                errors.append("capture.invalid_reason: required when result is not valid")
            if not non_empty_str(self.superseded_by_capture_id):
                errors.append("capture.superseded_by_capture_id: invalid capture must link to a rerun capture")
        if self.rerun_of_capture_id not in (None, "") and not non_empty_str(self.rerun_of_capture_id):
            errors.append("capture.rerun_of_capture_id: must be null or a non-empty capture id")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "capture_id": self.capture_id, "run_id": self.run_id,
            "scenario_id": self.scenario_id, "opportunity_id": self.opportunity_id,
            "phase": _to_enum_value(self.phase), "captured_at": self.captured_at,
            "device_serial": self.device_serial,
            "expected_foreground_package": self.expected_foreground_package,
            "observed_foreground_package": self.observed_foreground_package,
            "start_screen_predicate": list(self.start_screen_predicate),
            "observed_screen_markers": list(self.observed_screen_markers),
            "layout_fingerprint_sha256": self.layout_fingerprint_sha256,
            "result": _to_enum_value(self.result), "invalid_reason": self.invalid_reason,
            "superseded_by_capture_id": self.superseded_by_capture_id,
            "rerun_of_capture_id": self.rerun_of_capture_id,
            "evidence_refs": [ref.to_dict() if isinstance(ref, EvidenceReference) else ref
                              for ref in self.evidence_refs],
            "validated_by": self.validated_by,
        }

    @classmethod
    def from_dict(cls, data: Any) -> "CaptureValidityRecord":
        data = data if isinstance(data, dict) else {}
        return cls(
            capture_id=_get_str(data, "capture_id"), run_id=_get_str(data, "run_id"),
            scenario_id=_get_str(data, "scenario_id"), opportunity_id=_get_str(data, "opportunity_id"),
            phase=_get_str(data, "phase"), captured_at=_get_str(data, "captured_at"),
            device_serial=_get_str(data, "device_serial"),
            expected_foreground_package=_get_str(data, "expected_foreground_package"),
            observed_foreground_package=_get_str(data, "observed_foreground_package"),
            start_screen_predicate=list(_get_list(data, "start_screen_predicate")),
            observed_screen_markers=[str(x) if isinstance(x, str) else "" for x in _get_list(data, "observed_screen_markers")],
            layout_fingerprint_sha256=_get_str(data, "layout_fingerprint_sha256"),
            result=_get_str(data, "result"), invalid_reason=_get_str(data, "invalid_reason"),
            superseded_by_capture_id=_get_optional_str(data, "superseded_by_capture_id"),
            rerun_of_capture_id=_get_optional_str(data, "rerun_of_capture_id"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
            validated_by=_get_str(data, "validated_by"),
        )


@dataclass
class MeasurementSample:
    sample_id: str = ""
    scenario_id: str = ""
    opportunity_id: str = ""
    run_id: str = ""
    phase: MeasurementPhase | str = MeasurementPhase.baseline
    sample_index: int = 0
    recorded_at: str = ""
    build_id: str = ""
    git_commit_or_dirty: str = ""
    environment: EnvironmentFingerprint = field(default_factory=EnvironmentFingerprint)
    workload: WorkloadSignature = field(default_factory=WorkloadSignature)
    capture_id: str = ""
    instrumentation: InstrumentationKind | str = InstrumentationKind.traced
    tag: str = "classification"
    metric_unit: CostUnit | str = CostUnit.ms
    app_controlled: int = 0
    app_controlled_breakdown: dict[str, int] = field(default_factory=dict)
    external_floor: int = 0
    external_floor_breakdown: dict[str, int] = field(default_factory=dict)
    end_to_end: int = 0
    unattributed: int = 0
    dropped_frames: int = 0
    app_frame_work_ms: float = 0.0
    evidence_refs: list[EvidenceReference] = field(default_factory=list)
    note: str = ""

    def validate(self, *, scenario: MeasurementScenario | None = None) -> list[str]:
        errors: list[str] = []
        for name in ("sample_id", "scenario_id", "opportunity_id", "run_id", "build_id",
                     "git_commit_or_dirty", "capture_id"):
            if not non_empty_str(getattr(self, name)):
                errors.append(f"sample.{name}: must be a non-empty string")
        errors.extend(enum_errors(self.phase, MeasurementPhase, "sample.phase"))
        errors.extend(enum_errors(self.instrumentation, InstrumentationKind, "sample.instrumentation"))
        errors.extend(enum_errors(self.metric_unit, CostUnit, "sample.metric_unit"))
        errors.extend(iso_timestamp_errors(self.recorded_at, "sample.recorded_at"))
        if not is_int(self.sample_index) or self.sample_index < 0:
            errors.append("sample.sample_index: must be a non-negative integer")
        env = _token(self.environment, EnvironmentFingerprint)
        errors.extend(env.validate())
        workload = _token(self.workload, WorkloadSignature)
        errors.extend(workload.validate())
        if self.tag not in {"classification", "low_overhead_confirmation"}:
            errors.append(f"sample.tag: invalid value '{self.tag}'")
        phase = _to_enum_value(self.phase)
        instrument = _to_enum_value(self.instrumentation)
        if self.tag == "low_overhead_confirmation":
            if instrument != InstrumentationKind.clean.value:
                errors.append("sample: low_overhead_confirmation tag requires clean instrumentation")
            if phase != MeasurementPhase.low_overhead_confirmation.value:
                errors.append("sample: low_overhead_confirmation tag requires low_overhead_confirmation phase")
        elif phase == MeasurementPhase.low_overhead_confirmation.value:
            errors.append("sample: low_overhead_confirmation phase requires low_overhead_confirmation tag")
        for name in ("app_controlled", "external_floor", "end_to_end", "unattributed"):
            value = getattr(self, name)
            if not is_int(value) or value < 0:
                errors.append(f"sample.{name}: must be a non-negative integer")
        if not is_int(self.dropped_frames) or self.dropped_frames < 0:
            errors.append("sample.dropped_frames: must be a non-negative integer")
        if not is_number(self.app_frame_work_ms) or self.app_frame_work_ms < 0:
            errors.append("sample.app_frame_work_ms: must be a non-negative number")
        errors.extend(self._breakdown_errors(
            self.app_controlled_breakdown, self.app_controlled, "app_controlled",
            scenario.app_controlled_components if scenario else None))
        errors.extend(self._breakdown_errors(
            self.external_floor_breakdown, self.external_floor, "external_floor",
            scenario.external_floor_components if scenario else None))
        tolerance_ratio = scenario.component_tolerance_ratio if scenario else 0.02
        if scenario is not None:
            unit = _to_enum_value(self.metric_unit)
            if unit != _to_enum_value(scenario.metric_unit):
                errors.append(
                    f"sample.metric_unit: '{unit}' does not match scenario unit '{_to_enum_value(scenario.metric_unit)}'")
            if not scenario.workload.matches(workload):
                errors.append("sample.workload: must match scenario workload exactly")
        if all(is_int(v) for v in (self.app_controlled, self.external_floor, self.end_to_end, self.unattributed)):
            tolerance = max(1, round(self.end_to_end * tolerance_ratio))
            reconciled = self.app_controlled + self.external_floor + self.unattributed
            if abs(self.end_to_end - reconciled) > tolerance:
                errors.append(
                    f"sample: end_to_end {self.end_to_end} does not reconcile with app_controlled + external_floor + unattributed ({reconciled}); tolerance {tolerance}")
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "sample.evidence_refs"))
        return errors

    @staticmethod
    def _breakdown_errors(breakdown: Any, declared_total: Any, name: str,
                          expected_components: list[str] | None) -> list[str]:
        if not isinstance(breakdown, dict):
            return [f"sample.{name}_breakdown: must be an object"]
        errors: list[str] = []
        expected = set(expected_components) if expected_components is not None else None
        if expected is not None and set(breakdown) != expected:
            missing = sorted(expected - set(breakdown))
            extra = sorted(set(breakdown) - expected)
            if missing:
                errors.append(f"sample.{name}_breakdown: missing components {missing}")
            if extra:
                errors.append(f"sample.{name}_breakdown: unknown components {extra}")
        for key, value in breakdown.items():
            if not non_empty_str(key):
                errors.append(f"sample.{name}_breakdown: keys must be non-empty strings")
            if not is_int(value) or value < 0:
                errors.append(f"sample.{name}_breakdown.{key}: must be a non-negative integer")
        if is_int(declared_total) and all(is_int(v) for v in breakdown.values()):
            if sum(breakdown.values()) != declared_total:
                errors.append(
                    f"sample.{name}: declared total {declared_total} != breakdown sum {sum(breakdown.values())}")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "sample_id": self.sample_id, "scenario_id": self.scenario_id,
            "opportunity_id": self.opportunity_id, "run_id": self.run_id,
            "phase": _to_enum_value(self.phase), "sample_index": self.sample_index,
            "recorded_at": self.recorded_at, "build_id": self.build_id,
            "git_commit_or_dirty": self.git_commit_or_dirty,
            "environment": _token(self.environment, EnvironmentFingerprint).to_dict(),
            "workload": _token(self.workload, WorkloadSignature).to_dict(),
            "capture_id": self.capture_id,
            "instrumentation": _to_enum_value(self.instrumentation), "tag": self.tag,
            "metric_unit": _to_enum_value(self.metric_unit),
            "app_controlled": self.app_controlled,
            "app_controlled_breakdown": dict(self.app_controlled_breakdown),
            "external_floor": self.external_floor,
            "external_floor_breakdown": dict(self.external_floor_breakdown),
            "end_to_end": self.end_to_end, "unattributed": self.unattributed,
            "dropped_frames": self.dropped_frames, "app_frame_work_ms": self.app_frame_work_ms,
            "evidence_refs": [ref.to_dict() if isinstance(ref, EvidenceReference) else ref
                              for ref in self.evidence_refs],
            "note": self.note,
        }

    @classmethod
    def from_dict(cls, data: Any) -> "MeasurementSample":
        data = data if isinstance(data, dict) else {}
        app_bd = _get_dict(data, "app_controlled_breakdown")
        floor_bd = _get_dict(data, "external_floor_breakdown")
        return cls(
            sample_id=_get_str(data, "sample_id"), scenario_id=_get_str(data, "scenario_id"),
            opportunity_id=_get_str(data, "opportunity_id"), run_id=_get_str(data, "run_id"),
            phase=_get_str(data, "phase"), sample_index=_get_int(data, "sample_index"),
            recorded_at=_get_str(data, "recorded_at"), build_id=_get_str(data, "build_id"),
            git_commit_or_dirty=_get_str(data, "git_commit_or_dirty"),
            environment=EnvironmentFingerprint.from_dict(_get_dict(data, "environment")),
            workload=WorkloadSignature.from_dict(_get_dict(data, "workload")),
            capture_id=_get_str(data, "capture_id"),
            instrumentation=_get_str(data, "instrumentation"), tag=_get_str(data, "tag"),
            metric_unit=_get_str(data, "metric_unit"),
            app_controlled=_get_int(data, "app_controlled"),
            app_controlled_breakdown={str(k): (v if is_int(v) else 0) for k, v in app_bd.items()},
            external_floor=_get_int(data, "external_floor"),
            external_floor_breakdown={str(k): (v if is_int(v) else 0) for k, v in floor_bd.items()},
            end_to_end=_get_int(data, "end_to_end"),
            unattributed=_get_int(data, "unattributed"),
            dropped_frames=_get_int(data, "dropped_frames"),
            app_frame_work_ms=_get_number(data, "app_frame_work_ms"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
            note=_get_str(data, "note"),
        )
