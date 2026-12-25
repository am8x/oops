import hashlib
from pathlib import Path
import tempfile
import unittest

from tools.real_device_pack.latency import (
    LatencySample, FloorExplanationRecord, ReferenceParityFinding,
    WorkloadScenario, TimingCheckpoint, VerificationEvidenceBundle,
    build_latency_scorecard, sha256_file,
)


def _ref(path="evidence/trace.perfetto", digest=None):
    if digest is None:
        digest = "a" * 64
    return {"path": path, "sha256": digest}


def _sample(sample_id="s1", scenario_id="first_search", app_total=2_000_000, floor_total=8_000_000,
            wall=None, total=None, refs=None, **overrides):
    app = {k: 0 for k in (
        "input_handling", "resolution", "commit_dispatch", "session_prep",
        "state_emission", "ui_feedback",
    )}
    app["input_handling"] = app_total
    floor = {k: 0 for k in (
        "network_dns_tls", "server_response", "content_process_startup", "render_compositing",
    )}
    floor["server_response"] = floor_total
    if wall is None:
        wall = app_total + floor_total
    checkpoints = [
        {"name": "input_acknowledged", "timestamp_ns": 1_000, "source": "ui_state", "thread": "main"},
        {"name": "input_acknowledged", "timestamp_ns": 1_000, "source": "ui_state", "thread": "main"},
        {"name": "load_complete", "timestamp_ns": 1_000 + wall, "source": "perfetto_trace", "thread": "main"},
    ]
    data = dict(
        sample_id=sample_id, scenario_id=scenario_id, build_id="build-after", run_index=0,
        device_serial="0005534CU001577", traced=True, app_controlled_ns=app,
        external_floor_ns=floor, checkpoints=checkpoints, dropped_frames=0,
        app_frame_work_ms=1.2, note="", total_wall_clock_ns=total,
        evidence_refs=refs if refs is not None else [_ref()], run_id="run-1",
    )
    data.update(overrides)
    return LatencySample(**data)


class LatencySampleValidationTests(unittest.TestCase):
    def test_valid_sample_and_residual_accounting(self):
        sample = _sample(unattributed_ns=0)
        self.assertEqual(sample.validate(), [])
        self.assertEqual(sample.app_controlled_total_ns, 2_000_000)
        self.assertEqual(sample.external_floor_total_ns, 8_000_000)
        self.assertEqual(sample.effective_unattributed_ns(), 0)

    def test_component_sum_tolerance_and_excessive_sum_rejected(self):
        ok = _sample(wall=10_500_000, unattributed_ns=500_000)
        self.assertEqual(ok.validate(), [])
        too_big = _sample(wall=5_000_000)
        errors = too_big.validate()
        self.assertTrue(any("exceeds total wall-clock tolerance" in e for e in errors), errors)

    def test_unattributed_residual_explicit_must_match_total(self):
        sample = _sample(unattributed_ns=5_000_000)
        errors = sample.validate()
        self.assertTrue(any("components + unattributed must equal total" in e for e in errors), errors)

    def test_evidence_refs_and_hash_validation(self):
        sample = _sample(refs=[])
        self.assertTrue(any("evidence reference" in e for e in sample.validate()))
        bad = _sample(refs=[{"path": "x", "sha256": "not-a-hash"}])
        self.assertTrue(any("sha256" in e for e in bad.validate()))
        good_hash = "b" * 64
        self.assertEqual(_sample(refs=[_ref(digest=good_hash)]).validate(), [])

    def test_evidence_link_hashing_helper(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "trace.bin"
            path.write_bytes(b"latency evidence")
            expected = hashlib.sha256(b"latency evidence").hexdigest()
            self.assertEqual(sha256_file(path), expected)

    def test_checkpoint_names_sources_and_order_validation(self):
        sample = _sample()
        sample.checkpoints = [
            {"name": "bad_checkpoint", "timestamp_ns": 5, "source": "ui_state", "thread": "main"},
            {"name": "load_complete", "timestamp_ns": 1, "source": "unknown", "thread": "main"},
        ]
        errors = sample.validate()
        self.assertTrue(any("invalid checkpoint" in e for e in errors), errors)
        self.assertTrue(any("invalid source" in e for e in errors), errors)
        self.assertTrue(any("timestamps must be non-decreasing" in e for e in errors), errors)

    def test_missing_component_and_unknown_component_rejected(self):
        sample = _sample()
        del sample.app_controlled_ns["ui_feedback"]
        sample.external_floor_ns["mystery"] = 5
        errors = sample.validate()
        self.assertTrue(any("missing component 'ui_feedback'" in e for e in errors))
        self.assertTrue(any("unknown component 'mystery'" in e for e in errors))


def _floor_record(multiplier=12.0, target_status="10x_met_with_explanation", approval="pending",
                  hard_ref=None, discrepancy=None):
    baseline = 120_000_000
    after = int(baseline / multiplier) if multiplier > 0 else baseline
    return FloorExplanationRecord(
        scenario_id="first_search",
        flow_class="empty_start_first_search",
        baseline_median_app_controlled_ns=baseline,
        after_median_app_controlled_ns=after,
        total_wall_clock_multiplier=1.4,
        target_status=target_status,
        external_floor_breakdown=[
            {"component": "server_response", "measured_ns": 5_000_000, "evidence_ref": "traces/load.perfetto"},
        ],
        reference_browser_behavior_evidence=["fenix FenixApplication warmUp() measured baseline"],
        rejected_alternatives=[{"option": "spawn warmup service", "reason": "adds process startup risk"}],
        remaining_app_owned_work=[],
        hard_floor_proof_ref=hard_ref,
        approval_status=approval,
        author="qa", date="2026-12-24",
    )


class FloorExplanationValidationTests(unittest.TestCase):
    def test_floor_record_required_below_50x_and_valid_at_12x(self):
        record = _floor_record(multiplier=12.0)
        self.assertEqual(record.validate(), [])
        self.assertAlmostEqual(record.app_multiplier, 12.0, places=3)

    def test_50x_met_requires_multiplier_and_nonempty_measured_floor(self):
        record = _floor_record(multiplier=60.0, target_status="50x_met")
        self.assertEqual(record.validate(), [])
        bad = _floor_record(multiplier=20.0, target_status="50x_met")
        self.assertTrue(any("50x_met requires" in e for e in bad.validate()))
        no_floor = _floor_record(multiplier=60.0, target_status="50x_met")
        no_floor.external_floor_breakdown = []
        self.assertTrue(any("external_floor_breakdown" in e for e in no_floor.validate()))

    def test_below_10x_fails_without_approved_hard_floor_proof(self):
        record = _floor_record(multiplier=4.0, target_status="10x_met_with_explanation")
        errors = record.validate()
        self.assertTrue(any("below 10x must be 'failing'" in e for e in errors), errors)
        self.assertTrue(any("requires an approved hard_floor_proof_ref" in e for e in errors), errors)

        pending = _floor_record(multiplier=4.0, target_status="failing", approval="pending", hard_ref="proof.pdf")
        self.assertTrue(any("approved hard_floor_proof_ref" in e for e in pending.validate()))

        approved = _floor_record(multiplier=4.0, target_status="failing", approval="approved", hard_ref="proof.pdf")
        self.assertEqual(approved.validate(), [])

        failing_explicit = _floor_record(multiplier=4.0, target_status="failing", approval="pending")
        self.assertTrue(any("below 10x requires an approved hard_floor_proof_ref" in e for e in failing_explicit.validate()))

    def test_floor_record_requires_evidence_rationale_and_iso_date(self):
        record = _floor_record()
        record.reference_browser_behavior_evidence = []
        record.rejected_alternatives = []
        record.external_floor_breakdown = [{"component": "server_response"}]
        record.date = "24/12/2026"
        errors = record.validate()
        self.assertTrue(any("reference_browser_behavior_evidence" in e for e in errors))
        self.assertTrue(any("rejected_alternatives" in e for e in errors))
        self.assertTrue(any("measured_ns" in e for e in errors))
        self.assertTrue(any("evidence_ref" in e for e in errors))
        self.assertTrue(any("ISO date" in e for e in errors))


class ReferenceParityFindingTests(unittest.TestCase):
    def _finding(self):
        return ReferenceParityFinding(
            id="RP-001", area="engine_warm_up",
            reference_file_and_symbol="FenixApplication.setupInMainProcessOnly",
            observed_reference_behavior="warmUp early in main process",
            oops_file_and_symbol="OopsApplication.initializeMainProcess",
            observed_oops_behavior="warmUp deferred behind restore",
            classification="parity_gap", action="implemented",
            rationale="Align first-use latency with reference.",
            linked_tasks_and_evidence=["T023", "artifacts/real-device-runs/w1/REPORT.md"],
        )

    def test_parity_finding_enum_and_required_fields_validation(self):
        self.assertEqual(self._finding().validate(), [])
        bad = self._finding()
        bad.classification = "unknown"
        bad.action = "later"
        bad.rationale = ""
        errors = bad.validate()
        self.assertTrue(any("classification" in e for e in errors))
        self.assertTrue(any("action" in e for e in errors))
        self.assertTrue(any("rationale" in e for e in errors))


class ScorecardTests(unittest.TestCase):
    def test_scorecard_separates_app_and_floor_and_requires_explanations(self):
        base = [_sample("b1", "first_search", app_total=100_000_000, floor_total=9_000_000)]
        after = [_sample("a1", "first_search", app_total=2_000_000, floor_total=9_000_000)]
        card = build_latency_scorecard(base, after, floor_explanations=[_floor_record(multiplier=50.0, target_status="50x_met")])
        row = card["flows"][0]
        self.assertAlmostEqual(row["app_controlled_multiplier"], 50.0, places=2)
        self.assertAlmostEqual(row["total_wall_clock_multiplier"], 109 / 11, places=2)
        self.assertEqual(row["status"], "50x_met")
        self.assertTrue(card["valid"], card["validation_errors"])

    def test_scorecard_below_50_without_record_fails_and_with_record_passes(self):
        base = [_sample("b1", "flow_a", app_total=120_000_000, floor_total=9_000_000)]
        after = [_sample("a1", "flow_a", app_total=10_000_000, floor_total=9_000_000)]
        missing = build_latency_scorecard(base, after)
        self.assertEqual(missing["flows"][0]["status"], "failing")
        self.assertTrue(missing["validation_errors"])
        record = _floor_record(multiplier=12.0)
        record.scenario_id = "flow_a"
        record.flow_class = "empty_start_first_search"
        ok = build_latency_scorecard(base, after, floor_explanations=[record])
        self.assertEqual(ok["flows"][0]["status"], "10x_met_with_explanation")
        self.assertTrue(ok["valid"], ok["validation_errors"])

    def test_scorecard_median_p90_and_evidence_links(self):
        base = [
            _sample("b1", "flow_a", app_total=90_000_000),
            _sample("b2", "flow_a", app_total=100_000_000),
            _sample("b3", "flow_a", app_total=110_000_000),
        ]
        after = [_sample("a1", "flow_a", app_total=1_000_000)]
        card = build_latency_scorecard(base, after)
        row = card["flows"][0]
        self.assertEqual(row["baseline"]["median_app_controlled_ns"], 100_000_000)
        self.assertEqual(row["baseline"]["p90_app_controlled_ns"], 110_000_000)
        self.assertEqual(row["after"]["median_app_controlled_ns"], 1_000_000)
        self.assertEqual(row["floor_explanation_required"], False)

    def test_workload_scenario_and_bundle_validation(self):
        scenario = WorkloadScenario(
            id="first_search", name="Empty start first search",
            flow_class="empty_start_first_search", mode="normal",
            start_state="empty", trigger="SearchCommit",
            fixture_endpoint="/search", repetitions=10,
            device_serial="0005534CU001577", build_id="build-1", traced=True,
        )
        self.assertEqual(scenario.validate(), [])
        bad = WorkloadScenario(
            id="", name="", flow_class="nope", mode="secret",
            start_state="unknown", trigger="NotATrigger",
            fixture_endpoint="search", repetitions=0,
            device_serial="", build_id="",
        )
        self.assertGreaterEqual(len(bad.validate()), 6)
        bundle = VerificationEvidenceBundle(
            run_id="w0", timestamp="2026-12-24T10:00:00+05:30",
            build_id="build-0", version="1.0.0",
            device_metadata={"model": "Nothing A142"},
            fixture_version="1.0.1", scenarios=[scenario],
            floor_explanations=[_floor_record()],
            guardrail_results="passed",
            private_isolation_result="passed",
            motion_review_result="passed",
        )
        self.assertEqual(bundle.validate(), [])
        bundle.guardrail_results = "maybe"
        self.assertTrue(any("guardrail_results" in e for e in bundle.validate()))



    def test_cli_latency_scorecard_emits_valid_and_failing_exit_codes(self):
        import contextlib
        import io
        import json
        from tools.real_device_pack.cli import main

        with tempfile.TemporaryDirectory() as tmp:
            base = _sample("b1", "flow_a", app_total=120_000_000, floor_total=9_000_000)
            after = _sample("a1", "flow_a", app_total=10_000_000, floor_total=9_000_000)
            base_path = Path(tmp) / "base.json"
            after_path = Path(tmp) / "after.json"
            out_path = Path(tmp) / "scorecard.json"
            base_path.write_text(json.dumps([base.to_dict()]), encoding="utf-8")
            after_path.write_text(json.dumps([after.to_dict()]), encoding="utf-8")
            buffer = io.StringIO()
            with contextlib.redirect_stdout(buffer):
                code_missing = main([
                    "latency-scorecard", "--baseline", str(base_path), "--after", str(after_path),
                    "--output", str(out_path),
                ])
            self.assertEqual(code_missing, 1)
            self.assertFalse(json.loads(out_path.read_text(encoding="utf-8"))["valid"])

            floor_path = Path(tmp) / "floor.json"
            floor = _floor_record(multiplier=12.0)
            floor.scenario_id = "flow_a"
            floor.flow_class = "empty_start_first_search"
            floor_path.write_text(json.dumps([floor.to_dict()]), encoding="utf-8")
            buffer = io.StringIO()
            with contextlib.redirect_stdout(buffer):
                code_ok = main([
                    "latency-scorecard", "--baseline", str(base_path), "--after", str(after_path),
                    "--floor-explanations", str(floor_path), "--output", str(out_path),
                ])
            self.assertEqual(code_ok, 0)
            payload = json.loads(out_path.read_text(encoding="utf-8"))
            self.assertTrue(payload["valid"])
            self.assertEqual(payload["flows"][0]["status"], "10x_met_with_explanation")


if __name__ == "__main__":
    unittest.main()
