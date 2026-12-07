import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from publish_release import publish
from verify_release import asset_names


class ReleaseHost:
    def __init__(self, tag):
        self.tag = tag
        self.release = None
        self.payloads = {}
        self.actions = []

    def __call__(self, action, tag, *args):
        assert tag == self.tag
        if action == "view":
            return json.dumps(self.release) if self.release else None
        self.actions.append(action)
        if action == "create":
            self.release = dict(tagName=tag, isDraft=True, assets=[])
        elif action == "upload":
            path = Path(args[0])
            self.payloads[path.name] = path.read_bytes()
            self.release["assets"].append(dict(name=path.name, size=len(self.payloads[path.name]), state="uploaded"))
        elif action == "download":
            Path(args[-1]).write_bytes(self.payloads[args[1]])
        elif action == "edit":
            self.release["isDraft"] = False
        else:
            raise AssertionError(action)


class PublicationTest(unittest.TestCase):
    def test_publish_resume_retry_and_reject_changed_or_extra_assets(self):
        with TemporaryDirectory() as directory:
            tag = "v1.0.0-33"
            apks = [Path(directory, name) for name in asset_names(tag)]
            for apk in apks:
                apk.write_bytes(b"verified build " + apk.name.encode())
            host = ReleaseHost(tag)

            def verify(original, downloaded, expected_tag):
                self.assertEqual(expected_tag, tag)
                self.assertEqual(original.read_bytes(), downloaded.read_bytes())

            with self.assertRaises(ValueError):
                publish(tag, apks[:1], host, verify)
            self.assertEqual(host.actions, [])

            # A run that stopped after two uploads resumes with the remaining three.
            host("create", tag)
            host("upload", tag, str(apks[0]))
            host("upload", tag, str(apks[1]))
            host.actions.clear()
            publish(tag, apks, host, verify)
            self.assertEqual(host.actions, ["upload"] * 3 + ["download"] * 5 + ["edit"])
            host.actions.clear()
            publish(tag, apks, host, verify)
            self.assertEqual(host.actions, ["download"] * 5)

            host.release["isDraft"] = True
            host.payloads[apks[2].name] = b"different build"
            with self.assertRaises(AssertionError):
                publish(tag, apks, host, verify)
            self.assertTrue(host.release["isDraft"])
            host.release["assets"].append(dict(name="mapping.txt", size=1, state="uploaded"))
            with self.assertRaises(ValueError):
                publish(tag, apks, host, verify)
            self.assertTrue(host.release["isDraft"])


if __name__ == "__main__":
    unittest.main()
