"""Matched aggregation, per-dimension tiering, records gate and scorecard for 043."""

from __future__ import annotations

from datetime import date
from pathlib import Path
from typing import Any, Iterable

from .capture import MeasurementDataset, validate_capture_collection
from .baseline import aggregate_samples, canonical_median_int
from .ledger import OpportunityEntry, OpportunityLedger, validate_ledger
from .models import (
    CaptureResult,
    CostDimension,
    CostUnit,
    DimensionStatus,
    EvidenceReference,
    InstrumentationKind,
    MeasurementPhase,
    MeasurementSample,
    MeasurementScenario,
    OpportunityStatus,
    TIME_UNITS,
    WorkloadSignature,
    _to_enum_value,
    environment_mismatch_errors,
    evidence_refs_shape_errors,
    non_empty_str,
    verify_evidence_refs,
    workload_mismatch_errors,
)
from .records import (
    ClarificationRecord,
    ExceptionApproval,
    HardFloorProof,
    LimitingBeliefReview,
    OpportunityScorecard,
    ResultRecord,
    ScorecardRow,
    belief_review_collection_errors,
    effective_belief_review,
)

STATUS_RANK = {
    DimensionStatus.below_10x_requires_exception.value: 0,
    DimensionStatus.fallback_10x_requires_explanation.value: 1,
    DimensionStatus.target_met.value: 2,
    DimensionStatus.eliminated.value: 2,
    DimensionStatus.negligible_with_evidence.value: 2,
}


def _normalize_records(items: Any, cls: Any) -> tuple[list[Any], list[str]]:
    if items is None:
        return [], []
    if isinstance(items, dict):
        raw = items.get("records")
        if raw is None:
            # Accept a dict keyed by the plural file stem, or a bare mapping list.
            for value in items.values():
                if isinstance(value, list):
                    raw = value
                    break
        if raw is None:
            raw = []
    elif isinstance(items, list):
        raw = items
    else:
        return [], [f"{cls.__name__}: expected an array of records"]
    result: list[Any] = []
    errors: list[str] = []
    for idx, item in enumerate(raw):
        if isinstance(item, cls):
            result.append(item)
        elif isinstance(item, dict):
            result.append(cls.from_dict(item))
        else:
            errors.append(f"{cls.__name__}[{idx}]: must be an object")
    return result, errors


def _dedupe_refs(refs: Iterable[Any]) -> list[EvidenceReference]:
    seen: set[tuple[str, str, str]] = set()
    out: list[EvidenceReference] = []
    for raw in refs:
        ref = raw if isinstance(raw, EvidenceReference) else EvidenceReference.from_dict(raw)
        key = (ref.path, ref.sha256, ref.run_id)
        if key in seen:
            continue
        seen.add(key)
        out.append(ref)
    return out


def _dimension_result(baseline_median: int, after_median: int,
                      baseline_resolution: str) -> tuple[float | None, bool, DimensionStatus]:
    if baseline_median == 0:
        if baseline_resolution == "negligible_below_resolution":
            return None, False, DimensionStatus.negligible_with_evidence
        return None, False, DimensionStatus.below_10x_requires_exception
    if after_median == 0:
        return None, True, DimensionStatus.eliminated
    multiplier = baseline_median / after_median
    if multiplier >= 50.0:
        return multiplier, False, DimensionStatus.target_met
    if multiplier >= 10.0:
        return multiplier, False, DimensionStatus.fallback_10x_requires_explanation
    return multiplier, False, DimensionStatus.below_10x_requires_exception


def _multiplier_value(multiplier: float | None, eliminated: bool,
                      status: DimensionStatus | str) -> float | None:
    if eliminated:
        return float("inf")
    return multiplier


def _pick_weakest(app_mult: float | None, e2e_mult: float | None,
                  app_status: DimensionStatus | str, e2e_status: DimensionStatus | str,
                  app_elim: bool, e2e_elim: bool) -> str:
    app_rank = STATUS_RANK.get(_to_enum_value(app_status), 0)
    e2e_rank = STATUS_RANK.get(_to_enum_value(e2e_status), 0)
    if app_rank != e2e_rank:
        return CostDimension.app_controlled.value if app_rank < e2e_rank else CostDimension.end_to_end.value
    app_val = _multiplier_value(app_mult, app_elim, app_status)
    e2e_val = _multiplier_value(e2e_mult, e2e_elim, e2e_status)
    if app_val is None and e2e_val is not None:
        return CostDimension.app_controlled.value
    if e2e_val is None and app_val is not None:
        return CostDimension.end_to_end.value
    if app_val is not None and e2e_val is not None and e2e_val != app_val:
        return CostDimension.app_controlled.value if app_val <= e2e_val else CostDimension.end_to_end.value
    return CostDimension.app_controlled.value


def compute_result_record(
    *,
    opportunity: OpportunityEntry,
    scenario: MeasurementScenario,
    baseline_record: Any,
    baseline_samples: list[MeasurementSample],
    after_samples: list[MeasurementSample],
    calculated_at: str,
    change_refs: list[str] | None = None,
) -> ResultRecord:
    """Compute a ResultRecord from raw matched cohorts (statistics recomputed)."""
    base = aggregate_samples(baseline_samples)
    aft = aggregate_samples(after_samples)
    base_resolution = getattr(baseline_record, "baseline_resolution", "measured")
    app_mult, app_elim, app_status = _dimension_result(
        base["median_app_controlled"], aft["median_app_controlled"], base_resolution)
    e2e_mult, e2e_elim, e2e_status = _dimension_result(
        base["median_end_to_end"], aft["median_end_to_end"], base_resolution)
    return ResultRecord(
        opportunity_id=opportunity.id,
        scenario_id=scenario.id,
        after_run_id=after_samples[0].run_id if after_samples else "",
        after_build_id=after_samples[0].build_id if after_samples else "",
        git_commit_or_dirty=after_samples[0].git_commit_or_dirty if after_samples else "",
        calculated_at=calculated_at,
        baseline_valid_sample_count=len(baseline_samples),
        after_valid_sample_count=len(after_samples),
        baseline_median_app_controlled=base["median_app_controlled"],
        baseline_p90_app_controlled=base["p90_app_controlled"],
        baseline_median_end_to_end=base["median_end_to_end"],
        baseline_p90_end_to_end=base["p90_end_to_end"],
        after_median_app_controlled=aft["median_app_controlled"],
        after_p90_app_controlled=aft["p90_app_controlled"],
        after_median_end_to_end=aft["median_end_to_end"],
        after_p90_end_to_end=aft["p90_end_to_end"],
        app_controlled_multiplier=app_mult,
        end_to_end_multiplier=e2e_mult,
        app_controlled_eliminated=app_elim,
        end_to_end_eliminated=e2e_elim,
        app_controlled_status=app_status,
        end_to_end_status=e2e_status,
        weakest_dimension=_pick_weakest(app_mult, e2e_mult, app_status, e2e_status, app_elim, e2e_elim),
        change_refs=list(change_refs if change_refs is not None else opportunity.change_refs),
    )


def _valid_capture_ids(dataset: MeasurementDataset) -> set[str]:
    return {
        cid for cid, capture in dataset.captures.items()
        if _to_enum_value(capture.result) == CaptureResult.valid.value
    }


def _clean_after_samples(dataset: MeasurementDataset, opportunity_id: str,
                         scenario: MeasurementScenario, valid_captures: set[str]) -> list[MeasurementSample]:
    samples: list[MeasurementSample] = []
    for sample in dataset.samples:
        if sample.opportunity_id != opportunity_id or sample.scenario_id != scenario.id:
            continue
        if _to_enum_value(sample.phase) not in {
            MeasurementPhase.wave_after.value, MeasurementPhase.exit_after.value}:
            continue
        if sample.tag != "classification":
            continue
        if sample.capture_id not in valid_captures:
            continue
        if sample.validate(scenario=scenario):
            continue
        samples.append(sample)
    samples.sort(key=lambda s: (s.sample_index, s.sample_id))
    return samples


def _confirmation_samples(dataset: MeasurementDataset, opportunity_id: str,
                          scenario: MeasurementScenario, valid_captures: set[str]) -> list[MeasurementSample]:
    samples: list[MeasurementSample] = []
    for sample in dataset.samples:
        if sample.opportunity_id != opportunity_id or sample.scenario_id != scenario.id:
            continue
        if (_to_enum_value(sample.phase) != MeasurementPhase.low_overhead_confirmation.value
                or sample.tag != "low_overhead_confirmation"):
            continue
        if sample.capture_id not in valid_captures:
            continue
        if sample.validate(scenario=scenario):
            continue
        samples.append(sample)
    samples.sort(key=lambda s: (s.sample_index, s.sample_id))
    return samples


def _p90_regression(entry: OpportunityEntry, base: dict[str, int], aft: dict[str, int]) -> list[str]:
    regression_errors: list[str] = []
    if base["p90_app_controlled"] > 0 and aft["p90_app_controlled"] > base["p90_app_controlled"]:
        regression_errors.append(
            f"{entry.id}: after p90 regression on app_controlled "
            f"({aft['p90_app_controlled']} > {base['p90_app_controlled']})")
    if base["p90_end_to_end"] > 0 and aft["p90_end_to_end"] > base["p90_end_to_end"]:
        regression_errors.append(
            f"{entry.id}: after p90 regression on end_to_end "
            f"({aft['p90_end_to_end']} > {base['p90_end_to_end']})")
    if regression_errors and non_empty_str(getattr(entry, "p90_regression_justification", "")):
        return []
    return regression_errors


def _check_clarification(
    record: ClarificationRecord,
    *,
    entry: OpportunityEntry,
    scenario: MeasurementScenario,
    dimension: str,
    base: dict[str, int],
    aft: dict[str, int],
    multiplier: float | None,
    other_multiplier: float | None,
    eliminated: bool,
    negligible: bool,
    after_floor_median: int,
    today: date | None,
) -> list[str]:
    errors: list[str] = []
    errors.extend(record.validate(tolerance_ratio=scenario.component_tolerance_ratio, today=today))
    if record.opportunity_id != entry.id:
        errors.append(f"clarification '{record.id}': opportunity_id '{record.opportunity_id}' != '{entry.id}'")
    if record.scenario_id != scenario.id:
        errors.append(f"clarification '{record.id}': scenario_id '{record.scenario_id}' != '{scenario.id}'")
    if _to_enum_value(record.dimension) != dimension:
        errors.append(f"clarification '{record.id}': dimension '{_to_enum_value(record.dimension)}' != '{dimension}'")
    if dimension == CostDimension.app_controlled.value:
        expected = (
            ("baseline_median_value", base["median_app_controlled"]),
            ("baseline_p90_value", base["p90_app_controlled"]),
            ("baseline_median_other_dimension", base["median_end_to_end"]),
            ("baseline_p90_other_dimension", base["p90_end_to_end"]),
            ("after_median_value", aft["median_app_controlled"]),
            ("after_p90_value", aft["p90_app_controlled"]),
            ("after_median_other_dimension", aft["median_end_to_end"]),
            ("after_p90_other_dimension", aft["p90_end_to_end"]),
        )
        after_e2e = aft["median_end_to_end"]
    else:
        expected = (
            ("baseline_median_value", base["median_end_to_end"]),
            ("baseline_p90_value", base["p90_end_to_end"]),
            ("baseline_median_other_dimension", base["median_app_controlled"]),
            ("baseline_p90_other_dimension", base["p90_app_controlled"]),
            ("after_median_value", aft["median_end_to_end"]),
            ("after_p90_value", aft["p90_end_to_end"]),
            ("after_median_other_dimension", aft["median_app_controlled"]),
            ("after_p90_other_dimension", aft["p90_app_controlled"]),
        )
        after_e2e = aft["median_end_to_end"]
    for field_name, expected_value in expected:
        actual = getattr(record, field_name)
        if actual != expected_value:
            errors.append(
                f"clarification '{record.id}': {field_name} {actual} != recomputed {expected_value}")
    if multiplier is not None and other_multiplier is not None:
        if record.achieved_multiplier is None or abs(record.achieved_multiplier - multiplier) > 1e-6 * max(1.0, multiplier):
            errors.append(f"clarification '{record.id}': achieved_multiplier does not match recomputed {multiplier:.6f}x")
        if record.other_dimension_multiplier is None or abs(record.other_dimension_multiplier - other_multiplier) > 1e-6 * max(1.0, other_multiplier):
            errors.append(
                f"clarification '{record.id}': other_dimension_multiplier does not match recomputed {other_multiplier:.6f}x")
    elif multiplier is None:
        if record.achieved_multiplier is not None:
            errors.append(f"clarification '{record.id}': achieved_multiplier must be null when eliminated/negligible")
    this_ten_x = True if (multiplier is None and (eliminated or negligible)) else (
        multiplier is not None and multiplier >= 10.0)
    # Other dimension multiplier/status is supplied by the caller through other_multiplier.
    other_ten_x = True if other_multiplier is None else other_multiplier >= 10.0
    if record.ten_x_met_on_this_dimension != this_ten_x:
        errors.append(
            f"clarification '{record.id}': ten_x_met_on_this_dimension must be {str(this_ten_x).lower()}")
    if record.ten_x_met_on_other_dimension != other_ten_x:
        errors.append(
            f"clarification '{record.id}': ten_x_met_on_other_dimension must be {str(other_ten_x).lower()}")
    if after_floor_median > 0:
        if not record.external_floor_decomposition:
            errors.append(
                f"clarification '{record.id}': external_floor_decomposition required when measured floor is non-zero")
        else:
            total = sum(int(entry_.get("measured_value", 0)) for entry_ in record.external_floor_decomposition
                        if isinstance(entry_, dict) and isinstance(entry_.get("measured_value"), int))
            tolerance = max(1, round(after_floor_median * scenario.component_tolerance_ratio))
            if abs(total - after_floor_median) > tolerance:
                errors.append(
                    f"clarification '{record.id}': external floor decomposition sum {total} != measured floor {after_floor_median} (tolerance {tolerance})")
    elif record.external_floor_decomposition:
        # Zero measured floor does not forbid decomposition, but entries must have valid measured values (done in shape).
        pass
    # Share of end-to-end must be relative to the end-to-end value (already recomputed in shape for 'other' dimension,
    # so verify explicitly here against after end-to-end).
    for idx, item in enumerate(record.external_floor_decomposition):
        if not isinstance(item, dict) or not isinstance(item.get("measured_value"), int):
            continue
        share = item.get("share_of_end_to_end")
        expected_share = (item["measured_value"] / after_e2e) if after_e2e > 0 else 0.0
        if isinstance(share, (int, float)) and abs(share - expected_share) > 1e-4:
            errors.append(
                f"clarification '{record.id}': external_floor_decomposition[{idx}].share_of_end_to_end "
                f"{share} != recomputed {expected_share:.6f}")
    return errors


def build_scorecard(
    ledger: OpportunityLedger | dict[str, Any],
    baseline_dataset: MeasurementDataset,
    after_dataset: MeasurementDataset,
    *,
    clarifications: Any = None,
    limiting_beliefs: Any = None,
    hard_floor_proofs: Any = None,
    exception_approvals: Any = None,
    evidence_roots: Iterable[str | Path] = (),
    repo_root: str | Path | None = None,
    verify_evidence: bool = True,
    generated_at: str | None = None,
    today: date | None = None,
    require_approved: bool = True,
) -> dict[str, Any]:
    """Build the complete scorecard and closure gate result from raw inputs."""
    from .capture import now_iso
    if not isinstance(ledger, OpportunityLedger):
        ledger = OpportunityLedger.from_dict(ledger)
    generated_at = generated_at or now_iso()
    errors: list[str] = []

    # Raw capture/sample/scenario validity for both cohorts.
    errors.extend(f"baseline: {e}" for e in validate_capture_collection(
        baseline_dataset.captures.values(), samples=baseline_dataset.samples,
        scenarios=baseline_dataset.scenarios, ctx="baseline.captures"))
    errors.extend(f"after: {e}" for e in validate_capture_collection(
        after_dataset.captures.values(), samples=after_dataset.samples,
        scenarios=after_dataset.scenarios, ctx="after.captures"))
    for rec in baseline_dataset.baseline_records.values():
        for err in rec.validate():
            errors.append(f"baseline.baseline_records[{rec.id}]: {err}")

    clar_list, clar_norm_errors = _normalize_records(clarifications, ClarificationRecord)
    errors.extend(clar_norm_errors)
    belief_list, belief_norm_errors = _normalize_records(limiting_beliefs, LimitingBeliefReview)
    errors.extend(belief_norm_errors)
    proof_list, proof_norm_errors = _normalize_records(hard_floor_proofs, HardFloorProof)
    errors.extend(proof_norm_errors)
    approval_list, approval_norm_errors = _normalize_records(exception_approvals, ExceptionApproval)
    errors.extend(approval_norm_errors)

    clar_shape_errors: dict[str, list[str]] = {}
    for rec in clar_list:
        errs = rec.validate(today=today)
        clar_shape_errors[rec.id] = errs
        errors.extend(f"clarification_records[{rec.id}]: {e}" for e in errs)
    belief_chain_errors = belief_review_collection_errors(belief_list, today=today)
    errors.extend(belief_chain_errors)
    proof_shape_errors: dict[str, list[str]] = {}
    for proof in proof_list:
        errs = proof.validate(today=today)
        proof_shape_errors[proof.id] = errs
        errors.extend(f"hard_floor_proofs[{proof.id}]: {e}" for e in errs)
    approval_shape_errors: dict[str, list[str]] = {}
    for approval in approval_list:
        errs = approval.validate(today=today)
        approval_shape_errors[approval.id] = errs
        errors.extend(f"exception_approvals[{approval.id}]: {e}" for e in errs)

    # Duplicate record ids.
    for name, records in (("clarification_records", clar_list), ("hard_floor_proofs", proof_list),
                          ("exception_approvals", approval_list)):
        seen: set[str] = set()
        for rec in records:
            if rec.id in seen:
                errors.append(f"{name}: duplicate id '{rec.id}'")
            seen.add(rec.id)

    ledger_result = validate_ledger(
        ledger, dataset=baseline_dataset,
        reviews=belief_list if limiting_beliefs is not None else None,
        require_approved=require_approved, today=today,
    )
    errors.extend(f"ledger: {e}" for e in ledger_result.errors)

    baseline_records: dict[str, Any] = dict(baseline_dataset.baseline_records)
    from .baseline import BaselineRecord
    for raw in ledger.baseline_records:
        rec = raw if isinstance(raw, BaselineRecord) else BaselineRecord.from_dict(raw)
        baseline_records[rec.id] = rec

    scenarios = dict(baseline_dataset.scenarios)
    for sid, scenario in after_dataset.scenarios.items():
        scenarios.setdefault(sid, scenario)

    baseline_valid_captures = _valid_capture_ids(baseline_dataset)
    after_valid_captures = _valid_capture_ids(after_dataset)
    baseline_samples_by_id = baseline_dataset.samples_by_id

    rows: list[ScorecardRow] = []
    result_records: list[ResultRecord] = []
    used_refs: list[Any] = []
    for entry in ledger.opportunities:
        entry_errors: list[str] = []
        record = baseline_records.get(entry.baseline_record_id)
        scenario: MeasurementScenario | None = None
        if record is not None:
            scenario = scenarios.get(record.scenario_id)
            if scenario is None:
                entry_errors.append(f"{entry.id}: scenario '{record.scenario_id}' not found")
        else:
            entry_errors.append(f"{entry.id}: baseline record '{entry.baseline_record_id}' not found")
        # Baseline cohort comes from the sealed BaselineRecord's sample ids.
        base_samples: list[MeasurementSample] = []
        if record is not None:
            for sample_id in record.sample_ids:
                sample = baseline_samples_by_id.get(sample_id)
                if sample is not None:
                    base_samples.append(sample)
        base = aggregate_samples(base_samples)
        # After classification cohort.
        after_samples: list[MeasurementSample] = []
        if scenario is not None:
            after_samples = _clean_after_samples(after_dataset, entry.id, scenario, after_valid_captures)
        aft = aggregate_samples(after_samples)
        if len(after_samples) < 10:
            entry_errors.append(
                f"{entry.id}: after classification cohort has {len(after_samples)} valid samples (need >= 10)")
        if scenario is not None and len(base_samples) < 10:
            entry_errors.append(
                f"{entry.id}: baseline cohort has {len(base_samples)} valid samples (need >= 10)")
        # Matched environment/workload across cohorts and within after cohort.
        if scenario is not None and base_samples and after_samples and record is not None:
            try:
                if len({s.workload.to_dict().__repr__() for s in after_samples}) > 1:
                    entry_errors.append(f"{entry.id}: after cohort workload signature is not uniform")
                if len({s.environment.to_dict().__repr__() for s in after_samples}) > 1:
                    entry_errors.append(f"{entry.id}: after cohort environment fingerprint is not uniform")
                after_env = after_samples[0].environment
                base_env = record.environment
                entry_errors.extend(
                    f"{entry.id}: {e}" for e in environment_mismatch_errors(
                        base_env, after_env, f"{entry.id}", allow_instrumentation_diff=True))
                entry_errors.extend(
                    f"{entry.id}: {e}" for e in workload_mismatch_errors(
                        record.workload, after_samples[0].workload, f"{entry.id}"))
            except Exception as exc:  # defensive: malformed values are already shape errors
                entry_errors.append(f"{entry.id}: cohort match validation error: {exc}")
        # Baseline-specific resolution sanity.
        baseline_resolution = getattr(record, "baseline_resolution", "measured") if record is not None else "measured"
        if base["median_app_controlled"] == 0 and base["median_end_to_end"] == 0 and baseline_resolution != "negligible_below_resolution":
            entry_errors.append(
                f"{entry.id}: zero baseline median requires baseline_resolution=negligible_below_resolution with evidence")

        app_mult, app_elim, app_status = _dimension_result(
            base["median_app_controlled"], aft["median_app_controlled"], baseline_resolution)
        e2e_mult, e2e_elim, e2e_status = _dimension_result(
            base["median_end_to_end"], aft["median_end_to_end"], baseline_resolution)
        entry_errors.extend(_p90_regression(entry, base, aft))

        after_floor_median = canonical_median_int([s.external_floor for s in after_samples])
        after_run_id = after_samples[0].run_id if after_samples else ""
        after_build_id = after_samples[0].build_id if after_samples else ""
        after_git = after_samples[0].git_commit_or_dirty if after_samples else ""
        if after_samples and len({s.run_id for s in after_samples}) > 1:
            entry_errors.append(f"{entry.id}: after cohort spans multiple run_ids")
        if after_samples and len({s.build_id for s in after_samples}) > 1:
            entry_errors.append(f"{entry.id}: after cohort spans multiple build_ids")

        # Low-overhead confirmation gate.
        low_overhead_used = False
        low_overhead_refs: list[str] = []
        confirmation_ok = True
        if scenario is not None:
            unit = _to_enum_value(scenario.metric_unit)
            small_after = False
            if unit in TIME_UNITS and aft["median_app_controlled"] > 0:
                threshold = 5_000_000 if unit == "ns" else 5
                small_after = aft["median_app_controlled"] < threshold
            claimed_ge_25 = (
                app_elim or e2e_elim
                or (app_mult is not None and app_mult >= 25.0)
                or (e2e_mult is not None and e2e_mult >= 25.0)
            )
            needs_confirmation = bool(scenario.requires_low_overhead_confirmation or small_after or claimed_ge_25)
            if needs_confirmation:
                confirm = _confirmation_samples(after_dataset, entry.id, scenario, after_valid_captures)
                if len(confirm) < 10:
                    entry_errors.append(
                        f"{entry.id}: low-overhead clean confirmation required but only {len(confirm)} valid samples found (need >= 10)")
                    confirmation_ok = False
                else:
                    confirm_agg = aggregate_samples(confirm)
                    if any(_to_enum_value(s.instrumentation) != InstrumentationKind.clean.value for s in confirm):
                        entry_errors.append(f"{entry.id}: low-overhead confirmation samples must use clean instrumentation")
                        confirmation_ok = False
                    if record is not None:
                        env_errors = environment_mismatch_errors(
                            record.environment, confirm[0].environment, f"{entry.id}.low_overhead_confirmation",
                            allow_instrumentation_diff=True)
                        workload_errors = workload_mismatch_errors(
                            record.workload, confirm[0].workload, f"{entry.id}.low_overhead_confirmation")
                        entry_errors.extend(env_errors)
                        entry_errors.extend(workload_errors)
                        if env_errors or workload_errors:
                            confirmation_ok = False
                    c_app_mult, c_app_elim, c_app_status = _dimension_result(
                        base["median_app_controlled"], confirm_agg["median_app_controlled"], baseline_resolution)
                    c_e2e_mult, c_e2e_elim, c_e2e_status = _dimension_result(
                        base["median_end_to_end"], confirm_agg["median_end_to_end"], baseline_resolution)
                    if STATUS_RANK.get(_to_enum_value(c_app_status), 0) < STATUS_RANK.get(_to_enum_value(app_status), 0):
                        entry_errors.append(
                            f"{entry.id}: low-overhead confirmation on app_controlled shows '{_to_enum_value(c_app_status)}', weaker than classification '{_to_enum_value(app_status)}'")
                        confirmation_ok = False
                    if STATUS_RANK.get(_to_enum_value(c_e2e_status), 0) < STATUS_RANK.get(_to_enum_value(e2e_status), 0):
                        entry_errors.append(
                            f"{entry.id}: low-overhead confirmation on end_to_end shows '{_to_enum_value(c_e2e_status)}', weaker than classification '{_to_enum_value(e2e_status)}'")
                        confirmation_ok = False
                    low_overhead_used = True
                    low_overhead_refs = [s.sample_id for s in confirm]
        if not confirmation_ok:
            entry_errors.append(f"{entry.id}: classification is unresolved until low-overhead confirmation succeeds")

        # Required records per shortfall dimension.
        req_clar_ids: list[str] = []
        req_review_ids: list[str] = []
        req_proof_ids: list[str] = []
        req_approval_ids: list[str] = []
        clar_valid = True
        reviews_valid = True
        proofs_valid = True
        approvals_valid = True
        requirements_satisfied = True
        for dim, status, mult, other_mult, elim, app_side in (
            (CostDimension.app_controlled.value, app_status, app_mult, e2e_mult, app_elim, True),
            (CostDimension.end_to_end.value, e2e_status, e2e_mult, app_mult, e2e_elim, False),
        ):
            dim_status = _to_enum_value(status)
            shortfall = dim_status in {
                DimensionStatus.fallback_10x_requires_explanation.value,
                DimensionStatus.below_10x_requires_exception.value,
            }
            if not shortfall:
                continue
            negligible = dim_status == DimensionStatus.negligible_with_evidence.value
            # ClarificationRecord required for every <50x dimension.
            matching_clarifications = [
                c for c in clar_list
                if c.opportunity_id == entry.id and _to_enum_value(c.dimension) == dim
                and (scenario is None or c.scenario_id == scenario.id)
            ]
            if not matching_clarifications:
                entry_errors.append(f"{entry.id}: below 50x on {dim} requires a ClarificationRecord")
                clar_valid = False
                requirements_satisfied = False
            else:
                clar = matching_clarifications[-1]
                req_clar_ids.append(clar.id)
                if scenario is not None:
                    consistency = _check_clarification(
                        clar, entry=entry, scenario=scenario, dimension=dim,
                        base=base, aft=aft, multiplier=mult, other_multiplier=other_mult,
                        eliminated=elim, negligible=negligible,
                        after_floor_median=after_floor_median, today=today)
                    if consistency or clar_shape_errors.get(clar.id):
                        entry_errors.extend(
                            f"{entry.id}: clarification '{clar.id}' invalid: {e}" for e in (consistency or clar_shape_errors.get(clar.id, [])))
                        clar_valid = False
                        requirements_satisfied = False
            # Effective completed LimitingBeliefReview required for every <50x dimension.
            effective = effective_belief_review(belief_list, entry.id, dim)
            if effective is None:
                entry_errors.append(
                    f"{entry.id}: below 50x on {dim} requires an effective completed LimitingBeliefReview")
                reviews_valid = False
                requirements_satisfied = False
            else:
                req_review_ids.append(effective.id)
                eff_errors = effective.validate(today=today)
                if eff_errors:
                    entry_errors.extend(
                        f"{entry.id}: LimitingBeliefReview '{effective.id}' invalid: {e}" for e in eff_errors)
                    reviews_valid = False
                    requirements_satisfied = False
                outcome = _to_enum_value(effective.outcome)
                if outcome != "supported":
                    entry_errors.append(
                        f"{entry.id}: effective LimitingBeliefReview '{effective.id}' on {dim} has outcome '{outcome}', which cannot close")
                    reviews_valid = False
                    requirements_satisfied = False
            if dim_status != DimensionStatus.below_10x_requires_exception.value:
                continue
            # Sub-10x additionally requires HardFloorProof + project-owner ExceptionApproval.
            matching_proofs = [
                p for p in proof_list
                if p.opportunity_id == entry.id and _to_enum_value(p.dimension) == dim
            ]
            proof: HardFloorProof | None = None
            if not matching_proofs:
                entry_errors.append(f"{entry.id}: below 10x on {dim} requires a HardFloorProof")
                proofs_valid = False
                requirements_satisfied = False
            else:
                if effective is not None:
                    linked = [p for p in matching_proofs if p.limiting_belief_review_id == effective.id]
                    proof = linked[-1] if linked else matching_proofs[-1]
                else:
                    proof = matching_proofs[-1]
                req_proof_ids.append(proof.id)
                proof_errs: list[str] = []
                proof_errs.extend(proof_shape_errors.get(proof.id, []))
                if effective is None or proof.limiting_belief_review_id != effective.id:
                    proof_errs.append(
                        f"must link to effective LimitingBeliefReview '{effective.id if effective else 'none'}'")
                if _to_enum_value(proof.metric_unit) != _to_enum_value(entry.metric_unit):
                    proof_errs.append("metric_unit does not match opportunity metric_unit")
                expected_remaining = aft["median_app_controlled"] if app_side else aft["median_end_to_end"]
                if proof.remaining_cost_value != expected_remaining:
                    proof_errs.append(
                        f"remaining_cost_value {proof.remaining_cost_value} != after median {expected_remaining} for {dim}")
                if proof.remaining_actionable_app_controlled_value != 0:
                    proof_errs.append("material remaining actionable app-controlled cost blocks approval")
                if proof_errs:
                    entry_errors.extend(
                        f"{entry.id}: HardFloorProof '{proof.id}' invalid: {e}" for e in proof_errs)
                    proofs_valid = False
                    requirements_satisfied = False
            # ExceptionApproval.
            matching_approvals = [
                a for a in approval_list
                if a.opportunity_id == entry.id and _to_enum_value(a.dimension) == dim
            ]
            approved = [
                a for a in matching_approvals
                if _to_enum_value(a.decision) == "approved"
                and (proof is None or a.hard_floor_proof_id == proof.id)
                and (effective is None or a.limiting_belief_review_id == effective.id)
                and a.approver_role == "project_owner"
            ]
            if not approved:
                entry_errors.append(
                    f"{entry.id}: below 10x on {dim} requires an approved project-owner ExceptionApproval for the valid proof/review")
                approvals_valid = False
                requirements_satisfied = False
            else:
                approval = approved[-1]
                req_approval_ids.append(approval.id)
                approval_errs = list(approval_shape_errors.get(approval.id, []))
                if proof is not None and approval.hard_floor_proof_id != proof.id:
                    approval_errs.append("hard_floor_proof_id does not match the valid HardFloorProof")
                if effective is not None and approval.limiting_belief_review_id != effective.id:
                    approval_errs.append("limiting_belief_review_id does not match the effective review")
                if approval_errs:
                    entry_errors.extend(
                        f"{entry.id}: ExceptionApproval '{approval.id}' invalid: {e}" for e in approval_errs)
                    approvals_valid = False
                    requirements_satisfied = False
        # Overall status from weaker dimension + required records + blocking errors.
        any_below = DimensionStatus.below_10x_requires_exception.value in {
            _to_enum_value(app_status), _to_enum_value(e2e_status)}
        any_fallback = DimensionStatus.fallback_10x_requires_explanation.value in {
            _to_enum_value(app_status), _to_enum_value(e2e_status)}
        if any_below:
            if requirements_satisfied:
                status = OpportunityStatus.below_10x_exception_approved.value
            else:
                status = OpportunityStatus.unresolved_failing.value
        elif any_fallback:
            if requirements_satisfied:
                status = OpportunityStatus.fallback_10x_with_clarification.value
            else:
                status = OpportunityStatus.unresolved_failing.value
        else:
            status = OpportunityStatus.target_met.value if requirements_satisfied else OpportunityStatus.unresolved_failing.value
        if entry_errors and status != OpportunityStatus.unresolved_failing.value:
            entry_errors.append(
                f"{entry.id}: downgraded from '{status}' to 'unresolved_failing' because validation errors remain")
            status = OpportunityStatus.unresolved_failing.value
        if status != OpportunityStatus.unresolved_failing.value and not entry.change_refs:
            entry_errors.append(f"{entry.id}: change_refs must be non-empty for closed status '{status}'")
            status = OpportunityStatus.unresolved_failing.value
        if status == OpportunityStatus.unresolved_failing.value and not entry_errors:
            entry_errors.append(f"{entry.id}: remains unresolved_failing")
        errors.extend(entry_errors)

        weakest = _pick_weakest(app_mult, e2e_mult, app_status, e2e_status, app_elim, e2e_elim)
        evidence_refs = _dedupe_refs(
            (list(record.evidence_refs) if record is not None else [])
            + [ref for sample in after_samples for ref in sample.evidence_refs]
            + [ref for sample in base_samples for ref in sample.evidence_refs]
        )
        evidence_refs_errors = evidence_refs_shape_errors(evidence_refs, f"{entry.id}.evidence_refs")
        if evidence_refs_errors and scenario is not None:
            errors.extend(evidence_refs_errors)
            if status != OpportunityStatus.unresolved_failing.value:
                status = OpportunityStatus.unresolved_failing.value
                entry_errors.extend(evidence_refs_errors)
        row_notes = ""
        p90_regressed = (
            (base["p90_app_controlled"] > 0 and aft["p90_app_controlled"] > base["p90_app_controlled"])
            or (base["p90_end_to_end"] > 0 and aft["p90_end_to_end"] > base["p90_end_to_end"])
        )
        justification = getattr(entry, "p90_regression_justification", "")
        if p90_regressed and non_empty_str(justification) and not entry_errors:
            row_notes = f"p90 regression justified: {justification}"
        if entry_errors:
            row_notes = "; ".join(entry_errors[:4])
        result = ResultRecord(
            opportunity_id=entry.id, scenario_id=scenario.id if scenario else "",
            after_run_id=after_run_id, after_build_id=after_build_id,
            git_commit_or_dirty=after_git, calculated_at=generated_at,
            baseline_valid_sample_count=len(base_samples),
            after_valid_sample_count=len(after_samples),
            baseline_median_app_controlled=base["median_app_controlled"],
            baseline_p90_app_controlled=base["p90_app_controlled"],
            baseline_median_end_to_end=base["median_end_to_end"],
            baseline_p90_end_to_end=base["p90_end_to_end"],
            after_median_app_controlled=aft["median_app_controlled"],
            after_p90_app_controlled=aft["p90_app_controlled"],
            after_median_end_to_end=aft["median_end_to_end"],
            after_p90_end_to_end=aft["p90_end_to_end"],
            app_controlled_multiplier=app_mult, end_to_end_multiplier=e2e_mult,
            app_controlled_eliminated=app_elim, end_to_end_eliminated=e2e_elim,
            app_controlled_status=app_status, end_to_end_status=e2e_status,
            weakest_dimension=weakest,
            required_clarification_ids=req_clar_ids,
            required_belief_review_ids=req_review_ids,
            required_hard_floor_proof_ids=req_proof_ids,
            required_exception_approval_ids=req_approval_ids,
            low_overhead_confirmation_used=low_overhead_used,
            low_overhead_confirmation_refs=low_overhead_refs,
            change_refs=list(entry.change_refs),
            status=status, evidence_refs=evidence_refs, notes=row_notes,
        )
        result_records.append(result)
        result_errors = result.validate()
        if result_errors:
            errors.extend(f"{entry.id}.result_record: {e}" for e in result_errors)
        row = ScorecardRow(
            opportunity_id=entry.id, title=entry.title,
            journey_class=entry.journey_class, scope_kinds=list(entry.scope_kinds),
            metric_name=entry.metric_name, metric_unit=entry.metric_unit, rank=entry.rank,
            baseline_record_id=entry.baseline_record_id, after_run_id=after_run_id,
            baseline_sample_count=len(base_samples), after_sample_count=len(after_samples),
            baseline={
                "median_app_controlled": base["median_app_controlled"],
                "p90_app_controlled": base["p90_app_controlled"],
                "median_end_to_end": base["median_end_to_end"],
                "p90_end_to_end": base["p90_end_to_end"],
            },
            after={
                "median_app_controlled": aft["median_app_controlled"],
                "p90_app_controlled": aft["p90_app_controlled"],
                "median_end_to_end": aft["median_end_to_end"],
                "p90_end_to_end": aft["p90_end_to_end"],
            },
            app_controlled_multiplier=app_mult, end_to_end_multiplier=e2e_mult,
            app_controlled_eliminated=app_elim, end_to_end_eliminated=e2e_elim,
            app_controlled_status=app_status, end_to_end_status=e2e_status,
            status=status,
            required_records={
                "clarification_ids": req_clar_ids,
                "limiting_belief_review_ids": req_review_ids,
                "hard_floor_proof_ids": req_proof_ids,
                "exception_approval_ids": req_approval_ids,
            },
            record_validity={
                "clarifications_valid": clar_valid,
                "belief_reviews_valid": reviews_valid,
                "hard_floor_proofs_valid": proofs_valid,
                "exception_approvals_valid": approvals_valid,
            },
            low_overhead_confirmation_refs=low_overhead_refs,
            evidence_refs=evidence_refs,
            reopened_from=list(entry.reopened_from),
            notes=row_notes,
        )
        rows.append(row)
        used_refs.extend(evidence_refs)

    # Global evidence hash/path verification at closure.
    if verify_evidence:
        roots: list[Path] = []
        if repo_root is not None:
            roots.append(Path(repo_root))
        roots.extend(Path(r) for r in evidence_roots)
        if not roots:
            roots.append(Path.cwd())
        all_refs: list[Any] = []
        all_refs.extend(used_refs)
        for evalue in ledger.opportunities:
            all_refs.extend(evalue.evidence_refs)
        all_refs.extend(ledger.ledger_approval.evidence_refs)
        for target in ledger.prior_unresolved_targets:
            all_refs.append(target.source_evidence_ref)
        for change in ledger.change_log:
            all_refs.extend(change.evidence_refs)
        for rec in baseline_records.values():
            all_refs.extend(rec.evidence_refs)
        for ds in (baseline_dataset, after_dataset):
            for capture in ds.captures.values():
                all_refs.extend(capture.evidence_refs)
            for sample in ds.samples:
                all_refs.extend(sample.evidence_refs)
            for brec in ds.baseline_records.values():
                all_refs.extend(brec.evidence_refs)
        for rec in clar_list:
            all_refs.extend(rec.evidence_refs)
            for item in rec.external_floor_decomposition:
                if isinstance(item, dict):
                    all_refs.extend(item.get("evidence_refs") or [])
            for item in rec.reference_comparison:
                if isinstance(item, dict):
                    all_refs.extend(item.get("evidence_refs") or [])
            for item in rec.alternatives_attempted_rejected:
                if isinstance(item, dict):
                    all_refs.extend(item.get("evidence_refs") or [])
        for review in belief_list:
            all_refs.extend(review.evidence_refs)
            all_refs.extend(review.raw_evidence_refs)
            if isinstance(review.challenge_experiment, dict):
                all_refs.extend(review.challenge_experiment.get("evidence_refs") or [])
        for proof in proof_list:
            all_refs.extend(proof.raw_evidence_refs)
            for item in proof.remaining_cost_attribution:
                if isinstance(item, dict):
                    all_refs.extend(item.get("evidence_refs") or [])
            for item in proof.alternatives_attempted:
                if isinstance(item, dict):
                    all_refs.extend(item.get("evidence_refs") or [])
        for approval in approval_list:
            all_refs.extend(approval.evidence_refs)
        deduped = _dedupe_refs(all_refs)
        if deduped:
            errors.extend(verify_evidence_refs(deduped, roots, ctx="scorecard.evidence_refs"))

    # Summary and coverage matrix.
    rows_by_id = {row.opportunity_id: row for row in rows}
    summary = {
        "total_opportunities": len(rows),
        "target_met": sum(1 for r in rows if _to_enum_value(r.status) == OpportunityStatus.target_met.value),
        "fallback_10x_with_clarification": sum(
            1 for r in rows if _to_enum_value(r.status) == OpportunityStatus.fallback_10x_with_clarification.value),
        "below_10x_exception_approved": sum(
            1 for r in rows if _to_enum_value(r.status) == OpportunityStatus.below_10x_exception_approved.value),
        "unresolved_failing": sum(
            1 for r in rows if _to_enum_value(r.status) == OpportunityStatus.unresolved_failing.value),
        "scope_coverage": {},
        "prior_targets_covered": 0,
        "prior_targets_total": len(ledger.prior_unresolved_targets),
    }
    coverage_matrix: dict[str, Any] = {"scope_kinds": {}, "journey_classes": {}, "prior_targets": {}}
    for entry in ledger.opportunities:
        for scope in entry.scope_kinds:
            sval = _to_enum_value(scope)
            summary["scope_coverage"][sval] = summary["scope_coverage"].get(sval, 0) + 1
            coverage_matrix["scope_kinds"].setdefault(sval, [])
            if entry.id not in coverage_matrix["scope_kinds"][sval]:
                coverage_matrix["scope_kinds"][sval].append(entry.id)
        jval = _to_enum_value(entry.journey_class)
        coverage_matrix["journey_classes"].setdefault(jval, [])
        if entry.id not in coverage_matrix["journey_classes"][jval]:
            coverage_matrix["journey_classes"][jval].append(entry.id)
    covered_prior = 0
    for target in ledger.prior_unresolved_targets:
        mapped = [oid for oid in target.opportunity_ids if oid in rows_by_id]
        coverage_matrix["prior_targets"][target.target_ref] = mapped
        manifest_ok = bool(mapped)
        for oid in target.opportunity_ids:
            entry = next((e for e in ledger.opportunities if e.id == oid), None)
            if entry is None:
                manifest_ok = False
                continue
            if "prior_unresolved_target" not in {_to_enum_value(s) for s in entry.scope_kinds}:
                manifest_ok = False
            if target.target_ref not in entry.reopened_from:
                manifest_ok = False
        if manifest_ok:
            covered_prior += 1
    summary["prior_targets_covered"] = covered_prior

    # Ensure one row per opportunity (duplicates would indicate corrupt input).
    if len(rows) != len(ledger.opportunities):
        errors.append(
            f"scorecard: row count {len(rows)} != ledger opportunities {len(ledger.opportunities)}")
    for row in rows:
        if _to_enum_value(row.status) == OpportunityStatus.unresolved_failing.value:
            summary_note = f"opportunity {row.opportunity_id} is unresolved_failing"
            if not any(row.opportunity_id in err for err in errors):
                errors.append(summary_note)
    valid = not errors and all(
        _to_enum_value(row.status) != OpportunityStatus.unresolved_failing.value for row in rows)

    scorecard = OpportunityScorecard(
        program_id=ledger.program_id or "043-extreme-perf-optimization",
        generated_at=generated_at, valid=valid, validation_errors=errors,
        primary_device_serial=ledger.primary_device_serial,
        baseline_run_ids=list(ledger.baseline_run_ids),
        after_run_ids=sorted({s.run_id for s in after_dataset.samples if s.run_id}),
        rows=rows, summary=summary, coverage_matrix=coverage_matrix,
        notes="Generated deterministically from raw samples, captures, and governance records.",
        result_records=result_records,
    )
    return scorecard.to_dict()


def render_scorecard_markdown(scorecard: dict[str, Any]) -> str:
    lines = [
        "# 043 Extreme Whole-App Optimization Scorecard",
        "",
        f"- Program: `{scorecard.get('program_id', '')}`",
        f"- Generated: `{scorecard.get('generated_at', '')}`",
        f"- Primary device: `{scorecard.get('primary_device_serial', '')}`",
        f"- Valid (closure gate): `{str(scorecard.get('valid')).lower()}`",
        f"- Baseline runs: {', '.join(f'`{r}`' for r in scorecard.get('baseline_run_ids', [])) or 'none'}",
        f"- After runs: {', '.join(f'`{r}`' for r in scorecard.get('after_run_ids', [])) or 'none'}",
        "",
        "## Summary",
        "",
        "| Metric | Count |",
        "| --- | ---: |",
    ]
    summary = scorecard.get("summary") or {}
    for key in ("total_opportunities", "target_met", "fallback_10x_with_clarification",
                "below_10x_exception_approved", "unresolved_failing", "prior_targets_covered",
                "prior_targets_total"):
        lines.append(f"| `{key}` | {summary.get(key, 0)} |")
    if summary.get("scope_coverage"):
        lines.append("")
        lines.append("### Scope coverage")
        lines.append("")
        for scope, count in sorted(summary["scope_coverage"].items()):
            lines.append(f"- `{scope}`: {count}")
    lines.extend([
        "",
        "## Opportunities",
        "",
        "| Rank | Opportunity | Journey | App-controlled multiplier | End-to-end multiplier | App status | E2E status | Final status | Baseline samples | After samples |",
        "| ---: | --- | --- | ---: | ---: | --- | --- | --- | ---: | ---: |",
    ])
    for row in scorecard.get("rows", []):
        app_mult = ("eliminated" if row.get("app_controlled_eliminated") else
                    (f"{row['app_controlled_multiplier']:.2f}x" if row.get("app_controlled_multiplier") is not None else "n/a"))
        e2e_mult = ("eliminated" if row.get("end_to_end_eliminated") else
                    (f"{row['end_to_end_multiplier']:.2f}x" if row.get("end_to_end_multiplier") is not None else "n/a"))
        lines.append(
            f"| {row.get('rank')} | `{row.get('opportunity_id')}` {row.get('title', '')} | "
            f"`{row.get('journey_class')}` | {app_mult} | {e2e_mult} | "
            f"`{row.get('app_controlled_status')}` | `{row.get('end_to_end_status')}` | "
            f"`{row.get('status')}` | {row.get('baseline_sample_count', 0)} | {row.get('after_sample_count', 0)} |"
        )
    if not scorecard.get("rows"):
        lines.append("| - | _none recorded_ | | | | | | | | |")
    errors = scorecard.get("validation_errors") or []
    if errors:
        lines.extend(["", "## Validation errors", ""])
        lines.extend(f"- {err}" for err in errors)
    lines.append("")
    return "\n".join(lines)
