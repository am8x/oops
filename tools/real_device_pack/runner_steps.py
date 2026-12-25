"""Step gating and execution mixin for the scenario runner."""

from __future__ import annotations

from datetime import datetime, timezone
import json
import time
from typing import Any

from . import PACK_VERSION
from .device import DeviceError, SafetyViolation, now_iso
from .layout import (
    LayoutNode, LayoutSnapshot, evaluate_predicates, parse_layout,
    resolve_selector, selector_matches_interactive,
)
from .models import (
    BlindSpotReason, CoverageInventoryItem, DefectClassification, GateCheck,
    ItemOutcome, PreActionGateResult, ScenarioStep, Selector, StatePredicate,
    SystemSurfaceProcedure, walk_steps,
)
from .runner_core import (
    AttemptState, DeviceDisconnected, GateData, _BaselineItemStub, _predicates_desc,
    _result_details, _selector_desc,
)


class StepExecutionMixin:
    def _collect_inventory_selectors(self) -> list[Selector]:
        out: list[Selector] = []
        for item in self.inventory.items:
            for pred in item.preconditions:
                self._selectors_from_predicate(pred, out)
            for step in walk_steps(item.steps + item.cleanup_steps):
                if step.target:
                    out.append(step.target)
                for pred in step.expect_before + step.expect_after:
                    self._selectors_from_predicate(pred, out)
                if step.surface_procedure:
                    proc = step.surface_procedure
                    for pred in proc.expected_marker + proc.return_expectation:
                        self._selectors_from_predicate(pred, out)
                    for action in proc.allowed_actions:
                        if action.target:
                            out.append(action.target)
        return out

    def _selectors_from_predicate(self, pred: StatePredicate, out: list[Selector]) -> None:
        for sel in (pred.selector, pred.selector_a, pred.selector_b, pred.target):
            if sel:
                out.append(sel)

    def _fixture_records(self) -> list[dict[str, Any]]:
        if self.fixture_server is not None:
            return self.fixture_server.snapshot_records()
        log = self.bundle_root / "fixtures/requests.jsonl"
        if not log.is_file():
            return []
        records: list[dict[str, Any]] = []
        for line in log.read_text(encoding="utf-8").splitlines():
            if not line.strip():
                continue
            try:
                records.append(json.loads(line))
            except Exception:
                continue
        return records

    def _window_fixture_records(self) -> list[dict[str, Any]]:
        return self._fixture_records()[self.item_fixture_index:]

    def _pred_ctx(self, snapshot: LayoutSnapshot, screenshot: bytes, target_package: str | None = None) -> dict[str, Any]:
        secrets_env = self.run_manifest.get("device_environment", {})
        return {
            "snapshot": snapshot,
            "target_package": target_package or self.package,
            "screenshot": screenshot,
            "density_dpi": int(secrets_env.get("density_dpi") or 420),
            "fixture_records": self._window_fixture_records(),
        }

    def _eval_preds(self, preds: list[StatePredicate], snapshot: LayoutSnapshot, screenshot: bytes,
                    target_package: str | None = None) -> list[Any]:
        return evaluate_predicates(preds, self._pred_ctx(snapshot, screenshot, target_package))

    def _expect_blackout(self, item: CoverageInventoryItem, step: ScenarioStep) -> bool:
        text = " ".join([str(getattr(item, "notes", "") or ""), str(item.title or ""), step.label,
                         " ".join(getattr(item, "evidence_requirements", []) or [])]).lower()
        return "private_screenshot_blackout" in text or "blackout" in text

    def _raw_snapshot(self) -> tuple[str, LayoutSnapshot]:
        try:
            raw = self.device.layout_raw()
        except Exception as exc:
            # Distinguish a transient layout/UI-inspection failure from real device
            # disconnection or lock so one slow inspection does not abort the sweep.
            try:
                state = self.device.device_state()
            except Exception as state_exc:
                raise DeviceDisconnected(
                    "device_disconnected", f"{exc}; device state check failed: {state_exc}"
                ) from state_exc
            if not state.get("awake") or state.get("keyguard_showing"):
                raise DeviceDisconnected("device_locked", str(exc)) from exc
            raise DeviceError(f"layout unavailable: {exc}") from exc
        try:
            return raw, parse_layout(raw)
        except Exception as exc:
            raise DeviceError(f"layout parse failed: {exc}") from exc

    def _device_state(self) -> dict[str, Any]:
        try:
            return self.device.device_state()
        except Exception as exc:
            raise DeviceDisconnected("device_disconnected", str(exc))

    def _confirm_settled(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                         target_package: str | None = None) -> tuple[LayoutSnapshot, str, bool]:
        raw, snap = self._raw_snapshot()
        pkg = target_package or self.package
        prev_fp = snap.app_fingerprint(pkg)
        timeout = min(3.0, max(0.5, (step.timeout_ms or 3000) / 1000.0))
        deadline = time.monotonic() + timeout
        settled = False
        polls = 0
        max_polls = 120 if self.settle_poll_interval > 0 else 8
        while polls < max_polls:
            if self.settle_poll_interval > 0:
                if time.monotonic() >= deadline:
                    break
                time.sleep(self.settle_poll_interval)
            try:
                raw2, snap2 = self._raw_snapshot()
            except DeviceError:
                break
            polls += 1
            fp2 = snap2.app_fingerprint(pkg)
            raw, snap = raw2, snap2
            if fp2 == prev_fp and prev_fp:
                settled = True
                break
            prev_fp = fp2
            if self.settle_poll_interval <= 0 and polls >= 8:
                break
            if self.settle_poll_interval > 0 and time.monotonic() >= deadline:
                break
        if not settled and self.settle_poll_interval <= 0 and not prev_fp:
            settled = True
        return snap, raw, settled

    def _failure_blind_spot(self, item: CoverageInventoryItem | _BaselineItemStub, item_id: str, reason: str,
                            detail: str, evidence_refs: list[str], verified: str = "none",
                            topic: str | None = None) -> dict[str, Any]:
        return {
            "item_id": item_id,
            "topic": topic or getattr(item, "title", item_id),
            "area": getattr(item, "area", "run"),
            "reason": reason,
            "reason_detail": detail,
            "what_was_verified": verified,
            "evidence_refs": [r for r in evidence_refs if r] or ["manifest.json"],
            "residual_risk": "Behavior remains unverified until this checkpoint can be completed.",
            "recommended_followup": "Inspect captured evidence and re-run the item when conditions allow.",
            "created_at_iso": now_iso(),
        }

    # ---- gate building ----
    def _record_state_snapshot(self, item_id: str, step_index: int, evidence_label: str,
                               phase: str, snapshot: LayoutSnapshot, raw: str,
                               shot_art: Any, lay_art: Any, settled: bool) -> None:
        env = self.run_manifest.get("device_environment") or {}
        status = "ok"
        if getattr(shot_art, "capture_status", "ok") != "ok" or getattr(lay_art, "capture_status", "ok") != "ok":
            status = "limitation"
        payload = {
            "snapshot_id": f"{item_id}__s{step_index:02d}_{phase}",
            "captured_at_iso": now_iso(),
            "window_state": snapshot.to_window_state(),
            "layout_path": getattr(lay_art, "path", ""),
            "screenshot_path": getattr(shot_art, "path", ""),
            "layout_sha256": getattr(lay_art, "sha256", ""),
            "screenshot_sha256": getattr(shot_art, "sha256", ""),
            "screen_size_px": env.get("resolution_px") or [1084, 2412],
            "density_dpi": env.get("density_dpi") or 420,
            "interactive_elements": snapshot.interactive_elements(self.package),
            "settled": bool(settled),
            "capture_status": status,
        }
        self.ledger.event("snapshot", item_id=item_id, step_index=step_index,
                          step_label=evidence_label, phase=phase, snapshot=payload)

    def _build_gate(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                    step_index: int, attempt_no: int, evidence_label: str, logical_label: str,
                    *, allow_launch: bool = False, procedure: SystemSurfaceProcedure | None = None,
                    target_package_override: str | None = None,
                    selector_override: Selector | None = None,
                    extra_predicates: list[StatePredicate] | None = None,
                    use_item_preconditions: bool = True,
                    baseline_item_id: str | None = None,
                    baseline_mode: bool = False) -> GateData:
        item_id = baseline_item_id or item.id
        checks: list[GateCheck] = []
        state = self._device_state()
        awake = bool(state.get("awake"))
        keyguard = bool(state.get("keyguard_showing"))
        checks.append(GateCheck("device_awake", awake and not keyguard,
                                "ok" if awake and not keyguard else "locked_screen",
                                f"awake={awake} keyguard={keyguard}"))
        recording_ok = self.evidence.is_recording(item_id)
        checks.append(GateCheck("recording_active", recording_ok,
                                "ok" if recording_ok else "recording_inactive",
                                "item video recorder active" if recording_ok else "item video recorder not active"))

        snap, raw, settled = self._confirm_settled(item, step, target_package_override)
        shot = b""
        try:
            shot = self.device.screenshot_png()
        except Exception:
            shot = b""
        shot_art = self.evidence.capture_screenshot(
            item_id, evidence_label, "pre", step_index,
            image=shot if shot else b"", expect_blackout=self._expect_blackout(item, step),
        )
        lay_art = self.evidence.save_layout_snapshot(item_id, evidence_label, "pre", raw, step_index)
        pre_artifacts = [shot_art, lay_art]
        target_pkg = target_package_override or self.package

        # Foreground package check.
        expected_pkg = target_pkg
        if allow_launch:
            fg_ok, fg_reason, fg_detail = True, "ok", "launch action allowed from any foreground"
        else:
            fg_ok = snap.focused_package == expected_pkg and bool(snap.windows_for_package(expected_pkg))
            if fg_ok:
                fg_reason, fg_detail = "ok", f"focused package {expected_pkg}"
            else:
                fg_reason = "foreign_package"
                fg_detail = f"focused package '{snap.focused_package}', expected '{expected_pkg}'"
        checks.append(GateCheck("foreground_package", fg_ok, fg_reason, fg_detail))

        # Expected screen / preconditions.
        preds: list[StatePredicate] = []
        if use_item_preconditions and not baseline_mode and step_index == 0:
            preds.extend(item.preconditions)
        preds.extend(step.expect_before)
        if extra_predicates:
            preds.extend(extra_predicates)
        screen_ok = True
        screen_reason, screen_detail = "ok", "expected screen predicates matched"
        if preds:
            results = self._eval_preds(preds, snap, shot, expected_pkg)
            if any(not r.passed for r in results):
                screen_ok = False
                screen_reason = "expected_screen_missing"
                screen_detail = _result_details(results)
        checks.append(GateCheck("expected_screen", screen_ok, screen_reason, screen_detail))

        # Target resolution.
        target_sel = selector_override or step.target
        target_node: LayoutNode | None = None
        target_ok = True
        target_reason, target_detail = "ok", "no target required"
        requires_semantic = False
        if not allow_launch and step.action != "scroll_until":
            if target_sel is not None:
                requires_semantic = step.action in (
                    "tap", "long_press", "swipe", "drag", "type_text", "scroll_until",
                ) or step.action == "system_surface_action"
            elif step.action in ("tap", "long_press", "type_text") and step.point is None:
                requires_semantic = True
        if requires_semantic and target_sel is not None:
            res = resolve_selector(snap, target_sel, target_pkg)
            if not res.ok or res.node is None:
                mapping = {
                    "element_not_found": "target_missing",
                    "multiple_matches": "multiple_matches",
                    "hidden": "target_hidden",
                    "disabled": "target_disabled",
                    "state_mismatch": "target_disabled",
                    "covered_by_ime": "target_occluded",
                    "target_occluded": "target_occluded",
                    "foreign_package": "foreign_package",
                }
                target_ok = False
                target_reason = mapping.get(res.reason, res.reason or "target_missing")
                target_detail = res.detail
            else:
                target_node = res.node
                app_rect = snap.app_window_rect(expected_pkg)
                if target_node.bounds is None or not (
                    target_node.bounds[0] >= app_rect[0] and target_node.bounds[1] >= app_rect[1]
                    and target_node.bounds[2] <= app_rect[2] and target_node.bounds[3] <= app_rect[3]
                ):
                    target_ok = False
                    target_reason = "target_off_screen"
                    target_detail = f"target bounds {target_node.bounds} outside app window {app_rect}"
                elif step.action == "type_text" and not (
                    target_node.editable or target_node.focused or "EditText" in target_node.cls
                ):
                    target_ok = False
                    target_reason = "target_not_editable"
                    target_detail = f"target class={target_node.cls} editable={target_node.editable} focused={target_node.focused}"
                else:
                    target_reason = "ok"
                    target_detail = f"target {target_node.cls} bounds={target_node.bounds}"
        elif requires_semantic and target_sel is None:
            target_ok = False
            target_reason = "target_missing"
            target_detail = "step requires target/point/path"
        checks.append(GateCheck("target_resolved", target_ok, target_reason, target_detail))

        # Coordinate policy.
        coord_ok = True
        coord_reason, coord_detail = "ok", "coordinate policy satisfied"
        region = getattr(item, "allow_coordinate_region", None)
        region_bounds = region.bounds if region else None
        points: list[tuple[int, int]] = []
        if step.point is not None:
            points.append((int(step.point[0]), int(step.point[1])))
        if step.path is not None:
            points.extend((int(p[0]), int(p[1])) for p in step.path)
        needs_coord = False
        if step.action in ("tap", "long_press") and step.point is not None:
            needs_coord = True
        elif step.action == "swipe" and target_node is None:
            needs_coord = True
            points.extend(self._swipe_points(step, None, snap.app_window_rect(expected_pkg)))
        elif step.action == "drag" and step.path is not None:
            needs_coord = True
        if needs_coord:
            if region_bounds is None:
                coord_ok = False
                coord_reason = "coordinate_not_allowed"
                coord_detail = "coordinate action without declared allow_coordinate_region"
            else:
                x1, y1, x2, y2 = region_bounds
                for x, y in points:
                    if not (x1 <= x <= x2 and y1 <= y <= y2):
                        coord_ok = False
                        coord_reason = "coordinate_not_allowed"
                        coord_detail = f"point ({x},{y}) outside declared region {region_bounds}"
                        break
                app_rect = snap.app_window_rect(expected_pkg)
                if coord_ok:
                    for x, y in points:
                        if not (app_rect[0] <= x <= app_rect[2] and app_rect[1] <= y <= app_rect[3]):
                            coord_ok = False
                            coord_reason = "coordinate_not_allowed"
                            coord_detail = f"point ({x},{y}) outside app window {app_rect}"
                            break
        checks.append(GateCheck("coordinate_policy", coord_ok, coord_reason, coord_detail))
        checks.append(GateCheck("ui_settled", settled, "ok" if settled else "not_settled",
                                "two consecutive identical app layout fingerprints" if settled else "layout did not settle within timeout"))
        evidence_ok = shot_art.capture_status == "ok" and lay_art.capture_status == "ok"
        checks.append(GateCheck("pre_evidence_captured", evidence_ok,
                                "ok" if evidence_ok else "capture_missing",
                                f"screenshot={shot_art.capture_status} layout={lay_art.capture_status}"))
        passed = all(c.passed for c in checks)
        failure_reason = None if passed else next(c.reason for c in checks if not c.passed)
        snapshot_ref = f"{shot_art.path}|{lay_art.path}"
        gate = PreActionGateResult(
            item_id=item_id,
            step_index=step_index,
            step_label=logical_label,
            snapshot_ref=snapshot_ref,
            checks=checks,
            passed=passed,
            failure_reason=failure_reason,
            decided_at_iso=now_iso(),
        )
        self._record_state_snapshot(item_id, step_index, evidence_label, "pre", snap, raw,
                                    shot_art, lay_art, settled)
        self.ledger.event("gate", item_id=item_id, step_index=step_index, step_label=logical_label,
                          passed=passed, failure_reason=failure_reason, attempt=attempt_no,
                          snapshot_ref=snapshot_ref, checks=[c.to_dict() for c in checks],
                          baseline=baseline_mode)
        self._record_mandate_capture(
            item_id=item_id, step_index=step_index, attempt_no=attempt_no,
            expected_pkg=expected_pkg, gate=gate, snap=snap, raw=raw, preds=preds,
            shot_art=shot_art, lay_art=lay_art,
        )
        return GateData(gate, snap, raw, shot, pre_artifacts, target_node)

    def _record_mandate_capture(self, *, item_id: str, step_index: int, attempt_no: int,
                                expected_pkg: str, gate: PreActionGateResult, snap: LayoutSnapshot,
                                raw: str, preds: list[StatePredicate], shot_art: Any,
                                lay_art: Any) -> None:
        """Persist a CaptureValidityRecord for a passed pre-action gate that
        declared both foreground and expected screen/state markers."""
        recorder = getattr(self, "capture_recorder", None)
        if recorder is None or not gate.passed:
            return
        non_foreground = [p.to_dict() for p in preds if p.kind != "foreground_app"]
        if not non_foreground:
            return
        if getattr(shot_art, "capture_status", "") != "ok" or getattr(lay_art, "capture_status", "") != "ok":
            return
        if getattr(shot_art, "sha256", "") and getattr(lay_art, "sha256", ""):
            pass
        else:
            return
        markers = [m for m in snap.all_text(expected_pkg) if isinstance(m, str) and m.strip()][:12]
        if not markers:
            return
        from .mandate.capture import sha256_text
        from .mandate.models import EvidenceReference
        refs = []
        for art, kind in ((shot_art, "screenshot"), (lay_art, "layout")):
            path = getattr(art, "path", "")
            digest = getattr(art, "sha256", "")
            if path and digest:
                refs.append(EvidenceReference(
                    path=path, sha256=digest, run_id=self.run_id, kind=kind,
                    description=f"pre-action {kind} for {item_id} step {step_index}",
                ))
        if not refs:
            return
        start_preds = [{"kind": "foreground_app", "package": expected_pkg}] + non_foreground
        try:
            capture_id = recorder.next_capture_id(f"{item_id}-S{step_index:03d}-A{attempt_no}")
            recorder.record_valid(
                scenario_id=item_id, opportunity_id="PACK-COVERAGE",
                expected_foreground_package=expected_pkg,
                observed_foreground_package=snap.focused_package or "",
                start_screen_predicate=start_preds,
                observed_screen_markers=markers,
                layout_fingerprint_sha256=sha256_text(raw),
                evidence_refs=refs, validated_by="real_device_pack_pre_action_gate",
                capture_id=capture_id, phase="baseline",
            )
        except Exception:
            pass

    def _swipe_points(self, step: ScenarioStep, node: LayoutNode | None,
                      app_rect: tuple[int, int, int, int]) -> list[tuple[int, int]]:
        if step.path:
            return [(int(p[0]), int(p[1])) for p in step.path]
        if step.point:
            start = (int(step.point[0]), int(step.point[1]))
        elif node and node.center:
            start = node.center
        else:
            start = ((app_rect[0] + app_rect[2]) // 2, (app_rect[1] + app_rect[3]) // 2)
        distance = int(step.distance or 400)
        direction = (step.direction or "left").lower()
        dx, dy = 0, 0
        if direction in ("left", "ltr"):
            dx = -distance
        elif direction == "right":
            dx = distance
        elif direction == "up":
            dy = -distance
        elif direction == "down":
            dy = distance
        else:
            dx = -distance
        return [start, (start[0] + dx, start[1] + dy)]

    # ---- predicate waiting ----
    def _wait_after(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                    preds: list[StatePredicate], timeout_ms: int | None,
                    target_package: str | None = None) -> tuple[list[Any], LayoutSnapshot, str, bytes]:
        timeout = (timeout_ms if timeout_ms is not None else (step.timeout_ms or 6000)) / 1000.0
        timeout = max(0.0, min(30.0, timeout))
        deadline = time.monotonic() + timeout
        max_polls = 60 if timeout > 0 and self.post_poll_interval > 0 else (6 if timeout > 0 else 1)
        polls = 0
        snapshot: LayoutSnapshot = LayoutSnapshot()
        raw = "{}"
        shot = b""
        results: list[Any] = []
        while True:
            raw, snapshot = self._raw_snapshot()
            try:
                shot = self.device.screenshot_png()
            except Exception:
                shot = b""
            results = self._eval_preds(preds, snapshot, shot, target_package)
            if all(r.passed for r in results):
                break
            polls += 1
            if polls >= max_polls or time.monotonic() >= deadline:
                break
            if self.post_poll_interval > 0:
                time.sleep(self.post_poll_interval)
        return results, snapshot, raw, shot

    # ---- action execution ----
    def _execute_attempt(self, item: CoverageInventoryItem, attempt_no: int) -> AttemptState:
        attempt = AttemptState()
        for step_index, step in enumerate(item.steps):
            self._execute_step(item, step, step_index, attempt_no, attempt)
            if attempt.stop:
                break
        return attempt

    def _execute_step(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                      step_index: int, attempt_no: int, attempt: AttemptState, *,
                      evidence_label_override: str | None = None,
                      logical_label: str | None = None,
                      baseline_item_id: str | None = None,
                      baseline_mode: bool = False) -> None:
        item_id = baseline_item_id or item.id
        logical = logical_label or step.label
        evidence_label = evidence_label_override or (step.label if attempt_no == 1 else f"{step.label}-a{attempt_no}")
        action = step.action
        if action == "repeat":
            self._execute_repeat(item, step, step_index, attempt_no, attempt, evidence_label, logical, baseline_item_id, baseline_mode)
            return
        if action in ("assert", "wait_for", "capture_checkpoint"):
            self._execute_non_input(item, step, step_index, attempt_no, attempt, evidence_label, logical, item_id, baseline_mode)
            return
        if action == "system_surface_action":
            self._execute_system_surface(item, step, step_index, attempt_no, attempt, evidence_label, logical, item_id, baseline_item_id, baseline_mode)
            return
        # Input action path.
        allow_launch = action == "launch_app"
        max_recovery = 2
        recovery_attempts = 0
        while True:
            gate_data = self._build_gate(
                item, step, step_index, attempt_no, evidence_label, logical,
                allow_launch=allow_launch, baseline_item_id=baseline_item_id, baseline_mode=baseline_mode,
            )
            gate = gate_data.gate
            if gate.passed:
                break
            if gate.failure_reason == "locked_screen":
                self.device.wake_and_dismiss_keyguard()
                time.sleep(max(0.05, self.settle_poll_interval))
                recovery_attempts += 1
                if recovery_attempts <= max_recovery:
                    continue
                self.ledger.event("interruption", item_id=item_id, step_index=step_index,
                                  kind="locked_screen", recovered=False, detail="device locked/secure keyguard")
                refs = [a.path for a in gate_data.pre_artifacts if a.capture_status == "ok"]
                attempt.add_checkpoint(step, step_index, "blocked", "locked_screen",
                                       "device locked; no input issued", expected=_predicates_desc(step.expect_after))
                attempt.blind_spot_candidates.append(self._failure_blind_spot(
                    item, item_id, BlindSpotReason.recovery_failed.value,
                    "Device locked or secure keyguard prevented input; no blind taps issued.",
                    refs, verified="pre-gate snapshot only"))
                self.aborted_reason = "locked_screen"
                return
            if gate.failure_reason == "foreign_package" and recovery_attempts < max_recovery:
                recovered, snap, raw, shot, detail, crashed, extra_refs = self._recover_to_target(
                    item, item_id, evidence_label, step_index)
                recovery_attempts += 1
                if crashed:
                    self._record_crash(item, item_id, step, step_index, attempt, extra_refs, detail, baseline_mode)
                    return
                if recovered:
                    continue
                break
            break
        gate = gate_data.gate
        if not gate.passed:
            refs = [a.path for a in gate_data.pre_artifacts if a.path]
            self.evidence.save_state_dump(item_id, f"{evidence_label}-gate-failure", {
                "gate": gate.to_dict(),
                "detailed": gate.failure_reason,
            }, step_index)
            attempt.add_checkpoint(step, step_index, "blocked", gate.failure_reason or "gate_failed",
                                   f"pre-action gate failed; zero input issued ({gate.failure_reason})",
                                   expected=_predicates_desc(step.expect_before + step.expect_after))
            attempt.blind_spot_candidates.append(self._failure_blind_spot(
                item, item_id, BlindSpotReason.precondition_blocked.value,
                f"Pre-action gate failed: {gate.failure_reason}", refs,
                verified="pre-action evidence captured; no action issued"))
            self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                              status="blocked", reason=gate.failure_reason, attempt=attempt_no)
            return
        # Perform gated action.
        try:
            detail = self._perform_action(item, step, gate, gate_data, evidence_label, step_index, attempt_no)
        except SafetyViolation as exc:
            self.ledger.event("policy_violation", item_id=item_id, step_index=step_index, reason=exc.reason, detail=str(exc))
            refs = [a.path for a in gate_data.pre_artifacts if a.path]
            attempt.add_checkpoint(step, step_index, "blocked", exc.reason, str(exc),
                                   expected=_predicates_desc(step.expect_after))
            attempt.blind_spot_candidates.append(self._failure_blind_spot(
                item, item_id, BlindSpotReason.precondition_blocked.value, f"Safety policy blocked input: {exc}", refs))
            self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                              status="blocked", reason=exc.reason, attempt=attempt_no)
            return
        except DeviceError as exc:
            refs = self._capture_failure_evidence(item_id, evidence_label, step_index, gate_data.pre_artifacts)
            attempt.add_checkpoint(step, step_index, "failed", "device_command_failed", str(exc),
                                   expected=_predicates_desc(step.expect_after))
            attempt.defect_candidates.append(self._make_defect_candidate(
                item, step, "device_command_failed", f"Action command failed: {exc}",
                _predicates_desc(step.expect_after), str(exc), refs, classification="environment_issue"))
            self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                              status="failed", reason="device_command_failed", attempt=attempt_no)
            return
        self.ledger.event("action", item_id=item_id, step_index=step_index, step_label=logical,
                          action=action, attempt=attempt_no, detail=detail)
        # Wait and evaluate post-state.
        timeout = step.timeout_ms if step.timeout_ms is not None else 6000
        post_preds = step.expect_after
        if not post_preds and action == "launch_app":
            post_preds = [StatePredicate(kind="foreground_app")]
        results, snapshot, raw, shot = self._wait_after(item, step, post_preds, timeout)
        extra_evidence_refs: list[str] = []
        # Interruption/crash handling when foreign surface appears after action.
        if snapshot.focused_package != self.package:
            recovered, rec_snap, rec_raw, rec_shot, rec_detail, crashed, rec_refs = self._recover_to_target(
                item, item_id, evidence_label, step_index)
            extra_evidence_refs.extend(rec_refs)
            if crashed:
                self._record_crash(item, item_id, step, step_index, attempt,
                                   [a.path for a in gate_data.pre_artifacts] + rec_refs, rec_detail, baseline_mode)
                return
            if recovered:
                snapshot, raw, shot = rec_snap, rec_raw, rec_shot
                results = self._eval_preds(step.expect_after, snapshot, shot)
                self.ledger.event("interruption_recovered", item_id=item_id, step_index=step_index,
                                  detail=rec_detail)
            else:
                refs = self._save_post_resources(item_id, evidence_label, snapshot, raw, shot, step_index, item, step)
                refs += [a.path for a in gate_data.pre_artifacts if a.capture_status == "ok"] + extra_evidence_refs
                attempt.add_checkpoint(step, step_index, "blocked", "recovery_failed",
                                       f"unexpected foreign surface could not be recovered: {rec_detail}",
                                       expected=_predicates_desc(step.expect_after), observed=f"focused={snapshot.focused_package}")
                attempt.blind_spot_candidates.append(self._failure_blind_spot(
                    item, item_id, BlindSpotReason.recovery_failed.value,
                    f"Unexpected surface/unrecoverable state: {rec_detail}", refs,
                    verified="action executed; post-state evidence captured; zero blind input"))
                self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                                  status="blocked", reason="recovery_failed", attempt=attempt_no)
                return
        # Check app crash if foreground app but process dead (process died and relauncher showed).
        try:
            if not self.device.app_process_alive(self.package) and step.action != "launch_app":
                crash_refs = self._capture_crash_evidence(item_id, evidence_label, step_index)
                self._record_crash(item, item_id, step, step_index, attempt,
                                   [a.path for a in gate_data.pre_artifacts if a.capture_status == "ok"] + crash_refs + extra_evidence_refs,
                                   "app process not alive after action", baseline_mode)
                return
        except DeviceDisconnected:
            raise
        except Exception:
            pass
        post_artifacts = self._save_post_artifacts(item_id, evidence_label, snapshot, raw, shot, step_index, item, step, baseline_mode)
        if not post_artifacts:
            post_artifacts = []
        pred_dicts = [r.to_dict() for r in results]
        all_predicates = post_preds
        if results and all(r.passed for r in results):
            attempt.add_checkpoint(step, step_index, "passed", "ok", "post-action state matched expectations",
                                   predicates=pred_dicts, expected=_predicates_desc(all_predicates),
                                   observed=_result_details(results))
            self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                              status="passed", attempt=attempt_no)
            return
        # Failure path.
        refs = [a.path for a in gate_data.pre_artifacts if a.capture_status == "ok"]
        refs += [a.path for a in post_artifacts if a.path]
        detail = _result_details(results) if results else "no expectations evaluated"
        first_reason = next((r.reason for r in results if not r.passed), "expectation_failed")
        expected = _predicates_desc(all_predicates)
        attempt.add_checkpoint(step, step_index, "failed", first_reason, detail,
                               predicates=pred_dicts, expected=expected,
                               observed=f"focused={snapshot.focused_package}; {detail}")
        candidate = self._make_defect_candidate(
            item, step, first_reason, f"{step.action} on {logical} did not produce expected state",
            expected, detail, refs)
        attempt.defect_candidates.append(candidate)
        if first_reason in ("element_not_found", "text_missing", "element_present", "timeout"):
            attempt.blind_spot_candidates.append(self._failure_blind_spot(
                item, item_id, BlindSpotReason.inventory_drift_candidate.value,
                f"Expected screen/target marker did not match current UI ({detail})",
                refs, verified="pre/post evidence captured; UI visible but labels differed",
                topic=f"Inventory drift candidate for {item.title} ({logical})"))
        self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                          status="failed", reason=first_reason, attempt=attempt_no)

    def _save_post_artifacts(self, item_id: str, evidence_label: str, snapshot: LayoutSnapshot,
                             raw: str, shot: bytes, step_index: int,
                             item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                             baseline_mode: bool) -> list[Any]:
        shot_art = self.evidence.capture_screenshot(
            item_id, evidence_label, "post", step_index, image=shot or b"",
            expect_blackout=self._expect_blackout(item, step),
        )
        lay_art = self.evidence.save_layout_snapshot(item_id, evidence_label, "post", raw, step_index)
        self._record_state_snapshot(item_id, step_index, evidence_label, "post", snapshot, raw,
                                    shot_art, lay_art, True)
        return [shot_art, lay_art]

    def _save_post_resources(self, item_id: str, evidence_label: str, snapshot: LayoutSnapshot,
                             raw: str, shot: bytes, step_index: int,
                             item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep) -> list[str]:
        arts = self._save_post_artifacts(item_id, evidence_label, snapshot, raw, shot, step_index, item, step, False)
        return [a.path for a in arts if a.path]

    def _perform_action(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                        gate: PreActionGateResult, gate_data: GateData, evidence_label: str,
                        step_index: int, attempt_no: int) -> str:
        action = step.action
        node = gate_data.target_node
        snap = gate_data.snapshot
        region = getattr(item, "allow_coordinate_region", None)
        region_bounds = region.bounds if region else None
        if action == "launch_app":
            self.device.launch_app(self.package)
            return f"launched {self.package}"
        if action in ("tap", "long_press"):
            if step.point is not None:
                x, y = int(step.point[0]), int(step.point[1])
                semantic = False
                bounds = region_bounds
            elif node is not None and node.center:
                x, y = node.center
                semantic = True
                bounds = None
            else:
                raise SafetyViolation("target_missing", "no target coordinates available")
            if action == "tap":
                self.device.tap(x, y, gate, region_bounds=bounds, allowed_packages=[self.package], semantic_target=semantic)
            else:
                dur = int(step.duration_ms or 700)
                self.device.long_press(x, y, dur, gate, region_bounds=bounds, allowed_packages=[self.package], semantic_target=semantic)
            return f"{action} at ({x},{y}) semantic={semantic} duration={step.duration_ms}"
        if action == "swipe":
            semantic = node is not None and step.point is None and step.path is None
            points = self._swipe_points(step, node, snap.app_window_rect(self.package)) if not step.path else [(int(p[0]), int(p[1])) for p in step.path]
            x1, y1 = points[0]
            x2, y2 = points[-1]
            dur = int(step.duration_ms or 300)
            self.device.swipe(x1, y1, x2, y2, dur, gate,
                              region_bounds=None if semantic else region_bounds,
                              allowed_packages=[self.package], semantic_target=semantic)
            return f"swipe ({x1},{y1})->({x2},{y2}) duration={dur} semantic={semantic}"
        if action == "drag":
            if step.path:
                path = [[int(p[0]), int(p[1])] for p in step.path]
                semantic = False
            elif node is not None and node.center:
                start = list(node.center)
                distance = int(step.distance or 300)
                direction = (step.direction or "up").lower()
                dx = -distance if direction == "left" else distance if direction == "right" else 0
                dy = -distance if direction == "up" else distance if direction == "down" else 0
                path = [start, [start[0] + dx, start[1] + dy]]
                semantic = True
            else:
                points = self._swipe_points(step, node, snap.app_window_rect(self.package))
                path = [list(points[0]), list(points[1])]
                semantic = False
            dur = int(step.duration_ms or 500)
            self.device.drag_path(path, dur, gate,
                                  region_bounds=None if semantic else region_bounds,
                                  allowed_packages=[self.package], semantic_target=semantic)
            return f"drag path={path} duration={dur}"
        if action == "scroll_until":
            app_rect = snap.app_window_rect(self.package)
            cx = (app_rect[0] + app_rect[2]) // 2
            start_y = app_rect[1] + int((app_rect[3] - app_rect[1]) * 0.72)
            end_y = app_rect[1] + int((app_rect[3] - app_rect[1]) * 0.30)
            direction = (step.direction or "up").lower()
            if direction == "down":
                start_y, end_y = end_y, start_y
            dur = int(step.duration_ms or 350)
            for _ in range(3):
                self.device.swipe(cx, start_y, cx, end_y, dur, gate,
                                  region_bounds=None, allowed_packages=[self.package], semantic_target=True)
                if self.post_poll_interval > 0:
                    time.sleep(self.post_poll_interval)
            return f"scroll_until swipes at x={cx} y {start_y}->{end_y}"
        if action == "type_text":
            text = (step.text or "").replace("{fixture_port}", str(self.fixture_port if self.fixture_port is not None else 0))
            self.device.type_text(text, gate, allowed_packages=[self.package])
            return f"type_text len={len(text)}"
        if action == "press_key":
            assert step.key is not None
            self.device.press_key(step.key.value, gate, allowed_packages=[self.package])
            return f"press_key {step.key.value}"
        raise SafetyViolation("unsupported_action", action)

    # ---- non-input steps ----
    def _execute_non_input(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                           step_index: int, attempt_no: int, attempt: AttemptState,
                           evidence_label: str, logical: str, item_id: str, baseline_mode: bool) -> None:
        snap, raw, settled = self._confirm_settled(item, step)
        try:
            shot = self.device.screenshot_png()
        except Exception:
            shot = b""
        pre_artifacts = [
            self.evidence.capture_screenshot(item_id, evidence_label, "pre", step_index,
                                             image=shot if shot else b"", expect_blackout=self._expect_blackout(item, step)),
            self.evidence.save_layout_snapshot(item_id, evidence_label, "pre", raw, step_index),
        ]
        self._record_state_snapshot(item_id, step_index, evidence_label, "pre", snap, raw,
                                    pre_artifacts[0], pre_artifacts[1], settled)
        preds = step.expect_after if step.action != "assert" else (step.expect_before + step.expect_after)
        if step.action == "capture_checkpoint" and not preds:
            preds = step.expect_before + step.expect_after
        if step.action == "wait_for":
            results, snap, raw, shot = self._wait_after(item, step, preds, step.timeout_ms or 6000)
        else:
            results = self._eval_preds(preds, snap, shot)
        post_artifacts = self._save_post_artifacts(item_id, evidence_label, snap, raw, shot,
                                                   step_index, item, step, baseline_mode)
        if step.action == "capture_checkpoint":
            try:
                shot_art = self.evidence.capture_screenshot(
                    item_id, evidence_label, "checkpoint", step_index,
                    image=shot if shot else b"", checkpoint_label=f"{logical}-a{attempt_no}" if attempt_no > 1 else logical,
                    expect_blackout=self._expect_blackout(item, step))
                self.evidence.save_layout_snapshot(
                    item_id, evidence_label, "checkpoint", raw, step_index,
                    checkpoint_label=f"{logical}-a{attempt_no}" if attempt_no > 1 else logical)
                post_artifacts.append(shot_art)
            except Exception:
                pass
        pred_dicts = [r.to_dict() for r in results]
        if results and all(r.passed for r in results):
            attempt.add_checkpoint(step, step_index, "passed", "ok",
                                   f"{step.action} expectations matched" if step.action != "wait_for" else "wait_for condition satisfied",
                                   predicates=pred_dicts, expected=_predicates_desc(preds),
                                   observed=_result_details(results))
            self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                              status="passed", mode=step.action, attempt=attempt_no)
            return
        refs = [a.path for a in pre_artifacts + post_artifacts if a.path]
        detail = _result_details(results) if results else "no expectation satisfied before timeout"
        reason = next((r.reason for r in results if not r.passed), "timeout")
        attempt.add_checkpoint(step, step_index, "failed" if step.action != "wait_for" else "failed",
                               reason, detail, predicates=pred_dicts,
                               expected=_predicates_desc(preds), observed=detail)
        attempt.defect_candidates.append(self._make_defect_candidate(
            item, step, reason, f"{step.action} expectation failed on {logical}",
            _predicates_desc(preds), detail, refs))
        if reason in ("element_not_found", "text_missing", "element_present", "timeout"):
            attempt.blind_spot_candidates.append(self._failure_blind_spot(
                item, item_id, BlindSpotReason.inventory_drift_candidate.value,
                f"Expected marker mismatch during {step.action}: {detail}", refs,
                topic=f"Inventory drift candidate for {getattr(item, 'title', item_id)} ({logical})"))
        self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                          status="failed", reason=reason, mode=step.action, attempt=attempt_no)

    def _execute_repeat(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                        step_index: int, attempt_no: int, attempt: AttemptState,
                        evidence_label: str, logical: str, baseline_item_id: str | None,
                        baseline_mode: bool) -> None:
        count = int(step.repeat_count or 1)
        for iteration in range(1, count + 1):
            for child_index, child in enumerate(step.steps):
                child_label = f"{evidence_label}-r{iteration:02d}-{child.label}"
                child_logical = f"{logical}-r{iteration:02d}-{child.label}"
                self._execute_step(
                    item, child, step_index, attempt_no, attempt,
                    evidence_label_override=child_label, logical_label=child_logical,
                    baseline_item_id=baseline_item_id, baseline_mode=baseline_mode,
                )
                if attempt.stop:
                    return

    # ---- system surface action ----
