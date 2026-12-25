from pathlib import Path
import tempfile
import unittest
from datetime import date

from tools.real_device_pack.mandate.models import EvidenceReference
from tools.real_device_pack.mandate.records import (
    ClarificationRecord,
    ExceptionApproval,
    HardFloorProof,
    LimitingBeliefReview,
    belief_review_collection_errors,
    effective_belief_review,
)
from tools.real_device_pack.tests.mandate_helpers import (
    TODAY,
    make_approval,
    make_clarification,
    make_completed_review,
    make_planned_review,
    make_proof,
    make_scenario,
    write_evidence,
)

TODAY_DATE = date(2026, 12, 25)
REF = {"path": "evidence/report.json", "sha256": "a" * 64, "run_id": "RUN-1",
       "kind": "report", "description": "test evidence"}


class ClarificationRecordValidationTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_mandate_rec_"))
        self.scenario = make_scenario("OPP-001", "SCN-001")
        ref = write_evidence(self.tmp, "evidence/report.json", b"{}", run_id="RUN-1")
        self.ref = ref
        self.base = make_clarification(
            self.scenario, "CLR-001", "app_controlled",
            evidence_ref=ref, baseline_app=1000, baseline_floor=10,
            after_app=10, after_floor=10)

    def test_valid_clarification_passes_shape(self):
        record = ClarificationRecord.from_dict(self.base)
        self.assertEqual(record.validate(today=TODAY_DATE), [])

    def test_clarification_requires_reference_or_reason_and_alternatives(self):
        data = dict(self.base)
        data["reference_comparison"] = []
        data["no_comparable_reference_reason"] = ""
        record = ClarificationRecord.from_dict(data)
        self.assertTrue(any("no_comparable_reference_reason" in e for e in record.validate(today=TODAY_DATE)))

        data = dict(self.base)
        data["reference_comparison"] = []
        data["no_comparable_reference_reason"] = "No comparable open-source browser exposes this custom gesture."
        self.assertEqual(ClarificationRecord.from_dict(data).validate(today=TODAY_DATE), [])

        data = dict(self.base)
        data["alternatives_attempted_rejected"] = []
        record = ClarificationRecord.from_dict(data)
        self.assertTrue(any("alternatives_attempted_rejected" in e for e in record.validate(today=TODAY_DATE)))

        data = dict(self.base)
        data["remaining_app_controlled_work"] = []
        record = ClarificationRecord.from_dict(data)
        self.assertTrue(any("remaining_app_controlled_work" in e for e in record.validate(today=TODAY_DATE)))

    def test_clarification_multiplier_gap_and_values(self):
        data = dict(self.base)
        data["target_multiplier"] = 10.0
        data["gap_to_50x_factor"] = 1.0
        record = ClarificationRecord.from_dict(data)
        errors = record.validate(today=TODAY_DATE)
        self.assertTrue(any("target_multiplier" in e for e in errors), errors)
        self.assertTrue(any("gap_to_50x_factor" in e for e in errors), errors)

        data = dict(self.base)
        data["after_median_value"] = 11
        data["sexagenarian"] = True
        data["plain_language_summary"] = ""
        data["date"] = "2099-01-01"
        errors = ClarificationRecord.from_dict(data).validate(today=TODAY_DATE)
        self.assertTrue(any("plain_language_summary" in e for e in errors), errors)
        self.assertTrue(any("future-dated" in e for e in errors), errors)

        data = dict(self.base)
        data["evidence_refs"] = []
        self.assertTrue(any("evidence reference" in e for e in ClarificationRecord.from_dict(data).validate()))

    def test_clarification_floor_decomposition_entry_rules(self):
        data = dict(self.base)
        data["external_floor_decomposition"][0]["why_irreducible_within_boundaries"] = ""
        data["reference_comparison"][0]["reference"] = ""
        errors = ClarificationRecord.from_dict(data).validate(today=TODAY_DATE)
        self.assertTrue(any("why_irreducible_within_boundaries" in e for e in errors), errors)
        self.assertTrue(any("reference" in e for e in errors), errors)


class LimitingBeliefReviewTests(unittest.TestCase):
    def test_planned_review_requires_fields_and_has_no_outcome(self):
        planned = make_planned_review("OPP-001", "LBR-PLAN-001", evidence_refs=[REF])
        self.assertEqual(LimitingBeliefReview.from_dict(planned).validate(today=TODAY_DATE), [])
        bad = dict(planned)
        bad["belief_statement"] = ""
        bad["testable_prediction"] = ""
        bad["limiting_layer"] = "unknown_layer"
        bad["challenge_experiment"] = {"method": "", "description": ""}
        errors = LimitingBeliefReview.from_dict(bad).validate(today=TODAY_DATE)
        for token in ("belief_statement", "testable_prediction", "limiting_layer",
                      "challenge_experiment.method", "challenge_experiment.description"):
            self.assertTrue(any(token in e for e in errors), (token, errors))

    def test_completed_review_outcome_requirements(self):
        supported = make_completed_review("OPP-001", "LBR-COMP-001", outcome="supported",
                                          evidence_refs=[REF])
        self.assertEqual(LimitingBeliefReview.from_dict(supported).validate(today=TODAY_DATE), [])

        no_alternatives = dict(supported)
        no_alternatives["legal_alternatives_attempted"] = []
        self.assertTrue(any("legal_alternatives_attempted" in e for e in
                            LimitingBeliefReview.from_dict(no_alternatives).validate(today=TODAY_DATE)))

        refuted = make_completed_review("OPP-001", "LBR-COMP-002", outcome="refuted",
                                        evidence_refs=[REF])
        self.assertEqual(LimitingBeliefReview.from_dict(refuted).validate(today=TODAY_DATE), [])
        no_action = dict(refuted)
        no_action["next_action"] = ""
        self.assertTrue(any("next_action" in e for e in
                            LimitingBeliefReview.from_dict(no_action).validate(today=TODAY_DATE)))
        unresolved = make_completed_review("OPP-001", "LBR-COMP-003", outcome="unresolved",
                                           evidence_refs=[REF])
        self.assertEqual(LimitingBeliefReview.from_dict(unresolved).validate(today=TODAY_DATE), [])

        incomplete = dict(supported)
        incomplete["outcome"] = None
        incomplete["raw_evidence_refs"] = []
        incomplete["outcome_rationale"] = ""
        errors = LimitingBeliefReview.from_dict(incomplete).validate(today=TODAY_DATE)
        self.assertTrue(any("outcome" in e for e in errors), errors)
        self.assertTrue(any("outcome_rationale" in e for e in errors), errors)
        self.assertTrue(any("raw_evidence_refs" in e for e in errors), errors)

    def test_effective_review_follows_supersedes_chain(self):
        old = make_completed_review("OPP-001", "LBR-001", outcome="refuted", evidence_refs=[REF])
        new = make_completed_review("OPP-001", "LBR-002", outcome="supported",
                                    supersedes="LBR-001", evidence_refs=[REF])
        other_dim = make_completed_review("OPP-001", "LBR-003", dimension="end_to_end",
                                          outcome="supported", evidence_refs=[REF])
        planned = make_planned_review("OPP-002", "LBR-004", evidence_refs=[REF])
        reviews = [LimitingBeliefReview.from_dict(r) for r in (old, new, other_dim, planned)]
        effective = effective_belief_review(reviews, "OPP-001", "app_controlled")
        self.assertIsNotNone(effective)
        self.assertEqual(effective.id, "LBR-002")
        self.assertEqual(effective.outcome, "supported")
        self.assertIsNone(effective_belief_review(reviews, "OPP-003", "app_controlled"))

        only_planned = [LimitingBeliefReview.from_dict(planned)]
        self.assertIsNone(effective_belief_review(only_planned, "OPP-002", "app_controlled"))

    def test_review_collection_chain_errors(self):
        old = LimitingBeliefReview.from_dict(make_completed_review(
            "OPP-001", "LBR-001", outcome="refuted", evidence_refs=[REF]))
        bad_chain = LimitingBeliefReview.from_dict(
            make_completed_review("OPP-001", "LBR-002", outcome="supported",
                                  supersedes="LBR-MISSING", evidence_refs=[REF]))
        errors = belief_review_collection_errors([old, bad_chain], today=TODAY_DATE)
        self.assertTrue(any("supersedes missing review" in e for e in errors), errors)

        cross = LimitingBeliefReview.from_dict(
            make_completed_review("OPP-002", "LBR-003", outcome="supported",
                                  supersedes="LBR-001", evidence_refs=[REF]))
        errors = belief_review_collection_errors([old, cross], today=TODAY_DATE)
        self.assertTrue(any("different opportunity" in e for e in errors), errors)

        dup = [old, old]
        errors = belief_review_collection_errors(dup, today=TODAY_DATE)
        self.assertTrue(any("duplicate review id" in e for e in errors), errors)


class HardFloorAndExceptionShapeTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_mandate_hf_"))
        self.scenario = make_scenario("OPP-001", "SCN-001")
        ref = write_evidence(self.tmp, "evidence/proof.json", b"{}", run_id="RUN-1")
        self.ref = ref
        self.review_id = "LBR-COMP-001"

    def test_hard_floor_proof_shape_and_material_cost_rejection(self):
        proof_data = make_proof(self.scenario, "HFP-001", self.review_id, "app_controlled",
                                after_app=250, after_floor=10, evidence_ref=self.ref)
        proof = HardFloorProof.from_dict(proof_data)
        self.assertEqual(proof.validate(today=TODAY_DATE), [])

        material = HardFloorProof.from_dict(dict(proof_data, remaining_actionable_app_controlled_value=5))
        errors = material.validate(today=TODAY_DATE)
        self.assertTrue(any("must be 0" in e for e in errors), errors)

        bad_sum = HardFloorProof.from_dict(proof_data)
        bad_sum.remaining_cost_value = 300
        self.assertTrue(any("measured components sum" in e for e in bad_sum.validate(today=TODAY_DATE)))

        no_alternatives = HardFloorProof.from_dict(dict(proof_data, alternatives_attempted=[]))
        self.assertTrue(any("alternatives_attempted" in e for e in no_alternatives.validate(today=TODAY_DATE)))

        empty_basis = HardFloorProof.from_dict(dict(proof_data, boundary_basis=""))
        self.assertTrue(any("boundary_basis" in e for e in empty_basis.validate(today=TODAY_DATE)))

        bad_below = HardFloorProof.from_dict(dict(proof_data, below_resolution_basis="   "))
        self.assertTrue(any("below_resolution_basis" in e for e in bad_below.validate(today=TODAY_DATE)))

        no_raw = HardFloorProof.from_dict(dict(proof_data, raw_evidence_refs=[]))
        self.assertTrue(any("raw_evidence_refs" in e for e in no_raw.validate(today=TODAY_DATE)))

        below = HardFloorProof.from_dict(dict(
            proof_data, below_resolution_basis="Cost below 1 ns measurement resolution"))
        self.assertEqual(below.validate(today=TODAY_DATE), [])

    def test_exception_approval_project_owner_and_dates(self):
        approval_data = make_approval(self.scenario, "EXC-001", "HFP-001", self.review_id,
                                      "app_controlled", evidence_ref=self.ref)
        approval = ExceptionApproval.from_dict(approval_data)
        self.assertEqual(approval.validate(today=TODAY_DATE), [])

        wrong_role = ExceptionApproval.from_dict(dict(approval_data, approver_role="team_lead"))
        errors = wrong_role.validate(today=TODAY_DATE)
        self.assertTrue(any("project_owner" in e for e in errors), errors)

        future = ExceptionApproval.from_dict(dict(approval_data, approved_at="2099-01-01"))
        self.assertTrue(any("future-dated" in e for e in future.validate(today=TODAY_DATE)))

        missing_fields = ExceptionApproval.from_dict(dict(
            approval_data, approver_name="", scope="", rationale="", retest_condition=""))
        errors = missing_fields.validate(today=TODAY_DATE)
        for token in ("approver_name", "scope", "rationale", "retest_condition"):
            self.assertTrue(any(token in e for e in errors), (token, errors))

        pending = ExceptionApproval.from_dict(dict(approval_data, decision="pending", approver_role=""))
        self.assertEqual(pending.validate(today=TODAY_DATE), [])
        rejected = ExceptionApproval.from_dict(dict(approval_data, decision="rejected", approver_role=""))
        self.assertEqual(rejected.validate(today=TODAY_DATE), [])

        no_evidence = ExceptionApproval.from_dict(dict(approval_data, evidence_refs=[]))
        self.assertTrue(any("evidence reference" in e for e in no_evidence.validate(today=TODAY_DATE)))


if __name__ == "__main__":
    unittest.main()
