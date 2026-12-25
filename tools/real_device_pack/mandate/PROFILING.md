# Profiling Capture Helpers (043)

`tools/real_device_pack/mandate/profiling.py` provides metadata/capture-validity helpers for
fresh `043` platform profiling captures. Every profile capture must record, **immediately before
starting the trace/profile**:

1. expected + observed foreground package (`foreground_app` predicate),
2. expected screen markers and observed markers (screen/state predicate, e.g. `screen_contains`),
3. a settled starting-layout fingerprint (`layout_fingerprint()` / SHA-256 of the raw layout JSON),
4. starting screenshot/layout evidence references (`EvidenceReference`), and
5. a valid `CaptureValidityRecord` (`record_profile_capture(...)`), rejected without a file write
   when foreground or markers do not match (re-run on the exact screen/state).

## Skill invocation notes

- **Android platform profiling (`android-profiler` skill)**: capture fresh Perfetto system traces
  with `trace_processor` PerfettoSQL queries for CPU/thread slices, binder waits, frame production
  and app-vs-external phase boundaries. Validate capture start with `record_profile_capture(...)`
  (`tool="perfetto"` / `"cpu_profile"`), then emit `EvidenceReference(kind="trace", ...)` for each
  trace/config artifact before running the next capture. Heap/alloc profiles use
  `heapprofd`/heap dumps (`tool="heapprofd"`, `kind="profile"`).
- **Device/UI state (`android-cli` skill)**: use `android layout --flat --full` / screenshots and
  `dumpsys` state to obtain observed foreground package, observed screen markers, and starting
  layout fingerprint before calling `record_profile_capture(...)`. Never assume screen state from
  script ordering.
- **Compose recomposition/skip/self-time (`jetpack-compose-performance` skill)**: validate the
  exact screen/state with the same helpers before each recomposition/skip trace; link per-session
  trace/profile evidence and record clean low-overhead confirmation cohorts where required
  (traced after app-controlled < 5 ms, claimed multiplier >= 25x, or scenario flagged).

## Capture validity rules

- Invalid captures (`wrong_screen`, `out_of_app`, `not_foreground`, `stale_state`,
  `capture_tooling_error`) are recorded with `invalid_reason` and `superseded_by_capture_id`
  pointing to the valid rerun; the rerun backlinks with `rerun_of_capture_id`. Invalid captures are
  never averaged into results and any sample referencing one is rejected by
  `python -m tools.real_device_pack mandate validate-captures` and `mandate scorecard`.
- Profile artifacts are linked via `EvidenceReference` (`run_id`, repo-/bundle-relative `path`,
  lowercase `sha256`, `kind`, `description`) and hash-verified when the scorecard closes.

## Example helper usage

```python
from tools.real_device_pack.mandate.capture import CaptureValidityRecorder
from tools.real_device_pack.mandate.profiling import record_profile_capture

recorder = CaptureValidityRecorder(bundle_root, run_id, phase="baseline")
record_profile_capture(
    recorder,
    scenario_id="SCN-001",
    opportunity_id="OPP-001",
    tool="perfetto",
    phase="baseline",
    expected_foreground_package="com.common.oops.debug",
    observed_foreground_package=observed_package,
    expected_screen_markers=["Search or enter an address"],
    observed_screen_markers=observed_markers,
    start_screen_predicate=[
        {"kind": "foreground_app", "package": "com.common.oops.debug"},
        {"kind": "screen_contains", "texts": ["Search or enter an address"]},
    ],
    layout_snapshot=raw_layout_json,
    evidence_refs=[starting_screenshot_ref, starting_layout_ref],
)
recorder.flush()  # writes <bundle>/mandate/captures.json + samples.json
```
