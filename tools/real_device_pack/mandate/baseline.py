"""Baseline aggregation and BaselineRecord validation for 043."""

from __future__ import annotations

from dataclasses import dataclass, field
from decimal import Decimal, ROUND_HALF_UP
from statistics import median
from typing import Any, Iterable

from ..latency import percentile
from .models import (
    CaptureResult, CostUnit, EvidenceReference, EnvironmentFingerprint,
    MeasurementPhase, MeasurementSample, WorkloadSignature,
    _coerce_evidence_refs, _get_dict, _get_int, _get_list, _get_number,
    _get_str, _to_enum_value, _token, enum_errors, evidence_refs_shape_errors,
    id_errors, is_int, is_number, iso_timestamp_errors,
    non_empty_list_str_errors, non_empty_str,
)

# ---------------------------------------------------------------------------
# Aggregation & BaselineRecord
# ---------------------------------------------------------------------------

def canonical_median_int(values: Iterable[int]) -> int:
    """Median rounded half away from zero to an integer."""
    items = list(values)
    if not items:
        return 0
    raw = median(items)
    return int(Decimal(str(raw)).quantize(Decimal("1"), rounding=ROUND_HALF_UP))


def canonical_p90_int(values: Iterable[int]) -> int:
    items = list(values)
    if not items:
        return 0
    return int(round(percentile([float(v) for v in items], 0.9)))


def aggregate_samples(samples: Iterable[MeasurementSample]) -> dict[str, int]:
    items = list(samples)
    if not items:
        return {
            "count": 0, "median_app_controlled": 0, "p90_app_controlled": 0,
            "median_end_to_end": 0, "p90_end_to_end": 0,
        }
    app = [int(s.app_controlled) for s in items]
    e2e = [int(s.end_to_end) for s in items]
    return {
        "count": len(items),
        "median_app_controlled": canonical_median_int(app),
        "p90_app_controlled": canonical_p90_int(app),
        "median_end_to_end": canonical_median_int(e2e),
        "p90_end_to_end": canonical_p90_int(e2e),
    }


@dataclass
class BaselineRecord:
    id: str = ""
    opportunity_id: str = ""
    scenario_id: str = ""
    run_id: str = ""
    build_id: str = ""
    git_commit_or_dirty: str = ""
    captured_at: str = ""
    environment: EnvironmentFingerprint = field(default_factory=EnvironmentFingerprint)
    workload: WorkloadSignature = field(default_factory=WorkloadSignature)
    metric_unit: CostUnit | str = CostUnit.ms
    valid_sample_count: int = 0
    sample_ids: list[str] = field(default_factory=list)
    capture_ids: list[str] = field(default_factory=list)
    median_app_controlled: int = 0
    p90_app_controlled: int = 0
    median_end_to_end: int = 0
    p90_end_to_end: int = 0
    median_external_floor: int = 0
    controlled_share: float = 0.0
    baseline_resolution: str = "measured"
    evidence_refs: list[EvidenceReference] = field(default_factory=list)
    notes: str = ""

    def validate(self) -> list[str]:
        errors: list[str] = []
        errors.extend(id_errors(self.id, "baseline.id"))
        for name in ("opportunity_id", "scenario_id", "run_id", "build_id", "git_commit_or_dirty"):
            if not non_empty_str(getattr(self, name)):
                errors.append(f"baseline.{name}: must be a non-empty string")
        errors.extend(iso_timestamp_errors(self.captured_at, "baseline.captured_at"))
        errors.extend(_token(self.environment, EnvironmentFingerprint).validate())
        errors.extend(_token(self.workload, WorkloadSignature).validate())
        errors.extend(enum_errors(self.metric_unit, CostUnit, "baseline.metric_unit"))
        if not is_int(self.valid_sample_count) or self.valid_sample_count < 10:
            errors.append("baseline.valid_sample_count: must be >= 10")
        errors.extend(non_empty_list_str_errors(self.sample_ids, "baseline.sample_ids"))
        errors.extend(non_empty_list_str_errors(self.capture_ids, "baseline.capture_ids"))
        if len(set(self.sample_ids)) != len(self.sample_ids):
            errors.append("baseline.sample_ids: must be unique")
        if len(set(self.capture_ids)) != len(self.capture_ids):
            errors.append("baseline.capture_ids: must be unique")
        for name in ("median_app_controlled", "p90_app_controlled", "median_end_to_end",
                     "p90_end_to_end", "median_external_floor"):
            value = getattr(self, name)
            if not is_int(value) or value < 0:
                errors.append(f"baseline.{name}: must be a non-negative integer")
        if is_int(self.median_end_to_end) and is_int(self.median_app_controlled):
            if self.median_end_to_end < self.median_app_controlled:
                errors.append("baseline: median_end_to_end must be >= median_app_controlled")
            expected_share = (self.median_app_controlled / self.median_end_to_end) if self.median_end_to_end > 0 else 0.0
            if not is_number(self.controlled_share) or abs(self.controlled_share - expected_share) > 1e-6:
                errors.append(
                    f"baseline.controlled_share: must equal median_app_controlled / median_end_to_end ({expected_share:.6f})")
        if self.baseline_resolution not in {"measured", "negligible_below_resolution"}:
            errors.append(f"baseline.baseline_resolution: invalid value '{self.baseline_resolution}'")
        if self.baseline_resolution == "negligible_below_resolution" and self.median_end_to_end != 0:
            errors.append("baseline: negligible_below_resolution requires median_end_to_end == 0")
        if self.median_end_to_end == 0 and self.baseline_resolution != "negligible_below_resolution":
            errors.append("baseline: zero median_end_to_end requires baseline_resolution == negligible_below_resolution")
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "baseline.evidence_refs"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id, "opportunity_id": self.opportunity_id, "scenario_id": self.scenario_id,
            "run_id": self.run_id, "build_id": self.build_id,
            "git_commit_or_dirty": self.git_commit_or_dirty, "captured_at": self.captured_at,
            "environment": _token(self.environment, EnvironmentFingerprint).to_dict(),
            "workload": _token(self.workload, WorkloadSignature).to_dict(),
            "metric_unit": _to_enum_value(self.metric_unit),
            "valid_sample_count": self.valid_sample_count, "sample_ids": list(self.sample_ids),
            "capture_ids": list(self.capture_ids),
            "median_app_controlled": self.median_app_controlled,
            "p90_app_controlled": self.p90_app_controlled,
            "median_end_to_end": self.median_end_to_end,
            "p90_end_to_end": self.p90_end_to_end,
            "median_external_floor": self.median_external_floor,
            "controlled_share": self.controlled_share,
            "baseline_resolution": self.baseline_resolution,
            "evidence_refs": [ref.to_dict() if isinstance(ref, EvidenceReference) else ref
                              for ref in self.evidence_refs],
            "notes": self.notes,
        }

    @classmethod
    def from_dict(cls, data: Any) -> "BaselineRecord":
        data = data if isinstance(data, dict) else {}
        return cls(
            id=_get_str(data, "id"), opportunity_id=_get_str(data, "opportunity_id"),
            scenario_id=_get_str(data, "scenario_id"), run_id=_get_str(data, "run_id"),
            build_id=_get_str(data, "build_id"),
            git_commit_or_dirty=_get_str(data, "git_commit_or_dirty"),
            captured_at=_get_str(data, "captured_at"),
            environment=EnvironmentFingerprint.from_dict(_get_dict(data, "environment")),
            workload=WorkloadSignature.from_dict(_get_dict(data, "workload")),
            metric_unit=_get_str(data, "metric_unit"),
            valid_sample_count=_get_int(data, "valid_sample_count"),
            sample_ids=[str(x) if isinstance(x, str) else "" for x in _get_list(data, "sample_ids")],
            capture_ids=[str(x) if isinstance(x, str) else "" for x in _get_list(data, "capture_ids")],
            median_app_controlled=_get_int(data, "median_app_controlled"),
            p90_app_controlled=_get_int(data, "p90_app_controlled"),
            median_end_to_end=_get_int(data, "median_end_to_end"),
            p90_end_to_end=_get_int(data, "p90_end_to_end"),
            median_external_floor=_get_int(data, "median_external_floor"),
            controlled_share=_get_number(data, "controlled_share"),
            baseline_resolution=_get_str(data, "baseline_resolution"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
            notes=_get_str(data, "notes"),
        )


def validate_baseline_record(
    record: BaselineRecord,
    samples_by_id: dict[str, MeasurementSample],
    captures_by_id: dict[str, CaptureValidityRecord],
    scenarios_by_id: dict[str, MeasurementScenario] | None = None,
    *,
    ctx: str = "baseline",
) -> list[str]:
    """Validate a BaselineRecord against raw samples and captures."""
    errors = [f"{ctx}: {e}" for e in record.validate()]
    scenario = None
    if scenarios_by_id is not None:
        scenario = scenarios_by_id.get(record.scenario_id)
        if scenario is None:
            errors.append(f"{ctx}: scenario '{record.scenario_id}' not found")
        else:
            if scenario.opportunity_id != record.opportunity_id:
                errors.append(f"{ctx}: scenario opportunity_id '{scenario.opportunity_id}' != record '{record.opportunity_id}'")
            if _to_enum_value(scenario.metric_unit) != _to_enum_value(record.metric_unit):
                errors.append(f"{ctx}: scenario metric_unit does not match baseline record")
    if record.valid_sample_count != len(record.sample_ids):
        errors.append(f"{ctx}: valid_sample_count {record.valid_sample_count} != sample_ids count {len(record.sample_ids)}")
    resolved: list[MeasurementSample] = []
    derived_capture_ids: list[str] = []
    for idx, sample_id in enumerate(record.sample_ids):
        sample = samples_by_id.get(sample_id)
        if sample is None:
            errors.append(f"{ctx}.sample_ids[{idx}]: sample '{sample_id}' not found")
            continue
        resolved.append(sample)
        if _to_enum_value(sample.phase) != MeasurementPhase.baseline.value:
            errors.append(f"{ctx}.sample_ids[{idx}]: sample phase must be baseline, got '{_to_enum_value(sample.phase)}'")
        if sample.opportunity_id != record.opportunity_id:
            errors.append(f"{ctx}.sample_ids[{idx}]: sample opportunity_id mismatch")
        if sample.scenario_id != record.scenario_id:
            errors.append(f"{ctx}.sample_ids[{idx}]: sample scenario_id mismatch")
        if _to_enum_value(sample.metric_unit) != _to_enum_value(record.metric_unit):
            errors.append(f"{ctx}.sample_ids[{idx}]: sample metric_unit mismatch")
        if sample.environment.to_dict() != record.environment.to_dict():
            errors.append(f"{ctx}.sample_ids[{idx}]: sample environment does not match baseline environment")
        if not sample.workload.matches(record.workload):
            errors.append(f"{ctx}.sample_ids[{idx}]: sample workload does not match baseline workload")
        if sample.run_id != record.run_id:
            errors.append(f"{ctx}.sample_ids[{idx}]: sample run_id does not match baseline run_id")
        capture = captures_by_id.get(sample.capture_id)
        if capture is None:
            errors.append(f"{ctx}.sample_ids[{idx}]: capture '{sample.capture_id}' not found")
        else:
            derived_capture_ids.append(capture.capture_id)
            if _to_enum_value(capture.result) != CaptureResult.valid.value:
                errors.append(f"{ctx}.sample_ids[{idx}]: capture '{capture.capture_id}' is invalid")
            if capture.opportunity_id != sample.opportunity_id or capture.scenario_id != sample.scenario_id:
                errors.append(f"{ctx}.sample_ids[{idx}]: capture '{capture.capture_id}' does not match sample scope")
            if _to_enum_value(capture.phase) != _to_enum_value(sample.phase):
                errors.append(f"{ctx}.sample_ids[{idx}]: capture phase does not match sample phase")
        if scenario is not None:
            errors.extend(f"{ctx}.sample_ids[{idx}]: {e}" for e in sample.validate(scenario=scenario))
        else:
            errors.extend(f"{ctx}.sample_ids[{idx}]: {e}" for e in sample.validate())
    if set(derived_capture_ids) != set(record.capture_ids):
        errors.append(f"{ctx}: capture_ids must match the captures referenced by sample_ids")
    if not resolved:
        return errors
    agg = aggregate_samples(resolved)
    expected_pairs = (
        ("median_app_controlled", agg["median_app_controlled"]),
        ("p90_app_controlled", agg["p90_app_controlled"]),
        ("median_end_to_end", agg["median_end_to_end"]),
        ("p90_end_to_end", agg["p90_end_to_end"]),
    )
    for name, expected in expected_pairs:
        if getattr(record, name) != expected:
            errors.append(f"{ctx}.{name}: stored {getattr(record, name)} != recomputed {expected}")
    expected_floor = canonical_median_int([s.external_floor for s in resolved])
    if record.median_external_floor != expected_floor:
        errors.append(f"{ctx}.median_external_floor: stored {record.median_external_floor} != recomputed {expected_floor}")
    if record.median_end_to_end == 0 and record.baseline_resolution != "negligible_below_resolution":
        errors.append(f"{ctx}: zero baseline requires negligible_below_resolution with resolution evidence")
    return errors
