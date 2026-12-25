"""ADB/Android CLI device transport, preflight, safe input, baselines, cleanup."""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shlex
import shutil
import subprocess
import time
from typing import Any, Callable
import uuid

from . import PACK_VERSION
from .layout import LayoutSnapshot, parse_layout
from .models import (
    CleanupAction, DeviceStateBaseline, KeyName, PreActionGateResult,
    SystemSurfaceProcedure,
)


def now_iso() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="milliseconds")


class DeviceError(RuntimeError):
    pass


class SafetyViolation(RuntimeError):
    def __init__(self, reason: str, detail: str = ""):
        self.reason = reason
        super().__init__(f"{reason}: {detail}" if detail else reason)


@dataclass
class CompletedResult:
    returncode: int
    stdout: Any
    stderr: str

    @property
    def text(self) -> str:
        if isinstance(self.stdout, bytes):
            return self.stdout.decode("utf-8", errors="replace")
        return str(self.stdout or "")


class SubprocessRunner:
    def run(self, cmd: list[str], timeout: float | None = None, binary: bool = False) -> CompletedResult:
        try:
            proc = subprocess.run(
                cmd,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                timeout=timeout,
                check=False,
            )
        except FileNotFoundError as exc:
            raise DeviceError(f"command not found: {cmd[0]}: {exc}") from exc
        except subprocess.TimeoutExpired as exc:
            raise DeviceError(f"command timed out after {timeout}s: {' '.join(cmd[:3])}") from exc
        stdout = proc.stdout if binary else proc.stdout.decode("utf-8", errors="replace")
        stderr = proc.stderr.decode("utf-8", errors="replace") if isinstance(proc.stderr, bytes) else str(proc.stderr or "")
        return CompletedResult(proc.returncode, stdout, stderr)


def read_local_properties(repo_root: str | Path | None = None) -> dict[str, str]:
    root = Path(repo_root) if repo_root else Path.cwd()
    path = root / "local.properties"
    out: dict[str, str] = {}
    if path.is_file():
        for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            key, value = line.split("=", 1)
            out[key.strip()] = value.strip().replace("\\\\", "\\")
    return out


def resolve_adb(explicit: str | None = None, repo_root: str | Path | None = None) -> str:
    candidates: list[str] = []
    if explicit:
        if Path(explicit).is_file():
            return explicit
        raise DeviceError(f"explicit adb executable not found: {explicit}")
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(env_key):
            candidates.append(str(Path(os.environ[env_key]) / "platform-tools" / "adb.exe"))
            candidates.append(str(Path(os.environ[env_key]) / "platform-tools" / "adb"))
    props = read_local_properties(repo_root)
    if props.get("sdk.dir"):
        candidates.append(str(Path(props["sdk.dir"]) / "platform-tools" / "adb.exe"))
        candidates.append(str(Path(props["sdk.dir"]) / "platform-tools" / "adb"))
    local_appdata = os.environ.get("LOCALAPPDATA")
    if local_appdata:
        candidates.append(str(Path(local_appdata) / "Android" / "Sdk" / "platform-tools" / "adb.exe"))
        candidates.append(str(Path(local_appdata) / "Android" / "Sdk" / "platform-tools" / "adb"))
    found = shutil.which("adb")
    if found:
        candidates.append(found)
    for candidate in candidates:
        if candidate and Path(candidate).is_file():
            return candidate
    raise DeviceError("adb executable not found; pass --adb or set ANDROID_HOME/local.properties")


def resolve_android_cli(explicit: str | None = None) -> str:
    candidates: list[str] = []
    if explicit:
        if Path(explicit).is_file():
            return explicit
        raise DeviceError(f"explicit android CLI executable not found: {explicit}")
    found = shutil.which("android")
    if found:
        candidates.append(found)
    local_appdata = os.environ.get("LOCALAPPDATA")
    if local_appdata:
        candidates.append(str(Path(local_appdata) / "AndroidCLI" / "android.exe"))
    for candidate in candidates:
        if candidate and Path(candidate).is_file():
            return candidate
    raise DeviceError("android CLI executable not found; pass --android-cli")


def _parse_devices(output: str) -> list[dict[str, Any]]:
    devices: list[dict[str, Any]] = []
    for line in output.splitlines():
        line = line.strip()
        if not line or line.startswith("List of devices") or line.startswith("*"):
            continue
        parts = line.split()
        if len(parts) < 2:
            continue
        serial, state = parts[0], parts[1]
        details: dict[str, str] = {}
        for token in parts[2:]:
            if ":" in token:
                k, v = token.split(":", 1)
                details[k] = v
        devices.append({"serial": serial, "state": state, "details": details, "raw": line})
    return devices


def _extract_int(pattern: str, text: str, default: int = 0) -> int:
    m = re.search(pattern, text)
    return int(m.group(1)) if m else default


def _extract_float(pattern: str, text: str, default: float = 0.0) -> float:
    m = re.search(pattern, text)
    return float(m.group(1)) if m else default


@dataclass
class PreflightResult:
    ok: bool
    reasons: list[str]
    serial: str = ""
    device_environment: dict[str, Any] = field(default_factory=dict)
    app_build: dict[str, Any] = field(default_factory=dict)
    tool_versions: dict[str, Any] = field(default_factory=dict)
    recording_size: str = ""
    recording_probe: dict[str, Any] = field(default_factory=dict)
    layout_probe: dict[str, Any] = field(default_factory=dict)
    fixture_probe: dict[str, Any] = field(default_factory=dict)
    preflight_path: str = ""
    warnings: list[str] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "ok": self.ok,
            "reasons": self.reasons,
            "serial": self.serial,
            "device_environment": self.device_environment,
            "app_build": self.app_build,
            "tool_versions": self.tool_versions,
            "recording_size": self.recording_size,
            "recording_probe": self.recording_probe,
            "layout_probe": self.layout_probe,
            "fixture_probe": self.fixture_probe,
            "preflight_path": self.preflight_path,
            "warnings": self.warnings,
        }


class DeviceTransport:
    def __init__(self, runner: Any | None = None, adb_path: str = "adb",
                 android_cli_path: str = "android", serial: str = "",
                 package: str = ""):
        self.runner = runner or SubprocessRunner()
        self.adb_path = adb_path
        self.android_cli_path = android_cli_path
        self.serial = serial
        self.package = package
        self.command_log: list[list[str]] = []

    # ---- low-level command builders ----
    def adb_cmd(self, args: list[str]) -> list[str]:
        base = [self.adb_path]
        if self.serial:
            base += ["-s", self.serial]
        return base + list(args)

    def android_cmd(self, args: list[str]) -> list[str]:
        base = [self.android_cli_path] + list(args)
        command = next((arg for arg in args if not arg.startswith("-")), "")
        if self.serial and command != "analyze" and "--version" not in args:
            base.append(f"--device={self.serial}")
        return base

    def adb(self, args: list[str], timeout: float | None = 20, binary: bool = False,
            check: bool = True) -> CompletedResult:
        cmd = self.adb_cmd(args)
        self.command_log.append(cmd)
        result = self.runner.run(cmd, timeout=timeout, binary=binary)
        if check and result.returncode != 0:
            raise DeviceError(f"adb command failed ({result.returncode}): {' '.join(args[:3])}: {result.stderr or result.text}")
        return result

    def android(self, args: list[str], timeout: float | None = 20, check: bool = False) -> CompletedResult:
        cmd = self.android_cmd(args)
        self.command_log.append(cmd)
        result = self.runner.run(cmd, timeout=timeout, binary=False)
        if check and result.returncode != 0:
            raise DeviceError(f"android command failed ({result.returncode}): {' '.join(args[:3])}: {result.stderr or result.text}")
        return result

    def shell(self, args: list[str] | str, timeout: float | None = 20, binary: bool = False,
              check: bool = True) -> CompletedResult:
        shell_args = args if isinstance(args, list) else [args]
        return self.adb(["shell", *shell_args], timeout=timeout, binary=binary, check=check)

    def shell_text(self, args: list[str] | str, timeout: float | None = 20, check: bool = True) -> str:
        return self.shell(args, timeout=timeout, check=check).text

    def exec_out(self, args: list[str], timeout: float | None = 20, check: bool = True) -> bytes:
        result = self.adb(["exec-out", *args], timeout=timeout, binary=True, check=check)
        out = result.stdout
        if isinstance(out, str):
            return out.encode("utf-8")
        return bytes(out or b"")

    # ---- device enumeration ----
    def list_devices(self) -> list[dict[str, Any]]:
        result = self.adb(["devices", "-l"], check=True)
        return _parse_devices(result.text)

    # ---- basic shell wrappers ----
    def getprop(self, name: str) -> str:
        return self.shell_text(["getprop", name]).strip()

    def dumpsys(self, service: str) -> str:
        return self.shell_text(["dumpsys", service], timeout=25)

    def settings_get(self, namespace: str, key: str) -> str:
        return self.shell_text(["settings", "get", namespace, key]).strip()

    def settings_put(self, namespace: str, key: str, value: Any) -> None:
        self.shell(["settings", "put", namespace, key, str(value)])

    def device_state(self) -> dict[str, Any]:
        window = self.dumpsys("window")
        power = self.dumpsys("power")
        wake = re.search(r"mWakefulness=(\w+)", power)
        if wake:
            awake = wake.group(1) == "Awake"
        else:
            awake = bool(re.search(r"mAwake=true", window + "\n" + power))
        keyguard = bool(re.search(r"isKeyguardShowing=true", window))
        focused = ""
        m = re.search(r"mCurrentFocus=Window\{\S+\s+u\d+\s+([^\s}/]+)", window)
        if m:
            focused = m.group(1)
        return {"awake": awake, "keyguard_showing": keyguard, "focused_package": focused, "raw_checked": True}

    def wake_and_dismiss_keyguard(self) -> None:
        self.shell(["input", "keyevent", "KEYCODE_WAKEUP"], check=False)
        self.shell(["wm", "dismiss-keyguard"], check=False)

    def layout_raw(self) -> str:
        last_error: Exception | None = None
        for attempt in range(2):
            try:
                result = self.android(["layout", "--flat", "--full"], timeout=15)
                if result.returncode == 0 and result.text.strip():
                    return result.text
                last_error = DeviceError(f"android layout failed: {result.stderr or result.text}")
            except DeviceError as exc:
                last_error = exc
            if attempt == 0:
                time.sleep(0.5)
        raise last_error or DeviceError("android layout failed")

    def layout_snapshot(self) -> LayoutSnapshot:
        raw = self.layout_raw()
        return parse_layout(raw)

    def screenshot_png(self) -> bytes:
        return self.exec_out(["screencap", "-p"], timeout=25)

    def package_info(self, package: str) -> dict[str, Any]:
        dump = self.dumpsys("package")
        return parse_package_dump(dump, package)

    def inspect_apk(self, apk_path: str | Path) -> dict[str, Any]:
        path = Path(apk_path)
        if not path.is_file():
            raise DeviceError(f"APK not found: {path}")
        sha = hashlib.sha256(path.read_bytes()).hexdigest()
        info: dict[str, Any] = {"apk_path": str(path), "apk_sha256": sha, "apk_bytes": path.stat().st_size}
        result = self.android(["analyze", "--format=json", str(path)], timeout=90)
        parsed: Any = None
        if result.returncode == 0 and result.text.strip():
            try:
                parsed = json.loads(result.text)
            except Exception:
                start = result.text.find("{")
                if start >= 0:
                    try:
                        parsed = json.loads(result.text[start:])
                    except Exception:
                        parsed = None
        if parsed is not None:
            found = _find_apk_metadata(parsed)
            info.update(found)
        if "package_name" not in info or not info.get("package_name"):
            # fallback via aapt in SDK build-tools
            aapt = _find_aapt(str(path))
            if aapt:
                res = self.runner.run([aapt, "dump", "badging", str(path)], timeout=30)
                if res.returncode == 0:
                    text = res.text
                    m = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'", text)
                    if m:
                        info["package_name"] = m.group(1)
                        info["version_code"] = int(m.group(2))
                        info["version_name"] = m.group(3)
        return info

    def list_packages(self, third_party_only: bool = True) -> list[str]:
        args = ["pm", "list", "packages"]
        if third_party_only:
            args.append("-3")
        out = self.shell_text(args)
        return [line.split(":", 1)[1].strip() for line in out.splitlines() if line.startswith("package:")]

    def is_app_installed(self, package: str) -> bool:
        out = self.shell_text(["pm", "list", "packages", package], check=False)
        return f"package:{package}" in out

    def force_stop(self, package: str) -> None:
        self.shell(["am", "force-stop", package], check=False)

    def clear_data(self, package: str) -> None:
        res = self.shell(["pm", "clear", package], check=False)
        if res.returncode != 0 or "Success" not in res.text:
            raise DeviceError(f"pm clear failed for {package}: {res.stderr or res.text}")

    def install_apk(self, apk_path: str | Path) -> None:
        res = self.adb(["install", "-r", "-t", str(apk_path)], timeout=120, check=False)
        if res.returncode != 0 or "Success" not in res.text:
            raise DeviceError(f"apk install failed: {res.stderr or res.text}")

    def launch_app(self, package: str) -> None:
        res = self.shell(["monkey", "-p", package, "-c", "android.intent.category.LAUNCHER", "1"], check=False)
        if res.returncode != 0:
            raise DeviceError(f"app launch failed: {res.stderr or res.text}")

    def permission_states(self, package: str) -> dict[str, str]:
        dump = self.dumpsys("package")
        return parse_runtime_permissions(dump, package)

    def set_permission(self, package: str, permission: str, grant: bool) -> None:
        self.shell(["pm", "grant" if grant else "revoke", package, permission], check=False)

    def logcat_tail(self, lines: int = 200) -> str:
        res = self.shell(["logcat", "-d", "-t", str(lines)], check=False, timeout=20)
        return res.text

    def app_process_alive(self, package: str) -> bool:
        res = self.shell(["pidof", package], check=False, timeout=10)
        return bool(res.returncode == 0 and res.text.strip())

    def has_intent_handler(self, action: str, data_uri: str | None = None) -> bool:
        args = ["cmd", "package", "resolve-activity", "--brief", "-a", action]
        if data_uri:
            args += ["-d", data_uri]
        res = self.shell(args, check=False, timeout=15)
        out = (res.text or "").strip()
        if not out:
            return False
        lowered = out.lower()
        if "no activity" in lowered or "not found" in lowered or "error" in lowered or res.returncode != 0:
            return False
        return any(line.strip().startswith(("package:", "com.", "android")) or "." in line.strip() for line in out.splitlines())

    # ---- reverse port ----
    def add_reverse(self, port: int) -> None:
        self.adb(["reverse", f"tcp:{port}", f"tcp:{port}"])

    def remove_reverse(self, port: int) -> None:
        self.adb(["reverse", "--remove", f"tcp:{port}"], check=False)

    def list_reverse(self) -> list[str]:
        res = self.adb(["reverse", "--list"], check=False)
        if res.returncode != 0:
            return []
        return [line.strip() for line in res.text.splitlines() if line.strip()]

    # ---- screenrecord primitives ----
    def start_screenrecord(self, remote_path: str, size: str, bitrate: int = 4000000) -> int:
        cmd = (f"screenrecord --time-limit 0 --bit-rate {int(bitrate)} --size {size} {remote_path} "
               ">/dev/null 2>&1 & echo $!")
        out = self.shell_text(cmd, timeout=15)
        numbers = re.findall(r"\d+", out)
        if not numbers:
            raise DeviceError(f"failed to start screenrecord: {out}")
        return int(numbers[-1])

    def screenrecord_alive(self, pid: int) -> bool:
        out = self.shell_text(["ps", "-p", str(pid)], check=False)
        return str(pid) in out and "screenrecord" in out

    def stop_screenrecord(self, pid: int, wait_seconds: float = 4.0) -> bool:
        self.shell(["kill", "-2", str(pid)], check=False)
        deadline = time.monotonic() + wait_seconds
        while time.monotonic() < deadline:
            if not self.screenrecord_alive(pid):
                return True
            time.sleep(0.1)
        self.shell(["kill", "-9", str(pid)], check=False)
        return False

    def pull_file(self, remote_path: str, local_path: str | Path) -> None:
        local = Path(local_path)
        local.parent.mkdir(parents=True, exist_ok=True)
        res = self.adb(["pull", remote_path, str(local)], timeout=60, check=False)
        if res.returncode != 0 or not local.is_file():
            raise DeviceError(f"adb pull failed for {remote_path}: {res.stderr or res.text}")

    def delete_remote(self, remote_path: str) -> None:
        self.shell(["rm", "-f", remote_path], check=False)

    def list_remote_temp_files(self, pattern: str = "/sdcard/oops_*") -> list[str]:
        out = self.shell_text(f"ls {pattern} 2>/dev/null", check=False)
        return [line.strip() for line in out.splitlines() if line.strip()]

    def probe_screenrecord(self, size: str, work_dir: str | Path) -> dict[str, Any]:
        remote = f"/sdcard/oops_probe_{uuid.uuid4().hex[:8]}.mp4"
        local = Path(work_dir) / "screenrecord_probe.mp4"
        result: dict[str, Any] = {"size": size, "remote": remote, "ok": False, "detail": ""}
        try:
            for attempt in range(2):
                try:
                    self.device_wake_for_probe()
                    cmd = (f"screenrecord --time-limit 1 --bit-rate 4000000 --size {size} {remote} "
                           ">/dev/null 2>&1; sleep 0.4; echo done")
                    self.shell(cmd, timeout=20, check=False)
                    self.pull_file(remote, local)
                    data = local.read_bytes() if local.is_file() else b""
                    result["bytes"] = len(data)
                    result["has_ftyp"] = b"ftyp" in data[:64]
                    if len(data) > 0 and b"ftyp" in data[:64]:
                        result["ok"] = True
                        result["detail"] = "valid mp4 probe"
                        break
                    result["detail"] = f"empty or invalid MP4 probe (attempt {attempt + 1})"
                except Exception as exc:
                    result["detail"] = str(exc)
                finally:
                    self.delete_remote(remote)
                    try:
                        if local.is_file():
                            local.unlink()
                    except OSError:
                        pass
                time.sleep(0.3)
        finally:
            pass
        return result

    def device_wake_for_probe(self) -> None:
        try:
            res = self.shell("dumpsys power | grep mWakefulness", check=False, timeout=10)
            if "Awake" not in res.text:
                self.wake_and_dismiss_keyguard()
                time.sleep(0.5)
        except Exception:
            pass

    # ---- gated input primitives ----
    def _require_gate(self, gate: PreActionGateResult | None, allowed_packages: list[str] | None = None) -> None:
        if gate is None:
            raise SafetyViolation("gate_missing", "input requires a PreActionGateResult")
        if not gate.passed:
            raise SafetyViolation("gate_failed", gate.failure_reason or "pre-action gate failed")
        if allowed_packages is not None and not allowed_packages:
            raise SafetyViolation("no_allowed_package", "no foreground package confirmed")

    def _check_region(self, points: list[tuple[int, int]], region_bounds: list[int] | None,
                      semantic_target: bool = False) -> None:
        if semantic_target:
            if region_bounds:
                x1, y1, x2, y2 = region_bounds
                for x, y in points:
                    if not (x1 <= x <= x2 and y1 <= y <= y2):
                        raise SafetyViolation("coordinate_outside_region", f"point ({x},{y}) outside region {region_bounds}")
            return
        if not region_bounds:
            raise SafetyViolation("coordinate_not_allowed", "coordinate input requires allow_coordinate_region")
        x1, y1, x2, y2 = region_bounds
        for x, y in points:
            if not (x1 <= x <= x2 and y1 <= y <= y2):
                raise SafetyViolation("coordinate_outside_region", f"point ({x},{y}) outside region {region_bounds}")

    def tap(self, x: int, y: int, gate: PreActionGateResult | None,
            region_bounds: list[int] | None = None, allowed_packages: list[str] | None = None,
            semantic_target: bool = False) -> None:
        self._require_gate(gate, allowed_packages)
        self._check_region([(x, y)], region_bounds, semantic_target)
        self.shell(["input", "tap", str(x), str(y)])

    def long_press(self, x: int, y: int, duration_ms: int, gate: PreActionGateResult | None,
                   region_bounds: list[int] | None = None, allowed_packages: list[str] | None = None,
                   semantic_target: bool = False) -> None:
        self._require_gate(gate, allowed_packages)
        self._check_region([(x, y)], region_bounds, semantic_target)
        self.shell(["input", "swipe", str(x), str(y), str(x), str(y), str(duration_ms or 700)])

    def swipe(self, x1: int, y1: int, x2: int, y2: int, duration_ms: int,
              gate: PreActionGateResult | None, region_bounds: list[int] | None = None,
              allowed_packages: list[str] | None = None, semantic_target: bool = False) -> None:
        self._require_gate(gate, allowed_packages)
        self._check_region([(x1, y1), (x2, y2)], region_bounds, semantic_target)
        self.shell(["input", "swipe", str(x1), str(y1), str(x2), str(y2), str(duration_ms)])

    def drag_path(self, path: list[list[int]], duration_ms: int, gate: PreActionGateResult | None,
                  region_bounds: list[int] | None = None, allowed_packages: list[str] | None = None,
                  semantic_target: bool = False) -> None:
        self._require_gate(gate, allowed_packages)
        if len(path) < 2:
            raise SafetyViolation("invalid_path", "drag requires at least two points")
        self._check_region([(int(p[0]), int(p[1])) for p in path], region_bounds, semantic_target)
        step_duration = max(100, int(duration_ms / (len(path) - 1)))
        for a, b in zip(path, path[1:]):
            self.shell(["input", "swipe", str(a[0]), str(a[1]), str(b[0]), str(b[1]), str(step_duration)])

    def type_text(self, text: str, gate: PreActionGateResult | None,
                  allowed_packages: list[str] | None = None) -> None:
        self._require_gate(gate, allowed_packages)
        if any(ord(ch) > 127 for ch in text):
            raise SafetyViolation("non_ascii_text", "type_text only supports deterministic ASCII text")
        if re.search(r"[^A-Za-z0-9 ._:/?=&%+@~-]", text):
            raise SafetyViolation("unsupported_text_chars", f"unsafe text input {text!r}")
        # `adb shell input text` replaces every "%s" substring with a space, so literal "%s"
        # (e.g. the custom search-engine URL placeholder) must be emitted across two invocations:
        # a chunk ending with "%" followed by a chunk beginning with "s".
        pieces = text.split("%s")
        for idx, piece in enumerate(pieces):
            encoded = piece.replace(" ", "%s")
            if idx > 0:
                encoded = "s" + encoded
            if idx < len(pieces) - 1:
                encoded = encoded + "%"
            if encoded:
                self.shell_text(f"input text {shlex.quote(encoded)}")

    def press_key(self, key: str, gate: PreActionGateResult | None,
                  allowed_packages: list[str] | None = None) -> None:
        self._require_gate(gate, allowed_packages)
        mapping = {"back": "KEYCODE_BACK", "enter": "KEYCODE_ENTER", "delete": "KEYCODE_DEL", "tab": "KEYCODE_TAB"}
        if key not in mapping:
            raise SafetyViolation("forbidden_key", f"key '{key}' is not an allowed app key")
        self.shell(["input", "keyevent", mapping[key]])

    def system_surface_tap(self, x: int, y: int, procedure: SystemSurfaceProcedure,
                           surface_package: str, gate: PreActionGateResult | None) -> None:
        self._require_gate(gate, [surface_package])
        if surface_package not in procedure.allowed_packages:
            raise SafetyViolation("undeclared_surface_package", surface_package)
        self.shell(["input", "tap", str(x), str(y)])


def parse_package_dump(dump: str, package: str) -> dict[str, Any]:
    # Restrict to the package section when possible.
    idx = dump.find(f"Package [{package}]")
    section = dump[idx:] if idx >= 0 else dump
    version_name = ""
    version_code = 0
    first_install = None
    last_update = None
    target_sdk = 0
    debuggable = False
    if idx >= 0:
        m = re.search(r"versionName=([^\s]+)", section)
        if m:
            version_name = m.group(1)
        m = re.search(r"versionCode=(\d+)", section)
        if m:
            version_code = int(m.group(1))
        m = re.search(r"firstInstallTime=([^\n]+)", section)
        if m:
            first_install = m.group(1).strip()
        m = re.search(r"lastUpdateTime=([^\n]+)", section)
        if m:
            last_update = m.group(1).strip()
        m = re.search(r"targetSdk=(\d+)", section)
        if m:
            target_sdk = int(m.group(1))
        debuggable = bool(re.search(r"\bDEBUGGABLE\b", section))
    return {
        "package_name": package,
        "installed": idx >= 0,
        "version_name": version_name,
        "version_code": version_code,
        "first_install_time": first_install,
        "last_update_time": last_update,
        "debuggable": debuggable,
        "target_sdk": target_sdk,
    }


def parse_runtime_permissions(dump: str, package: str) -> dict[str, str]:
    idx = dump.find(f"Package [{package}]")
    section = dump[idx:] if idx >= 0 else dump
    perms: dict[str, str] = {}
    pattern = re.compile(r"runtime permissions:\s*(.*?)(?:\n\s*\n|\Z)", re.S)
    blocks = pattern.findall(section)
    source = "\n".join(blocks) if blocks else section
    for m in re.finditer(r"(android\.permission\.[A-Za-z0-9_]+):\s*granted=(true|false)", source):
        perms[m.group(1)] = m.group(2)
    if not perms:
        for m in re.finditer(r"(android\.permission\.[A-Za-z0-9_]+):\s*granted=(true|false)", section):
            perms[m.group(1)] = m.group(2)
    return perms


def _find_apk_metadata(data: Any) -> dict[str, Any]:
    found: dict[str, Any] = {}
    wanted = {
        "package": "package_name", "package_name": "package_name", "packageName": "package_name",
        "versionName": "version_name", "version_name": "version_name",
        "versionCode": "version_code", "version_code": "version_code",
        "minSdk": "min_sdk", "targetSdk": "target_sdk", "target_sdk": "target_sdk",
    }

    def walk(obj: Any) -> None:
        if isinstance(obj, dict):
            for k, v in obj.items():
                key = wanted.get(k)
                if key and not isinstance(v, (dict, list)) and key not in found:
                    if key == "version_code":
                        try:
                            found[key] = int(v)
                        except (TypeError, ValueError):
                            pass
                    elif key == "package_name" and isinstance(v, str) and "." in v:
                        found[key] = v
                    elif key in ("version_name",) and isinstance(v, str):
                        found[key] = v
                    elif key in ("min_sdk", "target_sdk"):
                        try:
                            found[key] = int(v)
                        except (TypeError, ValueError):
                            pass
                if isinstance(v, (dict, list)):
                    walk(v)
        elif isinstance(obj, list):
            for item in obj:
                walk(item)

    walk(data)
    return found


def _find_aapt(apk_path: str) -> str | None:
    sdk_root = None
    for env in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        if os.environ.get(env):
            sdk_root = Path(os.environ[env])
            break
    if sdk_root is None:
        return None
    build_tools = sdk_root / "build-tools"
    if not build_tools.is_dir():
        return None
    for version_dir in sorted(build_tools.iterdir(), reverse=True):
        for name in ("aapt2.exe", "aapt.exe", "aapt2", "aapt"):
            candidate = version_dir / name
            if candidate.is_file():
                return str(candidate)
    return None


def choose_recording_size(width: int, height: int) -> str:
    if width <= 0 or height <= 0:
        return "542x1206"
    max_w = min(width, 542)
    w = max(2, max_w - (max_w % 2))
    h = int(round(w * height / width))
    if h % 2:
        h -= 1
    h = max(2, h)
    return f"{w}x{h}"


def run_preflight(device: DeviceTransport, package: str, apk_path: str | None = None,
                  repo_root: str | Path | None = None, fixture_probe: bool = True,
                  allow_wake: bool = True) -> PreflightResult:
    reasons: list[str] = []
    warnings: list[str] = []
    result = PreflightResult(ok=False, reasons=reasons)
    if not package:
        reasons.append("package_required")
        return result
    device.package = package
    try:
        result.tool_versions = {
            "python": platform.python_version(),
            "adb_version": _safe_tool_line(device, ["version"]),
            "android_cli_version": _safe_android_version(device),
            "pack_version": PACK_VERSION,
        }
        try:
            import PIL
            result.tool_versions["pillow"] = getattr(PIL, "__version__", "unknown")
        except Exception as exc:
            reasons.append(f"pillow_unavailable: {exc}")
    except Exception as exc:
        warnings.append(f"tool_metadata_partial: {exc}")

    # 1. Device selection & physical check
    try:
        devices = device.list_devices()
    except Exception as exc:
        reasons.append(f"adb_error: {exc}")
        return result
    ready = [d for d in devices if d["state"] == "device"]
    if not device.serial:
        if len(ready) == 1:
            device.serial = ready[0]["serial"]
        elif len(ready) == 0:
            reasons.append("no_connected_device")
            return result
        else:
            reasons.append("multiple_devices_without_selection")
            return result
    chosen = next((d for d in ready if d["serial"] == device.serial), None)
    if chosen is None:
        states = {d["serial"]: d["state"] for d in devices}
        state = states.get(device.serial, "missing")
        reasons.append(f"device_not_ready:{state}")
        return result
    if chosen["serial"].startswith("emulator-") or chosen["details"].get("product", "").startswith("sdk"):
        reasons.append("emulator_not_allowed")
    result.serial = device.serial

    # 2. Device environment
    try:
        env = collect_device_environment(device)
        result.device_environment = env
    except Exception as exc:
        reasons.append(f"device_environment_failed: {exc}")
        env = {}
    if env.get("is_emulator"):
        reasons.append("emulator_not_allowed")

    # 3. Awake & unlocked
    try:
        state = device.device_state()
        if (not state.get("awake") or state.get("keyguard_showing")) and allow_wake:
            device.wake_and_dismiss_keyguard()
            time.sleep(0.6)
            device.wake_and_dismiss_keyguard()
            time.sleep(0.6)
            state = device.device_state()
        result.device_environment["awake"] = state.get("awake")
        result.device_environment["keyguard_showing"] = state.get("keyguard_showing")
        if not state.get("awake"):
            reasons.append("device_asleep")
        if state.get("keyguard_showing"):
            reasons.append("locked_screen")
    except Exception as exc:
        reasons.append(f"device_state_failed: {exc}")

    # 4. UI layout probe
    try:
        snapshot = device.layout_snapshot()
        result.layout_probe = {
            "ok": True,
            "focused_package": snapshot.focused_package,
            "window_count": len(snapshot.windows),
            "windows": [w.package for w in snapshot.windows][:10],
        }
    except Exception as exc:
        reasons.append(f"layout_probe_failed: {exc}")
        result.layout_probe = {"ok": False, "error": str(exc)}

    # 5. Build / package verification
    try:
        if not result.device_environment.get("resolution_px"):
            # fallback from layout window if wm size parsing failed
            pass
        if apk_path:
            apk_info = device.inspect_apk(apk_path)
            apk_pkg = apk_info.get("package_name")
            if apk_pkg and apk_pkg != package:
                reasons.append(f"apk_package_mismatch:{apk_pkg}!={package}")
            if not apk_info.get("version_name") or not apk_info.get("version_code"):
                warnings.append("apk_metadata_incomplete")
            device.install_apk(apk_path)
            result.app_build.update({
                "package_name": package,
                "version_name": apk_info.get("version_name", ""),
                "version_code": apk_info.get("version_code", 0),
                "apk_path": str(apk_path),
                "apk_sha256": apk_info.get("apk_sha256"),
                "target_sdk": apk_info.get("target_sdk", 0),
            })
        info = device.package_info(package)
        if not info.get("installed"):
            reasons.append("package_not_installed")
        else:
            result.app_build.setdefault("package_name", package)
            result.app_build.setdefault("version_name", info.get("version_name", ""))
            result.app_build.setdefault("version_code", info.get("version_code", 0))
            result.app_build.setdefault("target_sdk", info.get("target_sdk", 0))
            result.app_build["first_install_time"] = info.get("first_install_time")
            result.app_build["last_update_time"] = info.get("last_update_time")
            result.app_build["debuggable"] = info.get("debuggable", False)
            if apk_path:
                if result.app_build.get("version_name") != info.get("version_name"):
                    reasons.append("installed_version_mismatch")
                if result.app_build.get("version_code") != info.get("version_code"):
                    reasons.append("installed_version_code_mismatch")
    except Exception as exc:
        reasons.append(f"app_build_check_failed: {exc}")

    # 6. Recording probe + even/aspect-matched size
    try:
        resolution = result.device_environment.get("resolution_px") or [1084, 2412]
        size = choose_recording_size(int(resolution[0]), int(resolution[1]))
        result.recording_size = size
        probe = device.probe_screenrecord(size, Path.cwd())
        result.recording_probe = probe
        if not probe.get("ok"):
            reasons.append(f"screenrecord_probe_failed: {probe.get('detail')}")
    except Exception as exc:
        reasons.append(f"screenrecord_probe_failed: {exc}")

    # 7. Disk space & fixture/reverse probe
    try:
        usage = shutil.disk_usage(Path(repo_root) if repo_root else Path.cwd())
        free_mb = usage.free // (1024 * 1024)
        result.fixture_probe["free_disk_mb"] = free_mb
        if free_mb < 64:
            reasons.append("insufficient_disk_space")
    except Exception as exc:
        warnings.append(f"disk_probe_failed: {exc}")

    if fixture_probe:
        from .fixtures.server import FixtureServer
        server = FixtureServer(port=0)
        try:
            port = server.start()
            server.health()
            device.add_reverse(port)
            listed = device.list_reverse()
            device.remove_reverse(port)
            result.fixture_probe.update({
                "ok": True,
                "port": port,
                "reverse_added": True,
                "reverse_listed": any(str(port) in line for line in listed),
            })
        except Exception as exc:
            result.fixture_probe.update({"ok": False, "error": str(exc)})
            reasons.append(f"fixture_reverse_probe_failed: {exc}")
        finally:
            try:
                server.stop()
            except Exception:
                pass
    result.ok = not reasons
    return result


def _safe_tool_line(device: DeviceTransport, args: list[str]) -> str:
    try:
        res = device.adb(args, timeout=10, check=False)
        return (res.text.splitlines() or [""])[0].strip()
    except Exception:
        return ""


def _safe_android_version(device: DeviceTransport) -> str:
    try:
        res = device.android(["--version"], timeout=10, check=False)
        return (res.text.splitlines() or [""])[0].strip()
    except Exception:
        return ""


def collect_device_environment(device: DeviceTransport) -> dict[str, Any]:
    manufacturer = device.getprop("ro.product.manufacturer")
    model = device.getprop("ro.product.model")
    release = device.getprop("ro.build.version.release")
    sdk_int = _extract_int(r"(\d+)", device.getprop("ro.build.version.sdk"), 0)
    fingerprint = device.getprop("ro.build.fingerprint")
    locale = device.getprop("persist.sys.locale") or device.getprop("ro.product.locale") or "en-US"
    wm_size = device.shell_text(["wm", "size"], check=False)
    wm_density = device.shell_text(["wm", "density"], check=False)
    m = re.search(r"(\d+)x(\d+)", wm_size)
    resolution = [int(m.group(1)), int(m.group(2))] if m else [0, 0]
    density = _extract_int(r"(\d+)", wm_density, 0)
    font_scale_raw = device.settings_get("system", "font_scale")
    try:
        font_scale = float(font_scale_raw)
    except ValueError:
        font_scale = 1.0
    rotation_raw = device.settings_get("system", "user_rotation")
    try:
        rotation = int(rotation_raw)
    except ValueError:
        rotation = 0
    qemu = device.getprop("ro.kernel.qemu") == "1"
    features = device.shell_text(["pm", "list", "features"], check=False)
    capabilities: list[str] = []
    feature_map = {
        "android.hardware.camera": "camera",
        "android.hardware.microphone": "microphone",
        "android.hardware.location": "location",
    }
    for feature, name in feature_map.items():
        if feature in features:
            capabilities.append(name)
    network = device.shell_text(["dumpsys", "connectivity"], check=False)
    online = bool(re.search(r"(ActiveNetwork|CONNECTED|IS_AVAILABLE)", network))
    return {
        "serial": device.serial,
        "manufacturer": manufacturer,
        "model": model,
        "android_release": release,
        "sdk_int": sdk_int,
        "build_fingerprint": fingerprint,
        "locale": locale,
        "resolution_px": resolution,
        "density_dpi": density,
        "font_scale": font_scale,
        "rotation": rotation,
        "network_state": "online" if online else "unknown",
        "available_capabilities": capabilities,
        "is_emulator": qemu or device.serial.startswith("emulator-"),
    }

from .cleanup import CleanupController  # noqa: E402,F401
