"""Release contract regression tests. All I/O uses temporary files."""

from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

from verify_release import apk_contents, asset_names, validate_assets, tag_code


class ReleaseContractTest(unittest.TestCase):
    def test_version_code_is_positive_and_canonical(self):
        self.assertEqual(31, tag_code("v0.8.0-31"))
        for tag in ("0.8.0-31", "v0.8.0-0", "v0.8-31", "v0.8.0-031", "v00.8.0-31", "v0.8.0-31-extra"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                tag_code(tag)

    def test_only_the_five_complete_versioned_apks_are_publishable(self):
        tag = "v0.8.0-31"
        names = asset_names(tag)
        self.assertEqual(5, len(names))
        self.assertEqual("Duplete-v0.8.0-31.apk", names[0])
        self.assertIn("Duplete-v0.8.0-31-arm64-v8a.apk", names)
        full = [{"name": name, "state": "uploaded", "size": 2048} for name in names]
        def verify(assets, release=tag):
            validate_assets({"assets": assets, "tagName": release}, tag)

        verify(full)
        verify(list(reversed(full)))
        apk = full[0]
        for assets in ([], [apk], full[:4], full + [apk], full + [dict(apk, name="mapping.txt")], full + [dict(apk, name="checksum")],
                       full[:4] + [dict(full[4], state="starter")], full[:4] + [dict(full[4], size=0)],
                       full[:4] + [dict(full[4], name="app-release.apk")]):
            with self.subTest(assets=assets), self.assertRaises(ValueError):
                verify(assets)
        with self.assertRaises(ValueError):
            verify(full, release="v0.8.0-32")

    def test_reordered_zip_entries_match_but_changed_payload_does_not(self):
        with TemporaryDirectory() as directory:
            def archive(name, entries):
                path = Path(directory, name)
                with ZipFile(path, "w") as apk:
                    for field, value in entries:
                        apk.writestr(field, value)
                return apk_contents(path)

            entries = [("AndroidManifest.xml", b"one"), ("classes.dex", b"two")]
            self.assertEqual(archive("a.apk", entries), archive("b.apk", reversed(entries)))
            self.assertNotEqual(archive("a.apk", entries), archive("b.apk", [entries[0], ("classes.dex", b"three")]))


if __name__ == "__main__":
    unittest.main()
