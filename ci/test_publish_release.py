import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from publish_release import publish


class ReleaseHost:
    def __init__(self, apk, tag):
        self.apk = apk
        self.tag = tag
        self.release = None
        self.payload = None
        self.actions = []

    def __call__(self, action, tag, *args):
        assert tag == self.tag
        if action == "view":
            return json.dumps(self.release) if self.release else None
        self.actions.append(action)
        if action == "create":
            self.release = dict(tagName=tag, isDraft=True, assets=[])
        elif action == "upload":
            self.payload = Path(args[0]).read_bytes()
            self.release["assets"].append(dict(name=self.apk.name, size=len(self.payload), state="uploaded"))
        elif action == "download":
            Path(args[-1]).write_bytes(self.payload)
        elif action == "edit":
            self.release["isDraft"] = False
        else:
            raise AssertionError(action)


class PublicationTest(unittest.TestCase):
    def test_publish_retry_and_reject_changed_or_extra_assets(self):
        with TemporaryDirectory() as directory:
            tag = "v1.0.0-33"
            apk = Path(directory, "Duplete-" + tag + ".apk")
            apk.write_bytes(b"verified build")
            host = ReleaseHost(apk, tag)

            def verify(original, downloaded, expected_tag):
                self.assertEqual(expected_tag, tag)
                self.assertEqual(original.read_bytes(), downloaded.read_bytes())

            publish(tag, apk, host, verify)
            self.assertEqual(host.actions, ["create", "upload", "download", "edit"])
            host.actions.clear()
            publish(tag, apk, host, verify)
            self.assertEqual(host.actions, ["download"])
            host.release["isDraft"] = True
            host.payload = b"different build"
            with self.assertRaises(AssertionError):
                publish(tag, apk, host, verify)
            self.assertTrue(host.release["isDraft"])
            host.release["assets"].append(dict(name="mapping.txt"))
            with self.assertRaises(ValueError):
                publish(tag, apk, host, verify)
            self.assertTrue(host.release["isDraft"])
