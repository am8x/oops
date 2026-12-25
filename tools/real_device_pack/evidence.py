"""Evidence recorder: per-item video, screenshots, layouts, integrity manifest."""

from __future__ import annotations

from datetime import datetime, timezone
import hashlib
import io
import json
import os
from pathlib import Path
import time
from typing import Any

from .models import EvidenceArtifact, EvidenceManifest


def now_iso() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="milliseconds")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def validate_png(data: bytes) -> tuple[bool, int, int, str]:
    try:
        from PIL import Image
        image = Image.open(io.BytesIO(data))
        fmt = image.format
        image.verify()
        image2 = Image.open(io.BytesIO(data))
        width, height = image2.size
        if fmt != "PNG":
            return False, width, height, f"unexpected image format {fmt}"
        if width <= 0 or height <= 0:
            return False, width, height, "empty image dimensions"
        return True, width, height, "ok"
    except Exception as exc:
        return False, 0, 0, f"PNG validation failed: {exc}"


def validate_mp4(data: bytes) -> tuple[bool, str, int | None]:
    if not data:
        return False, "empty MP4 file", None
    if len(data) < 12:
        return False, "truncated MP4 header", None
    if b"ftyp" not in data[:64]:
        return False, "MP4 missing ftyp box", None
    duration = _parse_mp4_duration_ms(data)
    return True, "ok", duration


def _parse_mp4_duration_ms(data: bytes) -> int | None:
    idx = data.find(b"mvhd")
    if idx < 0 or idx + 20 >= len(data):
        return None
    try:
        version = data[idx + 4]
        if version == 0:
            timescale = int.from_bytes(data[idx + 16:idx + 20], "big")
            duration = int.from_bytes(data[idx + 20:idx + 24], "big")
        else:
            timescale = int.from_bytes(data[idx + 24:idx + 28], "big")
            duration = int.from_bytes(data[idx + 28:idx + 36], "big")
        if timescale > 0:
            return int(duration * 1000 / timescale)
    except Exception:
        return None
    return None


def is_black_frame(data: bytes, max_luminance: int = 16, region: list[int] | None = None) -> bool:
    try:
        from PIL import Image
        image = Image.open(io.BytesIO(data)).convert("L")
        if region:
            x1, y1, x2, y2 = region
            image = image.crop((x1, y1, x2, y2))
        if image.width * image.height <= 250000:
            pixels = list(image.getdata())
            mean = sum(pixels) / max(1, len(pixels))
        else:
            mean = image.resize((1, 1)).getpixel((0, 0))
        return mean <= max_luminance
    except Exception:
        return False


class EvidenceRecorder:
    def __init__(self, bundle_root: str | Path, run_id: str, device: Any,
                 recording_size: str = "542x1206", bitrate: int = 4000000):
        self.bundle_root = Path(bundle_root)
        self.run_id = run_id
        self.device = device
        self.recording_size = recording_size
        self.bitrate = bitrate
        self.evidence_dir = self.bundle_root / "evidence"
        for sub in ("screenshots", "layouts", "videos"):
            (self.evidence_dir / sub).mkdir(parents=True, exist_ok=True)
        (self.bundle_root / "logs").mkdir(parents=True, exist_ok=True)
        (self.bundle_root / "fixtures").mkdir(parents=True, exist_ok=True)
        self.manifest = EvidenceManifest(run_id=run_id)
        self.index_path = self.evidence_dir / "index.json"
        self._item_video: dict[str, dict[str, Any]] = {}
        self._seq: dict[str, int] = {}
        self.write_index()

    # ---- manifest helpers ----
    def _unique_id(self, base: str) -> str:
        count = self._seq.get(base, 0)
        self._seq[base] = count + 1
        return base if count == 0 else f"{base}#{count}"

    def write_index(self) -> None:
        self.index_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.index_path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(self.manifest.to_dict(), indent=2, ensure_ascii=False), encoding="utf-8")
        os.replace(tmp, self.index_path)

    def _add_artifact(self, artifact: EvidenceArtifact) -> EvidenceArtifact:
        self.manifest.artifacts.append(artifact)
        self.write_index()
        return artifact

    def video_offset_ms(self, item_id: str) -> int | None:
        state = self._item_video.get(item_id)
        if not state or state.get("started_monotonic") is None:
            return None
        return int((time.monotonic() - state["started_monotonic"]) * 1000)

    def is_recording(self, item_id: str) -> bool:
        state = self._item_video.get(item_id)
        return bool(state and state.get("status") == "recording" and state.get("pid"))

    def artifacts_for_item(self, item_id: str) -> list[EvidenceArtifact]:
        return [a for a in self.manifest.artifacts if a.item_id == item_id]

    def evidence_refs_for_item(self, item_id: str) -> list[str]:
        refs = []
        for a in self.artifacts_for_item(item_id):
            ref = a.path if a.capture_status == "ok" else (f"{a.path} [{a.capture_status}]" if a.path else a.evidence_id)
            refs.append(ref)
        return refs

    # ---- video lifecycle ----
    def start_item_video(self, item_id: str) -> dict[str, Any]:
        safe_id = item_id.replace(":", "_")
        remote = f"/sdcard/oops_{safe_id}_{int(time.time())}.mp4"
        state: dict[str, Any] = {
            "item_id": item_id,
            "remote_path": remote,
            "status": "starting",
            "pid": None,
            "started_at_iso": now_iso(),
            "started_monotonic": time.monotonic(),
            "size": self.recording_size,
            "bitrate": self.bitrate,
            "error": None,
            "wall_start_epoch": time.time(),
        }
        self._item_video[item_id] = state
        try:
            pid = self.device.start_screenrecord(remote, self.recording_size, self.bitrate)
            state["pid"] = pid
            state["status"] = "recording"
        except Exception as exc:
            state["status"] = "start_failed"
            state["error"] = str(exc)
        self.manifest.recording_state[item_id] = self._public_recording_state(state)
        self.write_index()
        return state

    def _public_recording_state(self, state: dict[str, Any]) -> dict[str, Any]:
        return {
            "item_id": state["item_id"],
            "status": state["status"],
            "pid": state.get("pid"),
            "started_at_iso": state.get("started_at_iso"),
            "stopped_at_iso": state.get("stopped_at_iso"),
            "remote_path": state.get("remote_path"),
            "size": state.get("size"),
            "bitrate": state.get("bitrate"),
            "path": state.get("path"),
            "error": state.get("error"),
            "capture_status": state.get("capture_status"),
            "limitation_reason": state.get("limitation_reason"),
        }

    def stop_item_video(self, item_id: str, step_index: int | None = None,
                        checkpoint_label: str | None = None) -> EvidenceArtifact:
        state = self._item_video.get(item_id)
        rel_path = f"evidence/videos/{item_id.replace(':', '_')}.mp4"
        local_path = self.bundle_root / rel_path
        if state is None:
            artifact = EvidenceArtifact(
                evidence_id=f"{item_id}:video", run_id=self.run_id, item_id=item_id,
                step_index=step_index, checkpoint_label=checkpoint_label, kind="video",
                path=rel_path, captured_at_iso=now_iso(), video_offset_ms=None,
                sha256="", bytes=0, capture_status="missing",
                limitation_reason="recording_not_started",
            )
            self._record_limitation(artifact)
            return self._add_artifact(artifact)
        if state.get("status") == "start_failed":
            state["status"] = "limitation"
            state["capture_status"] = "limitation"
            state["limitation_reason"] = f"screenrecord_start_failed: {state.get('error')}"
            state["stopped_at_iso"] = now_iso()
            artifact = EvidenceArtifact(
                evidence_id=f"{item_id}:video", run_id=self.run_id, item_id=item_id,
                step_index=step_index, checkpoint_label=checkpoint_label, kind="video",
                path=rel_path, captured_at_iso=now_iso(), video_offset_ms=None,
                sha256="", bytes=0, capture_status="limitation",
                limitation_reason=state["limitation_reason"],
            )
            self._record_limitation(artifact)
            self.manifest.recording_state[item_id] = self._public_recording_state(state)
            return self._add_artifact(artifact)
        pid = state.get("pid")
        state["status"] = "stopping"
        stop_error = ""
        try:
            if pid:
                self.device.stop_screenrecord(pid)
            state["status"] = "pulled"
            try:
                self.device.pull_file(state["remote_path"], local_path)
                state["path"] = rel_path
            except Exception as exc:
                stop_error = f"pull_failed: {exc}"
        except Exception as exc:
            stop_error = f"stop_failed: {exc}"
        finally:
            try:
                self.device.delete_remote(state["remote_path"])
            except Exception:
                pass
        captured_at = now_iso()
        offset = self.video_offset_ms(item_id)
        state["stopped_at_iso"] = captured_at
        if local_path.is_file() and not stop_error:
            data = local_path.read_bytes()
            valid, detail, duration_ms = validate_mp4(data)
            if valid:
                state["status"] = "validated"
                state["capture_status"] = "ok"
                artifact = EvidenceArtifact(
                    evidence_id=f"{item_id}:video", run_id=self.run_id, item_id=item_id,
                    step_index=step_index, checkpoint_label=checkpoint_label, kind="video",
                    path=rel_path, captured_at_iso=captured_at, video_offset_ms=offset,
                    sha256=sha256_bytes(data), bytes=len(data), duration_ms=duration_ms,
                    width=self._size_width(), height=self._size_height(),
                    capture_status="ok",
                )
            else:
                state["status"] = "limitation"
                state["capture_status"] = "limitation"
                state["limitation_reason"] = f"invalid_video: {detail}"
                artifact = EvidenceArtifact(
                    evidence_id=f"{item_id}:video", run_id=self.run_id, item_id=item_id,
                    step_index=step_index, checkpoint_label=checkpoint_label, kind="video",
                    path=rel_path, captured_at_iso=captured_at, video_offset_ms=offset,
                    sha256=sha256_bytes(data), bytes=len(data),
                    width=self._size_width(), height=self._size_height(),
                    capture_status="limitation", limitation_reason=f"invalid_video: {detail}",
                )
        else:
            state["status"] = "limitation"
            state["capture_status"] = "limitation"
            reason = stop_error or "video_file_missing"
            state["limitation_reason"] = reason
            artifact = EvidenceArtifact(
                evidence_id=f"{item_id}:video", run_id=self.run_id, item_id=item_id,
                step_index=step_index, checkpoint_label=checkpoint_label, kind="video",
                path=rel_path, captured_at_iso=captured_at, video_offset_ms=offset,
                sha256="", bytes=0, capture_status="limitation", limitation_reason=reason,
            )
        state["stopped_monotonic"] = time.monotonic()
        self.manifest.recording_state[item_id] = self._public_recording_state(state)
        if artifact.capture_status != "ok":
            self._record_limitation(artifact)
        self._add_artifact(artifact)
        return artifact

    def _size_width(self) -> int | None:
        try:
            return int(self.recording_size.lower().split("x")[0])
        except Exception:
            return None

    def _size_height(self) -> int | None:
        try:
            return int(self.recording_size.lower().split("x")[1])
        except Exception:
            return None

    def _record_limitation(self, artifact: EvidenceArtifact) -> None:
        self.manifest.limitations.append({
            "evidence_id": artifact.evidence_id,
            "item_id": artifact.item_id,
            "kind": artifact.kind,
            "capture_status": artifact.capture_status,
            "reason": artifact.limitation_reason,
        })

    # ---- screenshots ----
    def screenshot_rel_path(self, item_id: str, step_label: str, phase: str,
                            checkpoint_label: str | None = None) -> str:
        if checkpoint_label:
            filename = f"checkpoint-{checkpoint_label}.png"
        else:
            filename = f"{step_label}_{phase}.png"
        return f"evidence/screenshots/{item_id}/{filename}"

    def capture_screenshot(self, item_id: str, step_label: str, phase: str,
                           step_index: int | None = None, image: bytes | None = None,
                           checkpoint_label: str | None = None,
                           expect_blackout: bool = False) -> EvidenceArtifact:
        if checkpoint_label:
            kind = "screenshot_checkpoint"
            evidence_base = f"{item_id}:{checkpoint_label}:screenshot"
        else:
            kind = "screenshot_pre" if phase == "pre" else "screenshot_post"
            evidence_base = f"{item_id}:{step_label}:{kind}"
        rel_path = self.screenshot_rel_path(item_id, step_label, phase, checkpoint_label)
        local_path = self.bundle_root / rel_path
        local_path.parent.mkdir(parents=True, exist_ok=True)
        captured_at = now_iso()
        offset = self.video_offset_ms(item_id)
        data = b""
        try:
            data = image if image is not None else self.device.screenshot_png()
        except Exception as exc:
            artifact = EvidenceArtifact(
                evidence_id=self._unique_id(evidence_base), run_id=self.run_id, item_id=item_id,
                step_index=step_index, checkpoint_label=checkpoint_label, kind=kind,
                path=rel_path, captured_at_iso=captured_at, video_offset_ms=offset,
                sha256="", bytes=0, capture_status="missing",
                limitation_reason=f"screenshot_capture_failed: {exc}",
            )
            self._record_limitation(artifact)
            return self._add_artifact(artifact)
        local_path.write_bytes(data)
        valid, width, height, detail = validate_png(data)
        capture_status = "ok"
        limitation_reason = None
        if not valid:
            capture_status = "unreadable"
            limitation_reason = detail
        elif expect_blackout and is_black_frame(data):
            limitation_reason = "private_screenshot_blocking_expected"
            self.manifest.limitations.append({
                "evidence_id": f"{evidence_base}",
                "item_id": item_id,
                "kind": kind,
                "capture_status": "ok",
                "reason": limitation_reason,
                "note": "Expected private screenshot blackout confirmed",
            })
        artifact = EvidenceArtifact(
            evidence_id=self._unique_id(evidence_base), run_id=self.run_id, item_id=item_id,
            step_index=step_index, checkpoint_label=checkpoint_label, kind=kind,
            path=rel_path, captured_at_iso=captured_at, video_offset_ms=offset,
            sha256=sha256_bytes(data), bytes=len(data), width=width if valid else None,
            height=height if valid else None, capture_status=capture_status,
            limitation_reason=limitation_reason,
        )
        if capture_status != "ok":
            self._record_limitation(artifact)
        return self._add_artifact(artifact)

    # ---- layouts ----
    def save_layout_snapshot(self, item_id: str, step_label: str, phase: str, raw_layout: str,
                             step_index: int | None = None,
                             checkpoint_label: str | None = None) -> EvidenceArtifact:
        if checkpoint_label:
            kind = "layout_snapshot"
            filename = f"state-{checkpoint_label}.json"
            evidence_base = f"{item_id}:{checkpoint_label}:layout"
        else:
            kind = "layout_pre" if phase == "pre" else "layout_post"
            filename = f"{step_label}_{phase}.json"
            evidence_base = f"{item_id}:{step_label}:{kind}"
        rel_path = f"evidence/layouts/{item_id}/{filename}"
        local_path = self.bundle_root / rel_path
        local_path.parent.mkdir(parents=True, exist_ok=True)
        captured_at = now_iso()
        offset = self.video_offset_ms(item_id)
        data = raw_layout.encode("utf-8") if isinstance(raw_layout, str) else bytes(raw_layout)
        local_path.write_bytes(data)
        status = "ok"
        reason = None
        try:
            json.loads(data.decode("utf-8"))
        except Exception as exc:
            status = "unreadable"
            reason = f"invalid layout JSON: {exc}"
        artifact = EvidenceArtifact(
            evidence_id=self._unique_id(evidence_base), run_id=self.run_id, item_id=item_id,
            step_index=step_index, checkpoint_label=checkpoint_label, kind=kind,
            path=rel_path, captured_at_iso=captured_at, video_offset_ms=offset,
            sha256=sha256_bytes(data), bytes=len(data), capture_status=status,
            limitation_reason=reason,
        )
        if status != "ok":
            self._record_limitation(artifact)
        return self._add_artifact(artifact)

    # ---- state dumps / logcat ----
    def save_state_dump(self, item_id: str, label: str, payload: dict[str, Any],
                        step_index: int | None = None) -> EvidenceArtifact:
        rel_path = f"evidence/states/{item_id}/{label}.json"
        local_path = self.bundle_root / rel_path
        local_path.parent.mkdir(parents=True, exist_ok=True)
        data = json.dumps(payload, indent=2, ensure_ascii=False).encode("utf-8")
        local_path.write_bytes(data)
        artifact = EvidenceArtifact(
            evidence_id=self._unique_id(f"{item_id}:{label}:state_dump"), run_id=self.run_id,
            item_id=item_id, step_index=step_index, checkpoint_label=label, kind="state_dump",
            path=rel_path, captured_at_iso=now_iso(), video_offset_ms=self.video_offset_ms(item_id),
            sha256=sha256_bytes(data), bytes=len(data), capture_status="ok",
        )
        return self._add_artifact(artifact)

    def save_logcat_excerpt(self, item_id: str, label: str, text: str,
                            step_index: int | None = None) -> EvidenceArtifact:
        rel_path = f"evidence/logcat/{item_id}_{label}.txt"
        local_path = self.bundle_root / rel_path
        local_path.parent.mkdir(parents=True, exist_ok=True)
        data = text.encode("utf-8", errors="replace")
        local_path.write_bytes(data)
        artifact = EvidenceArtifact(
            evidence_id=self._unique_id(f"{item_id}:{label}:logcat"), run_id=self.run_id,
            item_id=item_id, step_index=step_index, checkpoint_label=label, kind="logcat_excerpt",
            path=rel_path, captured_at_iso=now_iso(), video_offset_ms=self.video_offset_ms(item_id),
            sha256=sha256_bytes(data), bytes=len(data), capture_status="ok",
        )
        return self._add_artifact(artifact)

    def register_existing_file(self, item_id: str, kind: str, rel_path: str,
                               step_index: int | None = None, checkpoint_label: str | None = None,
                               evidence_id: str | None = None, allow_missing: bool = False) -> EvidenceArtifact:
        local = self.bundle_root / rel_path
        if local.is_file():
            data = local.read_bytes()
            artifact = EvidenceArtifact(
                evidence_id=self._unique_id(evidence_id or f"{item_id}:{kind}"), run_id=self.run_id,
                item_id=item_id, step_index=step_index, checkpoint_label=checkpoint_label,
                kind=kind, path=rel_path, captured_at_iso=now_iso(),
                video_offset_ms=self.video_offset_ms(item_id), sha256=sha256_bytes(data),
                bytes=len(data), capture_status="ok",
            )
        else:
            artifact = EvidenceArtifact(
                evidence_id=self._unique_id(evidence_id or f"{item_id}:{kind}"), run_id=self.run_id,
                item_id=item_id, step_index=step_index, checkpoint_label=checkpoint_label,
                kind=kind, path=rel_path, captured_at_iso=now_iso(),
                video_offset_ms=None, sha256="", bytes=0,
                capture_status="missing" if not allow_missing else "limitation",
                limitation_reason="file_missing",
            )
        if artifact.capture_status != "ok":
            self._record_limitation(artifact)
        return self._add_artifact(artifact)


def validate_artifact_file(artifact: EvidenceArtifact, bundle_root: str | Path) -> list[str]:
    problems: list[str] = []
    root = Path(bundle_root).resolve()
    path = Path(artifact.path)
    if path.is_absolute() or ".." in path.parts:
        return [f"unsafe evidence path '{artifact.path}'"]
    full = (root / path).resolve()
    try:
        full.relative_to(root)
    except ValueError:
        return [f"evidence path escapes bundle: '{artifact.path}'"]
    if artifact.capture_status != "ok":
        if not artifact.limitation_reason:
            problems.append(f"{artifact.evidence_id}: non-ok capture_status without limitation_reason")
        if full.exists() and artifact.bytes:
            data = full.read_bytes()
            if artifact.sha256 and sha256_bytes(data) != artifact.sha256:
                problems.append(f"{artifact.evidence_id}: sha256 mismatch")
        return problems
    if not full.is_file():
        problems.append(f"{artifact.evidence_id}: missing file {artifact.path}")
        return problems
    data = full.read_bytes()
    if artifact.bytes != len(data):
        problems.append(f"{artifact.evidence_id}: bytes mismatch ({artifact.bytes} != {len(data)})")
    if artifact.sha256 != sha256_bytes(data):
        problems.append(f"{artifact.evidence_id}: sha256 mismatch")
    if artifact.kind in ("screenshot_pre", "screenshot_post", "screenshot_checkpoint"):
        valid, width, height, detail = validate_png(data)
        if not valid:
            problems.append(f"{artifact.evidence_id}: invalid PNG ({detail})")
        elif artifact.width and artifact.height and (artifact.width != width or artifact.height != height):
            problems.append(f"{artifact.evidence_id}: dimension mismatch")
    elif artifact.kind == "video":
        valid, detail, _ = validate_mp4(data)
        if not valid:
            problems.append(f"{artifact.evidence_id}: invalid MP4 ({detail})")
    elif artifact.kind in ("layout_pre", "layout_post", "layout_snapshot"):
        try:
            json.loads(data.decode("utf-8"))
        except Exception as exc:
            problems.append(f"{artifact.evidence_id}: invalid layout JSON ({exc})")
    return problems
