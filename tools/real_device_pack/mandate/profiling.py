"""Profiling capture metadata helpers (Perfetto, heapprofd, CPU, Compose).

These helpers let profiling/profiling-skill runs emit a validated
``CaptureValidityRecord`` immediately before the profile capture starts and
attach ``EvidenceReference`` entries for the resulting trace/profile artifacts.
See ``PROFILING.md`` in this directory for invocation notes.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from .capture import CaptureValidityRecorder, now_iso, sha256_text
from .models import (
    CapturePhase,
    CaptureResult,
    CaptureValidityRecord,
    EvidenceReference,
    _to_enum_value,
    non_empty_str,
    start_screen_predicate_errors,
)

PROFILE_TOOLS = {"perfetto", "trace_processor", "heapprofd", "cpu_profile", "compose", "dumpsys", "macrobenchmark"}


@dataclass
class ProfileCaptureMetadata:
    capture_id: str = ""
    run_id: str = ""
    scenario_id: str = ""
    opportunity_id: str = ""
    phase: CapturePhase | str = CapturePhase.baseline
    tool: str = ""
    expected_foreground_package: str = ""
    observed_foreground_package: str = ""
    expected_screen_markers: list[str] = field(default_factory=list)
    observed_screen_markers: list[str] = field(default_factory=list)
    start_screen_predicate: list[dict[str, Any]] = field(default_factory=list)
    layout_fingerprint_sha256: str = ""
    started_at: str = ""
    ended_at: str = ""
    artifact_refs: list[EvidenceReference] = field(default_factory=list)
    result: CaptureResult | str = CaptureResult.valid
    invalid_reason: str = ""
    validated_by: str = "profiling_helper"

    def validate(self) -> list[str]:
        errors: list[str] = []
        for name in ("capture_id", "run_id", "scenario_id", "opportunity_id", "tool",
                     "expected_foreground_package", "observed_foreground_package", "validated_by"):
            if not non_empty_str(getattr(self, name)):
                errors.append(f"profile.{name}: must be a non-empty string")
        if self.tool not in PROFILE_TOOLS:
            errors.append(f"profile.tool: invalid value '{self.tool}'")
        if not non_empty_str(self.started_at):
            errors.append("profile.started_at: must be a non-empty ISO timestamp")
        if self.ended_at and self.ended_at < self.started_at:
            errors.append("profile.ended_at: must not be earlier than started_at")
        errors.extend(start_screen_predicate_errors(self.start_screen_predicate, "profile.start_screen_predicate"))
        if self.result == CaptureResult.valid.value:
            if self.observed_foreground_package != self.expected_foreground_package:
                errors.append("profile: valid capture requires observed foreground package == expected")
            missing = [m for m in self.expected_screen_markers if m not in self.observed_screen_markers]
            if missing:
                errors.append(f"profile: expected screen markers missing from observed markers: {missing}")
            if not self.artifact_refs:
                errors.append("profile.artifact_refs: valid captured profile requires at least one evidence reference")
        elif not non_empty_str(self.invalid_reason):
            errors.append("profile.invalid_reason: required when result is not valid")
        for idx, ref in enumerate(self.artifact_refs):
            errors.extend(f"profile.artifact_refs[{idx}]: {e}"
                          for e in (ref if isinstance(ref, EvidenceReference) else EvidenceReference.from_dict(ref)).validate())
        return errors

    def to_dict(self) -> dict[str, Any]:
        return {
            "capture_id": self.capture_id, "run_id": self.run_id,
            "scenario_id": self.scenario_id, "opportunity_id": self.opportunity_id,
            "phase": _to_enum_value(self.phase), "tool": self.tool,
            "expected_foreground_package": self.expected_foreground_package,
            "observed_foreground_package": self.observed_foreground_package,
            "expected_screen_markers": list(self.expected_screen_markers),
            "observed_screen_markers": list(self.observed_screen_markers),
            "start_screen_predicate": list(self.start_screen_predicate),
            "layout_fingerprint_sha256": self.layout_fingerprint_sha256,
            "started_at": self.started_at, "ended_at": self.ended_at,
            "artifact_refs": [r.to_dict() if isinstance(r, EvidenceReference) else r
                              for r in self.artifact_refs],
            "result": _to_enum_value(self.result),
            "invalid_reason": self.invalid_reason,
            "validated_by": self.validated_by,
        }


def layout_fingerprint(layout_json_or_text: str) -> str:
    """Hash the settled starting layout/state snapshot."""
    return sha256_text(layout_json_or_text)


def build_capture_evidence_ref(path: str | Path, run_id: str, kind: str,
                               description: str, sha256: str | None = None) -> EvidenceReference:
    from .models import EVIDENCE_KINDS
    if kind not in EVIDENCE_KINDS:
        raise ValueError(f"invalid evidence kind '{kind}'")
    if sha256 is None:
        import hashlib
        file_path = Path(path)
        if not file_path.is_file():
            raise FileNotFoundError(f"evidence artifact not found: {path}")
        sha256 = hashlib.sha256(file_path.read_bytes()).hexdigest()
    return EvidenceReference(path=str(path), sha256=sha256, run_id=run_id,
                             kind=kind, description=description)


def record_profile_capture(
    recorder: CaptureValidityRecorder,
    *,
    scenario_id: str,
    opportunity_id: str,
    tool: str,
    phase: CapturePhase | str,
    expected_foreground_package: str,
    observed_foreground_package: str,
    expected_screen_markers: list[str],
    observed_screen_markers: list[str],
    start_screen_predicate: list[dict[str, Any]],
    layout_snapshot: str,
    evidence_refs: list[EvidenceReference],
    validated_by: str = "profiling_helper",
    device_serial: str = "",
) -> CaptureValidityRecord:
    """Validate the starting state and emit a capture record before profiling.

    Raises ``AssertionError`` without writing a valid record when the app is
    not foregrounded on the expected screen/state; callers should record an
    invalid capture and re-run with a fresh trace.
    """
    if observed_foreground_package != expected_foreground_package:
        raise AssertionError(
            f"profiling capture requires foreground {expected_foreground_package}, observed {observed_foreground_package}")
    missing = [m for m in expected_screen_markers if m not in observed_screen_markers]
    if missing:
        raise AssertionError(f"profiling capture expected screen markers missing: {missing}")
    errors = start_screen_predicate_errors(start_screen_predicate, "start_screen_predicate")
    if errors:
        raise AssertionError("profiling capture invalid start-screen predicate: " + "; ".join(errors))
    if not non_empty_str(layout_snapshot):
        raise AssertionError("profiling capture requires a settled starting layout snapshot")
    if not evidence_refs:
        raise AssertionError("profiling capture requires starting-screen evidence references")
    if tool not in PROFILE_TOOLS:
        raise ValueError(f"unknown profiling tool '{tool}'")
    return recorder.record_valid(
        scenario_id=scenario_id, opportunity_id=opportunity_id,
        expected_foreground_package=expected_foreground_package,
        observed_foreground_package=observed_foreground_package,
        start_screen_predicate=start_screen_predicate,
        observed_screen_markers=observed_screen_markers,
        layout_fingerprint_sha256=layout_fingerprint(layout_snapshot),
        evidence_refs=evidence_refs, validated_by=validated_by,
        phase=phase, device_serial=device_serial,
    )


def profile_capture_metadata(
    *,
    run_id: str,
    scenario_id: str,
    opportunity_id: str,
    phase: CapturePhase | str,
    tool: str,
    expected_foreground_package: str,
    observed_foreground_package: str,
    expected_screen_markers: list[str],
    observed_screen_markers: list[str],
    start_screen_predicate: list[dict[str, Any]],
    layout_snapshot: str,
    artifact_refs: list[EvidenceReference],
    started_at: str | None = None,
    ended_at: str | None = None,
    result: CaptureResult | str = CaptureResult.valid,
    invalid_reason: str = "",
) -> ProfileCaptureMetadata:
    """Create a self-contained profile-capture metadata record for offline validation."""
    expected_ok = (observed_foreground_package == expected_foreground_package
                   and all(m in observed_screen_markers for m in expected_screen_markers))
    capture_id = f"PROF-{scenario_id.upper().replace('_', '-')}-{tool.upper().replace('_', '-')}"
    meta = ProfileCaptureMetadata(
        capture_id="".join(ch if (ch.isalnum() or ch in "-_.") else "-" for ch in capture_id).upper(),
        run_id=run_id, scenario_id=scenario_id, opportunity_id=opportunity_id,
        phase=phase, tool=tool, expected_foreground_package=expected_foreground_package,
        observed_foreground_package=observed_foreground_package,
        expected_screen_markers=list(expected_screen_markers),
        observed_screen_markers=list(observed_screen_markers),
        start_screen_predicate=list(start_screen_predicate),
        layout_fingerprint_sha256=layout_fingerprint(layout_snapshot),
        started_at=started_at or now_iso(), ended_at=ended_at or "",
        artifact_refs=list(artifact_refs), result=result if not expected_ok else CaptureResult.valid,
        invalid_reason=invalid_reason or ("" if expected_ok else "unexpected starting screen/state"),
    )
    errors = meta.validate()
    if errors:
        raise ValueError("; ".join(errors))
    return meta
