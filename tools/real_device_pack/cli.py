"""CLI entry point for the real-device verification pack."""

from __future__ import annotations

import argparse
from datetime import datetime
import json
from pathlib import Path
import platform
import re
import sys
from typing import Any

from . import PACK_VERSION
from .device import (
    DeviceError, DeviceTransport, PreflightResult, resolve_adb, resolve_android_cli,
    run_preflight,
)
from .inventory import InventoryValidationError, load_inventory
from .models import AREAS


def _default_repo_root() -> str:
    return str(Path(__file__).resolve().parents[2])


def _print_json(payload: dict[str, Any]) -> None:
    print(json.dumps(payload, indent=2, ensure_ascii=False))


def cmd_inventory_validate(args: argparse.Namespace) -> int:
    inv = load_inventory(args.inventory_dir)
    if inv.errors:
        print("Inventory validation failed:", file=sys.stderr)
        for error in inv.errors:
            print(f" - {error}", file=sys.stderr)
        return 1
    manifest_surfaces = len(inv.surface_manifest.surfaces) if inv.surface_manifest else 0
    _print_json({
        "valid": True,
        "inventory_version": inv.inventory_version,
        "items": len(inv.items),
        "areas": sorted({i.area for i in inv.items}),
        "surfaces": manifest_surfaces,
    })
    return 0


def _build_device(args: argparse.Namespace, repo_root: str) -> DeviceTransport:
    adb = resolve_adb(getattr(args, "adb", None), repo_root)
    android = resolve_android_cli(getattr(args, "android_cli", None))
    device = DeviceTransport(
        adb_path=adb, android_cli_path=android,
        serial=(getattr(args, "device", None) or "").strip(),
        package=(getattr(args, "package", None) or "").strip(),
    )
    return device


def cmd_preflight(args: argparse.Namespace) -> int:
    repo_root = args.repo_root or _default_repo_root()
    try:
        device = _build_device(args, repo_root)
    except DeviceError as exc:
        print(f"Preflight failed: {exc}", file=sys.stderr)
        return 1
    try:
        result = run_preflight(device, args.package, apk_path=args.apk, repo_root=repo_root,
                               fixture_probe=True, allow_wake=True)
    except Exception as exc:
        print(f"Preflight failed: {exc}", file=sys.stderr)
        return 1
    preflight_dir = Path(repo_root) / "artifacts" / "real-device-runs" / "_preflight"
    preflight_dir.mkdir(parents=True, exist_ok=True)
    path = preflight_dir / "preflight.json"
    path.write_text(json.dumps(result.to_dict(), indent=2, ensure_ascii=False), encoding="utf-8")
    result.preflight_path = str(path)
    print(json.dumps({"ok": result.ok, "reasons": result.reasons, "serial": result.serial,
                      "recording_size": result.recording_size, "preflight_path": str(path)}, indent=2))
    return 0 if result.ok else 1


def _build_label(package: str, app_build: dict[str, Any]) -> str:
    parts = [p for p in package.split(".") if p]
    short = "-".join(parts[-2:]) if len(parts) >= 2 else package
    version = str(app_build.get("version_name") or "build")
    label = f"{short}-{version}"
    label = re.sub(r"[^A-Za-z0-9._-]+", "-", label).strip("-_") or "build"
    return label


def _run_bundle_dir(repo_root: str, label: str) -> tuple[str, Path]:
    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    base = f"{stamp}_{label}"
    root = Path(repo_root) / "artifacts" / "real-device-runs"
    run_id = base
    candidate = root / run_id
    suffix = 2
    while candidate.exists():
        run_id = f"{base}-{suffix}"
        candidate = root / run_id
        suffix += 1
    return run_id, candidate


def _write_preflight_aborted_bundle(repo_root: str, inv: Any, preflight: PreflightResult,
                                    args: argparse.Namespace, label: str,
                                    areas_filter: list[str] | None) -> tuple[str, Path, list[str]]:
    from .report import build_report_bundle, validate_bundle_contract
    from .runner import _repo_commit

    run_id, bundle_root = _run_bundle_dir(repo_root, label)
    for rel in ("logs", "fixtures", "evidence"):
        (bundle_root / rel).mkdir(parents=True, exist_ok=True)
    from .mandate.capture import write_empty_mandate_bundle
    write_empty_mandate_bundle(bundle_root, run_id)
    reason = "; ".join(preflight.reasons) or "preflight_failed"
    preflight_path = bundle_root / "logs" / "preflight.json"
    preflight.preflight_path = str(preflight_path)
    preflight_path.write_text(json.dumps(preflight.to_dict(), indent=2, ensure_ascii=False), encoding="utf-8")
    (bundle_root / "evidence" / "index.json").write_text(json.dumps({
        "run_id": run_id, "artifacts": [], "recording_state": {}, "limitations": [],
    }, indent=2), encoding="utf-8")
    now = datetime.now().astimezone().isoformat(timespec="milliseconds")
    cleanup_actions = [{
        "action": "verify_device_baseline", "target": "device", "before_value": None,
        "after_value": "preflight_aborted", "status": "failed", "error": reason,
        "executed_at_iso": now,
    }]
    cleanup_summary = {
        "status": "issues", "log_path": "logs/cleanup.json", "actions": cleanup_actions,
        "restored_ok": False, "fixture_stopped": False, "reverse_removed": False,
    }
    (bundle_root / "logs" / "cleanup.json").write_text(
        json.dumps({"baseline": None, "actions": cleanup_actions, "status": "issues"}, indent=2),
        encoding="utf-8")
    run_ledger = [
        {"event": "preflight_failed", "run_id": run_id, "ts": now, "reasons": preflight.reasons},
        {"event": "run_finalized", "run_id": run_id, "ts": now, "status": "aborted",
         "abort_reason": f"preflight_failed: {reason}"},
    ]
    (bundle_root / "ledger.jsonl").write_text("\n".join(json.dumps(r) for r in run_ledger) + "\n", encoding="utf-8")
    manifest = {
        "run_id": run_id,
        "pack_version": PACK_VERSION,
        "inventory_version": inv.inventory_version,
        "started_at_iso": now,
        "ended_at_iso": now,
        "status": "aborted",
        "repo_root": repo_root,
        "repo_commit_or_dirty": _repo_commit(repo_root),
        "device_environment": preflight.device_environment,
        "app_build": preflight.app_build,
        "tool_versions": preflight.tool_versions,
        "baselines_applied": [],
        "selection": {"areas_filter": areas_filter, "reset_allowed": True},
        "counts": {},
        "artifacts": {},
        "cleanup": cleanup_summary,
        "abort_reason": f"preflight_failed: {reason}",
        "fixture": {"port": None, "fixture_version": None, "reverse_established": False,
                    "requests_log": "fixtures/requests.jsonl"},
    }
    records = [{
        "item_id": "run",
        "area": "run",
        "title": "Preflight failure",
        "baseline": "fresh_install",
        "outcome": "blocked",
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
            "topic": "Preflight failure — no device coverage executed",
            "area": "run",
            "reason": "environment_unavailable",
            "reason_detail": reason,
            "what_was_verified": "none (preflight aborted before coverage)",
            "evidence_refs": ["logs/preflight.json"],
            "residual_risk": "No inventory capability was verified on device in this run.",
            "recommended_followup": "Resolve preflight reasons (unlock/authorize device, verify packages/tooling) and re-run.",
            "created_at_iso": now,
        }],
        "evidence_blind_spot_candidates": [],
        "evidence_refs": ["logs/preflight.json"],
        "started_at_iso": "",
        "ended_at_iso": now,
        "notes": f"Preflight failed: {reason}",
        "what_was_verified": "preflight checks only",
    }]
    build_report_bundle(
        bundle_root, run_manifest=manifest, inventory_items=inv.items, records=records,
        cleanup=cleanup_summary,
        evidence_manifest={"run_id": run_id, "artifacts": [], "recording_state": {}, "limitations": []},
        inventory_version=inv.inventory_version,
    )
    problems = validate_bundle_contract(bundle_root, inv.items)
    (bundle_root / "logs" / "validation.json").write_text(
        json.dumps({"valid": not problems, "problems": problems}, indent=2), encoding="utf-8")
    return run_id, bundle_root, problems


def cmd_run(args: argparse.Namespace) -> int:
    from .fixtures.server import FixtureServer
    from .report import validate_bundle_contract
    from .runner import ScenarioRunner

    repo_root = args.repo_root or _default_repo_root()
    inv = load_inventory(args.inventory_dir)
    if not inv.valid:
        print("Inventory validation failed; cannot run:", file=sys.stderr)
        for error in inv.errors:
            print(f" - {error}", file=sys.stderr)
        return 1
    areas_filter: list[str] | None = None
    if args.areas:
        areas_filter = [a.strip() for a in args.areas.split(",") if a.strip()]
        unknown = [a for a in areas_filter if a not in AREAS]
        if unknown:
            print(f"Unknown --areas values: {unknown}", file=sys.stderr)
            return 2
        if not inv.items_for_areas(areas_filter):
            print(f"No inventory items selected by --areas {areas_filter}", file=sys.stderr)
            return 2
    try:
        device = _build_device(args, repo_root)
    except DeviceError as exc:
        print(f"Preflight failed: {exc}", file=sys.stderr)
        return 1
    try:
        preflight = run_preflight(device, args.package, apk_path=args.apk, repo_root=repo_root,
                                  fixture_probe=True, allow_wake=True)
    except Exception as exc:
        print(f"Preflight failed: {exc}", file=sys.stderr)
        return 1
    if not preflight.ok:
        preflight_dir = Path(repo_root) / "artifacts" / "real-device-runs" / "_preflight"
        preflight_dir.mkdir(parents=True, exist_ok=True)
        (preflight_dir / "preflight.json").write_text(
            json.dumps(preflight.to_dict(), indent=2, ensure_ascii=False), encoding="utf-8")
        label = args.build_label or _build_label(args.package, preflight.app_build)
        run_id, bundle_root, problems = _write_preflight_aborted_bundle(
            repo_root, inv, preflight, args, label, areas_filter)
        print(json.dumps({
            "run_id": run_id, "bundle": str(bundle_root), "status": "aborted",
            "abort_reason": f"preflight_failed: {'; '.join(preflight.reasons)}",
            "bundle_valid": not problems, "reasons": preflight.reasons,
        }, indent=2, ensure_ascii=False))
        print("Preflight failed; run aborted before coverage:", file=sys.stderr)
        for reason in preflight.reasons:
            print(f" - {reason}", file=sys.stderr)
        return 1
    label = args.build_label or _build_label(args.package, preflight.app_build)
    run_id, bundle_root = _run_bundle_dir(repo_root, label)
    bundle_root.mkdir(parents=True, exist_ok=False)
    (bundle_root / "logs").mkdir(parents=True, exist_ok=True)
    (bundle_root / "fixtures").mkdir(parents=True, exist_ok=True)
    preflight_path = bundle_root / "logs" / "preflight.json"
    preflight.preflight_path = str(preflight_path)
    preflight_path.write_text(json.dumps(preflight.to_dict(), indent=2, ensure_ascii=False), encoding="utf-8")
    (bundle_root / "logs" / "runner.log").write_text(
        f"{datetime.now().isoformat()} run {run_id} pack {PACK_VERSION} starting\n", encoding="utf-8")

    server = FixtureServer(
        host="127.0.0.1", port=int(args.fixture_port or 0),
        log_path=bundle_root / "fixtures" / "requests.jsonl",
        server_log_path=bundle_root / "logs" / "fixture_server.log",
    )
    try:
        port = server.start()
        preflight.fixture_probe["run_port"] = port
    except Exception as exc:
        print(f"Fixture server failed to start: {exc}", file=sys.stderr)
        server.stop()
        return 1
    selection = {"areas_filter": areas_filter, "reset_allowed": True}
    runner = ScenarioRunner(
        inv, device, bundle_root, run_id, fixture_server=server, preflight=preflight,
        selection=selection, apk_path=args.apk, repo_root=repo_root,
    )
    report = runner.execute()
    # Rewrite preflight file with run-time fixture port reflection.
    preflight_path.write_text(json.dumps(preflight.to_dict(), indent=2, ensure_ascii=False), encoding="utf-8")
    problems = validate_bundle_contract(bundle_root, inv.items)
    validation_path = bundle_root / "logs" / "validation.json"
    validation_path.write_text(json.dumps({"valid": not problems, "problems": problems}, indent=2, ensure_ascii=False), encoding="utf-8")
    summary = {
        "run_id": run_id,
        "bundle": str(bundle_root),
        "status": runner.run_manifest.get("status"),
        "abort_reason": runner.aborted_reason,
        "counts": report["run"]["counts"],
        "defects": len([d for d in report["defects"] if d.get("classification") == "confirmed_app_defect"]),
        "blind_spots": len(report["blind_spots"]),
        "bundle_valid": not problems,
    }
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    if problems:
        print("Bundle validation problems:", file=sys.stderr)
        for problem in problems:
            print(f" - {problem}", file=sys.stderr)
        return 2
    return 0 if runner.run_manifest.get("status") == "completed" else 1


def cmd_latency_scorecard(args: argparse.Namespace) -> int:
    import json as _json
    from pathlib import Path as _Path
    from .latency import build_latency_scorecard, render_scorecard_markdown

    def _load(path: str) -> list[dict[str, Any]]:
        payload = _json.loads(_Path(path).read_text(encoding="utf-8"))
        return payload if isinstance(payload, list) else list(payload.get("samples") or [])

    baseline = _load(args.baseline)
    after = _load(args.after)
    floors = []
    if args.floor_explanations:
        payload = _json.loads(_Path(args.floor_explanations).read_text(encoding="utf-8"))
        floors = payload if isinstance(payload, list) else list(payload.get("floor_explanations") or [])
    scorecard = build_latency_scorecard(
        baseline, after, floor_explanations=floors,
        baseline_build=args.baseline_build, after_build=args.after_build,
    )
    output = {"scorecard": scorecard, "valid": scorecard["valid"], "validation_errors": scorecard["validation_errors"]}
    if args.output:
        _Path(args.output).write_text(_json.dumps(scorecard, indent=2, ensure_ascii=False), encoding="utf-8")
    if args.floor_output:
        _Path(args.floor_output).write_text(_json.dumps(floors, indent=2, ensure_ascii=False), encoding="utf-8")
    print(render_scorecard_markdown(scorecard))
    print(_json.dumps(output, indent=2, ensure_ascii=False))
    return 0 if scorecard["valid"] else 1


def _load_optional_json(path: str | None) -> Any:
    if not path:
        return None
    import json as _json
    from pathlib import Path as _Path
    return _json.loads(_Path(path).read_text(encoding="utf-8"))


def _load_bundle_dataset(samples_path: str, extra_captures: str | None = None):
    from pathlib import Path as _Path
    from .mandate.capture import load_dataset_file
    captures_path = extra_captures
    if captures_path is None:
        sibling = _Path(samples_path).with_name("captures.json")
        if sibling.is_file():
            captures_path = str(sibling)
    return load_dataset_file(samples_path, captures_path)


def cmd_mandate_validate_captures(args: argparse.Namespace) -> int:
    from .mandate.capture import load_dataset_file, validate_capture_collection
    if args.captures:
        dataset = load_dataset_file(args.samples, args.captures)
    else:
        dataset = load_dataset_file(args.samples)
    errors = validate_capture_collection(
        dataset.captures.values(), samples=dataset.samples,
        scenarios=dataset.scenarios, ctx="captures")
    payload = {
        "valid": not errors,
        "errors": errors,
        "captures": len(dataset.captures),
        "samples": len(dataset.samples),
    }
    _print_json(payload)
    return 0 if not errors else 1


def cmd_mandate_validate_ledger(args: argparse.Namespace) -> int:
    from pathlib import Path as _Path
    from .mandate.capture import load_dataset_file
    from .mandate.ledger import load_ledger_file, validate_ledger
    ledger = load_ledger_file(args.ledger)
    dataset = load_dataset_file(args.samples, getattr(args, "captures", None))
    reviews = _load_optional_json(args.limiting_beliefs)
    if reviews is None:
        sibling = _Path(args.ledger).with_name("limiting-belief-reviews.json")
        if sibling.is_file():
            reviews = _load_optional_json(str(sibling))
    roots: list[str] = []
    if args.repo_root:
        roots.append(args.repo_root)
    roots.extend(args.evidence_root or [])
    if not roots:
        roots.append(_default_repo_root())
    result = validate_ledger(
        ledger, dataset=dataset, reviews=reviews,
        require_approved=args.require_approved,
        verify_evidence=args.verify_evidence, evidence_roots=roots,
    )
    payload = result.to_dict()
    payload["ledger"] = str(args.ledger)
    _print_json(payload)
    return 0 if result.valid else 1


def cmd_mandate_scorecard(args: argparse.Namespace) -> int:
    from pathlib import Path as _Path
    from .mandate.ledger import load_ledger_file
    from .mandate.scorecard import build_scorecard, render_scorecard_markdown
    ledger = load_ledger_file(args.ledger)
    baseline_ds = _load_bundle_dataset(args.baseline, getattr(args, "baseline_captures", None))
    after_ds = _load_bundle_dataset(args.after, getattr(args, "after_captures", None))
    roots: list[str] = []
    repo_root = args.repo_root or _default_repo_root()
    roots.append(repo_root)
    roots.extend(args.evidence_root or [])
    for samples_path in (args.baseline, args.after):
        bundle_root = _Path(samples_path).resolve().parent.parent
        if bundle_root.is_dir():
            roots.append(str(bundle_root))
    scorecard = build_scorecard(
        ledger, baseline_ds, after_ds,
        clarifications=_load_optional_json(args.clarifications),
        limiting_beliefs=_load_optional_json(args.limiting_beliefs),
        hard_floor_proofs=_load_optional_json(args.hard_floor_proofs),
        exception_approvals=_load_optional_json(args.exception_approvals),
        evidence_roots=roots, repo_root=repo_root,
        verify_evidence=not args.no_verify_evidence,
    )
    output_path = _Path(args.output)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_text(
        __import__("json").dumps(scorecard, indent=2, ensure_ascii=False), encoding="utf-8")
    if args.markdown:
        md_path = _Path(args.markdown)
        md_path.parent.mkdir(parents=True, exist_ok=True)
        md_path.write_text(render_scorecard_markdown(scorecard), encoding="utf-8")
    summary = {
        "valid": scorecard["valid"],
        "output": str(output_path),
        "markdown": str(args.markdown) if args.markdown else None,
        "summary": scorecard.get("summary"),
        "validation_error_count": len(scorecard.get("validation_errors") or []),
    }
    _print_json(summary)
    return 0 if scorecard["valid"] else 1


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="python -m tools.real_device_pack",
                                     description="Real-device exhaustive E2E verification pack")
    parser.add_argument("--version", action="version", version=f"real_device_pack {PACK_VERSION}")
    sub = parser.add_subparsers(dest="command", required=True)

    inv_parser = sub.add_parser("inventory", help="Inventory commands")
    inv_sub = inv_parser.add_subparsers(dest="inventory_command", required=True)
    val = inv_sub.add_parser("validate", help="Validate coverage inventory and surface manifest")
    val.add_argument("--inventory-dir", default=None)
    val.set_defaults(func=cmd_inventory_validate)

    def add_device_args(p: argparse.ArgumentParser) -> None:
        p.add_argument("--device", default="", help="adb serial of the physical device")
        p.add_argument("--package", required=True, help="App package under test (e.g. com.common.oops.debug)")
        p.add_argument("--apk", default=None, help="Optional APK to verify/install")
        p.add_argument("--adb", default=None, help="Path to adb executable")
        p.add_argument("--android-cli", dest="android_cli", default=None, help="Path to android CLI executable")
        p.add_argument("--repo-root", default=None, help="Repository root (defaults to this checkout)")

    pre = sub.add_parser("preflight", help="Run device/build/tool/fixture preflight checks")
    add_device_args(pre)
    pre.set_defaults(func=cmd_preflight)

    run = sub.add_parser("run", help="Run the gated real-device verification sweep")
    add_device_args(run)
    run.add_argument("--fixture-port", type=int, default=0, help="Fixture server port (0 = ephemeral)")
    run.add_argument("--areas", default=None, help="Comma-separated area filter (unselected items become blind spots)")
    run.add_argument("--build-label", default=None, help="Optional build label appended to run id")
    run.add_argument("--inventory-dir", default=None)
    run.set_defaults(func=cmd_run)

    score = sub.add_parser("latency-scorecard", help="Build a per-flow before/after latency scorecard from sample JSON")
    score.add_argument("--baseline", required=True, help="Baseline (W0) LatencySample JSON file")
    score.add_argument("--after", required=True, help="After (EXIT/Wave) LatencySample JSON file")
    score.add_argument("--floor-explanations", default=None, help="FloorExplanationRecord JSON file")
    score.add_argument("--baseline-build", default="w0")
    score.add_argument("--after-build", default="after")
    score.add_argument("--output", default=None, help="Write scorecard JSON to path")
    score.add_argument("--floor-output", default=None, help="Mirror floor explanation JSON to path")
    score.set_defaults(func=cmd_latency_scorecard)

    mandate = sub.add_parser("mandate", help="043 governance gates and scorecard")
    mandate_sub = mandate.add_subparsers(dest="mandate_command", required=True)

    m_captures = mandate_sub.add_parser("validate-captures", help="Validate capture validity records and samples")
    m_captures.add_argument("--captures", default=None, help="captures.json (list or object)")
    m_captures.add_argument("--samples", default=None, help="samples.json (samples/scenarios/captures)")
    m_captures.set_defaults(func=cmd_mandate_validate_captures)

    m_ledger = mandate_sub.add_parser("validate-ledger", help="Validate the opportunity ledger and coverage")
    m_ledger.add_argument("--ledger", required=True, help="opportunity-ledger.json")
    m_ledger.add_argument("--samples", required=True, help="W0 samples.json (with scenarios/captures/baseline_records)")
    m_ledger.add_argument("--captures", default=None, help="Optional captures.json")
    m_ledger.add_argument("--limiting-beliefs", default=None, help="limiting-belief-reviews.json")
    m_ledger.add_argument("--require-approved", action="store_true", help="Fail unless ledger approval is approved")
    m_ledger.add_argument("--verify-evidence", action="store_true", help="Resolve and hash-verify evidence refs")
    m_ledger.add_argument("--repo-root", default=None, help="Repository/evidence root")
    m_ledger.add_argument("--evidence-root", action="append", default=None, help="Additional evidence root (repeatable)")
    m_ledger.set_defaults(func=cmd_mandate_validate_ledger)

    m_score = mandate_sub.add_parser("scorecard", help="Build the 043 per-opportunity scorecard and closure gate")
    m_score.add_argument("--ledger", required=True, help="opportunity-ledger.json")
    m_score.add_argument("--baseline", required=True, help="W0 samples.json")
    m_score.add_argument("--after", required=True, help="Wave/EXIT after samples.json")
    m_score.add_argument("--baseline-captures", default=None, help="Optional W0 captures.json")
    m_score.add_argument("--after-captures", default=None, help="Optional after captures.json")
    m_score.add_argument("--clarifications", default=None, help="clarification-records.json")
    m_score.add_argument("--limiting-beliefs", default=None, help="limiting-belief-reviews.json")
    m_score.add_argument("--hard-floor-proofs", default=None, help="hard-floor-proofs.json")
    m_score.add_argument("--exception-approvals", default=None, help="exception-approvals.json")
    m_score.add_argument("--output", required=True, help="Output scorecard JSON path")
    m_score.add_argument("--markdown", default=None, help="Output scorecard Markdown path")
    m_score.add_argument("--no-verify-evidence", action="store_true", help="Skip evidence path/hash verification")
    m_score.add_argument("--repo-root", default=None, help="Repository/evidence root")
    m_score.add_argument("--evidence-root", action="append", default=None, help="Additional evidence root (repeatable)")
    m_score.set_defaults(func=cmd_mandate_scorecard)
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return int(args.func(args))
    except InventoryValidationError as exc:
        print("Inventory validation failed:", file=sys.stderr)
        for error in exc.errors:
            print(f" - {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("Interrupted", file=sys.stderr)
        return 130
    except DeviceError as exc:
        print(f"Device error: {exc}", file=sys.stderr)
        return 1
    except Exception as exc:
        print(f"Unexpected error: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":  # pragma: no cover
    raise SystemExit(main())
