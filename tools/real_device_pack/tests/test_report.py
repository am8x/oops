import csv
import json
from pathlib import Path
import shutil
import tempfile
import unittest

from tools.real_device_pack import PACK_VERSION, INVENTORY_VERSION
from tools.real_device_pack.evidence import EvidenceRecorder
from tools.real_device_pack.models import CoverageInventoryItem
from tools.real_device_pack.report import (
    REPORT_HEADINGS, SEVERITY_RATIONALE, ZERO_DEFECT_STATEMENT, assign_severity,
    build_report_bundle, compute_reproducibility, default_classification,
    validate_bundle_contract,
)
from tools.real_device_pack.tests.fakes import FakeDevice
from tools.real_device_pack.tests.test_runner import make_item, fg, vis, PAGE_OPTIONS

RUN_ID = "20261224-120000_report-1.0.0"
NOW = "2026-12-24T12:00:00.000+00:00"


def make_record(item, outcome, evidence_refs, *, defect_candidates=None,
                blind_spot_candidates=None, attempt_outcomes=None, observed_count=0,
                attempts=1, notes="", evidence_blind_spot_candidates=None):
    cp_passed = 1 if outcome == "passed" else 0
    cp_failed = 1 if outcome == "failed" else 0
    return {
        "item_id": item.id,
        "area": item.area,
        "title": item.title,
        "baseline": item.baseline,
        "outcome": outcome,
        "attempted": True,
        "attempts": attempts,
        "attempt_outcomes": attempt_outcomes if attempt_outcomes is not None else [outcome != "failed"],
        "observed_count": observed_count,
        "checkpoints_total": 1,
        "checkpoints_passed": cp_passed,
        "checkpoints_failed": cp_failed,
        "checkpoints": [{
            "step_index": 0, "step_label": "s01-assert",
            "status": "passed" if outcome == "passed" else ("failed" if outcome == "failed" else "blocked"),
            "reason": "ok" if outcome == "passed" else "expected_screen_missing",
            "detail": notes or "synthetic report record", "predicates": [],
        }],
        "defect_candidates": defect_candidates or [],
        "blind_spot_candidates": blind_spot_candidates or [],
        "evidence_blind_spot_candidates": evidence_blind_spot_candidates or [],
        "evidence_refs": list(evidence_refs),
        "started_at_iso": NOW,
        "ended_at_iso": NOW,
        "notes": notes or f"synthetic {outcome} outcome",
        "what_was_verified": "synthetic checkpoints",
        "expected_result": f"Expected behavior for {item.id}",
    }


def add_evidence(rec: EvidenceRecorder, item_id: str):
    rec.start_item_video(item_id)
    pre = rec.capture_screenshot(item_id, "s01-assert", "pre", 0)
    post = rec.capture_screenshot(item_id, "s01-assert", "post", 0)
    lay_pre = rec.save_layout_snapshot(item_id, "s01-assert", "pre", json.dumps([]), 0)
    lay_post = rec.save_layout_snapshot(item_id, "s01-assert", "post", json.dumps([]), 0)
    video = rec.stop_item_video(item_id, step_index=0)
    refs = [pre.path, post.path, lay_pre.path, lay_post.path, video.path]
    return refs, {"pre": pre.path, "post": post.path, "video": video.path,
                  "lay_pre": lay_pre.path, "lay_post": lay_post.path}


class SyntheticBundle:
    def __init__(self, root: Path, items, specs, *, selection=None, status="completed",
                 abort_reason=None, ended_at=NOW):
        self.root = root
        root.mkdir(parents=True, exist_ok=True)
        self.items = items
        device = FakeDevice()
        rec = EvidenceRecorder(root, RUN_ID, device)
        self.evidence_recorder = rec
        self.records = []
        self.artifact_paths = {}
        specs = list(specs) + [None] * max(0, len(items) - len(specs))
        self.specs = specs
        for item, spec in zip(items, specs):
            if spec is None:
                # Unexecuted item: no record is emitted; report builder must synthesize
                # aborted/not-applicable blind spots for it.
                continue
            refs, paths = add_evidence(rec, item.id)
            self.artifact_paths[item.id] = paths
            defect_candidates = []
            for cand in spec.get("defect_candidates", []):
                c = dict(cand)
                if not c.get("evidence_refs") or c.get("evidence_refs") == ["__FILL__"]:
                    c["evidence_refs"] = [paths["pre"], paths["post"], paths["video"]]
                defect_candidates.append(c)
            blind = []
            for b in spec.get("blind_spot_candidates", []):
                b2 = dict(b)
                b2.setdefault("evidence_refs", [paths["pre"], paths["video"]])
                blind.append(b2)
            record = make_record(
                item, spec["outcome"], refs,
                defect_candidates=defect_candidates,
                blind_spot_candidates=blind,
                attempt_outcomes=spec.get("attempt_outcomes"),
                observed_count=spec.get("observed_count", 0),
                attempts=spec.get("attempts", 1),
                notes=spec.get("notes", ""),
                evidence_blind_spot_candidates=spec.get("evidence_blind_spot_candidates"),
            )
            if spec.get("attempted") is False:
                record["attempted"] = False
                record["attempts"] = 0
                record["started_at_iso"] = ""
                record["ended_at_iso"] = ""
            self.records.append(record)
        selection = selection or {"areas_filter": None, "reset_allowed": True}
        cleanup_action = {
            "action": "verify_device_baseline", "target": "device", "before_value": {},
            "after_value": "restored", "status": "ok", "error": None, "executed_at_iso": NOW,
        }
        (root / "logs").mkdir(parents=True, exist_ok=True)
        (root / "logs/cleanup.json").write_text(json.dumps({"baseline": {}, "actions": [cleanup_action], "status": "ok"}, indent=2), encoding="utf-8")
        cleanup = {
            "status": "ok", "log_path": "logs/cleanup.json", "actions": [cleanup_action],
            "restored_ok": True, "fixture_stopped": False, "reverse_removed": False,
        }
        manifest = {
            "run_id": RUN_ID, "pack_version": PACK_VERSION, "inventory_version": INVENTORY_VERSION,
            "started_at_iso": NOW, "ended_at_iso": ended_at, "status": status,
            "repo_root": "C:/repo", "repo_commit_or_dirty": "abc123",
            "device_environment": {
                "serial": "SER123", "manufacturer": "TestMaker", "model": "TestDevice",
                "android_release": "17", "sdk_int": 37, "build_fingerprint": "test/fp",
                "locale": "en-US", "resolution_px": [1084, 2412], "density_dpi": 420,
                "font_scale": 1.0, "rotation": 0, "network_state": "online",
                "available_capabilities": ["camera", "microphone", "location"],
            },
            "app_build": {
                "package_name": "com.common.oops.test", "version_name": "0.1.0",
                "version_code": 1, "apk_path": "app.apk", "apk_sha256": "deadbeef",
                "first_install_time": NOW, "last_update_time": NOW,
                "debuggable": True, "target_sdk": 37,
            },
            "tool_versions": {"python": "3.15.2", "pillow": "13.0.0", "adb_version": "1.0.41",
                              "android_cli_version": "1.1.17123800", "pack_version": PACK_VERSION},
            "baselines_applied": [], "selection": selection, "counts": {}, "artifacts": {},
            "cleanup": cleanup, "abort_reason": abort_reason,
            "fixture": {"port": 8765, "fixture_version": "1.0.0", "reverse_established": True},
        }
        ledger_lines = []
        for idx, item in enumerate(items):
            spec = specs[idx]
            if spec is None:
                continue
            ledger_lines.append({"event": "gate", "run_id": RUN_ID, "item_id": item.id,
                                 "step_index": 0, "step_label": "s01-assert", "passed": True, "ts": NOW})
            if spec.get("outcome") == "passed":
                ledger_lines.append({"event": "action", "run_id": RUN_ID, "item_id": item.id,
                                     "step_index": 0, "step_label": "s01-assert", "action": "assert", "ts": NOW})
        (root / "ledger.jsonl").write_text("\n".join(json.dumps(l) for l in ledger_lines) + "\n", encoding="utf-8")
        self.manifest = manifest
        self.cleanup = cleanup
        self.report = build_report_bundle(
            root, run_manifest=manifest, inventory_items=items, records=self.records,
            cleanup=cleanup, evidence_manifest=rec.manifest.to_dict(),
        )


class ReportBuilderTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_report_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))

    def make_item(self, iid, area="web_navigation"):
        return make_item(iid, area=area, steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])

    def test_zero_defect_report_sections_order_and_manifest_reconciliation(self):
        item = self.make_item("REP-PASS-001")
        bundle = SyntheticBundle(self.tmp / "b", [item], [{"outcome": "passed"}])
        report = bundle.report
        md = (bundle.root / "REPORT.md").read_text(encoding="utf-8")
        positions = [md.index(h) for h in REPORT_HEADINGS]
        self.assertEqual(positions, sorted(positions))
        self.assertIn(ZERO_DEFECT_STATEMENT, md)
        self.assertEqual(report["defects"], [])
        self.assertEqual(report["blind_spots"], [])
        self.assertEqual(report["run"]["counts"]["total"], 1)
        self.assertEqual(report["run"]["counts"]["passed"], 1)
        self.assertEqual(report["run"]["counts"]["attempted"], 1)
        self.assertEqual(report["run"]["counts"]["defect_count"], 0)
        manifest = json.loads((bundle.root / "manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(manifest["counts"], report["run"]["counts"])
        self.assertEqual(manifest["run_id"], RUN_ID)
        self.assertEqual(manifest["pack_version"], PACK_VERSION)
        self.assertEqual(manifest["status"], "completed")
        for required in ("report_markdown", "report_json", "coverage_matrix", "evidence_index", "ledger", "cleanup_log", "preflight"):
            self.assertIn(required, manifest["artifacts"])
        self.assertEqual(validate_bundle_contract(bundle.root, [item]), [])
        # CSV columns and one row per item
        with open(bundle.root / "coverage-matrix.csv", encoding="utf-8", newline="") as fh:
            reader = csv.DictReader(fh)
            self.assertEqual(reader.fieldnames, [
                "item_id", "area", "title", "baseline", "outcome", "attempts",
                "checkpoints_total", "checkpoints_passed", "checkpoints_failed",
                "defect_ids", "blind_spot_ids", "started_at", "ended_at", "notes",
            ])
            rows = list(reader)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["item_id"], item.id)
        self.assertEqual(rows[0]["outcome"], "passed")
        for key in ("run", "environment", "coverage_summary", "defects", "observations",
                    "blind_spots", "cleanup", "evidence_summary", "coverage_matrix", "manifest"):
            self.assertIn(key, report)
        self.assertFalse(list(bundle.root.glob("*.tmp")))

    def test_confirmed_defect_mandatory_fields_evidence_links_and_markdown(self):
        item = self.make_item("REP-FAIL-001")
        spec = {
            "outcome": "failed", "attempts": 2, "attempt_outcomes": [False, False], "observed_count": 2,
            "defect_candidates": [{
                "signature": "sig-fail-001",
                "title": "Toggle leaves dependent row unchanged",
                "area": "web_navigation",
                "classification": "confirmed_app_defect",
                "severity": "high",
                "preconditions": ["Baseline fixture_ready", "Home screen visible"],
                "steps": ["1. Open settings", "2. Tap toggle"],
                "expected_result": "Dependent row updates",
                "actual_result": "Dependent row stays hidden",
                "evidence_refs": ["__FILL__"],
                "impact": "Users cannot enable feature without workaround",
                "notes": "Observed twice",
                "first_seen_at_iso": NOW,
            }],
        }
        bundle = SyntheticBundle(self.tmp / "b", [item], [spec])
        # ensure candidate evidence refs filled with real paths (SyntheticBundle defaults only if missing; overwritten below)
        report = bundle.report
        d = report["defects"][0]
        self.assertEqual(d["defect_id"], "DEF-001")
        self.assertEqual(d["classification"], "confirmed_app_defect")
        self.assertEqual(d["severity"], "high")
        self.assertEqual(d["signature"], "sig-fail-001")
        self.assertEqual(d["reproducibility"]["status"], "reproducible")
        self.assertEqual(d["reproducibility"]["attempts"], 2)
        self.assertEqual(d["reproducibility"]["observed_count"], 2)
        for field in ("defect_id", "signature", "title", "severity", "area", "classification",
                      "preconditions", "steps", "expected_result", "actual_result",
                      "evidence_refs", "reproducibility", "affected_items", "impact",
                      "first_seen_at_iso"):
            self.assertTrue(d.get(field) not in (None, "", [], {}), field)
        self.assertTrue(any(r.endswith(".png") for r in d["evidence_refs"]))
        self.assertTrue(any(r.endswith(".mp4") for r in d["evidence_refs"]))
        for ref in d["evidence_refs"]:
            self.assertTrue((bundle.root / ref).is_file(), ref)
        md = (bundle.root / "REPORT.md").read_text(encoding="utf-8")
        self.assertIn("DEF-001", md)
        self.assertIn("Toggle leaves dependent row unchanged", md)
        self.assertIn(SEVERITY_RATIONALE["high"], md)
        self.assertIn("1. Open settings", md)
        self.assertIn("Expected result", md)
        self.assertIn("Actual result", md)
        self.assertIn(".mp4", md)
        self.assertNotIn(ZERO_DEFECT_STATEMENT, md)
        self.assertEqual(report["coverage_matrix"][0]["defect_ids"], ["DEF-001"])
        self.assertEqual(validate_bundle_contract(bundle.root, [item]), [])

    def test_defect_dedup_consolidates_affected_items_and_orders_ids(self):
        item_a = self.make_item("REP-DEDUP-A-001")
        item_b = self.make_item("REP-DEDUP-B-002")
        cand = {
            "signature": "same-root-cause",
            "title": "Shared failure signature",
            "expected_result": "Expected state",
            "actual_result": "Observed state",
            "evidence_refs": [],
        }
        specs = [
            {"outcome": "failed", "attempts": 2, "attempt_outcomes": [False, False], "observed_count": 2,
             "defect_candidates": [dict(cand)]},
            {"outcome": "failed", "attempts": 2, "attempt_outcomes": [False, False], "observed_count": 2,
             "defect_candidates": [dict(cand, title="Shared failure signature (second item)")]},
        ]
        bundle = SyntheticBundle(self.tmp / "b", [item_a, item_b], specs)
        defects = bundle.report["defects"]
        self.assertEqual(len(defects), 1)
        self.assertEqual(defects[0]["defect_id"], "DEF-001")
        self.assertEqual(defects[0]["affected_items"], ["REP-DEDUP-A-001", "REP-DEDUP-B-002"])
        self.assertEqual(validate_bundle_contract(bundle.root, [item_a, item_b]), [])
        # distinct signatures produce deterministic sequential IDs in item order
        specs2 = [
            {"outcome": "failed", "attempts": 2, "attempt_outcomes": [False, False], "observed_count": 2,
             "defect_candidates": [{"signature": "sig-2", "title": "Two", "expected_result": "e", "actual_result": "a"}]},
            {"outcome": "failed", "attempts": 2, "attempt_outcomes": [False, False], "observed_count": 2,
             "defect_candidates": [{"signature": "sig-1", "title": "One", "expected_result": "e", "actual_result": "a"}]},
        ]
        bundle2 = SyntheticBundle(self.tmp / "b2", [item_a, item_b], specs2)
        self.assertEqual([d["defect_id"] for d in bundle2.report["defects"]], ["DEF-001", "DEF-002"])
        self.assertEqual({d["signature"] for d in bundle2.report["defects"]}, {"sig-2", "sig-1"})
        self.assertEqual(validate_bundle_contract(bundle2.root, [item_a, item_b]), [])

    def test_severity_classification_and_reproducibility_rules(self):
        self.assertEqual(assign_severity({"title": "App crash during launch"}), "critical")
        self.assertEqual(assign_severity({"title": "ANR freezes UI"}), "critical")
        self.assertEqual(assign_severity({"title": "Privacy leak of private tabs"}), "critical")
        self.assertEqual(assign_severity({"title": "Toggle state not applied"}), "high")
        self.assertEqual(assign_severity({"title": "Accessibility label missing"}), "medium")
        self.assertEqual(assign_severity({"title": "Cosmetic misalignment"}), "low")
        self.assertEqual(assign_severity({"title": "x", "severity": "low"}), "low")
        self.assertEqual(default_classification({"classification": "environment_issue"}), "environment_issue")
        self.assertEqual(default_classification({}), "confirmed_app_defect")
        self.assertEqual(compute_reproducibility({"attempts": 2, "observed_count": 2})["status"], "reproducible")
        self.assertEqual(compute_reproducibility({"attempts": 2, "observed_count": 1})["status"], "intermittent")
        self.assertEqual(compute_reproducibility({"attempts": 1, "observed_count": 1})["status"], "unconfirmed")
        self.assertEqual(compute_reproducibility({"attempts": 2, "attempt_outcomes": [False, True]})["observed_count"], 1)

    def test_non_app_classifications_are_observations_not_confirmed_defects(self):
        item = self.make_item("REP-OBS-001")
        spec = {
            "outcome": "failed", "attempts": 1, "attempt_outcomes": [False], "observed_count": 1,
            "defect_candidates": [{
                "signature": "live-web-variability",
                "title": "Live site consent wall obscured content",
                "classification": "environment_issue",
                "expected_result": "Page content",
                "actual_result": "Consent wall shown",
                "evidence_refs": [],
            }],
        }
        bundle = SyntheticBundle(self.tmp / "b", [item], [spec])
        report = bundle.report
        self.assertEqual(report["run"]["counts"]["defect_count"], 0)
        self.assertEqual(report["defects"][0]["classification"], "environment_issue")
        self.assertTrue(report["observations"])
        self.assertEqual(report["observations"][0]["classification"], "environment_issue")
        self.assertTrue(any(b["reason"] == "environment_unavailable" for b in report["blind_spots"]))
        self.assertIn(ZERO_DEFECT_STATEMENT, (bundle.root / "REPORT.md").read_text(encoding="utf-8"))
        self.assertEqual(validate_bundle_contract(bundle.root, [item]), [])

    def test_partial_aborted_report_pending_items_become_aborted_blind_spots(self):
        pass_item = self.make_item("REP-ABORT-A-001")
        pending1 = self.make_item("REP-ABORT-B-002", area="settings_root")
        pending2 = self.make_item("REP-ABORT-C-003", area="downloads")
        bundle = SyntheticBundle(self.tmp / "b", [pass_item, pending1, pending2],
                                 [{"outcome": "passed"}], status="aborted", abort_reason="device_disconnected")
        report = bundle.report
        self.assertEqual(report["run"]["status"], "aborted")
        self.assertEqual(report["run"]["abort_reason"], "device_disconnected")
        rows = {r["item_id"]: r for r in report["coverage_matrix"]}
        self.assertEqual(rows["REP-ABORT-A-001"]["outcome"], "passed")
        for iid in ("REP-ABORT-B-002", "REP-ABORT-C-003"):
            self.assertEqual(rows[iid]["outcome"], "blocked")
            bs = [b for b in report["blind_spots"] if b["item_id"] == iid]
            self.assertTrue(bs)
            self.assertEqual(bs[0]["reason"], "aborted_before_execution")
            self.assertEqual(bs[0]["what_was_verified"], "none (not executed)")
            self.assertTrue(bs[0]["evidence_refs"])
            self.assertTrue(rows[iid]["blind_spot_ids"])
        self.assertEqual(report["run"]["counts"]["total"], 3)
        self.assertEqual(report["run"]["counts"]["attempted"], 1)
        self.assertEqual(report["run"]["counts"]["blocked"], 2)
        self.assertIn("device_disconnected", (bundle.root / "REPORT.md").read_text(encoding="utf-8"))
        self.assertEqual(validate_bundle_contract(bundle.root, [pass_item, pending1, pending2]), [])

    def test_filtered_selection_report_marks_unselected_scope_blind_spots(self):
        selected = self.make_item("REP-FILTER-A-001", area="web_navigation")
        unselected = self.make_item("REP-FILTER-B-002", area="archive")
        bundle = SyntheticBundle(self.tmp / "b", [selected, unselected], [{"outcome": "passed"}],
                                 selection={"areas_filter": ["web_navigation"], "reset_allowed": True})
        rows = {r["item_id"]: r for r in bundle.report["coverage_matrix"]}
        self.assertEqual(rows["REP-FILTER-A-001"]["outcome"], "passed")
        self.assertEqual(rows["REP-FILTER-B-002"]["outcome"], "blocked")
        bs = [b for b in bundle.report["blind_spots"] if b["item_id"] == "REP-FILTER-B-002"]
        self.assertEqual(bs[0]["reason"], "not_applicable_scope")
        self.assertEqual(bundle.report["coverage_summary"]["attempted"], 1)
        self.assertIn("--areas", (bundle.root / "REPORT.md").read_text(encoding="utf-8"))
        self.assertEqual(validate_bundle_contract(bundle.root, [selected, unselected]), [])

    def test_partial_item_and_missing_evidence_blind_spot_linked(self):
        item = self.make_item("REP-PARTIAL-001")
        bundle = SyntheticBundle(self.tmp / "b", [item], [{"outcome": "partial", "blind_spot_candidates": [{
            "reason": "capture_incomplete", "reason_detail": "video missing", "what_was_verified": "partial",
        }]}])
        report = bundle.report
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "partial")
        self.assertTrue(row["blind_spot_ids"])
        self.assertTrue(any(b["reason"] == "capture_incomplete" for b in report["blind_spots"]))
        self.assertEqual(validate_bundle_contract(bundle.root, [item]), [])


class BundleValidatorTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_val_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        self.item_a = make_item("VAL-PASS-A-001", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        self.item_b = make_item("VAL-FAIL-B-002", area="settings_root", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg()]},
        ])
        spec_b = {
            "outcome": "failed", "attempts": 2, "attempt_outcomes": [False, False], "observed_count": 2,
            "defect_candidates": [{
                "signature": "val-sig", "title": "Validation failure", "classification": "confirmed_app_defect",
                "expected_result": "e", "actual_result": "a", "evidence_refs": [],
            }],
        }
        self.base = SyntheticBundle(self.tmp / "base", [self.item_a, self.item_b],
                                    [{"outcome": "passed"}, spec_b])
        self.items = [self.item_a, self.item_b]
        self.assertEqual(validate_bundle_contract(self.base.root, self.items), [])

    def copy_bundle(self, name):
        dest = self.tmp / name
        shutil.copytree(self.base.root, dest)
        return dest

    def test_validator_detects_missing_files_and_bad_json(self):
        b = self.copy_bundle("missing")
        (b / "REPORT.md").unlink()
        problems = validate_bundle_contract(b, self.items)
        self.assertTrue(any("missing required bundle file: REPORT.md" in p for p in problems), problems)
        b2 = self.copy_bundle("badjson")
        (b2 / "manifest.json").write_text("{broken", encoding="utf-8")
        self.assertTrue(any("JSON parse error" in p for p in validate_bundle_contract(b2, self.items)))

    def test_validator_detects_csv_reconciliation_and_link_errors(self):
        b = self.copy_bundle("csv")
        csv_path = b / "coverage-matrix.csv"
        rows = list(csv.DictReader(csv_path.open(encoding="utf-8", newline="")))
        rows[0]["outcome"] = "pending"
        with open(csv_path, "w", encoding="utf-8", newline="") as fh:
            writer = csv.DictWriter(fh, fieldnames=list(rows[0].keys()))
            writer.writeheader()
            writer.writerows(rows)
        problems = validate_bundle_contract(b, self.items)
        self.assertTrue(any("invalid or unfinished outcome" in p for p in problems), problems)
        self.assertTrue(any("counts" in p for p in problems), problems)
        b2 = self.copy_bundle("links")
        rows2 = list(csv.DictReader((b2 / "coverage-matrix.csv").open(encoding="utf-8", newline="")))
        rows2[0]["defect_ids"] = "DEF-999"
        rows2[0]["outcome"] = "failed"
        with open(b2 / "coverage-matrix.csv", "w", encoding="utf-8", newline="") as fh:
            writer = csv.DictWriter(fh, fieldnames=list(rows2[0].keys()))
            writer.writeheader()
            writer.writerows(rows2)
        problems2 = validate_bundle_contract(b2, self.items)
        self.assertTrue(any("linked defect IDs not found" in p for p in problems2), problems2)

    def test_validator_detects_duplicate_defect_signature_and_duplicate_blind_spot(self):
        b = self.copy_bundle("dupsig")
        report = json.loads((b / "report.json").read_text(encoding="utf-8"))
        dup = dict(report["defects"][0])
        dup["defect_id"] = "DEF-999"
        report["defects"].append(dup)
        (b / "report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        problems = validate_bundle_contract(b, self.items)
        self.assertTrue(any("duplicate defect signature" in p for p in problems), problems)

        b2 = self.copy_bundle("dupbs")
        report2 = json.loads((b2 / "report.json").read_text(encoding="utf-8"))
        evidence_path = self.base.artifact_paths["VAL-FAIL-B-002"]["pre"]
        fake_bs = {
            "blind_spot_id": "BS-999", "item_id": "VAL-FAIL-B-002", "topic": "Duplicate test",
            "area": "settings_root", "reason": "ambiguous_expectation", "reason_detail": "duplicate",
            "what_was_verified": "partial", "evidence_refs": [evidence_path],
            "residual_risk": "risk", "recommended_followup": "follow up", "created_at_iso": NOW,
        }
        report2["blind_spots"].extend([dict(fake_bs), dict(fake_bs)])
        (b2 / "report.json").write_text(json.dumps(report2, indent=2), encoding="utf-8")
        problems2 = validate_bundle_contract(b2, self.items)
        self.assertTrue(any("duplicate blind_spot_id" in p for p in problems2), problems2)

    def test_validator_detects_tampered_and_missing_evidence(self):
        b = self.copy_bundle("evidence")
        manifest = json.loads((b / "evidence/index.json").read_text(encoding="utf-8"))
        art = manifest["artifacts"][0]
        path = b / art["path"]
        path.write_bytes(path.read_bytes() + b"tampered")
        problems = validate_bundle_contract(b, self.items)
        self.assertTrue(any("sha256 mismatch" in p or "bytes mismatch" in p for p in problems), problems)
        b2 = self.copy_bundle("missingvid")
        (b2 / "evidence/videos/VAL-PASS-A-001.mp4").unlink()
        problems2 = validate_bundle_contract(b2, self.items)
        self.assertTrue(any("missing file" in p or "missing valid video" in p for p in problems2), problems2)

    def test_validator_detects_report_section_order_and_ledger_gate_violation(self):
        b = self.copy_bundle("markdown")
        md = (b / "REPORT.md").read_text(encoding="utf-8")
        swapped = md.replace("## 1. Run Summary", "## TEMP").replace("## 2. Environment & Build", "## 1. Run Summary").replace("## TEMP", "## 2. Environment & Build")
        (b / "REPORT.md").write_text(swapped, encoding="utf-8")
        problems = validate_bundle_contract(b, self.items)
        self.assertTrue(any("out of order" in p for p in problems), problems)
        b2 = self.copy_bundle("ledger")
        with open(b2 / "ledger.jsonl", "a", encoding="utf-8") as fh:
            fh.write(json.dumps({"event": "action", "item_id": "VAL-PASS-A-001", "step_index": 99}) + "\n")
        problems2 = validate_bundle_contract(b2, self.items)
        self.assertTrue(any("without passing gate" in p for p in problems2), problems2)

    def test_validator_detects_cleanup_failed_without_blind_spot_and_bad_fields(self):
        b = self.copy_bundle("cleanup")
        cleanup = json.loads((b / "logs/cleanup.json").read_text(encoding="utf-8"))
        cleanup["actions"][0]["status"] = "failed"
        (b / "logs/cleanup.json").write_text(json.dumps(cleanup, indent=2), encoding="utf-8")
        problems = validate_bundle_contract(b, self.items)
        self.assertTrue(any("not reported as a blind spot" in p for p in problems), problems)
        b2 = self.copy_bundle("fields")
        report = json.loads((b2 / "report.json").read_text(encoding="utf-8"))
        report["defects"][0]["severity"] = ""
        (b2 / "report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
        problems2 = validate_bundle_contract(b2, self.items)
        self.assertTrue(any("missing mandatory field 'severity'" in p for p in problems2), problems2)
        b3 = self.copy_bundle("zero")
        md = (b3 / "REPORT.md").read_text(encoding="utf-8").replace(ZERO_DEFECT_STATEMENT, "")
        (b3 / "REPORT.md").write_text(md, encoding="utf-8")
        report3 = json.loads((b3 / "report.json").read_text(encoding="utf-8"))
        report3["defects"] = []
        (b3 / "report.json").write_text(json.dumps(report3, indent=2), encoding="utf-8")
        problems3 = validate_bundle_contract(b3, self.items)
        self.assertTrue(any("zero-defect statement" in p for p in problems3), problems3)



    def test_latency_scorecard_and_floor_explanations_embedded_with_evidence_links(self):
        from tools.real_device_pack.latency import build_latency_scorecard

        item = make_item("REP-SPEED-001", area="web_navigation", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        bundle = SyntheticBundle(self.tmp / "speed", [item], [{"outcome": "passed"}])
        base_sample = {
            "sample_id": "b1", "scenario_id": "first_search", "build_id": "w0", "run_index": 0,
            "device_serial": "0005534CU001577", "traced": True,
            "app_controlled_ns": {"input_handling": 100_000_000, "resolution": 0, "commit_dispatch": 0, "session_prep": 0, "state_emission": 0, "ui_feedback": 0},
            "external_floor_ns": {"network_dns_tls": 0, "server_response": 9_000_000, "content_process_startup": 0, "render_compositing": 0},
            "checkpoints": [{"name": "input_acknowledged", "timestamp_ns": 0, "source": "ui_state", "thread": "main"},
                            {"name": "load_complete", "timestamp_ns": 109_000_000, "source": "perfetto_trace", "thread": "main"}],
            "evidence_refs": [{"path": "traces/w0.perfetto", "sha256": "a" * 64}],
        }
        after_sample = dict(base_sample, sample_id="a1", build_id="after", app_controlled_ns={
            "input_handling": 2_000_000, "resolution": 0, "commit_dispatch": 0, "session_prep": 0, "state_emission": 0, "ui_feedback": 0,
        }, checkpoints=[{"name": "input_acknowledged", "timestamp_ns": 0, "source": "ui_state", "thread": "main"},
                        {"name": "load_complete", "timestamp_ns": 11_000_000, "source": "perfetto_trace", "thread": "main"}])
        scorecard = build_latency_scorecard([base_sample], [after_sample])
        floor = {
            "scenario_id": "first_search", "flow_class": "empty_start_first_search",
            "baseline_median_app_controlled_ns": 100_000_000, "after_median_app_controlled_ns": 2_000_000,
            "total_wall_clock_multiplier": 9.91, "target_status": "50x_met",
            "external_floor_breakdown": [{"component": "server_response", "measured_ns": 9_000_000, "evidence_ref": "traces/after.perfetto"}],
            "reference_browser_behavior_evidence": ["fenix Engine warmUp timing"],
            "rejected_alternatives": [{"option": "defer warmUp", "reason": "first-use stall"}],
            "remaining_app_owned_work": [], "approval_status": "pending",
            "author": "qa", "date": "2026-12-24",
        }
        report = build_report_bundle(
            bundle.root,
            run_manifest=bundle.manifest,
            inventory_items=[item],
            records=bundle.records,
            cleanup=bundle.cleanup,
            evidence_manifest=bundle.evidence_recorder.manifest.to_dict(),
            latency_scorecard=scorecard,
            floor_explanations=[floor],
            latency_evidence_links=["traces/w0.perfetto", "benchmarks/search_submit.json"],
            verification_bundle={
                "guardrail_results": "passed",
                "private_isolation_result": "passed",
                "motion_review_result": "passed",
            },
        )
        self.assertEqual(report["latency_scorecard"]["flows"][0]["status"], "50x_met")
        self.assertEqual(report["floor_explanation_status"][0]["scenario_id"], "first_search")
        self.assertEqual(report["guardrail_results"]["private_isolation_result"], "passed")
        self.assertIn("latency_scorecard", report["manifest"]["artifacts"])
        self.assertIn("floor_explanations", report["manifest"]["artifacts"])
        self.assertTrue((bundle.root / "latency-scorecard.json").is_file())
        self.assertTrue((bundle.root / "floor_explanations.json").is_file())
        md = (bundle.root / "REPORT.md").read_text(encoding="utf-8")
        self.assertIn(REPORT_HEADINGS[-1], md)
        self.assertIn("| first_search", md.replace("| first_search", "| first_search"))
        self.assertIn("traces/w0.perfetto", md)
        self.assertIn("Private isolation", md)


if __name__ == "__main__":
    unittest.main()
