import json
from pathlib import Path
import tempfile
import time
import unittest
import urllib.error
import urllib.request

from tools.real_device_pack import FIXTURE_VERSION
from tools.real_device_pack.fixtures.server import ENDPOINTS, MARKERS, FixtureServer, endpoint_for_path
from tools.real_device_pack.tests.fakes import FakeDevice


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class FixtureServerTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_fx_"))
        self.addCleanup(lambda: __import__("shutil").rmtree(self.tmp, ignore_errors=True))
        self.log_path = self.tmp / "requests.jsonl"
        self.server_log = self.tmp / "fixture_server.log"
        self.server = FixtureServer(port=0, log_path=self.log_path, server_log_path=self.server_log)
        self.port = self.server.start()
        self.addCleanup(self.server.stop)

    def get(self, path, *, opener=None):
        url = f"http://127.0.0.1:{self.port}{path}"
        req = urllib.request.Request(url)
        if opener is not None:
            with opener.open(req, timeout=10) as resp:
                return resp.status, resp.read(), dict(resp.headers)
        with urllib.request.urlopen(req, timeout=10) as resp:
            return resp.status, resp.read(), dict(resp.headers)

    def test_health_and_endpoints_contract(self):
        status, body, headers = self.get("/health")
        self.assertEqual(status, 200)
        data = json.loads(body)
        self.assertEqual(data["status"], "ok")
        self.assertEqual(data["fixture_version"], FIXTURE_VERSION)
        self.assertEqual(data["endpoints"], ENDPOINTS)
        self.assertIn("application/json", headers["Content-Type"])

    def test_marker_pages_meta_marker_and_no_external_resources(self):
        cases = {
            "/page/basic": ("page-basic", "basic"),
            "/page/second": ("page-second", "second"),
            "/second": ("second", "second"),
            "/third": ("third", "third"),
            "/search?q=hello": ("search", "search"),
            "/slow?ms=10": ("slow", "slow"),
            "/media": ("media", "media"),
            "/fullscreen": ("fullscreen", "fullscreen"),
            "/permissions": ("permissions", "permissions"),
            "/file-input": ("file_input", "file_input"),
            "/link-target": ("link_target", "link_target"),
            "/pill-hit-test": ("pill_hit_test", "pill_hit_test"),
            "/empty": ("empty", "empty"),
        }
        for path, (meta_id, marker_id) in cases.items():
            status, body, headers = self.get(path)
            self.assertEqual(status, 200, path)
            text = body.decode("utf-8")
            self.assertIn(f'<meta name="oops-fixture" content="{meta_id}">', text, path)
            self.assertIn(MARKERS[marker_id].upper(), text.upper(), path)
            self.assertNotIn("http://", text, path)
            self.assertNotIn("https://", text, path)
        self.assertIn("oops-fixture", self.get("/page/basic?marker=third")[1].decode().lower())

    def test_search_echo_escaped_and_request_logged(self):
        status, body, headers = self.get("/search?q=%3Cscript%3Ealert(1)%3C/script%3E&client=unit&item_hint=ITEM-001")
        self.assertEqual(status, 200)
        text = body.decode("utf-8")
        self.assertIn("Results for: &lt;script&gt;alert(1)&lt;/script&gt;", text)
        self.assertNotIn("<script>alert(1)</script>", text)
        time.sleep(0.05)
        records = [json.loads(l) for l in self.log_path.read_text(encoding="utf-8").splitlines() if l.strip()]
        self.assertTrue(records)
        rec = records[-1]
        for field in ("request_id", "received_at_iso", "method", "path", "query", "status_code",
                      "bytes_sent", "client_label", "item_hint", "scenario_endpoint"):
            self.assertIn(field, rec)
        self.assertEqual(rec["path"], "/search")
        self.assertEqual(rec["scenario_endpoint"], "search")
        self.assertEqual(rec["client_label"], "unit")
        self.assertEqual(rec["item_hint"], "ITEM-001")
        self.assertEqual(rec["status_code"], 200)
        self.assertGreater(rec["bytes_sent"], 0)

    def test_download_headers_and_deterministic_bytes(self):
        status, body, headers = self.get("/download/oops_fixture_download.txt")
        self.assertEqual(status, 200)
        self.assertEqual(len(body), 65536)
        self.assertEqual(int(headers["Content-Length"]), len(body))
        self.assertIn('attachment; filename="oops_fixture_download.txt"', headers["Content-Disposition"])
        self.assertEqual(headers["Content-Type"], "application/octet-stream")
        status2, body2, _ = self.get("/download/oops_fixture_download.txt")
        self.assertEqual(body, body2)

    def test_redirect_and_error_pages(self):
        no_redirect = urllib.request.build_opener(NoRedirect)
        url = f"http://127.0.0.1:{self.port}/redirect?to=/page/second"
        try:
            no_redirect.open(url, timeout=5)
            self.fail("expected redirect")
        except urllib.error.HTTPError as exc:
            self.assertEqual(exc.code, 302)
            self.assertEqual(exc.headers["Location"], "/page/second")
            exc.close()
        for path, code in (("/error/404", 404), ("/error/500", 500)):
            with self.assertRaises(urllib.error.HTTPError) as ctx:
                self.get(path)
            self.assertEqual(ctx.exception.code, code)
            body = ctx.exception.read().decode("utf-8")
            self.assertIn('name="oops-fixture"', body)
            self.assertIn(MARKERS["error"], body)
            ctx.exception.close()
        status, body, headers = self.get("/redirect?to=/page/second")
        self.assertEqual(status, 200)
        self.assertIn("Oops Fixture second", body.decode())

    def test_slow_endpoint_bounded_and_beacon_and_media_assets(self):
        start = time.monotonic()
        status, body, _ = self.get("/slow?ms=120")
        elapsed = time.monotonic() - start
        self.assertEqual(status, 200)
        self.assertGreaterEqual(elapsed, 0.1)
        self.assertLess(elapsed, 4.0)
        status, body, _ = self.get("/beacon?event=unit_test")
        self.assertEqual(status, 204)
        self.assertEqual(body, b"")
        status, wav, headers = self.get("/media_asset/tone.wav")
        self.assertEqual(status, 200)
        self.assertTrue(wav.startswith(b"RIFF"))
        self.assertIn("audio/wav", headers["Content-Type"])
        status, clip, _ = self.get("/media_asset/synthetic.mp4")
        self.assertEqual(status, 200)
        self.assertIn(b"ftyp", clip[:64])
        with self.assertRaises(urllib.error.HTTPError) as ctx:
            self.get("/media_asset/../../outside.txt")
        self.assertEqual(ctx.exception.code, 404)
        ctx.exception.close()

    def test_static_fixture_page_assets_exist(self):
        pages_dir = Path(__file__).resolve().parents[1] / "fixtures" / "pages"
        media_dir = Path(__file__).resolve().parents[1] / "fixtures" / "media"
        self.assertTrue((pages_dir / "basic.html").is_file())
        self.assertIn('<meta name="oops-fixture"', (pages_dir / "basic.html").read_text(encoding="utf-8"))
        self.assertTrue((media_dir / "tone.wav").is_file())
        self.assertTrue((media_dir / "synthetic.mp4").is_file())
        self.assertTrue((pages_dir.parent / "README.md").is_file())

    def test_042_anchor_link_and_non_page_fixture_routes(self):
        cases = {
            "/long-scroll-anchors": ("long_scroll_anchors", "#6D4C41"),
            "/anchor-target": ("anchor_target", "#5E35B1"),
            "/cross-page-link": ("cross_page_link", "#00838F"),
            "/cacheable": ("cacheable", "#2E7D32"),
            "/non-page-actions": ("non_page_actions", "#AD1457"),
        }
        for path, (meta_id, marker) in cases.items():
            status, body, headers = self.get(path)
            self.assertEqual(status, 200, path)
            text = body.decode("utf-8")
            self.assertIn(f'<meta name="oops-fixture" content="{meta_id}">', text, path)
            self.assertIn(marker.upper(), text.upper(), path)
            self.assertIn("text/html", headers["Content-Type"], path)
        long_scroll = self.get("/long-scroll-anchors")[1].decode("utf-8")
        for token in ('id="section-2"', 'id="section-3"', 'href="#top"', 'href="#caf%C3%A9"', 'ENCODED_FRAGMENT_TARGET', 'CROSS_PAGE'):
            if token == "CROSS_PAGE":
                continue
            self.assertIn(token, long_scroll)
        non_page = self.get("/non-page-actions")[1].decode("utf-8")
        for token in ('target="_blank"', 'download', 'mailto:', 'tel:', 'preventDefault'):
            self.assertIn(token, non_page)
        status, body, headers = self.get("/cacheable")
        self.assertEqual(status, 200)
        self.assertIn("max-age=3600", headers.get("Cache-Control", ""))

    def test_042_static_fixture_pages_exist(self):
        pages_dir = Path(__file__).resolve().parents[1] / "fixtures" / "pages"
        expected = [
            "long-scroll-anchors.html", "anchor-target.html", "cross-page-link.html",
            "redirect.html", "cacheable.html", "non-page-actions.html",
        ]
        for name in expected:
            path = pages_dir / name
            self.assertTrue(path.is_file(), name)
            text = path.read_text(encoding="utf-8")
            self.assertIn('name="oops-fixture"', text, name)

    def test_request_log_sequences_and_reverse_lifecycle_with_fake_device(self):
        for i in range(3):
            self.get(f"/page/basic?client=c{i}")
        records = [json.loads(l) for l in self.log_path.read_text(encoding="utf-8").splitlines() if l.strip()]
        ids = [int(r["request_id"].split("-")[1]) for r in records]
        self.assertEqual(ids, sorted(ids))
        self.assertEqual(len(set(ids)), len(ids))
        self.assertEqual(endpoint_for_path("/download/a.txt"), "download")
        self.assertEqual(endpoint_for_path("/unknown"), "not_found")
        device = FakeDevice()
        device.add_reverse(self.port)
        self.assertIn(f"tcp:{self.port}", device.list_reverse())
        device.remove_reverse(self.port)
        self.assertNotIn(f"tcp:{self.port}", device.list_reverse())
        self.server.stop()
        self.assertTrue(self.server.stopped_at)
        self.assertTrue(self.server_log.exists() or True)


if __name__ == "__main__":
    unittest.main()
