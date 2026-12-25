# Real-Device Exhaustive E2E Verification Pack

Spec: `specs/041-real-device-e2e-verification/` (`spec.md`, `plan.md`, `research.md`,
`data-model.md`, `quickstart.md`, and four contracts under `contracts/`).

This pack drives a **physical Android device** (never an emulator for primary evidence) through a
versioned declarative coverage inventory using real app UI interactions. Before every input it
verifies the device is awake/unlocked, the target app is foreground, the expected screen/mode is
present, the target is visible/enabled/unobstructed, coordinate policy is satisfied, the UI has
settled, and the item's screen recording is active. All interactions stay inside the app except
scenario-declared `SystemSurfaceProcedure` steps (runtime permissions, share/file pickers,
external handoff) with strict package/marker/action/return verification. Every item produces a
continuous per-item video, pre/post full-resolution screenshots, layout snapshots, state metadata,
hashes, and an atomic evidence manifest. Runs finish with a reconciled coverage matrix, structured
defects/blind spots, `REPORT.md`, `report.json`, `manifest.json`, and cleanup/restore evidence in a
self-contained ignored bundle under `artifacts/real-device-runs/<run-id>/`.

Zero app, `app/`, `core/`, `feature/`, `build-logic/`, or Gradle source changes are required.

## Prerequisites

1. **Physical device** connected via USB, developer-authorized, **awake and unlocked** (a secure
   keyguard/PIN cannot be bypassed). Use a dedicated test device/test profile with no personal data.
   - Verify: `adb devices -l`, `adb -s <serial> shell dumpsys window | Select-String "mAwake|isKeyguardShowing"`.
2. **Android platform tools `adb`** and installed **`android` CLI** (`layout --flat --full` support).
   Resolution order: `--adb`/`--android-cli`, `ANDROID_HOME`/`ANDROID_SDK_ROOT`, `local.properties`
   `sdk.dir`, `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe` / `%LOCALAPPDATA%\AndroidCLI\android.exe`,
   then `PATH`.
3. **Python 3.15+** with Pillow 13 (`python -c "import PIL"`), the only non-stdlib runtime dependency:
   ```powershell
   python -m pip install -r tools/real_device_pack/requirements.txt
   ```
4. **App under test** package (e.g., `com.common.oops.debug`) installed, and optionally an APK via
   `--apk` (verifies package/version/SHA-256 and installs with replacement on the dedicated profile).
5. A free localhost fixture port; the pack starts the deterministic fixture server and exposes it to
   the device with `adb reverse tcp:<port> tcp:<port>` (removed during cleanup).

## Commands

Run from the repository root (`python -m tools.real_device_pack ...`).

### Device-free validation

```powershell
python -m unittest discover -s tools/real_device_pack/tests -t . -v
python -m tools.real_device_pack inventory validate
```

`inventory validate` exits non-zero on schema/parse errors, unknown fields/enums, invalid/duplicate
IDs, invalid selectors/regex/actions/keys, coordinate actions without `allow_coordinate_region`,
system-surface steps without `SystemSurfaceProcedure`, unbounded timeouts, unknown fixture endpoints
or missing `fixture_server` requirements, missing/orphan/duplicate surface manifest mappings, parent
cycles, and inventory-version mismatches.

### Preflight (no coverage actions)

```powershell
python -m tools.real_device_pack preflight `
  --device <serial> `
  --package com.common.oops.debug `
  --apk app\build\outputs\apk\debug\app-debug.apk
```

Verifies device selection/physical identity, awake/unlocked state, locale/display/density/font scale,
`android layout` parseability, package/APK metadata + hash/install, `screenrecord` capability probe
with an aspect-matched even size (e.g., `542x1206`), disk space, fixture server bind, and
`adb reverse` add/list/remove. Result is written to
`artifacts/real-device-runs/_preflight/preflight.json`. Any failure exits non-zero with a specific
blocked reason and issues no device coverage input.

### Full unattended run

```powershell
python -m tools.real_device_pack run `
  --device <serial> `
  --package com.common.oops.debug `
  --apk app\build\outputs\apk\debug\app-debug.apk
```

Optional focused validation (`--areas`), still reporting unselected items as blind spots:
```powershell
python -m tools.real_device_pack run --device <serial> --package com.common.oops.debug --areas onboarding
python -m tools.real_device_pack run --package com.common.oops.debug --areas settings_privacy,settings_connections
```

`run` performs preflight first. If preflight fails, the run still writes a partial bundle with
`manifest.json`, `ledger.jsonl`, `REPORT.md`, `report.json`, `coverage-matrix.csv`, and all inventory
items as `aborted_before_execution` blind spots, then exits non-zero. Otherwise it applies baseline
profiles, executes all selected items sequentially, writes incremental reports after each item,
runs cleanup in `finally`, validates the bundle, and exits `0` for completed runs / `1` for aborted
runs.

## Safety and Cleanup Rules

- **App-only boundary**: input is issued only when the focused package is the target app (or a
  matching declared system-surface procedure). Launcher, recents, notification shade/Quick Settings,
  lock screen, Settings app, and unrelated apps never receive taps/swipes/typing. Forbidden keys
  (`HOME`, `RECENTS`, `POWER`, volume) are rejected by the transport.
- **Pre-action gate**: awake/unlocked + recording active + target foreground + expected screen
  predicates + single visible enabled unobstructed target inside app window + coordinate policy +
  settled layout fingerprints + pre evidence captured. If any check fails, **zero input** is sent;
  the checkpoint is blocked with a blind spot and evidence.
- **System surfaces**: only declared `SystemSurfaceProcedure` packages/markers/allowed controls
  (labeled tap, app key, cancel Back) and `return_expectation` are accepted; mismatch stops input.
- **Interruptions / crashes / lock / disconnect**: never tap foreign surfaces; capture evidence and
  bounded `logcat -d` excerpt when needed; wait bounded for transient head-ups to clear, relaunch
  app safely up to 2 attempts; recovered items continue, unrecoverable items become blocked/failed
  with blind spots; lock/disconnect aborts the run with a valid partial report.
- **Baselines**: `fresh_install` clears app data and launches onboarding; `onboarded` completes
  onboarding via gated real UI steps (`baseline_setup` evidence, not coverage); `fixture_ready`
  additionally sets HTTPS-Only OFF and adds/selects the local fixture custom engine via UI.
- **Cleanup** (`finally`): stops recordings/fixture server, removes own `adb reverse`, deletes pack
  `/sdcard/oops_*` temp files, restores rotation/font/screen-timeout/stay-awake/permissions, clears
  app data to clean baseline (reinstalling APK only if needed), verifies restoration, and writes
  `logs/cleanup.json`. Cleanup failures never delete evidence and become blind spots.

## Bundle Layout and Inspection

```text
artifacts/real-device-runs/<YYYYMMDD-HHMMSS>_<build-label>/
├── REPORT.md                 # 8 required sections in order
├── report.json               # structured equivalents
├── coverage-matrix.csv       # one row per inventory item (fixed columns)
├── manifest.json             # run/device/build/tool/baseline/selection/counts/cleanup metadata
├── ledger.jsonl              # append-only gates, actions, snapshots, checkpoints, outcomes, cleanup
├── evidence/
│   ├── index.json            # atomic EvidenceManifest: artifacts, hashes, offsets, limitations
│   ├── screenshots/<item_id>/{<step>_pre.png,<step>_post.png,checkpoint-<label>.png}
│   ├── layouts/<item_id>/{<step>_pre.json,<step>_post.json,state-<label>.json}
│   ├── videos/<item_id>.mp4  # continuous per-item recording (baseline_<profile>.mp4 for setup)
│   └── states/, logcat/      # state dumps and crash/ANR logcat excerpts
├── fixtures/requests.jsonl   # deterministic fixture request log
└── logs/{preflight.json,runner.log,fixture_server.log,cleanup.json,validation.json}
```

Inspect a run:

```powershell
$run = Get-ChildItem artifacts\real-device-runs | Sort-Object LastWriteTime -Descending | Select-Object -First 1
Get-ChildItem $run.FullName
Get-Content (Join-Path $run.FullName 'REPORT.md') -TotalCount 160
Import-Csv (Join-Path $run.FullName 'coverage-matrix.csv') | Group-Object outcome | Select-Object Name,Count
Get-Content (Join-Path $run.FullName 'logs\validation.json')
```

`REPORT.md` contains: 1 Run Summary, 2 Environment & Build, 3 Coverage Summary, 4 Confirmed
Defects, 5 Other Observations/Non-App Classifications, 6 Blind Spots/Unverified Areas, 7 Cleanup &
Device State, 8 Evidence Index Summary. Confirmed defects require at least one screenshot and one
video reference; duplicate signatures are consolidated with all affected items; zero-defect runs
include the explicit statement `"No confirmed app defects were observed in this run."` Blind spots
cover blocked/partial/not-applicable items, unexecuted/aborted/filtered items, unavailable
hardware/external capabilities, capture limitations (including expected private screenshot
blackouts as documented protection), inventory drift candidates, and unmapped interactive elements.

## Inventory Maintenance & Drift Workflow

- Files live in `tools/real_device_pack/inventory/`: `surface_manifest.json` plus 14 area JSON
  files (`onboarding`, `home_search_address`, `web_navigation`, `downloads`,
  `tabs_private_pill`, `archive`, `settings_root_search`, `settings_privacy_security`,
  `settings_search_connections`, `settings_appearance_addressbar`,
  `settings_sitesettings_tabslinks`, `settings_about_feedback`, `overlays_lifecycle_config`,
  `live_web_smoke`).
- Item IDs are stable (`^[A-Z]{2,}(-[A-Z0-9]+)+-\d{3}$`) and never reused; removed behaviors leave a
  note/tombstone. Steps use typed `ActionType` actions and labels `s<NN>-<slug>`, with at least one
  expectation on every action and bounded timeouts (`1..30000ms`). No arbitrary code in JSON.
- `surface_manifest.json` maps every app destination/settings category/row/control/overlay/gesture
  item to one or more item IDs; every surface needs >=1 item and every item must be mapped. The
  `incidental_selectors` allowlist is intentionally small (logo/chrome/scroll/EditText/back
  chevrons); prefer adding inventory coverage rather than broad allowlist entries.
- Runtime UI coverage audit collects interactive app-package elements from saved layout snapshots
  and compares them against all inventory selectors plus the allowlist. Unmapped controls produce
  run-level `unmapped_interactive_element` blind spots; repeated expectation mismatches produce
  `inventory_drift_candidate` blind spots for post-run triage.
- After an app copy/route change: update inventory selectors/expectations and the same-change
  surface mapping, re-run `inventory validate` and the unit suite, then verify on device with a
  focused `--areas` run before a full run. Never silently rewrite expectations to make a run pass.
- Fixtures (`fixtures/server.py`, `pages/`, `media/`, `README.md`) are localhost-only,
  deterministic, ASCII-safe, and logged to `fixtures/requests.jsonl`. Add typed endpoints/assets
  there if a scenario needs new deterministic web behavior and update tests/contract together.

## Environment Notes

- Windows: subprocess output is decoded UTF-8 with replacement; paths may contain spaces.
- Expected device limitations (locked/secure device, missing camera/microphone/email client/
  alternate form factors/font/locale/network conditions, OS secure surfaces, private screenshot
  blocking) are recorded as blocked/blind spots with evidence, never blind taps or false passes.
- Runtime output is git-ignored under `artifacts/`; evidence bundles are never auto-deleted.


## Spec 042 Latency Scorecard & Floor Explanations

Deterministic fixture routes added for navigation/anchor speed and stability scenarios:
`/long-scroll-anchors`, `/anchor-target`, `/cross-page-link`, `/cacheable`, `/non-page-actions`
(pages under `fixtures/pages/`). Build a per-flow scorecard from sample JSON:

```powershell
python -m tools.real_device_pack latency-scorecard `
  --baseline artifacts/real-device-runs/<w0-run-id>/latency-samples.json `
  --after artifacts/real-device-runs/<exit-run-id>/latency-samples.json `
  --floor-explanations specs/042-browser-speed-stability-fixes/floor_explanations.json `
  --output artifacts/real-device-runs/<exit-run-id>/latency-scorecard.json
```

- The scorecard reports baseline/after median and p90, app-controlled multiplier, wall-clock
  multiplier, external-floor medians, and status (`50x_met`, `10x_met_with_explanation`, `failing`).
- Every flow below 50x requires a valid `FloorExplanationRecord`; every flow below 10x without an
  approved hard-floor proof exits non-zero as `failing`.
- `report.build_report_bundle(..., latency_scorecard=..., floor_explanations=...,
  latency_evidence_links=..., verification_bundle=...)` embeds the scorecard, floor status, and raw
  evidence links into `REPORT.md`, `report.json`, `latency-scorecard.json`, and
  `floor_explanations.json`.
- Device-free validation: `python -m unittest discover -s tools/real_device_pack/tests -t . -v`
  and `python -m tools.real_device_pack inventory validate`.

## Spec 043 Mandate Governance & Scorecard

`043-extreme-perf-optimization` adds a typed governance package under
`tools/real_device_pack/mandate/` and three device-free CLI gates. Raw evidence stays in
`artifacts/real-device-runs/<run-id>/`; governed records live in
`specs/043-extreme-perf-optimization/governance/`.

Run bundle layout extension:

```text
artifacts/real-device-runs/<run-id>/
└── mandate/
    ├── captures.json   # CaptureValidityRecord[] written from passed pre-action gates
    └── samples.json    # MeasurementSample[] + scenarios/captures/baseline_records
```

Every capture validates expected/observed foreground package, expected screen/state predicates,
starting layout fingerprint, and starting evidence refs. Invalid captures
(`wrong_screen`/`out_of_app`/`not_foreground`/`stale_state`/`capture_tooling_error`) require
`invalid_reason` and `superseded_by_capture_id`; a valid rerun backlinks with
`rerun_of_capture_id`, and samples may reference only valid matching captures.

Ledger gate (whole-app scope, 11 journey classes, 9 `042` flows + 4 `040` CEIL ids mapped,
sealed baseline records, planned initial limiting-belief reviews, approval gate):

```powershell
python -m tools.real_device_pack mandate validate-ledger `
  --ledger specs/043-extreme-perf-optimization/governance/opportunity-ledger.json `
  --samples artifacts/real-device-runs/<w0-run-id>/mandate/samples.json `
  --require-approved
```

Capture/sample gate:

```powershell
python -m tools.real_device_pack mandate validate-captures `
  --captures artifacts/real-device-runs/<run-id>/mandate/captures.json `
  --samples artifacts/real-device-runs/<run-id>/mandate/samples.json
```

Matched scorecard + closure gate (recomputes medians/p90s/multipliers from raw samples, requires
clean low-overhead confirmation when after app-controlled < 5 ms / claimed >= 25x, enforces
ClarificationRecord + effective supported LimitingBeliefReview per <50x dimension, and
HardFloorProof + personal project-owner ExceptionApproval per <10x dimension; verifies evidence
paths/hashes; exits non-zero while `valid != true`):

```powershell
python -m tools.real_device_pack mandate scorecard `
  --ledger specs/043-extreme-perf-optimization/governance/opportunity-ledger.json `
  --baseline artifacts/real-device-runs/<w0-run-id>/mandate/samples.json `
  --after artifacts/real-device-runs/<exit-run-id>/mandate/samples.json `
  --clarifications specs/043-extreme-perf-optimization/governance/clarification-records.json `
  --limiting-beliefs specs/043-extreme-perf-optimization/governance/limiting-belief-reviews.json `
  --hard-floor-proofs specs/043-extreme-perf-optimization/governance/hard-floor-proofs.json `
  --exception-approvals specs/043-extreme-perf-optimization/governance/exception-approvals.json `
  --output specs/043-extreme-perf-optimization/governance/scorecard.json `
  --markdown specs/043-extreme-perf-optimization/governance/scorecard.md
```

Profiling capture metadata helpers and skill invocation notes live in
`tools/real_device_pack/mandate/profiling.py` and `tools/real_device_pack/mandate/PROFILING.md`.
Legacy `042` `latency-scorecard` behavior remains unchanged.
