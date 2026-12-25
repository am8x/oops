# Deterministic Fixture Server

`tools/real_device_pack/fixtures/server.py` runs a stdlib `ThreadingHTTPServer` bound to
`127.0.0.1:<port>` and exposed to the physical device with `adb reverse tcp:<port> tcp:<port>`.

- Fixture version: `1.0.0` (also returned by `GET /health`).
- No external URLs, CDNs, fonts, scripts, or outbound network calls are referenced anywhere.
- Every HTML page contains `<meta name="oops-fixture" content="<endpoint-id>">` and a deterministic
  `#oops-marker` color element.
- Request log: `<run-bundle>/fixtures/requests.jsonl` (one UTF-8 JSON object per line, flushed
  synchronously on every request, no sensitive headers/cookies).
- Server log: `<run-bundle>/logs/fixture_server.log`.

## Marker Colors

| Endpoint / marker id | RGB |
| --- | --- |
| `basic` / `/page/basic` | `#1E88E5` |
| `second` / `/page/second` | `#43A047` |
| `third` / `/page/third` | `#FB8C00` |
| `search` (`/search?q=...`) | `#8E24AA` |
| `slow` (`/slow?ms=...`) | `#00897B` |
| `media` (`/media`) | `#D81B60` |
| `fullscreen` (`/fullscreen`) | `#3F51B5` |
| `permissions` (`/permissions`) | `#607D8B` |
| `permissions_granted` | `#2E7D32` |
| `permissions_denied` / `/permission-denied` | `#C62828` |
| `file_input` (`/file-input`) | `#455A64` |
| `link_target` (`/link-target`) | `#3949AB` |
| `pill_hit_test` (`/pill-hit-test`) | `#F4511E` |
| `empty` (`/empty`) | `#EEEEEE` |
| `error` (`/error/404`, `/error/500`) | `#C62828` |
| `bang` (`/bang/<engine>`) | `#795548` |
| `long_scroll_anchors` (`/long-scroll-anchors`) | `#6D4C41` |
| `anchor_target` (`/anchor-target`) | `#5E35B1` |
| `cross_page_link` (`/cross-page-link`) | `#00838F` |
| `cacheable` (`/cacheable`) | `#2E7D32` |
| `non_page_actions` (`/non-page-actions`) | `#AD1457` |

## Endpoints

| Endpoint | Behavior |
| --- | --- |
| `GET /health` | JSON `{status:"ok", fixture_version:"1.0.0", endpoints:[...]}` |
| `GET /page/<slug>` | Static marker page; `?marker=<id>` overrides marker color; link targets and long scroll content |
| `GET /second`, `GET /third` | Multi-page navigation/history targets with distinct markers |
| `GET /search?q=<query>` | Deterministic `Results for: <q>` page, marker `#8E24AA`; query logged |
| `GET /bang/<engine>?q=<query>` | Deterministic bang result page |
| `GET /slow?ms=<ms>` | Sleeps bounded `0..5000ms`, then returns marker page |
| `GET /download/<filename>` | Attachment headers + deterministic 64 KiB payload (ASCII-safe filename) |
| `GET /media` | Small local audio/video assets from `fixtures/media/`, play button + beacons |
| `GET /fullscreen` | Fullscreen API enter/exit buttons, state marker updates |
| `GET /permissions` | Camera/microphone/location trigger buttons, granted/denied colors and beacons |
| `GET /permission-denied` | Denied result marker page |
| `GET /file-input` | `<input type=file>` opening the system documents UI; change beacon |
| `GET /link-target` | Page with `Fixture Link` anchor and marker `#3949AB` |
| `GET /pill-hit-test` | Content and near-pill tap zones with page beacons |
| `GET /beacon?event=<name>` | `204` beacon endpoint logged in request log |
| `GET /error/404`, `GET /error/500` | HTTP 404/500 marker pages |
| `GET /empty` | Minimal empty marker page |
| `GET /redirect?to=/page/second` | Relative 302 redirect |
| `GET /long-scroll-anchors` | Long-scroll anchor page (`#section-2`, `#section-3`, `#top`, encoded `#caf%C3%A9`), cross-page links |
| `GET /anchor-target` | Cross-page anchor target with `#section-2`/`#section-3` markers |
| `GET /cross-page-link` | Cross-page link destination linking to redirect/slow/cacheable targets |
| `GET /cacheable` | Cacheable fixture with `Cache-Control: public, max-age=3600` |
| `GET /non-page-actions` | `target=_blank`, download, `mailto:`/`tel:`, and script-intercepted links |
| `GET /media_asset/<name>` | Serves files only from the bundled `fixtures/media/` directory |

## Request Log Fields

Each JSONL line contains `request_id`, `received_at_iso`, `method`, `path`, `query`,
`status_code`, `bytes_sent`, `client_label`, `item_hint`, `scenario_endpoint`, plus optional
`user_agent`. Query parameters `client` and `item_hint` populate the optional labels.
