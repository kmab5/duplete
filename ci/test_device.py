"""Run the Sprint 1 UI checks on a fresh, English-language CI emulator."""

import re
import struct
import subprocess
import tempfile
import time
import wave
import xml.etree.ElementTree as ET
from pathlib import Path

APP = "com.kmab.duplete"


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=45)


def node(*, text=None, resource=None):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        adb("shell", "uiautomator", "dump", "/data/local/tmp/duplete-window.xml")
        tree = ET.fromstring(adb("shell", "cat", "/data/local/tmp/duplete-window.xml"))
        for element in tree.iter("node"):
            if text is not None and element.get("text") == text:
                return element
            if resource and element.get("resource-id", "").endswith(":id/" + resource):
                return element
        time.sleep(0.4)
    raise AssertionError(f"Missing {text or resource!r}. Last screen: {ET.tostring(tree, encoding='unicode')}")


def tap(**selector):
    bounds = node(**selector).attrib["bounds"]
    left, top, right, bottom = map(int, re.findall(r"\d+", bounds))
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def launch():
    adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity")


def main():
    # Only fresh CI emulators are supported. Never alter a developer's phone.
    if adb("shell", "getprop", "ro.kernel.qemu").strip() != "1":
        raise RuntimeError("This suite requires an emulator")
    launch()
    tap(text="Allow audio access")
    tap(resource="permission_deny_button")
    node(text="audio access is off")
    tap(text="Allow audio access")
    tap(resource="permission_allow_button")
    node(text="no audio found")

    filename = "Duplete-ci-tone.wav"
    directory = "Music/Duplete/"
    remote = "/storage/emulated/0/" + directory + filename
    with tempfile.TemporaryDirectory() as temp:
        fixture = Path(temp, filename)
        with wave.open(str(fixture), "wb") as audio:
            audio.setparams((1, 2, 8000, 0, "NONE", "not compressed"))
            audio.writeframes(struct.pack("<h", 0) * 8000)
        adb("shell", "mkdir", "-p", "/sdcard/" + directory)
        adb("push", str(fixture), remote)
    # Wait for the scanner to finish rather than racing its asynchronous broadcast.
    adb("shell", "content", "call", "--uri", "content://media", "--method", "scan_file", "--arg", remote)
    deadline = time.monotonic() + 45
    while True:
        rows = adb("shell", "content", "query", "--uri", "content://media/external_primary/audio/media",
                   "--projection", "_display_name:is_pending:_size")
        if any(filename in row and "is_pending=0" in row and re.search(r"_size=[1-9]", row)
               for row in rows.splitlines()):
            break
        if time.monotonic() > deadline:
            raise AssertionError(f"MediaStore did not publish the WAV fixture: {rows}")
        time.sleep(1)

    for _ in range(2):
        tap(text="Scan again")
        node(text="1 audio file")
        node(text=directory + filename)

    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "1")
    node(text="1 audio file")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    adb("shell", "settings", "put", "system", "font_scale", "1.3")
    node(text="Scan again")
    print("Passed permission denial/retry, empty scan, media discovery, rescan, rotation and large-text checks.")


if __name__ == "__main__":
    main()
