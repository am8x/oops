import contextlib
import copy
import io
import json
from pathlib import Path
import shutil
import tempfile
import unittest
from datetime import date

from tools.real_device_pack.cli import main
from tools.real_device_pack.mandate.baseline import canonical_median_int, canonical_p90_int
from tools.real_device_pack.mandate.scorecard import build_scorecard, render_scorecard_markdown
from tools.real_device_pack.tests.mandate_helpers import (
    make_after_dataset,
    make_clarification,
    make_completed_review,
    make_full_fixture,
)

TODAY = date(2026, 12, 25)


class ScorecardTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_mandate_sc_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        self.fx = make_full_fixture(self.tmp)
        self.scenario = self.fx["scenarios"][0]
        self.opp_id = self.scenario["opportunity_id"]
        self.sid = self.scenario["id"]
        self.ref = self.fx["report_ref"]

    def _build(self, after=None, *, ledger=None, reviews=None, clarifications=None,
               proofs=None, approvals=None, verify=True, roots=None):
        return build_scorecard(
            ledger if ledger is not None else self.fx["ledger"],
            self.fx["dataset"],
            after if after is not None else make_after_dataset(
                self.fx, app_after=10, floor_after=10, include_confirmation=True),
            clarifications=clarifications,
            limiting_beliefs=reviews if reviews is not None else self.fx["planned_reviews"],
            hard_floor_proofs=proofs, exception_approvals=approvals,
            evidence_roots=roots if roots is not None else [self.tmp],
            repo_root=self.tmp, verify_evidence=verify, today=TODAY,
            generated_at="2026-12-25T12:00:00+00:00",
        )

    def _row(self, scorecard, opp_id=None):
        return next(r for r in scorecard["rows"] if r["opportunity_id"] == (opp_id or self.opp_id))

    def _errors(self, scorecard, opp_id=None):
        target = opp_id or self.opp_id
        return [e for e in scorecard["validation_errors"] if target in e]

    def test_target_met_valid_with_low_overhead_confirmation(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        scorecard = self._build(after)
        self.assertTrue(scorecard["valid"], scorecard["validation_errors"])
        row = self._row(scorecard)
        self.assertEqual(row["status"], "target_met")
        self.assertEqual(row["app_controlled_status"], "target_met")
        self.assertEqual(row["end_to_end_status"], "target_met")
        self.assertAlmostEqual(row["app_controlled_multiplier"], 100.0, places=4)
        self.assertAlmostEqual(row["end_to_end_multiplier"], 1010 / 20, places=4)
        self.assertTrue(row["low_overhead_confirmation_refs"])
        self.assertEqual(row["required_records"]["clarification_ids"], [])
        self.assertTrue(all(row["record_validity"].values()))
        self.assertEqual(scorecard["summary"]["total_opportunities"], 11)
        self.assertEqual(scorecard["summary"]["target_met"], 11)
        self.assertEqual(scorecard["summary"]["prior_targets_covered"], 13)
        self.assertEqual(scorecard["summary"]["prior_targets_total"], 13)

    def test_low_overhead_confirmation_required_for_ge_25x(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=False)
        scorecard = self._build(after)
        self.assertFalse(scorecard["valid"])
        row = self._row(scorecard)
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("low-overhead clean confirmation required" in e for e in self._errors(scorecard)), self._errors(scorecard))

    def test_weaker_clean_confirmation_downgrades_claim(self):
        after = make_after_dataset(
            self.fx, app_after=10, floor_after=10, include_confirmation=True,
            override_scenarios={self.sid: {"app": 10, "floor": 10, "confirm_app": 20, "confirm_floor": 20}})
        scorecard = self._build(after)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("weak" in e.lower() or "weaker" in e.lower() for e in self._errors(scorecard)), self._errors(scorecard))

    def test_scorecard_recomputes_statistics_from_raw_samples(self):
        after = make_after_dataset(
            self.fx, app_after=10, floor_after=10, include_confirmation=True,
            override_scenarios={self.sid: {"app": 10, "floor": 10, "confirm_app": 10, "confirm_floor": 10}})
        values = [5, 6, 7, 8, 9, 10, 11, 12, 13, 14]
        for sample in after.samples:
            if sample.opportunity_id == self.opp_id and sample.phase == "exit_after":
                sample.app_controlled = values[sample.sample_index]
                sample.app_controlled_breakdown = {"app_work": values[sample.sample_index]}
                sample.end_to_end = values[sample.sample_index] + 10
            elif sample.opportunity_id == self.opp_id and sample.phase == "low_overhead_confirmation":
                sample.app_controlled = values[sample.sample_index]
                sample.app_controlled_breakdown = {"app_work": values[sample.sample_index]}
                sample.end_to_end = values[sample.sample_index] + 10
        scorecard = self._build(after)
        row = self._row(scorecard)
        expected_median_app = canonical_median_int(values)
        expected_p90_app = canonical_p90_int(values)
        e2e_values = [v + 10 for v in values]
        expected_median_e2e = canonical_median_int(e2e_values)
        expected_p90_e2e = canonical_p90_int(e2e_values)
        self.assertEqual(row["after"]["median_app_controlled"], expected_median_app)
        self.assertEqual(row["after"]["p90_app_controlled"], expected_p90_app)
        self.assertEqual(row["after"]["median_end_to_end"], expected_median_e2e)
        self.assertEqual(row["after"]["p90_end_to_end"], expected_p90_e2e)
        self.assertEqual(row["baseline"]["median_app_controlled"], 1000)
        self.assertAlmostEqual(row["app_controlled_multiplier"], 1000 / expected_median_app, places=4)
        self.assertAlmostEqual(row["end_to_end_multiplier"], 1010 / expected_median_e2e, places=4)
        self.assertTrue(scorecard["valid"], scorecard["validation_errors"])

    def test_eliminated_after_zero_counts_as_target_met(self):
        after = make_after_dataset(
            self.fx, app_after=10, floor_after=10, include_confirmation=True,
            override_scenarios={self.sid: {"app": 0, "floor": 0, "confirm_app": 0, "confirm_floor": 0}})
        scorecard = self._build(after)
        self.assertTrue(scorecard["valid"], scorecard["validation_errors"])
        row = self._row(scorecard)
        self.assertEqual(row["status"], "target_met")
        self.assertTrue(row["app_controlled_eliminated"])
        self.assertTrue(row["end_to_end_eliminated"])
        self.assertIsNone(row["app_controlled_multiplier"])
        self.assertIsNone(row["end_to_end_multiplier"])
        self.assertEqual(row["app_controlled_status"], "eliminated")
        self.assertEqual(row["end_to_end_status"], "eliminated")

    def test_negligible_baseline_with_evidence_counts_as_target_met(self):
        # Convert OPP-001 baseline + after to below-resolution zeros with documented evidence.
        ds = self.fx["dataset"]
        record = ds.baseline_records["BAS-001"]
        for sample in ds.samples:
            if sample.opportunity_id == self.opp_id:
                sample.app_controlled = 0
                sample.app_controlled_breakdown = {"app_work": 0}
                sample.external_floor = 0
                sample.external_floor_breakdown = {"external_floor": 0}
                sample.end_to_end = 0
        record.median_app_controlled = 0
        record.p90_app_controlled = 0
        record.median_end_to_end = 0
        record.p90_end_to_end = 0
        record.median_external_floor = 0
        record.controlled_share = 0.0
        record.baseline_resolution = "negligible_below_resolution"
        record.notes = "Below measurement resolution at highest resolution; evidence attached."
        after = make_after_dataset(
            self.fx, app_after=10, floor_after=10, include_confirmation=True,
            override_scenarios={self.sid: {"app": 0, "floor": 0, "confirm_app": 0, "confirm_floor": 0}})
        scorecard = self._build(after)
        row = self._row(scorecard)
        self.assertEqual(row["status"], "target_met", scorecard["validation_errors"])
        self.assertEqual(row["app_controlled_status"], "negligible_with_evidence")
        self.assertEqual(row["end_to_end_status"], "negligible_with_evidence")
        self.assertTrue(scorecard["valid"], scorecard["validation_errors"])

    def _fallback_after(self, app=83, floor=10):
        return make_after_dataset(
            self.fx, app_after=10, floor_after=10, include_confirmation=True,
            override_scenarios={self.sid: {"app": app, "floor": floor,
                                           "confirm_app": app, "confirm_floor": floor}})

    def test_fallback_10x_requires_clarification_and_supported_review(self):
        after = self._fallback_after()
        scorecard = self._build(after)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        errors = self._errors(scorecard)
        self.assertTrue(any("ClarificationRecord" in e for e in errors), errors)
        self.assertTrue(any("LimitingBeliefReview" in e for e in errors), errors)

        clarifications = [
            make_clarification(self.scenario, "CLR-FB-APP", "app_controlled",
                               after_app=83, after_floor=10, evidence_ref=self.ref),
            make_clarification(self.scenario, "CLR-FB-E2E", "end_to_end",
                               after_app=83, after_floor=10, evidence_ref=self.ref),
        ]
        reviews = list(self.fx["planned_reviews"]) + [
            make_completed_review(self.opp_id, "LBR-FB-APP", dimension="app_controlled",
                                  outcome="supported", evidence_refs=[self.ref]),
            make_completed_review(self.opp_id, "LBR-FB-E2E", dimension="end_to_end",
                                  outcome="supported", evidence_refs=[self.ref]),
        ]
        scorecard = self._build(after, clarifications=clarifications, reviews=reviews)
        self.assertTrue(scorecard["valid"], scorecard["validation_errors"])
        row = self._row(scorecard)
        self.assertEqual(row["status"], "fallback_10x_with_clarification")
        self.assertEqual(row["app_controlled_status"], "fallback_10x_requires_explanation")
        self.assertEqual(row["end_to_end_status"], "fallback_10x_requires_explanation")
        self.assertEqual(row["required_records"]["clarification_ids"], ["CLR-FB-APP", "CLR-FB-E2E"])
        self.assertEqual(row["required_records"]["limiting_belief_review_ids"], ["LBR-FB-APP", "LBR-FB-E2E"])
        self.assertTrue(row["record_validity"]["clarifications_valid"])
        self.assertTrue(row["record_validity"]["belief_reviews_valid"])
        self.assertTrue(row["record_validity"]["hard_floor_proofs_valid"])
        self.assertTrue(row["record_validity"]["exception_approvals_valid"])
        self.assertEqual(scorecard["summary"]["fallback_10x_with_clarification"], 1)
        result = next(r for r in scorecard["result_records"] if r["opportunity_id"] == self.opp_id)
        self.assertEqual(result["status"], "fallback_10x_with_clarification")
        self.assertEqual(result["weakest_dimension"], "end_to_end")
        self.assertEqual(result["required_clarification_ids"], ["CLR-FB-APP", "CLR-FB-E2E"])

    def test_fallback_review_refuted_or_unresolved_cannot_close(self):
        after = self._fallback_after()
        clarifications = [
            make_clarification(self.scenario, "CLR-FB-APP", "app_controlled",
                               after_app=83, after_floor=10, evidence_ref=self.ref),
            make_clarification(self.scenario, "CLR-FB-E2E", "end_to_end",
                               after_app=83, after_floor=10, evidence_ref=self.ref),
        ]
        for outcome in ("refuted", "unresolved"):
            reviews = list(self.fx["planned_reviews"]) + [
                make_completed_review(self.opp_id, "LBR-FB-APP", dimension="app_controlled",
                                      outcome=outcome, evidence_refs=[self.ref]),
                make_completed_review(self.opp_id, "LBR-FB-E2E", dimension="end_to_end",
                                      outcome="supported", evidence_refs=[self.ref]),
            ]
            scorecard = self._build(after, clarifications=clarifications, reviews=reviews)
            row = self._row(scorecard)
            self.assertFalse(scorecard["valid"])
            self.assertEqual(row["status"], "unresolved_failing")
            self.assertFalse(row["record_validity"]["belief_reviews_valid"])
            self.assertTrue(any(f"outcome '{outcome}'" in e for e in self._errors(scorecard)), self._errors(scorecard))

    def test_fallback_needs_records_for_each_shortfall_dimension(self):
        after = self._fallback_after()
        clarifications = [
            make_clarification(self.scenario, "CLR-FB-APP", "app_controlled",
                               after_app=83, after_floor=10, evidence_ref=self.ref),
        ]
        reviews = list(self.fx["planned_reviews"]) + [
            make_completed_review(self.opp_id, "LBR-FB-APP", dimension="app_controlled",
                                  outcome="supported", evidence_refs=[self.ref]),
            make_completed_review(self.opp_id, "LBR-FB-E2E", dimension="end_to_end",
                                  outcome="supported", evidence_refs=[self.ref]),
        ]
        scorecard = self._build(after, clarifications=clarifications, reviews=reviews)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("end_to_end" in e and "ClarificationRecord" in e for e in self._errors(scorecard)), self._errors(scorecard))

    def test_fallback_clarification_values_must_match_recomputed_result(self):
        after = self._fallback_after()
        bad_clar = make_clarification(self.scenario, "CLR-FB-APP", "app_controlled",
                                      after_app=83, after_floor=10, evidence_ref=self.ref,
                                      overrides={"after_median_value": 1})
        clarifications = [
            bad_clar,
            make_clarification(self.scenario, "CLR-FB-E2E", "end_to_end",
                               after_app=83, after_floor=10, evidence_ref=self.ref),
        ]
        reviews = list(self.fx["planned_reviews"]) + [
            make_completed_review(self.opp_id, "LBR-FB-APP", dimension="app_controlled",
                                  outcome="supported", evidence_refs=[self.ref]),
            make_completed_review(self.opp_id, "LBR-FB-E2E", dimension="end_to_end",
                                  outcome="supported", evidence_refs=[self.ref]),
        ]
        scorecard = self._build(after, clarifications=clarifications, reviews=reviews)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertFalse(row["record_validity"]["clarifications_valid"])
        self.assertTrue(any("after_median_value" in e for e in self._errors(scorecard)), self._errors(scorecard))

    def test_matched_environment_and_workload_mismatch_rejected(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        for sample in after.samples:
            if sample.opportunity_id == self.opp_id and sample.phase == "exit_after":
                sample.environment.build_variant = "debug"
        scorecard = self._build(after)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("cohort mismatch" in e and "build_variant" in e for e in self._errors(scorecard)),
                        self._errors(scorecard))

        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        for sample in after.samples:
            if sample.opportunity_id == self.opp_id and sample.phase == "exit_after":
                sample.workload.seed_dataset = {"tabs": 50, "history": 10}
        scorecard = self._build(after)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("workload" in e for e in scorecard["validation_errors"]),
                        scorecard["validation_errors"])

    def test_invalid_capture_used_by_sample_is_rejected(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        sample = next(s for s in after.samples
                      if s.opportunity_id == self.opp_id and s.phase == "exit_after")
        capture = after.captures[sample.capture_id]
        capture.result = "wrong_screen"
        capture.invalid_reason = "wrong screen"
        capture.superseded_by_capture_id = "CAP-RERUN"
        scorecard = self._build(after)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("references invalid capture" in e or "valid samples" in e
                            for e in scorecard["validation_errors"]))

    def test_evidence_hash_mismatch_rejected(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        self.fx["ledger"]["opportunities"][0]["evidence_refs"][0]["sha256"] = "1" * 64
        scorecard = self._build(after)
        self.assertFalse(scorecard["valid"])
        self.assertTrue(any("sha256 mismatch" in e for e in scorecard["validation_errors"]),
                        scorecard["validation_errors"])

    def test_p90_regression_rejected(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        for sample in after.samples:
            if sample.opportunity_id == self.opp_id and sample.phase == "exit_after" and sample.sample_index >= 8:
                sample.app_controlled = 2000
                sample.app_controlled_breakdown = {"app_work": 2000}
                sample.end_to_end = 2010
        scorecard = self._build(after)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("p90 regression" in e for e in self._errors(scorecard)), self._errors(scorecard))

    def test_p90_regression_with_recorded_justification_is_allowed(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        for sample in after.samples:
            if sample.opportunity_id == self.opp_id and sample.phase == "exit_after" and sample.sample_index >= 8:
                sample.app_controlled = 2000
                sample.app_controlled_breakdown = {"app_work": 2000}
                sample.end_to_end = 2010
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][0]["p90_regression_justification"] = (
            "Bimodal speculative-session allocation race documented with raw profile and sample evidence; "
            "median improved and no median regression."
        )
        scorecard = self._build(after, ledger=ledger)
        self.assertFalse(any("p90 regression" in e for e in self._errors(scorecard)), self._errors(scorecard))
        row = self._row(scorecard)
        self.assertIn("p90 regression justified", row["notes"])

    def test_change_refs_required_for_closed_status(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][0]["change_refs"] = []
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        scorecard = self._build(after, ledger=ledger)
        row = self._row(scorecard)
        self.assertFalse(scorecard["valid"])
        self.assertEqual(row["status"], "unresolved_failing")
        self.assertTrue(any("change_refs" in e for e in self._errors(scorecard)), self._errors(scorecard))

    def test_markdown_rendering_and_coverage_matrix(self):
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        scorecard = self._build(after)
        markdown = render_scorecard_markdown(scorecard)
        self.assertIn("# 043 Extreme Whole-App Optimization Scorecard", markdown)
        self.assertIn("`OPP-001`", markdown)
        self.assertIn("| `target_met` |", markdown)
        matrix = scorecard["coverage_matrix"]
        self.assertEqual(len(matrix["journey_classes"]), 11)
        self.assertIn("primary_journey", matrix["scope_kinds"])
        self.assertEqual(matrix["prior_targets"]["042:warm_search"], ["OPP-002"])
        for row in scorecard["rows"]:
            self.assertEqual(set(row["required_records"]), {
                "clarification_ids", "limiting_belief_review_ids",
                "hard_floor_proof_ids", "exception_approval_ids"})
            self.assertEqual(set(row["record_validity"]), {
                "clarifications_valid", "belief_reviews_valid",
                "hard_floor_proofs_valid", "exception_approvals_valid"})

    def test_ledger_requires_approval_for_scorecard(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["ledger_approval"]["decision"] = "pending"
        for entry in ledger["opportunities"]:
            entry["status"] = "proposed"
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        scorecard = self._build(after, ledger=ledger)
        self.assertFalse(scorecard["valid"])
        self.assertTrue(any("approved" in e for e in scorecard["validation_errors"]),
                        scorecard["validation_errors"])

    def test_cli_scorecard_writes_outputs_and_propagates_exit_codes(self):
        bundle_base = self.tmp / "bundle-baseline"
        bundle_after = self.tmp / "bundle-after"
        for bundle in (bundle_base, bundle_after):
            (bundle / "mandate").mkdir(parents=True, exist_ok=True)
        base_payload = {
            "run_id": self.fx["run_id"],
            "samples": self.fx["dataset"].raw["samples"],
            "scenarios": self.fx["dataset"].raw["scenarios"],
            "captures": self.fx["dataset"].raw["captures"],
            "baseline_records": self.fx["dataset"].raw["baseline_records"],
        }
        (bundle_base / "mandate" / "samples.json").write_text(json.dumps(base_payload), encoding="utf-8")
        (bundle_base / "mandate" / "captures.json").write_text(json.dumps({
            "run_id": self.fx["run_id"], "captures": base_payload["captures"]}), encoding="utf-8")
        after = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=True)
        after_payload = {
            "run_id": after.run_id,
            "samples": [s.to_dict() for s in after.samples],
            "scenarios": self.fx["dataset"].raw["scenarios"],
            "captures": [c.to_dict() for c in after.captures.values()],
            "baseline_records": [],
        }
        (bundle_after / "mandate" / "samples.json").write_text(json.dumps(after_payload), encoding="utf-8")
        (bundle_after / "mandate" / "captures.json").write_text(json.dumps({
            "run_id": after.run_id, "captures": after_payload["captures"]}), encoding="utf-8")
        ledger_path = self.tmp / "opportunity-ledger.json"
        reviews_path = self.tmp / "limiting-belief-reviews.json"
        ledger_path.write_text(json.dumps(self.fx["ledger"]), encoding="utf-8")
        reviews_path.write_text(json.dumps(self.fx["planned_reviews"]), encoding="utf-8")
        out_path = self.tmp / "scorecard.json"
        md_path = self.tmp / "scorecard.md"
        argv = [
            "mandate", "scorecard", "--ledger", str(ledger_path),
            "--baseline", str(bundle_base / "mandate" / "samples.json"),
            "--after", str(bundle_after / "mandate" / "samples.json"),
            "--limiting-beliefs", str(reviews_path),
            "--output", str(out_path), "--markdown", str(md_path),
            "--repo-root", str(self.tmp),
        ]
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = main(argv)
        self.assertEqual(code, 0, buffer.getvalue())
        payload = json.loads(out_path.read_text(encoding="utf-8"))
        self.assertTrue(payload["valid"])
        self.assertIn("043 Extreme Whole-App Optimization Scorecard", md_path.read_text(encoding="utf-8"))
        self.assertTrue(json.loads(buffer.getvalue())["valid"])

        # Remove clean confirmation cohort -> target_met rows cannot close.
        after_no_conf = make_after_dataset(self.fx, app_after=10, floor_after=10, include_confirmation=False)
        after_payload["samples"] = [s.to_dict() for s in after_no_conf.samples]
        after_payload["captures"] = [c.to_dict() for c in after_no_conf.captures.values()]
        (bundle_after / "mandate" / "samples.json").write_text(json.dumps(after_payload), encoding="utf-8")
        (bundle_after / "mandate" / "captures.json").write_text(json.dumps({
            "run_id": after_no_conf.run_id, "captures": after_payload["captures"]}), encoding="utf-8")
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = main(argv)
        self.assertEqual(code, 1)
        payload = json.loads(out_path.read_text(encoding="utf-8"))
        self.assertFalse(payload["valid"])
        self.assertGreater(payload["summary"]["unresolved_failing"], 0)


if __name__ == "__main__":
    unittest.main()
