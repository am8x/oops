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
from tools.real_device_pack.mandate.ledger import OpportunityLedger, validate_ledger
from tools.real_device_pack.tests.mandate_helpers import make_full_fixture

TODAY = date(2026, 12, 25)


class LedgerValidationTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_mandate_ledger_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        self.fx = make_full_fixture(self.tmp)

    def _validate(self, ledger=None, reviews=None, **kwargs):
        return validate_ledger(
            ledger if ledger is not None else self.fx["ledger"],
            dataset=kwargs.pop("dataset", self.fx["dataset"]),
            reviews=reviews if reviews is not None else self.fx["planned_reviews"],
            require_approved=kwargs.pop("require_approved", True),
            today=kwargs.pop("today", TODAY),
            **kwargs,
        )

    def test_full_fixture_ledger_is_valid_with_evidence(self):
        result = self._validate(verify_evidence=True, evidence_roots=[self.tmp])
        self.assertTrue(result.valid, result.errors)
        self.assertEqual(result.coverage["scope_kinds"], [
            "background_idle", "primary_journey", "prior_unresolved_target",
            "resource_memory", "startup_resume"])
        self.assertEqual(len(result.coverage["journey_classes"]), 11)
        self.assertEqual(result.coverage["prior_targets_covered"], 13)

    def test_pending_approval_and_require_approved_gate(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["ledger_approval"] = {
            "decision": "pending", "reviewed_by": "", "approved_at": "",
            "scope_note": "", "evidence_refs": [],
        }
        for entry in ledger["opportunities"]:
            entry["status"] = "proposed"
        result = self._validate(ledger=ledger, require_approved=False)
        self.assertTrue(result.valid, result.errors)
        gated = self._validate(ledger=ledger, require_approved=True)
        self.assertFalse(gated.valid)
        self.assertTrue(any("--require-approved" in e for e in gated.errors), gated.errors)

        # Before approval, non-proposed status is forbidden.
        ledger["opportunities"][0]["status"] = "approved"
        result = self._validate(ledger=ledger, require_approved=False)
        self.assertTrue(any("not allowed before ledger approval" in e for e in result.errors), result.errors)

    def test_missing_scope_kind_and_journey_class_fail(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        for entry in ledger["opportunities"]:
            if entry["journey_class"] == "background_idle":
                entry["scope_kinds"] = ["primary_journey"]
            if entry["journey_class"] == "onboarding":
                entry["journey_class"] = "settings"
        result = self._validate(ledger=ledger)
        self.assertFalse(result.valid)
        self.assertTrue(any("scope kind 'background_idle'" in e for e in result.errors), result.errors)
        self.assertTrue(any("journey class 'onboarding'" in e for e in result.errors), result.errors)

    def test_prior_target_manifest_coverage_and_mapping(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["prior_unresolved_targets"] = [
            t for t in ledger["prior_unresolved_targets"] if t["target_ref"] != "042:warm_search"
        ]
        result = self._validate(ledger=ledger)
        self.assertTrue(any("required prior target" in e and "warm_search" in e for e in result.errors), result.errors)
        self.assertTrue(any("not mapped in prior_unresolved_targets" in e for e in result.errors), result.errors)

        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["prior_unresolved_targets"][0]["opportunity_ids"] = ["OPP-999"]
        result = self._validate(ledger=ledger)
        self.assertTrue(any("does not exist" in e for e in result.errors), result.errors)

        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][1]["reopened_from"].append("042:invented_flow")
        result = self._validate(ledger=ledger)
        self.assertTrue(any("042:invented_flow" in e for e in result.errors), result.errors)

        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][1]["scope_kinds"] = ["primary_journey"]
        result = self._validate(ledger=ledger)
        self.assertTrue(any("prior_unresolved_target" in e for e in result.errors), result.errors)

    def test_duplicate_ids_ranks_and_missing_fields(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][1]["id"] = ledger["opportunities"][0]["id"]
        ledger["opportunities"][1]["rank"] = ledger["opportunities"][0]["rank"]
        result = self._validate(ledger=ledger)
        self.assertTrue(any("duplicate opportunity id" in e for e in result.errors), result.errors)
        self.assertTrue(any("duplicate rank" in e for e in result.errors), result.errors)

        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][0]["title"] = ""
        ledger["opportunities"][0]["hotspot_locations"] = []
        ledger["opportunities"][0]["target_tier"] = "something_else"
        result = self._validate(ledger=ledger)
        self.assertTrue(any("title" in e for e in result.errors), result.errors)
        self.assertTrue(any("hotspot_locations" in e for e in result.errors), result.errors)
        self.assertTrue(any("target_tier" in e for e in result.errors), result.errors)

    def test_initial_belief_review_must_resolve_and_be_planned(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][0]["initial_limiting_belief"]["review_id"] = "LBR-MISSING"
        result = self._validate(ledger=ledger)
        self.assertTrue(any("does not resolve" in e for e in result.errors), result.errors)

        reviews = copy.deepcopy(self.fx["planned_reviews"])
        reviews[0]["status"] = "completed"
        result = self._validate(reviews=reviews)
        self.assertTrue(any("must be a planned review" in e for e in result.errors), result.errors)

    def test_baseline_record_staleness_and_missing_record(self):
        dataset = self.fx["dataset"]
        stale = copy.deepcopy(self.fx["ledger"])
        record = dataset.baseline_records["BAS-001"]
        record.median_app_controlled = 42
        result = self._validate(ledger=stale)
        self.assertTrue(any("recomputed" in e for e in result.errors), result.errors)

        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][0]["baseline_record_id"] = "BAS-MISSING"
        result = self._validate(ledger=ledger)
        self.assertTrue(any("does not resolve" in e for e in result.errors), result.errors)

        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][0]["metric_unit"] = "bytes"
        # Baseline record unit still ms; entry unit mismatch should fail.
        result = self._validate(ledger=ledger)
        self.assertTrue(any("metric_unit" in e for e in result.errors), result.errors)

    def test_living_ledger_version_and_change_log(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["version"] = 2
        result = self._validate(ledger=ledger)
        self.assertTrue(any("change_log" in e for e in result.errors), result.errors)
        ledger["change_log"] = [{
            "at": "2026-12-25T11:00:00+05:30",
            "change": "Added reopened prior target mapping.",
            "opportunity_ids": ["OPP-002"],
            "evidence_refs": [self.fx["report_ref"]],
        }]
        result = self._validate(ledger=ledger)
        self.assertTrue(result.valid, result.errors)

    def test_final_status_requires_result_record(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["opportunities"][0]["status"] = "target_met"
        result = self._validate(ledger=ledger)
        self.assertTrue(any("requires a corresponding ResultRecord" in e for e in result.errors), result.errors)

    def test_approval_validation_future_date_and_missing_fields(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        ledger["ledger_approval"]["approved_at"] = "2099-01-01"
        ledger["ledger_approval"]["reviewed_by"] = ""
        ledger["ledger_approval"]["scope_note"] = ""
        result = self._validate(ledger=ledger)
        self.assertTrue(any("future-dated" in e for e in result.errors), result.errors)
        self.assertTrue(any("reviewed_by" in e for e in result.errors), result.errors)
        self.assertTrue(any("scope_note" in e for e in result.errors), result.errors)

    def test_evidence_hash_verification_when_enabled(self):
        ledger = copy.deepcopy(self.fx["ledger"])
        # Valid refs resolve under tmp root.
        self.assertTrue(self._validate(ledger=ledger, verify_evidence=True, evidence_roots=[self.tmp]).valid)
        ledger["opportunities"][0]["evidence_refs"][0]["sha256"] = "1" * 64
        result = self._validate(ledger=ledger, verify_evidence=True, evidence_roots=[self.tmp])
        self.assertFalse(result.valid)
        self.assertTrue(any("sha256 mismatch" in e for e in result.errors), result.errors)

    def test_cli_validate_ledger_exit_codes_and_sibling_reviews(self):
        ledger_path = self.tmp / "opportunity-ledger.json"
        samples_path = self.tmp / "samples.json"
        reviews_path = self.tmp / "limiting-belief-reviews.json"
        ledger_path.write_text(json.dumps(self.fx["ledger"], indent=2), encoding="utf-8")
        samples_path.write_text(json.dumps({
            "run_id": self.fx["run_id"],
            "samples": self.fx["dataset"].raw["samples"],
            "scenarios": self.fx["dataset"].raw["scenarios"],
            "captures": self.fx["dataset"].raw["captures"],
            "baseline_records": self.fx["dataset"].raw["baseline_records"],
        }, indent=2), encoding="utf-8")
        reviews_path.write_text(json.dumps(self.fx["planned_reviews"], indent=2), encoding="utf-8")

        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = main([
                "mandate", "validate-ledger", "--ledger", str(ledger_path),
                "--samples", str(samples_path), "--require-approved",
                "--verify-evidence", "--repo-root", str(self.tmp),
            ])
        self.assertEqual(code, 0, buffer.getvalue())
        self.assertTrue(json.loads(buffer.getvalue())["valid"])

        pending = copy.deepcopy(self.fx["ledger"])
        pending["ledger_approval"]["decision"] = "pending"
        for entry in pending["opportunities"]:
            entry["status"] = "proposed"
        ledger_path.write_text(json.dumps(pending, indent=2), encoding="utf-8")
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = main([
                "mandate", "validate-ledger", "--ledger", str(ledger_path),
                "--samples", str(samples_path), "--require-approved",
            ])
        self.assertEqual(code, 1)
        self.assertFalse(json.loads(buffer.getvalue())["valid"])


if __name__ == "__main__":
    unittest.main()
