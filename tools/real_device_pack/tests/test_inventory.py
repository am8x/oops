import copy
import json
from pathlib import Path
import shutil
import tempfile
import unittest

from tools.real_device_pack.inventory import (
    DEFAULT_INVENTORY_DIR, InventoryValidationError, load_inventory,
    require_valid_inventory,
)


class InventoryValidationTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="oops_inv_"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        shutil.copytree(DEFAULT_INVENTORY_DIR, self.tmp / "inv")
        self.inv_dir = self.tmp / "inv"
        self.manifest_path = self.inv_dir / "surface_manifest.json"

    def _load(self):
        return load_inventory(self.inv_dir)

    def _patch_file(self, filename, mutator):
        path = self.inv_dir / filename
        data = json.loads(path.read_text(encoding="utf-8"))
        mutator(data)
        path.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")

    def _patch_manifest(self, mutator):
        self._patch_file("surface_manifest.json", mutator)

    def _first_item_file(self):
        for path in sorted(self.inv_dir.glob("*.json")):
            if path.name == "surface_manifest.json":
                continue
            return path.name
        raise AssertionError("no area file")

    def test_default_inventory_is_valid_and_complete(self):
        inv = require_valid_inventory()
        self.assertTrue(inv.valid)
        self.assertGreaterEqual(len(inv.items), 180)
        self.assertIsNotNone(inv.surface_manifest)
        self.assertGreater(len(inv.surface_manifest.surfaces), len(inv.items))
        self.assertEqual(len({item.id for item in inv.items}), len(inv.items))
        mapped = {iid for s in inv.surface_manifest.surfaces for iid in s.expected_item_ids}
        self.assertTrue(set(inv.item_ids()).issubset(mapped))

    def test_require_valid_raises_with_all_errors(self):
        self._patch_file(self._first_item_file(), lambda d: d["items"][0].update({"id": "bad"}))
        with self.assertRaises(InventoryValidationError) as ctx:
            require_valid_inventory(self.inv_dir)
        self.assertTrue(ctx.exception.errors)

    def test_duplicate_item_id(self):
        fname = self._first_item_file()
        def mutate(d):
            d["items"].append(copy.deepcopy(d["items"][0]))
        self._patch_file(fname, mutate)
        inv = self._load()
        self.assertTrue(any("duplicate item ID" in e for e in inv.errors), inv.errors)

    def test_invalid_item_id_and_missing_fields(self):
        fname = self._first_item_file()
        def mutate(d):
            d["items"][0]["id"] = "lowercase-id"
            d["items"][1].pop("title", None)
            d["items"][2].pop("preconditions", None)
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("invalid id", errors)
        self.assertIn("missing required field 'title'", errors)
        self.assertIn("missing required field 'preconditions'", errors)

    def test_unknown_field_and_invalid_enums(self):
        fname = self._first_item_file()
        def mutate(d):
            d["items"][0]["unexpected"] = True
            d["items"][1]["area"] = "not_an_area"
            d["items"][2]["priority"] = "P9"
            d["items"][3]["baseline"] = "unknown_profile"
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("unknown field 'unexpected'", errors)
        self.assertIn("invalid area", errors)
        self.assertIn("invalid priority", errors)
        self.assertIn("invalid baseline", errors)

    def test_invalid_selector_regex_and_unknown_selector_field(self):
        fname = self._first_item_file()
        def mutate(d):
            d["items"][0]["preconditions"][0] = {"kind": "element_visible", "selector": {"text_regex": "[unclosed"}}
            d["items"][1]["steps"][0]["expect_after"] = [{"kind": "element_visible", "selector": {"bad_field": "x"}}]
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("invalid regex", errors)
        self.assertIn("unknown field 'bad_field'", errors)

    def test_timeout_bounds_and_wait_for_requires_timeout(self):
        fname = self._first_item_file()
        def mutate(d):
            item = d["items"][0]
            item["steps"] = [{
                "label": "s01-wait", "action": "wait_for",
                "expect_after": [{"kind": "foreground_app"}],
            }]
            d["items"][1]["steps"].append({
                "label": "s99-slow", "action": "assert",
                "expect_after": [{"kind": "foreground_app"}], "timeout_ms": 60000,
            })
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("wait_for requires timeout_ms", errors)
        self.assertIn("timeout_ms must be", errors)

    def test_invalid_key_and_action_and_missing_action_expectation(self):
        fname = self._first_item_file()
        def mutate(d):
            d["items"][0]["steps"] = [
                {"label": "s01-bad-key", "action": "press_key", "key": "home", "expect_after": [{"kind": "foreground_app"}]},
            ]
            d["items"][1]["steps"] = [
                {"label": "s02-bad-action", "action": "run_script"},
            ]
            d["items"][2]["steps"] = [
                {"label": "s03-tap-no-expect", "action": "tap", "target": {"text": "x"}, "expect_after": []},
            ]
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("invalid key 'home'", errors)
        self.assertIn("invalid action 'run_script'", errors)
        self.assertIn("expect_after", errors)

    def test_coordinate_action_requires_region_and_bounds_contain_point(self):
        fname = self._first_item_file()
        def mutate(d):
            item = d["items"][0]
            item["steps"] = [{
                "label": "s01-tap-point", "action": "tap", "point": [10, 10],
                "expect_after": [{"kind": "foreground_app"}],
            }]
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("requires allow_coordinate_region", errors)

        def mutate_bounds(d):
            item = d["items"][0]
            item["allow_coordinate_region"] = {"reason": "test", "bounds": [500, 500, 600, 600]}
        self._patch_file(fname, mutate_bounds)
        errors = "\n".join(self._load().errors)
        self.assertIn("outside allow_coordinate_region", errors)

    def test_system_surface_requires_procedure_and_valid_allowed_packages(self):
        fname = self._first_item_file()
        def mutate(d):
            item = d["items"][0]
            item["steps"].append({
                "label": "s99-surface", "action": "system_surface_action",
                "expect_after": [{"kind": "foreground_app"}],
            })
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("requires surface_procedure", errors)

        def mutate_bad_proc(d):
            item = d["items"][0]
            item["steps"] = [{
                "label": "s99-surface", "action": "system_surface_action",
                "expect_after": [{"kind": "foreground_app"}],
                "surface_procedure": {
                    "name": "bad", "trigger_step": "s99-surface",
                    "allowed_packages": ["com.android.settings"],
                    "expected_marker": [{"kind": "screen_contains", "texts": ["Allow"]}],
                    "allowed_actions": [{"action": "press_key", "key": "back"}],
                    "return_expectation": [{"kind": "foreground_app"}],
                },
            }]
        self._patch_file(fname, mutate_bad_proc)
        errors = "\n".join(self._load().errors)
        self.assertIn("forbidden package", errors)

    def test_fixture_predicate_requires_requirement_and_known_endpoint(self):
        fname = self._first_item_file()
        def mutate(d):
            d["items"][0]["requirements"] = ["physical_device"]
            d["items"][0]["steps"][0]["expect_after"] = [
                {"kind": "fixture_request_seen", "path_prefix": "/page/"}
            ]
            d["items"][1]["requirements"] = ["physical_device", "fixture_server"]
            d["items"][1]["steps"][0]["expect_after"] = [
                {"kind": "fixture_request_seen", "path_prefix": "/unknown"}
            ]
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("fixture_server requirement", errors)
        self.assertIn("unknown fixture endpoint", errors)

    def test_repeat_requires_count_and_children(self):
        fname = self._first_item_file()
        def mutate(d):
            d["items"][0]["steps"] = [{"label": "s01-repeat", "action": "repeat"}]
            d["items"][1]["steps"] = [{"label": "s01-repeat", "action": "repeat", "repeat_count": 3}]
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("repeat requires repeat_count", errors)
        self.assertIn("repeat requires child steps", errors)

    def test_inventory_version_mismatch_and_bad_json(self):
        fname = self._first_item_file()
        def mutate(d):
            d["inventory_version"] = "9.9.9"
        self._patch_file(fname, mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("inventory_version", errors)
        (self.inv_dir / "archive.json").write_text("{not json", encoding="utf-8")
        errors = "\n".join(self._load().errors)
        self.assertIn("JSON parse error", errors)

    def test_missing_and_unexpected_area_files(self):
        (self.inv_dir / "onboarding.json").unlink()
        (self.inv_dir / "stray.json").write_text("{}", encoding="utf-8")
        errors = "\n".join(self._load().errors)
        self.assertIn("missing required inventory file 'onboarding.json'", errors)
        self.assertIn("unexpected inventory file 'stray.json'", errors)

    def test_surface_manifest_orphans_duplicates_and_cycles(self):
        inv = self._load()
        missing_id = inv.items[0].id
        def orphan(d):
            for surface in d["surfaces"]:
                surface["expected_item_ids"] = [x for x in surface["expected_item_ids"] if x != missing_id]
        self._patch_manifest(orphan)
        errors = "\n".join(self._load().errors)
        self.assertIn(f"orphan inventory item '{missing_id}'", errors)
        self.assertIn("at least one item ID", errors)

    def test_surface_manifest_duplicate_and_cycle(self):
        def mutate(d):
            duplicate = copy.deepcopy(d["surfaces"][0])
            d["surfaces"].append(duplicate)
            d["surfaces"][1]["parent"] = d["surfaces"][2]["surface_id"]
            d["surfaces"][2]["parent"] = d["surfaces"][1]["surface_id"]
        self._patch_manifest(mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("duplicate surface_id", errors)
        self.assertIn("cycle in parent refs", errors)

    def test_surface_manifest_unknown_item_and_empty_mapping(self):
        def mutate(d):
            d["surfaces"][0]["expected_item_ids"] = ["NOPE-001"]
            d["surfaces"][1]["expected_item_ids"] = []
        self._patch_manifest(mutate)
        errors = "\n".join(self._load().errors)
        self.assertIn("does not exist", errors)
        self.assertIn("at least one item ID", errors)


if __name__ == "__main__":
    unittest.main()
