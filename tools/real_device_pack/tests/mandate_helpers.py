"""Device-free builders for 043 mandate tests."""

from __future__ import annotations

from datetime import date, datetime, timezone
import hashlib
import json
from pathlib import Path
from typing import Any

from ..mandate.models import (
    PRIMARY_DEVICE_SERIAL,
    MeasurementScenario,
    WorkloadSignature,
)
from ..mandate.baseline import aggregate_samples, canonical_median_int
from ..mandate.records import LimitingBeliefReview
from ..mandate.ledger import OpportunityLedger
from ..mandate.capture import MeasurementDataset

NOW = "2026-12-25T10:00:00+05:30"
TODAY = "2026-12-25"

REQUIRED_PRIOR_TOKENS = (
    "042:empty_start_first_search", "042:warm_search", "042:search_from_active_page",
    "042:suggestion_history_bookmark", "042:typed_url", "042:hidden_bottom_bar",
    "042:in_page_anchor", "042:link_navigation", "042:back_forward",
    "040:CEIL-SC003-DISPLAY-FALLBACK", "040:CEIL-SC004-COLD-OS-LAUNCH",
    "040:CEIL-SC005-GECKOVIEW-RSS", "040:CEIL-SC006-A11Y-WMS",
)

JOURNEYS = (
    "onboarding", "search_address", "web_navigation", "tabs_overview", "browser_chrome",
    "settings", "archive", "downloads", "startup_resume", "background_idle", "resource_memory",
)


def write_evidence(root: Path, rel_path: str, content: bytes, *, run_id: str,
                   kind: str = "report", description: str = "test evidence") -> dict[str, Any]:
    target = root / rel_path
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(content)
    return {
        "path": rel_path,
        "sha256": hashlib.sha256(content).hexdigest(),
        "run_id": run_id,
        "kind": kind,
        "description": description,
    }


def make_environment(**overrides: Any) -> dict[str, Any]:
    data = {
        "device_serial": PRIMARY_DEVICE_SERIAL,
        "device_model": "Nothing A142",
        "android_release": "17",
        "sdk_int": 37,
        "refresh_hz": 90.0,
        "resolution": "1084x2412",
        "density_dpi": 420,
        "locale": "en-US",
        "font_scale": 1.0,
        "network_mode": "fixture_local",
        "build_variant": "benchmark",
        "compilation_mode": "speed-profile",
        "profile_state": "speed-profile-applied",
        "instrumentation": "traced",
    }
    data.update(overrides)
    return data


def make_workload(**overrides: Any) -> dict[str, Any]:
    data = {
        "workload_id": "WL-SEARCH-SUBMIT",
        "fixture_version": "1.0.0",
        "fixture_routes": ["/search"],
        "start_state": "fixture_ready",
        "seed_dataset": {"tabs": 1, "history": 10},
        "test_data_id": "fixture-search-v1",
        "repetitions": 10,
        "trigger_sequence": ["open_search_sheet", "type_query", "submit"],
    }
    data.update(overrides)
    return data


def make_scenario(opportunity_id: str, scenario_id: str, **overrides: Any) -> dict[str, Any]:
    workload = overrides.pop("workload", None) or make_workload()
    data = {
        "id": scenario_id,
        "opportunity_id": opportunity_id,
        "title": f"Scenario {scenario_id}",
        "trigger_event": "submit search query",
        "completion_event": "first visible result feedback",
        "metric_name": f"metric_{scenario_id.lower()}",
        "metric_unit": "ms",
        "attribution_method": "trace_slice_attribution",
        "capture_tool": "perfetto",
        "expected_foreground_package": "com.common.oops.debug",
        "start_screen_predicate": [
            {"kind": "foreground_app", "package": "com.common.oops.debug"},
            {"kind": "screen_contains", "texts": ["Search or enter an address"]},
        ],
        "workload": workload,
        "min_valid_samples": 10,
        "app_controlled_components": ["app_work"],
        "external_floor_components": ["external_floor"],
        "component_tolerance_ratio": 0.02,
        "requires_low_overhead_confirmation": False,
        "notes": "",
    }
    data.update(overrides)
    return data


def _scenario_dict(scenario: Any) -> dict[str, Any]:
    if isinstance(scenario, MeasurementScenario):
        return scenario.to_dict()
    return scenario


def make_capture(scenario: dict[str, Any], capture_id: str, *, run_id: str,
                 phase: str = "baseline", result: str = "valid",
                 evidence_ref: dict[str, Any] | None = None,
                 superseded_by: str | None = None,
                 rerun_of: str | None = None,
                 invalid_reason: str = "",
                 observed_foreground: str | None = None,
                 markers: list[str] | None = None,
                 layout_hash: str | None = None,
                 ) -> dict[str, Any]:
    scenario = _scenario_dict(scenario)
    expected_pkg = scenario["expected_foreground_package"]
    observed = observed_foreground if observed_foreground is not None else expected_pkg
    if evidence_ref is None:
        evidence_ref = {
            "path": "evidence/screen.png", "sha256": "a" * 64, "run_id": run_id,
            "kind": "screenshot", "description": "starting screen proof",
        }
    data = {
        "capture_id": capture_id,
        "run_id": run_id,
        "scenario_id": scenario["id"],
        "opportunity_id": scenario["opportunity_id"],
        "phase": phase,
        "captured_at": NOW,
        "device_serial": PRIMARY_DEVICE_SERIAL,
        "expected_foreground_package": expected_pkg,
        "observed_foreground_package": observed,
        "start_screen_predicate": list(scenario["start_screen_predicate"]),
        "observed_screen_markers": markers if markers is not None else ["Search or enter an address"],
        "layout_fingerprint_sha256": layout_hash if layout_hash is not None else "b" * 64,
        "result": result,
        "invalid_reason": invalid_reason,
        "superseded_by_capture_id": superseded_by,
        "rerun_of_capture_id": rerun_of,
        "evidence_refs": [evidence_ref],
        "validated_by": "test-fixture",
    }
    return data


def make_cohort(
    scenario: dict[str, Any], *, run_id: str, phase: str, prefix: str,
    app_values: list[int] | None = None, floor_values: list[int] | None = None,
    build_id: str = "build-after", git_commit: str = "abc1234",
    environment: dict[str, Any] | None = None, workload: dict[str, Any] | None = None,
    instrumentation: str = "traced", tag: str = "classification",
    evidence_ref: dict[str, Any] | None = None, count: int = 10,
    scenario_component_app: str = "app_work", scenario_component_floor: str = "external_floor",
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Create ``count`` valid samples+captures for a scenario cohort."""
    scenario = _scenario_dict(scenario)
    env = dict(environment or make_environment(instrumentation=instrumentation))
    if tag == "low_overhead_confirmation":
        env["instrumentation"] = "clean"
    wl = dict(workload or scenario["workload"])
    if app_values is None:
        app_values = [1000] * count
    if floor_values is None:
        floor_values = [10] * count
    samples: list[dict[str, Any]] = []
    captures: list[dict[str, Any]] = []
    for idx in range(count):
        app_val = int(app_values[idx % len(app_values)])
        floor_val = int(floor_values[idx % len(floor_values)])
        capture_id = f"CAP-{prefix}-{idx:02d}"
        cap_phase = "low_overhead_confirmation" if tag == "low_overhead_confirmation" else phase
        capture = make_capture(scenario, capture_id, run_id=run_id, phase=cap_phase,
                               evidence_ref=evidence_ref)
        captures.append(capture)
        sample = {
            "sample_id": f"SMP-{prefix}-{idx:02d}",
            "scenario_id": scenario["id"],
            "opportunity_id": scenario["opportunity_id"],
            "run_id": run_id,
            "phase": phase if tag != "low_overhead_confirmation" else "low_overhead_confirmation",
            "sample_index": idx,
            "recorded_at": NOW,
            "build_id": build_id,
            "git_commit_or_dirty": git_commit,
            "environment": dict(env),
            "workload": dict(wl),
            "capture_id": capture_id,
            "instrumentation": "clean" if tag == "low_overhead_confirmation" else instrumentation,
            "tag": tag,
            "metric_unit": scenario["metric_unit"],
            "app_controlled": app_val,
            "app_controlled_breakdown": {scenario_component_app: app_val},
            "external_floor": floor_val,
            "external_floor_breakdown": {scenario_component_floor: floor_val},
            "end_to_end": app_val + floor_val,
            "unattributed": 0,
            "dropped_frames": 0,
            "app_frame_work_ms": 1.0,
            "evidence_refs": [evidence_ref or {
                "path": "evidence/sample.log", "sha256": "c" * 64, "run_id": run_id,
                "kind": "logcat", "description": "sample logcat",
            }],
            "note": "",
        }
        samples.append(sample)
    return samples, captures


def make_baseline_record(
    scenario: dict[str, Any], samples: list[dict[str, Any]], *,
    record_id: str, run_id: str, build_id: str = "build-w0", git_commit: str = "w0commit",
    evidence_refs: list[dict[str, Any]] | None = None, **overrides: Any,
) -> dict[str, Any]:
    from ..mandate.models import MeasurementSample
    scenario = _scenario_dict(scenario)
    parsed = [MeasurementSample.from_dict(s) for s in samples]
    agg = aggregate_samples(parsed)
    floor_median = canonical_median_int([s.external_floor for s in parsed])
    first = samples[0]
    e2e = agg["median_end_to_end"]
    data = {
        "id": record_id,
        "opportunity_id": scenario["opportunity_id"],
        "scenario_id": scenario["id"],
        "run_id": run_id,
        "build_id": build_id,
        "git_commit_or_dirty": git_commit,
        "captured_at": NOW,
        "environment": first["environment"],
        "workload": first["workload"],
        "metric_unit": scenario["metric_unit"],
        "valid_sample_count": len(samples),
        "sample_ids": [s["sample_id"] for s in samples],
        "capture_ids": [s["capture_id"] for s in samples],
        "median_app_controlled": agg["median_app_controlled"],
        "p90_app_controlled": agg["p90_app_controlled"],
        "median_end_to_end": agg["median_end_to_end"],
        "p90_end_to_end": agg["p90_end_to_end"],
        "median_external_floor": floor_median,
        "controlled_share": (agg["median_app_controlled"] / e2e) if e2e > 0 else 0.0,
        "baseline_resolution": "measured",
        "evidence_refs": list(evidence_refs or []),
        "notes": "",
    }
    data.update(overrides)
    return data


def make_planned_review(opportunity_id: str, review_id: str, *,
                        dimension: str = "app_controlled",
                        evidence_refs: list[dict[str, Any]] | None = None) -> dict[str, Any]:
    return {
        "id": review_id,
        "opportunity_id": opportunity_id,
        "dimension": dimension,
        "supersedes_review_id": None,
        "status": "planned",
        "belief_statement": "The remaining app-controlled cost is bounded by framework scheduling and cannot be further reduced.",
        "limiting_layer": "ui_framework",
        "testable_prediction": "Perfetto slice attribution will show most remaining time is outside app-owned slices.",
        "challenge_experiment": {
            "method": "perfetto_slice_attribution",
            "description": "Capture a fresh Perfetto trace and attribute app-owned vs system slices.",
            "evidence_refs": [],
        },
        "outcome": None,
        "outcome_rationale": "",
        "raw_evidence_refs": [],
        "legal_alternatives_attempted": [],
        "next_action": "",
        "author": "QA Bot",
        "date": TODAY,
        "evidence_refs": list(evidence_refs or []),
    }


def make_completed_review(opportunity_id: str, review_id: str, *,
                          dimension: str = "app_controlled", outcome: str = "supported",
                          evidence_refs: list[dict[str, Any]] | None = None,
                          raw_evidence_refs: list[dict[str, Any]] | None = None,
                          supersedes: str | None = None,
                          next_action: str | None = None) -> dict[str, Any]:
    refs = list(evidence_refs or [])
    raw = list(raw_evidence_refs or refs)
    data = make_planned_review(opportunity_id, review_id, dimension=dimension, evidence_refs=refs)
    data.update({
        "status": "completed",
        "supersedes_review_id": supersedes,
        "challenge_experiment": {
            "method": "perfetto_slice_attribution",
            "description": "Fresh Perfetto trace plus clean untraced confirmation attributed remaining cost.",
            "evidence_refs": raw,
        },
        "outcome": outcome,
        "outcome_rationale": "Experiment confirmed the claimed limiting boundary.",
        "raw_evidence_refs": raw,
        "legal_alternatives_attempted": ["Deferred state read", "Simplified layout measurement"] if outcome == "supported" else [],
        "next_action": next_action if next_action is not None else (
            "return_to_optimization" if outcome == "refuted" else ("re-run trace with higher resolution" if outcome == "unresolved" else "")),
    })
    return data


def make_full_fixture(root: Path, *, count: int = 11) -> dict[str, Any]:
    """Build a covered approved ledger + baseline dataset in ``root``."""
    root = Path(root)
    run_id = "20261225-100000_oops-w0-baseline"
    report_ref = write_evidence(root, "evidence/w0-report.json", b'{"run":"w0"}',
                                run_id=run_id, kind="report", description="W0 report")
    approval_ref = write_evidence(root, "evidence/w0-approval.txt", b"approved by project owner",
                                  run_id=run_id, kind="approval", description="ledger approval record")
    screen_ref = write_evidence(root, "evidence/screen.png", b"png-bytes",
                                run_id=run_id, kind="screenshot", description="starting screenshot")
    layout_ref = write_evidence(root, "evidence/layout.json", b'[{"window":"Oops"}]',
                                run_id=run_id, kind="layout", description="starting layout")
    evidence_refs = [report_ref, screen_ref, layout_ref]

    scenarios: list[dict[str, Any]] = []
    captures: list[dict[str, Any]] = []
    samples: list[dict[str, Any]] = []
    baseline_records: list[dict[str, Any]] = []
    entries: list[dict[str, Any]] = []
    reviews: list[dict[str, Any]] = []

    for idx in range(count):
        journey = JOURNEYS[idx] if idx < len(JOURNEYS) else "search_address"
        opp_id = f"OPP-{idx + 1:03d}"
        scenario_id = f"SCN-{idx + 1:03d}"
        baseline_id = f"BAS-{idx + 1:03d}"
        scope_kinds = ["primary_journey"]
        if journey == "startup_resume":
            scope_kinds = ["startup_resume"]
        elif journey == "background_idle":
            scope_kinds = ["background_idle"]
        elif journey == "resource_memory":
            scope_kinds = ["resource_memory", "primary_journey"]
        reopened_from: list[str] = []
        if idx == 1:
            scope_kinds = ["primary_journey", "prior_unresolved_target"]
            reopened_from = list(REQUIRED_PRIOR_TOKENS)
        scenario = make_scenario(opp_id, scenario_id)
        scenarios.append(scenario)
        base_samples, base_captures = make_cohort(
            scenario, run_id=run_id, phase="baseline", prefix=f"W0-{idx + 1:02d}",
            app_values=[1000], floor_values=[10], build_id="build-w0",
            git_commit="w0commit", evidence_ref=screen_ref, count=10,
        )
        # Reuse the real screen evidence for captures and report evidence for samples.
        for capture in base_captures:
            capture["evidence_refs"] = [screen_ref, layout_ref]
        for sample in base_samples:
            sample["evidence_refs"] = [report_ref]
        samples.extend(base_samples)
        captures.extend(base_captures)
        record = make_baseline_record(
            scenario, base_samples, record_id=baseline_id, run_id=run_id,
            evidence_refs=[report_ref, screen_ref, layout_ref],
        )
        baseline_records.append(record)
        review_id = f"LBR-PLAN-{idx + 1:03d}"
        planned = make_planned_review(opp_id, review_id, evidence_refs=[report_ref])
        reviews.append(planned)
        entries.append({
            "id": opp_id,
            "title": f"Opportunity {idx + 1} ({journey})",
            "description": "Remove redundant app-controlled work on the critical path.",
            "journey_class": journey,
            "scope_kinds": scope_kinds,
            "hotspot_locations": ["feature/browser/impl/BrowserViewModel.kt:submit"],
            "owner": "Performance Team",
            "owner_layer": "app_state",
            "metric_name": scenario["metric_name"],
            "metric_unit": "ms",
            "baseline_record_id": baseline_id,
            "target_tier": "extreme_50x_200x",
            "initial_limiting_belief": {
                "review_id": review_id,
                "statement": planned["belief_statement"],
                "limiting_layer": planned["limiting_layer"],
                "testable_prediction": planned["testable_prediction"],
                "planned_experiment": planned["challenge_experiment"]["description"],
            },
            "rank": idx + 1,
            "status": "approved",
            "reopened_from": reopened_from,
            "change_refs": ["commit-after-wave"],
            "created_at": NOW,
            "updated_at": NOW,
            "evidence_refs": [report_ref],
        })

    prior_targets = []
    for token in REQUIRED_PRIOR_TOKENS:
        prior_targets.append({
            "target_ref": token,
            "source_spec": "042-browser-speed-stability-fixes" if token.startswith("042:") else "040-asymptotic-perf-optimization",
            "source_evidence_ref": report_ref,
            "opportunity_ids": ["OPP-002"],
        })
    ledger = {
        "program_id": "043-extreme-perf-optimization",
        "version": 1,
        "generated_at": NOW,
        "updated_at": NOW,
        "primary_device_serial": PRIMARY_DEVICE_SERIAL,
        "baseline_run_ids": [run_id],
        "ledger_approval": {
            "decision": "approved",
            "reviewed_by": "Amit Nagar (project owner)",
            "approved_at": TODAY,
            "scope_note": "W0 baseline and ranked opportunity ledger approved before product edits.",
            "evidence_refs": [approval_ref, report_ref],
        },
        "prior_unresolved_targets": prior_targets,
        "opportunities": entries,
        "change_log": [],
        "notes": "test fixture",
    }
    dataset = MeasurementDataset(
        run_id=run_id, scenarios={s["id"]: MeasurementScenario.from_dict(s) for s in scenarios},
    )
    from ..mandate.baseline import BaselineRecord
    from ..mandate.models import CaptureValidityRecord, MeasurementSample
    dataset.samples = [MeasurementSample.from_dict(s) for s in samples]
    dataset.captures = {c["capture_id"]: CaptureValidityRecord.from_dict(c) for c in captures}
    dataset.baseline_records = {r["id"]: BaselineRecord.from_dict(r) for r in baseline_records}
    dataset.raw = {"run_id": run_id, "samples": samples, "scenarios": scenarios,
                   "captures": captures, "baseline_records": baseline_records}
    return {
        "root": root,
        "run_id": run_id,
        "ledger": ledger,
        "dataset": dataset,
        "scenarios": scenarios,
        "baseline_records": baseline_records,
        "planned_reviews": reviews,
        "evidence_refs": evidence_refs,
        "report_ref": report_ref,
        "screen_ref": screen_ref,
        "layout_ref": layout_ref,
    }


def _after_aggregates(scenario: dict[str, Any], app_after: int, floor_after: int) -> dict[str, int]:
    app = [app_after] * 10
    floor = [floor_after] * 10
    e2e = [app_after + floor_after] * 10
    from ..mandate.baseline import canonical_p90_int
    return {
        "median_app_controlled": canonical_median_int(app),
        "p90_app_controlled": canonical_p90_int(app),
        "median_end_to_end": canonical_median_int(e2e),
        "p90_end_to_end": canonical_p90_int(e2e),
        "median_external_floor": floor_after,
    }


def make_clarification(
    scenario: dict[str, Any], record_id: str, dimension: str, *,
    baseline_app: int = 1000, baseline_floor: int = 10,
    after_app: int = 10, after_floor: int = 10,
    evidence_ref: dict[str, Any] | None = None,
    overrides: dict[str, Any] | None = None,
) -> dict[str, Any]:
    scenario = _scenario_dict(scenario)
    opp_id = scenario["opportunity_id"]
    base_app = [baseline_app] * 10
    base_floor = [baseline_floor] * 10
    base_e2e = [baseline_app + baseline_floor] * 10
    from ..mandate.baseline import canonical_p90_int
    bm_app, bp_app = canonical_median_int(base_app), canonical_p90_int(base_app)
    bm_e2e, bp_e2e = canonical_median_int(base_e2e), canonical_p90_int(base_e2e)
    after = _after_aggregates(scenario, after_app, after_floor)
    app_mult = baseline_app / after_app if after_app > 0 else None
    e2e_mult = (baseline_app + baseline_floor) / (
        after_app + after_floor) if (after_app + after_floor) > 0 else None
    this_mult = app_mult if dimension == "app_controlled" else e2e_mult
    other_mult = e2e_mult if dimension == "app_controlled" else app_mult
    ref = evidence_ref or {
        "path": "evidence/w0-report.json", "sha256": "0" * 64, "run_id": "run",
        "kind": "report", "description": "clarification evidence",
    }
    if dimension == "app_controlled":
        values = {
            "baseline_median_value": bm_app, "baseline_p90_value": bp_app,
            "baseline_median_other_dimension": bm_e2e, "baseline_p90_other_dimension": bp_e2e,
            "after_median_value": after["median_app_controlled"],
            "after_p90_value": after["p90_app_controlled"],
            "after_median_other_dimension": after["median_end_to_end"],
            "after_p90_other_dimension": after["p90_end_to_end"],
        }
    else:
        values = {
            "baseline_median_value": bm_e2e, "baseline_p90_value": bp_e2e,
            "baseline_median_other_dimension": bm_app, "baseline_p90_other_dimension": bp_app,
            "after_median_value": after["median_end_to_end"],
            "after_p90_value": after["p90_end_to_end"],
            "after_median_other_dimension": after["median_app_controlled"],
            "after_p90_other_dimension": after["p90_app_controlled"],
        }
    after_e2e = after["median_end_to_end"]
    floor_median = after["median_external_floor"]
    decomposition = []
    if floor_median > 0:
        decomposition.append({
            "component": "external_floor",
            "measured_value": floor_median,
            "share_of_end_to_end": floor_median / after_e2e if after_e2e > 0 else 0.0,
            "why_irreducible_within_boundaries": "Fixture/network response floor is external to app-controlled work.",
            "evidence_refs": [ref],
        })
    data = {
        "id": record_id,
        "opportunity_id": opp_id,
        "scenario_id": scenario["id"],
        "dimension": dimension,
        "baseline_median_value": values["baseline_median_value"],
        "baseline_p90_value": values["baseline_p90_value"],
        "baseline_median_other_dimension": values["baseline_median_other_dimension"],
        "baseline_p90_other_dimension": values["baseline_p90_other_dimension"],
        "after_median_value": values["after_median_value"],
        "after_p90_value": values["after_p90_value"],
        "after_median_other_dimension": values["after_median_other_dimension"],
        "after_p90_other_dimension": values["after_p90_other_dimension"],
        "achieved_multiplier": this_mult,
        "other_dimension_multiplier": other_mult,
        "target_multiplier": 50.0,
        "gap_to_50x_factor": (50.0 / this_mult) if this_mult else None,
        "external_floor_decomposition": decomposition,
        "reference_comparison": [{
            "reference": "Firefox for Android (fenix/android-components)",
            "location": "fenix/app/src/main/java/org/mozilla/fenix/FenixApplication.kt",
            "reference_behavior": "Warm engine/session before first search commit.",
            "oops_behavior": "Matched warm-up ordering in Oops.",
            "cost_implication": "No additional app-side overhead remains on this boundary.",
            "evidence_refs": [ref],
        }],
        "no_comparable_reference_reason": "",
        "alternatives_attempted_rejected": [{
            "alternative": "Defer state observation to draw phase",
            "outcome": "Implemented and measured",
            "reason_rejected": "Remaining cost attributed to external floor.",
            "evidence_refs": [ref],
        }],
        "remaining_app_controlled_work": ["none identified - see trace evidence"],
        "ten_x_met_on_this_dimension": bool(this_mult is None or this_mult >= 10.0),
        "ten_x_met_on_other_dimension": bool(other_mult is None or other_mult >= 10.0),
        "plain_language_summary": "The remaining gap to 50x is dominated by the measured external floor, not app-controlled work.",
        "author": "Performance Team",
        "date": TODAY,
        "evidence_refs": [ref],
    }
    if overrides:
        data.update(overrides)
    return data


def make_proof(
    scenario: dict[str, Any], proof_id: str, review_id: str, dimension: str, *,
    after_app: int = 250, after_floor: int = 10,
    remaining_actionable: int = 0,
    below_resolution_basis: str | None = None,
    evidence_ref: dict[str, Any] | None = None,
    overrides: dict[str, Any] | None = None,
) -> dict[str, Any]:
    scenario = _scenario_dict(scenario)
    ref = evidence_ref or {
        "path": "evidence/w0-report.json", "sha256": "0" * 64, "run_id": "run",
        "kind": "report", "description": "hard floor evidence",
    }
    remaining = after_app if dimension == "app_controlled" else after_app + after_floor
    data = {
        "id": proof_id,
        "opportunity_id": scenario["opportunity_id"],
        "dimension": dimension,
        "limiting_belief_review_id": review_id,
        "metric_unit": "ms",
        "remaining_cost_value": remaining,
        "remaining_cost_attribution": [{
            "component": "external_floor",
            "boundary_layer": "server_response",
            "measured_value": remaining,
            "basis": "Measured fixture/network/server floor component.",
            "evidence_refs": [ref],
        }],
        "remaining_actionable_app_controlled_value": remaining_actionable,
        "below_resolution_basis": below_resolution_basis,
        "alternatives_attempted": [{
            "alternative": "Defer preview/state work off critical path",
            "outcome": "Implemented and measured",
            "reason_rejected": "Remaining cost is the measured boundary floor.",
            "evidence_refs": [ref],
        }],
        "boundary_basis": "Product/privacy/accessibility/motion boundaries plus measured external floor prevent further reduction.",
        "raw_evidence_refs": [ref],
        "author": "Performance Team",
        "date": TODAY,
    }
    if overrides:
        data.update(overrides)
    return data


def make_approval(
    scenario: dict[str, Any], approval_id: str, proof_id: str, review_id: str, dimension: str, *,
    evidence_ref: dict[str, Any] | None = None,
    overrides: dict[str, Any] | None = None,
) -> dict[str, Any]:
    scenario = _scenario_dict(scenario)
    ref = evidence_ref or {
        "path": "evidence/w0-report.json", "sha256": "0" * 64, "run_id": "run",
        "kind": "approval", "description": "project owner exception approval",
    }
    data = {
        "id": approval_id,
        "opportunity_id": scenario["opportunity_id"],
        "dimension": dimension,
        "hard_floor_proof_id": proof_id,
        "limiting_belief_review_id": review_id,
        "decision": "approved",
        "scope": f"{scenario['opportunity_id']} {dimension} build-after",
        "rationale": "Project owner personally approved the proven sub-10x exception after reviewing the proof.",
        "approver_name": "Amit Nagar",
        "approver_role": "project_owner",
        "approved_at": TODAY,
        "retest_condition": "Retest when GeckoView/server floor changes or a new optimization path is found.",
        "evidence_refs": [ref],
        "notes": "test approval",
    }
    if overrides:
        data.update(overrides)
    return data


def make_after_dataset(fixture: dict[str, Any], *, app_after: int, floor_after: int,
                       run_id: str = "20261225-200000_oops-exit",
                       build_id: str = "build-after", git_commit: str = "aftercommit",
                       include_confirmation: bool = False,
                       confirmation_app: int | None = None,
                       confirmation_floor: int | None = None,
                       override_scenarios: dict[str, dict[str, int]] | None = None,
                       ) -> MeasurementDataset:
    """Create matched after cohorts for every fixture opportunity."""
    from ..mandate.models import CaptureValidityRecord, MeasurementSample
    samples: list[dict[str, Any]] = []
    captures: list[dict[str, Any]] = []
    for idx, scenario in enumerate(fixture["scenarios"]):
        app = app_after
        floor = floor_after
        conf_app = confirmation_app if confirmation_app is not None else app_after
        conf_floor = confirmation_floor if confirmation_floor is not None else floor_after
        if override_scenarios and scenario["id"] in override_scenarios:
            entry = override_scenarios[scenario["id"]]
            app = entry.get("app", app)
            floor = entry.get("floor", floor)
            conf_app = entry.get("confirm_app", app)
            conf_floor = entry.get("confirm_floor", floor)
        after_samples, after_captures = make_cohort(
            scenario, run_id=run_id, phase="exit_after", prefix=f"EXIT-{idx + 1:02d}",
            app_values=[app], floor_values=[floor], build_id=build_id,
            git_commit=git_commit, evidence_ref=fixture["screen_ref"], count=10,
        )
        for sample in after_samples:
            sample["evidence_refs"] = [fixture["report_ref"]]
        samples.extend(after_samples)
        captures.extend(after_captures)
        if include_confirmation:
            conf_samples, conf_captures = make_cohort(
                scenario, run_id=run_id, phase="low_overhead_confirmation",
                prefix=f"CONF-{idx + 1:02d}", app_values=[conf_app],
                floor_values=[conf_floor], build_id=build_id, git_commit=git_commit,
                evidence_ref=fixture["screen_ref"], count=10,
                tag="low_overhead_confirmation", instrumentation="clean",
            )
            for sample in conf_samples:
                sample["evidence_refs"] = [fixture["report_ref"]]
            samples.extend(conf_samples)
            captures.extend(conf_captures)
    dataset = MeasurementDataset(
        run_id=run_id,
        scenarios={s["id"]: MeasurementScenario.from_dict(s) for s in fixture["scenarios"]},
    )
    dataset.samples = [MeasurementSample.from_dict(s) for s in samples]
    dataset.captures = {c["capture_id"]: CaptureValidityRecord.from_dict(c) for c in captures}
    dataset.raw = {"run_id": run_id, "samples": samples, "scenarios": fixture["scenarios"], "captures": captures}
    return dataset
