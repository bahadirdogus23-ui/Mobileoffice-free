import hashlib
import json
import pathlib
import tempfile
import unittest

from make_version_json import MAX_CHANGES, cap_changes, main, notes_from_changes, parse_at, read_changes, release_notes


class VersionJson(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.dir = pathlib.Path(temp.name)

    def test_lists_present_apks_with_size_and_hash(self):
        (self.dir / "MobileOffice-Free.apk").write_bytes(b"debug apk")
        (self.dir / "MobileOffice-Free-yayin-denemesi.apk").write_bytes(b"release")
        notes = self.dir / "default.txt"
        notes.write_text("• Güncelleme denetimi\n", encoding="utf-8")
        out = self.dir / "version.json"
        code = main([
            "--version-code", "245", "--version-name", "0.1.0-dev.245", "--commit", "abc1234",
            "--notes", f"tr={notes}", "--notes", f"en={self.dir / 'missing.txt'}",
            "--dir", str(self.dir), "--out", str(out),
            "MobileOffice-Free.apk:debug:arm64-v8a",
            "MobileOffice-Free-yayin-denemesi.apk:release:arm64-v8a",
            "MobileOffice-Free-x86_64.apk:debug:x86_64",
        ])
        self.assertEqual(code, 0)
        data = json.loads(out.read_text(encoding="utf-8"))
        self.assertEqual(data["versionCode"], 245)
        self.assertEqual(data["versionName"], "0.1.0-dev.245")
        self.assertEqual(data["notes"], {"tr": "• Güncelleme denetimi"})
        self.assertEqual(data["changes"], [])
        self.assertRegex(data["builtAt"], r"^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$")
        self.assertEqual([a["file"] for a in data["apks"]], ["MobileOffice-Free.apk", "MobileOffice-Free-yayin-denemesi.apk"])
        first = data["apks"][0]
        self.assertEqual(first["buildType"], "debug")
        self.assertEqual(first["abi"], "arm64-v8a")
        self.assertEqual(first["size"], 9)
        self.assertEqual(first["sha256"], hashlib.sha256(b"debug apk").hexdigest())

    def test_refuses_bad_specs_and_no_apks(self):
        out = str(self.dir / "version.json")
        with self.assertRaises(ValueError):
            main(["--version-code", "1", "--version-name", "x", "--out", out, "--dir", str(self.dir), "../x.apk:debug:arm64-v8a"])
        with self.assertRaises(ValueError):
            main(["--version-code", "1", "--version-name", "x", "--out", out, "--dir", str(self.dir), "a.apk:beta:arm64-v8a"])
        self.assertEqual(main(["--version-code", "1", "--version-name", "x", "--out", out, "--dir", str(self.dir), "a.apk:debug:arm64-v8a"]), 1)

    def write_changes(self, entries):
        path = self.dir / "degisiklikler.json"
        path.write_text(json.dumps(entries, ensure_ascii=False), encoding="utf-8")
        return path

    def test_change_log_goes_into_version_json_newest_first(self):
        (self.dir / "MobileOffice-Free.apk").write_bytes(b"debug apk")
        static = self.dir / "default.txt"
        static.write_text("• Eski sabit not\n", encoding="utf-8")
        log = self.write_changes([
            {"at": "2026-12-01", "tr": "Eski   özellik\n", "en": "Old feature", "kind": "yeni"},
            {"at": "2026-12-12T20:38:50+03:00", "tr": "İki parmakla kaydırma düzeltildi", "en": "Two-finger pan fixed", "kind": "düzeltme"},
            {"at": "2026-12-12T20:38:50+03:00", "tr": "Aynı anda ikinci", "kind": "garip"},
            {"at": "dün", "tr": "Tarihi bozuk"},
            {"at": "2026-12-05T10:00:00", "tr": "Saat dilimi yok"},
            {"at": "2026-12-06T10:00:00Z", "kind": "yeni"},
            "not an object",
        ])
        out = self.dir / "version.json"
        release = self.dir / "release-notes.txt"
        code = main([
            "--version-code", "246", "--version-name", "0.1.0-dev.246",
            "--changes", str(log), "--release-notes", str(release), "--notes", f"tr={static}",
            "--dir", str(self.dir), "--out", str(out), "MobileOffice-Free.apk:debug:arm64-v8a",
        ])
        self.assertEqual(code, 0)
        data = json.loads(out.read_text(encoding="utf-8"))
        self.assertEqual(data["changes"], [
            {"at": "2026-12-12T17:38:50Z", "tr": "İki parmakla kaydırma düzeltildi", "en": "Two-finger pan fixed", "kind": "düzeltme"},
            {"at": "2026-12-12T17:38:50Z", "tr": "Aynı anda ikinci"},
            {"at": "2026-12-01T23:59:59Z", "tr": "Eski özellik", "en": "Old feature", "kind": "yeni"},
        ])
        # The notes older apps show come from the change log, not from the static file.
        self.assertEqual(data["notes"]["tr"], "• İki parmakla kaydırma düzeltildi\n• Aynı anda ikinci\n• Eski özellik")
        self.assertEqual(data["notes"]["en"], "• Two-finger pan fixed\n• Old feature")
        self.assertEqual(release.read_text(encoding="utf-8").splitlines()[0], "- 2026-12-12: İki parmakla kaydırma düzeltildi")

    def test_missing_or_broken_change_log_falls_back_to_static_notes(self):
        (self.dir / "MobileOffice-Free.apk").write_bytes(b"debug apk")
        static = self.dir / "default.txt"
        static.write_text("• Sabit not\n", encoding="utf-8")
        broken = self.dir / "broken.json"
        broken.write_text("{not json", encoding="utf-8")
        for log in (self.dir / "missing.json", broken):
            out = self.dir / "version.json"
            release = self.dir / "release-notes.txt"
            self.assertEqual(main([
                "--version-code", "2", "--version-name", "x", "--changes", str(log), "--notes", f"tr={static}",
                "--release-notes", str(release), "--dir", str(self.dir), "--out", str(out),
                "MobileOffice-Free.apk:debug:arm64-v8a",
            ]), 0)
            data = json.loads(out.read_text(encoding="utf-8"))
            self.assertEqual(data["notes"], {"tr": "• Sabit not"})
            self.assertEqual(data["changes"], [])
            self.assertEqual(release.read_text(encoding="utf-8"), "")

    def test_change_log_is_capped(self):
        many = [{"at": f"2026-01-01T00:00:{i % 60:02d}Z", "tr": "ş" * 1000, "en": "x"} for i in range(200)]
        log = self.write_changes(many)
        changes = read_changes(str(log))
        self.assertTrue(all(len(c["tr"]) <= 300 and c["tr"].endswith("…") for c in changes))
        capped = cap_changes(changes)
        self.assertLessEqual(len(capped), MAX_CHANGES)
        self.assertLessEqual(len(json.dumps(capped, ensure_ascii=False).encode("utf-8")), 32 * 1024 + 2 * len(capped))
        self.assertGreater(len(capped), 0)
        self.assertEqual(len(notes_from_changes(capped)["tr"].splitlines()), 10)

    def test_parse_at(self):
        self.assertEqual(parse_at("2026-12-12")[1], "2026-12-12T23:59:59Z")
        self.assertEqual(parse_at("2026-12-12T01:00:00+03:00")[1], "2026-12-11T22:00:00Z")
        self.assertEqual(parse_at(" 2026-12-12T01:00:00Z ")[1], "2026-12-12T01:00:00Z")
        for bad in ("", "2026-13-01", "2026-12-12T10:00:00", "yarın", None, 20261212):
            self.assertIsNone(parse_at(bad))
        self.assertEqual(release_notes([{"at": "2026-12-12T00:00:00Z", "en": "Only English"}]), "- 2026-12-12: Only English")

    def test_repository_change_log_is_valid(self):
        path = pathlib.Path(__file__).resolve().parent.parent / "docs" / "degisiklikler.json"
        raw = json.loads(path.read_text(encoding="utf-8"))
        changes = read_changes(str(path))
        # Every entry is usable: a valid time, both languages and a known kind.
        self.assertEqual(len(changes), len(raw))
        for entry in changes:
            self.assertIn("tr", entry)
            self.assertIn("en", entry)
            self.assertIn(entry.get("kind"), {"yeni", "düzeltme", "iyileştirme"})
        # Kept newest first in the file, so a new entry goes on top.
        self.assertEqual([parse_at(e["at"])[1] for e in raw], [e["at"] for e in changes])


if __name__ == "__main__":
    unittest.main()
