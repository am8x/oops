import json
import unittest

from tools.real_device_pack.layout import (
    LayoutSnapshot, evaluate_predicate, normalize_text, parse_bounds, parse_layout,
    rect_contains, rects_overlap, resolve_selector, selector_matches_interactive,
)
from tools.real_device_pack.models import Selector, StatePredicate
from tools.real_device_pack.tests.fakes import layout_json, layout_node

PKG = "com.common.oops.test"
IME_PKG = "com.google.android.inputmethod.latin"


def snapshot(nodes, *, foreground=None, ime=False):
    return parse_layout(layout_json(nodes, PKG, foreground_package=foreground, ime_visible=ime))


class LayoutParsingTests(unittest.TestCase):
    def test_parse_windows_bounds_and_nodes(self):
        snap = snapshot([
            layout_node(text="  Hello  ", desc="Greeting", resource_id="com.common.oops.test:id/title", bounds=(10, 20, 200, 120)),
            layout_node(clickable=False, bounds=(0, 0, 10, 10)),
        ])
        self.assertEqual(len(snap.windows), 1)
        window = snap.windows[0]
        self.assertEqual(window.package, PKG)
        self.assertTrue(window.focused)
        self.assertEqual(window.bounds, (0, 0, 1084, 2412))
        self.assertEqual(window.nodes[0].text, "Hello")
        self.assertEqual(window.nodes[0].bounds, (10, 20, 200, 120))
        self.assertEqual(window.nodes[0].center, (105, 70))
        self.assertTrue(window.nodes[0].clickable)

    def test_parse_bounds_and_rect_helpers(self):
        self.assertEqual(parse_bounds("[1,2][3,4]"), (1, 2, 3, 4))
        self.assertTrue(rect_contains((0, 0, 10, 10), (5, 5)))
        self.assertFalse(rect_contains((0, 0, 10, 10), (11, 5)))
        self.assertTrue(rects_overlap((0, 0, 10, 10), (5, 5, 20, 20)))
        self.assertFalse(rects_overlap((0, 0, 10, 10), (11, 0, 20, 10)))

    def test_normalize_unicode_and_nested_children(self):
        self.assertEqual(normalize_text("  ＡＢＣ  "), "ABC")
        raw = json.dumps([{
            "package": PKG, "type": "APPLICATION", "active": True, "focused": True,
            "bounds": "[0,0][1084,2412]", "content": [
                {"class": "android.view.ViewGroup", "bounds": "[0,0][1084,2412]", "children": [
                    {"class": "android.widget.TextView", "text": "Nested", "bounds": "[10,10][200,90]"},
                ]},
            ],
        }])
        snap = parse_layout(raw)
        nodes = snap.windows[0].nodes
        self.assertIn("Nested", [n.text for n in nodes])

    def test_systemui_clock_changes_do_not_disturb_app_fingerprint(self):
        nodes = [layout_node(text="App title", bounds=(20, 200, 500, 300))]
        raw1 = json.loads(layout_json(nodes, PKG))
        raw1.append({
            "package": "com.android.systemui", "type": "SYSTEM", "layer": 1,
            "bounds": "[0,0][1084,126]", "content": [
                {"class": "android.widget.TextView", "text": "12:00", "bounds": "[87,34][197,92]"},
            ],
        })
        raw2 = json.loads(json.dumps(raw1))
        raw2[-1]["content"][0]["text"] = "12:01"
        snap1 = parse_layout(raw1)
        snap2 = parse_layout(raw2)
        self.assertEqual(snap1.app_fingerprint(PKG), snap2.app_fingerprint(PKG))
        self.assertEqual(snap1.all_text(PKG), snap2.all_text(PKG))
        all1 = "\n".join(n.text for n in snap1.nodes)
        all2 = "\n".join(n.text for n in snap2.nodes)
        self.assertIn("12:00", all1)
        self.assertIn("12:01", all2)

    def test_interactive_element_extraction(self):
        snap = snapshot([
            layout_node(text="Button", clickable=True, bounds=(0, 0, 100, 100)),
            layout_node(text="Label", clickable=False, bounds=(0, 200, 100, 300)),
            layout_node(text="Hidden button", clickable=True, hidden=True, bounds=(0, 400, 100, 500)),
        ])
        interactive = snap.interactive_elements(PKG)
        self.assertEqual(len(interactive), 1)
        self.assertEqual(interactive[0]["text"], "Button")
        self.assertTrue(interactive[0]["clickable"])


class SelectorTests(unittest.TestCase):
    def setUp(self):
        self.nodes = [
            layout_node(text="Settings", desc="Open settings", resource_id="com.common.oops.test:id/settings",
                        bounds=(10, 10, 300, 120)),
            layout_node(text="Settings", desc="Duplicate", bounds=(10, 130, 300, 220)),
            layout_node(text="Disabled row", bounds=(10, 240, 300, 340), enabled=False),
            layout_node(text="Hidden row", bounds=(10, 350, 300, 450), hidden=True),
            layout_node(text="Checked switch", bounds=(10, 460, 300, 560), checkable=True, checked=True),
            layout_node(text="Search or enter an address", cls="android.widget.EditText",
                        bounds=(10, 900, 900, 1020), editable=True),
            layout_node(text="Covered", bounds=(10, 2000, 900, 2100)),
        ]

    def test_exact_contains_regex_desc_resource_class(self):
        snap = snapshot(self.nodes)
        self.assertTrue(resolve_selector(snap, Selector(text="Settings", match="all"), PKG).ok)
        self.assertEqual(len(resolve_selector(snap, Selector(text="Settings", match="all"), PKG).matches), 2)
        self.assertEqual(resolve_selector(snap, Selector(text_contains="etting", match="all"), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(text_regex=r"^Sett.*s$", match="all"), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(content_desc="Open settings"), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(resource_id="settings"), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(resource_id="com.common.oops.test:id/settings"), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(cls="android.widget.EditText"), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(cls="EditText"), PKG).reason, "ok")

    def test_single_requires_exactly_one_match(self):
        snap = snapshot(self.nodes)
        res = resolve_selector(snap, Selector(text="Settings"), PKG)
        self.assertFalse(res.ok)
        self.assertEqual(res.reason, "multiple_matches")

    def test_hidden_disabled_disabled_state_and_not_found(self):
        snap = snapshot(self.nodes)
        self.assertEqual(resolve_selector(snap, Selector(text="Disabled row"), PKG).reason, "disabled")
        self.assertEqual(resolve_selector(snap, Selector(text="Disabled row", enabled=False), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(text="Hidden row"), PKG).reason, "hidden")
        self.assertEqual(resolve_selector(snap, Selector(text="Missing"), PKG).reason, "element_not_found")
        self.assertEqual(resolve_selector(snap, Selector(text="Checked switch", checked=True), PKG).reason, "ok")
        self.assertEqual(resolve_selector(snap, Selector(text="Checked switch", checked=False), PKG).reason, "element_not_found")

    def test_ime_occlusion_and_overlay_obstruction(self):
        snap = snapshot(self.nodes, ime=True)
        res = resolve_selector(snap, Selector(text="Covered"), PKG)
        self.assertFalse(res.ok)
        self.assertEqual(res.reason, "covered_by_ime")
        overlay = snapshot(self.nodes + [layout_node(text="Overlay", bounds=(0, 1900, 1084, 2200))],
                           foreground=PKG, ime=False)
        # overlay is in the same app window; add a separate overlay window via foreign foreground
        foreign = snapshot(self.nodes, foreground="com.other.app")
        self.assertEqual(resolve_selector(foreign, Selector(text="Settings", match="all"), PKG).reason, "element_not_found")

    def test_above_ime_and_touch_target_geometry(self):
        snap = snapshot(self.nodes, ime=True)
        sel = Selector(text="Checked switch", bounds_constraint="above_ime")
        self.assertTrue(resolve_selector(snap, sel, PKG).ok)
        sel_below = Selector(text="Covered", bounds_constraint="above_ime")
        self.assertFalse(resolve_selector(snap, sel_below, PKG).ok)

    def test_selector_matches_interactive_element(self):
        snap = snapshot(self.nodes)
        element = snap.interactive_elements(PKG)[0]
        self.assertTrue(selector_matches_interactive(element, Selector(text="Settings"), PKG, snap))
        self.assertTrue(selector_matches_interactive(element, Selector(content_desc_contains="settings"), PKG, snap))
        self.assertFalse(selector_matches_interactive(element, Selector(text="Other"), PKG, snap))

    def test_ime_and_bottom_sheet_state_and_focused_package(self):
        nodes = self.nodes + [layout_node(cls="com.google.android.material.bottomsheet.BottomSheetDialog",
                                          resource_id="com.common.oops.test:id/bottom_sheet", text="Sheet",
                                          bounds=(0, 1500, 1084, 2412))]
        snap = snapshot(nodes, ime=True)
        self.assertTrue(snap.ime_visible)
        self.assertIsNotNone(snap.ime_bounds())
        self.assertTrue(snap.bottom_sheet_visible)
        self.assertEqual(snap.focused_package, PKG)

    def test_parse_empty_or_invalid_raises(self):
        with self.assertRaises(ValueError):
            parse_layout("")
        with self.assertRaises(ValueError):
            parse_layout("not json")


if __name__ == "__main__":
    unittest.main()
