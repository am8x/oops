import tempfile
from pathlib import Path
import unittest

from tools.real_device_pack.mandate.baseline import (
    BaselineRecord,
    aggregate_samples,
    canonical_median_int,
    canonical_p90_int,
    validate_baseline_record,
)
from tools.real_device_pack.mandate.models import (
    CaptureValidityRecord,
    CostUnit,
    EnvironmentFingerprint,
    EvidenceReference,
    MeasurementSample,
    MeasurementScenario,
    WorkloadSignature,
    environment_mismatch_errors,
    verify_evidence_refs,
    workload_mismatch_errors,
)
from tools.real_device_pack.tests.mandate_helpers import (
    make_baseline_record,
    make_capture,
    make_cohort,
    make_environment,
    make_scenario,
    make_workload,
    write_evidence,
)


class SharedModelValidationTests(unittest.TestCase):
    def test_environment_requires_primary_device_and_valid_enums(self):
        env = EnvironmentFingerprint.from_dict(make_environment())
        self.assertEqual(env.validate(), [])
        secondary = EnvironmentFingerprint.from_dict(make_environment(device_serial="OTHER123"))
        self.assertTrue(any("primary device" in e for e in secondary.validate()))
        bad = EnvironmentFingerprint.from_dict(make_environment(
            sdk_int=0, refresh_hz=0, resolution="bad", network_mode="offline",
            build_variant="canary", compilation_mode="aot", instrumentation="unknown"))
        errors = bad.validate()
        for token in ("sdk_int", "refresh_hz", "resolution", "network_mode",
                      "build_variant", "compilation_mode", "instrumentation"):
            self.assertTrue(any(token in e for e in errors), (token, errors))

    def test_environment_and_workload_matching(self):
        base = EnvironmentFingerprint.from_dict(make_environment())
        after = EnvironmentFingerprint.from_dict(make_environment(build_variant="debug"))
        self.assertTrue(environment_mismatch_errors(base, after, "ctx"))
        same_except_instrumentation = EnvironmentFingerprint.from_dict(
            make_environment(instrumentation="clean"))
        self.assertTrue(environment_mismatch_errors(base, same_except_instrumentation, "ctx"))
        self.assertEqual(
            environment_mismatch_errors(base, same_except_instrumentation, "ctx",
                                        allow_instrumentation_diff=True), [])
        wl_base = WorkloadSignature.from_dict(make_workload())
        wl_after = WorkloadSignature.from_dict(make_workload(seed_dataset={"tabs": 50, "history": 10}))
        self.assertTrue(workload_mismatch_errors(wl_base, wl_after, "ctx"))
        bad_wl = WorkloadSignature.from_dict(make_workload(
            start_state="nope", repetitions=0, seed_dataset={"tabs": -1}, fixture_routes=[""]))
        errors = bad_wl.validate()
        for token in ("start_state", "repetitions", "seed_dataset.tabs", "fixture_routes"):
            self.assertTrue(any(token in e for e in errors), (token, errors))

    def test_evidence_reference_shape_and_hash_verification(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            ref = write_evidence(root, "evidence/a.bin", b"hello", run_id="RUN-1")
            self.assertEqual(verify_evidence_refs([ref], [root]), [])
            bad_hash = dict(ref)
            bad_hash["sha256"] = "0" * 64
            errors = verify_evidence_refs([bad_hash], [root])
            self.assertTrue(any("sha256 mismatch" in e for e in errors), errors)
            missing = dict(ref)
            missing["path"] = "evidence/missing.bin"
            self.assertTrue(any("not found" in e for e in verify_evidence_refs([missing], [root])))
            traversal = dict(ref)
            traversal["path"] = "../outside.bin"
            self.assertTrue(any("traversal" in e for e in verify_evidence_refs([traversal], [root])))
            bad_kind = dict(ref)
            bad_kind["kind"] = "unknown"
            self.assertTrue(any("kind" in e for e in verify_evidence_refs([bad_kind], [root])))
            self.assertTrue(any("at least one" in e for e in verify_evidence_refs([], [root])))

    def test_evidence_refs_prefer_run_scoped_path_over_colliding_bundle_roots(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            repo = root / "repo"
            run_dir = repo / "artifacts" / "real-device-runs" / "RUN-A"
            ref = write_evidence(run_dir, "evidence/x.bin", b"correct", run_id="RUN-A")
            other_bundle = root / "other-bundle"
            (other_bundle / "evidence").mkdir(parents=True)
            (other_bundle / "evidence" / "x.bin").write_bytes(b"colliding-other-run")
            self.assertEqual(verify_evidence_refs([ref], [repo, other_bundle]), [])

    def test_scenario_validation_rules(self):
        data = make_scenario("OPP-001", "SCN-001")
        self.assertEqual(MeasurementScenario.from_dict(data).validate(), [])
        bad = make_scenario(
            "OPP-001", "scn-1", min_valid_samples=5,
            app_controlled_components=["a", "a"],
            external_floor_components=["a"],
            component_tolerance_ratio=0.5,
            start_screen_predicate=[{"kind": "foreground_app"}],
            attribution_method="guess",
            metric_unit="parsecs",
        )
        errors = MeasurementScenario.from_dict(bad).validate()
        for token in ("min_valid_samples", "duplicate", "overlap", "component_tolerance_ratio",
                      "expected screen/state marker", "attribution_method", "metric_unit"):
            self.assertTrue(any(token in e for e in errors), (token, errors))

    def test_sample_breakdown_reconciliation_tag_and_unit_rules(self):
        scenario = make_scenario("OPP-001", "SCN-001")
        scenario_obj = MeasurementScenario.from_dict(scenario)
        samples, _ = make_cohort(scenario_obj, run_id="RUN-1", phase="baseline",
                                 prefix="BASE", app_values=[100], floor_values=[10])
        sample = MeasurementSample.from_dict(samples[0])
        self.assertEqual(sample.validate(scenario=scenario_obj), [])

        bad_sum = MeasurementSample.from_dict(samples[0])
        bad_sum.app_controlled = 999
        errors = bad_sum.validate(scenario=scenario_obj)
        self.assertTrue(any("declared total" in e for e in errors), errors)

        bad_reconcile = MeasurementSample.from_dict(samples[0])
        bad_reconcile.end_to_end = 200
        bad_reconcile.unattributed = 0
        errors = bad_reconcile.validate(scenario=scenario_obj)
        self.assertTrue(any("does not reconcile" in e for e in errors), errors)

        bad_keys = MeasurementSample.from_dict(samples[0])
        bad_keys.app_controlled_breakdown = {"wrong": 100}
        errors = bad_keys.validate(scenario=scenario_obj)
        self.assertTrue(any("missing components" in e for e in errors), errors)

        bad_tag = MeasurementSample.from_dict(samples[0])
        bad_tag.tag = "low_overhead_confirmation"
        errors = bad_tag.validate(scenario=scenario_obj)
        self.assertTrue(any("clean instrumentation" in e for e in errors), errors)
        self.assertTrue(any("low_overhead_confirmation phase" in e for e in errors), errors)

        bad_unit = MeasurementSample.from_dict(samples[0])
        bad_unit.metric_unit = "bytes"
        errors = bad_unit.validate(scenario=scenario_obj)
        self.assertTrue(any("metric_unit" in e for e in errors), errors)

    def test_aggregates_and_median_rounding(self):
        self.assertEqual(canonical_median_int([1, 2]), 2)  # 1.5 rounds half away from zero
        self.assertEqual(canonical_median_int([2, 3]), 3)
        self.assertEqual(canonical_p90_int(list(range(10))), 8)
        scenario = make_scenario("OPP-001", "SCN-001")
        samples, _ = make_cohort(MeasurementScenario.from_dict(scenario), run_id="RUN-1",
                                 phase="baseline", prefix="AGG",
                                 app_values=[10, 20, 30, 40, 50], floor_values=[1],
                                 count=5)
        agg = aggregate_samples([MeasurementSample.from_dict(s) for s in samples])
        self.assertEqual(agg["count"], 5)
        self.assertEqual(agg["median_app_controlled"], 30)
        self.assertEqual(agg["p90_app_controlled"], 50)
        self.assertEqual(agg["median_end_to_end"], 31)

    def test_baseline_record_matches_raw_samples_and_captures(self):
        scenario = make_scenario("OPP-001", "SCN-001")
        scenario_obj = MeasurementScenario.from_dict(scenario)
        samples, captures = make_cohort(scenario_obj, run_id="RUN-1", phase="baseline",
                                        prefix="BASE", app_values=[1000], floor_values=[10])
        record_data = make_baseline_record(scenario, samples, record_id="BAS-001", run_id="RUN-1",
                                           evidence_refs=[samples[0]["evidence_refs"][0]])
        record = BaselineRecord.from_dict(record_data)
        self.assertEqual(record.validate(), [])
        sample_map = {s["sample_id"]: MeasurementSample.from_dict(s) for s in samples}
        capture_map = {c["capture_id"]: CaptureValidityRecord.from_dict(c) for c in captures}
        self.assertEqual(validate_baseline_record(
            record, sample_map, capture_map, {scenario_obj.id: scenario_obj}), [])

        stale = BaselineRecord.from_dict(record_data)
        stale.median_app_controlled = 123
        stale.controlled_share = 123 / 1010
        errors = validate_baseline_record(stale, sample_map, capture_map, {scenario_obj.id: scenario_obj})
        self.assertTrue(any("recomputed" in e for e in errors), errors)

        too_few = BaselineRecord.from_dict(record_data)
        too_few.valid_sample_count = 9
        self.assertTrue(any(">= 10" in e for e in too_few.validate()))

        bad_capture = BaselineRecord.from_dict(record_data)
        bad_capture.capture_ids = ["CAP-OTHER"]
        errors = validate_baseline_record(bad_capture, sample_map, capture_map, {scenario_obj.id: scenario_obj})
        self.assertTrue(any("capture_ids" in e for e in errors), errors)

        negligible = BaselineRecord.from_dict(record_data)
        negligible.median_end_to_end = 0
        negligible.baseline_resolution = "measured"
        self.assertTrue(any("negligible_below_resolution" in e for e in negligible.validate()))


if __name__ == "__main__":
    unittest.main()
