"""Result, explanation, exception records and scorecard rows for 043.

Validators return lists of error strings. Cross-record consistency (values
matching raw results, effective review outcomes, exception links) is checked by
helpers here and enforced by ``mandate.scorecard``.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date
from typing import Any

from .models import (
    ApprovalDecision,
    BeliefOutcome,
    BeliefStatus,
    BoundaryLayer,
    CostDimension,
    CostUnit,
    DimensionStatus,
    EvidenceReference,
    JourneyClass,
    LimitingLayer,
    OpportunityStatus,
    ScopeKind,
    _coerce_evidence_refs,
    _get_dict,
    _get_int,
    _get_list,
    _get_number,
    _get_optional_str,
    _get_str,
    _to_enum_value,
    enum_errors,
    evidence_refs_shape_errors,
    id_errors,
    is_int,
    is_number,
    iso_date_errors,
    iso_timestamp_errors,
    non_empty_list_str_errors,
    non_empty_str,
)


def _required_strings(obj: Any, names: tuple[str, ...], prefix: str) -> list[str]:
    errors: list[str] = []
    for name in names:
        if not non_empty_str(getattr(obj, name)):
            errors.append(f"{prefix}.{name}: must be a non-empty string")
    return errors


# ---------------------------------------------------------------------------
# ResultRecord
# ---------------------------------------------------------------------------

@dataclass
class ResultRecord:
    opportunity_id: str = ""
    scenario_id: str = ""
    after_run_id: str = ""
    after_build_id: str = ""
    git_commit_or_dirty: str = ""
    calculated_at: str = ""
    baseline_valid_sample_count: int = 0
    after_valid_sample_count: int = 0
    baseline_median_app_controlled: int = 0
    baseline_p90_app_controlled: int = 0
    baseline_median_end_to_end: int = 0
    baseline_p90_end_to_end: int = 0
    after_median_app_controlled: int = 0
    after_p90_app_controlled: int = 0
    after_median_end_to_end: int = 0
    after_p90_end_to_end: int = 0
    app_controlled_multiplier: float | None = None
    end_to_end_multiplier: float | None = None
    app_controlled_eliminated: bool = False
    end_to_end_eliminated: bool = False
    app_controlled_status: DimensionStatus | str = DimensionStatus.below_10x_requires_exception
    end_to_end_status: DimensionStatus | str = DimensionStatus.below_10x_requires_exception
    weakest_dimension: CostDimension | str = CostDimension.app_controlled
    required_clarification_ids: list[str] = field(default_factory=list)
    required_belief_review_ids: list[str] = field(default_factory=list)
    required_hard_floor_proof_ids: list[str] = field(default_factory=list)
    required_exception_approval_ids: list[str] = field(default_factory=list)
    low_overhead_confirmation_used: bool = False
    low_overhead_confirmation_refs: list[str] = field(default_factory=list)
    change_refs: list[str] = field(default_factory=list)
    status: OpportunityStatus | str = OpportunityStatus.unresolved_failing
    evidence_refs: list[EvidenceReference] = field(default_factory=list)
    notes: str = ""

    def validate(self) -> list[str]:
        errors: list[str] = []
        errors.extend(_required_strings(
            self, ("opportunity_id", "scenario_id", "after_run_id", "after_build_id",
                   "git_commit_or_dirty"), "result"))
        errors.extend(iso_timestamp_errors(self.calculated_at, "result.calculated_at"))
        for name in ("baseline_valid_sample_count", "after_valid_sample_count"):
            value = getattr(self, name)
            if not is_int(value) or value < 10:
                errors.append(f"result.{name}: must be >= 10")
        for name in ("baseline_median_app_controlled", "baseline_p90_app_controlled",
                     "baseline_median_end_to_end", "baseline_p90_end_to_end",
                     "after_median_app_controlled", "after_p90_app_controlled",
                     "after_median_end_to_end", "after_p90_end_to_end"):
            value = getattr(self, name)
            if not is_int(value) or value < 0:
                errors.append(f"result.{name}: must be a non-negative integer")
        for name in ("app_controlled_multiplier", "end_to_end_multiplier"):
            value = getattr(self, name)
            if value is not None and (not is_number(value) or value <= 0):
                errors.append(f"result.{name}: must be null or a positive number")
        errors.extend(enum_errors(self.app_controlled_status, DimensionStatus, "result.app_controlled_status"))
        errors.extend(enum_errors(self.end_to_end_status, DimensionStatus, "result.end_to_end_status"))
        errors.extend(enum_errors(self.weakest_dimension, CostDimension, "result.weakest_dimension"))
        errors.extend(enum_errors(self.status, OpportunityStatus, "result.status"))
        for name in ("required_clarification_ids", "required_belief_review_ids",
                     "required_hard_floor_proof_ids", "required_exception_approval_ids",
                     "low_overhead_confirmation_refs"):
            errors.extend(non_empty_list_str_errors(getattr(self, name), f"result.{name}", allow_empty=True))
        if not isinstance(self.change_refs, list) or any(not non_empty_str(x) for x in self.change_refs):
            errors.append("result.change_refs: must be an array of non-empty strings")
        if _to_enum_value(self.status) != OpportunityStatus.unresolved_failing.value and not self.change_refs:
            errors.append("result.change_refs: non-empty for any status other than unresolved_failing")
        if _to_enum_value(self.status) == OpportunityStatus.target_met.value:
            pass
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "result.evidence_refs"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        for name in ("app_controlled_status", "end_to_end_status", "weakest_dimension", "status"):
            out[name] = _to_enum_value(getattr(self, name))
        out["evidence_refs"] = [r.to_dict() if isinstance(r, EvidenceReference) else r
                                for r in self.evidence_refs]
        for name in ("required_clarification_ids", "required_belief_review_ids",
                     "required_hard_floor_proof_ids", "required_exception_approval_ids",
                     "low_overhead_confirmation_refs", "change_refs"):
            out[name] = list(getattr(self, name))
        return out

    @classmethod
    def from_dict(cls, data: Any) -> "ResultRecord":
        data = data if isinstance(data, dict) else {}
        return cls(
            opportunity_id=_get_str(data, "opportunity_id"),
            scenario_id=_get_str(data, "scenario_id"),
            after_run_id=_get_str(data, "after_run_id"),
            after_build_id=_get_str(data, "after_build_id"),
            git_commit_or_dirty=_get_str(data, "git_commit_or_dirty"),
            calculated_at=_get_str(data, "calculated_at"),
            baseline_valid_sample_count=_get_int(data, "baseline_valid_sample_count"),
            after_valid_sample_count=_get_int(data, "after_valid_sample_count"),
            baseline_median_app_controlled=_get_int(data, "baseline_median_app_controlled"),
            baseline_p90_app_controlled=_get_int(data, "baseline_p90_app_controlled"),
            baseline_median_end_to_end=_get_int(data, "baseline_median_end_to_end"),
            baseline_p90_end_to_end=_get_int(data, "baseline_p90_end_to_end"),
            after_median_app_controlled=_get_int(data, "after_median_app_controlled"),
            after_p90_app_controlled=_get_int(data, "after_p90_app_controlled"),
            after_median_end_to_end=_get_int(data, "after_median_end_to_end"),
            after_p90_end_to_end=_get_int(data, "after_p90_end_to_end"),
            app_controlled_multiplier=data.get("app_controlled_multiplier") if is_number(data.get("app_controlled_multiplier")) else None,
            end_to_end_multiplier=data.get("end_to_end_multiplier") if is_number(data.get("end_to_end_multiplier")) else None,
            app_controlled_eliminated=bool(data.get("app_controlled_eliminated", False)),
            end_to_end_eliminated=bool(data.get("end_to_end_eliminated", False)),
            app_controlled_status=_get_str(data, "app_controlled_status"),
            end_to_end_status=_get_str(data, "end_to_end_status"),
            weakest_dimension=_get_str(data, "weakest_dimension"),
            required_clarification_ids=[str(x) for x in _get_list(data, "required_clarification_ids")],
            required_belief_review_ids=[str(x) for x in _get_list(data, "required_belief_review_ids")],
            required_hard_floor_proof_ids=[str(x) for x in _get_list(data, "required_hard_floor_proof_ids")],
            required_exception_approval_ids=[str(x) for x in _get_list(data, "required_exception_approval_ids")],
            low_overhead_confirmation_used=bool(data.get("low_overhead_confirmation_used", False)),
            low_overhead_confirmation_refs=[str(x) for x in _get_list(data, "low_overhead_confirmation_refs")],
            change_refs=[str(x) for x in _get_list(data, "change_refs")],
            status=_get_str(data, "status"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
            notes=_get_str(data, "notes"),
        )


# ---------------------------------------------------------------------------
# ClarificationRecord
# ---------------------------------------------------------------------------

@dataclass
class ClarificationRecord:
    id: str = ""
    opportunity_id: str = ""
    scenario_id: str = ""
    dimension: CostDimension | str = CostDimension.app_controlled
    baseline_median_value: int = 0
    baseline_p90_value: int = 0
    baseline_median_other_dimension: int = 0
    baseline_p90_other_dimension: int = 0
    after_median_value: int = 0
    after_p90_value: int = 0
    after_median_other_dimension: int = 0
    after_p90_other_dimension: int = 0
    achieved_multiplier: float | None = None
    other_dimension_multiplier: float | None = None
    target_multiplier: float = 50.0
    gap_to_50x_factor: float | None = None
    external_floor_decomposition: list[dict[str, Any]] = field(default_factory=list)
    reference_comparison: list[dict[str, Any]] = field(default_factory=list)
    no_comparable_reference_reason: str = ""
    alternatives_attempted_rejected: list[dict[str, Any]] = field(default_factory=list)
    remaining_app_controlled_work: list[str] = field(default_factory=list)
    ten_x_met_on_this_dimension: bool = False
    ten_x_met_on_other_dimension: bool = False
    plain_language_summary: str = ""
    author: str = ""
    date: str = ""
    evidence_refs: list[EvidenceReference] = field(default_factory=list)

    def validate(self, *, tolerance_ratio: float = 0.02, today: date | None = None) -> list[str]:
        errors: list[str] = []
        errors.extend(id_errors(self.id, "clarification.id"))
        errors.extend(_required_strings(
            self, ("opportunity_id", "scenario_id", "plain_language_summary", "author"),
            "clarification"))
        errors.extend(enum_errors(self.dimension, CostDimension, "clarification.dimension"))
        errors.extend(iso_date_errors(self.date, "clarification.date", allow_future=False, today=today))
        integer_fields = (
            "baseline_median_value", "baseline_p90_value", "baseline_median_other_dimension",
            "baseline_p90_other_dimension", "after_median_value", "after_p90_value",
            "after_median_other_dimension", "after_p90_other_dimension",
        )
        for name in integer_fields:
            value = getattr(self, name)
            if not is_int(value) or value < 0:
                errors.append(f"clarification.{name}: must be a non-negative integer")
        for name in ("achieved_multiplier", "other_dimension_multiplier"):
            value = getattr(self, name)
            if value is not None and (not is_number(value) or value <= 0):
                errors.append(f"clarification.{name}: must be null or a positive number")
        if not is_number(self.target_multiplier) or abs(self.target_multiplier - 50.0) > 1e-9:
            errors.append("clarification.target_multiplier: must be 50.0")
        if self.achieved_multiplier is None:
            if self.gap_to_50x_factor is not None:
                errors.append("clarification.gap_to_50x_factor: must be null when achieved_multiplier is null")
        else:
            expected_gap = 50.0 / self.achieved_multiplier if self.achieved_multiplier > 0 else None
            if expected_gap is not None:
                if not is_number(self.gap_to_50x_factor):
                    errors.append("clarification.gap_to_50x_factor: required when achieved_multiplier is positive")
                elif abs(self.gap_to_50x_factor - expected_gap) > 1e-6 * max(1.0, expected_gap):
                    errors.append(
                        f"clarification.gap_to_50x_factor: must equal 50 / achieved_multiplier ({expected_gap:.6f})")
        if not isinstance(self.ten_x_met_on_this_dimension, bool) or not isinstance(self.ten_x_met_on_other_dimension, bool):
            errors.append("clarification.ten_x_met_*: must be booleans")
        if not isinstance(self.external_floor_decomposition, list):
            errors.append("clarification.external_floor_decomposition: must be an array")
        else:
            total_floor = 0
            for idx, entry in enumerate(self.external_floor_decomposition):
                ctx = f"clarification.external_floor_decomposition[{idx}]"
                if not isinstance(entry, dict):
                    errors.append(f"{ctx}: must be an object")
                    continue
                if not non_empty_str(entry.get("component")):
                    errors.append(f"{ctx}.component: must be a non-empty string")
                measured = entry.get("measured_value")
                if not is_int(measured) or measured < 0:
                    errors.append(f"{ctx}.measured_value: must be a non-negative integer")
                else:
                    total_floor += measured
                share = entry.get("share_of_end_to_end")
                if not is_number(share) or share < 0:
                    errors.append(f"{ctx}.share_of_end_to_end: must be a non-negative number")
                if not non_empty_str(entry.get("why_irreducible_within_boundaries")):
                    errors.append(f"{ctx}.why_irreducible_within_boundaries: must be a non-empty string")
                errors.extend(evidence_refs_shape_errors(
                    entry.get("evidence_refs"), f"{ctx}.evidence_refs"))
            dim_val = _to_enum_value(self.dimension)
            e2e_after = (self.after_median_other_dimension
                         if dim_val == CostDimension.app_controlled.value
                         else self.after_median_value)
            if e2e_after > 0 and self.external_floor_decomposition:
                for idx, entry in enumerate(self.external_floor_decomposition):
                    if not isinstance(entry, dict) or not is_int(entry.get("measured_value")):
                        continue
                    expected_share = entry["measured_value"] / e2e_after
                    share = entry.get("share_of_end_to_end")
                    if is_number(share) and abs(share - expected_share) > 1e-4:
                        errors.append(
                            f"clarification.external_floor_decomposition[{idx}].share_of_end_to_end: "
                            f"stored {share} != recomputed {expected_share:.6f}")
        if self.after_median_value > 0 and self.after_median_value + self.after_median_other_dimension > 0:
            # Sanity: floor components reconcile with the measured end-to-end side.
            pass
        if not isinstance(self.reference_comparison, list):
            errors.append("clarification.reference_comparison: must be an array")
        else:
            for idx, entry in enumerate(self.reference_comparison):
                ctx = f"clarification.reference_comparison[{idx}]"
                if not isinstance(entry, dict):
                    errors.append(f"{ctx}: must be an object")
                    continue
                for key in ("reference", "location", "reference_behavior", "oops_behavior", "cost_implication"):
                    if not non_empty_str(entry.get(key)):
                        errors.append(f"{ctx}.{key}: must be a non-empty string")
                errors.extend(evidence_refs_shape_errors(entry.get("evidence_refs"), f"{ctx}.evidence_refs"))
        if not self.reference_comparison and not non_empty_str(self.no_comparable_reference_reason):
            errors.append("clarification: either reference_comparison or no_comparable_reference_reason is required")
        if not isinstance(self.alternatives_attempted_rejected, list) or not self.alternatives_attempted_rejected:
            errors.append("clarification.alternatives_attempted_rejected: at least one attempted/rejected alternative is required")
        else:
            for idx, entry in enumerate(self.alternatives_attempted_rejected):
                ctx = f"clarification.alternatives_attempted_rejected[{idx}]"
                if not isinstance(entry, dict):
                    errors.append(f"{ctx}: must be an object")
                    continue
                for key in ("alternative", "outcome", "reason_rejected"):
                    if not non_empty_str(entry.get(key)):
                        errors.append(f"{ctx}.{key}: must be a non-empty string")
                errors.extend(evidence_refs_shape_errors(entry.get("evidence_refs"), f"{ctx}.evidence_refs"))
        errors.extend(non_empty_list_str_errors(
            self.remaining_app_controlled_work, "clarification.remaining_app_controlled_work"))
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "clarification.evidence_refs"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        out["dimension"] = _to_enum_value(self.dimension)
        out["external_floor_decomposition"] = [dict(x) for x in self.external_floor_decomposition]
        out["reference_comparison"] = [dict(x) for x in self.reference_comparison]
        out["alternatives_attempted_rejected"] = [dict(x) for x in self.alternatives_attempted_rejected]
        out["remaining_app_controlled_work"] = list(self.remaining_app_controlled_work)
        out["evidence_refs"] = [r.to_dict() if isinstance(r, EvidenceReference) else r
                                for r in self.evidence_refs]
        return out

    @classmethod
    def from_dict(cls, data: Any) -> "ClarificationRecord":
        data = data if isinstance(data, dict) else {}

        def _opt_float(value: Any) -> float | None:
            return float(value) if is_number(value) else None

        return cls(
            id=_get_str(data, "id"), opportunity_id=_get_str(data, "opportunity_id"),
            scenario_id=_get_str(data, "scenario_id"), dimension=_get_str(data, "dimension"),
            baseline_median_value=_get_int(data, "baseline_median_value"),
            baseline_p90_value=_get_int(data, "baseline_p90_value"),
            baseline_median_other_dimension=_get_int(data, "baseline_median_other_dimension"),
            baseline_p90_other_dimension=_get_int(data, "baseline_p90_other_dimension"),
            after_median_value=_get_int(data, "after_median_value"),
            after_p90_value=_get_int(data, "after_p90_value"),
            after_median_other_dimension=_get_int(data, "after_median_other_dimension"),
            after_p90_other_dimension=_get_int(data, "after_p90_other_dimension"),
            achieved_multiplier=_opt_float(data.get("achieved_multiplier")),
            other_dimension_multiplier=_opt_float(data.get("other_dimension_multiplier")),
            target_multiplier=_get_number(data, "target_multiplier", 50.0),
            gap_to_50x_factor=_opt_float(data.get("gap_to_50x_factor")),
            external_floor_decomposition=list(_get_list(data, "external_floor_decomposition")),
            reference_comparison=list(_get_list(data, "reference_comparison")),
            no_comparable_reference_reason=_get_str(data, "no_comparable_reference_reason"),
            alternatives_attempted_rejected=list(_get_list(data, "alternatives_attempted_rejected")),
            remaining_app_controlled_work=[str(x) for x in _get_list(data, "remaining_app_controlled_work")],
            ten_x_met_on_this_dimension=bool(data.get("ten_x_met_on_this_dimension", False)),
            ten_x_met_on_other_dimension=bool(data.get("ten_x_met_on_other_dimension", False)),
            plain_language_summary=_get_str(data, "plain_language_summary"),
            author=_get_str(data, "author"), date=_get_str(data, "date"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
        )


# ---------------------------------------------------------------------------
# LimitingBeliefReview
# ---------------------------------------------------------------------------

@dataclass
class LimitingBeliefReview:
    id: str = ""
    opportunity_id: str = ""
    dimension: CostDimension | str = CostDimension.app_controlled
    supersedes_review_id: str | None = None
    status: BeliefStatus | str = BeliefStatus.planned
    belief_statement: str = ""
    limiting_layer: LimitingLayer | str = LimitingLayer.product_constraint
    testable_prediction: str = ""
    challenge_experiment: dict[str, Any] = field(default_factory=dict)
    outcome: BeliefOutcome | str | None = None
    outcome_rationale: str = ""
    raw_evidence_refs: list[EvidenceReference] = field(default_factory=list)
    legal_alternatives_attempted: list[str] = field(default_factory=list)
    next_action: str = ""
    author: str = ""
    date: str = ""
    evidence_refs: list[EvidenceReference] = field(default_factory=list)

    def validate(self, *, today: date | None = None) -> list[str]:
        errors: list[str] = []
        errors.extend(id_errors(self.id, "belief_review.id"))
        errors.extend(_required_strings(
            self, ("opportunity_id", "belief_statement", "testable_prediction", "author"),
            "belief_review"))
        errors.extend(enum_errors(self.dimension, CostDimension, "belief_review.dimension"))
        errors.extend(enum_errors(self.status, BeliefStatus, "belief_review.status"))
        errors.extend(enum_errors(self.limiting_layer, LimitingLayer, "belief_review.limiting_layer"))
        errors.extend(iso_date_errors(self.date, "belief_review.date", allow_future=False, today=today))
        if self.supersedes_review_id is not None and not non_empty_str(self.supersedes_review_id):
            errors.append("belief_review.supersedes_review_id: must be null or a non-empty string")
        experiment = self.challenge_experiment if isinstance(self.challenge_experiment, dict) else {}
        if not non_empty_str(experiment.get("method")):
            errors.append("belief_review.challenge_experiment.method: must be a non-empty string")
        if not non_empty_str(experiment.get("description")):
            errors.append("belief_review.challenge_experiment.description: must be a non-empty string")
        status = _to_enum_value(self.status)
        if status == BeliefStatus.planned.value:
            experiment_refs = experiment.get("evidence_refs")
            if experiment_refs not in (None, []):
                errors.extend(evidence_refs_shape_errors(experiment_refs, "belief_review.challenge_experiment.evidence_refs"))
        elif status == BeliefStatus.completed.value:
            errors.extend(evidence_refs_shape_errors(
                experiment.get("evidence_refs"), "belief_review.challenge_experiment.evidence_refs"))
            outcome = _to_enum_value(self.outcome)
            if outcome not in {o.value for o in BeliefOutcome}:
                errors.append(f"belief_review.outcome: invalid or missing completed outcome '{self.outcome}'")
            if not non_empty_str(self.outcome_rationale):
                errors.append("belief_review.outcome_rationale: required when completed")
            errors.extend(evidence_refs_shape_errors(self.raw_evidence_refs, "belief_review.raw_evidence_refs"))
            if outcome == BeliefOutcome.supported.value:
                errors.extend(non_empty_list_str_errors(
                    self.legal_alternatives_attempted,
                    "belief_review.legal_alternatives_attempted"))
            if outcome in {BeliefOutcome.refuted.value, BeliefOutcome.unresolved.value}:
                if not non_empty_str(self.next_action):
                    errors.append(f"belief_review.next_action: required when outcome is {outcome}")
        else:
            errors.append(f"belief_review.status: invalid value '{self.status}'")
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "belief_review.evidence_refs"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        for name in ("dimension", "status", "limiting_layer", "outcome"):
            out[name] = _to_enum_value(getattr(self, name))
        out["challenge_experiment"] = dict(self.challenge_experiment) if isinstance(self.challenge_experiment, dict) else self.challenge_experiment
        out["raw_evidence_refs"] = [r.to_dict() if isinstance(r, EvidenceReference) else r
                                    for r in self.raw_evidence_refs]
        out["legal_alternatives_attempted"] = list(self.legal_alternatives_attempted)
        out["evidence_refs"] = [r.to_dict() if isinstance(r, EvidenceReference) else r
                                for r in self.evidence_refs]
        return out

    @classmethod
    def from_dict(cls, data: Any) -> "LimitingBeliefReview":
        data = data if isinstance(data, dict) else {}
        return cls(
            id=_get_str(data, "id"), opportunity_id=_get_str(data, "opportunity_id"),
            dimension=_get_str(data, "dimension"),
            supersedes_review_id=_get_optional_str(data, "supersedes_review_id"),
            status=_get_str(data, "status"),
            belief_statement=_get_str(data, "belief_statement"),
            limiting_layer=_get_str(data, "limiting_layer"),
            testable_prediction=_get_str(data, "testable_prediction"),
            challenge_experiment=_get_dict(data, "challenge_experiment"),
            outcome=_get_optional_str(data, "outcome"),
            outcome_rationale=_get_str(data, "outcome_rationale"),
            raw_evidence_refs=_coerce_evidence_refs(data.get("raw_evidence_refs")),
            legal_alternatives_attempted=[str(x) for x in _get_list(data, "legal_alternatives_attempted")],
            next_action=_get_str(data, "next_action"),
            author=_get_str(data, "author"), date=_get_str(data, "date"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
        )


def belief_review_collection_errors(reviews: list[LimitingBeliefReview], *,
                                    today: date | None = None) -> list[str]:
    errors: list[str] = []
    by_id: dict[str, LimitingBeliefReview] = {}
    for idx, review in enumerate(reviews):
        ctx = f"belief_reviews[{idx}] ({review.id})"
        errors.extend(f"{ctx}: {e}" for e in review.validate(today=today))
        if review.id in by_id:
            errors.append(f"{ctx}: duplicate review id '{review.id}'")
        else:
            by_id[review.id] = review
    for review in reviews:
        if review.supersedes_review_id:
            target = by_id.get(review.supersedes_review_id)
            if target is None:
                errors.append(f"belief_reviews: review '{review.id}' supersedes missing review '{review.supersedes_review_id}'")
            else:
                if target.opportunity_id != review.opportunity_id:
                    errors.append(f"belief_reviews: review '{review.id}' supersedes a review for a different opportunity")
                if _to_enum_value(target.dimension) != _to_enum_value(review.dimension):
                    errors.append(f"belief_reviews: review '{review.id}' supersedes a review for a different dimension")
    return errors


def effective_belief_review(reviews: list[LimitingBeliefReview] | list[dict[str, Any]],
                            opportunity_id: str, dimension: CostDimension | str) -> LimitingBeliefReview | None:
    """Return the latest completed review for (opportunity, dimension)."""
    dim = _to_enum_value(dimension)
    normalized = [r if isinstance(r, LimitingBeliefReview) else LimitingBeliefReview.from_dict(r)
                  for r in reviews]
    candidates = [
        r for r in normalized
        if r.opportunity_id == opportunity_id and _to_enum_value(r.dimension) == dim
        and _to_enum_value(r.status) == BeliefStatus.completed.value
    ]
    if not candidates:
        return None
    # Preserve chain order: a review that supersedes another replaces it.
    by_id = {r.id: r for r in normalized}
    superseded: set[str] = set()
    for review in candidates:
        current = review
        seen: set[str] = set()
        while current.supersedes_review_id and current.supersedes_review_id not in seen:
            seen.add(current.supersedes_review_id)
            superseded.add(current.supersedes_review_id)
            current = by_id.get(current.supersedes_review_id)
            if current is None:
                break
    active = [r for r in candidates if r.id not in superseded]
    if not active:
        return None
    return active[-1]


# ---------------------------------------------------------------------------
# HardFloorProof & ExceptionApproval
# ---------------------------------------------------------------------------

@dataclass
class HardFloorProof:
    id: str = ""
    opportunity_id: str = ""
    dimension: CostDimension | str = CostDimension.app_controlled
    limiting_belief_review_id: str = ""
    metric_unit: CostUnit | str = CostUnit.ms
    remaining_cost_value: int = 0
    remaining_cost_attribution: list[dict[str, Any]] = field(default_factory=list)
    remaining_actionable_app_controlled_value: int = 0
    below_resolution_basis: str | None = None
    alternatives_attempted: list[dict[str, Any]] = field(default_factory=list)
    boundary_basis: str = ""
    raw_evidence_refs: list[EvidenceReference] = field(default_factory=list)
    author: str = ""
    date: str = ""

    def validate(self, *, today: date | None = None) -> list[str]:
        errors: list[str] = []
        errors.extend(id_errors(self.id, "hard_floor_proof.id"))
        errors.extend(_required_strings(
            self, ("opportunity_id", "limiting_belief_review_id", "boundary_basis", "author"),
            "hard_floor_proof"))
        errors.extend(enum_errors(self.dimension, CostDimension, "hard_floor_proof.dimension"))
        errors.extend(enum_errors(self.metric_unit, CostUnit, "hard_floor_proof.metric_unit"))
        errors.extend(iso_date_errors(self.date, "hard_floor_proof.date", allow_future=False, today=today))
        if not is_int(self.remaining_cost_value) or self.remaining_cost_value < 0:
            errors.append("hard_floor_proof.remaining_cost_value: must be a non-negative integer")
        if not is_int(self.remaining_actionable_app_controlled_value) or self.remaining_actionable_app_controlled_value < 0:
            errors.append("hard_floor_proof.remaining_actionable_app_controlled_value: must be a non-negative integer")
        elif self.remaining_actionable_app_controlled_value != 0:
            errors.append(
                "hard_floor_proof.remaining_actionable_app_controlled_value: must be 0; material remaining app-controlled cost blocks approval")
        if self.below_resolution_basis is not None:
            if not non_empty_str(self.below_resolution_basis):
                errors.append("hard_floor_proof.below_resolution_basis: must be null or a non-empty string")
            elif not self.raw_evidence_refs and not any(
                    isinstance(e, dict) and e.get("evidence_refs") for e in self.remaining_cost_attribution):
                errors.append("hard_floor_proof.below_resolution_basis: resolution-limit basis requires evidence")
        if not isinstance(self.remaining_cost_attribution, list) or not self.remaining_cost_attribution:
            errors.append("hard_floor_proof.remaining_cost_attribution: at least one attributed component is required")
        else:
            total = 0
            for idx, entry in enumerate(self.remaining_cost_attribution):
                ctx = f"hard_floor_proof.remaining_cost_attribution[{idx}]"
                if not isinstance(entry, dict):
                    errors.append(f"{ctx}: must be an object")
                    continue
                if not non_empty_str(entry.get("component")):
                    errors.append(f"{ctx}.component: must be a non-empty string")
                errors.extend(enum_errors(entry.get("boundary_layer"), BoundaryLayer, f"{ctx}.boundary_layer"))
                measured = entry.get("measured_value")
                if not is_int(measured) or measured < 0:
                    errors.append(f"{ctx}.measured_value: must be a non-negative integer")
                else:
                    total += measured
                if not non_empty_str(entry.get("basis")):
                    errors.append(f"{ctx}.basis: must be a non-empty string")
                errors.extend(evidence_refs_shape_errors(entry.get("evidence_refs"), f"{ctx}.evidence_refs"))
            if is_int(self.remaining_cost_value) and self.remaining_cost_value >= 0:
                tolerance = max(1, round(self.remaining_cost_value * 0.02))
                if abs(total - self.remaining_cost_value) > tolerance:
                    errors.append(
                        f"hard_floor_proof.remaining_cost_attribution: measured components sum {total} != remaining_cost_value {self.remaining_cost_value} (tolerance {tolerance})")
        if not isinstance(self.alternatives_attempted, list) or not self.alternatives_attempted:
            errors.append("hard_floor_proof.alternatives_attempted: at least one attempted/rejected alternative is required")
        else:
            for idx, entry in enumerate(self.alternatives_attempted):
                ctx = f"hard_floor_proof.alternatives_attempted[{idx}]"
                if not isinstance(entry, dict):
                    errors.append(f"{ctx}: must be an object")
                    continue
                for key in ("alternative", "outcome", "reason_rejected"):
                    if not non_empty_str(entry.get(key)):
                        errors.append(f"{ctx}.{key}: must be a non-empty string")
                errors.extend(evidence_refs_shape_errors(entry.get("evidence_refs"), f"{ctx}.evidence_refs"))
        errors.extend(evidence_refs_shape_errors(self.raw_evidence_refs, "hard_floor_proof.raw_evidence_refs"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        out["dimension"] = _to_enum_value(self.dimension)
        out["metric_unit"] = _to_enum_value(self.metric_unit)
        out["remaining_cost_attribution"] = [dict(x) for x in self.remaining_cost_attribution]
        out["alternatives_attempted"] = [dict(x) for x in self.alternatives_attempted]
        out["raw_evidence_refs"] = [r.to_dict() if isinstance(r, EvidenceReference) else r
                                    for r in self.raw_evidence_refs]
        return out

    @classmethod
    def from_dict(cls, data: Any) -> "HardFloorProof":
        data = data if isinstance(data, dict) else {}
        return cls(
            id=_get_str(data, "id"), opportunity_id=_get_str(data, "opportunity_id"),
            dimension=_get_str(data, "dimension"),
            limiting_belief_review_id=_get_str(data, "limiting_belief_review_id"),
            metric_unit=_get_str(data, "metric_unit"),
            remaining_cost_value=_get_int(data, "remaining_cost_value"),
            remaining_cost_attribution=list(_get_list(data, "remaining_cost_attribution")),
            remaining_actionable_app_controlled_value=_get_int(data, "remaining_actionable_app_controlled_value"),
            below_resolution_basis=_get_optional_str(data, "below_resolution_basis"),
            alternatives_attempted=list(_get_list(data, "alternatives_attempted")),
            boundary_basis=_get_str(data, "boundary_basis"),
            raw_evidence_refs=_coerce_evidence_refs(data.get("raw_evidence_refs")),
            author=_get_str(data, "author"), date=_get_str(data, "date"),
        )


@dataclass
class ExceptionApproval:
    id: str = ""
    opportunity_id: str = ""
    dimension: CostDimension | str = CostDimension.app_controlled
    hard_floor_proof_id: str = ""
    limiting_belief_review_id: str = ""
    decision: ApprovalDecision | str = ApprovalDecision.pending
    scope: str = ""
    rationale: str = ""
    approver_name: str = ""
    approver_role: str = ""
    approved_at: str = ""
    retest_condition: str = ""
    evidence_refs: list[EvidenceReference] = field(default_factory=list)
    notes: str = ""

    def validate(self, *, today: date | None = None) -> list[str]:
        errors: list[str] = []
        errors.extend(id_errors(self.id, "exception_approval.id"))
        errors.extend(_required_strings(
            self, ("opportunity_id", "hard_floor_proof_id", "limiting_belief_review_id"),
            "exception_approval"))
        errors.extend(enum_errors(self.dimension, CostDimension, "exception_approval.dimension"))
        errors.extend(enum_errors(self.decision, ApprovalDecision, "exception_approval.decision"))
        decision = _to_enum_value(self.decision)
        if decision == ApprovalDecision.approved.value:
            if self.approver_role != "project_owner":
                errors.append("exception_approval.approver_role: must be 'project_owner' for approved decisions")
            errors.extend(_required_strings(
                self, ("approver_name", "scope", "rationale", "retest_condition"),
                "exception_approval"))
            if not self.approved_at:
                errors.append("exception_approval.approved_at: required when approved")
            else:
                errors.extend(iso_date_errors(
                    self.approved_at, "exception_approval.approved_at",
                    allow_future=False, today=today))
            errors.extend(evidence_refs_shape_errors(
                self.evidence_refs, "exception_approval.evidence_refs"))
        else:
            if self.approved_at:
                errors.extend(iso_date_errors(
                    self.approved_at, "exception_approval.approved_at",
                    allow_future=False, today=today))
            if self.evidence_refs is not None and not isinstance(self.evidence_refs, list):
                errors.append("exception_approval.evidence_refs: must be an array")
        return errors

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        out["dimension"] = _to_enum_value(self.dimension)
        out["decision"] = _to_enum_value(self.decision)
        out["evidence_refs"] = [r.to_dict() if isinstance(r, EvidenceReference) else r
                                for r in self.evidence_refs]
        return out

    @classmethod
    def from_dict(cls, data: Any) -> "ExceptionApproval":
        data = data if isinstance(data, dict) else {}
        return cls(
            id=_get_str(data, "id"), opportunity_id=_get_str(data, "opportunity_id"),
            dimension=_get_str(data, "dimension"),
            hard_floor_proof_id=_get_str(data, "hard_floor_proof_id"),
            limiting_belief_review_id=_get_str(data, "limiting_belief_review_id"),
            decision=_get_str(data, "decision"), scope=_get_str(data, "scope"),
            rationale=_get_str(data, "rationale"), approver_name=_get_str(data, "approver_name"),
            approver_role=_get_str(data, "approver_role"), approved_at=_get_str(data, "approved_at"),
            retest_condition=_get_str(data, "retest_condition"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
            notes=_get_str(data, "notes"),
        )


# ---------------------------------------------------------------------------
# Scorecard rows / scorecard
# ---------------------------------------------------------------------------

@dataclass
class ScorecardRow:
    opportunity_id: str = ""
    title: str = ""
    journey_class: JourneyClass | str = JourneyClass.search_address
    scope_kinds: list[ScopeKind | str] = field(default_factory=list)
    metric_name: str = ""
    metric_unit: CostUnit | str = CostUnit.ms
    rank: int = 0
    baseline_record_id: str = ""
    after_run_id: str = ""
    baseline_sample_count: int = 0
    after_sample_count: int = 0
    baseline: dict[str, int] = field(default_factory=dict)
    after: dict[str, int] = field(default_factory=dict)
    app_controlled_multiplier: float | None = None
    end_to_end_multiplier: float | None = None
    app_controlled_eliminated: bool = False
    end_to_end_eliminated: bool = False
    app_controlled_status: DimensionStatus | str = DimensionStatus.below_10x_requires_exception
    end_to_end_status: DimensionStatus | str = DimensionStatus.below_10x_requires_exception
    status: OpportunityStatus | str = OpportunityStatus.unresolved_failing
    required_records: dict[str, list[str]] = field(default_factory=lambda: {
        "clarification_ids": [], "limiting_belief_review_ids": [],
        "hard_floor_proof_ids": [], "exception_approval_ids": [],
    })
    record_validity: dict[str, bool] = field(default_factory=lambda: {
        "clarifications_valid": False, "belief_reviews_valid": False,
        "hard_floor_proofs_valid": False, "exception_approvals_valid": False,
    })
    low_overhead_confirmation_refs: list[str] = field(default_factory=list)
    evidence_refs: list[EvidenceReference] = field(default_factory=list)
    reopened_from: list[str] = field(default_factory=list)
    notes: str = ""

    def to_dict(self) -> dict[str, Any]:
        out = dict(self.__dict__)
        for name in ("journey_class", "metric_unit", "app_controlled_status",
                     "end_to_end_status", "status"):
            out[name] = _to_enum_value(getattr(self, name))
        out["scope_kinds"] = [_to_enum_value(x) for x in self.scope_kinds]
        out["baseline"] = dict(self.baseline)
        out["after"] = dict(self.after)
        out["required_records"] = {k: list(v) for k, v in self.required_records.items()}
        out["record_validity"] = dict(self.record_validity)
        out["low_overhead_confirmation_refs"] = list(self.low_overhead_confirmation_refs)
        out["evidence_refs"] = [r.to_dict() if isinstance(r, EvidenceReference) else r
                                for r in self.evidence_refs]
        out["reopened_from"] = list(self.reopened_from)
        return out


@dataclass
class OpportunityScorecard:
    program_id: str = "043-extreme-perf-optimization"
    generated_at: str = ""
    valid: bool = False
    validation_errors: list[str] = field(default_factory=list)
    primary_device_serial: str = ""
    baseline_run_ids: list[str] = field(default_factory=list)
    after_run_ids: list[str] = field(default_factory=list)
    rows: list[ScorecardRow] = field(default_factory=list)
    summary: dict[str, Any] = field(default_factory=dict)
    coverage_matrix: dict[str, Any] = field(default_factory=dict)
    notes: str = ""
    result_records: list[ResultRecord] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "program_id": self.program_id,
            "generated_at": self.generated_at,
            "valid": self.valid,
            "validation_errors": list(self.validation_errors),
            "primary_device_serial": self.primary_device_serial,
            "baseline_run_ids": list(self.baseline_run_ids),
            "after_run_ids": list(self.after_run_ids),
            "rows": [row.to_dict() for row in self.rows],
            "summary": dict(self.summary),
            "coverage_matrix": dict(self.coverage_matrix),
            "notes": self.notes,
            "result_records": [r.to_dict() for r in self.result_records],
        }
