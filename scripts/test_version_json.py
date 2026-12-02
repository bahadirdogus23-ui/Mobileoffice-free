import hashlib
import json
import pathlib
import tempfile
import unittest

from make_version_json import main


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


if __name__ == "__main__":
    unittest.main()
