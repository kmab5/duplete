"""Publish one verified APK, with resumable draft creation and read-back verification."""

import argparse
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from verify_release import apk_contents, check_apk, require, tag_code, validate_assets


def github(*args):
    command = ["gh", "release", *args]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode:
        if args[0] == "view" and "release not found" in result.stderr.lower():
            return None
        raise RuntimeError(result.stderr.strip() or f"gh release {args[0]} failed")
    return result.stdout


def verify_download(apk, downloaded, tag):
    check_apk(downloaded, tag)
    require(apk_contents(apk) == apk_contents(downloaded), "Published APK differs from the verified build")


def publish(tag, apk, run=github, verify=verify_download):
    tag_code(tag)
    require(apk.name == f"Duplete-{tag}.apk", "Unexpected release asset filename")

    def view():
        raw = run("view", tag, "--json", "tagName,assets,isDraft")
        return json.loads(raw) if raw is not None else None

    release = view()
    if release is None:
        run("create", tag, "--draft", "--verify-tag", "--generate-notes")
        release = view()
    require(release is not None and release["tagName"] == tag, "Cannot locate expected release")
    if release["isDraft"] and not release["assets"]:
        run("upload", tag, str(apk))
        release = view()
    validate_assets(release, tag)
    with TemporaryDirectory() as temp:
        downloaded = Path(temp, apk.name)
        run("download", tag, "--pattern", apk.name, "--output", str(downloaded))
        verify(apk, downloaded, tag)
    if release["isDraft"]:
        run("edit", tag, "--draft=false")
    final = view()
    require(final is not None and not final["isDraft"], "Release is still a draft")
    validate_assets(final, tag)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("apk", type=Path)
    options = parser.parse_args()
    check_apk(options.apk, options.tag)
    publish(options.tag, options.apk)
