"""Device state baseline capture and finally-safe cleanup controller."""

from __future__ import annotations

from datetime import datetime, timezone
import json
import os
from pathlib import Path
from typing import Any

from .models import CleanupAction, DeviceStateBaseline


def now_iso() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="milliseconds")


class CleanupController:
    """Records pre-mutation device state and restores it in finally with a cleanup log."""

    def __init__(self, device: DeviceTransport, package: str, log_path: str | Path | None = None,
                 apk_path: str | None = None):
        self.device = device
        self.package = package
        self.log_path = Path(log_path) if log_path else None
        self.apk_path = apk_path
        self.baseline = DeviceStateBaseline()
        self.actions: list[CleanupAction] = []
        self.captured = False
        self.fixture_port: int | None = None

    def _record(self, action: str, target: str, before: Any, after: Any,
                status: str = "ok", error: str | None = None) -> CleanupAction:
        entry = CleanupAction(
            action=action,
            target=target,
            before_value=before,
            after_value=after,
            status=status,
            error=error,
            executed_at_iso=now_iso(),
        )
        self.actions.append(entry)
        self.write_log()
        return entry

    def record(self, action: str, target: str, before: Any, after: Any,
               status: str = "ok", error: str | None = None) -> CleanupAction:
        return self._record(action, target, before, after, status, error)

    def capture(self) -> DeviceStateBaseline:
        d = self.device
        b = DeviceStateBaseline()
        try:
            b.accelerometer_rotation = d.settings_get("system", "accelerometer_rotation")
        except Exception:
            b.accelerometer_rotation = None
        try:
            b.user_rotation = d.settings_get("system", "user_rotation")
        except Exception:
            b.user_rotation = None
        try:
            b.font_scale = d.settings_get("system", "font_scale")
        except Exception:
            b.font_scale = None
        try:
            b.stay_awake = d.settings_get("global", "stay_on_while_plugged_in")
        except Exception:
            b.stay_awake = None
        try:
            b.stay_on_while_plugged_in = b.stay_awake
        except Exception:
            b.stay_on_while_plugged_in = None
        try:
            b.screen_timeout = d.settings_get("system", "screen_off_timeout")
        except Exception:
            b.screen_timeout = None
        try:
            b.app_runtime_permissions = d.permission_states(self.package) if self.package else {}
        except Exception:
            b.app_runtime_permissions = {}
        try:
            b.installed_package_version = d.package_info(self.package) if self.package else {}
        except Exception:
            b.installed_package_version = {}
        try:
            b.adb_reverse_mappings = d.list_reverse()
        except Exception:
            b.adb_reverse_mappings = []
        try:
            b.screenrecord_temp_files = d.list_remote_temp_files()
        except Exception:
            b.screenrecord_temp_files = []
        self.baseline = b
        self.captured = True
        self.write_log()
        return b

    def enable_stay_awake(self) -> None:
        before = self.baseline.stay_awake
        try:
            self.device.settings_put("global", "stay_on_while_plugged_in", "7")
            self._record("set_stay_awake", "global:stay_on_while_plugged_in", before, "7", "ok")
        except Exception as exc:
            self._record("set_stay_awake", "global:stay_on_while_plugged_in", before, None, "failed", str(exc))

    def restore_setting(self, namespace: str, key: str, before: Any) -> None:
        if before is None:
            return
        try:
            current = self.device.settings_get(namespace, key)
            if current != str(before):
                self.device.settings_put(namespace, key, before)
            self._record(f"restore_{key}", f"{namespace}:{key}", before, self.device.settings_get(namespace, key))
        except Exception as exc:
            self._record(f"restore_{key}", f"{namespace}:{key}", before, None, "failed", str(exc))

    def restore_permissions(self) -> None:
        if not self.package:
            return
        try:
            current = self.device.permission_states(self.package)
        except Exception as exc:
            self._record("restore_permissions", self.package, self.baseline.app_runtime_permissions, None, "failed", str(exc))
            return
        for perm, wanted in self.baseline.app_runtime_permissions.items():
            have = current.get(perm)
            if have is not None and have != wanted:
                grant = wanted == "true"
                try:
                    self.device.set_permission(self.package, perm, grant)
                    self._record("restore_permission", perm, have, wanted, "ok")
                except Exception as exc:
                    self._record("restore_permission", perm, have, wanted, "failed", str(exc))

    def remove_reverse(self, port: int | None = None) -> None:
        target_port = port if port is not None else self.fixture_port
        if target_port is None:
            return
        before = [line for line in self.baseline.adb_reverse_mappings if f"tcp:{target_port}" in line]
        try:
            self.device.remove_reverse(target_port)
            after = self.device.list_reverse()
            self._record("remove_adb_reverse", f"tcp:{target_port}", before, after)
        except Exception as exc:
            self._record("remove_adb_reverse", f"tcp:{target_port}", before, None, "failed", str(exc))

    def delete_temp_files(self) -> None:
        try:
            files = self.device.list_remote_temp_files()
        except Exception as exc:
            self._record("delete_device_temp_files", "/sdcard/oops_*", self.baseline.screenrecord_temp_files, None, "failed", str(exc))
            return
        for path in files:
            try:
                self.device.delete_remote(path)
            except Exception as exc:
                self._record("delete_device_temp_file", path, "present", "present", "failed", str(exc))
        try:
            remaining = self.device.list_remote_temp_files()
            self._record("delete_device_temp_files", "/sdcard/oops_*", files, remaining, "ok" if not remaining else "partial")
        except Exception as exc:
            self._record("delete_device_temp_files", "/sdcard/oops_*", files, None, "failed", str(exc))

    def clear_app_data_baseline(self) -> None:
        if not self.package:
            return
        try:
            before = self.device.package_info(self.package)
            self.device.force_stop(self.package)
            self.device.clear_data(self.package)
            if self.apk_path:
                self.device.install_apk(self.apk_path)
            after = self.device.package_info(self.package)
            self._record("clear_app_data_to_baseline", self.package, before, after,
                         "ok" if after.get("installed") else "failed")
        except Exception as exc:
            self._record("clear_app_data_to_baseline", self.package, None, None, "failed", str(exc))

    def execute_system_cleanup(self) -> None:
        self.delete_temp_files()
        if self.fixture_port is not None:
            self.remove_reverse(self.fixture_port)
        self.restore_setting("system", "accelerometer_rotation", self.baseline.accelerometer_rotation)
        self.restore_setting("system", "user_rotation", self.baseline.user_rotation)
        self.restore_setting("system", "font_scale", self.baseline.font_scale)
        self.restore_setting("system", "screen_off_timeout", self.baseline.screen_timeout)
        self.restore_setting("global", "stay_on_while_plugged_in", self.baseline.stay_awake)
        self.restore_permissions()
        self.clear_app_data_baseline()
        self.verify_restore()

    def verify_restore(self) -> list[str]:
        problems: list[str] = []
        checks = [
            ("system", "accelerometer_rotation", self.baseline.accelerometer_rotation),
            ("system", "user_rotation", self.baseline.user_rotation),
            ("system", "font_scale", self.baseline.font_scale),
            ("system", "screen_off_timeout", self.baseline.screen_timeout),
            ("global", "stay_on_while_plugged_in", self.baseline.stay_awake),
        ]
        for ns, key, wanted in checks:
            if wanted is None:
                continue
            try:
                current = self.device.settings_get(ns, key)
                if str(current) != str(wanted):
                    problems.append(f"{ns}:{key}={current} expected {wanted}")
            except Exception as exc:
                problems.append(f"{ns}:{key} read failed: {exc}")
        try:
            remaining_temp = self.device.list_remote_temp_files()
            if remaining_temp:
                problems.append(f"residual temp files: {remaining_temp}")
        except Exception as exc:
            problems.append(f"temp file check failed: {exc}")
        try:
            reverses = self.device.list_reverse()
            if self.fixture_port is not None and any(f"tcp:{self.fixture_port}" in line for line in reverses):
                problems.append("adb reverse mapping still present")
        except Exception as exc:
            problems.append(f"reverse check failed: {exc}")
        self._record("verify_device_baseline", "device", self.baseline.to_dict(),
                     "restored" if not problems else problems,
                     "ok" if not problems else "failed",
                     "; ".join(problems) if problems else None)
        return problems

    def write_log(self) -> None:
        if not self.log_path:
            return
        self.log_path.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "baseline": self.baseline.to_dict() if self.captured else None,
            "actions": [a.to_dict() for a in self.actions],
            "status": "ok" if all(a.status == "ok" for a in self.actions) else "issues",
        }
        tmp = self.log_path.with_suffix(self.log_path.suffix + ".tmp")
        tmp.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
        os.replace(tmp, self.log_path)
