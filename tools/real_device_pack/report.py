"""Coverage matrix, defect/blind-spot triage, REPORT.md/report.json, bundle validation."""

from __future__ import annotations

import csv
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
from typing import Any

from .evidence import validate_artifact_file, validate_mp4, validate_png
from .models import (
    BlindSpotReason, CoverageMatrixEntry, DefectClassification, EvidenceManifest,
    ItemOutcome, ReproducibilityStatus, Severity,
)

REPORT_HEADINGS = [
    "## 1. Run Summary",
    "## 2. Environment & Build",
    "## 3. Coverage Summary",
    "## 4. Confirmed Defects",
    "## 5. Other Observations / Non-App Classifications",
    "## 6. Blind Spots / Unverified Areas",
    "## 7. Cleanup & Device State",
    "## 8. Evidence Index Summary",
    "## 9. Latency Scorecard & Floor Explanations",
]

SEVERITY_RATIONALE = {
    "critical": "Crash/ANR/data loss/privacy leak/core app unusable",
    "high": "Major advertised feature broken, wrong destructive result, or persistent broken state",
    "medium": "Feature partially broken or misleading UX/copy/accessibility defect with workaround",
    "low": "Cosmetic/polish/edge-case issue with minimal impact",
}

ZERO_DEFECT_STATEMENT = "No confirmed app defects were observed in this run."


def now_iso() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="milliseconds")


def _atomic_write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(text, encoding="utf-8")
    os.replace(tmp, path)


def _signature(candidate: dict[str, Any]) -> str:
    if candidate.get("signature"):
        return str(candidate["signature"])
    basis = "|".join(str(candidate.get(k) or "") for k in (
        "area", "step_label", "expected_result", "reason", "title",
    ))
    return hashlib.sha256(basis.encode("utf-8")).hexdigest()[:16]


def assign_severity(candidate: dict[str, Any]) -> str:
    explicit = candidate.get("severity")
    if explicit in {s.value for s in Severity}:
        return str(explicit)
    text = " ".join(str(candidate.get(k) or "") for k in ("title", "expected_result", "actual_result", "notes", "reason")).lower()
    if any(w in text for w in ("crash", "anr", "data loss", "lost data", "privacy leak", "unusable", "fatal")):
        return "critical"
    if any(w in text for w in ("accessibility", "copy", "contrast", "touch target", "overlap", "cosmetic", "misleading", "truncat")):
        return "low" if "cosmetic" in text else "medium"
    return "high"


def default_classification(candidate: dict[str, Any]) -> str:
    explicit = candidate.get("classification")
    if explicit in {c.value for c in DefectClassification}:
        return str(explicit)
    return DefectClassification.confirmed_app_defect.value


def compute_reproducibility(candidate: dict[str, Any]) -> dict[str, Any]:
    repro = candidate.get("reproducibility") or {}
    attempts = int(repro.get("attempts", candidate.get("attempts", 1)) or 1)
    outcomes = list(repro.get("attempt_outcomes") or candidate.get("attempt_outcomes") or [])
    observed_count = int(repro.get("observed_count", candidate.get("observed_count", outcomes.count(False) if outcomes else (attempts if candidate.get("observed") else 0))) or 0)
    if not outcomes and observed_count:
        outcomes = [False] * observed_count + [True] * max(0, attempts - observed_count)
    if observed_count >= 2 and attempts >= 2:
        status = ReproducibilityStatus.reproducible.value
    elif 1 <= observed_count < max(attempts, 1):
        status = ReproducibilityStatus.intermittent.value
    elif observed_count >= 1 and attempts <= 1:
        status = ReproducibilityStatus.unconfirmed.value
    else:
        status = ReproducibilityStatus.unconfirmed.value
    return {
        "attempts": attempts,
        "observed_count": observed_count,
        "status": status,
        "attempt_outcomes": outcomes,
    }


def _build_defects(records: list[dict[str, Any]]) -> tuple[list[dict[str, Any]], list[dict[str, Any]], list[dict[str, Any]]]:
    """Returns (all defect entries, provisional observations, unmatched failed item ids)."""
    grouped: dict[str, dict[str, Any]] = {}
    order: list[str] = []
    for record in records:
        candidates = list(record.get("defect_candidates") or [])
        if record.get("outcome") == ItemOutcome.failed.value and not candidates:
            candidates = [{
                "signature": f"{record.get('item_id')}|failed",
                "title": f"{record.get('title')} failed",
                "area": record.get("area"),
                "expected_result": record.get("expected_result") or "Expected behavior verified",
                "actual_result": record.get("notes") or "Observed behavior did not match expectation",
                "reason": "failed",
                "notes": record.get("notes") or "",
            }]
        for cand in candidates:
            sig = _signature(cand)
            if sig not in grouped:
                first_seen = cand.get("first_seen_at_iso") or record.get("ended_at_iso") or record.get("started_at_iso") or now_iso()
                preconditions = cand.get("preconditions")
                if isinstance(preconditions, str):
                    preconditions = [preconditions]
                if not preconditions:
                    preconditions = [f"Baseline profile: {record.get('baseline', 'unknown')}"]
                steps = cand.get("steps")
                if isinstance(steps, str):
                    steps = [steps]
                if not steps:
                    steps = [f"Execute inventory item {record.get('item_id')} through its gated UI steps"]
                evidence_refs = list(cand.get("evidence_refs") or [])
                for ref in record.get("evidence_refs") or []:
                    if ref not in evidence_refs and ref:
                        evidence_refs.append(ref)
                grouped[sig] = {
                    "signature": sig,
                    "title": str(cand.get("title") or f"{record.get('title')} failure"),
                    "severity": assign_severity(cand),
                    "area": str(cand.get("area") or record.get("area") or "run"),
                    "classification": default_classification(cand),
                    "preconditions": preconditions,
                    "steps": steps,
                    "expected_result": str(cand.get("expected_result") or "Expected app behavior"),
                    "actual_result": str(cand.get("actual_result") or "Observed deviation"),
                    "evidence_refs": evidence_refs,
                    "reproducibility": compute_reproducibility({**cand, "attempts": record.get("attempts", cand.get("attempts", 1)), "attempt_outcomes": record.get("attempt_outcomes", cand.get("attempt_outcomes"))}),
                    "affected_items": [record["item_id"]],
                    "impact": str(cand.get("impact") or "User-facing behavior differs from the expected result."),
                    "notes": str(cand.get("notes") or ""),
                    "first_seen_at_iso": first_seen,
                }
                order.append(sig)
            else:
                entry = grouped[sig]
                if record["item_id"] not in entry["affected_items"]:
                    entry["affected_items"].append(record["item_id"])
                for ref in cand.get("evidence_refs") or []:
                    if ref not in entry["evidence_refs"]:
                        entry["evidence_refs"].append(ref)
    defects: list[dict[str, Any]] = []
    observations: list[dict[str, Any]] = []
    for idx, sig in enumerate(order, start=1):
        entry = dict(grouped[sig])
        entry["defect_id"] = f"DEF-{idx:03d}"
        # Keep deterministic field order
        ordered = {
            "defect_id": entry["defect_id"],
            "signature": entry["signature"],
            "title": entry["title"],
            "severity": entry["severity"],
            "area": entry["area"],
            "classification": entry["classification"],
            "preconditions": entry["preconditions"],
            "steps": entry["steps"],
            "expected_result": entry["expected_result"],
            "actual_result": entry["actual_result"],
            "evidence_refs": entry["evidence_refs"],
            "reproducibility": entry["reproducibility"],
            "affected_items": entry["affected_items"],
            "impact": entry["impact"],
            "notes": entry["notes"],
            "first_seen_at_iso": entry["first_seen_at_iso"],
        }
        defects.append(ordered)
        if ordered["classification"] != DefectClassification.confirmed_app_defect.value:
            observations.append({
                "observation_id": f"OBS-{len(observations) + 1:03d}",
                "defect_id": ordered["defect_id"],
                "title": ordered["title"],
                "area": ordered["area"],
                "classification": ordered["classification"],
                "evidence_refs": ordered["evidence_refs"],
                "detail": ordered["actual_result"],
            })
    return defects, observations, []


def _blind_spot_reason_for_classification(classification: str) -> str:
    if classification == "environment_issue":
        return BlindSpotReason.environment_unavailable.value
    if classification == "platform_behavior":
        return BlindSpotReason.os_surface_unobservable.value
    return BlindSpotReason.ambiguous_expectation.value


def _build_blind_spots(records: list[dict[str, Any]], defects: list[dict[str, Any]],
                       bundle_manifest: dict[str, Any] | None = None) -> list[dict[str, Any]]:
    defects_by_item: dict[str, list[dict[str, Any]]] = {}
    for d in defects:
        for item_id in d.get("affected_items", []):
            defects_by_item.setdefault(item_id, []).append(d)
    blind_spots: list[dict[str, Any]] = []
    seen_keys: set[str] = set()

    def add(record: dict[str, Any] | None, *, item_id: str, topic: str, area: str, reason: str,
            detail: str, verified: str, evidence_refs: list[str], residual_risk: str,
            followup: str, created_at: str | None = None) -> None:
        key = f"{item_id}|{reason}|{topic}|{detail}"
        if key in seen_keys:
            return
        seen_keys.add(key)
        blind_spots.append({
            "blind_spot_id": f"BS-{len(blind_spots) + 1:03d}",
            "item_id": item_id,
            "topic": topic,
            "area": area,
            "reason": reason,
            "reason_detail": detail,
            "what_was_verified": verified,
            "evidence_refs": evidence_refs,
            "residual_risk": residual_risk,
            "recommended_followup": followup,
            "created_at_iso": created_at or (record or {}).get("ended_at_iso") or now_iso(),
        })

    for record in records:
        item_id = record["item_id"]
        candidates = list(record.get("blind_spot_candidates") or [])
        for cand in candidates:
            add(
                record,
                item_id=str(cand.get("item_id") or item_id),
                topic=str(cand.get("topic") or record.get("title") or item_id),
                area=str(cand.get("area") or record.get("area") or "run"),
                reason=str(cand.get("reason") or BlindSpotReason.precondition_blocked.value),
                detail=str(cand.get("reason_detail") or "Verification could not be completed"),
                verified=str(cand.get("what_was_verified") or "none"),
                evidence_refs=list(cand.get("evidence_refs") or record.get("evidence_refs") or []),
                residual_risk=str(cand.get("residual_risk") or "Behavior remains unverified."),
                followup=str(cand.get("recommended_followup") or "Review evidence and re-run when conditions allow."),
                created_at=cand.get("created_at_iso"),
            )
        outcome = record.get("outcome")
        if outcome in (ItemOutcome.blocked.value, ItemOutcome.partial.value, ItemOutcome.not_applicable.value):
            linked = [b for b in blind_spots if b["item_id"] == item_id]
            if not linked:
                reason = (BlindSpotReason.precondition_blocked.value if outcome == ItemOutcome.blocked.value
                          else BlindSpotReason.ambiguous_expectation.value)
                if outcome == ItemOutcome.not_applicable.value:
                    reason = BlindSpotReason.not_applicable_scope.value
                add(
                    record, item_id=item_id, topic=str(record.get("title")),
                    area=str(record.get("area")), reason=reason,
                    detail=str(record.get("notes") or f"Item outcome was {outcome}"),
                    verified=str(record.get("what_was_verified") or "partial checks only"),
                    evidence_refs=list(record.get("evidence_refs") or []),
                    residual_risk="Requested behavior was not fully verified.",
                    followup="Inspect captured evidence and address the blocking condition.",
                )
        if outcome == ItemOutcome.failed.value:
            for defect in defects_by_item.get(item_id, []):
                if defect["classification"] != DefectClassification.confirmed_app_defect.value:
                    linked = [b for b in blind_spots if b["item_id"] == item_id]
                    if not linked:
                        add(
                            record, item_id=item_id, topic=str(record.get("title")),
                            area=str(record.get("area")),
                            reason=_blind_spot_reason_for_classification(defect["classification"]),
                            detail=f"{defect['classification']}: {defect['actual_result']}",
                            verified=str(record.get("what_was_verified") or "partial checks only"),
                            evidence_refs=list(record.get("evidence_refs") or []),
                            residual_risk="Outcome not confirmed as an app defect; remains unverified.",
                            followup="Post-run triage against expected platform/environment behavior.",
                        )
    # Evidence capture limitations produce blind spots linked to affected items.
    for record in records:
        for cand in record.get("evidence_blind_spot_candidates") or []:
            add(
                record,
                item_id=record["item_id"],
                topic=str(cand.get("topic") or record.get("title") or record["item_id"]),
                area=str(cand.get("area") or record.get("area")),
                reason=str(cand.get("reason") or BlindSpotReason.capture_incomplete.value),
                detail=str(cand.get("reason_detail") or "Required evidence was missing or limited"),
                verified=str(cand.get("what_was_verified") or "partial checks only"),
                evidence_refs=list(cand.get("evidence_refs") or record.get("evidence_refs") or []),
                residual_risk=str(cand.get("residual_risk") or "Visual evidence incomplete."),
                followup=str(cand.get("recommended_followup") or "Review evidence limitations and re-capture if needed."),
                created_at=cand.get("created_at_iso"),
            )
    return blind_spots


def build_coverage_entries(inventory_items: list[Any], records_by_id: dict[str, dict[str, Any]],
                           defects: list[dict[str, Any]], blind_spots: list[dict[str, Any]],
                           selection: dict[str, Any] | None = None) -> list[CoverageMatrixEntry]:
    defects_by_item: dict[str, list[str]] = {}
    for d in defects:
        for item_id in d.get("affected_items", []):
            defects_by_item.setdefault(item_id, []).append(d["defect_id"])
    blind_by_item: dict[str, list[str]] = {}
    for b in blind_spots:
        if b.get("item_id"):
            blind_by_item.setdefault(b["item_id"], []).append(b["blind_spot_id"])
    entries: list[CoverageMatrixEntry] = []
    selection = selection or {}
    areas_filter = selection.get("areas_filter") or []
    for item in inventory_items:
        rec = records_by_id.get(item.id)
        if rec is None:
            reason = BlindSpotReason.aborted_before_execution.value
            outcome = ItemOutcome.blocked.value
            notes = "Item was not executed before the run ended."
            if areas_filter and item.area not in areas_filter:
                reason = BlindSpotReason.not_applicable_scope.value
                notes = f"Filtered out by --areas selection ({', '.join(areas_filter)})."
            entries.append(CoverageMatrixEntry(
                item_id=item.id, area=item.area, title=item.title, baseline=item.baseline,
                outcome=outcome, attempts=0, checkpoints_total=0, checkpoints_passed=0,
                checkpoints_failed=0, defect_ids=list(defects_by_item.get(item.id, [])),
                blind_spot_ids=list(blind_by_item.get(item.id, [])),
                evidence_refs=[], started_at_iso="", ended_at_iso="", notes=notes,
            ))
            continue
        outcome = rec.get("outcome")
        if outcome in (None, ItemOutcome.pending.value, ItemOutcome.running.value):
            outcome = ItemOutcome.blocked.value
        total = int(rec.get("checkpoints_total", 0))
        passed = int(rec.get("checkpoints_passed", 0))
        failed = int(rec.get("checkpoints_failed", 0))
        if passed + failed > total:
            total = passed + failed
        entries.append(CoverageMatrixEntry(
            item_id=item.id, area=item.area, title=item.title, baseline=item.baseline,
            outcome=str(outcome), attempts=int(rec.get("attempts", 0)),
            checkpoints_total=total, checkpoints_passed=passed, checkpoints_failed=failed,
            defect_ids=list(defects_by_item.get(item.id, [])),
            blind_spot_ids=list(blind_by_item.get(item.id, [])),
            evidence_refs=list(rec.get("evidence_refs") or []),
            started_at_iso=str(rec.get("started_at_iso") or ""),
            ended_at_iso=str(rec.get("ended_at_iso") or ""),
            notes=str(rec.get("notes") or ""),
        ))
    return entries


def compute_counts(entries: list[CoverageMatrixEntry], defects: list[dict[str, Any]],
                   blind_spots: list[dict[str, Any]], records_by_id: dict[str, dict[str, Any]] | None = None) -> dict[str, int]:
    counts = {
        "total": len(entries),
        "attempted": 0,
        "passed": 0,
        "failed": 0,
        "blocked": 0,
        "partial": 0,
        "not_applicable": 0,
        "defect_count": 0,
        "blind_spot_count": len(blind_spots),
    }
    for entry in entries:
        if entry.outcome in counts:
            counts[entry.outcome] += 1
        if records_by_id is None:
            attempted = bool(entry.started_at_iso) or entry.attempts > 0
        else:
            attempted = bool(records_by_id.get(entry.item_id, {}).get("attempted"))
        if attempted:
            counts["attempted"] += 1
    counts["defect_count"] = sum(1 for d in defects if d.get("classification") == DefectClassification.confirmed_app_defect.value)
    return counts


def write_coverage_matrix_csv(path: str | Path, entries: list[CoverageMatrixEntry]) -> None:
    fieldnames = [
        "item_id", "area", "title", "baseline", "outcome", "attempts",
        "checkpoints_total", "checkpoints_passed", "checkpoints_failed",
        "defect_ids", "blind_spot_ids", "started_at", "ended_at", "notes",
    ]
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_name(target.name + ".tmp")
    with open(tmp, "w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=fieldnames)
        writer.writeheader()
        for entry in entries:
            writer.writerow(entry.csv_row())
    os.replace(tmp, target)


def _md_list(items: list[Any], empty: str = "None") -> str:
    if not items:
        return empty
    return "\n".join(f"- {item}" for item in items)


def _md_evidence_links(refs: list[str]) -> str:
    if not refs:
        return "- _No evidence references recorded_"
    lines = []
    for ref in refs:
        clean = str(ref).split(" [", 1)[0]
        if clean.startswith("http://") or clean.startswith("https://"):
            lines.append(f"- `{ref}`")
        else:
            lines.append(f"- [`{ref}`]({clean})")
    return "\n".join(lines)


def render_report_markdown(report: dict[str, Any]) -> str:
    from .latency import render_scorecard_markdown

    run = report["run"]
    env = report["environment"]
    coverage = report["coverage_summary"]
    cleanup = report["cleanup"]
    evidence = report["evidence_summary"]
    defects = report["defects"]
    observations = report["observations"]
    blind_spots = report["blind_spots"]
    confirmed = [d for d in defects if d.get("classification") == "confirmed_app_defect"]
    other = [d for d in defects if d.get("classification") != "confirmed_app_defect"]
    lines: list[str] = ["# Real-Device Verification Report", ""]
    lines += [
        REPORT_HEADINGS[0], "",
        f"- **Run ID**: `{run.get('run_id')}`",
        f"- **Pack version**: `{run.get('pack_version')}`",
        f"- **Inventory version**: `{run.get('inventory_version')}`",
        f"- **Started**: {run.get('started_at_iso')}",
        f"- **Ended**: {run.get('ended_at_iso')}",
        f"- **Status**: **{run.get('status')}**" + (f" — abort reason: {run.get('abort_reason')}" if run.get("abort_reason") else ""),
        f"- **App build**: `{run.get('app_build', {}).get('package_name')}` v{run.get('app_build', {}).get('version_name')} ({run.get('app_build', {}).get('version_code')}), APK sha256 `{run.get('app_build', {}).get('apk_sha256') or 'n/a'}`",
        f"- **Device**: {run.get('device_environment', {}).get('manufacturer')} {run.get('device_environment', {}).get('model')} / Android {run.get('device_environment', {}).get('android_release')} (API {run.get('device_environment', {}).get('sdk_int')})",
        f"- **Verdict**: {coverage.get('total')} items, {coverage.get('passed')} passed, {coverage.get('failed')} failed, {coverage.get('blocked')} blocked, {coverage.get('partial')} partial, {coverage.get('not_applicable')} not applicable; {len(confirmed)} confirmed defect(s), {len(blind_spots)} blind spot(s).",
        "",
        REPORT_HEADINGS[1], "",
        "**Device environment**",
        "```json",
        json.dumps(env.get("device_environment", {}), indent=2, ensure_ascii=False),
        "```",
        "**App build**",
        "```json",
        json.dumps(env.get("app_build", {}), indent=2, ensure_ascii=False),
        "```",
        "**Tool versions**",
        "```json",
        json.dumps(env.get("tool_versions", {}), indent=2, ensure_ascii=False),
        "```",
        "**Baseline transitions**",
        _md_list([f"{b.get('profile')} at {b.get('applied_at_iso')} status={b.get('status')} {b.get('detail','')}".strip() for b in env.get("baselines_applied", [])], "None recorded"),
        f"- **Fixture server**: port `{env.get('fixture', {}).get('port')}`, version `{env.get('fixture', {}).get('fixture_version')}`, reverse `{env.get('fixture', {}).get('reverse_established')}`",
        "",
        REPORT_HEADINGS[2], "",
        f"- **Total inventory items**: {coverage.get('total')}",
        f"- **Attempted**: {coverage.get('attempted')}",
        f"- **Passed**: {coverage.get('passed')}",
        f"- **Failed**: {coverage.get('failed')}",
        f"- **Blocked**: {coverage.get('blocked')}",
        f"- **Partial**: {coverage.get('partial')}",
        f"- **Not applicable**: {coverage.get('not_applicable')}",
        f"- **Reconciliation**: attempted ({coverage.get('attempted')}) + unexecuted blind spots ({coverage.get('unexecuted')}) = total ({coverage.get('total')}); outcome totals = {coverage.get('outcome_total')}",
        f"- **Selection**: {json.dumps(env.get('selection', {}), ensure_ascii=False)}",
    ]
    if env.get("selection", {}).get("areas_filter"):
        lines.append(f"- **Filtered selection**: `--areas {','.join(env['selection']['areas_filter'])}`; unselected items are reported as blind spots and not counted as passed.")
    by_area = coverage.get("by_area") or {}
    if by_area:
        lines += ["", "**Per-area breakdown**", "", "| Area | Total | Attempted | Passed | Failed | Blocked | Partial | Not applicable |", "| --- | --- | --- | --- | --- | --- | --- | --- |"]
        for area, stats in by_area.items():
            lines.append(f"| {area} | {stats['total']} | {stats['attempted']} | {stats['passed']} | {stats['failed']} | {stats['blocked']} | {stats['partial']} | {stats['not_applicable']} |")
    lines += ["", REPORT_HEADINGS[3], ""]
    if not confirmed:
        lines.append(ZERO_DEFECT_STATEMENT)
    for defect in confirmed:
        repro = defect.get("reproducibility", {})
        lines += [
            "",
            f"### {defect['defect_id']}: {defect['title']}",
            f"- **Severity**: {defect['severity']} — {SEVERITY_RATIONALE.get(defect['severity'], '')}",
            f"- **Classification**: {defect['classification']}",
            f"- **Area**: {defect['area']}",
            f"- **Affected items**: {', '.join(defect.get('affected_items', []))}",
            f"- **First seen**: {defect.get('first_seen_at_iso')}",
            "- **Preconditions / starting state**:",
            _md_list(defect.get("preconditions", [])),
            "- **Reproduction steps**:",
            "\n".join(f"  {i}. {step}" for i, step in enumerate(defect.get("steps", []), start=1)),
            f"- **Expected result**: {defect.get('expected_result')}",
            f"- **Actual result**: {defect.get('actual_result')}",
            f"- **Reproducibility**: attempts={repro.get('attempts')}, observed={repro.get('observed_count')}, status={repro.get('status')}, outcomes={repro.get('attempt_outcomes')}",
            "- **Evidence links**:",
            _md_evidence_links(defect.get("evidence_refs", [])),
            f"- **Impact**: {defect.get('impact')}",
            f"- **Notes**: {defect.get('notes')}",
        ]
    lines += ["", REPORT_HEADINGS[4], ""]
    if not observations and not other:
        lines.append("No non-app observations were recorded.")
    for obs in observations:
        lines += [
            f"- **{obs['observation_id']}** ({obs.get('classification')}, {obs.get('area')}): {obs.get('title')} — {obs.get('detail')} (linked {obs.get('defect_id')})",
        ]
    for defect in other:
        if not observations:
            lines.append(f"- {defect['defect_id']}: {defect['title']} — {defect['actual_result']}")
        lines += [
            f"  - Evidence: {', '.join(defect.get('evidence_refs', [])) or 'none'}",
            f"  - Why not a confirmed app defect: classification `{defect['classification']}`",
        ]
    lines += ["", REPORT_HEADINGS[5], ""]
    if not blind_spots:
        lines.append("No blind spots were recorded.")
    for bs in blind_spots:
        lines += [
            f"### {bs['blind_spot_id']}: {bs['topic']}",
            f"- **Item ID**: `{bs.get('item_id')}` | **Area**: `{bs.get('area')}`",
            f"- **Reason**: `{bs.get('reason')}` — {bs.get('reason_detail')}",
            f"- **What was verified**: {bs.get('what_was_verified')}",
            "- **Evidence links**:",
            _md_evidence_links(bs.get("evidence_refs", [])),
            f"- **Residual risk**: {bs.get('residual_risk')}",
            f"- **Recommended follow-up**: {bs.get('recommended_followup')}",
            f"- **Created**: {bs.get('created_at_iso')}",
        ]
    lines += [
        "", REPORT_HEADINGS[6], "",
        f"- **Cleanup status**: {cleanup.get('status')}",
        f"- **Log path**: `{cleanup.get('log_path')}`",
        f"- **Fixture server stopped**: {cleanup.get('fixture_stopped')}",
        f"- **Reverse mapping removed**: {cleanup.get('reverse_removed')}",
        "- **Cleanup actions**:",
    ]
    for action in cleanup.get("actions", []):
        err = f" error={action.get('error')}" if action.get("error") else ""
        lines.append(f"  - `{action.get('action')}` target=`{action.get('target')}` before=`{action.get('before_value')}` after=`{action.get('after_value')}` status=`{action.get('status')}`{err}")
    lines += [
        f"- **Device left usable & restored**: {cleanup.get('restored_ok')}",
        "",
        REPORT_HEADINGS[7], "",
        f"- **Evidence artifacts**: {evidence.get('total_artifacts')}",
        f"- **By kind**: {json.dumps(evidence.get('by_kind', {}), ensure_ascii=False)}",
        f"- **Capture limitations**: {len(evidence.get('limitations', []))}",
        f"- **Missing/unreadable/truncated artifacts**: {evidence.get('non_ok_count')}",
        f"- **Evidence index**: [`evidence/index.json`]({evidence.get('index_path', 'evidence/index.json')})",
        f"- **Coverage matrix**: [`coverage-matrix.csv`](coverage-matrix.csv)",
        f"- **Run manifest**: [`manifest.json`](manifest.json)",
        f"- **Ledger**: [`ledger.jsonl`](ledger.jsonl)",
        "",
        REPORT_HEADINGS[8], "",
    ]
    scorecard = report.get("latency_scorecard")
    if scorecard:
        lines.append(render_scorecard_markdown(scorecard).split("\n", 1)[1].lstrip("\n"))
        floor_status = report.get("floor_explanation_status") or []
        if floor_status:
            lines += ["", "### Floor explanation status", "", "| Scenario | Flow | Status | Approval | Hard floor proof |", "| --- | --- | --- | --- | --- |"]
            for item in floor_status:
                lines.append(
                    f"| {item.get('scenario_id')} | {item.get('flow_class')} | {item.get('target_status')} | "
                    f"{item.get('approval_status')} | {item.get('hard_floor_proof_ref') or 'none'} |"
                )
        evidence_links = report.get("latency_evidence_links") or []
        if evidence_links:
            lines += ["", "### Latency raw evidence", "", _md_evidence_links(evidence_links)]
        guardrails = report.get("guardrail_results")
        if guardrails:
            lines += ["", "### Verification evidence bundle guardrails", ""]
            lines.append(f"- Guardrail results: `{guardrails.get('guardrail_results')}`")
            lines.append(f"- Private isolation: `{guardrails.get('private_isolation_result')}`")
            lines.append(f"- Motion review: `{guardrails.get('motion_review_result')}`")
        lines.append("")
    else:
        lines += ["No latency scorecard was attached to this run bundle.", ""]
    return "\n".join(lines)


def build_report_bundle(bundle_root: str | Path, *, run_manifest: dict[str, Any],
                        inventory_items: list[Any], records: list[dict[str, Any]],
                        defects_extra: list[dict[str, Any]] | None = None,
                        cleanup: dict[str, Any] | None = None,
                        evidence_manifest: dict[str, Any] | None = None,
                        fixture_log: dict[str, Any] | None = None,
                        inventory_version: str = "1.0.0",
                        latency_scorecard: dict[str, Any] | None = None,
                        floor_explanations: list[dict[str, Any]] | None = None,
                        latency_evidence_links: list[str] | None = None,
                        verification_bundle: dict[str, Any] | None = None) -> dict[str, Any]:
    root = Path(bundle_root)
    records_by_id = {r["item_id"]: r for r in records}
    defects, observations, _ = _build_defects(records)
    if defects_extra:
        defects.extend(defects_extra)
    blind_spots = _build_blind_spots(records, defects)
    # Generated blind spots for unexecuted items (abort / filtered selection).
    selection = run_manifest.get("selection") or {}
    areas_filter = selection.get("areas_filter") or []
    known_blind_items = {b.get("item_id") for b in blind_spots}
    for item in inventory_items:
        if item.id in records_by_id:
            continue
        reason = BlindSpotReason.aborted_before_execution.value
        detail = "Run ended before this item was executed."
        if areas_filter and item.area not in areas_filter:
            reason = BlindSpotReason.not_applicable_scope.value
            detail = f"Item excluded by --areas filter ({', '.join(areas_filter)})."
        if item.id in known_blind_items and any(b.get("item_id") == item.id and b.get("reason") == reason for b in blind_spots):
            continue
        blind_spots.append({
            "blind_spot_id": f"BS-{len(blind_spots) + 1:03d}",
            "item_id": item.id,
            "topic": item.title,
            "area": item.area,
            "reason": reason,
            "reason_detail": detail,
            "what_was_verified": "none (not executed)",
            "evidence_refs": ["manifest.json"],
            "residual_risk": "Capability remains unverified in this run.",
            "recommended_followup": "Re-run the item when selected and available.",
            "created_at_iso": run_manifest.get("ended_at_iso") or now_iso(),
        })
    # Ensure evidence capture-limited records have blind spots.
    for record in records:
        for cand in record.get("evidence_blind_spot_candidates") or []:
            if not any(b.get("item_id") == record["item_id"] and b.get("reason") == cand.get("reason") for b in blind_spots):
                blind_spots.append({
                    "blind_spot_id": f"BS-{len(blind_spots) + 1:03d}",
                    "item_id": record["item_id"],
                    "topic": str(cand.get("topic") or record.get("title")),
                    "area": str(cand.get("area") or record.get("area")),
                    "reason": str(cand.get("reason") or BlindSpotReason.capture_incomplete.value),
                    "reason_detail": str(cand.get("reason_detail") or "Required evidence incomplete"),
                    "what_was_verified": str(cand.get("what_was_verified") or "partial checks only"),
                    "evidence_refs": list(cand.get("evidence_refs") or record.get("evidence_refs") or ["manifest.json"]),
                    "residual_risk": str(cand.get("residual_risk") or "Visual evidence incomplete."),
                    "recommended_followup": str(cand.get("recommended_followup") or "Review and re-capture evidence."),
                    "created_at_iso": str(cand.get("created_at_iso") or record.get("ended_at_iso") or now_iso()),
                })
    # Defect classification non-app needs a linked blind spot on failed items.
    for defect in defects:
        if defect["classification"] == DefectClassification.confirmed_app_defect.value:
            continue
        for item_id in defect.get("affected_items", []):
            if not any(b.get("item_id") == item_id for b in blind_spots):
                blind_spots.append({
                    "blind_spot_id": f"BS-{len(blind_spots) + 1:03d}",
                    "item_id": item_id,
                    "topic": defect["title"],
                    "area": defect["area"],
                    "reason": _blind_spot_reason_for_classification(defect["classification"]),
                    "reason_detail": f"{defect['classification']}: {defect['actual_result']}",
                    "what_was_verified": "partial checks only",
                    "evidence_refs": defect.get("evidence_refs") or ["manifest.json"],
                    "residual_risk": "Outcome not confirmed as an app defect; remains unverified.",
                    "recommended_followup": "Post-run triage against platform/environment expectations.",
                    "created_at_iso": now_iso(),
                })
    entries = build_coverage_entries(inventory_items, records_by_id, defects, blind_spots, selection)
    counts = compute_counts(entries, defects, blind_spots, records_by_id)
    unexecuted = sum(1 for e in entries if not (e.started_at_iso or records_by_id.get(e.item_id, {}).get("attempted")))
    counts["attempted"] = counts["total"] - unexecuted
    outcome_total = sum(counts[k] for k in ("passed", "failed", "blocked", "partial", "not_applicable"))
    by_area: dict[str, dict[str, int]] = {}
    for entry in entries:
        stats = by_area.setdefault(entry.area, {
            "total": 0, "attempted": 0, "passed": 0, "failed": 0, "blocked": 0,
            "partial": 0, "not_applicable": 0,
        })
        stats["total"] += 1
        if records_by_id.get(entry.item_id, {}).get("attempted"):
            stats["attempted"] += 1
        if entry.outcome in stats:
            stats[entry.outcome] += 1
    coverage_summary = {
        "total": counts["total"],
        "attempted": counts["attempted"],
        "passed": counts["passed"],
        "failed": counts["failed"],
        "blocked": counts["blocked"],
        "partial": counts["partial"],
        "not_applicable": counts["not_applicable"],
        "defect_count": counts["defect_count"],
        "blind_spot_count": counts["blind_spot_count"],
        "unexecuted": unexecuted,
        "outcome_total": outcome_total,
        "by_area": by_area,
        "selection": selection,
    }
    evidence_manifest = evidence_manifest or {"run_id": run_manifest.get("run_id"), "artifacts": [], "recording_state": {}, "limitations": []}
    artifacts = evidence_manifest.get("artifacts", [])
    by_kind: dict[str, int] = {}
    for artifact in artifacts:
        by_kind[artifact.get("kind", "unknown")] = by_kind.get(artifact.get("kind", "unknown"), 0) + 1
    non_ok = [a for a in artifacts if a.get("capture_status") != "ok"]
    evidence_summary = {
        "total_artifacts": len(artifacts),
        "by_kind": by_kind,
        "limitations": evidence_manifest.get("limitations", []),
        "non_ok_count": len(non_ok),
        "non_ok_artifacts": [
            {"evidence_id": a.get("evidence_id"), "path": a.get("path"), "capture_status": a.get("capture_status"), "limitation_reason": a.get("limitation_reason")}
            for a in non_ok
        ],
        "index_path": "evidence/index.json",
        "coverage_matrix_path": "coverage-matrix.csv",
        "manifest_path": "manifest.json",
        "ledger_path": "ledger.jsonl",
    }
    cleanup = cleanup or {"status": "not_run", "log_path": "logs/cleanup.json", "actions": [], "restored_ok": False}
    environment = {
        "device_environment": run_manifest.get("device_environment", {}),
        "app_build": run_manifest.get("app_build", {}),
        "tool_versions": run_manifest.get("tool_versions", {}),
        "baselines_applied": run_manifest.get("baselines_applied", []),
        "fixture": run_manifest.get("fixture", {}),
        "selection": selection,
        "repo_root": run_manifest.get("repo_root"),
        "repo_commit_or_dirty": run_manifest.get("repo_commit_or_dirty"),
    }
    run = {
        "run_id": run_manifest.get("run_id"),
        "pack_version": run_manifest.get("pack_version"),
        "inventory_version": run_manifest.get("inventory_version", inventory_version),
        "started_at_iso": run_manifest.get("started_at_iso"),
        "ended_at_iso": run_manifest.get("ended_at_iso"),
        "status": run_manifest.get("status"),
        "abort_reason": run_manifest.get("abort_reason"),
        "app_build": run_manifest.get("app_build", {}),
        "device_environment": run_manifest.get("device_environment", {}),
        "counts": counts,
    }
    floor_status = []
    for item in (floor_explanations or []):
        if isinstance(item, dict):
            floor_status.append({
                "scenario_id": item.get("scenario_id"),
                "flow_class": item.get("flow_class"),
                "target_status": item.get("target_status"),
                "approval_status": item.get("approval_status"),
                "hard_floor_proof_ref": item.get("hard_floor_proof_ref"),
            })
    guardrail_results = None
    if verification_bundle:
        guardrail_results = {
            "guardrail_results": verification_bundle.get("guardrail_results"),
            "private_isolation_result": verification_bundle.get("private_isolation_result"),
            "motion_review_result": verification_bundle.get("motion_review_result"),
        }
    report = {
        "run": run,
        "environment": environment,
        "coverage_summary": coverage_summary,
        "defects": defects,
        "observations": observations,
        "blind_spots": blind_spots,
        "cleanup": cleanup,
        "evidence_summary": evidence_summary,
        "coverage_matrix": [e.to_dict() for e in entries],
        "manifest": {},
        "latency_scorecard": latency_scorecard,
        "floor_explanation_status": floor_status,
        "latency_evidence_links": list(latency_evidence_links or []),
        "guardrail_results": guardrail_results,
    }
    manifest_out = dict(run_manifest)
    manifest_out["counts"] = counts
    manifest_out.setdefault("artifacts", {}).update({
        "report_markdown": "REPORT.md",
        "report_json": "report.json",
        "coverage_matrix": "coverage-matrix.csv",
        "evidence_index": "evidence/index.json",
        "ledger": "ledger.jsonl",
        "cleanup_log": "logs/cleanup.json",
        "preflight": "logs/preflight.json",
        "fixture_requests": "fixtures/requests.jsonl",
    })
    if latency_scorecard is not None:
        manifest_out["artifacts"]["latency_scorecard"] = "latency-scorecard.json"
    if floor_explanations:
        manifest_out["artifacts"]["floor_explanations"] = "floor_explanations.json"
    report["manifest"] = manifest_out
    _atomic_write(root / "manifest.json", json.dumps(manifest_out, indent=2, ensure_ascii=False))
    _atomic_write(root / "report.json", json.dumps(report, indent=2, ensure_ascii=False))
    write_coverage_matrix_csv(root / "coverage-matrix.csv", entries)
    if latency_scorecard is not None:
        _atomic_write(root / "latency-scorecard.json", json.dumps(latency_scorecard, indent=2, ensure_ascii=False))
    if floor_explanations is not None:
        _atomic_write(root / "floor_explanations.json", json.dumps(list(floor_explanations), indent=2, ensure_ascii=False))
    _atomic_write(root / "REPORT.md", render_report_markdown(report))
    return report


def validate_bundle_contract(bundle_path: str | Path, inventory_items: list[Any] | None = None) -> list[str]:
    root = Path(bundle_path)
    problems: list[str] = []
    required_files = [
        "manifest.json", "report.json", "REPORT.md", "coverage-matrix.csv",
        "ledger.jsonl", "evidence/index.json", "logs/cleanup.json",
    ]
    for rel in required_files:
        if not (root / rel).is_file():
            problems.append(f"missing required bundle file: {rel}")
    if problems:
        return problems
    try:
        manifest = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
        report = json.loads((root / "report.json").read_text(encoding="utf-8"))
        evidence = json.loads((root / "evidence/index.json").read_text(encoding="utf-8"))
        cleanup = json.loads((root / "logs/cleanup.json").read_text(encoding="utf-8"))
    except Exception as exc:
        return [f"bundle JSON parse error: {exc}"]
    markdown = (root / "REPORT.md").read_text(encoding="utf-8")
    with open(root / "coverage-matrix.csv", encoding="utf-8", newline="") as fh:
        rows = list(csv.DictReader(fh))
    ledger_lines: list[dict[str, Any]] = []
    for idx, line in enumerate((root / "ledger.jsonl").read_text(encoding="utf-8").splitlines(), start=1):
        if not line.strip():
            continue
        try:
            ledger_lines.append(json.loads(line))
        except Exception as exc:
            problems.append(f"ledger.jsonl line {idx}: invalid JSON: {exc}")

    if inventory_items is None:
        try:
            from .inventory import load_inventory
            inv = load_inventory()
            inventory_items = inv.items
        except Exception:
            inventory_items = None
    if inventory_items is not None:
        inv_ids = [i.id for i in inventory_items]
        if len(rows) != len(inv_ids):
            problems.append(f"coverage matrix row count {len(rows)} != inventory item count {len(inv_ids)}")
        row_ids = [r.get("item_id") for r in rows]
        if row_ids != inv_ids:
            missing = sorted(set(inv_ids) - set(row_ids))
            extra = sorted(set(row_ids) - set(inv_ids))
            if missing:
                problems.append(f"coverage matrix missing inventory IDs: {missing[:5]}")
            if extra:
                problems.append(f"coverage matrix has unknown IDs: {extra[:5]}")
            if not missing and not extra:
                problems.append("coverage matrix item order differs from inventory")

    valid_outcomes = {o.value for o in ItemOutcome if o.value not in ("pending", "running")}
    outcome_counts = {k: 0 for k in ("passed", "failed", "blocked", "partial", "not_applicable")}
    for row in rows:
        outcome = row.get("outcome")
        if outcome not in valid_outcomes:
            problems.append(f"{row.get('item_id')}: invalid or unfinished outcome '{outcome}'")
        else:
            outcome_counts[outcome] += 1
        ctotal = int(row.get("checkpoints_total") or 0)
        cpass = int(row.get("checkpoints_passed") or 0)
        cfail = int(row.get("checkpoints_failed") or 0)
        if cpass + cfail > ctotal:
            problems.append(f"{row.get('item_id')}: checkpoint counts do not reconcile")
        defect_ids = [x for x in (row.get("defect_ids") or "").split(";") if x]
        blind_ids = [x for x in (row.get("blind_spot_ids") or "").split(";") if x]
        if outcome == "failed" and not defect_ids:
            problems.append(f"{row.get('item_id')}: failed item has no linked defect")
        if outcome in ("blocked", "partial", "not_applicable") and not blind_ids:
            problems.append(f"{row.get('item_id')}: {outcome} item has no linked blind spot")
        if outcome == "passed" and (defect_ids or blind_ids):
            problems.append(f"{row.get('item_id')}: passed item links defect/blind spot")
        if outcome == "failed":
            if not any(d.get("defect_id") in defect_ids for d in report.get("defects", [])):
                problems.append(f"{row.get('item_id')}: linked defect IDs not found in report")
        for bid in blind_ids:
            if not any(b.get("blind_spot_id") == bid for b in report.get("blind_spots", [])):
                problems.append(f"{row.get('item_id')}: linked blind spot {bid} not found in report")
        refs = [x for x in (row.get("evidence_refs") or "").split(";") if x]
        for ref in refs:
            clean = ref.split(" [", 1)[0]
            if not clean:
                continue
            if clean in evidence_by_path or clean in evidence_ids:
                artifact = evidence_by_path.get(clean)
                if artifact is not None and artifact.get("capture_status") != "ok":
                    if not any(b.get("item_id") == row.get("item_id") for b in report.get("blind_spots", [])):
                        problems.append(f"{row.get('item_id')}: non-ok evidence ref {clean} has no linked blind spot")
                continue
            if clean.startswith("evidence/") or clean == "manifest.json":
                if not (root / clean).is_file():
                    problems.append(f"{row.get('item_id')}: evidence ref does not resolve: {clean}")
    counts = manifest.get("counts", {})
    expected_counts = {
        "total": len(rows),
        **outcome_counts,
    }
    for key, value in expected_counts.items():
        if counts.get(key) != value:
            problems.append(f"manifest counts.{key}={counts.get(key)} != matrix {value}")
    if counts.get("attempted") is not None:
        unexecuted = sum(1 for r in rows if not (r.get("started_at") or int(r.get("attempts") or 0) > 0))
        if int(counts["attempted"]) + unexecuted != len(rows):
            problems.append("attempted + unexecuted does not reconcile with total")

    # Report sections order.
    positions = []
    for heading in REPORT_HEADINGS:
        pos = markdown.find(heading)
        if pos < 0:
            problems.append(f"REPORT.md missing section heading: {heading}")
        positions.append(pos)
    present_positions = [p for p in positions if p >= 0]
    if present_positions != sorted(present_positions):
        problems.append("REPORT.md sections are out of order")
    confirmed = [d for d in report.get("defects", []) if d.get("classification") == "confirmed_app_defect"]
    if not confirmed and ZERO_DEFECT_STATEMENT not in markdown:
        problems.append("REPORT.md missing explicit zero-defect statement")
    # Defect mandatory fields, dedup, evidence links.
    seen_sigs: set[str] = set()
    seen_defect_ids: set[str] = set()
    evidence_by_path = {a.get("path"): a for a in evidence.get("artifacts", []) if a.get("path")}
    evidence_ids = {a.get("evidence_id") for a in evidence.get("artifacts", [])}
    defect_required = ["defect_id", "signature", "title", "severity", "area", "classification",
                       "preconditions", "steps", "expected_result", "actual_result",
                       "evidence_refs", "reproducibility", "affected_items", "impact",
                       "notes", "first_seen_at_iso"]
    for defect in report.get("defects", []):
        for field in defect_required:
            value = defect.get(field)
            if value in (None, "", [], {}):
                if field == "notes" and not defect.get("notes"):
                    continue
                problems.append(f"{defect.get('defect_id')}: missing mandatory field '{field}'")
        did = defect.get("defect_id")
        if did in seen_defect_ids:
            problems.append(f"duplicate defect ID {did}")
        seen_defect_ids.add(did)
        sig = defect.get("signature")
        if sig in seen_sigs:
            problems.append(f"duplicate defect signature {sig}")
        seen_sigs.add(sig)
        if defect.get("classification") == "confirmed_app_defect":
            repro = defect.get("reproducibility", {})
            if repro.get("status") not in {r.value for r in ReproducibilityStatus}:
                problems.append(f"{did}: invalid reproducibility status")
            if defect.get("severity") not in {s.value for s in Severity}:
                problems.append(f"{did}: invalid severity")
            has_shot = False
            has_video = False
            for ref in defect.get("evidence_refs", []):
                clean = str(ref).split(" [", 1)[0]
                if clean in evidence_by_path or clean in evidence_ids:
                    artifact = evidence_by_path.get(clean)
                    if artifact:
                        if artifact.get("kind", "").startswith("screenshot"):
                            has_shot = True
                        if artifact.get("kind") == "video":
                            has_video = True
                if clean and not (root / clean).is_file() and clean not in evidence_ids:
                    problems.append(f"{did}: evidence ref does not resolve: {clean}")
                if clean.endswith(".png") and (root / clean).is_file():
                    has_shot = True
                if clean.endswith(".mp4") and (root / clean).is_file():
                    has_video = True
            if not has_shot:
                problems.append(f"{did}: confirmed defect missing screenshot evidence")
            if not has_video:
                problems.append(f"{did}: confirmed defect missing video evidence")
            if defect.get("affected_items"):
                for item_id in defect["affected_items"]:
                    if not any(r.get("item_id") == item_id and defect.get("defect_id") in (r.get("defect_ids") or "").split(";") for r in rows):
                        problems.append(f"{did}: linked affected item {item_id} missing from matrix")
    # Blind spot mandatory fields and evidence refs.
    bs_required = ["blind_spot_id", "item_id", "topic", "area", "reason", "reason_detail",
                   "what_was_verified", "evidence_refs", "residual_risk",
                   "recommended_followup", "created_at_iso"]
    seen_bs: set[str] = set()
    for bs in report.get("blind_spots", []):
        for field in bs_required:
            value = bs.get(field)
            if value in (None, "", []):
                problems.append(f"{bs.get('blind_spot_id')}: missing mandatory field '{field}'")
        if bs.get("blind_spot_id") in seen_bs:
            problems.append(f"duplicate blind_spot_id {bs.get('blind_spot_id')}")
        seen_bs.add(bs.get("blind_spot_id"))
        if bs.get("reason") not in {r.value for r in BlindSpotReason}:
            problems.append(f"{bs.get('blind_spot_id')}: invalid blind spot reason")
        for ref in bs.get("evidence_refs", []):
            clean = str(ref).split(" [", 1)[0]
            if clean == "manifest.json" and bs.get("reason") in ("aborted_before_execution", "not_applicable_scope"):
                if not (root / "manifest.json").is_file():
                    problems.append(f"{bs.get('blind_spot_id')}: manifest.json missing")
                continue
            if clean and not (root / clean).is_file() and clean not in evidence_ids and clean not in evidence_by_path:
                problems.append(f"{bs.get('blind_spot_id')}: evidence ref does not resolve: {clean}")
    # Evidence manifest integrity.
    manifest_artifacts = evidence.get("artifacts", [])
    artifact_by_item_kind: dict[tuple[str, str], list[dict[str, Any]]] = {}
    for artifact in manifest_artifacts:
        artifact_by_item_kind.setdefault((artifact.get("item_id", ""), artifact.get("kind", "")), []).append(artifact)
    for artifact in manifest_artifacts:
        for problem in validate_artifact_file(EvidenceArtifactShim(artifact), root):
            problems.append(problem)
    for row in rows:
        item_id = row.get("item_id")
        outcome = row.get("outcome")
        kinds = {k: artifact_by_item_kind.get((item_id, k), []) for k in (
            "video", "screenshot_pre", "screenshot_post",
        )}
        linked_failure_kinds = ("screenshot_checkpoint", "layout_snapshot",
                                "layout_pre", "layout_post", "logcat")
        has_any_linked = any(kinds[k] for k in ("video", "screenshot_pre", "screenshot_post")) or any(
            artifact_by_item_kind.get((item_id, k), []) for k in linked_failure_kinds
        )
        if outcome == "passed":
            if not kinds["video"] or any(a.get("capture_status") != "ok" for a in kinds["video"]):
                problems.append(f"{item_id}: passed item missing valid video evidence")
            if not kinds["screenshot_pre"] or not kinds["screenshot_post"]:
                problems.append(f"{item_id}: passed item missing pre/post screenshots")
        elif outcome in ("failed", "blocked", "partial"):
            reasons = [b.get("reason") for b in report.get("blind_spots", [])
                       if b.get("item_id") == item_id]
            unexecuted = any(r in ("aborted_before_execution", "not_applicable_scope") for r in reasons) and not (row.get("started_at") or int(row.get("attempts") or 0) > 0)
            if not unexecuted and not has_any_linked:
                problems.append(f"{item_id}: {outcome} item has no linked evidence artifacts")
    # Ledger gate/action rule.
    gate_passed: dict[tuple[str, Any], bool] = {}
    for event in ledger_lines:
        if event.get("event") == "gate":
            gate_passed[(event.get("item_id"), event.get("step_index"))] = bool(event.get("passed"))
        elif event.get("event") == "action":
            key = (event.get("item_id"), event.get("step_index"))
            if not gate_passed.get(key):
                problems.append(f"ledger action without passing gate for {key}")
    # Cleanup verification.
    if cleanup.get("actions"):
        if not any(a.get("action") == "verify_device_baseline" for a in cleanup.get("actions", [])):
            problems.append("cleanup log missing verify_device_baseline action")
        for action in cleanup.get("actions", []):
            if action.get("status") not in ("ok", "partial", "failed"):
                problems.append(f"cleanup action {action.get('action')} has invalid status")
            if action.get("status") == "failed":
                if not any(b.get("reason") in ("recovery_failed", "environment_unavailable") for b in report.get("blind_spots", [])):
                    problems.append(f"cleanup failure '{action.get('action')}' not reported as a blind spot")
    return problems


class EvidenceArtifactShim:
    def __init__(self, data: dict[str, Any]):
        from .models import EvidenceArtifact
        self._a = EvidenceArtifact(**{k: data.get(k) for k in (
            "evidence_id", "run_id", "item_id", "step_index", "checkpoint_label", "kind",
            "path", "captured_at_iso", "video_offset_ms", "sha256", "bytes", "width",
            "height", "duration_ms", "capture_status", "limitation_reason",
        )})

    def __getattr__(self, name: str) -> Any:
        return getattr(self._a, name)
