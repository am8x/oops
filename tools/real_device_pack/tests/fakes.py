"""Shared fakes, fixtures, and helpers for device-free pack unit tests."""

from __future__ import annotations

import io
import json
from pathlib import Path
import tempfile
from typing import Any, Callable

from PIL import Image

from ..device import CompletedResult, DeviceError, SafetyViolation
from ..models import PreActionGateResult, SystemSurfaceProcedure


def make_png(width: int = 540, height: int = 1206, color: tuple[int, int, int] = (30, 136, 229)) -> bytes:
    image = Image.new("RGB", (width, height), color)
    buf = io.BytesIO()
    image.save(buf, format="PNG")
    return buf.getvalue()


def make_mp4(duration_ms: int = 1000) -> bytes:
    ftyp = b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00isomiso2"
    mvhd_payload = bytearray(96)
    mvhd_payload[12:16] = (1000).to_bytes(4, "big")  # timescale after version/flags/times
    mvhd_payload[16:20] = int(duration_ms).to_bytes(4, "big")
    mvhd = (8 + len(mvhd_payload)).to_bytes(4, "big") + b"mvhd" + bytes(mvhd_payload)
    mdat = (8 + 8).to_bytes(4, "big") + b"mdat" + b"\x00" * 8
    return ftyp + mvhd + mdat


def layout_node(text: str = "", desc: str = "", resource_id: str = "",
                cls: str = "android.widget.TextView", bounds: tuple[int, int, int, int] = (50, 400, 900, 520),
                clickable: bool = True, enabled: bool = True, hidden: bool = False,
                checked: bool = False, selected: bool = False, editable: bool = False,
                checkable: bool = False, focused: bool = False) -> dict[str, Any]:
    x1, y1, x2, y2 = bounds
    interactions = []
    if clickable:
        interactions.append("CLICKABLE")
    if clickable:
        interactions.append("FOCUSABLE")
    if checkable:
        interactions.append("CHECKABLE")
    if selected:
        interactions.append("SELECTED")
    if checked:
        interactions.append("CHECKED")
    node: dict[str, Any] = {
        "class": cls,
        "bounds": f"[{x1},{y1}][{x2},{y2}]",
        "center": f"[{(x1 + x2) // 2},{(y1 + y2) // 2}]",
        "interactions": interactions,
    }
    if resource_id:
        node["resource-id"] = resource_id
    if text:
        node["text"] = text
    if desc:
        node["content-desc"] = desc
    if hidden:
        node["hidden"] = True
    if not enabled:
        node["disabled"] = True
    if editable or "EditText" in cls:
        node["editable"] = True
    return node


def layout_json(nodes: list[dict[str, Any]], package: str, *, foreground_package: str | None = None,
                ime_visible: bool = False, width: int = 1084, height: int = 2412) -> str:
    fg = foreground_package or package
    windows: list[dict[str, Any]] = []
    if fg == package:
        windows.append({
            "window-title": "Oops",
            "package": package,
            "type": "APPLICATION",
            "active": True,
            "focused": True,
            "layer": 0,
            "bounds": f"[0,0][{width},{height}]",
            "content": nodes,
        })
    else:
        windows.append({
            "window-title": "Foreign",
            "package": fg,
            "type": "APPLICATION",
            "active": True,
            "focused": True,
            "layer": 5,
            "bounds": f"[0,0][{width},{height}]",
            "content": nodes or [layout_node(text="Foreign overlay", desc="Foreign overlay", bounds=(0, 0, width, height))],
        })
    if ime_visible:
        windows.append({
            "window-title": "InputMethod",
            "package": "com.google.android.inputmethod.latin",
            "type": "SYSTEM",
            "active": False,
            "focused": False,
            "layer": 2,
            "bounds": f"[0,1500][{width},{height}]",
            "content": [layout_node(cls="android.inputmethodservice.KeyboardView", bounds=(0, 1500, width, height), clickable=False)],
        })
    return json.dumps(windows)


HOME_NODES = [
    layout_node(text="Search or enter an address", desc="Search or enter an address",
                cls="android.widget.EditText", bounds=(60, 180, 860, 300), editable=True),
    layout_node(desc="Page options", bounds=(920, 180, 1040, 300)),
    layout_node(desc="New tab or search", bounds=(60, 330, 200, 450)),
    layout_node(text="Fixture Button", bounds=(200, 900, 800, 1040)),
]

ONBOARDING_NODES = [
    layout_node(text="The web, on mute.", bounds=(60, 700, 1020, 1000), clickable=False),
    layout_node(text="Let me in", bounds=(200, 1700, 880, 1860)),
]


class FakeDevice:
    """In-memory device implementing the DeviceTransport methods used by pack runtime."""

    def __init__(self, package: str = "com.common.oops.test"):
        self.package = package
        self.screen_size = (1084, 2412)
        self.density = 420
        self.awake = True
        self.locked = False
        self.unlock_on_wake = False
        self.disconnected = False
        self.nodes: list[dict[str, Any]] = list(HOME_NODES)
        self.foreground_package: str | None = None
        self.ime_visible = False
        self.app_alive = True
        self.fresh_state = False
        self.screen_color = (30, 136, 229)
        self.screenshot_bytes: bytes | None = None
        self.screenshot_queue: list[bytes] = []
        self.fail_screenshot = False
        self.fail_screenrecord = False
        self.corrupt_video = False
        self.parameters: dict[tuple[str, str], str] = {
            ("system", "accelerometer_rotation"): "0",
            ("system", "user_rotation"): "0",
            ("system", "font_scale"): "1.0",
            ("system", "screen_off_timeout"): "30000",
            ("global", "stay_on_while_plugged_in"): "0",
            ("secure", "default_input_method"): "com.google.android.inputmethod.latin/.LatinIME",
        }
        self.permissions = {"android.permission.CAMERA": "false"}
        self.package_version = {"version_name": "0.1.0", "version_code": 1, "installed": True}
        self.handlers = {
            ("android.intent.action.SENDTO", "mailto:test@example.com"): True,
            ("android.intent.action.SENDTO", "sms:12345"): True,
            ("android.intent.action.GET_CONTENT", None): True,
        }
        self.available_capabilities = ["camera", "microphone", "location"]
        self.reverse_mappings: set[str] = set()
        self.remote_files: set[str] = set()
        self.settings_writes: list[tuple[str, str, str]] = []
        self.commands: list[list[str]] = []
        self.inputs: list[dict[str, Any]] = []
        self.cleared_count = 0
        self.force_stops = 0
        self.launches = 0
        self.installs = 0
        self._pid = 100
        self._recording: dict[int, dict[str, Any]] = {}
        self.layout_hook: Callable[["FakeDevice"], None] | None = None
        self.on_input: Callable[["FakeDevice", str, Any], None] | None = None
        self.crash_next_input = False
        self.package_installed = True
        self.resolve_handler_false = False
        self.download_delay_done = False
        self.layout_call_count = 0

    # ---- screen setup helpers ----
    def set_home(self) -> None:
        self.fresh_state = False
        self.nodes = list(HOME_NODES)
        self.foreground_package = None
        self.ime_visible = False

    def set_onboarding(self) -> None:
        self.fresh_state = True
        self.nodes = list(ONBOARDING_NODES)
        self.foreground_package = None
        self.ime_visible = False

    def set_nodes(self, nodes: list[dict[str, Any]], *, foreground_package: str | None = None,
                  ime_visible: bool = False) -> None:
        self.nodes = list(nodes)
        if foreground_package is not None:
            self.foreground_package = foreground_package
        self.ime_visible = ime_visible

    # ---- transport-like surface ----
    def _check_connection(self) -> None:
        if self.disconnected:
            raise DeviceError("device disconnected")

    def layout_raw(self) -> str:
        self._check_connection()
        self.layout_call_count += 1
        if self.layout_hook is not None:
            self.layout_hook(self)
        fg = self.foreground_package or self.package
        return layout_json(self.nodes, self.package, foreground_package=fg, ime_visible=self.ime_visible)

    def device_state(self) -> dict[str, Any]:
        self._check_connection()
        return {
            "awake": self.awake,
            "keyguard_showing": self.locked,
            "focused_package": self.foreground_package or self.package,
            "raw_checked": True,
        }

    def wake_and_dismiss_keyguard(self) -> None:
        if self.unlock_on_wake:
            self.locked = False
        self.awake = True

    def screenshot_png(self) -> bytes:
        self._check_connection()
        if self.fail_screenshot:
            raise DeviceError("screenshot failed")
        if self.screenshot_queue:
            return self.screenshot_queue.pop(0)
        if self.screenshot_bytes is not None:
            return self.screenshot_bytes
        image = Image.new("RGB", (1084, 2412), self.screen_color)
        image.paste((255, 255, 255), (0, 0, 1084, 4))
        image.paste((10, 10, 10), (0, 1200, 1084, 1204))
        buf = io.BytesIO()
        image.save(buf, format="PNG")
        return buf.getvalue()

    def start_screenrecord(self, remote_path: str, size: str, bitrate: int = 4000000) -> int:
        self._check_connection()
        if self.fail_screenrecord:
            raise DeviceError("screenrecord unsupported")
        self._pid += 1
        pid = self._pid
        self._recording[pid] = {"remote": remote_path, "size": size, "status": "recording"}
        self.remote_files.add(remote_path)
        self.inputs.append({"type": "screenrecord_start", "pid": pid, "remote": remote_path, "size": size})
        return pid

    def stop_screenrecord(self, pid: int, wait_seconds: float = 4.0) -> bool:
        self._check_connection()
        if pid in self._recording:
            self._recording[pid]["status"] = "stopped"
            return True
        return False

    def pull_file(self, remote_path: str, local_path: str | Path) -> None:
        self._check_connection()
        if remote_path not in self.remote_files:
            raise DeviceError(f"remote file missing: {remote_path}")
        data = b"" if self.corrupt_video else make_mp4(1200)
        Path(local_path).parent.mkdir(parents=True, exist_ok=True)
        Path(local_path).write_bytes(data)

    def delete_remote(self, remote_path: str) -> None:
        self.remote_files.discard(remote_path)

    def list_remote_temp_files(self, pattern: str = "/sdcard/oops_*") -> list[str]:
        return sorted(p for p in self.remote_files if p.startswith("/sdcard/oops_"))

    def probe_screenrecord(self, size: str, work_dir: str | Path) -> dict[str, Any]:
        if self.fail_screenrecord:
            return {"size": size, "ok": False, "detail": "simulated probe failure", "bytes": 0, "has_ftyp": False}
        return {"size": size, "ok": True, "detail": "valid mp4 probe", "bytes": len(make_mp4()), "has_ftyp": True}

    def add_reverse(self, port: int) -> None:
        self.reverse_mappings.add(f"tcp:{port}")

    def remove_reverse(self, port: int) -> None:
        self.reverse_mappings.discard(f"tcp:{port}")

    def list_reverse(self) -> list[str]:
        return sorted(self.reverse_mappings)

    def settings_get(self, namespace: str, key: str) -> str:
        self._check_connection()
        return self.parameters.get((namespace, key), "")

    def settings_put(self, namespace: str, key: str, value: Any) -> None:
        self._check_connection()
        self.parameters[(namespace, key)] = str(value)
        self.settings_writes.append((namespace, key, str(value)))

    def permission_states(self, package: str) -> dict[str, str]:
        return dict(self.permissions)

    def set_permission(self, package: str, permission: str, grant: bool) -> None:
        self.permissions[permission] = "true" if grant else "false"

    def package_info(self, package: str) -> dict[str, Any]:
        return {
            "package_name": package,
            "installed": self.package_installed,
            "version_name": self.package_version.get("version_name", "0.1.0"),
            "version_code": self.package_version.get("version_code", 1),
            "first_install_time": "2026-12-24 00:00:00",
            "last_update_time": "2026-12-24 00:00:00",
            "debuggable": True,
            "target_sdk": 37,
        }

    def force_stop(self, package: str) -> None:
        self._check_connection()
        self.force_stops += 1
        self.foreground_package = "com.android.launcher"
        self.app_alive = False

    def clear_data(self, package: str) -> None:
        self._check_connection()
        self.cleared_count += 1
        self.fresh_state = True
        self.nodes = list(ONBOARDING_NODES)
        self.foreground_package = None
        self.ime_visible = False
        self.app_alive = True

    def install_apk(self, apk_path: str | Path) -> None:
        self._check_connection()
        self.installs += 1
        self.package_installed = True

    def launch_app(self, package: str) -> None:
        self._check_connection()
        self.launches += 1
        self.foreground_package = None
        self.app_alive = True
        if self.fresh_state:
            self.nodes = list(ONBOARDING_NODES)
        elif not self.nodes:
            self.nodes = list(HOME_NODES)

    def app_process_alive(self, package: str) -> bool:
        return self.app_alive

    def logcat_tail(self, lines: int = 200) -> str:
        return "E/AndroidRuntime: simulated crash log line\n" * 2

    def has_intent_handler(self, action: str, data_uri: str | None = None) -> bool:
        if self.resolve_handler_false:
            return False
        return self.handlers.get((action, data_uri), True)

    # ---- input methods ----
    def _guard(self, gate: PreActionGateResult | None, allowed_packages: list[str] | None = None) -> None:
        if gate is None or not gate.passed:
            raise SafetyViolation("gate_failed", "pre-action gate did not pass")
        if allowed_packages is not None and not allowed_packages:
            raise SafetyViolation("no_allowed_package", "no foreground package")

    def _after_input(self, kind: str, payload: Any) -> None:
        self.inputs.append({"type": kind, "payload": payload})
        if self.on_input is not None:
            self.on_input(self, kind, payload)
        if self.crash_next_input:
            self.crash_next_input = False
            self.app_alive = False
            self.foreground_package = "com.android.launcher"

    def tap(self, x: int, y: int, gate: PreActionGateResult | None, region_bounds: list[int] | None = None,
            allowed_packages: list[str] | None = None, semantic_target: bool = False) -> None:
        self._guard(gate, allowed_packages)
        if not semantic_target and not region_bounds:
            raise SafetyViolation("coordinate_not_allowed", "coordinate tap without region")
        self._after_input("tap", (x, y, semantic_target))

    def long_press(self, x: int, y: int, duration_ms: int, gate: PreActionGateResult | None,
                   region_bounds: list[int] | None = None, allowed_packages: list[str] | None = None,
                   semantic_target: bool = False) -> None:
        self._guard(gate, allowed_packages)
        if not semantic_target and not region_bounds:
            raise SafetyViolation("coordinate_not_allowed", "coordinate long_press without region")
        self._after_input("long_press", (x, y, duration_ms, semantic_target))

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int,
              gate: PreActionGateResult | None, region_bounds: list[int] | None = None,
              allowed_packages: list[str] | None = None, semantic_target: bool = False) -> None:
        self._guard(gate, allowed_packages)
        if not semantic_target and not region_bounds:
            raise SafetyViolation("coordinate_not_allowed", "coordinate swipe without region")
        self._after_input("swipe", (x1, y1, x2, y2, duration_ms, semantic_target))

    def drag_path(self, path: list[list[int]], duration_ms: int, gate: PreActionGateResult | None,
                  region_bounds: list[int] | None = None, allowed_packages: list[str] | None = None,
                  semantic_target: bool = False) -> None:
        self._guard(gate, allowed_packages)
        if not semantic_target and not region_bounds:
            raise SafetyViolation("coordinate_not_allowed", "coordinate drag without region")
        self._after_input("drag", (path, duration_ms, semantic_target))

    def type_text(self, text: str, gate: PreActionGateResult | None,
                  allowed_packages: list[str] | None = None) -> None:
        self._guard(gate, allowed_packages)
        self._after_input("type_text", text)

    def press_key(self, key: str, gate: PreActionGateResult | None,
                  allowed_packages: list[str] | None = None) -> None:
        self._guard(gate, allowed_packages)
        if key not in ("back", "enter", "delete", "tab"):
            raise SafetyViolation("forbidden_key", key)
        self._after_input("press_key", key)

    def system_surface_tap(self, x: int, y: int, procedure: SystemSurfaceProcedure,
                           surface_package: str, gate: PreActionGateResult | None) -> None:
        self._guard(gate, [surface_package])
        if surface_package not in procedure.allowed_packages:
            raise SafetyViolation("undeclared_surface_package", surface_package)
        self._after_input("system_surface_tap", (x, y, surface_package))

    def cleanup_for_baseline(self) -> None:
        pass


class FakeCommandRunner:
    """Scriptable subprocess runner used to test DeviceTransport command construction."""

    def __init__(self, responder: Callable[[list[str], bool], CompletedResult] | None = None):
        self.responder = responder
        self.calls: list[list[str]] = []

    def run(self, cmd: list[str], timeout: float | None = None, binary: bool = False) -> CompletedResult:
        self.calls.append(list(cmd))
        if self.responder is not None:
            result = self.responder(cmd, binary)
            if isinstance(result, CompletedResult):
                return result
            if isinstance(result, tuple):
                code, out, err = result
                return CompletedResult(code, out, err)
            return CompletedResult(0, result, "")
        return CompletedResult(0, "", "")


class TempDirMixin:
    def setup_tempdir(self) -> tempfile.TemporaryDirectory:
        td = tempfile.TemporaryDirectory()
        self.addCleanup(td.cleanup)
        return td
