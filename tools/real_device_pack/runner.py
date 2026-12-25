"""Scenario runner: item orchestration, incremental bundle writes, cleanup."""

from __future__ import annotations

import json
import time
from pathlib import Path
from typing import Any, Callable

from . import PACK_VERSION
from .device import CleanupController, DeviceError, PreflightResult, SafetyViolation, now_iso
from .evidence import EvidenceRecorder
from .inventory import Inventory
from .layout import LayoutSnapshot, parse_layout, selector_matches_interactive
from .models import BlindSpotReason, CoverageInventoryItem, DefectClassification, ItemOutcome
from .runner_core import (
    AttemptState, BaselineManager, DeviceDisconnected, LedgerWriter, RunAborted,
    _BaselineItemStub,
)
from .runner_steps import StepExecutionMixin
from .runner_surfaces import SurfaceExecutionMixin


class ScenarioRunner(StepExecutionMixin, SurfaceExecutionMixin):
    def __init__(self, inventory: Inventory, device: DeviceTransport, bundle_root: str | Path,
                 run_id: str, *, fixture_server: Any = None, preflight: PreflightResult | None = None,
                 selection: dict[str, Any] | None = None, apk_path: str | None = None,
                 repo_root: str | None = None, run_manifest: dict[str, Any] | None = None,
                 evidence: EvidenceRecorder | None = None,
                 baseline_ui_hook: Callable[[str], tuple[bool, str]] | None = None,
                 settle_poll_interval: float = 0.15, post_poll_interval: float = 0.15):
        self.inventory = inventory
        self.device = device
        self.package = device.package
        self.bundle_root = Path(bundle_root)
        self.bundle_root.mkdir(parents=True, exist_ok=True)
        (self.bundle_root / "logs").mkdir(parents=True, exist_ok=True)
        (self.bundle_root / "fixtures").mkdir(parents=True, exist_ok=True)
        self.run_id = run_id
        self.run_started = now_iso()
        self.fixture_server = fixture_server
        self.fixture_port = getattr(fixture_server, "port", None) if fixture_server else None
        self.apk_path = apk_path
        self.repo_root = repo_root or str(Path.cwd())
        self.settle_poll_interval = max(0.0, settle_poll_interval)
        self.post_poll_interval = max(0.0, post_poll_interval)
        self.selection = selection or {"areas_filter": None, "reset_allowed": True}
        self.ledger = LedgerWriter(self.bundle_root / "ledger.jsonl", run_id)
        self.baseline_ui_hook = baseline_ui_hook
        self.evidence = evidence or EvidenceRecorder(
            self.bundle_root, run_id, device,
            recording_size=(preflight.recording_size if preflight and preflight.recording_size else "542x1206"),
        )
        self.cleanup = CleanupController(device, self.package, self.bundle_root / "logs/cleanup.json", apk_path)
        self.cleanup.fixture_port = self.fixture_port
        self.records: list[dict[str, Any]] = []
        self.records_by_id: dict[str, dict[str, Any]] = {}
        self.aborted_reason: str | None = None
        self.item_fixture_index = 0
        self.baseline_item: Any = None
        env = preflight.device_environment if preflight else {}
        app_build = preflight.app_build if preflight else {}
        tool_versions = preflight.tool_versions if preflight else {}
        if run_manifest:
            self.run_manifest = dict(run_manifest)
        else:
            self.run_manifest = {
                "run_id": run_id,
                "pack_version": PACK_VERSION,
                "inventory_version": inventory.inventory_version,
                "started_at_iso": self.run_started,
                "ended_at_iso": None,
                "status": "running",
                "repo_root": self.repo_root,
                "repo_commit_or_dirty": _repo_commit(self.repo_root),
                "device_environment": env,
                "app_build": app_build,
                "tool_versions": tool_versions,
                "baselines_applied": [],
                "selection": self.selection,
                "counts": {},
                "artifacts": {},
                "cleanup": {},
                "abort_reason": None,
                "fixture": {
                    "port": self.fixture_port,
                    "base_url": getattr(fixture_server, "base_url", None) if fixture_server else None,
                    "fixture_version": getattr(fixture_server, "health", lambda: {})().get("fixture_version") if fixture_server else None,
                    "reverse_established": False,
                    "requests_log": "fixtures/requests.jsonl",
                },
            }
        self.baseline = BaselineManager(self, baseline_ui_hook)
        from .mandate.capture import CaptureValidityRecorder
        self.capture_recorder = CaptureValidityRecorder(self.bundle_root, run_id, phase="baseline")
        self._incidental_selectors: list[Selector] = []
        self._inventory_selectors: list[Selector] = self._collect_inventory_selectors()
        if inventory.surface_manifest:
            self._incidental_selectors = list(inventory.surface_manifest.incidental_selectors)
        self._unmapped_seen: set[str] = set()

    # ---- helpers ----
    def _check_requirements(self, item: CoverageInventoryItem) -> tuple[bool, str, str]:
        reqs = list(item.requirements or [])
        env = self.run_manifest.get("device_environment") or {}
        if "physical_device" in reqs and env.get("is_emulator"):
            return False, BlindSpotReason.environment_unavailable.value, "Emulator cannot satisfy physical_device requirement"
        if "fixture_server" in reqs and self.fixture_server is None:
            return False, BlindSpotReason.environment_unavailable.value, "Fixture server is not running for this run"
        if "network_live" in reqs and env.get("network_state") == "offline":
            return False, BlindSpotReason.environment_unavailable.value, "Device reported offline network state"
        caps = env.get("available_capabilities")
        if isinstance(caps, list) and caps:
            for req in ("camera", "microphone", "location"):
                if req in reqs and req not in caps:
                    return False, BlindSpotReason.hardware_unavailable.value, f"Required hardware capability '{req}' is unavailable on this device"
        external = {
            "external_email_client": ("android.intent.action.SENDTO", "mailto:test@example.com"),
            "external_messaging_app": ("android.intent.action.SENDTO", "sms:12345"),
            "external_file_picker": ("android.intent.action.GET_CONTENT", None),
        }
        for req, (action, uri) in external.items():
            if req in reqs and hasattr(self.device, "has_intent_handler"):
                try:
                    available = self.device.has_intent_handler(action, uri)
                except Exception:
                    available = True
                if not available:
                    return False, BlindSpotReason.external_app_unavailable.value, f"No handler available for required capability '{req}' ({action})"
        if "enabled_ime" in reqs:
            try:
                ime = self.device.settings_get("secure", "default_input_method")
            except Exception:
                ime = ""
            if not ime or ime.lower() == "null":
                return False, BlindSpotReason.environment_unavailable.value, "No enabled IME configured on device"
        return True, "ok", "all requirements satisfied"

    def _run_item(self, item: CoverageInventoryItem) -> dict[str, Any]:
        record: dict[str, Any] = {
            "item_id": item.id,
            "area": item.area,
            "title": item.title,
            "baseline": item.baseline,
            "outcome": ItemOutcome.blocked.value,
            "attempted": True,
            "attempts": 0,
            "attempt_outcomes": [],
            "observed_count": 0,
            "checkpoints_total": 0,
            "checkpoints_passed": 0,
            "checkpoints_failed": 0,
            "checkpoints": [],
            "defect_candidates": [],
            "blind_spot_candidates": [],
            "evidence_blind_spot_candidates": [],
            "evidence_refs": [],
            "started_at_iso": now_iso(),
            "ended_at_iso": "",
            "notes": "",
            "what_was_verified": "none",
            "expected_result": f"Satisfy expectations for {item.title}",
        }
        req_ok, req_reason, req_detail = self._check_requirements(item)
        if not req_ok:
            refs = self._capture_failure_evidence(item.id, "requirements-missing", 0)
            record["outcome"] = ItemOutcome.blocked.value
            record["notes"] = f"Required capability unavailable: {req_detail}"
            record["blind_spot_candidates"].append(self._failure_blind_spot(
                item, item.id, req_reason, req_detail, refs,
                verified="requirement capability check before execution"))
            record["evidence_refs"] = refs
            record["ended_at_iso"] = now_iso()
            record["what_was_verified"] = "requirements check only; no coverage actions issued"
            self.ledger.event("item_outcome", item_id=item.id, outcome=record["outcome"],
                              notes=record["notes"], attempts=0)
            return record
        item_fixture_start = len(self._fixture_records())
        self.item_fixture_index = item_fixture_start
        self.ledger.event("item_started", item_id=item.id, area=item.area, baseline=item.baseline)
        # Baseline profile ensure.
        baseline_ok, transitions = self.baseline.ensure(item.baseline, item_id=item.id)
        if not baseline_ok:
            fail_transition = transitions[-1] if transitions else {}
            baseline_refs = [r for r in (fail_transition.get("evidence_refs") or []) if r]
            refs = self._capture_failure_evidence(item.id, "baseline-fail", 0)
            for ref in baseline_refs:
                if ref not in refs:
                    refs.append(ref)
            record["outcome"] = ItemOutcome.blocked.value
            record["notes"] = f"Required baseline '{item.baseline}' could not be established: {fail_transition.get('detail')}"
            record["blind_spot_candidates"].append(self._failure_blind_spot(
                item, item.id, BlindSpotReason.precondition_blocked.value,
                f"Baseline '{item.baseline}' failed: {fail_transition.get('detail', 'transition failed')}",
                refs, verified="baseline transition attempted; no coverage actions issued"))
            record["evidence_refs"] = refs
            record["ended_at_iso"] = now_iso()
            record["what_was_verified"] = "baseline transition attempted only"
            self.ledger.event("item_outcome", item_id=item.id, outcome=record["outcome"],
                              notes=record["notes"], attempts=0)
            return record
        # Start continuous item video before first pre-action snapshot.
        self.evidence.start_item_video(item.id)
        rec_state = self.evidence.manifest.recording_state.get(item.id, {})
        self.ledger.event("video_started", item_id=item.id, status=rec_state.get("status"),
                          pid=rec_state.get("pid"))
        attempt_states: list[AttemptState] = []
        attempt_no = 1
        try:
            while True:
                attempt = self._execute_attempt(item, attempt_no)
                attempt_states.append(attempt)
                plan_outcome = attempt.plan_outcome()
                self.ledger.event("attempt_outcome", item_id=item.id, attempt=attempt_no,
                                  outcome=plan_outcome, checkpoints=len(attempt.checkpoints))
                if attempt.observed_failure() and attempt_no < item.max_repro_attempts:
                    self.ledger.event("reproduction", item_id=item.id, attempt=attempt_no + 1,
                                      reason="failed_checkpoint_reproduction")
                    ok, repro_transitions = self.baseline.ensure(item.baseline, item_id=item.id, force=False)
                    if not ok:
                        record["blind_spot_candidates"].append(self._failure_blind_spot(
                            item, item.id, BlindSpotReason.recovery_failed.value,
                            "Baseline could not be re-established for reproduction attempt",
                            list(repro_transitions[-1].get("evidence_refs", [])) if repro_transitions else [],
                            verified="initial attempt evidence captured; reproduction blocked"))
                        break
                    attempt_no += 1
                    continue
                break
        except RunAborted as exc:
            # Device loss/lock/disconnect mid-item: preserve evidence, mark blocked and abort run.
            self.aborted_reason = exc.reason
            refs = self._capture_failure_evidence(item.id, "device-abort", 0)
            record["outcome"] = ItemOutcome.blocked.value
            record["notes"] = f"Run aborted during item: {exc}"
            record["blind_spot_candidates"].append(self._failure_blind_spot(
                item, item.id, BlindSpotReason.environment_unavailable.value,
                f"Device interrupted item execution: {exc}", refs,
                verified="partial execution evidence captured before abort"))
            record["ended_at_iso"] = now_iso()
            try:
                video_art = self.evidence.stop_item_video(item.id)
                record["evidence_refs"] = self.evidence.evidence_refs_for_item(item.id)
            except Exception:
                pass
            self.ledger.event("item_outcome", item_id=item.id, outcome=record["outcome"],
                              notes=record["notes"], attempts=len(attempt_states))
            return record
        except Exception as exc:
            refs = self._capture_failure_evidence(item.id, "pack-exception", 0)
            record["outcome"] = ItemOutcome.blocked.value
            record["notes"] = f"Unexpected pack-side exception: {exc}"
            record["blind_spot_candidates"].append(self._failure_blind_spot(
                item, item.id, BlindSpotReason.recovery_failed.value,
                f"Pack exception during item: {exc}", refs))
            record["ended_at_iso"] = now_iso()
            try:
                self.evidence.stop_item_video(item.id)
            except Exception:
                pass
            record["evidence_refs"] = self.evidence.evidence_refs_for_item(item.id)
            return record

        # Aggregate attempts.
        all_checkpoints: list[dict[str, Any]] = []
        all_defect_candidates: list[dict[str, Any]] = []
        all_blind_candidates: list[dict[str, Any]] = []
        attempt_outcomes: list[bool] = []
        observed_count = 0
        any_failed = False
        last_outcome = ItemOutcome.blocked.value
        for idx, attempt in enumerate(attempt_states, start=1):
            plan = attempt.plan_outcome()
            last_outcome = plan
            failed = attempt.observed_failure()
            attempt_outcomes.append(not failed)
            if failed:
                observed_count += 1
                any_failed = True
                all_defect_candidates.extend(attempt.defect_candidates)
            all_checkpoints.extend(attempt.checkpoints)
            all_blind_candidates.extend(attempt.blind_spot_candidates)
        if any_failed:
            outcome = ItemOutcome.failed.value
        else:
            outcome = last_outcome
        record["attempts"] = len(attempt_states)
        record["attempt_outcomes"] = attempt_outcomes
        record["observed_count"] = observed_count
        record["checkpoints"] = all_checkpoints
        record["checkpoints_total"] = len(all_checkpoints)
        record["checkpoints_passed"] = sum(1 for c in all_checkpoints if c["status"] == "passed")
        record["checkpoints_failed"] = sum(1 for c in all_checkpoints if c["status"] == "failed")
        if record["checkpoints_passed"] + record["checkpoints_failed"] > record["checkpoints_total"]:
            record["checkpoints_total"] = record["checkpoints_passed"] + record["checkpoints_failed"]
        record["defect_candidates"] = all_defect_candidates
        record["blind_spot_candidates"] = all_blind_candidates
        record["outcome"] = outcome
        passed_cp = record["checkpoints_passed"]
        total_cp = record["checkpoints_total"]
        record["what_was_verified"] = f"{passed_cp}/{total_cp} checkpoints passed across {len(attempt_states)} attempt(s)" if total_cp else "no checkpoints completed"

        # Run item cleanup steps (best effort, gated; not coverage).
        cleanup_attempt = AttemptState()
        if item.cleanup_steps:
            for idx, cstep in enumerate(item.cleanup_steps):
                if cleanup_attempt.stop:
                    break
                try:
                    self._execute_step(
                        item, cstep, 900 + idx, 0, cleanup_attempt,
                        evidence_label_override=f"cleanup-{cstep.label}",
                        logical_label=f"cleanup-{cstep.label}",
                    )
                except Exception as exc:
                    cleanup_attempt.add_checkpoint(cstep, 900 + idx, "blocked", "cleanup_failed", str(exc))
                    break
            self.ledger.event("item_cleanup", item_id=item.id, outcome=cleanup_attempt.plan_outcome(),
                              checkpoints=len(cleanup_attempt.checkpoints))
            if cleanup_attempt.stop:
                refs = [a.path for a in self.evidence.artifacts_for_item(item.id) if a.path]
                record["blind_spot_candidates"].append(self._failure_blind_spot(
                    item, item.id, BlindSpotReason.recovery_failed.value,
                    f"Item cleanup steps failed: {cleanup_attempt.checkpoints[-1]['detail'] if cleanup_attempt.checkpoints else 'unknown'}",
                    refs, verified=record["what_was_verified"]))
                if record["outcome"] == ItemOutcome.passed.value:
                    record["outcome"] = ItemOutcome.partial.value
        # Stop/pull/validate item video.
        try:
            video_art = self.evidence.stop_item_video(item.id)
            self.ledger.event("video_stopped", item_id=item.id, capture_status=video_art.capture_status,
                              path=video_art.path, bytes=video_art.bytes,
                              limitation_reason=video_art.limitation_reason)
            video_ref = video_art.path if video_art.capture_status == "ok" else video_art.evidence_id
        except Exception as exc:
            self.ledger.event("video_stopped", item_id=item.id, capture_status="limitation", error=str(exc))
            video_ref = ""
        # Enrich defect candidates with final video ref and evidence refs.
        item_artifacts = self.evidence.artifacts_for_item(item.id)
        existing_paths = {a.path for a in item_artifacts if a.path and a.capture_status == "ok"}
        for cand in record["defect_candidates"]:
            cand["evidence_refs"] = [r for r in cand["evidence_refs"] if r]
            if video_ref and video_ref not in cand["evidence_refs"]:
                cand["evidence_refs"].append(video_ref)
            if not cand["evidence_refs"]:
                cand["evidence_refs"] = [a.path for a in item_artifacts if a.path][:3] or ["manifest.json"]
        # Evidence limitations & required evidence audit.
        non_ok = [a for a in item_artifacts if a.capture_status != "ok"]
        missing_required = []
        if video_ref and not any(a.kind == "video" and a.capture_status == "ok" for a in item_artifacts):
            missing_required.append("video")
        if any(a.kind == "video" and a.capture_status != "ok" for a in item_artifacts):
            missing_required.append("video")
        for kind in ("screenshot_pre", "screenshot_post"):
            if not any(a.kind == kind and a.capture_status == "ok" for a in item_artifacts):
                missing_required.append(kind)
        refs_for_item = self.evidence.evidence_refs_for_item(item.id)
        if item.requirements and "fixture_server" in item.requirements:
            new_records = self._fixture_records()[item_fixture_start:]
            if new_records and (self.bundle_root / "fixtures/requests.jsonl").is_file():
                refs_for_item.append("fixtures/requests.jsonl")
        record["evidence_refs"] = refs_for_item
        # Expected private blackout is an expected protection limitation note (run-level blind spot, not failure).
        for a in item_artifacts:
            if a.limitation_reason == "private_screenshot_blocking_expected" and a.capture_status == "ok":
                record["blind_spot_candidates"].append({
                    "item_id": "run",
                    "topic": f"Private screenshot blocking observed for {item.id}",
                    "area": item.area,
                    "reason": BlindSpotReason.private_capture_blocked.value,
                    "reason_detail": "Private screenshot blocking produced expected black-frame capture; visual content is hidden by design.",
                    "what_was_verified": "Expected private blackout behavior confirmed via pixel validation.",
                    "evidence_refs": [a.path],
                    "residual_risk": "Private-mode visual content cannot be reviewed from screenshots by design.",
                    "recommended_followup": "Treat black-frame evidence as expected protection; no app defect unless blocking behavior itself fails.",
                    "created_at_iso": now_iso(),
                })
                break
        if missing_required:
            limitation_refs = [a.path for a in item_artifacts if a.capture_status == "ok"]
            limitation_refs.extend(a.evidence_id for a in non_ok)
            detail = "Required evidence incomplete: " + ", ".join(sorted(set(missing_required)))
            record["evidence_blind_spot_candidates"].append({
                "item_id": item.id,
                "topic": f"Incomplete evidence capture for {item.title}",
                "area": item.area,
                "reason": BlindSpotReason.capture_incomplete.value,
                "reason_detail": detail,
                "what_was_verified": record["what_was_verified"],
                "evidence_refs": limitation_refs or ["manifest.json"],
                "residual_risk": "Outcome cannot be fully audited visually for the affected capture.",
                "recommended_followup": "Inspect evidence limitations and re-capture on a supported capture surface.",
                "created_at_iso": now_iso(),
            })
            if record["outcome"] == ItemOutcome.passed.value:
                record["outcome"] = ItemOutcome.partial.value
                record["notes"] = (record["notes"] + " " + detail).strip()
        if not record["notes"]:
            if record["outcome"] == ItemOutcome.failed.value:
                failing = next((c for c in all_checkpoints if c["status"] == "failed"), all_checkpoints[-1] if all_checkpoints else {})
                record["notes"] = f"{failing.get('reason', 'failed')}: {failing.get('detail', '')}".strip()
            elif record["outcome"] == ItemOutcome.blocked.value:
                blocked_cp = next((c for c in all_checkpoints if c["status"] in ("blocked", "skipped")), {})
                record["notes"] = f"Blocked: {blocked_cp.get('reason', 'precondition_blocked')} — {blocked_cp.get('detail', '')}".strip()
            elif record["outcome"] == ItemOutcome.partial.value:
                record["notes"] = "Partially verified; some checkpoints were blocked/skipped."
            else:
                record["notes"] = "All gated checkpoints passed."
        record["ended_at_iso"] = now_iso()
        self._audit_ui_coverage(item, record)
        self.ledger.event("item_outcome", item_id=item.id, outcome=record["outcome"],
                          attempts=record["attempts"], notes=record["notes"])
        return record

    def _audit_ui_coverage(self, item: CoverageInventoryItem, record: dict[str, Any]) -> None:
        # Collect interactive elements observed in item's layout artifacts/snapshots via saved layout artifacts.
        layouts = [a for a in self.evidence.artifacts_for_item(item.id) if a.kind.startswith("layout")]
        allowed = self._inventory_selectors + self._incidental_selectors
        snapshot = LayoutSnapshot()
        for art in layouts[:8]:
            if art.capture_status != "ok":
                continue
            path = self.bundle_root / art.path
            if not path.is_file():
                continue
            try:
                parsed = parse_layout(path.read_text(encoding="utf-8"))
            except Exception:
                continue
            for element in parsed.interactive_elements(self.package):
                key = f"{element.get('text')}|{element.get('desc')}|{element.get('resource_id')}|{element.get('class')}"
                if key in self._unmapped_seen:
                    continue
                if not any(selector_matches_interactive(element, sel, self.package, snapshot) for sel in allowed):
                    self._unmapped_seen.add(key)
                    record["blind_spot_candidates"].append({
                        "item_id": "run",
                        "topic": f"Unmapped interactive element on {item.id}: {element.get('text') or element.get('desc') or element.get('resource_id') or element.get('class')}",
                        "area": item.area,
                        "reason": BlindSpotReason.unmapped_interactive_element.value,
                        "reason_detail": "Observed interactive app element is not referenced by any inventory selector or incidental allowlist: " + json.dumps(element, ensure_ascii=False),
                        "what_was_verified": f"Element observed on visited screen during {item.id}",
                        "evidence_refs": [art.path],
                        "residual_risk": "Newly added or renamed control may not be covered by inventory.",
                        "recommended_followup": "Review element and add a coverage inventory item/selector or explicit incidental allowlist entry.",
                        "created_at_iso": now_iso(),
                    })

    def _write_bundle(self, final: bool = False) -> dict[str, Any]:
        from .report import build_report_bundle
        cleanup_actions = [a.to_dict() for a in self.cleanup.actions]
        cleanup_status = "ok" if cleanup_actions and all(a["status"] == "ok" for a in cleanup_actions) else ("issues" if cleanup_actions else "not_run")
        failed_cleanup = [a for a in cleanup_actions if a["status"] == "failed"]
        if final and failed_cleanup and not any(b.get("reason") in ("recovery_failed", "environment_unavailable") for r in self.records for b in r.get("blind_spot_candidates", [])):
            self.records.append({
                "item_id": "run",
                "area": "run",
                "title": "Cleanup restore failure",
                "baseline": "fresh_install",
                "outcome": ItemOutcome.blocked.value,
                "attempted": False,
                "attempts": 0,
                "attempt_outcomes": [],
                "observed_count": 0,
                "checkpoints_total": 0,
                "checkpoints_passed": 0,
                "checkpoints_failed": 0,
                "checkpoints": [],
                "defect_candidates": [],
                "blind_spot_candidates": [{
                    "item_id": "run",
                    "topic": "Cleanup/restore failure",
                    "area": "run",
                    "reason": BlindSpotReason.recovery_failed.value,
                    "reason_detail": "; ".join(f"{a['action']}: {a.get('error') or a.get('after_value')}" for a in failed_cleanup),
                    "what_was_verified": "cleanup attempted in finally; failures logged",
                    "evidence_refs": ["logs/cleanup.json"],
                    "residual_risk": "Device or app baseline may not be fully restored.",
                    "recommended_followup": "Inspect logs/cleanup.json and restore device settings manually.",
                    "created_at_iso": now_iso(),
                }],
                "evidence_blind_spot_candidates": [],
                "evidence_refs": ["logs/cleanup.json"],
                "started_at_iso": "",
                "ended_at_iso": now_iso(),
                "notes": "Cleanup failure",
                "what_was_verified": "cleanup attempted",
            })
        cleanup_summary = {
            "status": cleanup_status,
            "log_path": "logs/cleanup.json",
            "actions": cleanup_actions,
            "restored_ok": cleanup_status == "ok" and bool(cleanup_actions) and not failed_cleanup,
            "fixture_stopped": any(a["action"] == "stop_fixture_server" and a["status"] == "ok" for a in cleanup_actions),
            "reverse_removed": any(a["action"] == "remove_adb_reverse" and a["status"] == "ok" for a in cleanup_actions),
        }
        self.run_manifest["ended_at_iso"] = self.run_manifest.get("ended_at_iso") or now_iso()
        self.run_manifest["status"] = "aborted" if self.aborted_reason else ("completed" if final else self.run_manifest.get("status", "running"))
        if self.aborted_reason:
            self.run_manifest["abort_reason"] = self.aborted_reason
        self.run_manifest["cleanup"] = cleanup_summary
        self.run_manifest["baselines_applied"] = list(self.baseline.transitions)
        try:
            self.capture_recorder.flush()
        except Exception as exc:
            self.ledger.event("mandate_capture_flush_error", error=str(exc))
        report = build_report_bundle(
            self.bundle_root,
            run_manifest=self.run_manifest,
            inventory_items=self.inventory.items,
            records=self.records,
            cleanup=cleanup_summary,
            evidence_manifest=self.evidence.manifest.to_dict(),
            inventory_version=self.inventory.inventory_version,
        )
        self.run_manifest["counts"] = report["run"]["counts"]
        return report

    def execute(self) -> dict[str, Any]:
        selected = self.inventory.items_for_areas((self.selection or {}).get("areas_filter"))
        started_cleanup = False
        try:
            self.cleanup.capture()
            self.cleanup.enable_stay_awake()
            started_cleanup = True
            # Ensure fixture reverse mapping exists for the running fixture server.
            if self.fixture_server is not None and self.fixture_port:
                try:
                    existing = self.device.list_reverse()
                    if not any(f"tcp:{self.fixture_port}" in line for line in existing):
                        self.device.add_reverse(self.fixture_port)
                    self.run_manifest.setdefault("fixture", {})["reverse_established"] = True
                    self.ledger.event("fixture_reverse", port=self.fixture_port, ok=True)
                except Exception as exc:
                    self.run_manifest.setdefault("fixture", {})["reverse_established"] = False
                    self.ledger.event("fixture_reverse", port=self.fixture_port, ok=False, error=str(exc))
            for item in selected:
                if self.aborted_reason:
                    break
                try:
                    record = self._run_item(item)
                except RunAborted as exc:
                    self.aborted_reason = exc.reason
                    break
                self.records.append(record)
                self.records_by_id[record["item_id"]] = record
                try:
                    self._write_bundle(final=False)
                except Exception as exc:
                    self.ledger.event("incremental_report_error", error=str(exc))
        finally:
            # Stop any recordings still marked recording.
            for item_id, state in list(self.evidence.manifest.recording_state.items()):
                if state.get("status") == "recording":
                    try:
                        self.evidence.stop_item_video(item_id)
                    except Exception:
                        pass
            if self.fixture_server is not None:
                try:
                    self.fixture_server.stop()
                    self.cleanup.record("stop_fixture_server", f"127.0.0.1:{self.fixture_port}", "running", "stopped", "ok")
                except Exception as exc:
                    self.cleanup.record("stop_fixture_server", f"127.0.0.1:{self.fixture_port}", "running", "stopped", "failed", str(exc))
            if started_cleanup:
                try:
                    self.cleanup.execute_system_cleanup()
                except Exception as exc:
                    self.cleanup.record("cleanup_exception", "cleanup", "ok", "failed", "failed", str(exc))
            self.run_manifest["ended_at_iso"] = now_iso()
            report = self._write_bundle(final=True)
            self.ledger.event("run_finalized", status=self.run_manifest.get("status"),
                              abort_reason=self.aborted_reason, counts=report["run"]["counts"])
            self.ledger.close()
        return report



def _repo_commit(repo_root: str) -> str:
    try:
        import subprocess
        proc = subprocess.run(["git", "-C", repo_root, "rev-parse", "HEAD"], stdout=subprocess.PIPE,
                              stderr=subprocess.PIPE, timeout=10, check=False)
        if proc.returncode != 0:
            return "unavailable"
        commit = proc.stdout.decode("utf-8", errors="replace").strip()
        status = subprocess.run(["git", "-C", repo_root, "status", "--porcelain"], stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, timeout=10, check=False)
        dirty = bool(status.stdout.strip())
        return f"{commit}{'-dirty' if dirty else ''}"
    except Exception:
        return "unavailable"
