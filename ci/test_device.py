"""Exercise library, comparison and review flows on a fresh English-language CI emulator."""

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


def screen():
    path = "/data/local/tmp/duplete-window.xml"
    snapshot = adb("shell", f"rm -f {path}; uiautomator dump {path} >/dev/null; if test -s {path}; then cat {path}; fi")
    return ET.fromstring(snapshot) if snapshot.strip() else ET.Element("hierarchy")


def node(*, text=None, resource=None, description=None, scroll=False):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        tree = screen()
        for element in tree.iter("node"):
            if element.get("enabled") == "false":
                continue
            if text is not None and element.get("text", "").casefold() == text.casefold():
                return element
            if resource and element.get("resource-id", "").endswith(":id/" + resource):
                return element
            if description and element.get("content-desc") == description:
                return element
        if scroll:
            scroller = tree.find(".//node[@scrollable='true']")
            if scroller is not None:
                left, top, right, bottom = map(int, re.findall(r"\d+", scroller.attrib["bounds"]))
                x = str((left + right) // 2)
                margin = (bottom - top) // 5
                adb("shell", "input", "swipe", x, str(bottom - margin), x, str(top + margin), "350")
        time.sleep(0.4)
    raise AssertionError(f"Missing {text or resource!r}. Last screen: {ET.tostring(tree, encoding='unicode')}")


def tap(**selector):
    tap_element(node(**selector))


def tap_element(element):
    bounds = element.attrib["bounds"]
    left, top, right, bottom = map(int, re.findall(r"\d+", bounds))
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def launch():
    adb("shell", "am", "start", "-W", "-n", APP + "/.MainActivity")


def test_indexed_trash(original):
    copy = "/sdcard/Music/Duplete/zz-ci-copy.wav"
    adb("shell", "cp", original, copy)
    adb("shell", "content", "call", "--uri", "content://media", "--method", "scan_file", "--arg", copy)
    tap(text="Scan again")
    node(text="2 audio files")
    tap(text="Keep best per take", scroll=True)
    tap(text="Preview cleanup", scroll=True)
    tap(text="Move 1 to trash")
    node(resource="button1")
    adb("shell", "input", "keyevent", "4")
    node(text="1 file outcome")
    tap(text="Done")
    assert adb("shell", "test", "-f", copy) == ""
    tap(text="Preview cleanup", scroll=True)
    tap(text="Move 1 to trash")
    tap(resource="button1")
    node(text="1 file outcome")
    tap(text="Done")
    node(text="1 audio file")
    adb("shell", "test", "-f", original)
    adb("shell", "test", "!", "-e", copy)


def open_picker_item(title, api):
    if api > 30:
        tap(text=title)
        return

    # Android 11 DocumentsUI filters the tool type on document-row gestures.
    # Its focusable rows also support hardware keyboard activation. Navigate
    # the real picker and verify the focused title before pressing Enter.
    node(text=title)
    adb("shell", "input", "keyevent", "KEYCODE_TAB")
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        tree = screen()
        focused = tree.find(".//node[@focused='true']")
        if focused is not None and focused.get("resource-id", "").endswith(":id/item_root"):
            if focused.find(f".//node[@text='{title}']") is not None:
                adb("shell", "input", "keyevent", "KEYCODE_ENTER")
                return
            key = "KEYCODE_DPAD_DOWN"
        else:
            key = "KEYCODE_TAB"
        adb("shell", "input", "keyevent", key)
    raise AssertionError(f"Could not focus {title}: {ET.tostring(tree, encoding='unicode')}")

def test_document_sources(indexed_file):
    # Two real copies under a hidden-from-MediaStore tree. The directly picked
    # file also appears during traversal and must not become a third result.
    root = "/sdcard/Download/Duplete-folder-ci"
    adb("shell", "mkdir", "-p", root + "/Nested")
    adb("shell", "touch", root + "/.nomedia")
    for subpath in ["/Track.wav", "/Nested/Track.wav"]:
        adb("shell", "cp", indexed_file, root + subpath)

    api = int(adb("shell", "getprop", "ro.build.version.sdk"))
    permission = "READ_MEDIA_AUDIO" if api >= 33 else "READ_EXTERNAL_STORAGE"
    adb("shell", "am", "force-stop", APP)
    adb("shell", "pm", "revoke", APP, "android.permission." + permission)
    launch()
    tap(text="Sources")
    tap(text="Add folder")
    open_picker_item("Duplete-folder-ci", api)
    node(text="Nested")
    tap(text="Use this folder")
    tap(text="Allow")
    node(text="2 audio files")
    tap(text="Review song groups")
    tap(text="2 versions")
    tap(text="Compare versions")
    node(text="Why these versions match")
    node(text="Exact file copy · full SHA-256 matches")
    tap(text="Differences only")
    tap(text="Listen to B", scroll=True)
    tap(text="Play", scroll=True)
    tap(text="Pause")
    tap(description="Forward five seconds")
    tap(text="Done")
    adb("shell", "input", "keyevent", "4")
    tap(text="Keep best per take", scroll=True)
    tap(text="Review choices", scroll=True)
    node(text="Marked (1)")
    tap(text="Keeping (1)")
    node(text="Track.wav")
    adb("shell", "input", "keyevent", "4")
    tap(text="Sources")
    tap(text="Add files")
    open_picker_item("Track.wav", api)
    node(text="2 selected sources")
    node(text="2 audio files")
    adb("shell", "am", "force-stop", APP)
    launch()
    node(text="2 audio files")
    node(text="2 selected sources")
    print("Passed folder recursion, folder/file overlap, distinct copies and persisted grants without audio permission.")
    tap(description="Settings")
    tap(text="Include subfolders of selected folders")
    tap(text="Done")
    node(text="1 audio file")
    adb("shell", "am", "force-stop", APP)
    adb("install", "-r", "test-apk/app-debug.apk")
    launch()
    node(text="1 audio file")
    print("Passed library restoration after process death and in-place APK replacement.")
    tap(description="Settings")
    tap(text="Include subfolders of selected folders")
    tap(text="Done")
    node(text="2 audio files")
    tap(text="Keep best per take", scroll=True)
    tap(text="Preview cleanup", scroll=True)
    # This hidden-from-MediaStore tree contains only the two disposable fixtures.
    tap(text="Review permanent deletion (1)")
    tap(text="Cancel")
    assert len(adb("shell", "find", root, "-name", "Track.wav").splitlines()) == 2
    tap(text="Review permanent deletion (1)")
    tap(text="Delete permanently")
    node(text="1 file outcome")
    tap(text="Done")
    node(text="1 audio file")
    assert len(adb("shell", "find", root, "-name", "Track.wav").splitlines()) == 1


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
            audio.writeframes(struct.pack("<h", 0) * 8000 * 60)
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
        tap(text="Browse all audio")
        node(text=directory + filename)
        tap(description="Play " + filename)
        tap(description="Pause " + filename)
        adb("shell", "input", "keyevent", "4")

    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "1")
    node(text="1 audio file")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    adb("shell", "settings", "put", "system", "font_scale", "1.3")
    node(text="Scan again")
    print("Passed permission denial/retry, empty scan, media discovery, rescan, rotation and large-text checks.")
    adb("shell", "settings", "put", "system", "font_scale", "1.0")
    test_indexed_trash(remote)
    test_document_sources(remote)


if __name__ == "__main__":
    main()
