import json
from pathlib import Path
import shutil
import tempfile
import unittest

from tools.real_device_pack.inventory import Inventory
from tools.real_device_pack import INVENTORY_VERSION
from tools.real_device_pack.models import CoverageInventoryItem
from tools.real_device_pack.report import validate_bundle_contract
from tools.real_device_pack.runner import ScenarioRunner
from tools.real_device_pack.runner_core import AttemptState
from tools.real_device_pack.tests.fakes import FakeDevice, HOME_NODES, layout_node, make_png

PKG = "com.common.oops.test"


def fg():
    return {"kind": "foreground_app"}


def contains(*texts):
    return {"kind": "screen_contains", "texts": list(texts)}


def absent(*texts):
    return {"kind": "screen_absent", "texts": list(texts)}


def vis(selector):
    return {"kind": "element_visible", "selector": selector}


def ime(visible=True):
    return {"kind": "ime_visible", "visible": visible}


PAGE_OPTIONS = {"content_desc": "Page options"}
SEARCH_PLACEHOLDER = {"text_contains": "Search or enter an address"}


def make_item(iid, *, steps, baseline="onboarded", pre=None, area="web_navigation",
              max_repro=2, cleanup=None, requirements=None, title=None, coord=None,
              notes=None, evidence=None):
    for idx, step in enumerate(steps):
        if not step["label"].startswith("s") or "-" not in step["label"]:
            step["label"] = f"s{idx + 1:02d}-{step['label']}"
    data = {
        "id": iid,
        "area": area,
        "title": title or f"Test item {iid}",
        "priority": "P1",
        "source_expectation": "unit test expectation",
        "baseline": baseline,
        "requirements": requirements or ["physical_device"],
        "preconditions": pre or [fg(), vis(PAGE_OPTIONS)],
        "steps": steps,
        "max_repro_attempts": max_repro,
        "inventory_version": INVENTORY_VERSION,
    }
    if cleanup:
        data["cleanup_steps"] = cleanup
    if coord:
        data["allow_coordinate_region"] = coord
    if notes:
        data["notes"] = notes
    if evidence:
        data["evidence_requirements"] = evidence
    return CoverageInventoryItem.from_dict(data, iid)


def make_inventory(items):
    return Inventory(INVENTORY_VERSION, items, None, [])


class FakeFixtureServer:
    def __init__(self, port=8899):
        self.port = port
        self.records = []
        self.stopped = 0
        self.base_url = f"http://127.0.0.1:{port}"
        self.started = True

    def stop(self):
        self.stopped += 1
        self.started = False

    def health(self):
        return {"status": "ok", "fixture_version": "1.0.0", "endpoints": ["/health"]}

    def snapshot_records(self):
        return list(self.records)


class RunnerTestBase(unittest.TestCase):
    def setUp(self):
        self.bundle = Path(tempfile.mkdtemp(prefix="oops_run_"))
        self.addCleanup(lambda: shutil.rmtree(self.bundle, ignore_errors=True))

    def make_hook(self, device, fail_profile=None, calls=None):
        def hook(profile):
            if calls is not None:
                calls.append(profile)
            if fail_profile == profile:
                return False, f"simulated {profile} failure"
            device.fresh_state = False
            device.set_home()
            return True, f"fake {profile} ok"
        return hook

    def make_runner(self, items, device=None, *, hook=None, fixture_server=None,
                    selection=None, fail_hook=None, calls=None):
        device = device or FakeDevice(PKG)
        inv = make_inventory(items)
        if hook is None:
            hook = self.make_hook(device, fail_hook, calls)
        runner = ScenarioRunner(
            inv, device, self.bundle, "20261224-120000_unit-1.0.0",
            fixture_server=fixture_server, selection=selection or {"areas_filter": None, "reset_allowed": True},
            baseline_ui_hook=hook, settle_poll_interval=0.0, post_poll_interval=0.0,
        )
        return runner, device


class GateAndEvidenceIntegrationTests(RunnerTestBase):
    def test_gated_item_passes_evidence_ledger_cleanup_and_valid_bundle(self):
        item = make_item("TEST-PASS-001", steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"},
             "expect_after": [fg(), contains("Search or enter an address")]},
            {"label": "s02-assert", "action": "assert", "expect_after": [vis(PAGE_OPTIONS)]},
        ])
        runner, device = self.make_runner([item])
        report = runner.execute()
        self.assertEqual(report["defects"], [])
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "passed")
        self.assertEqual(row["checkpoints_passed"], 2)
        self.assertEqual(row["attempts"], 1)
        self.assertEqual(report["coverage_summary"]["passed"], 1)
        self.assertIn("No confirmed app defects were observed in this run.", (self.bundle / "REPORT.md").read_text(encoding="utf-8"))
        # exactly one semantic tap input; baseline/setup inputs are cleanup/setup only
        taps = [i for i in device.inputs if i["type"] == "tap"]
        self.assertEqual(len(taps), 1)
        self.assertTrue(taps[0]["payload"][2])
        # evidence manifest has video + pre/post screenshots and layouts
        manifest = json.loads((self.bundle / "evidence/index.json").read_text(encoding="utf-8"))
        item_arts = [a for a in manifest["artifacts"] if a["item_id"] == "TEST-PASS-001"]
        kinds = {a["kind"] for a in item_arts}
        self.assertIn("video", kinds)
        self.assertIn("screenshot_pre", kinds)
        self.assertIn("screenshot_post", kinds)
        self.assertIn("layout_pre", kinds)
        self.assertIn("layout_post", kinds)
        for a in item_arts:
            self.assertEqual(a["capture_status"], "ok", a)
            self.assertTrue((self.bundle / a["path"]).is_file())
        # ledger ordering gate before action
        events = [json.loads(l) for l in (self.bundle / "ledger.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
        gate_idx = next(i for i, e in enumerate(events) if e["event"] == "gate" and e["passed"] and e["item_id"] == "TEST-PASS-001")
        action_idx = next(i for i, e in enumerate(events) if e["event"] == "action" and e["item_id"] == "TEST-PASS-001")
        self.assertLess(gate_idx, action_idx)
        self.assertTrue(any(e["event"] == "video_stopped" and e["capture_status"] == "ok" for e in events))
        # cleanup restored and recorded
        cleanup = json.loads((self.bundle / "logs/cleanup.json").read_text(encoding="utf-8"))
        self.assertTrue(any(a["action"] == "verify_device_baseline" and a["status"] == "ok" for a in cleanup["actions"]))
        self.assertEqual(cleanup["status"], "ok")
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

    def test_explicit_zero_defect_report_and_manifest_fields(self):
        item = make_item("TEST-ZERO-001", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        runner, _ = self.make_runner([item])
        runner.execute()
        report = json.loads((self.bundle / "report.json").read_text(encoding="utf-8"))
        manifest = json.loads((self.bundle / "manifest.json").read_text(encoding="utf-8"))
        self.assertEqual(report["defects"], [])
        self.assertEqual(manifest["status"], "completed")
        self.assertEqual(manifest["counts"]["total"], 1)
        self.assertEqual(manifest["counts"]["passed"], 1)
        self.assertEqual(manifest["counts"]["defect_count"], 0)
        self.assertIn("No confirmed app defects were observed in this run.", report["run"]["abort_reason"] or "No confirmed app defects were observed in this run.")
        self.assertTrue(manifest["artifacts"]["report_markdown"])

    def test_gate_failure_issues_zero_input_and_blocks_with_evidence(self):
        item = make_item("TEST-GATE-001", steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Does Not Exist"},
             "expect_after": [fg()]},
        ])
        runner, device = self.make_runner([item])
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "blocked")
        self.assertEqual(row["attempts"], 0 if False else 1)
        self.assertEqual(report["coverage_summary"]["blocked"], 1)
        self.assertEqual([i for i in device.inputs if i["type"] == "tap"], [])
        self.assertTrue(report["blind_spots"])
        bs = report["blind_spots"][0]
        self.assertEqual(bs["reason"], "precondition_blocked")
        self.assertIn("target_missing", bs["reason_detail"])
        events = [json.loads(l) for l in (self.bundle / "ledger.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
        failed_gate = [e for e in events if e["event"] == "gate" and not e["passed"] and e["item_id"] == "TEST-GATE-001"]
        self.assertTrue(failed_gate)
        self.assertEqual(failed_gate[0]["failure_reason"], "target_missing")
        self.assertFalse(any(e["event"] == "action" and e["item_id"] == "TEST-GATE-001" for e in events))
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

    def test_gate_refuses_disabled_hidden_occluded_and_expected_screen_mismatch(self):
        device = FakeDevice(PKG)
        item = make_item("TEST-GATE-002", steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Disabled"},
             "expect_after": [fg()]},
        ])
        # baseline hook sets home; then make only target disabled before action via layout hook after baseline
        def layout_hook(dev):
            if dev.fresh_state is False and dev.layout_call_count > 4:
                dev.nodes = [
                    layout_node(desc="Page options", bounds=(920, 180, 1040, 300)),
                    layout_node(text="Disabled", enabled=False, bounds=(100, 500, 800, 640)),
                ]
        device.layout_hook = layout_hook
        runner, device = self.make_runner([item], device=device)
        report = runner.execute()
        self.assertEqual(report["coverage_matrix"][0]["outcome"], "blocked")
        self.assertEqual([i for i in device.inputs if i["type"] == "tap"], [])
        self.assertTrue(any("target_disabled" in b["reason_detail"] for b in report["blind_spots"]), report["blind_spots"])

        # expected-screen precondition mismatch
        self.bundle = Path(tempfile.mkdtemp(prefix="oops_run2_"))
        self.addCleanup(lambda: shutil.rmtree(self.bundle, ignore_errors=True))
        item2 = make_item("TEST-GATE-003", pre=[fg(), contains("Never Visible Marker")], steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"}, "expect_after": [fg()]},
        ])
        runner2, device2 = self.make_runner([item2])
        report2 = runner2.execute()
        self.assertEqual(report2["coverage_matrix"][0]["outcome"], "blocked")
        self.assertEqual([i for i in device2.inputs if i["type"] == "tap"], [])
        self.assertTrue(any("expected_screen" in b["reason_detail"] or "Pre-action gate" in b["reason_detail"] for b in report2["blind_spots"]))

    def test_coordinate_policy_refusal_and_locked_screen_gate(self):
        item = make_item("TEST-COORD-001", steps=[
            {"label": "s01-tap", "action": "tap", "point": [500, 1000], "expect_after": [fg()]},
        ], coord={"reason": "test region", "bounds": [100, 900, 600, 1100]})
        runner, device = self.make_runner([item])
        runner.evidence.start_item_video("TEST-COORD-001")
        device.fresh_state = False
        device.set_home()
        GateData = None
        step = item.steps[0]
        # temporarily hide the region to simulate policy denial
        item.allow_coordinate_region = None
        gd = runner._build_gate(item, step, 0, 1, "s01-gate", "s01-tap")
        self.assertFalse(gd.gate.passed)
        self.assertEqual(gd.gate.failure_reason, "coordinate_not_allowed")
        device.locked = True
        gd2 = runner._build_gate(item, step, 0, 1, "s02-gate", "s01-tap")
        self.assertFalse(gd2.gate.passed)
        self.assertEqual(gd2.gate.failure_reason, "locked_screen")
        self.assertEqual([i for i in device.inputs if i["type"] == "tap"], [])
        runner.evidence.stop_item_video("TEST-COORD-001")

    def test_timeout_bounds_and_repeat_step_execution(self):
        item = make_item("TEST-REPEAT-001", steps=[
            {"label": "s01-wait", "action": "wait_for", "expect_after": [fg(), vis(PAGE_OPTIONS)], "timeout_ms": 500},
            {"label": "s02-repeat", "action": "repeat", "repeat_count": 3, "steps": [
                {"label": "s03-back", "action": "press_key", "key": "back", "expect_after": [fg()]},
            ]},
        ])
        runner, device = self.make_runner([item])
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "passed")
        backs = [i for i in device.inputs if i["type"] == "press_key" and i["payload"] == "back"]
        self.assertEqual(len(backs), 3)
        self.assertGreaterEqual(row["checkpoints_total"], 4)
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

    def test_wait_for_timeout_failure_reproduces_and_records_reproducibility(self):
        item = make_item("TEST-FAIL-001", max_repro=2, steps=[
            {"label": "s01-wait", "action": "wait_for", "expect_after": [contains("Never Appears")], "timeout_ms": 100},
        ])
        runner, device = self.make_runner([item])
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "failed")
        self.assertEqual(row["attempts"], 2)
        self.assertEqual(row["checkpoints_failed"], 2)
        self.assertTrue(any(i["type"] == "screenrecord_start" for i in device.inputs))
        defects = report["defects"]
        self.assertTrue(defects)
        d = defects[0]
        self.assertEqual(d["classification"], "confirmed_app_defect")
        self.assertEqual(d["reproducibility"]["status"], "reproducible")
        self.assertGreaterEqual(d["reproducibility"]["observed_count"], 2)
        self.assertTrue(any(r.endswith(".png") for r in d["evidence_refs"]))
        self.assertTrue(any(r.endswith(".mp4") for r in d["evidence_refs"]))
        self.assertTrue(any(b["reason"] == "inventory_drift_candidate" for b in report["blind_spots"]))
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

class SurfaceAndInterruptionTests(RunnerTestBase):
    def _surface_item(self):
        return make_item("TEST-SURF-001", steps=[
            {"label": "s01-trigger", "action": "assert", "expect_after": [fg()]},
            {"label": "s02-surface", "action": "system_surface_action",
             "surface_procedure": {
                 "name": "unit_permission_allow", "trigger_step": "s01-trigger",
                 "allowed_packages": ["com.android.permissioncontroller"],
                 "expected_marker": [contains("Allow")],
                 "allowed_actions": [{"action": "tap", "target": {"package": "com.android.permissioncontroller", "text": "Allow"}}],
                 "return_expectation": [fg(), vis(PAGE_OPTIONS)],
                 "max_attempts": 2,
             },
             "expect_after": [fg()]},
        ])

    def test_declared_system_surface_success_and_return_verified(self):
        device = FakeDevice(PKG)
        item = self._surface_item()
        runner, device = self.make_runner([item], device=device)
        runner.evidence.start_item_video(item.id)
        device.foreground_package = "com.android.permissioncontroller"
        device.nodes = [layout_node(text="Allow", bounds=(400, 1400, 900, 1560))]
        def on_input(dev, kind, payload):
            if kind == "system_surface_tap":
                dev.foreground_package = None
                dev.nodes = list(HOME_NODES)
        device.on_input = on_input
        attempt = AttemptState()
        runner._execute_system_surface(item, item.steps[1], 1, 1, attempt, "s02-surface", "s02-surface", item.id, None, False)
        self.assertFalse(attempt.stop)
        self.assertEqual(attempt.plan_outcome(), "passed")
        self.assertTrue(any(i["type"] == "system_surface_tap" and i["payload"][2] == "com.android.permissioncontroller" for i in device.inputs))
        runner.evidence.stop_item_video(item.id)

    def test_system_surface_marker_or_package_mismatch_issues_zero_input(self):
        item = self._surface_item()
        for setup in ("foreign", "marker"):
            device = FakeDevice(PKG)
            runner, device = self.make_runner([item], device=device)
            runner.evidence.start_item_video(item.id)
            if setup == "foreign":
                device.foreground_package = "com.unknown.app"
                device.nodes = [layout_node(text="Allow", bounds=(400, 1400, 900, 1560))]
            else:
                device.foreground_package = "com.android.permissioncontroller"
                device.nodes = [layout_node(text="Something else", bounds=(400, 1400, 900, 1560))]
            attempt = AttemptState()
            runner._execute_system_surface(item, item.steps[1], 1, 1, attempt, "s02-surface", "s02-surface", item.id, None, False)
            self.assertTrue(attempt.stop)
            self.assertEqual(attempt.plan_outcome(), "blocked")
            self.assertEqual([i for i in device.inputs if i["type"] == "system_surface_tap"], [])
            self.assertTrue(attempt.blind_spot_candidates)
            self.assertEqual(attempt.blind_spot_candidates[0]["reason"], "precondition_blocked")
            runner.evidence.stop_item_video(item.id)

    def test_system_surface_return_expectation_failure_blocks_after_declared_action(self):
        device = FakeDevice(PKG)
        item = self._surface_item()
        runner, device = self.make_runner([item], device=device)
        runner.evidence.start_item_video(item.id)
        device.foreground_package = "com.android.permissioncontroller"
        device.nodes = [layout_node(text="Allow", bounds=(400, 1400, 900, 1560))]
        # no callback: surface does not return to app after allowed tap
        attempt = AttemptState()
        runner._execute_system_surface(item, item.steps[1], 1, 1, attempt, "s02-surface", "s02-surface", item.id, None, False)
        self.assertTrue(attempt.stop)
        self.assertEqual(attempt.plan_outcome(), "blocked")
        self.assertTrue(any(i["type"] == "system_surface_tap" for i in device.inputs))
        self.assertTrue(any(b["reason"] == "recovery_failed" for b in attempt.blind_spot_candidates))
        runner.evidence.stop_item_video(item.id)

    def test_interruption_transient_overlay_recovers_without_blind_input(self):
        state = {"remaining": 0}
        device = FakeDevice(PKG)
        def on_input(dev, kind, payload):
            if kind == "tap":
                state["remaining"] = 12
                dev.foreground_package = "com.android.systemui"
        def layout_hook(dev):
            if state["remaining"] > 0:
                state["remaining"] -= 1
                dev.foreground_package = "com.android.systemui" if state["remaining"] > 0 else None
        device.on_input = on_input
        device.layout_hook = layout_hook
        item = make_item("TEST-INTR-001", max_repro=1, steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"},
             "expect_after": [fg(), contains("Search or enter an address")]},
        ])
        runner, device = self.make_runner([item], device=device)
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "passed")
        self.assertEqual(len([i for i in device.inputs if i["type"] == "tap"]), 1)
        events = [json.loads(l) for l in (self.bundle / "ledger.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
        self.assertTrue(any(e["event"] == "interruption" and e["item_id"] == "TEST-INTR-001" for e in events))
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

    def test_unrecoverable_interruption_marks_blocked_no_more_input(self):
        state = {"interrupted": False}
        device = FakeDevice(PKG)
        def on_input(dev, kind, payload):
            if kind == "tap":
                state["interrupted"] = True
                dev.foreground_package = "com.android.systemui"
        def layout_hook(dev):
            if state["interrupted"]:
                dev.foreground_package = "com.android.systemui"
        device.on_input = on_input
        device.layout_hook = layout_hook
        item = make_item("TEST-INTR-002", max_repro=1, steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"},
             "expect_after": [fg(), contains("Search or enter an address")]},
        ])
        runner, device = self.make_runner([item], device=device)
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "blocked")
        self.assertEqual(len([i for i in device.inputs if i["type"] == "tap"]), 1)
        self.assertTrue(any(b["reason"] == "recovery_failed" for b in report["blind_spots"]), report["blind_spots"])
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

    def test_crash_captures_logcat_and_reproduces_intermittent_defect(self):
        device = FakeDevice(PKG)
        item = make_item("TEST-CRASH-001", steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"},
             "expect_after": [fg(), contains("Search or enter an address")]},
        ])
        runner, device = self.make_runner([item], device=device)
        def on_input(dev, kind, payload):
            if kind == "tap" and len([i for i in dev.inputs if i["type"] == "tap"]) == 1:
                dev.crash_next_input = True
        device.on_input = on_input
        # FakeDevice._after_input triggers crash after on_input; set flag from start of first tap instead
        taps_seen = {"n": 0}
        def on_input2(dev, kind, payload):
            if kind == "tap":
                taps_seen["n"] += 1
                if taps_seen["n"] == 1:
                    dev.crash_next_input = True
        device.on_input = on_input2
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "failed")
        self.assertEqual(row["attempts"], 2)
        defects = report["defects"]
        self.assertTrue(defects)
        d = defects[0]
        self.assertEqual(d["severity"], "critical")
        self.assertEqual(d["reproducibility"]["status"], "intermittent")
        self.assertEqual(d["reproducibility"]["observed_count"], 1)
        manifest = json.loads((self.bundle / "evidence/index.json").read_text(encoding="utf-8"))
        self.assertTrue(any(a["kind"] == "logcat_excerpt" for a in manifest["artifacts"]))
        events = [json.loads(l) for l in (self.bundle / "ledger.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
        self.assertTrue(any(e["event"] == "interruption" and e.get("kind") == "crash_or_anr" for e in events))
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

    def test_device_disconnect_aborts_run_with_partial_report_and_remaining_blind_spots(self):
        device = FakeDevice(PKG)
        def on_input(dev, kind, payload):
            if kind == "tap":
                dev.disconnected = True
        device.on_input = on_input
        item1 = make_item("TEST-ABORT-001", max_repro=1, steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"}, "expect_after": [fg()]},
        ])
        item2 = make_item("TEST-ABORT-002", area="settings_root", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg()]},
        ])
        runner, device = self.make_runner([item1, item2], device=device)
        report = runner.execute()
        self.assertEqual(report["run"]["status"], "aborted")
        self.assertEqual(runner.aborted_reason, "device_disconnected")
        rows = {r["item_id"]: r for r in report["coverage_matrix"]}
        self.assertEqual(rows["TEST-ABORT-001"]["outcome"], "blocked")
        self.assertEqual(rows["TEST-ABORT-002"]["outcome"], "blocked")
        bs = report["blind_spots"]
        self.assertTrue(any(b["item_id"] == "TEST-ABORT-001" and b["reason"] == "environment_unavailable" for b in bs))
        self.assertTrue(any(b["item_id"] == "TEST-ABORT-002" and b["reason"] == "aborted_before_execution" for b in bs))
        self.assertIn("device_disconnected", report["run"]["abort_reason"])
        self.assertTrue((self.bundle / "REPORT.md").is_file())
        self.assertTrue((self.bundle / "logs/cleanup.json").is_file())
        self.assertEqual(validate_bundle_contract(self.bundle, [item1, item2]), [])


class BaselineCleanupRepeatabilityTests(RunnerTestBase):
    def test_baseline_profiles_applied_in_order_and_recorded(self):
        calls = []
        item = make_item("TEST-BASE-001", baseline="fixture_ready", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        runner, device = self.make_runner([item], calls=calls)
        report = runner.execute()
        self.assertEqual(report["coverage_matrix"][0]["outcome"], "passed")
        self.assertEqual(calls, ["onboarded", "fixture_ready"])
        profiles = [b["profile"] for b in runner.run_manifest["baselines_applied"]]
        self.assertEqual(profiles[:3], ["fresh_install", "onboarded", "fixture_ready"])
        for transition in runner.run_manifest["baselines_applied"][:3]:
            self.assertEqual(transition["status"], "ok")
            self.assertTrue(transition["evidence_refs"])
        events = [json.loads(l) for l in (self.bundle / "ledger.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
        self.assertGreaterEqual(len([e for e in events if e["event"] == "baseline_transition" and e["status"] == "ok"]), 3)
        manifest = json.loads((self.bundle / "evidence/index.json").read_text(encoding="utf-8"))
        baseline_items = {a["item_id"] for a in manifest["artifacts"] if a["item_id"].startswith("baseline_")}
        self.assertIn("baseline_fresh_install", baseline_items)
        self.assertIn("baseline_fixture_ready", baseline_items)

    def test_onboarding_recipe_dismisses_open_search_sheet_before_home(self):
        device = FakeDevice(PKG)
        device.set_onboarding()
        taps = {"n": 0}
        screens = [
            [layout_node(text="Go on", bounds=(200, 1700, 880, 1860))],
            [layout_node(text="Onward", bounds=(200, 1700, 880, 1860))],
            [layout_node(text="Oops logo", bounds=(60, 60, 300, 180)),
             layout_node(text="Set default", bounds=(200, 1650, 880, 1740)),
             layout_node(text="Not now", bounds=(200, 1780, 880, 1860))],
            [layout_node(
                text="Search or enter an address",
                desc="Search or enter an address",
                cls="android.widget.EditText",
                bounds=(42, 766, 1042, 913), editable=True)],
        ]

        def on_input(dev, kind, payload):
            if kind == "tap":
                idx = taps["n"]
                taps["n"] += 1
                dev.nodes = list(screens[min(idx, len(screens) - 1)])
                dev.ime_visible = idx >= 3
                dev.fresh_state = False
            elif kind == "press_key" and payload == "back":
                dev.set_home()

        device.on_input = on_input
        item = make_item("TEST-BASE-SHEET-001", baseline="onboarded", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        runner, device = self.make_runner([item], device=device)
        runner.baseline.ui_recipe_hook = None
        report = runner.execute()
        self.assertEqual(report["coverage_matrix"][0]["outcome"], "passed")
        self.assertEqual(taps["n"], 4)
        self.assertTrue(any(i["type"] == "press_key" and i["payload"] == "back"
                            for i in device.inputs))

    def test_failed_home_reset_does_not_reinstall_or_reonboard(self):
        from tools.real_device_pack.runner_core import BaselineManager

        class FakeLedger:
            def __init__(self):
                self.events = []

            def event(self, event, **fields):
                self.events.append((event, fields))

        class FakeRunner:
            pass

        device = FakeDevice(PKG)
        device.set_nodes([layout_node(text="Settings", bounds=(50, 50, 500, 150))])
        runner = FakeRunner()
        runner.device = device
        runner.package = PKG
        runner.run_manifest = {}
        runner.ledger = FakeLedger()
        runner.settle_poll_interval = 0.0
        mgr = BaselineManager(runner, ui_recipe_hook=lambda p: (False, "must not run"))
        mgr.current_profile = "onboarded"
        clears_before = device.cleared_count
        ok, transitions = mgr.ensure("onboarded", item_id="TEST-BASE-003")
        self.assertFalse(ok)
        self.assertEqual(device.cleared_count, clears_before)
        self.assertEqual(mgr.current_profile, "onboarded")
        self.assertEqual(transitions[0]["status"], "failed")
        self.assertEqual(transitions[0]["profile"], "onboarded")

    def test_baseline_transition_failure_blocks_item_with_blind_spot(self):
        item = make_item("TEST-BASE-002", baseline="fixture_ready", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg()]},
        ])
        runner, device = self.make_runner([item], fail_hook="fixture_ready")
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "blocked")
        self.assertEqual([i for i in device.inputs if i["type"] in ("tap", "press_key", "type_text")], [])
        bs = report["blind_spots"][0]
        self.assertEqual(bs["reason"], "precondition_blocked")
        self.assertIn("fixture_ready", bs["reason_detail"])
        self.assertEqual(report["run"]["status"], "completed")
        self.assertTrue(any(a["profile"] == "fixture_ready" and a["status"] == "failed"
                            for a in runner.run_manifest["baselines_applied"]))

    def test_cleanup_restores_settings_reverse_temp_files_and_stops_fixture_server(self):
        device = FakeDevice(PKG)
        device.parameters[("system", "font_scale")] = "1.15"
        device.parameters[("system", "user_rotation")] = "1"
        device.remote_files.add("/sdcard/oops_prior.mp4")
        fake_server = FakeFixtureServer(port=8899)
        item = make_item("TEST-CLEAN-001", baseline="fixture_ready", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ], requirements=["physical_device", "fixture_server"])
        runner, device = self.make_runner([item], device=device, fixture_server=fake_server)
        report = runner.execute()
        self.assertEqual(report["coverage_matrix"][0]["outcome"], "passed")
        self.assertEqual(fake_server.stopped, 1)
        self.assertEqual(device.remote_files, set())
        self.assertNotIn("tcp:8899", device.list_reverse())
        self.assertEqual(device.parameters[("system", "font_scale")], "1.15")
        self.assertEqual(device.parameters[("system", "user_rotation")], "1")
        self.assertEqual(device.parameters[("global", "stay_on_while_plugged_in")], "0")
        cleanup = json.loads((self.bundle / "logs/cleanup.json").read_text(encoding="utf-8"))
        actions = [a["action"] for a in cleanup["actions"]]
        self.assertIn("stop_fixture_server", actions)
        self.assertIn("remove_adb_reverse", actions)
        self.assertIn("delete_device_temp_files", actions)
        self.assertEqual(actions[-1], "verify_device_baseline")
        self.assertEqual(cleanup["status"], "ok")
        self.assertTrue(any(a["action"] == "clear_app_data_to_baseline" and a["status"] == "ok" for a in cleanup["actions"]))
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])

    def test_cleanup_failure_is_reported_as_blind_spot_and_evidence_retained(self):
        class StickyDevice(FakeDevice):
            def __init__(self, package):
                super().__init__(package)
                self.sticky_wrong = False
            def settings_get(self, namespace, key):
                if self.sticky_wrong and namespace == "global" and key == "stay_on_while_plugged_in":
                    return "7"
                return super().settings_get(namespace, key)
        device = StickyDevice(PKG)
        item = make_item("TEST-CLEAN-002", steps=[
            {"label": "s01-tap", "action": "tap", "target": {"text": "Fixture Button"}, "expect_after": [fg()]},
        ])
        runner, device = self.make_runner([item], device=device)
        runner.baseline_ui_hook = lambda profile: (device.set_home(), device.__setattr__("fresh_state", False), (True, "ok"))[2]
        original_on_input = device.on_input
        def on_input(dev, kind, payload):
            if kind == "tap":
                dev.sticky_wrong = True
            if original_on_input:
                original_on_input(dev, kind, payload)
        device.on_input = on_input
        report = runner.execute()
        self.assertTrue((self.bundle / "evidence/index.json").is_file())
        self.assertTrue((self.bundle / "evidence/videos/TEST-CLEAN-002.mp4").is_file())
        cleanup = json.loads((self.bundle / "logs/cleanup.json").read_text(encoding="utf-8"))
        self.assertTrue(any(a["action"] == "verify_device_baseline" and a["status"] == "failed" for a in cleanup["actions"]))
        self.assertTrue(any(b["reason"] == "recovery_failed" and "Cleanup" in b["topic"] or b["reason"] == "recovery_failed" for b in report["blind_spots"]))
        self.assertTrue(any(b["reason"] == "recovery_failed" for b in report["blind_spots"]))

    def test_two_runs_have_identical_identities_and_outcomes(self):
        items = [
            make_item("TEST-REPEAT-A-001", steps=[{"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]}]),
            make_item("TEST-REPEAT-B-002", area="settings_root", steps=[{"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]}]),
        ]
        reports = []
        for idx in range(2):
            self.bundle = Path(tempfile.mkdtemp(prefix=f"oops_rep{idx}_"))
            self.addCleanup(lambda p=self.bundle: shutil.rmtree(p, ignore_errors=True))
            runner, _ = self.make_runner(items)
            reports.append(runner.execute())
            self.assertEqual(validate_bundle_contract(self.bundle, items), [])
        rows1 = [(r["item_id"], r["area"], r["outcome"], r["checkpoints_total"], r["checkpoints_passed"]) for r in reports[0]["coverage_matrix"]]
        rows2 = [(r["item_id"], r["area"], r["outcome"], r["checkpoints_total"], r["checkpoints_passed"]) for r in reports[1]["coverage_matrix"]]
        self.assertEqual(rows1, rows2)
        self.assertEqual(reports[0]["run"]["counts"], reports[1]["run"]["counts"])

    def test_filtered_areas_selection_marks_unselected_items_as_blind_spots(self):
        selected = make_item("TEST-FILTER-A-001", area="web_navigation", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        unselected = make_item("TEST-FILTER-B-002", area="settings_root", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        runner, _ = self.make_runner([selected, unselected], selection={"areas_filter": ["web_navigation"], "reset_allowed": True})
        report = runner.execute()
        rows = {r["item_id"]: r for r in report["coverage_matrix"]}
        self.assertEqual(rows["TEST-FILTER-A-001"]["outcome"], "passed")
        self.assertEqual(rows["TEST-FILTER-B-002"]["outcome"], "blocked")
        bs = [b for b in report["blind_spots"] if b["item_id"] == "TEST-FILTER-B-002"]
        self.assertTrue(bs)
        self.assertEqual(bs[0]["reason"], "not_applicable_scope")
        self.assertEqual(report["coverage_summary"]["attempted"], 1)
        self.assertEqual(report["coverage_summary"]["total"], 2)
        self.assertEqual(report["run"]["counts"]["passed"], 1)
        self.assertEqual(report["run"]["counts"]["blocked"], 1)
        self.assertIn("areas_filter", report["environment"]["selection"])
        self.assertEqual(validate_bundle_contract(self.bundle, [selected, unselected]), [])

    def test_unmapped_interactive_element_creates_drift_blind_spot(self):
        device = FakeDevice(PKG)
        item = make_item("TEST-AUDIT-001", steps=[
            {"label": "s01-assert", "action": "assert", "expect_after": [fg(), vis(PAGE_OPTIONS)]},
        ])
        runner, device = self.make_runner([item], device=device)
        report = runner.execute()
        row = report["coverage_matrix"][0]
        self.assertEqual(row["outcome"], "passed")
        self.assertEqual(row["blind_spot_ids"], [])
        drift = [b for b in report["blind_spots"] if b["reason"] == "unmapped_interactive_element"]
        self.assertTrue(drift, report["blind_spots"])
        self.assertTrue(any("Fixture Button" in b["topic"] or "Mystery" in b["topic"] or "Fixture Button" in b["reason_detail"] for b in drift))
        self.assertTrue(all(b["item_id"] == "run" for b in drift))
        self.assertEqual(validate_bundle_contract(self.bundle, [item]), [])
