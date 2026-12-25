"""Capture-validity records: collection validation, dataset loading, emission."""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
import hashlib
import json
import os
from pathlib import Path
from typing import Any, Iterable

from .models import (
    CapturePhase,
    CaptureResult,
    CaptureValidityRecord,
    EnvironmentFingerprint,
    EvidenceReference,
    MeasurementPhase,
    MeasurementSample,
    MeasurementScenario,
    WorkloadSignature,
    _to_enum_value,
    is_int,
)
from .baseline import BaselineRecord


def now_iso() -> str:
    return datetime.now().astimezone().isoformat(timespec="milliseconds")


def sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def _load_json(path: str | Path) -> Any:
    return json.loads(Path(path).read_text(encoding="utf-8"))


def _as_capture_records(payload: Any) -> list[CaptureValidityRecord]:
    if isinstance(payload, list):
        return [item if isinstance(item, CaptureValidityRecord) else CaptureValidityRecord.from_dict(item)
                for item in payload]
    if isinstance(payload, dict):
        raw = payload.get("captures")
        if isinstance(raw, list):
            return [item if isinstance(item, CaptureValidityRecord) else CaptureValidityRecord.from_dict(item)
                    for item in raw]
    return []


def _as_scenarios(payload: Any) -> dict[str, MeasurementScenario]:
    if not isinstance(payload, dict):
        return {}
    raw = payload.get("scenarios")
    if raw is None:
        raw = payload.get("measurement_scenarios")
    if not isinstance(raw, list):
        return {}
    result: dict[str, MeasurementScenario] = {}
    for item in raw:
        scenario = item if isinstance(item, MeasurementScenario) else MeasurementScenario.from_dict(item)
        result[scenario.id] = scenario
    return result


def _as_samples(payload: Any) -> list[MeasurementSample]:
    if isinstance(payload, list):
        return [item if isinstance(item, MeasurementSample) else MeasurementSample.from_dict(item)
                for item in payload]
    if isinstance(payload, dict):
        raw = payload.get("samples")
        if isinstance(raw, list):
            return [item if isinstance(item, MeasurementSample) else MeasurementSample.from_dict(item)
                    for item in raw]
    return []


def _as_baselines(payload: Any) -> list[BaselineRecord]:
    if isinstance(payload, dict):
        raw = payload.get("baseline_records")
        if isinstance(raw, list):
            return [item if isinstance(item, BaselineRecord) else BaselineRecord.from_dict(item)
                    for item in raw]
    return []


def _looks_like_captures(payload: Any) -> bool:
    if isinstance(payload, list):
        return bool(payload) and isinstance(payload[0], dict) and "capture_id" in payload[0]
    if isinstance(payload, dict):
        return "captures" in payload and "samples" not in payload
    return False


@dataclass
class MeasurementDataset:
    run_id: str = ""
    samples: list[MeasurementSample] = field(default_factory=list)
    scenarios: dict[str, MeasurementScenario] = field(default_factory=dict)
    captures: dict[str, CaptureValidityRecord] = field(default_factory=dict)
    baseline_records: dict[str, BaselineRecord] = field(default_factory=dict)
    raw: dict[str, Any] = field(default_factory=dict)

    @property
    def samples_by_id(self) -> dict[str, MeasurementSample]:
        return {sample.sample_id: sample for sample in self.samples}


def load_dataset_file(samples_path: str | Path | None = None,
                      captures_path: str | Path | None = None) -> MeasurementDataset:
    """Load a samples/captures payload from disk in list or object form.

    ``samples_path`` may contain ``samples``, ``scenarios``, ``captures`` and
    ``baseline_records``.  ``captures_path`` may be a bare list of captures or an
    object with ``captures`` (and optionally ``scenarios``).
    """
    dataset = MeasurementDataset()
    sample_payload: Any = None
    if samples_path is not None:
        sample_payload = _load_json(samples_path)
        if _looks_like_captures(sample_payload) and captures_path is None:
            captures_path = samples_path
            sample_payload = None
        else:
            if isinstance(sample_payload, dict):
                dataset.raw = dict(sample_payload)
                dataset.run_id = str(sample_payload.get("run_id") or "")
            dataset.samples = _as_samples(sample_payload)
            dataset.scenarios.update(_as_scenarios(sample_payload))
            dataset.baseline_records = {rec.id: rec for rec in _as_baselines(sample_payload)}
            for capture in _as_capture_records(sample_payload):
                dataset.captures[capture.capture_id] = capture
    if captures_path is not None:
        capture_payload = _load_json(captures_path)
        if not dataset.run_id and isinstance(capture_payload, dict):
            dataset.run_id = str(capture_payload.get("run_id") or "")
        for capture in _as_capture_records(capture_payload):
            dataset.captures[capture.capture_id] = capture
        if not dataset.scenarios:
            dataset.scenarios.update(_as_scenarios(capture_payload))
        if not dataset.samples and isinstance(capture_payload, dict) and isinstance(capture_payload.get("samples"), list):
            dataset.samples = _as_samples(capture_payload)
    return dataset


def validate_capture_collection(
    captures: Iterable[CaptureValidityRecord | dict[str, Any]],
    *,
    samples: Iterable[MeasurementSample | dict[str, Any]] | None = None,
    scenarios: dict[str, MeasurementScenario] | None = None,
    ctx: str = "captures",
) -> list[str]:
    records = [c if isinstance(c, CaptureValidityRecord) else CaptureValidityRecord.from_dict(c)
               for c in captures]
    errors: list[str] = []
    by_id: dict[str, CaptureValidityRecord] = {}
    for idx, record in enumerate(records):
        prefix = f"{ctx}[{idx}] ({record.capture_id})"
        errors.extend(f"{prefix}: {e}" for e in record.validate())
        if record.capture_id in by_id:
            errors.append(f"{prefix}: duplicate capture_id")
        else:
            by_id[record.capture_id] = record
    for record in records:
        result = _to_enum_value(record.result)
        prefix = f"{ctx}[{record.capture_id}]"
        if result != CaptureResult.valid.value:
            target_id = record.superseded_by_capture_id
            if not target_id:
                continue
            target = by_id.get(target_id)
            if target is None:
                errors.append(f"{prefix}: superseded_by_capture_id '{target_id}' does not resolve")
                continue
            if _to_enum_value(target.result) != CaptureResult.valid.value:
                errors.append(f"{prefix}: superseded_by_capture_id '{target_id}' must reference a valid rerun capture")
            if target.rerun_of_capture_id != record.capture_id:
                errors.append(f"{prefix}: rerun capture '{target_id}' must set rerun_of_capture_id to '{record.capture_id}'")
            if (target.scenario_id != record.scenario_id or target.opportunity_id != record.opportunity_id
                    or _to_enum_value(target.phase) != _to_enum_value(record.phase)):
                errors.append(f"{prefix}: rerun capture '{target_id}' must match scenario/opportunity/phase")
        if record.rerun_of_capture_id:
            original = by_id.get(record.rerun_of_capture_id)
            if original is None:
                errors.append(f"{prefix}: rerun_of_capture_id '{record.rerun_of_capture_id}' does not resolve")
            else:
                if _to_enum_value(original.result) == CaptureResult.valid.value:
                    errors.append(f"{prefix}: rerun_of_capture_id must reference an invalid capture")
                if original.superseded_by_capture_id != record.capture_id:
                    errors.append(f"{prefix}: original capture must set superseded_by_capture_id to this rerun")
    if scenarios:
        for idx, scenario in enumerate(scenarios.values()):
            if scenario is not None:
                errors.extend(f"scenarios[{idx}] ({scenario.id}): {e}" for e in scenario.validate())
    if samples is not None:
        sample_records = [s if isinstance(s, MeasurementSample) else MeasurementSample.from_dict(s)
                          for s in samples]
        seen_samples: set[str] = set()
        seen_indexes: set[tuple[str, str, int]] = set()
        for idx, sample in enumerate(sample_records):
            prefix = f"samples[{idx}] ({sample.sample_id})"
            if sample.sample_id in seen_samples:
                errors.append(f"{prefix}: duplicate sample_id")
            seen_samples.add(sample.sample_id)
            key = (sample.scenario_id, _to_enum_value(sample.phase), sample.sample_index)
            if key in seen_indexes:
                errors.append(f"{prefix}: duplicate sample_index {sample.sample_index} for scenario/phase")
            seen_indexes.add(key)
            capture = by_id.get(sample.capture_id)
            if capture is None:
                errors.append(f"{prefix}: capture_id '{sample.capture_id}' not found")
            else:
                if _to_enum_value(capture.result) != CaptureResult.valid.value:
                    errors.append(
                        f"{prefix}: references invalid capture '{capture.capture_id}' (result={_to_enum_value(capture.result)})")
                if (capture.scenario_id != sample.scenario_id or capture.opportunity_id != sample.opportunity_id
                        or _to_enum_value(capture.phase) != _to_enum_value(sample.phase)):
                    errors.append(f"{prefix}: capture '{capture.capture_id}' does not match sample scope/phase")
            scenario = scenarios.get(sample.scenario_id) if scenarios else None
            if scenarios:
                if scenario is None:
                    errors.append(f"{prefix}: scenario_id '{sample.scenario_id}' not found")
                elif scenario.opportunity_id != sample.opportunity_id:
                    errors.append(f"{prefix}: scenario opportunity_id does not match sample")
            errors.extend(f"{prefix}: {e}" for e in sample.validate(scenario=scenario))
    return errors


def validate_datasets(dataset: MeasurementDataset, *, ctx: str = "dataset") -> list[str]:
    errors: list[str] = []
    errors.extend(f"{ctx}.{e}" for e in validate_capture_collection(
        dataset.captures.values(), samples=dataset.samples, scenarios=dataset.scenarios, ctx=f"{ctx}.captures"))
    for rec_id, record in dataset.baseline_records.items():
        for err in record.validate():
            errors.append(f"{ctx}.baseline_records[{rec_id}]: {err}")
    return errors


class CaptureValidityRecorder:
    """Collects CaptureValidityRecords and writes ``mandate/captures.json``.

    Used by the real-device pack and profiling/benchmark helpers to persist the
    starting-screen/foreground proof that precedes a measured capture.
    """

    def __init__(self, bundle_root: str | Path, run_id: str, *,
                 phase: CapturePhase | str = CapturePhase.baseline,
                 clock=now_iso):
        self.bundle_root = Path(bundle_root)
        self.run_id = run_id
        self.phase = _to_enum_value(phase)
        self.clock = clock
        self.records: list[CaptureValidityRecord] = []
        self._seq = 0

    def next_capture_id(self, scenario_id: str, prefix: str = "CAP") -> str:
        self._seq += 1
        safe = "".join(ch if ch.isalnum() else "-" for ch in scenario_id.upper()).strip("-")
        return f"{prefix}-{safe or 'SCENARIO'}-{self._seq:04d}"

    def record_valid(self, *, scenario_id: str, opportunity_id: str,
                     expected_foreground_package: str, observed_foreground_package: str,
                     start_screen_predicate: list[dict[str, Any]],
                     observed_screen_markers: list[str], layout_fingerprint_sha256: str,
                     evidence_refs: list[EvidenceReference], validated_by: str,
                     capture_id: str | None = None,
                     phase: CapturePhase | str | None = None,
                     device_serial: str = "") -> CaptureValidityRecord:
        record = CaptureValidityRecord(
            capture_id=capture_id or self.next_capture_id(scenario_id),
            run_id=self.run_id,
            scenario_id=scenario_id,
            opportunity_id=opportunity_id,
            phase=phase or self.phase,
            captured_at=self.clock(),
            device_serial=device_serial or observed_device_serial(observed_foreground_package),
            expected_foreground_package=expected_foreground_package,
            observed_foreground_package=observed_foreground_package,
            start_screen_predicate=list(start_screen_predicate),
            observed_screen_markers=list(observed_screen_markers),
            layout_fingerprint_sha256=layout_fingerprint_sha256,
            result=CaptureResult.valid,
            invalid_reason="",
            superseded_by_capture_id=None,
            rerun_of_capture_id=None,
            evidence_refs=list(evidence_refs),
            validated_by=validated_by,
        )
        self.records.append(record)
        return record

    def record_invalid(self, *, scenario_id: str, opportunity_id: str,
                       result: CaptureResult | str,
                       invalid_reason: str,
                       expected_foreground_package: str,
                       observed_foreground_package: str,
                       start_screen_predicate: list[dict[str, Any]],
                       observed_screen_markers: list[str] | None,
                       layout_fingerprint_sha256: str,
                       evidence_refs: list[EvidenceReference],
                       superseded_by_capture_id: str,
                       validated_by: str,
                       capture_id: str | None = None,
                       phase: CapturePhase | str | None = None,
                       device_serial: str = "") -> CaptureValidityRecord:
        record = CaptureValidityRecord(
            capture_id=capture_id or self.next_capture_id(scenario_id, prefix="CAP-INVALID"),
            run_id=self.run_id,
            scenario_id=scenario_id,
            opportunity_id=opportunity_id,
            phase=phase or self.phase,
            captured_at=self.clock(),
            device_serial=device_serial or observed_device_serial(observed_foreground_package),
            expected_foreground_package=expected_foreground_package,
            observed_foreground_package=observed_foreground_package,
            start_screen_predicate=list(start_screen_predicate),
            observed_screen_markers=list(observed_screen_markers or []),
            layout_fingerprint_sha256=layout_fingerprint_sha256,
            result=result,
            invalid_reason=invalid_reason,
            superseded_by_capture_id=superseded_by_capture_id,
            rerun_of_capture_id=None,
            evidence_refs=list(evidence_refs),
            validated_by=validated_by,
        )
        self.records.append(record)
        return record

    def payload(self) -> dict[str, Any]:
        return {
            "run_id": self.run_id,
            "phase": self.phase,
            "captures": [record.to_dict() for record in self.records],
        }

    def flush(self) -> Path:
        """Atomically write mandate/captures.json and create mandate/samples.json."""
        mandate_dir = self.bundle_root / "mandate"
        mandate_dir.mkdir(parents=True, exist_ok=True)
        captures_path = mandate_dir / "captures.json"
        tmp = captures_path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(self.payload(), indent=2, ensure_ascii=False), encoding="utf-8")
        os.replace(tmp, captures_path)
        samples_path = mandate_dir / "samples.json"
        if not samples_path.exists():
            samples_payload = {
                "run_id": self.run_id,
                "samples": [],
                "captures": [record.to_dict() for record in self.records],
                "baseline_records": [],
            }
            tmp = samples_path.with_suffix(".json.tmp")
            tmp.write_text(json.dumps(samples_payload, indent=2, ensure_ascii=False), encoding="utf-8")
            os.replace(tmp, samples_path)
        return captures_path


def write_empty_mandate_bundle(bundle_root: str | Path, run_id: str) -> None:
    """Create mandate/{captures.json,samples.json} for aborted/empty bundles."""
    mandate_dir = Path(bundle_root) / "mandate"
    mandate_dir.mkdir(parents=True, exist_ok=True)
    (mandate_dir / "captures.json").write_text(json.dumps({
        "run_id": run_id, "phase": "baseline", "captures": [],
    }, indent=2, ensure_ascii=False), encoding="utf-8")
    (mandate_dir / "samples.json").write_text(json.dumps({
        "run_id": run_id, "samples": [], "captures": [], "baseline_records": [],
    }, indent=2, ensure_ascii=False), encoding="utf-8")


def observed_device_serial(observed_foreground_package: str = "") -> str:
    # Capture records produced on the primary device carry the primary serial;
    # callers with preflight data should pass device_serial explicitly.
    from .models import PRIMARY_DEVICE_SERIAL
    return PRIMARY_DEVICE_SERIAL
