"""Latency measurement models, validation gates, and per-flow scorecard aggregation.

Implements the contracts in ``specs/042-browser-speed-stability-fixes/contracts/``:
``LatencySample`` residual accounting (app-controlled vs external floor), mandatory
``FloorExplanationRecord`` coverage below 50x, failing gating below 10x unless an
approved hard-floor proof exists, and ``ReferenceParityFinding`` audit records.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, datetime
from enum import Enum
import hashlib
from pathlib import Path
from statistics import median
from typing import Any, Iterable


class NavigationTrigger(str, Enum):
    link_tap = "LinkTap"
    in_page_fragment = "InPageFragment"
    address_bar_commit = "AddressBarCommit"
    search_commit = "SearchCommit"
    reload = "Reload"
    back_forward = "BackForward"
    retry_load = "RetryLoad"
    new_tab_open = "NewTabOpen"
    tab_restore = "TabRestore"
    crash_recovery = "CrashRecovery"
    non_page_action = "NonPageAction"


TRIGGER_VALUES = {t.value for t in NavigationTrigger}
FLOW_CLASSES = {
    "empty_start_first_search", "first_use_search", "warm_search",
    "search_from_active_page", "suggestion_history_bookmark", "typed_url",
    "private_search_navigation", "ordinary_page_load", "link_navigation",
    "in_page_anchor", "back_forward", "non_page_link_actions", "hidden_bottom_bar",
}
MODES = {"normal", "private"}
START_STATES = {"empty", "active_page", "restored", "install_update"}
CHECKPOINT_NAMES = {
    "input_acknowledged", "first_visible_feedback", "navigation_started",
    "first_visible_content", "load_complete",
}
CHECKPOINT_SOURCES = {
    "ui_state", "engine_callback", "perfetto_trace", "logcat", "screen_recording",
}
APP_COMPONENTS = (
    "input_handling", "resolution", "commit_dispatch", "session_prep",
    "state_emission", "ui_feedback",
)
FLOOR_COMPONENTS = (
    "network_dns_tls", "server_response", "content_process_startup",
    "render_compositing",
)
PARITY_CLASSIFICATIONS = {"parity_gap", "intentional_deviation", "floor_bound"}
PARITY_ACTIONS = {"planned", "implemented", "rejected"}
TARGET_STATUSES = {"50x_met", "10x_met_with_explanation", "failing"}
APPROVAL_STATUSES = {"pending", "approved", "rejected"}

DEFAULT_COMPONENT_TOLERANCE_NS = 1_000_000  # 1 ms measurement tolerance
DEFAULT_COMPONENT_TOLERANCE_RATIO = 0.02


def _is_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _non_negative_int_errors(value: Any, field_name: str) -> list[str]:
    if not _is_int(value) or value < 0:
        return [f"{field_name}: must be a non-negative integer"]
    return []


def _check_components(components: dict[str, Any], expected: tuple[str, ...], ctx: str) -> list[str]:
    errors: list[str] = []
    if not isinstance(components, dict):
        return [f"{ctx}: expected object"]
    for key in sorted(set(components) - set(expected)):
        errors.append(f"{ctx}: unknown component '{key}'")
    for key in expected:
        if key not in components:
            errors.append(f"{ctx}: missing component '{key}'")
        else:
            errors.extend(_non_negative_int_errors(components[key], f"{ctx}.{key}"))
    return errors


def sha256_file(path: str | Path) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _validate_evidence_refs(refs: Any, ctx: str) -> list[str]:
    if not isinstance(refs, list) or not refs:
        return [f"{ctx}: at least one evidence reference is required"]
    errors: list[str] = []
    for idx, ref in enumerate(refs):
        if not isinstance(ref, dict):
            errors.append(f"{ctx}[{idx}]: evidence reference must be an object with path and sha256")
            continue
        path = ref.get("path")
        digest = ref.get("sha256")
        if not isinstance(path, str) or not path.strip():
            errors.append(f"{ctx}[{idx}].path: must be a non-empty string")
        if not isinstance(digest, str) or len(digest) != 64 or any(c not in "0123456789abcdef" for c in digest.lower()):
            errors.append(f"{ctx}[{idx}].sha256: must be a 64-character hex sha256 hash")
    return errors


@dataclass
class WorkloadScenario:
    id: str
    name: str
    flow_class: str
    mode: str
    start_state: str
    trigger: str
    fixture_endpoint: str
    live_web_url: str | None = None
    repetitions: int = 10
    device_serial: str = ""
    build_id: str = ""
    traced: bool = True

    def validate(self) -> list[str]:
        errors: list[str] = []
        for name in ("id", "name", "device_serial", "build_id"):
            value = getattr(self, name)
            if not isinstance(value, str) or not value.strip():
                errors.append(f"scenario.{name}: must be a non-empty string")
        if self.flow_class not in FLOW_CLASSES:
            errors.append(f"scenario.flow_class: invalid value '{self.flow_class}'")
        if self.mode not in MODES:
            errors.append(f"scenario.mode: invalid value '{self.mode}'")
        if self.start_state not in START_STATES:
            errors.append(f"scenario.start_state: invalid value '{self.start_state}'")
        if self.trigger not in TRIGGER_VALUES:
            errors.append(f"scenario.trigger: invalid value '{self.trigger}'")
        if not isinstance(self.fixture_endpoint, str) or not self.fixture_endpoint.startswith("/"):
            errors.append("scenario.fixture_endpoint: must start with '/'")
        if not _is_int(self.repetitions) or self.repetitions < 1:
            errors.append("scenario.repetitions: must be >= 1")
        if self.live_web_url is not None and not str(self.live_web_url).strip():
            errors.append("scenario.live_web_url: must be null or non-empty")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id, "name": self.name, "flow_class": self.flow_class,
            "mode": self.mode, "start_state": self.start_state, "trigger": self.trigger,
            "fixture_endpoint": self.fixture_endpoint, "live_web_url": self.live_web_url,
            "repetitions": self.repetitions, "device_serial": self.device_serial,
            "build_id": self.build_id, "traced": self.traced,
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "WorkloadScenario":
        return cls(
            id=str(data.get("id", "")), name=str(data.get("name", "")),
            flow_class=str(data.get("flow_class", "")), mode=str(data.get("mode", "")),
            start_state=str(data.get("start_state", "")), trigger=str(data.get("trigger", "")),
            fixture_endpoint=str(data.get("fixture_endpoint", "")),
            live_web_url=data.get("live_web_url"),
            repetitions=data.get("repetitions", 10),
            device_serial=str(data.get("device_serial", "")),
            build_id=str(data.get("build_id", "")), traced=bool(data.get("traced", True)),
        )


@dataclass
class TimingCheckpoint:
    name: str
    timestamp_ns: int
    source: str
    thread: str = "main"

    def validate(self, ctx: str = "checkpoint") -> list[str]:
        errors: list[str] = []
        if self.name not in CHECKPOINT_NAMES:
            errors.append(f"{ctx}.name: invalid checkpoint '{self.name}'")
        errors.extend(_non_negative_int_errors(self.timestamp_ns, f"{ctx}.timestamp_ns"))
        if self.source not in CHECKPOINT_SOURCES:
            errors.append(f"{ctx}.source: invalid source '{self.source}'")
        if not isinstance(self.thread, str) or not self.thread.strip():
            errors.append(f"{ctx}.thread: must be non-empty")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "name": self.name, "timestamp_ns": self.timestamp_ns,
            "source": self.source, "thread": self.thread,
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "TimingCheckpoint":
        return cls(
            name=str(data.get("name", "")), timestamp_ns=int(data.get("timestamp_ns", 0)),
            source=str(data.get("source", "")), thread=str(data.get("thread", "main")),
        )


@dataclass
class LatencySample:
    sample_id: str
    scenario_id: str
    build_id: str
    run_index: int
    device_serial: str
    traced: bool
    app_controlled_ns: dict[str, int]
    external_floor_ns: dict[str, int]
    checkpoints: list[dict[str, Any]] = field(default_factory=list)
    dropped_frames: int = 0
    app_frame_work_ms: float = 0.0
    note: str = ""
    total_wall_clock_ns: int | None = None
    unattributed_ns: int | None = None
    evidence_refs: list[dict[str, str]] = field(default_factory=list)
    run_id: str = ""

    @property
    def app_controlled_total_ns(self) -> int:
        return sum(int(v) for v in self.app_controlled_ns.values())

    @property
    def external_floor_total_ns(self) -> int:
        return sum(int(v) for v in self.external_floor_ns.values())

    def checkpoints_ordered(self) -> list[TimingCheckpoint]:
        parsed = [c if isinstance(c, TimingCheckpoint) else TimingCheckpoint.from_dict(c) for c in self.checkpoints]
        return sorted(parsed, key=lambda c: c.timestamp_ns)

    def effective_total_ns(self) -> int:
        if self.total_wall_clock_ns is not None:
            return int(self.total_wall_clock_ns)
        ordered = self.checkpoints_ordered()
        if len(ordered) >= 2:
            return max(0, ordered[-1].timestamp_ns - ordered[0].timestamp_ns)
        return self.app_controlled_total_ns + self.external_floor_total_ns

    def effective_unattributed_ns(self) -> int:
        if self.unattributed_ns is not None:
            return int(self.unattributed_ns)
        residual = self.effective_total_ns() - self.app_controlled_total_ns - self.external_floor_total_ns
        return max(0, residual)

    def to_dict(self) -> dict[str, Any]:
        return {
            "sample_id": self.sample_id, "scenario_id": self.scenario_id,
            "build_id": self.build_id, "run_index": self.run_index,
            "device_serial": self.device_serial, "traced": self.traced,
            "run_id": self.run_id,
            "app_controlled_ns": dict(self.app_controlled_ns),
            "external_floor_ns": dict(self.external_floor_ns),
            "total_wall_clock_ns": self.effective_total_ns(),
            "unattributed_ns": self.effective_unattributed_ns(),
            "checkpoints": [
                c.to_dict() if isinstance(c, TimingCheckpoint) else dict(c) for c in self.checkpoints
            ],
            "dropped_frames": self.dropped_frames,
            "app_frame_work_ms": self.app_frame_work_ms,
            "note": self.note,
            "evidence_refs": list(self.evidence_refs),
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "LatencySample":
        return cls(
            sample_id=str(data.get("sample_id", "")),
            scenario_id=str(data.get("scenario_id", "")),
            build_id=str(data.get("build_id", "")),
            run_index=int(data.get("run_index", 0)),
            device_serial=str(data.get("device_serial", "")),
            traced=bool(data.get("traced", False)),
            app_controlled_ns={k: int(v) for k, v in (data.get("app_controlled_ns") or {}).items()},
            external_floor_ns={k: int(v) for k, v in (data.get("external_floor_ns") or {}).items()},
            checkpoints=list(data.get("checkpoints") or []),
            dropped_frames=int(data.get("dropped_frames", 0)),
            app_frame_work_ms=float(data.get("app_frame_work_ms", 0.0)),
            note=str(data.get("note", "")),
            total_wall_clock_ns=data.get("total_wall_clock_ns"),
            unattributed_ns=data.get("unattributed_ns"),
            evidence_refs=list(data.get("evidence_refs") or []),
            run_id=str(data.get("run_id", "")),
        )

    def validate(self, *, require_evidence: bool = True) -> list[str]:
        errors: list[str] = []
        for name in ("sample_id", "scenario_id", "build_id", "device_serial"):
            if not isinstance(getattr(self, name), str) or not getattr(self, name).strip():
                errors.append(f"sample.{name}: must be a non-empty string")
        if not _is_int(self.run_index) or self.run_index < 0:
            errors.append("sample.run_index: must be a non-negative integer")
        errors.extend(_check_components(self.app_controlled_ns, APP_COMPONENTS, "sample.app_controlled"))
        errors.extend(_check_components(self.external_floor_ns, FLOOR_COMPONENTS, "sample.external_floor"))
        errors.extend(_non_negative_int_errors(self.dropped_frames, "sample.dropped_frames"))
        if not isinstance(self.app_frame_work_ms, (int, float)) or self.app_frame_work_ms < 0:
            errors.append("sample.app_frame_work_ms: must be non-negative")
        if self.total_wall_clock_ns is not None:
            errors.extend(_non_negative_int_errors(self.total_wall_clock_ns, "sample.total_wall_clock_ns"))
        if self.unattributed_ns is not None:
            errors.extend(_non_negative_int_errors(self.unattributed_ns, "sample.unattributed_ns"))
        checkpoint_objs: list[TimingCheckpoint] = []
        if not isinstance(self.checkpoints, list) or not self.checkpoints:
            errors.append("sample.checkpoints: at least one checkpoint is required")
        else:
            for idx, raw in enumerate(self.checkpoints):
                cp = raw if isinstance(raw, TimingCheckpoint) else TimingCheckpoint.from_dict(raw)
                errors.extend(cp.validate(f"sample.checkpoints[{idx}]"))
                checkpoint_objs.append(cp)
            timestamps = [cp.timestamp_ns for cp in checkpoint_objs]
            if timestamps != sorted(timestamps):
                errors.append("sample.checkpoints: timestamps must be non-decreasing in the recorded order")
        if require_evidence:
            errors.extend(_validate_evidence_refs(self.evidence_refs, "sample.evidence_refs"))

        app_total = self.app_controlled_total_ns
        floor_total = self.external_floor_total_ns
        total = self.effective_total_ns()
        accounted = app_total + floor_total
        tolerance = max(
            DEFAULT_COMPONENT_TOLERANCE_NS,
            int(round(total * DEFAULT_COMPONENT_TOLERANCE_RATIO)),
        )
        if accounted > total + tolerance:
            errors.append(
                "sample.component_sum: app_controlled + external_floor exceeds total wall-clock tolerance"
            )
        if self.unattributed_ns is not None:
            explicit_total = accounted + self.unattributed_ns
            if abs(explicit_total - total) > tolerance:
                errors.append("sample.unattributed_ns: components + unattributed must equal total wall-clock")
        if self.total_wall_clock_ns is not None and checkpoint_objs:
            span = max(0, max(c.timestamp_ns for c in checkpoint_objs) - min(c.timestamp_ns for c in checkpoint_objs))
            if abs(span - self.total_wall_clock_ns) > tolerance and span > 0:
                errors.append("sample.total_wall_clock_ns: must match checkpoint span within tolerance")
        return errors


@dataclass
class FloorExplanationRecord:
    scenario_id: str
    flow_class: str
    baseline_median_app_controlled_ns: int
    after_median_app_controlled_ns: int
    total_wall_clock_multiplier: float
    target_status: str
    external_floor_breakdown: list[dict[str, Any]]
    reference_browser_behavior_evidence: list[str]
    rejected_alternatives: list[dict[str, Any]]
    remaining_app_owned_work: list[str]
    approval_status: str
    author: str
    date: str
    hard_floor_proof_ref: str | None = None
    app_multiplier_override: float | None = None
    baseline_median_wall_clock_ns: int | None = None
    after_median_wall_clock_ns: int | None = None

    @property
    def app_multiplier(self) -> float:
        if self.app_multiplier_override is not None:
            return float(self.app_multiplier_override)
        if self.after_median_app_controlled_ns <= 0:
            return float("inf")
        return self.baseline_median_app_controlled_ns / self.after_median_app_controlled_ns

    @property
    def has_approved_hard_floor_proof(self) -> bool:
        return bool(self.hard_floor_proof_ref and str(self.hard_floor_proof_ref).strip()) and self.approval_status == "approved"

    def validate(self) -> list[str]:
        errors: list[str] = []
        for name in ("scenario_id", "author", "date"):
            if not isinstance(getattr(self, name), str) or not getattr(self, name).strip():
                errors.append(f"floor.{name}: must be a non-empty string")
        if self.flow_class not in FLOW_CLASSES:
            errors.append(f"floor.flow_class: invalid value '{self.flow_class}'")
        errors.extend(_non_negative_int_errors(self.baseline_median_app_controlled_ns, "floor.baseline_median_app_controlled_ns"))
        errors.extend(_non_negative_int_errors(self.after_median_app_controlled_ns, "floor.after_median_app_controlled_ns"))
        if self.baseline_median_app_controlled_ns <= 0 or self.after_median_app_controlled_ns <= 0:
            errors.append("floor.medians: baseline and after values must be positive")
        if self.app_multiplier_override is not None and self.app_multiplier_override <= 0:
            errors.append("floor.app_multiplier: must be positive")
        if not isinstance(self.total_wall_clock_multiplier, (int, float)) or self.total_wall_clock_multiplier <= 0:
            errors.append("floor.total_wall_clock_multiplier: must be positive")
        if self.target_status not in TARGET_STATUSES:
            errors.append(f"floor.target_status: invalid value '{self.target_status}'")
        if self.approval_status not in APPROVAL_STATUSES:
            errors.append(f"floor.approval_status: invalid value '{self.approval_status}'")
        if not isinstance(self.external_floor_breakdown, list) or not self.external_floor_breakdown:
            errors.append("floor.external_floor_breakdown: measured floor evidence is required")
        else:
            for idx, entry in enumerate(self.external_floor_breakdown):
                ctx = f"floor.external_floor_breakdown[{idx}]"
                if not isinstance(entry, dict):
                    errors.append(f"{ctx}: must be an object")
                    continue
                component = entry.get("component")
                if not isinstance(component, str) or not component.strip():
                    errors.append(f"{ctx}.component: must be non-empty")
                measured = entry.get("measured_ns")
                if not _is_int(measured) or measured < 0:
                    errors.append(f"{ctx}.measured_ns: must be a non-negative integer")
                if not isinstance(entry.get("evidence_ref"), str) or not str(entry.get("evidence_ref")).strip():
                    errors.append(f"{ctx}.evidence_ref: measured floor evidence is required")
        if not isinstance(self.reference_browser_behavior_evidence, list) or not self.reference_browser_behavior_evidence:
            errors.append("floor.reference_browser_behavior_evidence: must be non-empty")
        elif any(not isinstance(x, str) or not x.strip() for x in self.reference_browser_behavior_evidence):
            errors.append("floor.reference_browser_behavior_evidence: entries must be non-empty strings")
        if not isinstance(self.rejected_alternatives, list) or not self.rejected_alternatives:
            errors.append("floor.rejected_alternatives: at least one rejected alternative is required")
        else:
            for idx, entry in enumerate(self.rejected_alternatives):
                if not isinstance(entry, dict) or not str(entry.get("option", "")).strip() or not str(entry.get("reason", "")).strip():
                    errors.append(f"floor.rejected_alternatives[{idx}]: requires option and reason")
        if not isinstance(self.remaining_app_owned_work, list):
            errors.append("floor.remaining_app_owned_work: must be an array")
        elif any(not isinstance(x, str) or not x.strip() for x in self.remaining_app_owned_work):
            errors.append("floor.remaining_app_owned_work: entries must be non-empty strings")
        if self.hard_floor_proof_ref is not None and not str(self.hard_floor_proof_ref).strip():
            errors.append("floor.hard_floor_proof_ref: must be null or a non-empty reference")
        if not isinstance(self.date, str) or not self.date.strip():
            errors.append("floor.date: must be an ISO date string")
        else:
            try:
                date.fromisoformat(self.date)
            except ValueError:
                errors.append("floor.date: must be an ISO date (YYYY-MM-DD)")

        multiplier = self.app_multiplier
        if multiplier < 50 and self.target_status == "50x_met":
            errors.append("floor.target_status: 50x_met requires app_multiplier >= 50x")
        if multiplier < 10:
            if not self.has_approved_hard_floor_proof:
                if self.target_status != "failing":
                    errors.append("floor.target_status: below 10x must be 'failing' without an approved hard-floor proof")
                errors.append("floor.hard_floor_proof: below 10x requires an approved hard_floor_proof_ref")
        elif multiplier < 50:
            if self.target_status == "failing" and not self.has_approved_hard_floor_proof:
                # Failing is a legal explicit status but a 10x+ flow should normally use explanation status.
                pass
        if multiplier >= 50 and self.target_status != "50x_met":
            errors.append("floor.target_status: app_multiplier >= 50x should use '50x_met'")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "scenario_id": self.scenario_id, "flow_class": self.flow_class,
            "baseline_median_app_controlled_ns": self.baseline_median_app_controlled_ns,
            "after_median_app_controlled_ns": self.after_median_app_controlled_ns,
            "app_multiplier": self.app_multiplier,
            "total_wall_clock_multiplier": self.total_wall_clock_multiplier,
            "target_status": self.target_status,
            "external_floor_breakdown": list(self.external_floor_breakdown),
            "reference_browser_behavior_evidence": list(self.reference_browser_behavior_evidence),
            "rejected_alternatives": list(self.rejected_alternatives),
            "remaining_app_owned_work": list(self.remaining_app_owned_work),
            "hard_floor_proof_ref": self.hard_floor_proof_ref,
            "approval_status": self.approval_status,
            "author": self.author, "date": self.date,
            "baseline_median_wall_clock_ns": self.baseline_median_wall_clock_ns,
            "after_median_wall_clock_ns": self.after_median_wall_clock_ns,
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "FloorExplanationRecord":
        return cls(
            scenario_id=str(data.get("scenario_id", "")),
            flow_class=str(data.get("flow_class", "")),
            baseline_median_app_controlled_ns=int(data.get("baseline_median_app_controlled_ns", 0)),
            after_median_app_controlled_ns=int(data.get("after_median_app_controlled_ns", 0)),
            total_wall_clock_multiplier=float(data.get("total_wall_clock_multiplier", 0.0)),
            target_status=str(data.get("target_status", "failing")),
            external_floor_breakdown=list(data.get("external_floor_breakdown") or []),
            reference_browser_behavior_evidence=list(data.get("reference_browser_behavior_evidence") or []),
            rejected_alternatives=list(data.get("rejected_alternatives") or []),
            remaining_app_owned_work=list(data.get("remaining_app_owned_work") or []),
            hard_floor_proof_ref=data.get("hard_floor_proof_ref"),
            approval_status=str(data.get("approval_status", "pending")),
            author=str(data.get("author", "")), date=str(data.get("date", "")),
            app_multiplier_override=data.get("app_multiplier"),
            baseline_median_wall_clock_ns=data.get("baseline_median_wall_clock_ns"),
            after_median_wall_clock_ns=data.get("after_median_wall_clock_ns"),
        )


@dataclass
class ReferenceParityFinding:
    id: str
    area: str
    reference_file_and_symbol: str
    observed_reference_behavior: str
    oops_file_and_symbol: str
    observed_oops_behavior: str
    classification: str
    action: str
    rationale: str
    linked_tasks_and_evidence: list[str] = field(default_factory=list)

    def validate(self) -> list[str]:
        errors: list[str] = []
        for name in (
            "id", "area", "reference_file_and_symbol", "observed_reference_behavior",
            "oops_file_and_symbol", "observed_oops_behavior", "rationale",
        ):
            value = getattr(self, name)
            if not isinstance(value, str) or not value.strip():
                errors.append(f"finding.{name}: must be a non-empty string")
        if self.classification not in PARITY_CLASSIFICATIONS:
            errors.append(f"finding.classification: invalid value '{self.classification}'")
        if self.action not in PARITY_ACTIONS:
            errors.append(f"finding.action: invalid value '{self.action}'")
        if not isinstance(self.linked_tasks_and_evidence, list) or not self.linked_tasks_and_evidence:
            errors.append("finding.linked_tasks_and_evidence: at least one task/evidence link is required")
        elif any(not isinstance(x, str) or not x.strip() for x in self.linked_tasks_and_evidence):
            errors.append("finding.linked_tasks_and_evidence: entries must be non-empty strings")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id, "area": self.area,
            "reference_file_and_symbol": self.reference_file_and_symbol,
            "observed_reference_behavior": self.observed_reference_behavior,
            "oops_file_and_symbol": self.oops_file_and_symbol,
            "observed_oops_behavior": self.observed_oops_behavior,
            "classification": self.classification, "action": self.action,
            "rationale": self.rationale,
            "linked_tasks_and_evidence": list(self.linked_tasks_and_evidence),
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any]) -> "ReferenceParityFinding":
        return cls(
            id=str(data.get("id", "")), area=str(data.get("area", "")),
            reference_file_and_symbol=str(data.get("reference_file_and_symbol", "")),
            observed_reference_behavior=str(data.get("observed_reference_behavior", "")),
            oops_file_and_symbol=str(data.get("oops_file_and_symbol", "")),
            observed_oops_behavior=str(data.get("observed_oops_behavior", "")),
            classification=str(data.get("classification", "")),
            action=str(data.get("action", "")),
            rationale=str(data.get("rationale", "")),
            linked_tasks_and_evidence=list(data.get("linked_tasks_and_evidence") or []),
        )


@dataclass
class VerificationEvidenceBundle:
    run_id: str
    timestamp: str
    build_id: str
    version: str
    device_metadata: dict[str, Any]
    fixture_version: str
    scenarios: list[Any] = field(default_factory=list)
    summary_metrics: list[Any] = field(default_factory=list)
    floor_explanations: list[Any] = field(default_factory=list)
    recordings: list[Any] = field(default_factory=list)
    traces: list[Any] = field(default_factory=list)
    screenshots: list[Any] = field(default_factory=list)
    layout_snapshots: list[Any] = field(default_factory=list)
    logs: list[Any] = field(default_factory=list)
    guardrail_results: str = "passed"
    private_isolation_result: str = ""
    motion_review_result: str = ""

    def validate(self) -> list[str]:
        errors: list[str] = []
        for name in ("run_id", "timestamp", "build_id", "version", "fixture_version", "private_isolation_result", "motion_review_result"):
            value = getattr(self, name)
            if not isinstance(value, str) or not value.strip():
                errors.append(f"bundle.{name}: must be a non-empty string")
        if not isinstance(self.device_metadata, dict) or not self.device_metadata:
            errors.append("bundle.device_metadata: must be a non-empty object")
        if self.guardrail_results not in {"passed", "failed"}:
            errors.append("bundle.guardrail_results: must be 'passed' or 'failed'")
        if not isinstance(self.scenarios, list) or not self.scenarios:
            errors.append("bundle.scenarios: must be non-empty")
        else:
            for idx, scenario in enumerate(self.scenarios):
                if isinstance(scenario, WorkloadScenario):
                    errors.extend(scenario.validate())
                elif isinstance(scenario, dict):
                    errors.extend(WorkloadScenario.from_dict(scenario).validate())
                else:
                    errors.append(f"bundle.scenarios[{idx}]: must be WorkloadScenario or object")
        for field_name in ("recordings", "traces", "screenshots", "layout_snapshots", "logs"):
            value = getattr(self, field_name)
            if not isinstance(value, list):
                errors.append(f"bundle.{field_name}: must be an array")
        for idx, record in enumerate(self.floor_explanations):
            rec = record if isinstance(record, FloorExplanationRecord) else FloorExplanationRecord.from_dict(record)
            errors.extend(f"floor_explanations[{idx}]: {e}" for e in rec.validate())
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "run_id": self.run_id, "timestamp": self.timestamp,
            "build_id": self.build_id, "version": self.version,
            "device_metadata": self.device_metadata,
            "fixture_version": self.fixture_version,
            "scenarios": [s.to_dict() if isinstance(s, WorkloadScenario) else s for s in self.scenarios],
            "summary_metrics": list(self.summary_metrics),
            "floor_explanations": [
                r.to_dict() if isinstance(r, FloorExplanationRecord) else r for r in self.floor_explanations
            ],
            "recordings": list(self.recordings), "traces": list(self.traces),
            "screenshots": list(self.screenshots),
            "layout_snapshots": list(self.layout_snapshots),
            "logs": list(self.logs), "guardrail_results": self.guardrail_results,
            "private_isolation_result": self.private_isolation_result,
            "motion_review_result": self.motion_review_result,
        }


# ---------------------------------------------------------------------------
# Scorecard aggregation (US4)
# ---------------------------------------------------------------------------

def percentile(values: list[float], fraction: float) -> float:
    """Canonical nearest-rank percentile helper shared by 042 and 043 tooling."""
    if not values:
        return 0.0
    ordered = sorted(values)
    if len(ordered) == 1:
        return float(ordered[0])
    index = min(len(ordered) - 1, max(0, int(round((len(ordered) - 1) * fraction))))
    return float(ordered[index])


def _percentile(values: list[float], fraction: float) -> float:
    return percentile(values, fraction)


def compute_aggregates(samples: Iterable[LatencySample]) -> dict[str, Any]:
    items = list(samples)
    if not items:
        return {"count": 0, "median_app_controlled_ns": 0, "p90_app_controlled_ns": 0,
                "median_external_floor_ns": 0, "p90_external_floor_ns": 0,
                "median_wall_clock_ns": 0, "p90_wall_clock_ns": 0}
    app = [float(s.app_controlled_total_ns) for s in items]
    floor = [float(s.external_floor_total_ns) for s in items]
    total = [float(s.effective_total_ns()) for s in items]
    return {
        "count": len(items),
        "median_app_controlled_ns": int(median(app)),
        "p90_app_controlled_ns": int(_percentile(app, 0.9)),
        "median_external_floor_ns": int(median(floor)),
        "p90_external_floor_ns": int(_percentile(floor, 0.9)),
        "median_wall_clock_ns": int(median(total)),
        "p90_wall_clock_ns": int(_percentile(total, 0.9)),
    }


def _sample_scenario_id(sample: LatencySample | dict[str, Any]) -> str:
    return sample.scenario_id if isinstance(sample, LatencySample) else str(sample.get("scenario_id", ""))


def _sample_flow_class(sample: LatencySample | dict[str, Any], scenarios: dict[str, WorkloadScenario]) -> str:
    sid = _sample_scenario_id(sample)
    scenario = scenarios.get(sid)
    if scenario is not None:
        return scenario.flow_class
    if isinstance(sample, dict):
        return str(sample.get("flow_class") or sid)
    return sid


def group_samples_by_flow(
    samples: Iterable[LatencySample | dict[str, Any]],
    scenarios: Iterable[WorkloadScenario] | None = None,
) -> dict[str, list[LatencySample]]:
    scenario_map = {s.id: s for s in (scenarios or [])}
    grouped: dict[str, list[LatencySample]] = {}
    for raw in samples:
        sample = raw if isinstance(raw, LatencySample) else LatencySample.from_dict(raw)
        flow = _sample_flow_class(raw, scenario_map)
        grouped.setdefault(flow, []).append(sample)
    return grouped


def build_floor_explanation_from_dict(data: dict[str, Any] | None) -> FloorExplanationRecord | None:
    if data is None:
        return None
    if isinstance(data, FloorExplanationRecord):
        return data
    return FloorExplanationRecord.from_dict(data)


def build_latency_scorecard(
    baseline_samples: Iterable[LatencySample | dict[str, Any]],
    after_samples: Iterable[LatencySample | dict[str, Any]],
    floor_explanations: Iterable[FloorExplanationRecord | dict[str, Any]] | None = None,
    scenarios: Iterable[WorkloadScenario] | None = None,
    baseline_build: str = "w0",
    after_build: str = "after",
) -> dict[str, Any]:
    """Build a per-flow honest speed scorecard with app-vs-floor attribution.

    External floor time is never folded into the app-controlled multiplier.
    """
    scenario_list = list(scenarios or [])
    baseline_flows = group_samples_by_flow(baseline_samples, scenario_list)
    after_flows = group_samples_by_flow(after_samples, scenario_list)
    explanation_records = [build_floor_explanation_from_dict(e) for e in (floor_explanations or [])]
    explanations: dict[str, FloorExplanationRecord] = {
        r.scenario_id: r for r in explanation_records if r is not None
    }
    # Also index explanations by flow_class when scenario_id matches flow class alias.
    scenario_to_flow = {s.id: s.flow_class for s in scenario_list}
    flow_to_ids: dict[str, set[str]] = {}
    for sid, flow in scenario_to_flow.items():
        flow_to_ids.setdefault(flow, set()).add(sid)

    def find_explanation(flow: str, scenario_ids: set[str]) -> FloorExplanationRecord | None:
        for sid in scenario_ids:
            if sid in explanations:
                return explanations[sid]
        return explanations.get(flow)

    rows: list[dict[str, Any]] = []
    validation_errors: list[str] = []
    all_flows = sorted(set(baseline_flows) | set(after_flows))
    for flow in all_flows:
        base = compute_aggregates(baseline_flows.get(flow, []))
        aft = compute_aggregates(after_flows.get(flow, []))
        app_multiplier = (
            base["median_app_controlled_ns"] / aft["median_app_controlled_ns"]
            if aft["median_app_controlled_ns"] > 0 else 0.0
        )
        wall_multiplier = (
            base["median_wall_clock_ns"] / aft["median_wall_clock_ns"]
            if aft["median_wall_clock_ns"] > 0 else 0.0
        )
        scenario_ids = set()
        for sample in baseline_flows.get(flow, []) + after_flows.get(flow, []):
            scenario_ids.add(sample.scenario_id)
        scenario_ids |= flow_to_ids.get(flow, set())
        record = find_explanation(flow, scenario_ids)
        record_errors = record.validate() if record is not None else []
        if app_multiplier >= 50.0:
            status = "50x_met"
            if record is not None and record_errors:
                validation_errors.extend(f"{flow}: {e}" for e in record_errors)
        elif app_multiplier >= 10.0:
            if record is None:
                status = "failing"
                validation_errors.append(f"{flow}: below 50x ({app_multiplier:.2f}x) requires FloorExplanationRecord")
            elif record_errors:
                status = "failing"
                validation_errors.extend(f"{flow}: {e}" for e in record_errors)
            else:
                status = "10x_met_with_explanation" if record.target_status != "failing" else "failing"
        else:
            if record is not None and record.has_approved_hard_floor_proof and not record_errors:
                status = record.target_status if record.target_status != "50x_met" else "10x_met_with_explanation"
            else:
                status = "failing"
                if record is None:
                    validation_errors.append(f"{flow}: below 10x ({app_multiplier:.2f}x) is failing without approved hard-floor proof")
                else:
                    validation_errors.extend(f"{flow}: {e}" for e in record_errors)
        rows.append({
            "flow_class": flow,
            "scenario_ids": sorted(scenario_ids),
            "baseline_build": baseline_build,
            "after_build": after_build,
            "baseline": base,
            "after": aft,
            "app_controlled_multiplier": app_multiplier,
            "total_wall_clock_multiplier": wall_multiplier,
            "status": status,
            "floor_explanation": record.to_dict() if record is not None else None,
            "floor_explanation_required": app_multiplier < 50.0,
            "floor_explanation_valid": bool(record is not None and not record_errors),
        })
    return {
        "baseline_build": baseline_build,
        "after_build": after_build,
        "flows": rows,
        "validation_errors": validation_errors,
        "valid": not validation_errors,
        "floor_explanations": [r.to_dict() for r in explanation_records if r is not None],
    }


def render_scorecard_markdown(scorecard: dict[str, Any]) -> str:
    lines = [
        "## Latency Scorecard",
        "",
        f"- Baseline build: `{scorecard.get('baseline_build')}`",
        f"- After build: `{scorecard.get('after_build')}`",
        f"- Valid: `{scorecard.get('valid')}`",
        "",
        "| Flow | Baseline app median (ms) | After app median (ms) | App multiplier | Wall multiplier | Floor median (ms) | Status | Floor explanation |",
        "| --- | --- | --- | --- | --- | --- | --- | --- |",
    ]
    for row in scorecard.get("flows", []):
        base = row["baseline"]
        aft = row["after"]
        explanation = "yes" if row.get("floor_explanation_valid") else ("required" if row.get("floor_explanation_required") else "n/a")
        lines.append(
            f"| {row['flow_class']} | {base['median_app_controlled_ns'] / 1e6:.3f} | "
            f"{aft['median_app_controlled_ns'] / 1e6:.3f} | {row['app_controlled_multiplier']:.2f}x | "
            f"{row['total_wall_clock_multiplier']:.2f}x | {base['median_external_floor_ns'] / 1e6:.3f} | "
            f"{row['status']} | {explanation} |"
        )
    if not scorecard.get("flows"):
        lines.append("| _none recorded_ | | | | | | | |")
    errors = scorecard.get("validation_errors") or []
    if errors:
        lines += ["", "### Scorecard validation errors", ""]
        lines.extend(f"- {err}" for err in errors)
    lines.append("")
    return "\n".join(lines)
