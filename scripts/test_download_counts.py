"""Tests for download_counts.py: totals must survive the files being replaced."""

import unittest

import download_counts as dc


def asset(id, name, count):
    return {"id": id, "name": name, "download_count": count}


class DownloadCountsTest(unittest.TestCase):
    def test_kinds(self):
        self.assertEqual(dc.kind_of("MobileOffice-Free.apk"), "indirme")
        self.assertEqual(dc.kind_of("MobileOffice-Free-yayin-denemesi.apk"), "indirme")
        self.assertEqual(dc.kind_of("guncelleme-arm64-v8a.apk"), "guncelleme")
        self.assertEqual(dc.kind_of("version.json"), "denetim")
        self.assertIsNone(dc.kind_of("play-screenshots.zip"))

    def test_totals_survive_replaced_files(self):
        state = dc.new_state("2026-12-23")
        dc.add_counts(state, [asset(1, "MobileOffice-Free.apk", 5), asset(2, "version.json", 7)], "2026-12-23")
        # The same counts again add nothing.
        dc.add_counts(state, [asset(1, "MobileOffice-Free.apk", 5), asset(2, "version.json", 7)], "2026-12-23")
        self.assertEqual(state["total"], {"indirme": 5, "guncelleme": 0, "denetim": 7})
        # Two more, then a push replaces the file: its count starts at zero under a new id.
        dc.add_counts(state, [asset(1, "MobileOffice-Free.apk", 7)], "2026-12-24")
        dc.add_counts(state, [asset(9, "MobileOffice-Free.apk", 3), asset(10, "guncelleme-arm64-v8a.apk", 4)], "2026-12-25")
        self.assertEqual(state["total"], {"indirme": 10, "guncelleme": 4, "denetim": 7})
        self.assertEqual(state["files"]["MobileOffice-Free.apk"], 10)
        self.assertEqual(state["days"]["2026-12-24"], {"indirme": 2})
        self.assertEqual(state["days"]["2026-12-25"], {"indirme": 3, "guncelleme": 4})
        self.assertEqual(state["seen"], {"9": 3, "10": 4})

    def test_a_lower_count_never_subtracts(self):
        state = dc.new_state("2026-12-23")
        dc.add_counts(state, [asset(1, "MobileOffice-Free.apk", 5)], "2026-12-23")
        dc.add_counts(state, [asset(1, "MobileOffice-Free.apk", 4)], "2026-12-23")
        dc.add_counts(state, [asset(1, "MobileOffice-Free.apk", 5)], "2026-12-23")
        self.assertEqual(state["total"]["indirme"], 5)

    def test_the_text_keeps_the_state(self):
        state = dc.new_state("2026-12-23")
        dc.add_counts(state, [asset(1, "MobileOffice-Free.apk", 1234)], "2026-12-23")
        body = dc.render(state, "2026-12-23 10:00")
        self.assertTrue(body.startswith("# 1234 indirme"))
        self.assertIn("| 2026-12-23 | 1234 | 0 | 0 |", body)
        self.assertEqual(dc.read_state(body), state)
        # GitHub may hand the text back with other line ends.
        self.assertEqual(dc.read_state(body.replace("\n", "\r\n")), state)

    def test_damaged_state_is_not_taken_for_a_fresh_one(self):
        for body in (None, "", "# 5 indirme", "<!-- sayac-veri {bozuk} -->", '<!-- sayac-veri {"total": 3} -->'):
            self.assertIsNone(dc.read_state(body))

    def test_old_days_go_but_the_total_stays(self):
        state = dc.new_state("2025-01-01")
        state["days"] = {f"d{i:04}": {"indirme": 1} for i in range(dc.KEEP_DAYS + 5)}
        state["total"]["indirme"] = dc.KEEP_DAYS + 5
        dc.add_counts(state, [], "2026-12-23")
        self.assertEqual(len(state["days"]), dc.KEEP_DAYS)
        self.assertEqual(state["total"]["indirme"], dc.KEEP_DAYS + 5)


if __name__ == "__main__":
    unittest.main()
