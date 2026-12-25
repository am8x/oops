import hashlib
import io
import json
from pathlib import Path
import tempfile
import time
import unittest

from PIL import Image

from tools.real_device_pack.evidence import (
    EvidenceRecorder, is_black_frame, sha256_bytes, validate_artifact_file,
    validate_mp4, validate_png,
)
from tools.real_device_pack.models import EvidenceArtifact
from tools.real_device_pack.tests.fakes import FakeDevice, make_mp4, make_png


class EvidenceRecorderTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_ev_"))
        self.addCleanup(lambda: __import__("shutil").rmtree(self.tmp, ignore_errors=True))
        self.device = FakeDevice()
        self.rec = EvidenceRecorder(self.tmp, "20261224-120000_test-1.0.0", self.device)

    def test_video_lifecycle_start_stop_pull_validate_manifest(self):
        self.assertFalse(self.rec.is_recording("ITEM-001"))
        state = self.rec.start_item_video("ITEM-001")
        self.assertEqual(state["status"], "recording")
        self.assertTrue(self.rec.is_recording("ITEM-001"))
        self.assertGreaterEqual(self.rec.video_offset_ms("ITEM-001"), 0)
        time.sleep(0.01)
        artifact = self.rec.stop_item_video("ITEM-001", step_index=0)
        self.assertEqual(artifact.kind, "video")
        self.assertEqual(artifact.path, "evidence/videos/ITEM-001.mp4")
        self.assertEqual(artifact.capture_status, "ok")
        self.assertEqual(artifact.sha256, hashlib.sha256((self.tmp / artifact.path).read_bytes()).hexdigest())
        self.assertGreater(artifact.bytes, 0)
        self.assertIsNotNone(artifact.duration_ms)
        self.assertGreaterEqual(artifact.video_offset_ms, 0)
        self.assertFalse(self.rec.is_recording("ITEM-001"))
        index = json.loads((self.tmp / "evidence/index.json").read_text(encoding="utf-8"))
        self.assertEqual(index["run_id"], self.rec.run_id)
        self.assertEqual(len(index["artifacts"]), 1)
        self.assertEqual(index["recording_state"]["ITEM-001"]["status"], "validated")
        self.assertEqual(validate_artifact_file(artifact, self.tmp), [])
        self.assertEqual(self.device.list_remote_temp_files(), [])

    def test_video_start_failure_and_corrupt_and_missing_pull(self):
        self.device.fail_screenrecord = True
        self.rec.start_item_video("ITEM-002")
        art = self.rec.stop_item_video("ITEM-002")
        self.assertEqual(art.capture_status, "limitation")
        self.assertIn("screenrecord_start_failed", art.limitation_reason)
        self.assertTrue(self.rec.manifest.limitations)

        self.device.fail_screenrecord = False
        self.device.corrupt_video = True
        self.rec.start_item_video("ITEM-003")
        art2 = self.rec.stop_item_video("ITEM-003")
        self.assertEqual(art2.capture_status, "limitation")
        self.assertIn("invalid_video", art2.limitation_reason)

        recorder2 = EvidenceRecorder(self.tmp / "b2", "run2", self.device)
        art3 = recorder2.stop_item_video("ITEM-NEVER-STARTED")
        self.assertEqual(art3.capture_status, "missing")
        self.assertEqual(art3.limitation_reason, "recording_not_started")

    def test_screenshots_pre_post_checkpoint_pillow_validation_and_naming(self):
        self.rec.start_item_video("ITEM-004")
        pre = self.rec.capture_screenshot("ITEM-004", "s01-tap", "pre", step_index=0)
        post = self.rec.capture_screenshot("ITEM-004", "s01-tap", "post", step_index=0)
        ckpt = self.rec.capture_screenshot("ITEM-004", "s01-tap", "checkpoint", step_index=0, checkpoint_label="after-tap")
        self.assertEqual(pre.path, "evidence/screenshots/ITEM-004/s01-tap_pre.png")
        self.assertEqual(post.path, "evidence/screenshots/ITEM-004/s01-tap_post.png")
        self.assertEqual(ckpt.path, "evidence/screenshots/ITEM-004/checkpoint-after-tap.png")
        self.assertEqual(pre.kind, "screenshot_pre")
        self.assertEqual(post.kind, "screenshot_post")
        self.assertEqual(ckpt.kind, "screenshot_checkpoint")
        for art in (pre, post, ckpt):
            self.assertEqual(art.capture_status, "ok")
            self.assertEqual(art.width, 1084)
            self.assertEqual(art.height, 2412)
            self.assertEqual(art.sha256, sha256_bytes((self.tmp / art.path).read_bytes()))
            self.assertEqual(validate_artifact_file(art, self.tmp), [])
        self.rec.stop_item_video("ITEM-004")
        index = json.loads((self.tmp / "evidence/index.json").read_text(encoding="utf-8"))
        kinds = sorted(a["kind"] for a in index["artifacts"])
        self.assertIn("screenshot_pre", kinds)
        self.assertIn("screenshot_post", kinds)
        self.assertIn("screenshot_checkpoint", kinds)
        self.assertIn("video", kinds)

    def test_invalid_screenshot_and_missing_capture_status(self):
        bad = self.rec.capture_screenshot("ITEM-005", "s01", "pre", step_index=0, image=b"not a png")
        self.assertEqual(bad.capture_status, "unreadable")
        self.assertIn("PNG validation failed", bad.limitation_reason)
        self.device.fail_screenshot = True
        missing = self.rec.capture_screenshot("ITEM-005", "s02", "post", step_index=1)
        self.assertEqual(missing.capture_status, "missing")
        self.assertIn("screenshot_capture_failed", missing.limitation_reason)
        self.assertGreaterEqual(len(self.rec.manifest.limitations), 2)

    def test_expected_private_blackout_classified_as_ok_with_limitation_note(self):
        self.device.screenshot_bytes = make_png(1084, 2412, (0, 0, 0))
        art = self.rec.capture_screenshot("ITEM-006", "s01", "post", step_index=0, expect_blackout=True)
        self.assertEqual(art.capture_status, "ok")
        self.assertEqual(art.limitation_reason, "private_screenshot_blocking_expected")
        self.assertTrue(is_black_frame((self.tmp / art.path).read_bytes()))
        self.assertTrue(any(l.get("reason") == "private_screenshot_blocking_expected" for l in self.rec.manifest.limitations))
        self.device.screenshot_bytes = make_png(1084, 2412, (240, 240, 240))
        art2 = self.rec.capture_screenshot("ITEM-006", "s02", "post", step_index=1, expect_blackout=True)
        self.assertIsNone(art2.limitation_reason)

    def test_layouts_state_dumps_logcat_and_existing_file_registration(self):
        raw = json.dumps([{"package": self.device.package, "type": "APPLICATION", "bounds": "[0,0][1084,2412]", "content": []}])
        pre = self.rec.save_layout_snapshot("ITEM-007", "s01", "pre", raw, step_index=0)
        post = self.rec.save_layout_snapshot("ITEM-007", "s02", "post", raw, step_index=1)
        ckpt = self.rec.save_layout_snapshot("ITEM-007", "s03", "checkpoint", raw, step_index=2, checkpoint_label="state-a")
        self.assertEqual(pre.path, "evidence/layouts/ITEM-007/s01_pre.json")
        self.assertEqual(post.path, "evidence/layouts/ITEM-007/s02_post.json")
        self.assertEqual(ckpt.path, "evidence/layouts/ITEM-007/state-state-a.json")
        self.assertEqual(ckpt.kind, "layout_snapshot")
        bad = self.rec.save_layout_snapshot("ITEM-007", "s04", "pre", "{broken", step_index=3)
        self.assertEqual(bad.capture_status, "unreadable")
        state = self.rec.save_state_dump("ITEM-007", "gate-failure", {"gate": {"passed": False}}, step_index=4)
        self.assertEqual(state.kind, "state_dump")
        self.assertTrue((self.tmp / state.path).is_file())
        logcat = self.rec.save_logcat_excerpt("ITEM-007", "crash", "E/AndroidRuntime: boom", step_index=5)
        self.assertEqual(logcat.kind, "logcat_excerpt")
        self.assertTrue((self.tmp / logcat.path).is_file())
        log_path = self.tmp / "fixtures/requests.jsonl"
        log_path.parent.mkdir(parents=True, exist_ok=True)
        log_path.write_text('{"request_id":"req-00001"}\n', encoding="utf-8")
        reg = self.rec.register_existing_file("ITEM-007", "fixture_request_log", "fixtures/requests.jsonl", evidence_id="ITEM-007:fixture")
        self.assertEqual(reg.capture_status, "ok")
        missing = self.rec.register_existing_file("ITEM-007", "fixture_request_log", "fixtures/missing.jsonl")
        self.assertEqual(missing.capture_status, "missing")
        self.assertEqual(validate_artifact_file(reg, self.tmp), [])

    def test_validate_artifact_detects_tampering_missing_and_unsafe_paths(self):
        art = self.rec.capture_screenshot("ITEM-008", "s01", "pre", step_index=0)
        path = self.tmp / art.path
        original = path.read_bytes()
        path.write_bytes(make_png(20, 20, (1, 2, 3)))
        problems = validate_artifact_file(art, self.tmp)
        self.assertTrue(any("bytes mismatch" in p or "sha256 mismatch" in p for p in problems))
        path.unlink()
        self.assertTrue(any("missing file" in p for p in validate_artifact_file(art, self.tmp)))
        unsafe = EvidenceArtifact("x", "r", "i", 0, None, "screenshot_pre", "../outside.png", "t", 0, "s", 0)
        self.assertTrue(any("unsafe" in p for p in validate_artifact_file(unsafe, self.tmp)))
        non_ok = EvidenceArtifact("y", "r", "i", 0, None, "video", "evidence/videos/x.mp4", "t", 0, "", 0,
                                  capture_status="limitation", limitation_reason=None)
        self.assertTrue(any("limitation_reason" in p for p in validate_artifact_file(non_ok, self.tmp)))

    def test_low_level_media_validators(self):
        valid, width, height, detail = validate_png(make_png(30, 40))
        self.assertTrue(valid)
        self.assertEqual((width, height), (30, 40))
        valid_bad, _, _, detail_bad = validate_png(b"garbage")
        self.assertFalse(valid_bad)
        self.assertIn("PNG validation failed", detail_bad)
        ok, detail, duration = validate_mp4(make_mp4(1500))
        self.assertTrue(ok)
        self.assertEqual(duration, 1500)
        for data in (b"", b"short", b"x" * 100):
            ok2, detail2, _ = validate_mp4(data)
            self.assertFalse(ok2, detail2)


if __name__ == "__main__":
    unittest.main()
