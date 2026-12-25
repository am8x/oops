"""Deterministic HTTP fixture server (stdlib ThreadingHTTPServer) with JSONL request log."""

from __future__ import annotations

from datetime import datetime, timezone
import html
import json
import os
from pathlib import Path
import threading
import time
from typing import Any
from urllib.parse import parse_qs, unquote, urlsplit

from .. import FIXTURE_VERSION
from ..models import FixtureRequestRecord

MARKERS: dict[str, str] = {
    "basic": "#1E88E5",
    "second": "#43A047",
    "third": "#FB8C00",
    "search": "#8E24AA",
    "slow": "#00897B",
    "media": "#D81B60",
    "fullscreen": "#3F51B5",
    "permissions": "#607D8B",
    "permissions_granted": "#2E7D32",
    "permissions_denied": "#C62828",
    "permission_denied": "#C62828",
    "file_input": "#455A64",
    "link_target": "#3949AB",
    "pill_hit_test": "#F4511E",
    "empty": "#EEEEEE",
    "error": "#C62828",
    "bang": "#795548",
    "long_scroll_anchors": "#6D4C41",
    "anchor_target": "#5E35B1",
    "cross_page_link": "#00838F",
    "cacheable": "#2E7D32",
    "non_page_actions": "#AD1457",
    "redirect_landing": "#455A64",
}

ENDPOINTS = [
    "/health", "/page/", "/second", "/third", "/search", "/bang/", "/slow",
    "/download/", "/media", "/media_asset/", "/fullscreen", "/permissions",
    "/permission-denied", "/file-input", "/link-target", "/pill-hit-test",
    "/beacon", "/error/404", "/error/500", "/empty", "/redirect",
    "/long-scroll-anchors", "/anchor-target", "/cross-page-link", "/cacheable",
    "/non-page-actions",
]

STATIC_PAGE_ROUTES = {
    "/long-scroll-anchors": "long-scroll-anchors.html",
    "/anchor-target": "anchor-target.html",
    "/cross-page-link": "cross-page-link.html",
    "/cacheable": "cacheable.html",
    "/non-page-actions": "non-page-actions.html",
}


def _now_iso() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="milliseconds")


def endpoint_for_path(path: str) -> str:
    if path == "/health":
        return "health"
    if path == "/":
        return "page"
    if path.startswith("/page/"):
        return "page"
    if path in ("/second", "/third"):
        return path.lstrip("/")
    if path == "/search":
        return "search"
    if path.startswith("/bang/"):
        return "bang"
    if path == "/slow":
        return "slow"
    if path.startswith("/download/"):
        return "download"
    if path == "/media":
        return "media"
    if path.startswith("/media_asset/"):
        return "media_asset"
    if path == "/fullscreen":
        return "fullscreen"
    if path == "/permissions":
        return "permissions"
    if path == "/permission-denied":
        return "permission_denied"
    if path == "/file-input":
        return "file_input"
    if path == "/link-target":
        return "link_target"
    if path == "/pill-hit-test":
        return "pill_hit_test"
    if path == "/beacon":
        return "beacon"
    if path == "/error/404":
        return "error_404"
    if path == "/error/500":
        return "error_500"
    if path == "/empty":
        return "empty"
    if path == "/redirect":
        return "redirect"
    if path == "/long-scroll-anchors":
        return "long_scroll_anchors"
    if path == "/anchor-target":
        return "anchor_target"
    if path == "/cross-page-link":
        return "cross_page_link"
    if path == "/cacheable":
        return "cacheable"
    if path == "/non-page-actions":
        return "non_page_actions"
    return "not_found"


def _html_page(endpoint_id: str, title: str, marker: str, body: str, script: str = "") -> bytes:
    marker_id = marker.lstrip("#").lower()
    doc = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="oops-fixture" content="{html.escape(endpoint_id)}">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{html.escape(title)}</title>
<style>
  html, body {{ margin: 0; padding: 0; min-height: 100%; }}
  body {{ background: {marker}; color: #ffffff; font-family: sans-serif; font-size: 20px; }}
  #oops-marker {{ position: fixed; left: 0; top: 0; width: 100vw; height: 100vh; z-index: 0; background: {marker}; }}
  #oops-content {{ position: relative; z-index: 1; padding: 24px; }}
  a, button {{ display: inline-block; margin: 10px 0; padding: 12px 18px; font-size: 20px; }}
</style>
</head>
<body data-marker="{html.escape(marker)}" data-marker-id="{marker_id}">
<div id="oops-marker" aria-hidden="true"></div>
<div id="oops-content">
{body}
</div>
{script}
</body>
</html>
"""
    return doc.encode("utf-8")


def _basic_page(endpoint_id: str, slug: str, marker: str, heading: str) -> bytes:
    body = f"""<h1 id="page-title">{html.escape(heading)}</h1>
<p id="fixture-marker-text">Marker {html.escape(marker)}</p>
<p><a id="link-second" href="/page/second">Fixture Link Second</a></p>
<p><a id="link-third" href="/page/third">Fixture Link Third</a></p>
<p><a id="link-target" href="/link-target">Fixture Link</a></p>
<div id="long-content">""" + "".join(
        f"<p id=\"para-{i}\">Paragraph {i} for deterministic scrolling and zoom checks.</p>\n" for i in range(1, 41)
    ) + "</div>"
    return _html_page(endpoint_id, f"Oops Fixture {slug}", marker, body)


def _search_page(endpoint_id: str, query_value: str) -> bytes:
    safe = html.escape(query_value)
    body = f"""<h1 id="search-title">Results for: {safe}</h1>
<p id="search-echo">Query: {safe}</p>
<p><a id="search-basic-link" href="/page/basic">Fixture Link Basic</a></p>
"""
    return _html_page(endpoint_id, "Oops Fixture Search", MARKERS["search"], body)


def _media_page(endpoint_id: str) -> bytes:
    body = """<h1 id="media-title">Fixture Media</h1>
<p id="media-state">Media ready</p>
<audio id="fixture-audio" controls preload="auto" src="/media_asset/tone.wav"></audio>
<video id="fixture-video" controls width="320" height="180" preload="none" src="/media_asset/synthetic.mp4"></video>
<button id="play-media" type="button">Play fixture media</button>
<button id="fullscreen-media" type="button">Fullscreen media</button>
"""
    script = """<script>
const state = document.getElementById('media-state');
const marker = document.getElementById('oops-marker');
const audio = document.getElementById('fixture-audio');
function setState(text, color) { state.textContent = text; if (color) { marker.style.background = color; document.body.style.background = color; } }
document.getElementById('play-media').addEventListener('click', async () => {
  try { await audio.play(); } catch (e) {}
  setState('Media playing', '#d81b60');
  try { await fetch('/beacon?event=media_play'); } catch (e) {}
});
audio.addEventListener('play', () => { setState('Media playing', '#d81b60'); try { fetch('/beacon?event=media_play'); } catch (e) {} });
audio.addEventListener('ended', () => { setState('Media ended', '#8e24aa'); });
document.getElementById('fullscreen-media').addEventListener('click', async () => {
  try { await document.documentElement.requestFullscreen(); setState('Fullscreen active', '#3f51b5'); await fetch('/beacon?event=fullscreen'); } catch (e) { setState('Fullscreen unavailable', '#c62828'); }
});
</script>"""
    return _html_page(endpoint_id, "Oops Fixture Media", MARKERS["media"], body, script)


def _fullscreen_page(endpoint_id: str) -> bytes:
    body = """<h1 id="fullscreen-title">Fixture Fullscreen</h1>
<p id="fullscreen-state">Normal view</p>
<button id="enter-fullscreen" type="button">Enter Fullscreen</button>
<button id="exit-fullscreen" type="button">Exit Fullscreen</button>
"""
    script = """<script>
const state = document.getElementById('fullscreen-state');
const marker = document.getElementById('oops-marker');
function upd(text, color) { state.textContent = text; marker.style.background = color; document.body.style.background = color; }
document.getElementById('enter-fullscreen').addEventListener('click', async () => {
  try { await document.documentElement.requestFullscreen(); upd('Fullscreen active', '#3f51b5'); fetch('/beacon?event=fullscreen'); }
  catch (e) { upd('Fullscreen unavailable', '#c62828'); }
});
document.getElementById('exit-fullscreen').addEventListener('click', async () => {
  try { await document.exitFullscreen(); } catch (e) {}
  upd('Normal view', '#3f51b5'); fetch('/beacon?event=fullscreen_exit');
});
document.addEventListener('fullscreenchange', () => {
  if (document.fullscreenElement) upd('Fullscreen active', '#3f51b5'); else upd('Normal view', '#3f51b5');
});
</script>"""
    return _html_page(endpoint_id, "Oops Fixture Fullscreen", MARKERS["fullscreen"], body, script)


def _permissions_page(endpoint_id: str, denied_only: bool = False) -> bytes:
    if denied_only:
        body = """<h1 id="permission-title">Permission denied</h1>
<p id="permission-state">Camera, microphone, and location access were denied.</p>
"""
        return _html_page(endpoint_id, "Oops Fixture Permission Denied", MARKERS["permissions_denied"], body)
    body = """<h1 id="permission-title">Fixture Permissions</h1>
<p id="permission-state">Request a permission below.</p>
<button id="perm-camera" type="button">Request Camera</button>
<button id="perm-microphone" type="button">Request Microphone</button>
<button id="perm-location" type="button">Request Location</button>
"""
    script = """<script>
const state = document.getElementById('permission-state');
const marker = document.getElementById('oops-marker');
function result(ok, name) {
  const text = ok ? 'Permission granted: ' + name : 'Permission denied: ' + name;
  const color = ok ? '#2e7d32' : '#c62828';
  state.textContent = text;
  marker.style.background = color; document.body.style.background = color;
  try { fetch('/beacon?event=permission_result&kind=' + encodeURIComponent(name) + '&result=' + (ok ? 'granted' : 'denied')); } catch (e) {}
}
document.getElementById('perm-camera').addEventListener('click', async () => {
  try { const s = await navigator.mediaDevices.getUserMedia({video:true}); s.getTracks().forEach(t => t.stop()); result(true, 'camera'); }
  catch (e) { result(false, 'camera'); }
});
document.getElementById('perm-microphone').addEventListener('click', async () => {
  try { const s = await navigator.mediaDevices.getUserMedia({audio:true}); s.getTracks().forEach(t => t.stop()); result(true, 'microphone'); }
  catch (e) { result(false, 'microphone'); }
});
document.getElementById('perm-location').addEventListener('click', () => {
  if (!navigator.geolocation) { result(false, 'location'); return; }
  navigator.geolocation.getCurrentPosition(() => result(true, 'location'), () => result(false, 'location'));
});
</script>"""
    return _html_page(endpoint_id, "Oops Fixture Permissions", MARKERS["permissions"], body, script)


def _file_input_page(endpoint_id: str) -> bytes:
    body = """<h1 id="file-input-title">Fixture File Input</h1>
<p id="file-input-state">No file selected</p>
<label for="fixture-file">Choose file</label>
<input id="fixture-file" type="file" name="fixture" />
"""
    script = """<script>
const input = document.getElementById('fixture-file');
input.addEventListener('change', () => {
  const name = input.files && input.files[0] ? input.files[0].name : '';
  document.getElementById('file-input-state').textContent = name ? ('Selected: ' + name) : 'No file selected';
  fetch('/beacon?event=file_selected');
});
</script>"""
    return _html_page(endpoint_id, "Oops Fixture File Input", MARKERS["file_input"], body, script)


def _link_target_page(endpoint_id: str) -> bytes:
    body = """<h1 id="link-target-title">Link target</h1>
<p id="link-target-state">Fixture link target loaded</p>
<p><a id="fixture-link" href="/page/second">Fixture Link</a></p>
"""
    return _html_page(endpoint_id, "Oops Fixture Link Target", MARKERS["link_target"], body)


def _pill_page(endpoint_id: str) -> bytes:
    body = """<h1 id="pill-title">Fixture Pill Hit Test</h1>
<p id="pill-state">Tap zones below</p>
<div style="margin-top:60vh">
<button id="zone-content" type="button" style="display:block;width:90vw;height:120px;">Content tap zone</button>
<button id="zone-near-pill" type="button" style="display:block;width:90vw;height:120px;">Near pill tap zone</button>
</div>
"""
    script = """<script>
function zoneTap(zone) {
  const marker = document.getElementById('oops-marker');
  marker.style.background = '#f4511e'; document.body.style.background = '#f4511e';
  document.getElementById('pill-state').textContent = 'Tapped zone: ' + zone;
  fetch('/beacon?event=page_tap&zone=' + encodeURIComponent(zone));
}
document.getElementById('zone-content').addEventListener('click', () => zoneTap('content'));
document.getElementById('zone-near-pill').addEventListener('click', () => zoneTap('near_pill'));
</script>"""
    return _html_page(endpoint_id, "Oops Fixture Pill Hit Test", MARKERS["pill_hit_test"], body, script)


class _FixtureHandler:
    """Mixin-free handler factory bound to a FixtureServer."""

    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
        server = getattr(self, "fixture_server", None)
        if server is not None:
            server._log_line("%s - %s" % (self.address_string(), format % args))

    def do_GET(self) -> None:
        self._handle("GET")

    def do_HEAD(self) -> None:
        self._handle("HEAD")

    def do_POST(self) -> None:
        self._handle("POST")

    def _handle(self, method: str) -> None:
        from http.server import BaseHTTPRequestHandler  # noqa: F401 (type context)
        server: FixtureServer = self.fixture_server  # type: ignore[attr-defined]
        parsed = urlsplit(self.path)
        path = parsed.path or "/"
        raw_query = parsed.query
        endpoint_id = endpoint_for_path(path)
        status, body, headers = server._build_response(path, raw_query)
        length = len(body)
        headers.setdefault("Content-Length", str(length))
        headers.setdefault("Cache-Control", "no-store")
        server._record_request(method, path, raw_query, status, length, endpoint_id, self.headers.get("User-Agent", ""))
        self.send_response(status)
        for key, value in headers.items():
            self.send_header(key, value)
        self.end_headers()
        if method != "HEAD" and body:
            self.wfile.write(body)


def _make_handler_class(server: "FixtureServer") -> type:
    from http.server import BaseHTTPRequestHandler

    class Handler(BaseHTTPRequestHandler):
        fixture_server = server

        def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
            server._log_line("%s - %s" % (self.address_string(), format % args))

        def do_GET(self) -> None:
            self._handle("GET")

        def do_HEAD(self) -> None:
            self._handle("HEAD")

        def do_POST(self) -> None:
            self._handle("POST")

        def _handle(self, method: str) -> None:
            parsed = urlsplit(self.path)
            path = parsed.path or "/"
            raw_query = parsed.query
            endpoint_id = endpoint_for_path(path)
            status, body, headers, delay_ms = server._build_response_with_delay(path, raw_query)
            if delay_ms > 0:
                time.sleep(delay_ms / 1000.0)
            length = len(body)
            headers.setdefault("Content-Length", str(length))
            headers.setdefault("Cache-Control", "no-store")
            server._record_request(method, path, raw_query, status, length, endpoint_id, self.headers.get("User-Agent", ""))
            self.send_response(status)
            for key, value in headers.items():
                self.send_header(key, value)
            self.end_headers()
            if method != "HEAD" and body:
                self.wfile.write(body)

    return Handler


class FixtureServer:
    def __init__(self, host: str = "127.0.0.1", port: int = 0, log_path: str | Path | None = None,
                 media_dir: str | Path | None = None, server_log_path: str | Path | None = None):
        self.host = host
        self._requested_port = int(port or 0)
        self.port: int = self._requested_port
        self.log_path = Path(log_path) if log_path else None
        self.server_log_path = Path(server_log_path) if server_log_path else None
        self.media_dir = Path(media_dir) if media_dir else Path(__file__).resolve().parent / "media"
        self._httpd: Any = None
        self._thread: threading.Thread | None = None
        self._lock = threading.Lock()
        self._file: Any = None
        self._record_seq = 0
        self.records: list[dict[str, Any]] = []
        self._server_log: Any = None
        self.started_at: str | None = None
        self.stopped_at: str | None = None

    @property
    def base_url(self) -> str:
        return f"http://{self.host}:{self.port}"

    def start(self) -> int:
        from http.server import ThreadingHTTPServer
        if self.log_path:
            self.log_path.parent.mkdir(parents=True, exist_ok=True)
            self._file = open(self.log_path, "a", encoding="utf-8", buffering=1)
        if self.server_log_path:
            self.server_log_path.parent.mkdir(parents=True, exist_ok=True)
            self._server_log = open(self.server_log_path, "a", encoding="utf-8", buffering=1)
        handler_cls = _make_handler_class(self)
        self._httpd = ThreadingHTTPServer((self.host, self._requested_port), handler_cls)
        self._httpd.daemon_threads = True
        self.port = int(self._httpd.server_address[1])
        self.started_at = _now_iso()
        self._thread = threading.Thread(target=self._httpd.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        self._thread.start()
        return self.port

    def stop(self) -> None:
        if self._httpd is not None:
            try:
                self._httpd.shutdown()
                self._httpd.server_close()
            finally:
                self._httpd = None
        if self._thread is not None:
            self._thread.join(timeout=3)
            self._thread = None
        self.stopped_at = _now_iso()
        with self._lock:
            if self._file is not None:
                try:
                    self._file.flush()
                    self._file.close()
                finally:
                    self._file = None
            if self._server_log is not None:
                try:
                    self._server_log.close()
                finally:
                    self._server_log = None

    def health(self) -> dict[str, Any]:
        return {"status": "ok", "fixture_version": FIXTURE_VERSION, "endpoints": list(ENDPOINTS)}

    def _log_line(self, line: str) -> None:
        if self._server_log is not None:
            self._server_log.write(f"{_now_iso()} {line}\n")

    def _record_request(self, method: str, path: str, raw_query: str, status: int, bytes_sent: int,
                        endpoint_id: str, user_agent: str = "") -> FixtureRequestRecord:
        params = parse_qs(raw_query, keep_blank_values=True)
        client_label = (params.get("client") or [None])[0]
        item_hint = (params.get("item_hint") or [None])[0]
        with self._lock:
            self._record_seq += 1
            rec = FixtureRequestRecord(
                request_id=f"req-{self._record_seq:05d}",
                received_at_iso=_now_iso(),
                method=method,
                path=path,
                query=raw_query,
                status_code=status,
                bytes_sent=bytes_sent,
                client_label=client_label,
                item_hint=item_hint,
                scenario_endpoint=endpoint_id,
            )
            data = rec.to_dict()
            if user_agent:
                data["user_agent"] = user_agent
            self.records.append(data)
            if self._file is not None:
                self._file.write(json.dumps(data, ensure_ascii=False) + "\n")
                self._file.flush()
        return rec

    def snapshot_records(self) -> list[dict[str, Any]]:
        with self._lock:
            return list(self.records)

    def _build_response_with_delay(self, path: str, raw_query: str) -> tuple[int, bytes, dict[str, str], int]:
        delay_ms = 0
        if path == "/slow":
            params = parse_qs(raw_query)
            try:
                delay_ms = int((params.get("ms") or ["0"])[0])
            except ValueError:
                delay_ms = 0
            delay_ms = max(0, min(5000, delay_ms))
        elif path.startswith("/download/"):
            params = parse_qs(raw_query)
            try:
                delay_ms = int((params.get("ms") or ["0"])[0])
            except ValueError:
                delay_ms = 0
            delay_ms = max(0, min(10000, delay_ms))
        status, body, headers = self._build_response(path, raw_query)
        return status, body, headers, delay_ms

    def _build_response(self, path: str, raw_query: str) -> tuple[int, bytes, dict[str, str]]:
        params = parse_qs(raw_query, keep_blank_values=True)
        headers = {"Content-Type": "text/html; charset=utf-8"}
        if path == "/health":
            body = json.dumps(self.health()).encode("utf-8")
            return 200, body, {"Content-Type": "application/json; charset=utf-8"}
        if path == "/" or path.startswith("/page/"):
            slug = path.rsplit("/", 1)[-1] if path.startswith("/page/") else "basic"
            if not slug:
                slug = "basic"
            marker_id = (params.get("marker") or [slug])[0]
            marker = MARKERS.get(marker_id, MARKERS.get(slug, MARKERS["basic"]))
            body = _basic_page(f"page-{slug}", slug, marker, f"Oops Fixture {slug}")
            return 200, body, headers
        if path == "/second":
            return 200, _basic_page("second", "second", MARKERS["second"], "Oops Fixture second"), headers
        if path == "/third":
            return 200, _basic_page("third", "third", MARKERS["third"], "Oops Fixture third"), headers
        if path == "/search":
            q = (params.get("q") or [""])[0]
            return 200, _search_page("search", q), headers
        if path.startswith("/bang/"):
            engine = html.escape(path.split("/bang/", 1)[1])
            q = html.escape((params.get("q") or [""])[0])
            return 200, _html_page("bang", f"Oops Fixture bang {engine}", MARKERS["bang"],
                                   f"<h1 id=\"bang-title\">Bang {engine}</h1><p id=\"bang-query\">Results for: {q}</p>"), headers
        if path == "/slow":
            return 200, _basic_page("slow", "slow", MARKERS["slow"], "Oops Fixture slow"), headers
        if path.startswith("/download/"):
            filename = unquote(path.split("/download/", 1)[1]).strip() or "oops_fixture_download.txt"
            safe = "".join(ch for ch in filename if ch.isalnum() or ch in "._-") or "oops_fixture_download.txt"
            pattern = (safe + "\n").encode("ascii")
            payload = (pattern * ((65536 // max(1, len(pattern))) + 1))[:65536]
            return 200, payload, {
                "Content-Type": "application/octet-stream",
                "Content-Disposition": f'attachment; filename="{safe}"',
            }
        if path == "/media":
            return 200, _media_page("media"), headers
        if path.startswith("/media_asset/"):
            name = path.split("/media_asset/", 1)[1]
            safe = Path(name).name
            candidate = (self.media_dir / safe).resolve()
            media_root = self.media_dir.resolve()
            if media_root in candidate.parents and candidate.is_file():
                data = candidate.read_bytes()
                ctype = "audio/wav" if safe.endswith(".wav") else ("video/mp4" if safe.endswith(".mp4") else "application/octet-stream")
                return 200, data, {"Content-Type": ctype, "Accept-Ranges": "none"}
            return 404, b"not found", {"Content-Type": "text/plain; charset=utf-8"}
        if path == "/fullscreen":
            return 200, _fullscreen_page("fullscreen"), headers
        if path == "/permissions":
            return 200, _permissions_page("permissions"), headers
        if path == "/permission-denied":
            return 200, _permissions_page("permission_denied", denied_only=True), headers
        if path == "/file-input":
            return 200, _file_input_page("file_input"), headers
        if path == "/link-target":
            return 200, _link_target_page("link_target"), headers
        if path == "/pill-hit-test":
            return 200, _pill_page("pill_hit_test"), headers
        if path == "/beacon":
            return 204, b"", {"Content-Type": "text/plain; charset=utf-8"}
        if path == "/error/404":
            return 404, _basic_page("error_404", "404", MARKERS["error"], "Oops Fixture Error 404"), headers
        if path == "/error/500":
            return 500, _basic_page("error_500", "500", MARKERS["error"], "Oops Fixture Error 500"), headers
        if path == "/empty":
            body = _html_page("empty", "Oops Fixture Empty", MARKERS["empty"],
                              "<div id=\"oops-empty\"></div>")
            return 200, body, headers
        if path == "/redirect":
            target = (params.get("to") or ["/page/second"])[0]
            if not target.startswith("/") or target.startswith("//"):
                target = "/page/second"
            return 302, b"", {"Location": target, "Content-Type": "text/plain; charset=utf-8"}
        static_file = STATIC_PAGE_ROUTES.get(path)
        if static_file is not None:
            page_path = Path(__file__).resolve().parent / "pages" / static_file
            body = page_path.read_bytes()
            if path == "/cacheable":
                return 200, body, {"Content-Type": "text/html; charset=utf-8", "Cache-Control": "public, max-age=3600"}
            return 200, body, headers
        body = _html_page("not_found", "Fixture Not Found", MARKERS["error"], "<h1>Not Found</h1>")
        return 404, body, headers
