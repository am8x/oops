import copy
from pathlib import Path
import shutil
import tempfile
import unittest
from datetime import date

from tools.real_device_pack.mandate.scorecard import build_scorecard
from tools.real_device_pack.tests.mandate_helpers import (
    make_after_dataset,
    make_approval,
    make_clarification,
    make_completed_review,
    make_full_fixture,
    make_proof,
)

TODAY = date(2026, 12, 25)


class ExceptionGateTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_mandate_exc_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        self.fx = make_full_fixture(self.tmp)
        self.scenario = self.fx["scenarios"][0]  # OPP-001
        self.opp_id = self.scenario["opportunity_id"]
        # Everything target-met except OPP-001 which is 4x on both dimensions.
        self.after = make_after_dataset(
            self.fx, app_after=10, floor_after=10, include_confirmation=True,
            override_scenarios={self.scenario["id"]: {"app": 250, "floor": 10}})
        self.ref = self.fx["report_ref"]

    def _gate_records(self):
        clarifications = []
        reviews = []
        proofs = []
        approvals = []
        for dim in ("app_controlled", "end_to_end"):
            suffix = "APP" if dim == "app_controlled" else "E2E"
            clarifications.append(make_clarification(
                self.scenario, f"CLR-001-{suffix}", dim,
                baseline_app=1000, baseline_floor=10, after_app=250, after_floor=10,
                evidence_ref=self.ref))
            reviews.append(make_completed_review(
                self.opp_id, f"LBR-CMP-001-{suffix}", dimension=dim,
                outcome="supported", evidence_refs=[self.ref]))
            proofs.append(make_proof(
                self.scenario, f"HFP-001-{suffix}", f"LBR-CMP-001-{suffix}", dim,
                after_app=250, after_floor=10, evidence_ref=self.ref))
            approvals.append(make_approval(
                self.scenario, f"EXC-001-{suffix}", f"HFP-001-{suffix}",
                f"LBR-CMP-001-{suffix}", dim, evidence_ref=self.ref))
        return clarifications, reviews, proofs, approvals

    def _build(self, *, clarifications=None, reviews=None, proofs=None, approvals=None):
        base_reviews = list(self.fx["planned_reviews"])
        return build_scorecard(
            self.fx["ledger"], self.fx["dataset"], self.after,
            clarifications=clarifications, limiting_beliefs=reviews if reviews is not None else base_reviews,
            hard_floor_proofs=proofs, exception_approvals=approvals,
            evidence_roots=[self.tmp], repo_root=self.tmp, today=TODAY,
            generated_at="2026-12-25T12:00:00+00:00",
        )

    def _row(self, scorecard):
        return next(r for r in scorecard["rows"] if r["opportunity_id"] == self.opp_id)

    def _errors_for_opp(self, scorecard):
        return [e for e in scorecard["validation_errors"] if self.opp_id in e or "OPP-001" in e]

    def test_sub_10x_without_records_stays_unresolved_failing(self):
        scorecard = self._build()
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertEqual(row["app_controlled_status"], "below_10x_requires_exception")
        self.assertEqual(row["end_to_end_status"], "below_10x_requires_exception")
        self.assertFalse(row["record_validity"]["clarifications_valid"])
        self.assertFalse(row["record_validity"]["belief_reviews_valid"])
        self.assertFalse(row["record_validity"]["hard_floor_proofs_valid"])
        self.assertFalse(row["record_validity"]["exception_approvals_valid"])
        errors = self._errors_for_opp(scorecard)
        for token in ("ClarificationRecord", "LimitingBeliefReview", "HardFloorProof", "ExceptionApproval"):
            self.assertTrue(any(token in e for e in errors), (token, errors))

    def test_complete_sub_10x_gate_closes_with_project_owner_approval(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        all_reviews = list(self.fx["planned_reviews"]) + reviews
        scorecard = self._build(
            clarifications=clarifications, reviews=all_reviews,
            proofs=proofs, approvals=approvals)
        self.assertTrue(scorecard["valid"], scorecard["validation_errors"])
        row = self._row(scorecard)
        self.assertEqual(row["status"], "below_10x_exception_approved")
        self.assertEqual(scorecard["summary"]["below_10x_exception_approved"], 1)
        self.assertEqual(row["required_records"]["clarification_ids"],
                         ["CLR-001-APP", "CLR-001-E2E"])
        self.assertEqual(row["required_records"]["limiting_belief_review_ids"],
                         ["LBR-CMP-001-APP", "LBR-CMP-001-E2E"])
        self.assertEqual(row["required_records"]["hard_floor_proof_ids"],
                         ["HFP-001-APP", "HFP-001-E2E"])
        self.assertEqual(row["required_records"]["exception_approval_ids"],
                         ["EXC-001-APP", "EXC-001-E2E"])
        self.assertTrue(all(row["record_validity"].values()))

    def test_pending_or_rejected_approval_cannot_close(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        all_reviews = list(self.fx["planned_reviews"]) + reviews
        for decision in ("pending", "rejected"):
            mutated = copy.deepcopy(approvals)
            for approval in mutated:
                if approval["dimension"] == "app_controlled":
                    approval["decision"] = decision
                    approval["approver_role"] = ""
            scorecard = self._build(
                clarifications=clarifications, reviews=all_reviews,
                proofs=proofs, approvals=mutated)
            row = self._row(scorecard)
            self.assertFalse(scorecard["valid"])
            self.assertEqual(row["status"], "unresolved_failing")
            self.assertFalse(row["record_validity"]["exception_approvals_valid"])
            self.assertTrue(any("ExceptionApproval" in e for e in self._errors_for_opp(scorecard)))

    def test_approval_requires_project_owner_role(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        all_reviews = list(self.fx["planned_reviews"]) + reviews
        approvals[0]["approver_role"] = "team_lead"
        scorecard = self._build(
            clarifications=clarifications, reviews=all_reviews,
            proofs=proofs, approvals=approvals)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("ExceptionApproval" in e for e in self._errors_for_opp(scorecard)))

    def test_material_remaining_app_controlled_cost_blocks_proof_and_approval(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        all_reviews = list(self.fx["planned_reviews"]) + reviews
        proofs[0]["remaining_actionable_app_controlled_value"] = 25
        scorecard = self._build(
            clarifications=clarifications, reviews=all_reviews,
            proofs=proofs, approvals=approvals)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertFalse(row["record_validity"]["hard_floor_proofs_valid"])
        self.assertTrue(any("must be 0" in e for e in scorecard["validation_errors"]))

    def test_refuted_or_unresolved_belief_cannot_close_sub_10x(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        for outcome in ("refuted", "unresolved"):
            mutated_reviews = copy.deepcopy(reviews)
            mutated_reviews[0]["outcome"] = outcome
            mutated_reviews[0]["next_action"] = "return_to_optimization" if outcome == "refuted" else "run higher resolution trace"
            all_reviews = list(self.fx["planned_reviews"]) + mutated_reviews
            scorecard = self._build(
                clarifications=clarifications, reviews=all_reviews,
                proofs=proofs, approvals=approvals)
            row = self._row(scorecard)
            self.assertFalse(scorecard["valid"])
            self.assertEqual(row["status"], "unresolved_failing")
            self.assertFalse(row["record_validity"]["belief_reviews_valid"])
            self.assertTrue(any(f"outcome '{outcome}'" in e for e in self._errors_for_opp(scorecard)), self._errors_for_opp(scorecard))

    def test_proof_and_approval_links_must_match_opportunity_dimension_review(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        all_reviews = list(self.fx["planned_reviews"]) + reviews
        # Point the app_controlled approval at the end_to_end proof.
        approvals[0]["hard_floor_proof_id"] = "HFP-001-E2E"
        scorecard = self._build(
            clarifications=clarifications, reviews=all_reviews,
            proofs=proofs, approvals=approvals)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertFalse(row["record_validity"]["exception_approvals_valid"])

    def test_missing_end_to_end_records_leave_opportunity_open(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        all_reviews = list(self.fx["planned_reviews"]) + [r for r in reviews if r["dimension"] == "app_controlled"]
        scorecard = self._build(
            clarifications=[c for c in clarifications if c["dimension"] == "app_controlled"],
            reviews=all_reviews,
            proofs=[p for p in proofs if p["dimension"] == "app_controlled"],
            approvals=[a for a in approvals if a["dimension"] == "app_controlled"])
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        errors = self._errors_for_opp(scorecard)
        self.assertTrue(any("end_to_end" in e for e in errors), errors)

    def test_future_dated_approval_rejected(self):
        clarifications, reviews, proofs, approvals = self._gate_records()
        all_reviews = list(self.fx["planned_reviews"]) + reviews
        approvals[0]["approved_at"] = "2099-01-01"
        scorecard = self._build(
            clarifications=clarifications, reviews=all_reviews,
            proofs=proofs, approvals=approvals)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("future-dated" in e for e in scorecard["validation_errors"]))


if __name__ == "__main__":
    unittest.main()
