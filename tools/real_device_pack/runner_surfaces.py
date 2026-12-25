"""System-surface procedure and bounded recovery mixin."""

from __future__ import annotations

import json
import time
from typing import Any

from .device import SafetyViolation, now_iso
from .layout import LayoutSnapshot, parse_layout
from .models import (
    BlindSpotReason, CoverageInventoryItem, DefectClassification, GateCheck,
    ItemOutcome, ScenarioStep, Selector, StatePredicate, SystemSurfaceProcedure,
)
from .runner_core import (
    AttemptState, _BaselineItemStub, _predicates_desc, _result_details,
    _selector_desc,
)


class SurfaceExecutionMixin:
    def _execute_system_surface(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                                step_index: int, attempt_no: int, attempt: AttemptState,
                                evidence_label: str, logical: str, item_id: str,
                                baseline_item_id: str | None, baseline_mode: bool) -> None:
        procedure = step.surface_procedure
        assert procedure is not None
        timeout_ms = step.timeout_ms or 5000
        surface_snap: LayoutSnapshot | None = None
        surface_raw = ""
        surface_pkg = ""
        marker_results: list[Any] = []
        matched = False
        attempts = max(1, procedure.max_attempts)
        per_attempt = max(1, attempts)
        for _ in range(per_attempt):
            raw, snap = self._raw_snapshot()
            surface_raw, surface_snap = raw, snap
            focused = snap.focused_package
            if focused in procedure.allowed_packages:
                surface_pkg = focused
                try:
                    shot_probe = self.device.screenshot_png()
                except Exception:
                    shot_probe = b""
                marker_results = self._eval_preds(procedure.expected_marker, snap, shot_probe, focused)
                if all(r.passed for r in marker_results):
                    matched = True
                    break
            if self.post_poll_interval > 0:
                time.sleep(min(0.5, timeout_ms / 2000.0))
        if not matched:
            try:
                shot = self.device.screenshot_png()
            except Exception:
                shot = b""
            pre_artifacts = [
                self.evidence.capture_screenshot(item_id, evidence_label, "pre", step_index, image=shot or b""),
                self.evidence.save_layout_snapshot(item_id, evidence_label, "pre", surface_raw, step_index),
            ]
            refs = [a.path for a in pre_artifacts if a.path]
            reason = "foreign_package" if not surface_pkg else "expected_screen_missing"
            detail = (f"declared system surface package not focused (observed '{surface_snap.focused_package if surface_snap else ''}')"
                      if not surface_pkg else _result_details(marker_results))
            self.evidence.save_state_dump(item_id, f"{evidence_label}-surface-mismatch", {
                "expected_packages": procedure.allowed_packages,
                "focused_package": surface_snap.focused_package if surface_snap else "",
                "marker_results": [r.to_dict() for r in marker_results],
                "procedure": procedure.name,
            }, step_index)
            self.ledger.event("gate", item_id=item_id, step_index=step_index, step_label=logical,
                              passed=False, failure_reason=reason, attempt=attempt_no,
                              snapshot_ref="|".join(refs), checks=[
                                  GateCheck("surface_expected_marker", False, reason, detail).to_dict()],
                              baseline=baseline_mode)
            attempt.add_checkpoint(step, step_index, "blocked", reason,
                                   f"declared system surface '{procedure.name}' did not match; zero input issued ({detail})",
                                   expected=_predicates_desc(procedure.expected_marker))
            attempt.blind_spot_candidates.append(self._failure_blind_spot(
                item, item_id, BlindSpotReason.precondition_blocked.value,
                f"System surface '{procedure.name}' marker/package mismatch: {detail}", refs,
                verified="surface evidence captured; zero input to undeclared surfaces"))
            self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                              status="blocked", reason=reason, attempt=attempt_no)
            return
        # Surface matched: gate before every declared input.
        first_gate_data: GateData | None = None
        action_refs: list[str] = []
        for action_idx, action in enumerate(procedure.allowed_actions):
            label_idx = f"{evidence_label}-surface-{action_idx + 1:02d}"
            surface_package_now = self._current_focused_surface(procedure) or surface_pkg
            if action.action == "tap":
                if action.target is None:
                    continue
                target_gate = self._build_gate(
                    item, step, step_index, attempt_no, label_idx, logical,
                    procedure=procedure, target_package_override=surface_package_now,
                    selector_override=action.target, extra_predicates=[], use_item_preconditions=False,
                    baseline_item_id=baseline_item_id, baseline_mode=baseline_mode,
                )
                if first_gate_data is None:
                    first_gate_data = target_gate
                if not target_gate.gate.passed:
                    refs = [a.path for a in target_gate.pre_artifacts if a.path]
                    attempt.add_checkpoint(step, step_index, "blocked", target_gate.gate.failure_reason or "gate_failed",
                                           "system surface action gate failed; zero input", expected=_predicate_desc_for_surface(action.target))
                    attempt.blind_spot_candidates.append(self._failure_blind_spot(
                        item, item_id, BlindSpotReason.precondition_blocked.value,
                        f"System surface allowed action gate failed: {target_gate.gate.failure_reason}", refs))
                    self.ledger.event("checkpoint", item_id=item_id, step_index=step_index,
                                      step_label=logical, status="blocked", reason=target_gate.gate.failure_reason)
                    return
                node = target_gate.target_node
                if node is None or node.center is None:
                    continue
                self.device.system_surface_tap(node.center[0], node.center[1], procedure, surface_package_now, target_gate.gate)
                self.ledger.event("action", item_id=item_id, step_index=step_index, step_label=logical,
                                  action="system_surface_action", attempt=attempt_no,
                                  detail=f"tap '{action.label or (action.target.text if action.target else '')}' on {surface_package_now}")
                action_refs.extend(a.path for a in target_gate.pre_artifacts if a.path)
            elif action.action == "press_key" and action.key is not None:
                target_gate = self._build_gate(
                    item, step, step_index, attempt_no, label_idx, logical,
                    procedure=procedure, target_package_override=surface_package_now,
                    extra_predicates=[], use_item_preconditions=False,
                    baseline_item_id=baseline_item_id, baseline_mode=baseline_mode,
                )
                if first_gate_data is None:
                    first_gate_data = target_gate
                if not target_gate.gate.passed:
                    refs = [a.path for a in target_gate.pre_artifacts if a.path]
                    attempt.add_checkpoint(step, step_index, "blocked", target_gate.gate.failure_reason or "gate_failed",
                                           "system surface key gate failed; zero input")
                    attempt.blind_spot_candidates.append(self._failure_blind_spot(
                        item, item_id, BlindSpotReason.precondition_blocked.value,
                        f"System surface key gate failed: {target_gate.gate.failure_reason}", refs))
                    return
                self.device.press_key(action.key.value, target_gate.gate, allowed_packages=[surface_package_now])
                self.ledger.event("action", item_id=item_id, step_index=step_index, step_label=logical,
                                  action="system_surface_action", attempt=attempt_no,
                                  detail=f"press_key {action.key.value} on {surface_package_now}")
                action_refs.extend(a.path for a in target_gate.pre_artifacts if a.path)
            elif action.action == "wait":
                delay = min(5.0, (action.timeout_ms or 500) / 1000.0)
                if delay > 0 and self.post_poll_interval > 0:
                    time.sleep(delay)
            else:
                # observe only
                pass
        # Save surface evidence + verify return expectation.
        shot_surface = b""
        try:
            shot_surface = self.device.screenshot_png()
        except Exception:
            pass
        surface_artifacts = [
            self.evidence.capture_screenshot(item_id, f"{evidence_label}-surface", "pre", step_index, image=shot_surface or b""),
            self.evidence.save_layout_snapshot(item_id, f"{evidence_label}-surface", "pre", surface_raw, step_index),
        ]
        return_results: list[Any] = []
        ret_snap: LayoutSnapshot = LayoutSnapshot()
        ret_raw = "{}"
        ret_shot = b""
        deadline = time.monotonic() + min(30.0, (step.timeout_ms or 10000) / 1000.0)
        max_polls = 60
        for _ in range(max_polls):
            try:
                ret_raw, ret_snap = self._raw_snapshot()
                ret_shot = self.device.screenshot_png()
            except Exception:
                ret_snap, ret_raw, ret_shot = LayoutSnapshot(), "{}", b""
            return_results = self._eval_preds(procedure.return_expectation, ret_snap, ret_shot, self.package)
            if all(r.passed for r in return_results):
                break
            if self.post_poll_interval <= 0:
                break
            if time.monotonic() >= deadline:
                break
            time.sleep(self.post_poll_interval)
        post_artifacts = self._save_post_artifacts(item_id, evidence_label, ret_snap, ret_raw, ret_shot,
                                                   step_index, item, step, baseline_mode)
        refs = [a.path for a in surface_artifacts + post_artifacts if a.path] + action_refs
        if all(r.passed for r in return_results):
            attempt.add_checkpoint(step, step_index, "passed", "ok",
                                   f"declared system surface '{procedure.name}' handled and returned to app",
                                   predicates=[r.to_dict() for r in return_results],
                                   expected=_predicates_desc(procedure.return_expectation),
                                   observed=_result_details(return_results))
            self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                              status="passed", mode="system_surface_action", attempt=attempt_no)
            return
        detail = _result_details(return_results)
        attempt.add_checkpoint(step, step_index, "blocked", "recovery_failed",
                               f"did not return to expected app state after surface procedure '{procedure.name}': {detail}",
                               predicates=[r.to_dict() for r in return_results],
                               expected=_predicates_desc(procedure.return_expectation), observed=detail)
        attempt.blind_spot_candidates.append(self._failure_blind_spot(
            item, item_id, BlindSpotReason.recovery_failed.value,
            f"Return expectation failed after declared system surface '{procedure.name}': {detail}",
            refs, verified="declared surface procedure executed; return not verified"))
        self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=logical,
                          status="blocked", reason="recovery_failed", mode="system_surface_action", attempt=attempt_no)

    def _current_focused_surface(self, procedure: SystemSurfaceProcedure) -> str:
        try:
            snap = parse_layout(self.device.layout_raw())
            if snap.focused_package in procedure.allowed_packages:
                return snap.focused_package
        except Exception:
            pass
        return procedure.allowed_packages[0]

    # ---- recovery / crash ----
    def _recover_to_target(self, item: CoverageInventoryItem | _BaselineItemStub, item_id: str,
                           evidence_label: str, step_index: int) -> tuple[bool, LayoutSnapshot, str, bytes, str, bool, list[str]]:
        self.ledger.event("interruption", item_id=item_id, step_index=step_index,
                          kind="unexpected_foreground", detail="unexpected foreground detected")
        refs: list[str] = []
        snap = LayoutSnapshot()
        raw = "{}"
        shot = b""
        crashed = False
        # Immediate interruption evidence.
        try:
            raw, snap = self._raw_snapshot()
            shot = self.device.screenshot_png()
            art = self.evidence.capture_screenshot(item_id, f"{evidence_label}-interruption", "checkpoint",
                                                   step_index, image=shot, checkpoint_label=f"{evidence_label}-interruption")
            lay = self.evidence.save_layout_snapshot(item_id, f"{evidence_label}-interruption", "checkpoint",
                                                     raw, step_index, checkpoint_label=f"{evidence_label}-interruption")
            refs.extend([art.path, lay.path])
        except Exception as exc:
            self.evidence.save_state_dump(item_id, f"{evidence_label}-interruption-error",
                                          {"error": str(exc)}, step_index)
        # Bounded wait for transient overlay to clear.
        poll_iterations = 5 if self.post_poll_interval <= 0 else max(3, int(3.0 / max(0.05, self.post_poll_interval)))
        for _ in range(min(poll_iterations, 20)):
            try:
                raw, snap = self._raw_snapshot()
                if snap.focused_package == self.package:
                    try:
                        shot = self.device.screenshot_png()
                    except Exception:
                        shot = b""
                    self.ledger.event("interruption_recovered", item_id=item_id, step_index=step_index,
                                      detail="transient foreground interruption cleared")
                    return True, snap, raw, shot, "transient interruption cleared without input", False, refs
            except Exception:
                pass
            if self.post_poll_interval > 0:
                time.sleep(self.post_poll_interval)
        # Detect crash/ANR before relaunch.
        try:
            alive = self.device.app_process_alive(self.package)
        except Exception:
            alive = True
        if not alive:
            crashed = True
            crash_refs = self._capture_crash_evidence(item_id, evidence_label, step_index)
            refs.extend(crash_refs)
        # Bounded safe relaunch.
        for attempt in range(2):
            try:
                self.device.launch_app(self.package)
            except Exception as exc:
                self.ledger.event("recovery_attempt", item_id=item_id, step_index=step_index,
                                  attempt=attempt + 1, ok=False, detail=f"launch failed: {exc}")
                continue
            for _ in range(min(poll_iterations, 12)):
                if self.post_poll_interval > 0:
                    time.sleep(self.post_poll_interval)
                try:
                    raw, snap = self._raw_snapshot()
                    if snap.focused_package == self.package:
                        try:
                            shot = self.device.screenshot_png()
                        except Exception:
                            shot = b""
                        self.ledger.event("recovery_attempt", item_id=item_id, step_index=step_index,
                                          attempt=attempt + 1, ok=True, detail="target app relaunched")
                        return True, snap, raw, shot, "target app relaunched after interruption", crashed, refs
                except Exception:
                    continue
            self.ledger.event("recovery_attempt", item_id=item_id, step_index=step_index,
                              attempt=attempt + 1, ok=False, detail="app did not return foreground")
        return False, snap, raw, shot, f"bounded recovery failed (focused '{snap.focused_package}')", crashed, refs

    def _capture_failure_evidence(self, item_id: str, evidence_label: str, step_index: int,
                                  existing: list[Any] | None = None) -> list[str]:
        refs = [a.path for a in (existing or []) if getattr(a, "path", None)]
        try:
            shot = self.device.screenshot_png()
        except Exception:
            shot = b""
        try:
            raw = self.device.layout_raw()
        except Exception:
            raw = "{}"
        try:
            art = self.evidence.capture_screenshot(item_id, f"{evidence_label}-failure", "checkpoint",
                                                   step_index, image=shot or None, checkpoint_label=f"{evidence_label}-failure")
            lay = self.evidence.save_layout_snapshot(item_id, f"{evidence_label}-failure", "checkpoint",
                                                     raw, step_index, checkpoint_label=f"{evidence_label}-failure")
            refs.extend([art.path, lay.path])
        except Exception:
            pass
        return refs

    def _capture_crash_evidence(self, item_id: str, evidence_label: str, step_index: int) -> list[str]:
        refs = self._capture_failure_evidence(item_id, f"{evidence_label}-crash", step_index)
        try:
            logcat = self.device.logcat_tail(200)
            art = self.evidence.save_logcat_excerpt(item_id, f"{evidence_label}-crash", logcat, step_index)
            refs.append(art.path)
        except Exception:
            pass
        try:
            self.evidence.save_state_dump(item_id, f"{evidence_label}-crash-state", {
                "detail": "app process not alive or crash/ANR detected",
                "device_state": self.device.device_state(),
            }, step_index)
        except Exception:
            pass
        return refs

    def _record_crash(self, item: CoverageInventoryItem | _BaselineItemStub, item_id: str,
                      step: ScenarioStep, step_index: int, attempt: AttemptState,
                      refs: list[str], detail: str, baseline_mode: bool) -> None:
        self.ledger.event("interruption", item_id=item_id, step_index=step_index,
                          kind="crash_or_anr", detail=detail)
        attempt.add_checkpoint(step, step_index, "failed", "app_crash_or_anr", detail,
                               expected=_predicates_desc(step.expect_after),
                               observed=f"app crash/ANR: {detail}")
        attempt.defect_candidates.append(self._make_defect_candidate(
            item, step, "app_crash_or_anr", f"App crashed or stopped responding during {step.label}",
            _predicates_desc(step.expect_after), detail, refs, severity="critical"))
        self.ledger.event("checkpoint", item_id=item_id, step_index=step_index, step_label=step.label,
                          status="failed", reason="app_crash_or_anr")

    # ---- defect candidates ----
    def _classify_failure(self, item: CoverageInventoryItem | _BaselineItemStub, reason: str, detail: str) -> str:
        if getattr(item, "area", "") == "live_web_smoke" and reason in ("text_missing", "fixture_request_missing", "timeout", "element_not_found"):
            return DefectClassification.environment_issue.value
        if reason in ("device_command_failed",):
            return DefectClassification.environment_issue.value
        return DefectClassification.confirmed_app_defect.value

    def _make_defect_candidate(self, item: CoverageInventoryItem | _BaselineItemStub, step: ScenarioStep,
                               reason: str, title: str, expected: str, actual: str,
                               evidence_refs: list[str], severity: str | None = None,
                               classification: str | None = None) -> dict[str, Any]:
        area = getattr(item, "area", "run")
        basis = f"{area}|{step.label}|{expected}|{reason}"
        signature = __import__("hashlib").sha256(basis.encode("utf-8")).hexdigest()[:16]
        cand: dict[str, Any] = {
            "signature": signature,
            "title": title,
            "area": area,
            "classification": classification or self._classify_failure(item, reason, actual),
            "preconditions": [f"Baseline profile: {getattr(item, 'baseline', 'unknown')}",
                              f"Foreground package: {self.package}"],
            "steps": [f"Launch app {self.package} at baseline {getattr(item, 'baseline', 'unknown')}",
                      f"Execute step {step.label}: {step.action}",
                      f"Observed: {actual}"],
            "expected_result": expected,
            "actual_result": actual,
            "evidence_refs": [r for r in evidence_refs if r],
            "impact": "User-facing behavior did not match the expected verification outcome.",
            "notes": f"Failure reason: {reason}",
            "first_seen_at_iso": now_iso(),
        }
        if severity:
            cand["severity"] = severity
        return cand

    # ---- item execution ----
def _predicate_desc_for_surface(sel: Selector) -> str:
    return f"surface tap {_selector_desc(sel)}"


