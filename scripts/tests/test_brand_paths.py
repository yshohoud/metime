"""Tests for the brand logo helpers. Run from the repository root: python3 -I -m unittest discover scripts/tests"""
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))
from brand_paths import mapped  # noqa: E402
from brand_pdf_paths import paths  # noqa: E402


class PdfPathsTest(unittest.TestCase):
    def test_v_curves_start_at_the_current_point(self):
        self.assertEqual(paths(b"0 0 m 10 10 20 0 v f"),
                         ['<path fill="#000000" d="M0.000 0.000C0.000 0.000 10.000 10.000 20.000 0.000"/>'])

    def test_fill_colour_is_restored_with_the_graphics_state(self):
        out = paths(b"q 1 0 0 rg 0 0 m 1 1 l f Q 0 0 m 1 1 l f")
        self.assertEqual([p[:20] for p in out], ['<path fill="#FF0000"', '<path fill="#000000"'])

    def test_strokes_stop_the_extraction(self):
        with self.assertRaises(SystemExit):
            paths(b"0 0 m 1 1 l S")


class MappedTest(unittest.TestCase):
    def test_compact_arc_flags(self):
        self.assertEqual(mapped("M0 0a1 1 0 011 1", 1), mapped("M0 0a1 1 0 0 1 1 1", 1))

    def test_an_arc_to_its_own_start_is_skipped(self):
        self.assertEqual(mapped("M1 1A2 2 0 0 1 1 1", 1), "M1 1")

    def test_numbers_after_close_are_refused(self):
        with self.assertRaises(ValueError):
            mapped("M0 0L1 1Z 2 2", 1)

    def test_smooth_curves_reflect_the_last_control_point(self):
        self.assertEqual(mapped("M0 0C0 1 1 1 1 0S2 -1 2 0", 1), "M0 0C0 1 1 1 1 0C1 -1 2 -1 2 0")


if __name__ == "__main__":
    unittest.main()
