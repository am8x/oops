"""Scenario runner: gated item execution, evidence lifecycle, baselines, cleanup, ledger."""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import time
from typing import Any, Callable

from .device import (
    CleanupController, DeviceError, DeviceTransport, PreflightResult, SafetyViolation,
    now_iso,
)
from .evidence import EvidenceRecorder
from .inventory import Inventory
from .layout import (
    LayoutNode, LayoutSnapshot, MatchResult, evaluate_predicates, parse_layout,
    resolve_selector, selector_matches_interactive,
)
from .models import (
    BlindSpotReason, CoordinateRegion, CoverageInventoryItem, DefectClassification, GateCheck,
    ItemOutcome, KeyName, PreActionGateResult, ScenarioStep, Selector, StatePredicate,
    SystemSurfaceProcedure, walk_steps,
)
from . import PACK_VERSION


class RunAborted(RuntimeError):
    def __init__(self, reason: str, detail: str = ""):
        self.reason = reason
        super().__init__(f"{reason}: {detail}" if detail else reason)


class DeviceDisconnected(RunAborted):
    pass


class LedgerWriter:
    def __init__(self, path: str | Path, run_id: str):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.run_id = run_id
        self._fh = open(self.path, "a", encoding="utf-8", buffering=1)

    def event(self, event_type: str, **fields: Any) -> dict[str, Any]:
        record = {"event": event_type, "run_id": self.run_id, "ts": now_iso()}
        record.update(fields)
        self._fh.write(json.dumps(record, ensure_ascii=False) + "\n")
        self._fh.flush()
        return record

    def close(self) -> None:
        try:
            self._fh.flush()
            self._fh.close()
        except Exception:
            pass


@dataclass
class AttemptState:
    checkpoints: list[dict[str, Any]] = field(default_factory=list)
    defect_candidates: list[dict[str, Any]] = field(default_factory=list)
    blind_spot_candidates: list[dict[str, Any]] = field(default_factory=list)
    evidence_refs: list[str] = field(default_factory=list)
    stop: bool = False

    def add_checkpoint(self, step: ScenarioStep, step_index: int, status: str, reason: str,
                       detail: str, predicates: list[dict[str, Any]] | None = None,
                       expected: str = "", observed: str = "") -> dict[str, Any]:
        cp = {
            "step_index": step_index,
            "step_label": step.label,
            "status": status,
            "reason": reason,
            "detail": detail,
            "predicates": predicates or [],
            "expected": expected,
            "observed": observed,
            "at_iso": now_iso(),
        }
        self.checkpoints.append(cp)
        if status in ("failed", "blocked", "skipped"):
            self.stop = True
        return cp

    def plan_outcome(self) -> str:
        statuses = [c["status"] for c in self.checkpoints]
        if any(s == "failed" for s in statuses):
            return ItemOutcome.failed.value
        if any(s in ("blocked", "skipped") for s in statuses):
            return ItemOutcome.partial.value if any(s == "passed" for s in statuses) else ItemOutcome.blocked.value
        return ItemOutcome.passed.value

    def observed_failure(self) -> bool:
        return any(c["status"] == "failed" for c in self.checkpoints)


@dataclass
class GateData:
    gate: PreActionGateResult
    snapshot: LayoutSnapshot
    raw: str
    screenshot: bytes
    pre_artifacts: list[Any]
    target_node: LayoutNode | None


def _selector_desc(sel: Selector) -> str:
    data = sel.to_dict()
    return json.dumps(data, ensure_ascii=False, sort_keys=True)


def _predicate_desc(pred: StatePredicate) -> str:
    if pred.kind in ("element_visible", "element_absent", "element_text", "element_state") and pred.selector:
        extra = ""
        if pred.expected is not None:
            extra = f" expected={pred.expected!r}"
        if pred.regex:
            extra = f" regex={pred.regex!r}"
        return f"{pred.kind}({_selector_desc(pred.selector)}{extra})"
    if pred.kind in ("screen_contains", "screen_absent"):
        return f"{pred.kind}({pred.texts})"
    if pred.kind == "foreground_app":
        return f"foreground_app({pred.package or 'target'})"
    if pred.kind in ("fixture_request_seen", "fixture_request_absent"):
        return f"{pred.kind}({pred.method or 'ANY'} {pred.path_prefix} q={pred.query_contains})"
    return pred.kind


def _predicates_desc(preds: list[StatePredicate]) -> str:
    return "; ".join(_predicate_desc(p) for p in preds) if preds else "none"


def _result_details(results: list[Any]) -> str:
    failures = [r for r in results if not r.passed]
    if not failures:
        return "all predicates passed"
    return "; ".join(f"{r.kind}: {r.reason} ({r.detail})" for r in failures)


class BaselineManager:
    """Applies and records baseline profiles using gated UI setup (not coverage)."""

    ORDER = ["fresh_install", "onboarded", "fixture_ready"]

    def __init__(self, runner: "ScenarioRunner", ui_recipe_hook: Callable[[str], tuple[bool, str]] | None = None):
        self.runner = runner
        self.ui_recipe_hook = ui_recipe_hook
        self.current_profile: str | None = None
        self.transitions: list[dict[str, Any]] = []
        self._apply_counts: dict[str, int] = {}

    def ensure(self, profile: str, item_id: str = "", force: bool = False) -> tuple[bool, list[dict[str, Any]]]:
        if profile not in self.ORDER:
            return False, [{"profile": profile, "status": "failed", "applied_at_iso": now_iso(), "detail": "unknown profile"}]
        if force:
            self.current_profile = None
        target_idx = self.ORDER.index(profile)
        if not force and self.current_profile is not None and self.ORDER.index(self.current_profile) >= target_idx:
            if profile == "fresh_install":
                if self._fresh_state_satisfied():
                    self.runner.ledger.event("baseline_check", profile=self.current_profile,
                                             requested=profile, item_id=item_id, ok=True)
                    return True, []
                self.current_profile = None
            else:
                if self._reset_app_home():
                    self.runner.ledger.event("baseline_check", profile=self.current_profile,
                                             requested=profile, item_id=item_id, ok=True)
                    return True, []
                # Never wipe/re-onboard an already-onboarded app just because home
                # could not be reached. Fail this item's baseline check instead.
                detail = (f"{profile} baseline check failed: home screen for "
                          f"{self.runner.package} could not be reached")
                transition = {
                    "profile": profile,
                    "applied_at_iso": now_iso(),
                    "status": "failed",
                    "evidence_refs": [],
                    "detail": detail,
                }
                self.transitions.append(transition)
                self.runner.run_manifest["baselines_applied"] = list(self.transitions)
                self.runner.ledger.event("baseline_check", profile=self.current_profile,
                                         requested=profile, item_id=item_id, ok=False,
                                         detail=detail)
                return False, [transition]
        applied_now: list[dict[str, Any]] = []
        for idx in range(target_idx + 1):
            prof = self.ORDER[idx]
            if not force and self.current_profile is not None and self.ORDER.index(self.current_profile) >= idx:
                continue
            if prof == "fixture_ready" and self.current_profile is not None:
                if not self._reset_app_home():
                    detail = (f"fixture_ready baseline could not reach home screen for "
                              f"{self.runner.package}; setup not attempted")
                    transition = {
                        "profile": prof,
                        "applied_at_iso": now_iso(),
                        "status": "failed",
                        "evidence_refs": [],
                        "detail": detail,
                    }
                    self.transitions.append(transition)
                    applied_now.append(transition)
                    self.runner.run_manifest["baselines_applied"] = list(self.transitions)
                    self.runner.ledger.event("baseline_transition", profile=prof,
                                             status="failed", detail=detail,
                                             evidence_refs=[], item_id=item_id)
                    return False, applied_now
            ok, detail, refs = self._apply(prof)
            transition = {
                "profile": prof,
                "applied_at_iso": now_iso(),
                "status": "ok" if ok else "failed",
                "evidence_refs": refs,
                "detail": detail,
            }
            self.transitions.append(transition)
            applied_now.append(transition)
            self.runner.run_manifest["baselines_applied"] = list(self.transitions)
            self.runner.ledger.event("baseline_transition", profile=prof, status=transition["status"],
                                     detail=detail, evidence_refs=refs, item_id=item_id)
            if not ok:
                return False, applied_now
            self.current_profile = prof
        return True, applied_now

    def _fresh_state_satisfied(self) -> bool:
        runner = self.runner
        try:
            snap = parse_layout(runner.device.layout_raw())
            if snap.focused_package != runner.package:
                return False
            joined = "\n".join(snap.all_text(runner.package))
            return "Let me in" in joined or "The web," in joined
        except Exception:
            return False

    def _reset_app_home(self) -> bool:
        runner = self.runner
        home_markers = ("Search or enter an address", "New tab or search", "Page options")

        def _home_snapshot(snap) -> bool:
            if snap.focused_package != runner.package or snap.ime_visible:
                return False
            joined = "\n".join(snap.all_text(runner.package))
            return any(m in joined for m in home_markers)

        try:
            if _home_snapshot(parse_layout(runner.device.layout_raw())):
                return True
        except Exception:
            pass
        try:
            runner.device.force_stop(runner.package)
            runner.device.launch_app(runner.package)
        except Exception:
            return False
        prior_item = getattr(runner, "baseline_item", None)
        if prior_item is None:
            runner.baseline_item = _BaselineItemStub(runner.package, "baseline_reset")
        backs = 0
        try:
            polls = 16
            for _ in range(polls):
                try:
                    state = runner.device.device_state()
                    if not state.get("awake") or state.get("keyguard_showing"):
                        return False
                    snap = parse_layout(runner.device.layout_raw())
                    if snap.focused_package == runner.package and snap.ime_visible and backs < 2:
                        if self._baseline_press_back("baseline_reset", f"baseline-reset-back-{backs + 1}"):
                            backs += 1
                            continue
                    if _home_snapshot(snap):
                        return True
                except Exception:
                    pass
                if runner.settle_poll_interval > 0:
                    time.sleep(runner.settle_poll_interval)
            return False
        finally:
            runner.baseline_item = prior_item

    def _apply(self, profile: str) -> tuple[bool, str, list[str]]:
        runner = self.runner
        device = runner.device
        count = self._apply_counts.get(profile, 0)
        self._apply_counts[profile] = count + 1
        pseudo_item_id = f"baseline_{profile}" if count == 0 else f"baseline_{profile}_{count + 1:02d}"
        runner.evidence.start_item_video(pseudo_item_id)
        ev_refs: list[str] = []
        ok = False
        detail = ""
        try:
            if profile == "fresh_install":
                device.force_stop(runner.package)
                device.clear_data(runner.package)
                if not device.package_info(runner.package).get("installed"):
                    if not runner.apk_path:
                        raise RuntimeError(f"package {runner.package} missing and no --apk supplied")
                    device.install_apk(runner.apk_path)
                device.launch_app(runner.package)
                ok, detail = self._verify_app_foreground(pseudo_item_id, profile)
                if ok and not self._fresh_state_satisfied():
                    ok, detail = False, "fresh_install state did not show onboarding welcome markers"
            else:
                if self.ui_recipe_hook is not None:
                    ok, detail = self.ui_recipe_hook(profile)
                    if ok:
                        ok, detail = self._verify_app_foreground(pseudo_item_id, profile)
                elif profile == "onboarded":
                    ok, detail = self._onboarding_recipe(pseudo_item_id, profile)
                else:
                    ok, detail = self._fixture_ready_recipe(pseudo_item_id, profile)
            if ok:
                self._capture_evidence(pseudo_item_id, f"baseline-{profile}", reset=False)
                ok, detail = self._verify_app_foreground(pseudo_item_id, profile)
        except Exception as exc:
            ok = False
            detail = f"baseline transition exception: {exc}"
        finally:
            try:
                art = runner.evidence.stop_item_video(pseudo_item_id)
                if art.capture_status == "ok":
                    ev_refs.append(art.path)
                else:
                    ev_refs.append(art.evidence_id)
            except Exception:
                pass
        ev_refs.extend(
            a.path for a in runner.evidence.artifacts_for_item(pseudo_item_id)
            if a.kind.startswith("screenshot") and a.capture_status == "ok"
        )
        return ok, detail, ev_refs

    def _capture_evidence(self, item_id: str, label: str, reset: bool = True) -> list[Any]:
        runner = self.runner
        try:
            raw = runner.device.layout_raw()
            snap = parse_layout(raw)
        except Exception:
            raw = "{}"
            snap = None
        shot = b""
        try:
            shot = runner.device.screenshot_png()
        except Exception:
            pass
        arts = [
            runner.evidence.capture_screenshot(item_id, label, "post", image=shot or None),
            runner.evidence.save_layout_snapshot(item_id, label, "post", raw),
        ]
        return arts

    def _verify_app_foreground(self, item_id: str, label: str) -> tuple[bool, str]:
        runner = self.runner
        deadline = time.monotonic() + 12.0
        last_focus = ""
        polls = 0
        while True:
            try:
                state = runner.device.device_state()
                if not state.get("awake") or state.get("keyguard_showing"):
                    return False, "device locked or asleep during baseline"
                snap = parse_layout(runner.device.layout_raw())
                last_focus = snap.focused_package
                if last_focus == runner.package and snap.windows_for_package(runner.package):
                    return True, f"{label} verified foreground package {runner.package}"
            except Exception as exc:
                last_focus = f"error: {exc}"
            polls += 1
            if time.monotonic() >= deadline or polls >= 30:
                break
            if runner.settle_poll_interval > 0:
                time.sleep(runner.settle_poll_interval)
        return False, f"{label} baseline failed: target package not foreground (observed '{last_focus}')"

    def _baseline_tap_selector(self, item_id: str, label: str, selector: Selector,
                               expect_after: list[StatePredicate] | None = None) -> bool:
        runner = self.runner
        step = ScenarioStep(label="s01-step", action="tap", target=selector,
                            expect_after=expect_after or [], timeout_ms=4000)
        attempt = AttemptState()
        runner._execute_step(runner.baseline_item, step, 0, 1, attempt,
                             evidence_label_override=label, logical_label=label,
                             baseline_item_id=item_id, baseline_mode=True)
        return not attempt.stop and attempt.plan_outcome() == "passed"

    def _onboarding_recipe(self, item_id: str, label: str) -> tuple[bool, str]:
        runner = self.runner
        prior_item = getattr(runner, "baseline_item", None)
        runner.baseline_item = _BaselineItemStub(runner.package, item_id)
        try:
            self._capture_evidence(item_id, f"baseline-{label}-start", reset=False)
            buttons = ["Let me in", "Go on", "Onward", "Not now", "Set default", "Done", "Continue", "Get started"]
            home_markers = ("Search or enter an address", "Page options", "New tab or search")
            backs = 0
            for idx in range(12):
                snap = parse_layout(runner.device.layout_raw())
                if snap.focused_package != runner.package:
                    return False, "target app lost foreground during onboarding baseline"
                joined = "\n".join(snap.all_text(runner.package))
                if any(m in joined for m in home_markers):
                    if snap.ime_visible and backs < 2:
                        if self._baseline_press_back(item_id, f"baseline-onboarding-dismiss-{backs + 1}"):
                            backs += 1
                            continue
                        return False, "failed to dismiss keyboard/search sheet after onboarding"
                    if not snap.ime_visible:
                        return True, "onboarding markers absent; returning-user/home screen verified"
                tapped = False
                for text in buttons:
                    candidate_selectors = [
                        Selector(content_desc=text), Selector(text=text),
                        Selector(content_desc_contains=text), Selector(text_contains=text),
                    ]
                    res = None
                    for sel in candidate_selectors:
                        r = resolve_selector(snap, sel, runner.package)
                        if r.ok and r.node is not None:
                            res = r
                            break
                    if res is not None and res.node is not None:
                        ok = self._baseline_tap_node(
                            item_id, f"baseline-onboarding-{idx + 1:02d}", res.node)
                        if not ok:
                            return False, f"failed to tap onboarding button '{text}'"
                        tapped = True
                        break
                if not tapped:
                    return False, "no onboarding CTA found and home markers are absent"
            return False, "onboarding did not complete within 12 steps"
        finally:
            runner.baseline_item = prior_item

    def _baseline_press_back(self, item_id: str, label: str) -> bool:
        runner = self.runner
        step = ScenarioStep(label="s01-step", action="press_key", key=KeyName.back,
                            expect_after=[StatePredicate(kind="foreground_app")], timeout_ms=4000)
        attempt = AttemptState()
        runner._execute_step(runner.baseline_item, step, 0, 1, attempt,
                             evidence_label_override=label, logical_label=label,
                             baseline_item_id=item_id, baseline_mode=True)
        return not attempt.stop and attempt.plan_outcome() == "passed"

    def _baseline_tap_node(self, item_id: str, label: str, node: LayoutNode) -> bool:
        runner = self.runner
        step = ScenarioStep(label="s01-step", action="tap",
                            target=Selector(resource_id=node.resource_id or "unknown"),
                            expect_after=[StatePredicate(kind="foreground_app")])
        attempt = AttemptState()
        # Resolve by exact node bounds via synthetic selector matching text/resource; fall back to selectors.
        selector = Selector(text=node.text) if node.text else (Selector(content_desc=node.content_desc) if node.content_desc else (Selector(resource_id=node.resource_id) if node.resource_id else None))
        if selector is None:
            return False
        step.target = selector
        step.expect_after = [StatePredicate(kind="foreground_app")]
        runner._execute_step(runner.baseline_item, step, 0, 1, attempt,
                             evidence_label_override=label, logical_label=label,
                             baseline_item_id=item_id, baseline_mode=True)
        return not attempt.stop and attempt.plan_outcome() == "passed"

    def _baseline_tap_node_bounds(self, item_id: str, label: str, node: LayoutNode) -> bool:
        """Taps an unlabeled control (e.g. a Compose toggle) via its visible bounds using the
        baseline-only coordinate allowlist; still gated by foreground/awake/settled checks."""
        runner = self.runner
        if not node.bounds or node.bounds[2] <= node.bounds[0] or node.bounds[3] <= node.bounds[1]:
            return False
        item = runner.baseline_item
        previous_region = getattr(item, "allow_coordinate_region", None)
        x = (node.bounds[0] + node.bounds[2]) // 2
        y = (node.bounds[1] + node.bounds[3]) // 2
        item.allow_coordinate_region = CoordinateRegion(
            reason="fixture baseline labeled-control tap within visible app bounds",
            bounds=[0, 0, 4000, 4000],
        )
        try:
            step = ScenarioStep(label="s01-step", action="tap", point=[x, y],
                                expect_after=[StatePredicate(kind="foreground_app")], timeout_ms=4000)
            attempt = AttemptState()
            runner._execute_step(runner.baseline_item, step, 0, 1, attempt,
                                 evidence_label_override=label, logical_label=label,
                                 baseline_item_id=item_id, baseline_mode=True)
            return not attempt.stop and attempt.plan_outcome() == "passed"
        finally:
            item.allow_coordinate_region = previous_region

    def _fixture_ready_recipe(self, item_id: str, label: str) -> tuple[bool, str]:
        runner = self.runner
        prior_item = getattr(runner, "baseline_item", None)
        runner.baseline_item = _BaselineItemStub(runner.package, item_id)
        try:
            self._capture_evidence(item_id, f"baseline-{label}-start", reset=False)
            # 1. Ensure an active browser surface exists (empty-start home has no page options
            # until a tab/page is opened), then ensure Settings root is open via the tab overview
            # Settings entry (the page-options menu no longer carries a Settings item).
            snap = parse_layout(runner.device.layout_raw())
            settings_root_markers = (
                self._screen_has(snap, "Search settings")
                or (self._screen_has(snap, "Privacy") and self._screen_has(snap, "General"))
            )
            if not settings_root_markers and not self._screen_has(snap, "Page options"):
                if not self._open_fixture_baseline_tab(item_id, label):
                    return False, "could not open a baseline tab for fixture configuration"
                snap = parse_layout(runner.device.layout_raw())
                settings_root_markers = (
                    self._screen_has(snap, "Search settings")
                    or (self._screen_has(snap, "Privacy") and self._screen_has(snap, "General"))
                )
            if not settings_root_markers:
                settings_selectors = [
                    Selector(content_desc="Settings"),
                    Selector(text="Settings"),
                ]
                tapped_settings = self._tap_first(
                    snap, item_id, f"baseline-{label}-tap-settings", settings_selectors)
                if not tapped_settings:
                    tabs_selectors = [
                        Selector(content_desc_contains="Open tabs"),
                        Selector(text_contains="Open tabs"),
                    ]
                    opened_tabs = self._tap_first(
                        snap, item_id, f"baseline-{label}-open-tabs", tabs_selectors)
                    if not opened_tabs:
                        # A transient sheet/menu may be covering the bottom chrome; dismiss it once.
                        self._baseline_press_back(item_id, f"baseline-{label}-dismiss-sheet")
                        snap = parse_layout(runner.device.layout_raw())
                        if not self._screen_has(snap, "Open tabs"):
                            if not self._open_fixture_baseline_tab(item_id, label):
                                return False, "could not reopen baseline tab for fixture configuration"
                            snap = parse_layout(runner.device.layout_raw())
                        opened_tabs = self._tap_first(
                            snap, item_id, f"baseline-{label}-open-tabs", tabs_selectors)
                    if not opened_tabs:
                        return False, "could not open tab overview for fixture baseline"
                    time.sleep(runner.settle_poll_interval)
                    snap = parse_layout(runner.device.layout_raw())
                    if not self._tap_first(snap, item_id, f"baseline-{label}-tap-settings",
                                           settings_selectors):
                        return False, "could not tap Settings from tab overview"
                time.sleep(runner.settle_poll_interval)
                snap = parse_layout(runner.device.layout_raw())
            # 2. Settings root -> Secure connections -> HTTPS-Only Mode -> disable if enabled.
            if self._screen_has(snap, "Search settings"):
                self._tap_first(snap, item_id, f"baseline-{label}-secure-connections",
                                [Selector(text="Secure connections")])
                time.sleep(runner.settle_poll_interval)
                snap = parse_layout(runner.device.layout_raw())
            if self._screen_has(snap, "HTTPS-Only Mode") and not self._screen_has(snap, "Search settings"):
                self._tap_first(snap, item_id, f"baseline-{label}-https-only",
                                [Selector(text="HTTPS-Only Mode")])
                time.sleep(runner.settle_poll_interval)
                snap = parse_layout(runner.device.layout_raw())
            # Current UI exposes a master toggle (checked = enabled) plus mode choices; legacy
            # builds exposed an explicit "Off" radio/option.
            toggle_sel = Selector(clickable=True, checkable=True, checked=True)
            toggle_res = resolve_selector(snap, toggle_sel, runner.package)
            if toggle_res.ok and toggle_res.node is not None:
                if not self._baseline_tap_node_bounds(item_id, f"baseline-{label}-https-off", toggle_res.node):
                    return False, "could not disable HTTPS-Only Mode in fixture baseline"
                time.sleep(runner.settle_poll_interval)
                snap = parse_layout(runner.device.layout_raw())
            elif self._screen_has(snap, "Off"):
                if not self._tap_first(snap, item_id, f"baseline-{label}-https-off",
                                       [Selector(text="Off", clickable=True), Selector(text="Off")]):
                    return False, "could not select HTTPS-Only Off in fixture baseline"
                time.sleep(runner.settle_poll_interval)
                snap = parse_layout(runner.device.layout_raw())
            # 3. Back to Settings root, then Search -> Default search engine -> Add.
            for _ in range(3):
                if self._screen_has(snap, "Search settings") or (self._screen_has(snap, "Search") and self._screen_has(snap, "Privacy")):
                    break
                self._baseline_press_back(item_id, f"baseline-{label}-back")
                snap = parse_layout(runner.device.layout_raw())
            if not self._tap_first(snap, item_id, f"baseline-{label}-search-row", [Selector(text="Search")]):
                return False, "could not open Settings Search category for fixture baseline"
            snap = parse_layout(runner.device.layout_raw())
            if not self._tap_first(snap, item_id, f"baseline-{label}-default-engine",
                                   [Selector(text="Default search engine")]):
                return False, "could not open Default search engine for fixture baseline"
            snap = parse_layout(runner.device.layout_raw())
            if not self._tap_first(snap, item_id, f"baseline-{label}-add-engine",
                                   [Selector(text="Add search engine")]):
                return False, "could not open Add search engine for fixture baseline"
            # 4. Add engine form: two EditText fields (Name, URL).
            ok = self._fill_engine_form(item_id, label)
            if not ok:
                return False, "could not add fixture search engine via UI"
            return True, "fixture_ready baseline configured HTTPS-Only Off and fixture engine via UI"
        finally:
            runner.baseline_item = prior_item

    def _open_fixture_baseline_tab(self, item_id: str, label: str) -> bool:
        """Opens the browser search/address sheet and commits about:blank from the empty start
        screen so page-options/settings navigation is available for fixture baseline setup."""
        runner = self.runner
        snap = parse_layout(runner.device.layout_raw())
        address_selectors = [
            Selector(text_contains="Search or enter an address"),
            Selector(content_desc_contains="Search or enter an address"),
        ]
        addressed = self._tap_first(snap, item_id, f"baseline-{label}-open-address", address_selectors)
        if not addressed:
            return False
        time.sleep(runner.settle_poll_interval)
        type_step = ScenarioStep(
            label="s02-step",
            action="type_text",
            target=Selector(cls="android.widget.EditText"),
            text="about:blank",
            expect_after=[StatePredicate(kind="foreground_app")],
            timeout_ms=4000,
        )
        attempt = AttemptState()
        runner._execute_step(
            runner.baseline_item, type_step, 0, 2, attempt,
            evidence_label_override=f"baseline-{label}-type-blank",
            logical_label=f"baseline-{label}-type-blank",
            baseline_item_id=item_id, baseline_mode=True,
        )
        if attempt.stop:
            return False
        enter_step = ScenarioStep(
            label="s03-step",
            action="press_key",
            key=KeyName.enter,
            expect_after=[StatePredicate(kind="foreground_app")],
            timeout_ms=8000,
        )
        attempt = AttemptState()
        runner._execute_step(
            runner.baseline_item, enter_step, 0, 3, attempt,
            evidence_label_override=f"baseline-{label}-commit-blank",
            logical_label=f"baseline-{label}-commit-blank",
            baseline_item_id=item_id, baseline_mode=True,
        )
        if attempt.stop:
            return False
        deadline = time.monotonic() + 8.0
        while time.monotonic() < deadline:
            time.sleep(runner.settle_poll_interval)
            snap = parse_layout(runner.device.layout_raw())
            if self._screen_has(snap, "Page options"):
                return True
        return False

    def _screen_has(self, snap: LayoutSnapshot, needle: str) -> bool:
        joined = "\n".join(snap.all_text(self.runner.package))
        return needle in joined

    def _tap_first(self, snap: LayoutSnapshot, item_id: str, label: str,
                   selectors: list[Selector]) -> bool:
        for sel in selectors:
            res = resolve_selector(snap, sel, self.runner.package)
            if res.ok and res.node is not None:
                return self._baseline_tap_node(item_id, label, res.node)
        return False

    def _baseline_press_back(self, item_id: str, label: str) -> bool:
        runner = self.runner
        step = ScenarioStep(label="s01-step", action="press_key", key=KeyName.back,
                            expect_after=[StatePredicate(kind="foreground_app")])
        attempt = AttemptState()
        runner._execute_step(runner.baseline_item, step, 0, 1, attempt,
                             evidence_label_override=label, logical_label=label,
                             baseline_item_id=item_id, baseline_mode=True)
        return not attempt.stop

    def _fill_engine_form(self, item_id: str, label: str) -> bool:
        runner = self.runner
        url = f"http://127.0.0.1:{runner.fixture_port or 0}/search?q=%s"
        for idx, (field_label, value) in enumerate((("name", "Oops Fixture"), ("url", url))):
            snap = parse_layout(runner.device.layout_raw())
            fields = [n for w in snap.windows_for_package(runner.package) for n in w.nodes
                      if not n.hidden and not n.off_screen and n.bounds and
                      (n.editable or "EditText" in n.cls)]
            fields.sort(key=lambda n: (n.bounds[1], n.bounds[0]))
            if len(fields) <= idx:
                return False
            node = fields[idx]
            if not self._baseline_tap_node_bounds(
                    item_id, f"{label}-{field_label}-focus", node):
                return False
            type_step = ScenarioStep(label="s02-step", action="type_text",
                                     target=Selector(cls=node.cls, match="all"), text=value,
                                     expect_after=[StatePredicate(kind="foreground_app")])
            attempt = AttemptState()
            runner._execute_step(runner.baseline_item, type_step, 1, 1, attempt,
                                 evidence_label_override=f"{label}-{field_label}-type",
                                 logical_label=f"{label}-{field_label}-type",
                                 baseline_item_id=item_id, baseline_mode=True)
            if attempt.stop:
                return False
            self._baseline_press_back(item_id, f"{label}-{field_label}-ime-back")
        snap = parse_layout(runner.device.layout_raw())
        if not self._tap_first(snap, item_id, f"{label}-add-confirm", [Selector(text="Add", clickable=True), Selector(text="Add")]):
            return False
        snap = parse_layout(runner.device.layout_raw())
        if self._tap_first(snap, item_id, f"{label}-select-engine", [Selector(text="Oops Fixture")]):
            snap = parse_layout(runner.device.layout_raw())
        return self._screen_has(snap, "Oops Fixture")


@dataclass
class _BaselineItemStub:
    package: str
    item_id: str
    id: str = ""
    area: str = "baseline"
    title: str = "baseline setup"
    baseline: str = "fresh_install"
    requirements: list[str] = field(default_factory=list)
    allow_coordinate_region: Any = None
    inventory_version: str = "1.0.0"
    notes: str = ""
    evidence_requirements: list[str] = field(default_factory=list)
    max_repro_attempts: int = 1

    def __post_init__(self) -> None:
        self.id = self.item_id


