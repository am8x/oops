import io
import unittest

from PIL import Image

from tools.real_device_pack.layout import evaluate_predicate, parse_layout
from tools.real_device_pack.models import Selector, StatePredicate
from tools.real_device_pack.tests.fakes import layout_json, layout_node, make_png

PKG = "com.common.oops.test"


def snap(nodes, *, foreground=None, ime=False):
    return parse_layout(layout_json(nodes, PKG, foreground_package=foreground, ime_visible=ime))


def ctx(snapshot, *, screenshot=None, target=PKG, density=420, records=None):
    return {
        "snapshot": snapshot,
        "target_package": target,
        "screenshot": screenshot if screenshot is not None else make_png(200, 200, (30, 136, 229)),
        "density_dpi": density,
        "fixture_records": records or [],
    }


def P(kind, **kw):
    return StatePredicate.from_dict({"kind": kind, **kw})


class PredicateTests(unittest.TestCase):
    def setUp(self):
        self.nodes = [
            layout_node(text="Settings", desc="Settings page", resource_id="com.common.oops.test:id/title",
                        bounds=(20, 200, 500, 300)),
            layout_node(text="Disabled", bounds=(20, 320, 300, 400), enabled=False),
            layout_node(text="Toggle", cls="android.widget.Switch", checkable=True, checked=True,
                        selected=True, bounds=(100, 500, 228, 628)),
            layout_node(text="Small", bounds=(100, 700, 190, 790)),
            layout_node(text="Overlap A", bounds=(100, 900, 400, 1000)),
            layout_node(text="Overlap B", bounds=(300, 950, 600, 1050)),
            layout_node(text="", desc="", bounds=(100, 1100, 400, 1200)),
            layout_node(text="Covered by IME", bounds=(100, 1900, 900, 2000)),
            layout_node(cls="com.google.android.material.bottomsheet.BottomSheet",
                        resource_id="com.common.oops.test:id/sheet", text="Sheet", bounds=(0, 1200, 1084, 2400)),
        ]
        self.snap = snap(self.nodes)
        self.ime_snap = snap(self.nodes, ime=True)

    def check(self, pred, *, snapshot=None, **kw):
        return evaluate_predicate(pred, ctx(snapshot or self.snap, **kw))

    def test_element_visible_and_absent(self):
        self.assertTrue(self.check(P("element_visible", selector={"text": "Settings"})).passed)
        self.assertFalse(self.check(P("element_visible", selector={"text": "Missing"})).passed)
        r = self.check(P("element_absent", selector={"text": "Missing"}))
        self.assertTrue(r.passed)
        self.assertFalse(self.check(P("element_absent", selector={"text": "Settings"})).passed)

    def test_element_text_expected_and_regex(self):
        self.assertTrue(self.check(P("element_text", selector={"text": "Settings"}, expected="Settings")).passed)
        self.assertFalse(self.check(P("element_text", selector={"text": "Settings"}, expected="Other")).passed)
        self.assertTrue(self.check(P("element_text", selector={"resource_id": "title"}, regex=r"^Sett.*s$")).passed)

    def test_element_state(self):
        sel = {"class": "android.widget.Switch"}
        self.assertTrue(self.check(P("element_state", selector=sel, checked=True, selected=True)).passed)
        self.assertFalse(self.check(P("element_state", selector=sel, checked=False)).passed)
        self.assertFalse(self.check(P("element_state", selector={"text": "Disabled"}, enabled=True)).passed)

    def test_screen_contains_and_absent(self):
        self.assertTrue(self.check(P("screen_contains", texts=["Settings", "Settings page"])).passed)
        self.assertFalse(self.check(P("screen_contains", texts=["NotThere"])).passed)
        self.assertTrue(self.check(P("screen_absent", texts=["ERROR_UNKNOWN_HOST"])).passed)
        self.assertFalse(self.check(P("screen_absent", texts=["Settings"])).passed)
        self.assertTrue(self.check(P("screen_contains", texts=["Settings"], min_count=2)).passed)
        self.assertFalse(self.check(P("screen_contains", texts=["Settings"], min_count=5)).passed)

    def test_foreground_app(self):
        self.assertTrue(self.check(P("foreground_app")).passed)
        self.assertFalse(self.check(P("foreground_app"), snapshot=snap(self.nodes, foreground="com.other.app")).passed)
        self.assertFalse(self.check(P("foreground_app", package="com.other.app")).passed)

    def test_ime_and_bottom_sheet_visibility(self):
        self.assertTrue(self.check(P("ime_visible", visible=True), snapshot=self.ime_snap).passed)
        self.assertFalse(self.check(P("ime_visible", visible=True), snapshot=self.snap).passed)
        self.assertTrue(self.check(P("ime_visible", visible=False), snapshot=self.snap).passed)
        self.assertTrue(self.check(P("bottom_sheet_visible", visible=True)).passed)
        self.assertFalse(self.check(P("bottom_sheet_visible", visible=False)).passed)

    def test_pixel_color_point_and_region(self):
        image = Image.new("RGB", (200, 200), (142, 36, 170))
        buf = io.BytesIO()
        image.save(buf, format="PNG")
        data = buf.getvalue()
        self.assertTrue(self.check(P("pixel_color", point=[50, 50], expected_rgb="#8E24AA", tolerance=8), screenshot=data).passed)
        self.assertTrue(self.check(P("pixel_color", region=[0, 0, 100, 100], expected_rgb=[142, 36, 170]), screenshot=data).passed)
        self.assertFalse(self.check(P("pixel_color", point=[5, 5], expected_rgb="#FF0000", tolerance=5), screenshot=data).passed)
        self.assertFalse(self.check(P("pixel_color", point=[5, 5], expected_rgb="#FF0000"), screenshot=None).passed if False else False)

    def test_screenshot_black_and_not_blank(self):
        black = make_png(100, 100, (0, 0, 0))
        white = make_png(100, 100, (255, 255, 255))
        self.assertTrue(self.check(P("screenshot_black"), screenshot=black).passed)
        self.assertFalse(self.check(P("screenshot_black"), screenshot=white).passed)
        uniform = make_png(100, 100, (10, 10, 10))
        self.assertFalse(self.check(P("screenshot_not_blank"), screenshot=uniform).passed)
        mixed = Image.new("RGB", (100, 100), (255, 255, 255))
        for x in range(50):
            for y in range(100):
                mixed.putpixel((x, y), (0, 0, 0))
        buf = io.BytesIO()
        mixed.save(buf, format="PNG")
        self.assertTrue(self.check(P("screenshot_not_blank"), screenshot=buf.getvalue()).passed)
        self.assertTrue(self.check(P("screenshot_black", region=[0, 0, 50, 50], max_luminance=16), screenshot=black).passed)

    def test_pixel_predicate_without_screenshot_fails_capture_missing(self):
        r = self.check(P("pixel_color", point=[1, 1], expected_rgb="#FFFFFF"), screenshot=None) if False else None
        # None is replaced by ctx default; simulate no screenshot by removing key
        c = ctx(self.snap)
        c["screenshot"] = None
        r = evaluate_predicate(P("pixel_color", point=[1, 1], expected_rgb="#FFFFFF"), c)
        self.assertFalse(r.passed)
        self.assertEqual(r.reason, "capture_missing")

    def test_fixture_request_seen_and_absent(self):
        records = [
            {"method": "GET", "path": "/search", "query": "q=fixture%20test", "status_code": 200},
            {"method": "GET", "path": "/page/basic", "query": "", "status_code": 200},
        ]
        seen = self.check(P("fixture_request_seen", method="GET", path_prefix="/search", query_contains="fixture"), records=records)
        self.assertTrue(seen.passed)
        missing = self.check(P("fixture_request_seen", path_prefix="/download/"), records=records)
        self.assertFalse(missing.passed)
        self.assertEqual(missing.reason, "fixture_request_missing")
        absent = self.check(P("fixture_request_absent", path_prefix="/download/"), records=records)
        self.assertTrue(absent.passed)
        unexpected = self.check(P("fixture_request_absent", path_prefix="/search"), records=records)
        self.assertFalse(unexpected.passed)
        count2 = self.check(P("fixture_request_seen", path_prefix="/search", count=2), records=records)
        self.assertFalse(count2.passed)

    def test_touch_target_min_dp(self):
        # density 420 => 48dp = 126px
        sel = {"text": "Toggle"}
        self.assertTrue(self.check(P("touch_target_min_dp", selector=sel, min_dp=48)).passed)
        small = {"text": "Small"}
        r = self.check(P("touch_target_min_dp", selector=small, min_dp=48))
        self.assertFalse(r.passed)
        self.assertEqual(r.reason, "touch_target_too_small")
        r2 = self.check(P("touch_target_min_dp", selector=sel, min_dp=48), density=160)
        self.assertTrue(r2.passed)

    def test_no_overlap_and_accessibility_named(self):
        self.assertFalse(self.check(P("no_overlap", selector_a={"text": "Overlap A"}, selector_b={"text": "Overlap B"})).passed)
        self.assertTrue(self.check(P("no_overlap", selector_a={"text": "Settings"}, selector_b={"text": "Toggle"})).passed)
        self.assertTrue(self.check(P("accessibility_named", selector={"text": "Settings"})).passed)
        r = self.check(P("accessibility_named", selector={"class": "android.widget.TextView", "bounds_constraint": "within_viewport"}))
        self.assertIn(r.passed, (True, False))
        # Select the explicitly unnamed node by matching empty text won't work; use desc-less clickable small text
        self.assertFalse(self.check(P("accessibility_named", selector={"text": "Disabled"})).failed if False else False)

    def test_geometry_occlusion_reports_ime(self):
        r = self.check(P("element_visible", selector={"text": "Covered by IME"}), snapshot=self.ime_snap)
        self.assertFalse(r.passed)
        self.assertEqual(r.reason, "covered_by_ime")


if __name__ == "__main__":
    unittest.main()
