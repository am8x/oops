import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock
from contextlib import redirect_stderr, redirect_stdout

from tools.real_device_pack import cli
from tools.real_device_pack.device import (
    CompletedResult, DeviceError, DeviceTransport, PreflightResult, SafetyViolation,
    choose_recording_size, parse_package_dump, parse_runtime_permissions, resolve_adb,
    resolve_android_cli, run_preflight,
)
from tools.real_device_pack.tests.fakes import FakeCommandRunner, FakeDevice, make_png


class PreflightFake(FakeDevice):
    def __init__(self, package="com.common.oops.test"):
        super().__init__(package)
        self.devices = [{"serial": "PHYS123", "state": "device", "details": {"model": "A142"}}]
        self.props = {
            "ro.product.manufacturer": "Nothing", "ro.product.model": "A142",
            "ro.build.version.release": "17", "ro.build.version.sdk": "37",
            "ro.build.fingerprint": "nothing/Pacman/Pacman:17/AP3A/1:user/release-keys",
            "persist.sys.locale": "en-US", "ro.kernel.qemu": "0",
        }
        self.apk_package = package
        self.installed_version = ("0.1.0", 1)
        self.shell_responses = {}
        self.unauthorized = False

    def list_devices(self):
        if self.unauthorized:
            return [{"serial": "PHYS123", "state": "unauthorized", "details": {}}]
        return list(self.devices)

    def getprop(self, name):
        return self.props.get(name, "")

    def shell_text(self, args, timeout=20, check=True):
        if isinstance(args, list):
            joined = " ".join(args)
        else:
            joined = args
        if joined == "wm size":
            return "Physical size: 1084x2412"
        if joined == "wm density":
            return "Physical density: 420"
        if joined == "pm list features":
            return "feature:android.hardware.camera\nfeature:android.hardware.microphone\nfeature:android.hardware.location"
        if "connectivity" in joined:
            return "ActiveNetwork=CONNECTED"
        for key, value in self.shell_responses.items():
            if key in joined:
                return value
        return ""

    def dumpsys(self, service):
        return ""

    def layout_snapshot(self):
        from tools.real_device_pack.layout import parse_layout
        return parse_layout(self.layout_raw())

    def package_info(self, package):
        info = super().package_info(package)
        info["version_name"], info["version_code"] = self.installed_version
        return info

    def inspect_apk(self, apk_path):
        return {
            "apk_path": str(apk_path), "apk_sha256": "abc123", "apk_bytes": 10,
            "package_name": self.apk_package, "version_name": "0.1.0", "version_code": 1,
            "target_sdk": 37,
        }

    def adb(self, args, timeout=20, binary=False, check=True):
        if args == ["version"]:
            return CompletedResult(0, "Android Debug Bridge version 1.0.41", "")
        if args == ["devices", "-l"]:
            lines = ["List of devices attached"]
            for d in self.list_devices():
                lines.append(f"{d['serial']} {d['state']} product:test model:{d['details'].get('model','X')}")
            return CompletedResult(0, "\n".join(lines) + "\n", "")
        if args[:2] == ["reverse", "--list"]:
            return CompletedResult(0, "\n".join(self.list_reverse()), "")
        if args[:1] == ["reverse"] and len(args) >= 3 and args[1] == "--remove":
            port = args[2].replace("tcp:", "")
            self.remove_reverse(int(port))
            return CompletedResult(0, "", "")
        if len(args) >= 3 and args[1] == "reverse":
            port = args[2].replace("tcp:", "")
            self.add_reverse(int(port))
            return CompletedResult(0, "", "")
        return CompletedResult(0, "", "")

    def android(self, args, timeout=20, check=False):
        if args == ["--version"]:
            return CompletedResult(0, "1.1.17123800", "")
        return CompletedResult(0, "", "")


class PreflightTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix="oops_pf_")
        self.apk = Path(self.tmp) / "app.apk"
        self.apk.write_bytes(b"fakeapk")

    def test_successful_preflight_records_environment_and_probe(self):
        device = PreflightFake()
        device.serial = "PHYS123"
        result = run_preflight(device, device.package, apk_path=str(self.apk), repo_root=self.tmp, fixture_probe=True, allow_wake=True)
        self.assertTrue(result.ok, result.reasons)
        self.assertEqual(result.serial, "PHYS123")
        self.assertEqual(result.device_environment["model"], "A142")
        self.assertEqual(result.device_environment["resolution_px"], [1084, 2412])
        self.assertEqual(result.device_environment["density_dpi"], 420)
        self.assertEqual(result.device_environment["available_capabilities"], ["camera", "microphone", "location"])
        self.assertEqual(result.app_build["package_name"], device.package)
        self.assertEqual(result.app_build["version_name"], "0.1.0")
        self.assertEqual(device.installs, 1)
        self.assertEqual(result.recording_size, "542x1206")
        self.assertTrue(result.recording_probe["ok"])
        self.assertTrue(result.fixture_probe["ok"])
        self.assertNotIn("tcp:0", device.list_reverse())

    def test_preflight_fails_locked_asleep_and_unauthorized(self):
        device = PreflightFake()
        device.serial = "PHYS123"
        device.locked = True
        device.awake = False
        result = run_preflight(device, device.package, repo_root=self.tmp, fixture_probe=False, allow_wake=False)
        self.assertFalse(result.ok)
        self.assertIn("device_asleep", result.reasons)
        self.assertIn("locked_screen", result.reasons)

        device2 = PreflightFake()
        device2.serial = "PHYS123"
        device2.unauthorized = True
        result2 = run_preflight(device2, device2.package, repo_root=self.tmp, fixture_probe=False)
        self.assertFalse(result2.ok)
        self.assertTrue(any("device_not_ready:unauthorized" in r for r in result2.reasons), result2.reasons)

    def test_preflight_multiple_devices_requires_device_flag(self):
        device = PreflightFake()
        device.serial = ""
        device.devices = [
            {"serial": "A1", "state": "device", "details": {}},
            {"serial": "B2", "state": "device", "details": {}},
        ]
        result = run_preflight(device, device.package, repo_root=self.tmp, fixture_probe=False)
        self.assertFalse(result.ok)
        self.assertIn("multiple_devices_without_selection", result.reasons)

    def test_preflight_rejects_emulator_and_missing_package_and_apk_mismatch(self):
        device = PreflightFake()
        device.serial = "emulator-5554"
        device.devices = [{"serial": "emulator-5554", "state": "device", "details": {"product": "sdk"}}]
        device.props["ro.kernel.qemu"] = "1"
        result = run_preflight(device, device.package, repo_root=self.tmp, fixture_probe=False)
        self.assertFalse(result.ok)
        self.assertIn("emulator_not_allowed", result.reasons)

        device2 = PreflightFake()
        device2.serial = "PHYS123"
        device2.package_installed = False
        result2 = run_preflight(device2, device2.package, repo_root=self.tmp, fixture_probe=False)
        self.assertIn("package_not_installed", result2.reasons)

        device3 = PreflightFake()
        device3.serial = "PHYS123"
        device3.apk_package = "com.other.pkg"
        result3 = run_preflight(device3, device3.package, apk_path=str(self.apk), repo_root=self.tmp, fixture_probe=False)
        self.assertTrue(any(r.startswith("apk_package_mismatch") for r in result3.reasons), result3.reasons)

    def test_preflight_screenrecord_probe_failure_aborts(self):
        device = PreflightFake()
        device.serial = "PHYS123"
        device.fail_screenrecord = True
        result = run_preflight(device, device.package, repo_root=self.tmp, fixture_probe=False)
        self.assertFalse(result.ok)
        self.assertTrue(any("screenrecord_probe_failed" in r for r in result.reasons), result.reasons)

    def test_installed_version_mismatch_detected(self):
        device = PreflightFake()
        device.serial = "PHYS123"
        device.installed_version = ("9.9.9", 99)
        result = run_preflight(device, device.package, apk_path=str(self.apk), repo_root=self.tmp, fixture_probe=False)
        self.assertIn("installed_version_mismatch", result.reasons)
        self.assertIn("installed_version_code_mismatch", result.reasons)


class DeviceTransportCommandTests(unittest.TestCase):
    def test_resolve_paths_flag_and_missing(self):
        tmp = Path(tempfile.mkdtemp(prefix="oops_paths_"))
        adb = tmp / "adb.exe"
        android = tmp / "android.exe"
        adb.write_text("x", encoding="utf-8")
        android.write_text("x", encoding="utf-8")
        self.assertEqual(resolve_adb(str(adb)), str(adb))
        self.assertEqual(resolve_android_cli(str(android)), str(android))
        with self.assertRaises(DeviceError):
            resolve_adb(str(tmp / "missing.exe"))

    def test_serial_device_and_utf8_commands_and_binary_execout(self):
        def responder(cmd, binary):
            if "screencap" in cmd:
                return CompletedResult(0, make_png(10, 10), "")
            if cmd[0].endswith("android.exe") or cmd[0] == "android":
                return CompletedResult(0, '[{"package":"com.x","active":true,"focused":true,"bounds":"[0,0][10,10]","content":[]}]', "")
            if "dumpsys" in cmd and "package" in cmd:
                return CompletedResult(0, "Package [com.x] versionName=1.2.3 versionCode=7 targetSdk=37 DEBUGGABLE", "")
            return CompletedResult(0, "héllo ✓\n", "")
        runner = FakeCommandRunner(responder)
        device = DeviceTransport(runner, adb_path="adb", android_cli_path="android", serial="SER1", package="com.x")
        device.tap  # noqa: B018
        device.shell(["getprop", "ro.product.model"])
        self.assertEqual(runner.calls[-1], ["adb", "-s", "SER1", "shell", "getprop", "ro.product.model"])
        device.android(["layout", "--flat", "--full"])
        self.assertEqual(runner.calls[-1], ["android", "layout", "--flat", "--full", "--device=SER1"])
        png = device.screenshot_png()
        self.assertTrue(png.startswith(b"\x89PNG"))
        self.assertEqual(runner.calls[-1], ["adb", "-s", "SER1", "exec-out", "screencap", "-p"])
        info = device.package_info("com.x")
        self.assertEqual(info["version_name"], "1.2.3")
        self.assertEqual(info["version_code"], 7)
        self.assertTrue(info["debuggable"])

    def test_package_dump_parsers_and_recording_size(self):
        dump = "Package [com.x] versionName=0.1.0 versionCode=1 targetSdk=37 DEBUGGABLE\nruntime permissions:\n android.permission.CAMERA: granted=true\n android.permission.RECORD_AUDIO: granted=false\n"
        info = parse_package_dump(dump, "com.x")
        self.assertTrue(info["installed"])
        self.assertEqual(info["version_name"], "0.1.0")
        perms = parse_runtime_permissions(dump, "com.x")
        self.assertEqual(perms["android.permission.CAMERA"], "true")
        self.assertEqual(perms["android.permission.RECORD_AUDIO"], "false")
        self.assertEqual(choose_recording_size(1084, 2412), "542x1206")
        self.assertEqual(choose_recording_size(0, 0), "542x1206")
        self.assertEqual(int(choose_recording_size(1080, 2400).split("x")[0]) % 2, 0)

    def test_input_guards_and_coordinate_policy_and_forbidden_keys(self):
        runner = FakeCommandRunner()
        device = DeviceTransport(runner, adb_path="adb", android_cli_path="android", serial="S1", package="com.x")
        with self.assertRaises(SafetyViolation):
            device.tap(10, 10, None, semantic_target=True)
        gate = PreflightGate.passed()
        device.tap(10, 10, gate, semantic_target=True)
        self.assertIn("input", " ".join(runner.calls[-1]))
        with self.assertRaises(SafetyViolation):
            device.tap(5000, 5000, gate, region_bounds=[0, 0, 100, 100])
        with self.assertRaises(SafetyViolation):
            device.press_key("home", gate, allowed_packages=["com.x"])
        with self.assertRaises(SafetyViolation):
            device.type_text("日本語", gate, allowed_packages=["com.x"])
        with self.assertRaises(SafetyViolation):
            device.type_text("bad; rm -rf /", gate, allowed_packages=["com.x"])
        device.type_text("fixture query", gate, allowed_packages=["com.x"])
        self.assertIn("fixture%squery", runner.calls[-1][-1])
        # Literal "%s" is emitted across two `input text` invocations so adb's "%s" -> space
        # translation cannot swallow a custom search-engine query placeholder.
        before = len(runner.calls)
        device.type_text("http://127.0.0.1:8765/search?q=%s", gate, allowed_packages=["com.x"])
        emitted = [call[-1] for call in runner.calls[before:]]
        self.assertEqual(len(emitted), 2)
        self.assertTrue(emitted[0].endswith("q=%'"))
        self.assertNotIn("%s", emitted[0].split("q=", 1)[1])
        self.assertEqual(emitted[1], "input text s")
        device.press_key("back", gate, allowed_packages=["com.x"])
        self.assertEqual(runner.calls[-1][-1], "KEYCODE_BACK")

    def test_reverse_and_shell_file_helpers(self):
        calls = []
        def responder(cmd, binary):
            calls.append(cmd)
            if "reverse" in cmd and "--list" in cmd:
                return CompletedResult(0, "tcp:8765 tcp:8765\n", "")
            if "screenrecord" in " ".join(cmd) and "echo $!" in " ".join(cmd):
                return CompletedResult(0, "4321\n", "")
            if "ps" in cmd:
                return CompletedResult(0, "", "")
            return CompletedResult(0, "", "")
        device = DeviceTransport(FakeCommandRunner(responder), adb_path="adb", android_cli_path="android", serial="S1")
        device.add_reverse(8765)
        self.assertTrue(any("reverse" in c for c in calls))
        self.assertEqual(device.list_reverse(), ["tcp:8765 tcp:8765"])
        pid = device.start_screenrecord("/sdcard/x.mp4", "542x1206")
        self.assertEqual(pid, 4321)


class PreflightGate:
    @staticmethod
    def passed():
        from tools.real_device_pack.models import PreActionGateResult, GateCheck
        from tools.real_device_pack.device import now_iso
        return PreActionGateResult("ITEM-001", 0, "s01-step", "ref", [GateCheck("device_awake", True)], True, None, now_iso())


class CliTests(unittest.TestCase):
    def test_inventory_validate_cli_exit_codes(self):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = cli.main(["inventory", "validate"])
        self.assertEqual(code, 0, err.getvalue())
        self.assertIn('"valid": true', out.getvalue())

        with tempfile.TemporaryDirectory() as tmp:
            out, err = io.StringIO(), io.StringIO()
            with redirect_stdout(out), redirect_stderr(err):
                code = cli.main(["inventory", "validate", "--inventory-dir", tmp])
            self.assertEqual(code, 1)
            self.assertIn("Inventory validation failed", err.getvalue())

    def test_preflight_cli_failure_exit_code_and_report_path(self):
        with tempfile.TemporaryDirectory() as tmp:
            fake_result = PreflightResult(ok=False, reasons=["locked_screen"])
            fake_device = PreflightFake()
            with mock.patch.object(cli, "_build_device", return_value=fake_device), \
                 mock.patch.object(cli, "run_preflight", return_value=fake_result):
                out, err = io.StringIO(), io.StringIO()
                with redirect_stdout(out), redirect_stderr(err):
                    code = cli.main(["preflight", "--package", "com.common.oops.test", "--repo-root", tmp])
            self.assertEqual(code, 1)
            self.assertTrue((Path(tmp) / "artifacts/real-device-runs/_preflight/preflight.json").is_file())
            self.assertIn('"locked_screen"', out.getvalue())

    def test_run_cli_rejects_unknown_area_before_preflight(self):
        out, err = io.StringIO(), io.StringIO()
        with redirect_stdout(out), redirect_stderr(err):
            code = cli.main(["run", "--package", "com.common.oops.test", "--areas", "not_an_area"])
        self.assertEqual(code, 2)
        self.assertIn("Unknown --areas", err.getvalue())

    def test_run_cli_preflight_abort_writes_partial_valid_bundle(self):
        from tools.real_device_pack.inventory import load_inventory
        from tools.real_device_pack.report import validate_bundle_contract
        with tempfile.TemporaryDirectory() as tmp:
            fake_result = PreflightResult(ok=False, reasons=["locked_screen"])
            with mock.patch.object(cli, "_build_device", return_value=PreflightFake()), \
                 mock.patch.object(cli, "run_preflight", return_value=fake_result):
                out, err = io.StringIO(), io.StringIO()
                with redirect_stdout(out), redirect_stderr(err):
                    code = cli.main(["run", "--package", "com.common.oops.test", "--repo-root", tmp])
            self.assertEqual(code, 1)
            runs_dir = Path(tmp) / "artifacts" / "real-device-runs"
            bundles = [p for p in runs_dir.iterdir() if p.is_dir() and p.name != "_preflight"]
            self.assertEqual(len(bundles), 1)
            bundle = bundles[0]
            manifest = json.loads((bundle / "manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["status"], "aborted")
            self.assertIn("locked_screen", manifest["abort_reason"])
            ledger = [json.loads(l) for l in (bundle / "ledger.jsonl").read_text(encoding="utf-8").splitlines() if l.strip()]
            self.assertEqual(ledger[0]["event"], "preflight_failed")
            report = json.loads((bundle / "report.json").read_text(encoding="utf-8"))
            self.assertEqual(report["coverage_summary"]["attempted"], 0)
            self.assertEqual(report["coverage_summary"]["blocked"], len(load_inventory().items))
            self.assertTrue(any(b["reason"] == "aborted_before_execution" for b in report["blind_spots"]))
            self.assertEqual(validate_bundle_contract(bundle, load_inventory().items), [])
            self.assertIn("locked_screen", (bundle / "REPORT.md").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
