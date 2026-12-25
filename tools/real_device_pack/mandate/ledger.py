"""Opportunity ledger models and whole-app coverage/approval gate for 043."""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, datetime
import json
from pathlib import Path
from typing import Any

from .capture import MeasurementDataset
from .baseline import BaselineRecord, validate_baseline_record
from .models import (
    PRIMARY_DEVICE_SERIAL,
    ApprovalDecision,
    CostUnit,
    EvidenceReference,
    JourneyClass,
    LimitingLayer,
    MeasurementPhase,
    OpportunityStatus,
    OwnerLayer,
    ScopeKind,
    TargetTier,
    _coerce_evidence_refs,
    _get_dict,
    _get_int,
    _get_list,
    _get_optional_str,
    _get_str,
    _to_enum_value,
    enum_errors,
    evidence_refs_shape_errors,
    id_errors,
    is_int,
    iso_date_errors,
    iso_timestamp_errors,
    non_empty_list_str_errors,
    non_empty_str,
    verify_evidence_refs,
)
from .records import ResultRecord

PATH_SCOPE_KINDS = ("primary_journey", "startup_resume", "background_idle", "resource_memory")
FINAL_STATUSES = {
    "target_met", "fallback_10x_with_clarification",
    "below_10x_exception_approved", "unresolved_failing",
}
REQUIRED_PRIOR_TARGET_TOKENS = (
    # All nine 042 failing flow classes.
    "empty_start_first_search", "warm_search", "search_from_active_page",
    "suggestion_history_bookmark", "typed_url", "hidden_bottom_bar",
    "in_page_anchor", "link_navigation", "back_forward",
    # All 040 ceiling-proof items.
    "CEIL-SC003-DISPLAY-FALLBACK", "CEIL-SC004-COLD-OS-LAUNCH",
    "CEIL-SC005-GECKOVIEW-RSS", "CEIL-SC006-A11Y-WMS",
)


@dataclass
class OpportunityEntry:
    id: str = ""
    title: str = ""
    description: str = ""
    journey_class: JourneyClass | str = JourneyClass.search_address
    scope_kinds: list[ScopeKind | str] = field(default_factory=list)
    hotspot_locations: list[str] = field(default_factory=list)
    owner: str = ""
    owner_layer: OwnerLayer | str = OwnerLayer.app_state
    metric_name: str = ""
    metric_unit: CostUnit | str = CostUnit.ms
    baseline_record_id: str = ""
    target_tier: TargetTier | str = TargetTier.extreme_50x_200x
    initial_limiting_belief: dict[str, Any] = field(default_factory=dict)
    rank: int = 0
    status: OpportunityStatus | str = OpportunityStatus.proposed
    reopened_from: list[str] = field(default_factory=list)
    change_refs: list[str] = field(default_factory=list)
    p90_regression_justification: str = ""
    created_at: str = ""
    updated_at: str = ""
    evidence_refs: list[EvidenceReference] = field(default_factory=list)

    def validate(self) -> list[str]:
        errors: list[str] = []
        errors.extend(id_errors(self.id, "opportunity.id"))
        for name in ("title", "description", "owner", "metric_name", "baseline_record_id"):
            if not non_empty_str(getattr(self, name)):
                errors.append(f"opportunity.{name}: must be a non-empty string")
        errors.extend(enum_errors(self.journey_class, JourneyClass, "opportunity.journey_class"))
        errors.extend(enum_errors(self.owner_layer, OwnerLayer, "opportunity.owner_layer"))
        errors.extend(enum_errors(self.metric_unit, CostUnit, "opportunity.metric_unit"))
        errors.extend(enum_errors(self.target_tier, TargetTier, "opportunity.target_tier"))
        if _to_enum_value(self.target_tier) != TargetTier.extreme_50x_200x.value:
            errors.append("opportunity.target_tier: must be extreme_50x_200x")
        errors.extend(enum_errors(self.status, OpportunityStatus, "opportunity.status"))
        scopes = self.scope_kinds if isinstance(self.scope_kinds, list) else []
        if not isinstance(self.scope_kinds, list) or not scopes:
            errors.append("opportunity.scope_kinds: must be a non-empty array")
        else:
            seen_scopes: set[str] = set()
            for idx, scope in enumerate(scopes):
                errors.extend(enum_errors(scope, ScopeKind, f"opportunity.scope_kinds[{idx}]"))
                val = _to_enum_value(scope)
                if val in seen_scopes:
                    errors.append(f"opportunity.scope_kinds: duplicate '{val}'")
                seen_scopes.add(val)
            if not (seen_scopes & set(PATH_SCOPE_KINDS)):
                errors.append("opportunity.scope_kinds: must include at least one primary journey/startup/background/resource scope")
            has_prior = ScopeKind.prior_unresolved_target.value in seen_scopes
            reopened = self.reopened_from if isinstance(self.reopened_from, list) else []
            if has_prior != bool(reopened):
                errors.append("opportunity.scope_kinds: prior_unresolved_target must be present iff reopened_from is non-empty")
        errors.extend(non_empty_list_str_errors(self.hotspot_locations, "opportunity.hotspot_locations"))
        if not is_int(self.rank) or self.rank < 1:
            errors.append("opportunity.rank: must be a positive integer")
        if not isinstance(self.reopened_from, list) or any(not non_empty_str(x) for x in self.reopened_from):
            errors.append("opportunity.reopened_from: must be an array of non-empty strings")
        if not isinstance(self.change_refs, list) or any(not non_empty_str(x) for x in self.change_refs):
            errors.append("opportunity.change_refs: must be an array of non-empty strings")
        errors.extend(iso_timestamp_errors(self.created_at, "opportunity.created_at"))
        errors.extend(iso_timestamp_errors(self.updated_at, "opportunity.updated_at"))
        belief = self.initial_limiting_belief if isinstance(self.initial_limiting_belief, dict) else {}
        if not isinstance(self.initial_limiting_belief, dict):
            errors.append("opportunity.initial_limiting_belief: must be an object")
        for key in ("review_id", "statement", "testable_prediction", "planned_experiment"):
            if not non_empty_str(belief.get(key)):
                errors.append(f"opportunity.initial_limiting_belief.{key}: must be a non-empty string")
        errors.extend(enum_errors(
            belief.get("limiting_layer"), LimitingLayer,
            "opportunity.initial_limiting_belief.limiting_layer"))
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "opportunity.evidence_refs"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id, "title": self.title, "description": self.description,
            "journey_class": _to_enum_value(self.journey_class),
            "scope_kinds": [_to_enum_value(x) for x in self.scope_kinds],
            "hotspot_locations": list(self.hotspot_locations), "owner": self.owner,
            "owner_layer": _to_enum_value(self.owner_layer), "metric_name": self.metric_name,
            "metric_unit": _to_enum_value(self.metric_unit),
            "baseline_record_id": self.baseline_record_id,
            "target_tier": _to_enum_value(self.target_tier),
            "initial_limiting_belief": dict(self.initial_limiting_belief),
            "rank": self.rank, "status": _to_enum_value(self.status),
            "reopened_from": list(self.reopened_from), "change_refs": list(self.change_refs),
            "p90_regression_justification": self.p90_regression_justification,
            "created_at": self.created_at, "updated_at": self.updated_at,
            "evidence_refs": [r.to_dict() if isinstance(r, EvidenceReference) else r
                              for r in self.evidence_refs],
        }

    @classmethod
    def from_dict(cls, data: Any) -> "OpportunityEntry":
        data = data if isinstance(data, dict) else {}
        return cls(
            id=_get_str(data, "id"), title=_get_str(data, "title"),
            description=_get_str(data, "description"), journey_class=_get_str(data, "journey_class"),
            scope_kinds=list(_get_list(data, "scope_kinds")),
            hotspot_locations=[str(x) for x in _get_list(data, "hotspot_locations")],
            owner=_get_str(data, "owner"), owner_layer=_get_str(data, "owner_layer"),
            metric_name=_get_str(data, "metric_name"), metric_unit=_get_str(data, "metric_unit"),
            baseline_record_id=_get_str(data, "baseline_record_id"),
            target_tier=_get_str(data, "target_tier"),
            initial_limiting_belief=_get_dict(data, "initial_limiting_belief"),
            rank=_get_int(data, "rank"), status=_get_str(data, "status"),
            reopened_from=[str(x) for x in _get_list(data, "reopened_from")],
            change_refs=[str(x) for x in _get_list(data, "change_refs")],
            p90_regression_justification=_get_str(data, "p90_regression_justification"),
            created_at=_get_str(data, "created_at"), updated_at=_get_str(data, "updated_at"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
        )


@dataclass
class LedgerApproval:
    decision: ApprovalDecision | str = ApprovalDecision.pending
    reviewed_by: str = ""
    approved_at: str = ""
    scope_note: str = ""
    evidence_refs: list[EvidenceReference] = field(default_factory=list)

    def validate(self, *, today: date | None = None) -> list[str]:
        errors: list[str] = []
        errors.extend(enum_errors(self.decision, ApprovalDecision, "ledger_approval.decision"))
        decision = _to_enum_value(self.decision)
        if decision in {ApprovalDecision.approved.value, ApprovalDecision.rejected.value}:
            if not non_empty_str(self.reviewed_by):
                errors.append("ledger_approval.reviewed_by: required when approved/rejected")
            if not self.approved_at:
                errors.append("ledger_approval.approved_at: required when approved/rejected")
            else:
                errors.extend(iso_date_errors(
                    self.approved_at, "ledger_approval.approved_at",
                    allow_future=False, today=today))
        if decision == ApprovalDecision.approved.value:
            if not non_empty_str(self.scope_note):
                errors.append("ledger_approval.scope_note: required when approved")
            errors.extend(evidence_refs_shape_errors(
                self.evidence_refs, "ledger_approval.evidence_refs"))
        elif self.evidence_refs is not None and not isinstance(self.evidence_refs, list):
            errors.append("ledger_approval.evidence_refs: must be an array")
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "decision": _to_enum_value(self.decision), "reviewed_by": self.reviewed_by,
            "approved_at": self.approved_at, "scope_note": self.scope_note,
            "evidence_refs": [r.to_dict() if isinstance(r, EvidenceReference) else r
                              for r in self.evidence_refs],
        }

    @classmethod
    def from_dict(cls, data: Any) -> "LedgerApproval":
        data = data if isinstance(data, dict) else {}
        return cls(
            decision=_get_str(data, "decision"), reviewed_by=_get_str(data, "reviewed_by"),
            approved_at=_get_str(data, "approved_at"), scope_note=_get_str(data, "scope_note"),
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
        )


@dataclass
class PriorUnresolvedTarget:
    target_ref: str = ""
    source_spec: str = ""
    source_evidence_ref: EvidenceReference = field(default_factory=EvidenceReference)
    opportunity_ids: list[str] = field(default_factory=list)

    def validate(self) -> list[str]:
        errors: list[str] = []
        if not non_empty_str(self.target_ref):
            errors.append("prior_target.target_ref: must be a non-empty string")
        if not non_empty_str(self.source_spec):
            errors.append("prior_target.source_spec: must be a non-empty string")
        ref_errors = evidence_refs_shape_errors([self.source_evidence_ref], "prior_target.source_evidence_ref")
        errors.extend(ref_errors)
        errors.extend(non_empty_list_str_errors(self.opportunity_ids, "prior_target.opportunity_ids"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "target_ref": self.target_ref, "source_spec": self.source_spec,
            "source_evidence_ref": (self.source_evidence_ref.to_dict()
                                    if isinstance(self.source_evidence_ref, EvidenceReference)
                                    else self.source_evidence_ref),
            "opportunity_ids": list(self.opportunity_ids),
        }

    @classmethod
    def from_dict(cls, data: Any) -> "PriorUnresolvedTarget":
        data = data if isinstance(data, dict) else {}
        ref = data.get("source_evidence_ref")
        return cls(
            target_ref=_get_str(data, "target_ref"), source_spec=_get_str(data, "source_spec"),
            source_evidence_ref=(ref if isinstance(ref, EvidenceReference)
                                 else EvidenceReference.from_dict(ref)),
            opportunity_ids=[str(x) for x in _get_list(data, "opportunity_ids")],
        )


@dataclass
class LedgerChangeLogEntry:
    at: str = ""
    change: str = ""
    opportunity_ids: list[str] = field(default_factory=list)
    evidence_refs: list[EvidenceReference] = field(default_factory=list)

    def validate(self) -> list[str]:
        errors: list[str] = []
        errors.extend(iso_timestamp_errors(self.at, "change_log.at"))
        if not non_empty_str(self.change):
            errors.append("change_log.change: must be a non-empty string")
        errors.extend(non_empty_list_str_errors(self.opportunity_ids, "change_log.opportunity_ids"))
        errors.extend(evidence_refs_shape_errors(self.evidence_refs, "change_log.evidence_refs"))
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "at": self.at, "change": self.change,
            "opportunity_ids": list(self.opportunity_ids),
            "evidence_refs": [r.to_dict() if isinstance(r, EvidenceReference) else r
                              for r in self.evidence_refs],
        }

    @classmethod
    def from_dict(cls, data: Any) -> "LedgerChangeLogEntry":
        data = data if isinstance(data, dict) else {}
        return cls(
            at=_get_str(data, "at"), change=_get_str(data, "change"),
            opportunity_ids=[str(x) for x in _get_list(data, "opportunity_ids")],
            evidence_refs=_coerce_evidence_refs(data.get("evidence_refs")),
        )


@dataclass
class OpportunityLedger:
    program_id: str = ""
    version: int = 0
    generated_at: str = ""
    updated_at: str = ""
    primary_device_serial: str = ""
    baseline_run_ids: list[str] = field(default_factory=list)
    ledger_approval: LedgerApproval = field(default_factory=LedgerApproval)
    prior_unresolved_targets: list[PriorUnresolvedTarget] = field(default_factory=list)
    opportunities: list[OpportunityEntry] = field(default_factory=list)
    change_log: list[LedgerChangeLogEntry] = field(default_factory=list)
    notes: str = ""
    baseline_records: list[Any] = field(default_factory=list)
    result_records: list[ResultRecord] = field(default_factory=list)
    embedded_reviews: list[Any] = field(default_factory=list)

    @classmethod
    def from_dict(cls, data: Any) -> "OpportunityLedger":
        data = data if isinstance(data, dict) else {}
        approval_raw = data.get("ledger_approval")
        ledger = cls(
            program_id=_get_str(data, "program_id"),
            version=_get_int(data, "version"),
            generated_at=_get_str(data, "generated_at"),
            updated_at=_get_str(data, "updated_at"),
            primary_device_serial=_get_str(data, "primary_device_serial"),
            baseline_run_ids=[str(x) for x in _get_list(data, "baseline_run_ids")],
            ledger_approval=(approval_raw if isinstance(approval_raw, LedgerApproval)
                             else LedgerApproval.from_dict(approval_raw)),
            prior_unresolved_targets=[
                item if isinstance(item, PriorUnresolvedTarget) else PriorUnresolvedTarget.from_dict(item)
                for item in _get_list(data, "prior_unresolved_targets")
            ],
            opportunities=[
                item if isinstance(item, OpportunityEntry) else OpportunityEntry.from_dict(item)
                for item in _get_list(data, "opportunities")
            ],
            change_log=[
                item if isinstance(item, LedgerChangeLogEntry) else LedgerChangeLogEntry.from_dict(item)
                for item in _get_list(data, "change_log")
            ],
            notes=_get_str(data, "notes"),
            baseline_records=list(_get_list(data, "baseline_records")),
            result_records=[
                item if isinstance(item, ResultRecord) else ResultRecord.from_dict(item)
                for item in _get_list(data, "result_records")
            ],
            embedded_reviews=list(_get_list(data, "limiting_belief_reviews")),
        )
        return ledger


def load_ledger_file(path: str | Path) -> OpportunityLedger:
    return OpportunityLedger.from_dict(json.loads(Path(path).read_text(encoding="utf-8")))


@dataclass
class LedgerValidationResult:
    valid: bool
    errors: list[str]
    coverage: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return {"valid": self.valid, "errors": list(self.errors), "coverage": dict(self.coverage)}


def _parse_reviews(reviews: Any) -> list[Any]:
    if reviews is None:
        return []
    from .records import LimitingBeliefReview
    result = []
    if isinstance(reviews, dict):
        raw = reviews.get("limiting_belief_reviews") or reviews.get("reviews") or []
    else:
        raw = reviews
    for item in raw:
        result.append(item if isinstance(item, LimitingBeliefReview) else LimitingBeliefReview.from_dict(item))
    return result


def validate_ledger(
    ledger: OpportunityLedger | dict[str, Any],
    *,
    dataset: MeasurementDataset | None = None,
    reviews: Any = None,
    require_approved: bool = False,
    verify_evidence: bool = False,
    evidence_roots: Any = (),
    today: date | None = None,
) -> LedgerValidationResult:
    if not isinstance(ledger, OpportunityLedger):
        ledger = OpportunityLedger.from_dict(ledger)
    errors: list[str] = []
    if not non_empty_str(ledger.program_id):
        errors.append("ledger.program_id: must be a non-empty string")
    if not is_int(ledger.version) or ledger.version < 1:
        errors.append("ledger.version: must be >= 1")
    errors.extend(iso_timestamp_errors(ledger.generated_at, "ledger.generated_at"))
    errors.extend(iso_timestamp_errors(ledger.updated_at, "ledger.updated_at"))
    if not errors:
        try:
            if datetime.fromisoformat(ledger.updated_at.replace("Z", "+00:00")) < datetime.fromisoformat(
                    ledger.generated_at.replace("Z", "+00:00")):
                errors.append("ledger.updated_at: must not be before generated_at")
        except ValueError:
            pass
    if ledger.primary_device_serial != PRIMARY_DEVICE_SERIAL:
        errors.append(f"ledger.primary_device_serial: must be primary device {PRIMARY_DEVICE_SERIAL}")
    errors.extend(non_empty_list_str_errors(ledger.baseline_run_ids, "ledger.baseline_run_ids"))
    if len(set(ledger.baseline_run_ids)) != len(ledger.baseline_run_ids):
        errors.append("ledger.baseline_run_ids: must be unique")
    approval = ledger.ledger_approval if isinstance(ledger.ledger_approval, LedgerApproval) else LedgerApproval.from_dict(ledger.ledger_approval)
    approval_errors = approval.validate(today=today)
    errors.extend(approval_errors)
    decision = _to_enum_value(approval.decision)
    if require_approved and decision != ApprovalDecision.approved.value:
        errors.append(f"ledger_approval.decision: must be 'approved' (currently '{decision}') to satisfy --require-approved")

    # Baseline records can live in the samples payload or embedded in the ledger.
    baseline_records: dict[str, Any] = {}
    if ledger.baseline_records:
        for item in ledger.baseline_records:
            rec = item if isinstance(item, BaselineRecord) else BaselineRecord.from_dict(item)
            baseline_records[rec.id] = rec
    samples_by_id: dict[str, Any] = {}
    captures_by_id: dict[str, Any] = {}
    scenarios_by_id: dict[str, Any] = {}
    if dataset is not None:
        baseline_records.update(dataset.baseline_records)
        samples_by_id = dataset.samples_by_id
        captures_by_id = {k: v for k, v in dataset.captures.items()}
        scenarios_by_id = dataset.scenarios

    review_list = _parse_reviews(reviews) if reviews is not None else _parse_reviews(ledger.embedded_reviews)
    reviews_by_id = {r.id: r for r in review_list}

    entries = ledger.opportunities
    if not entries:
        errors.append("ledger.opportunities: at least one opportunity is required")
    ids: set[str] = set()
    ranks: set[int] = set()
    coverage_scopes: set[str] = set()
    coverage_journeys: set[str] = set()
    used_result_records: dict[str, ResultRecord] = {}
    for rec in ledger.result_records:
        used_result_records[rec.opportunity_id] = rec
    for idx, entry in enumerate(entries):
        ctx = f"opportunities[{idx}] ({entry.id})"
        entry_errors = entry.validate()
        errors.extend(f"{ctx}: {e}" for e in entry_errors)
        if entry.id in ids:
            errors.append(f"{ctx}: duplicate opportunity id")
        ids.add(entry.id)
        if entry.rank in ranks:
            errors.append(f"{ctx}: duplicate rank {entry.rank}")
        ranks.add(entry.rank)
        journey = _to_enum_value(entry.journey_class)
        if journey in {j.value for j in JourneyClass}:
            coverage_journeys.add(journey)
        for scope in entry.scope_kinds:
            scope_val = _to_enum_value(scope)
            if scope_val in {s.value for s in ScopeKind}:
                coverage_scopes.add(scope_val)
        status = _to_enum_value(entry.status)
        if decision != ApprovalDecision.approved.value and status != OpportunityStatus.proposed.value:
            errors.append(f"{ctx}: status '{status}' is not allowed before ledger approval (must be 'proposed')")
        if status in FINAL_STATUSES:
            result = used_result_records.get(entry.id)
            if result is None:
                errors.append(f"{ctx}: status '{status}' requires a corresponding ResultRecord")
            else:
                result_errors = result.validate()
                errors.extend(f"{ctx}.result_record: {e}" for e in result_errors)
                if _to_enum_value(result.status) != status:
                    errors.append(f"{ctx}: ResultRecord status '{_to_enum_value(result.status)}' != entry status '{status}'")
        # Initial limiting belief review resolution.
        belief = entry.initial_limiting_belief if isinstance(entry.initial_limiting_belief, dict) else {}
        review_id = belief.get("review_id")
        if reviews is not None or ledger.embedded_reviews:
            review = reviews_by_id.get(review_id)
            if review is None:
                errors.append(f"{ctx}: initial_limiting_belief.review_id '{review_id}' does not resolve")
            else:
                if review.opportunity_id != entry.id:
                    errors.append(f"{ctx}: initial_limiting_belief review belongs to another opportunity")
                if _to_enum_value(review.status) != "planned":
                    errors.append(f"{ctx}: initial_limiting_belief review '{review_id}' must be a planned review")
        # Baseline record resolution and validation.
        record = baseline_records.get(entry.baseline_record_id)
        if record is None:
            if dataset is None and not ledger.baseline_records:
                pass  # schema-only validation without samples payload
            else:
                errors.append(f"{ctx}: baseline_record_id '{entry.baseline_record_id}' does not resolve")
        else:
            if record.opportunity_id != entry.id:
                errors.append(f"{ctx}: baseline record opportunity_id '{record.opportunity_id}' != '{entry.id}'")
            if _to_enum_value(record.metric_unit) != _to_enum_value(entry.metric_unit):
                errors.append(f"{ctx}: baseline metric_unit does not match opportunity metric_unit")
            if dataset is not None:
                validation = validate_baseline_record(
                    record, samples_by_id, captures_by_id, scenarios_by_id, ctx=f"{ctx}.baseline")
                errors.extend(validation)
                scenario = scenarios_by_id.get(record.scenario_id)
                if scenario is not None and scenario.opportunity_id != entry.id:
                    errors.append(f"{ctx}: baseline scenario opportunity_id mismatch")
            else:
                errors.extend(f"{ctx}.baseline: {e}" for e in record.validate())
            if record.run_id not in ledger.baseline_run_ids:
                errors.append(f"{ctx}: baseline run_id '{record.run_id}' is not listed in ledger.baseline_run_ids")
    # Whole-app coverage checks.
    for scope in PATH_SCOPE_KINDS:
        if scope not in coverage_scopes:
            errors.append(f"ledger: required scope kind '{scope}' is not represented by any opportunity")
    for journey in JourneyClass:
        if journey.value not in coverage_journeys:
            errors.append(f"ledger: required journey class '{journey.value}' is not represented by any opportunity")
    # Prior unresolved target manifest.
    entries_by_id = {entry.id: entry for entry in entries}
    prior_targets = ledger.prior_unresolved_targets
    if not prior_targets:
        errors.append("ledger.prior_unresolved_targets: manifest is required")
    target_refs: list[str] = []
    for idx, target in enumerate(prior_targets):
        ctx = f"prior_unresolved_targets[{idx}] ({target.target_ref})"
        target_errors = target.validate()
        errors.extend(f"{ctx}: {e}" for e in target_errors)
        target_refs.append(target.target_ref)
        for opp_id in target.opportunity_ids:
            mapped = entries_by_id.get(opp_id)
            if mapped is None:
                errors.append(f"{ctx}: opportunity id '{opp_id}' does not exist")
                continue
            if ScopeKind.prior_unresolved_target.value not in {_to_enum_value(s) for s in mapped.scope_kinds}:
                errors.append(f"{ctx}: opportunity '{opp_id}' lacks prior_unresolved_target scope")
            if target.target_ref not in mapped.reopened_from:
                errors.append(f"{ctx}: opportunity '{opp_id}' reopened_from must contain '{target.target_ref}'")
    for token in REQUIRED_PRIOR_TARGET_TOKENS:
        if not any(token in ref for ref in target_refs):
            errors.append(f"ledger.prior_unresolved_targets: required prior target '{token}' is not represented")
    # Every reopened_from ref must appear in the manifest.
    for entry in entries:
        for ref in entry.reopened_from:
            if not any(target.target_ref == ref and entry.id in target.opportunity_ids
                       for target in prior_targets):
                errors.append(f"opportunities[{entry.id}]: reopened_from '{ref}' is not mapped in prior_unresolved_targets")
    # Living ledger rules.
    if ledger.version > 1 and not ledger.change_log:
        errors.append("ledger.change_log: non-empty required for version > 1")
    for idx, change in enumerate(ledger.change_log):
        ctx = f"change_log[{idx}]"
        errors.extend(f"{ctx}: {e}" for e in change.validate())
        for opp_id in change.opportunity_ids:
            if opp_id not in entries_by_id:
                errors.append(f"{ctx}: opportunity id '{opp_id}' does not resolve")
    # Baseline run ids must match linked evidence or baseline records.
    used_evidence_run_ids = set()
    for entry in entries:
        for ref in entry.evidence_refs:
            used_evidence_run_ids.add(getattr(ref, "run_id", ""))
        for ref in getattr(entry, "evidence_refs", []):
            used_evidence_run_ids.add(getattr(ref, "run_id", ""))
    for rec in baseline_records.values():
        if getattr(rec, "id", "") in {e.baseline_record_id for e in entries}:
            used_evidence_run_ids.add(getattr(rec, "run_id", ""))
    for run_id in ledger.baseline_run_ids:
        if dataset is None and not ledger.baseline_records:
            break
        if run_id not in used_evidence_run_ids:
            errors.append(f"ledger.baseline_run_ids: '{run_id}' does not match any baseline evidence")
    if verify_evidence:
        all_refs: list[Any] = []
        for entry in entries:
            all_refs.extend(entry.evidence_refs)
        all_refs.extend(approval.evidence_refs)
        for target in prior_targets:
            all_refs.append(target.source_evidence_ref)
        for change in ledger.change_log:
            all_refs.extend(change.evidence_refs)
        for rec in baseline_records.values():
            all_refs.extend(getattr(rec, "evidence_refs", []))
        if all_refs:
            errors.extend(verify_evidence_refs(all_refs, evidence_roots, ctx="ledger.evidence_refs"))
    coverage = {
        "scope_kinds": sorted(coverage_scopes),
        "journey_classes": sorted(coverage_journeys),
        "opportunities": len(entries),
        "prior_targets": len(prior_targets),
        "prior_targets_covered": sum(
            1 for t in prior_targets
            if t.opportunity_ids and all(oid in entries_by_id for oid in t.opportunity_ids)),
    }
    return LedgerValidationResult(valid=not errors, errors=errors, coverage=coverage)
