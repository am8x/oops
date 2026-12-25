import contextlib
import io
import json
from pathlib import Path
import shutil
import tempfile
import unittest

from tools.real_device_pack import INVENTORY_VERSION
from tools.real_device_pack.cli import main
from tools.real_device_pack.inventory import Inventory
from tools.real_device_pack.models import CoverageInventoryItem
from tools.real_device_pack.runner import ScenarioRunner
from tools.real_device_pack.tests.fakes import FakeDevice, layout_node
from tools.real_device_pack.tests.mandate_helpers import (
    make_capture,
    make_cohort,
    make_scenario,
    write_evidence,
)
from tools.real_device_pack.mandate.capture import (
    CaptureValidityRecorder,
    validate_capture_collection,
)
from tools.real_device_pack.mandate.models import CaptureValidityRecord
from tools.real_device_pack.mandate.profiling import (
    layout_fingerprint,
    profile_capture_metadata,
    record_profile_capture,
)

PKG = "com.common.oops.test"


class CaptureValidityValidationTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_mandate_cap_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        self.ref = write_evidence(self.tmp, "evidence/screen.png", b"png-data", run_id="RUN-1",
                                  kind="screenshot", description="starting screenshot")
        self.layout_ref = write_evidence(self.tmp, "evidence/layout.json", b"{}", run_id="RUN-1",
                                         kind="layout", description="starting layout")
        self.scenario = make_scenario("OPP-001", "SCN-001")

    def _capture(self, capture_id="CAP-001", **kwargs):
        data = make_capture(self.scenario, capture_id, run_id="RUN-1", evidence_ref=self.ref, **kwargs)
        data["evidence_refs"] = [self.ref, self.layout_ref]
        return data

    def test_valid_capture_passes(self):
        record = CaptureValidityRecord.from_dict(self._capture())
        self.assertEqual(record.validate(), [])

    def test_valid_capture_requires_matching_foreground_markers_hash_reason(self):
        bad_foreground = capture = self._capture(observed_foreground="com.android.launcher")
        # Same package required for a valid capture.
        self.assertTrue(any("observed foreground package" in e for e in CaptureValidityRecord.from_dict(capture).validate()))
        no_markers = self._capture(capture_id="CAP-002", markers=[])
        self.assertTrue(any("observed screen markers" in e for e in CaptureValidityRecord.from_dict(no_markers).validate()))
        bad_hash = self._capture(capture_id="CAP-003")
        bad_hash["layout_fingerprint_sha256"] = "short"
        self.assertTrue(any("layout_fingerprint_sha256" in e for e in CaptureValidityRecord.from_dict(bad_hash).validate()))
        with_reason = self._capture(capture_id="CAP-004")
        with_reason["invalid_reason"] = "should be empty"
        self.assertTrue(any("invalid_reason" in e for e in CaptureValidityRecord.from_dict(with_reason).validate()))
        self.assertTrue(any("foreground" in e for e in CaptureValidityRecord.from_dict(bad_foreground).validate()))

    def test_predicate_requires_foreground_and_screen_marker(self):
        only_foreground = self._capture(capture_id="CAP-005")
        only_foreground["start_screen_predicate"] = [{"kind": "foreground_app"}]
        errors = CaptureValidityRecord.from_dict(only_foreground).validate()
        self.assertTrue(any("at least one expected screen/state marker" in e for e in errors), errors)
        only_marker = self._capture(capture_id="CAP-006")
        only_marker["start_screen_predicate"] = [{"kind": "screen_contains", "texts": ["Home"]}]
        errors = CaptureValidityRecord.from_dict(only_marker).validate()
        self.assertTrue(any("foreground_app" in e for e in errors), errors)

    def test_invalid_capture_requires_reason_and_rerun_link(self):
        invalid = self._capture(capture_id="CAP-BAD", result="wrong_screen",
                                observed_foreground="com.other.app")
        invalid["observed_foreground_package"] = "com.common.oops.debug"
        invalid["invalid_reason"] = ""
        invalid["superseded_by_capture_id"] = None
        errors = CaptureValidityRecord.from_dict(invalid).validate()
        self.assertTrue(any("invalid_reason" in e for e in errors), errors)
        self.assertTrue(any("superseded_by_capture_id" in e for e in errors), errors)
        no_evidence = self._capture(capture_id="CAP-NOEVID")
        no_evidence["evidence_refs"] = []
        self.assertTrue(any("evidence reference" in e for e in CaptureValidityRecord.from_dict(no_evidence).validate()))

    def test_invalid_rerun_supersession_and_sample_capture_binding(self):
        invalid = self._capture(capture_id="CAP-BAD", result="wrong_screen",
                                superseded_by="CAP-GOOD", invalid_reason="wrong screen")
        rerun = self._capture(capture_id="CAP-GOOD", rerun_of="CAP-BAD")
        errors = validate_capture_collection([invalid, rerun])
        self.assertEqual(errors, [])

        missing_backlink = self._capture(capture_id="CAP-GOOD2")
        errors = validate_capture_collection([
            self._capture(capture_id="CAP-BAD2", result="wrong_screen",
                          superseded_by="CAP-GOOD2", invalid_reason="wrong screen"),
            missing_backlink,
        ])
        self.assertTrue(any("rerun_of_capture_id" in e for e in errors), errors)

        unresolved = self._capture(capture_id="CAP-BAD3", result="out_of_app",
                                   superseded_by="CAP-MISSING", invalid_reason="app not foreground")
        errors = validate_capture_collection([unresolved])
        self.assertTrue(any("does not resolve" in e for e in errors), errors)

        samples, captures = make_cohort(self.scenario, run_id="RUN-1", phase="baseline",
                                        prefix="BASE", app_values=[1000], floor_values=[10])
        bad_capture = self._capture(capture_id="CAP-BAD4", result="wrong_screen",
                                    superseded_by="CAP-GOOD", invalid_reason="wrong screen")
        samples[0]["capture_id"] = "CAP-BAD4"
        from tools.real_device_pack.mandate.models import MeasurementScenario
        errors = validate_capture_collection(
            [bad_capture] + captures, samples=samples,
            scenarios={self.scenario["id"]: MeasurementScenario.from_dict(self.scenario)})
        self.assertTrue(any("references invalid capture" in e for e in errors), errors)

        # Scope mismatch between sample and capture.
        mismatch_samples, mismatch_captures = make_cohort(
            self.scenario, run_id="RUN-1", phase="baseline", prefix="MISMATCH",
            app_values=[1000], floor_values=[10])
        mismatch_captures[0]["opportunity_id"] = "OPP-OTHER"
        errors = validate_capture_collection(mismatch_captures, samples=mismatch_samples)
        self.assertTrue(any("does not match sample scope/phase" in e for e in errors), errors)

    def test_validate_captures_cli_exit_codes(self):
        samples, captures = make_cohort(self.scenario, run_id="RUN-1", phase="baseline",
                                        prefix="BASE", app_values=[1000], floor_values=[10])
        captures_path = self.tmp / "captures.json"
        samples_path = self.tmp / "samples.json"
        captures_path.write_text(json.dumps({"run_id": "RUN-1", "captures": captures}), encoding="utf-8")
        samples_path.write_text(json.dumps({
            "run_id": "RUN-1", "samples": samples, "scenarios": [self.scenario],
            "captures": captures, "baseline_records": [],
        }), encoding="utf-8")
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = main(["mandate", "validate-captures", "--captures", str(captures_path),
                         "--samples", str(samples_path)])
        self.assertEqual(code, 0, buffer.getvalue())
        self.assertTrue(json.loads(buffer.getvalue())["valid"])

        bad_captures = [dict(c) for c in captures]
        bad_captures[0]["result"] = "wrong_screen"
        bad_captures[0]["invalid_reason"] = "wrong screen"
        bad_captures[0]["superseded_by_capture_id"] = "CAP-BASE-01"
        bad_captures[0]["observed_foreground_package"] = "com.other"
        captures_path.write_text(json.dumps(bad_captures), encoding="utf-8")
        buffer = io.StringIO()
        with contextlib.redirect_stdout(buffer):
            code = main(["mandate", "validate-captures", "--captures", str(captures_path),
                         "--samples", str(samples_path)])
        self.assertEqual(code, 1)
        payload = json.loads(buffer.getvalue())
        self.assertFalse(payload["valid"])
        self.assertTrue(payload["errors"])


class CaptureRecorderAndProfilingTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_mandate_rec_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        self.screen_ref = write_evidence(self.tmp, "evidence/start.png", b"png", run_id="RUN-1",
                                         kind="screenshot", description="starting screen")
        self.layout_ref = write_evidence(self.tmp, "evidence/start-layout.json", b"{}", run_id="RUN-1",
                                         kind="layout", description="starting layout")

    def test_recorder_writes_captures_and_samples_files(self):
        recorder = CaptureValidityRecorder(self.tmp, "RUN-1", phase="baseline")
        record = recorder.record_valid(
            scenario_id="SCN-001", opportunity_id="OPP-001",
            expected_foreground_package="com.common.oops.debug",
            observed_foreground_package="com.common.oops.debug",
            start_screen_predicate=[
                {"kind": "foreground_app", "package": "com.common.oops.debug"},
                {"kind": "screen_contains", "texts": ["Search or enter an address"]},
            ],
            observed_screen_markers=["Search or enter an address"],
            layout_fingerprint_sha256="b" * 64,
            evidence_refs=[CaptureValidityRecord.from_dict({
                "capture_id": "x", "run_id": "RUN-1", "scenario_id": "SCN-001",
                "opportunity_id": "OPP-001", "phase": "baseline", "captured_at": "2026-12-25T10:00:00+05:30",
                "device_serial": "0005534CU001577",
                "expected_foreground_package": "com.common.oops.debug",
                "observed_foreground_package": "com.common.oops.debug",
                "start_screen_predicate": [{"kind": "foreground_app"}],
                "observed_screen_markers": ["ok"], "layout_fingerprint_sha256": "b" * 64,
                "result": "valid", "invalid_reason": "", "superseded_by_capture_id": None,
                "rerun_of_capture_id": None,
                "evidence_refs": [self.screen_ref], "validated_by": "test",
            }).evidence_refs[0]],
            validated_by="unit-test",
        )
        self.assertEqual(record.validate(), [])
        path = recorder.flush()
        self.assertTrue(path.is_file())
        self.assertTrue((self.tmp / "mandate" / "samples.json").is_file())
        payload = json.loads((self.tmp / "mandate" / "captures.json").read_text(encoding="utf-8"))
        self.assertEqual(len(payload["captures"]), 1)
        self.assertEqual(validate_capture_collection(payload["captures"]), [])

    def test_profiling_helper_validates_and_records(self):
        recorder = CaptureValidityRecorder(self.tmp, "RUN-1", phase="baseline")
        predicate = [
            {"kind": "foreground_app", "package": "com.common.oops.debug"},
            {"kind": "screen_contains", "texts": ["Search or enter an address"]},
        ]
        with self.assertRaises(AssertionError):
            record_profile_capture(
                recorder, scenario_id="SCN-001", opportunity_id="OPP-001", tool="perfetto",
                phase="baseline", expected_foreground_package="com.common.oops.debug",
                observed_foreground_package="com.other.app",
                expected_screen_markers=["Search or enter an address"],
                observed_screen_markers=["Search or enter an address"],
                start_screen_predicate=predicate, layout_snapshot='{"windows":[]}',
                evidence_refs=[self.screen_ref],
            )
        with self.assertRaises(AssertionError):
            record_profile_capture(
                recorder, scenario_id="SCN-001", opportunity_id="OPP-001", tool="perfetto",
                phase="baseline", expected_foreground_package="com.common.oops.debug",
                observed_foreground_package="com.common.oops.debug",
                expected_screen_markers=["Search or enter an address"],
                observed_screen_markers=["Home"],
                start_screen_predicate=predicate, layout_snapshot='{"windows":[]}',
                evidence_refs=[self.screen_ref],
            )
        self.assertEqual(len(recorder.records), 0)
        record = record_profile_capture(
            recorder, scenario_id="SCN-001", opportunity_id="OPP-001", tool="perfetto",
            phase="baseline", expected_foreground_package="com.common.oops.debug",
            observed_foreground_package="com.common.oops.debug",
            expected_screen_markers=["Search or enter an address"],
            observed_screen_markers=["Search or enter an address"],
            start_screen_predicate=predicate, layout_snapshot='{"windows":[]}',
            evidence_refs=[self.screen_ref],
        )
        self.assertEqual(record.result, "valid")
        self.assertEqual(record.layout_fingerprint_sha256, layout_fingerprint('{"windows":[]}'))
        meta = profile_capture_metadata(
            run_id="RUN-1", scenario_id="SCN-001", opportunity_id="OPP-001", phase="baseline",
            tool="perfetto", expected_foreground_package="com.common.oops.debug",
            observed_foreground_package="com.common.oops.debug",
            expected_screen_markers=["Search or enter an address"],
            observed_screen_markers=["Search or enter an address"],
            start_screen_predicate=predicate, layout_snapshot='{"windows":[]}',
            artifact_refs=[self.screen_ref],
        )
        self.assertEqual(meta.validate(), [])


class RunnerMandateIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.bundle = Path(tempfile.mkdtemp(prefix="oops_mandate_run_"))
        self.addCleanup(lambda: shutil.rmtree(self.bundle, ignore_errors=True))

    def test_runner_emits_valid_mandate_captures_and_samples(self):
        device = FakeDevice(PKG)
        device.set_home()
        item = CoverageInventoryItem.from_dict({
            "id": "TEST-CAP-001",
            "area": "web_navigation",
            "title": "Capture validity integration",
            "priority": "P1",
            "source_expectation": "test expectation",
            "baseline": "onboarded",
            "requirements": ["physical_device"],
            "preconditions": [
                {"kind": "foreground_app"},
                {"kind": "element_visible", "selector": {"content_desc": "Page options"}},
            ],
            "steps": [
                {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"},
                 "expect_after": [{"kind": "foreground_app"},
                                  {"kind": "screen_contains", "texts": ["Search or enter an address"]}]},
            ],
            "inventory_version": INVENTORY_VERSION,
        }, "TEST-CAP-001")
        inventory = Inventory(INVENTORY_VERSION, [item], None, [])

        def hook(profile):
            device.set_home()
            return True, "ok"

        runner = ScenarioRunner(
            inventory, device, self.bundle, "20261225-100000_unit-cap-1.0.0",
            selection={"areas_filter": None, "reset_allowed": True},
            baseline_ui_hook=hook, settle_poll_interval=0.0, post_poll_interval=0.0,
        )
        report = runner.execute()
        self.assertEqual(report["coverage_matrix"][0]["outcome"], "passed")
        captures_path = self.bundle / "mandate" / "captures.json"
        samples_path = self.bundle / "mandate" / "samples.json"
        self.assertTrue(captures_path.is_file())
        self.assertTrue(samples_path.is_file())
        captures_payload = json.loads(captures_path.read_text(encoding="utf-8"))
        self.assertTrue(captures_payload["captures"])
        self.assertEqual(validate_capture_collection(captures_payload["captures"]), [])
        samples_payload = json.loads(samples_path.read_text(encoding="utf-8"))
        self.assertEqual(samples_payload["samples"], [])
        self.assertTrue(all(c["result"] == "valid" for c in captures_payload["captures"]))
        # Every evidence ref resolves and hash-matches against the bundle.
        from tools.real_device_pack.mandate.models import verify_evidence_refs
        refs = [ref for cap in captures_payload["captures"] for ref in cap["evidence_refs"]]
        self.assertEqual(verify_evidence_refs(refs, [self.bundle]), [])


if __name__ == "__main__":
    unittest.main()
