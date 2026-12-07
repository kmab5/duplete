"""Verify Duplete release metadata, signed APKs, upgrade compatibility and the five-APK release set."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from zipfile import BadZipFile, ZipFile

PACKAGE = "com.kmab.duplete"
CERTIFICATE = "ef51a0d58b4e595fc61030065ce45c3d746e3ed1f610d3fe8944ea3b8c16c3db"
TAG = re.compile(r"v(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)-([1-9]\d*)", re.ASCII)
ABIS = {"armeabi-v7a", "arm64-v8a", "x86", "x86_64"}


def asset_names(tag):
    """The universal APK and one per ABI, as published on every release."""
    return [f"Duplete-{tag}.apk"] + [f"Duplete-{tag}-{abi}.apk" for abi in sorted(ABIS)]


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def command(*args):
    return subprocess.run(args, check=True, stdout=subprocess.PIPE, text=True, encoding="utf-8", errors="replace").stdout


def tag_code(tag):
    match = TAG.fullmatch(tag)
    require(match, f"Invalid release tag {tag!r}")
    return int(match[1])


def revision_tag(revision):
    commit = command("git", "rev-parse", "--verify", revision + "^{commit}").strip()
    properties = command("git", "show", commit + ":gradle.properties")
    versions = re.findall(r"^duplete\.version=(\S+)\s*$", properties, re.MULTILINE)
    require(len(versions) == 1, "Expected exactly one duplete.version")
    iteration = command("git", "rev-list", "--count", "--first-parent", commit).strip()
    tag = f"v{versions[0]}-{iteration}"
    tag_code(tag)
    return commit, tag


def approved_revision(tag, revision, branch):
    tagged = command("git", "rev-parse", "--verify", "refs/tags/" + tag + "^{commit}").strip()
    require(tagged == revision, "Tag points to a different commit")
    require(revision in command("git", "rev-list", "--first-parent", branch).splitlines(),
            f"Tagged revision is outside {branch}'s first-parent history")


def previous_release(published, revision):
    # Only use tags actually published from this history. Other branches' iteration counts may overlap.
    ancestry = set(command("git", "rev-list", "--first-parent", revision + "^1").splitlines())
    for tag in sorted((name for name in set(published) if TAG.fullmatch(name)), key=tag_code, reverse=True):
        resolved = subprocess.run(["git", "rev-parse", "--quiet", "--verify", "refs/tags/" + tag + "^{commit}"],
                                  capture_output=True, text=True)
        if resolved.returncode == 0 and resolved.stdout.strip() in ancestry:
            _, expected = revision_tag(tag)
            require(expected == tag, f"Published tag {tag} disagrees with its revision")
            return tag
    return ""


def validate_assets(release, tag):
    wanted = asset_names(tag)
    require(release["tagName"] == tag, "Release tag mismatch")
    assets = release["assets"]
    require(sorted(asset["name"] for asset in assets) == sorted(wanted),
            "Expected exactly these release assets: " + ", ".join(wanted))
    require(all(asset["state"].lower() == "uploaded" and asset["size"] > 0 for asset in assets), "Release APK upload is incomplete")


def build_tool(name):
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    require(sdk, "Set ANDROID_HOME to the Android SDK")
    suffix = ".exe" if os.name == "nt" else ""
    tools = Path(sdk, "build-tools", "36.0.0")
    if name == "apksigner" and os.name == "nt":
        home = os.environ.get("JAVA_HOME")
        java = str(Path(home, "bin", "java.exe")) if home else "java"
        return [java, "-jar", str(tools / "lib" / "apksigner.jar")]
    return [str(tools / (name + suffix))]


def check_apk(apk, tag=None, abi=None):
    # A per-ABI APK is named for the one ABI it carries. Anything else must cover all four.
    named = re.search(r"-(arm64-v8a|armeabi-v7a|x86_64|x86)(?:-release)?\.apk$", Path(apk).name)
    abi = abi or (named[1] if named else None)
    certs = command(*build_tool("apksigner"), "verify", "--print-certs", str(apk))
    signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$", certs, re.MULTILINE)
    require([cert.lower() for cert in signers] == [CERTIFICATE], f"{apk}: unexpected signer set")
    badging = command(*build_tool("aapt"), "dump", "badging", str(apk))
    package = re.search(r"^package: (.*)$", badging, re.MULTILINE)
    require(package, f"{apk}: missing package metadata")
    attributes = dict(re.findall(r"(\w+)='([^']*)'", package[1]))
    require(attributes.get("name") == PACKAGE and "split" not in attributes, f"{apk}: wrong package or split APK")
    actual = "v" + attributes["versionName"]
    code = tag_code(actual)
    require(attributes["versionCode"] == str(code), f"{apk}: version name and code disagree")
    require(tag is None or actual == tag, f"{apk}: expected {tag}, found {actual}")
    require("application-debuggable" not in badging and not re.search(r"^uses-split:", badging, re.MULTILINE),
            f"{apk}: debuggable APK or requires a split")
    native = re.search(r"^native-code: (.*)$", badging, re.MULTILINE)
    if native:
        found = set(re.findall(r"'([^']+)'", native[1]))
        require(ABIS <= found or (abi is not None and found == {abi}), f"{apk}: incomplete native ABI coverage")
    with ZipFile(apk) as archive:
        dex = [name for name in archive.namelist() if re.fullmatch(r"classes(?:\d+)?\.dex", name)]
        require(any(re.search(rb'~~R8\{[^}]*"compilation-mode":"release"[^}]*\}', archive.read(name)) for name in dex),
                f"{apk}: release R8 marker missing")
    return actual, code


def apk_contents(path):
    # ZIP times and the outer APK signing block can vary between two builds of the same revision.
    with ZipFile(path) as archive:
        files = [entry for entry in archive.infolist() if not entry.is_dir()]
        require(len(files) == len({entry.filename for entry in files}), f"{path}: duplicate ZIP entries")
        return {entry.filename: hashlib.sha256(archive.read(entry)).digest() for entry in files}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--revision")
    parser.add_argument("--tag")
    parser.add_argument("--approved-main", help="Require the actual tag to point at the revision on this first-parent branch")
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--previous-apk", type=Path)
    parser.add_argument("--same-content", type=Path, help="Verify another signed APK has the same version and ZIP payload")
    parser.add_argument("--asset-name", action="store_true", help="Require the versioned GitHub asset filename")
    parser.add_argument("--assets-json", type=Path, help="Output of gh release view --json tagName,assets")
    parser.add_argument("--print-tag", action="store_true")
    parser.add_argument("--previous-release-file", type=Path, help="Print the newest earlier first-parent published tag from a list")
    args = parser.parse_args()
    tag = args.tag
    if args.revision:
        commit, expected = revision_tag(args.revision)
        require(tag is None or expected == tag, f"Tag {tag} disagrees with revision {expected}")
        tag = expected
        if args.approved_main:
            approved_revision(tag, commit, args.approved_main)
        if args.previous_release_file:
            print(previous_release(args.previous_release_file.read_text(encoding="utf-8").splitlines(), commit))
            return
    else:
        require(not (args.approved_main or args.previous_release_file), "A revision is required")
    if args.apk:
        tag, code = check_apk(args.apk, tag)
        if args.previous_apk:
            _, previous = check_apk(args.previous_apk)
            require(previous < code, f"Upgrade requires an earlier versionCode than {code}, got {previous}")
        if args.same_content:
            check_apk(args.same_content, tag)
            require(apk_contents(args.apk) == apk_contents(args.same_content), "Release APK payload differs")
        if args.asset_name:
            require(args.apk.name in asset_names(tag), "Incorrect asset filename")
    else:
        require(not (args.previous_apk or args.same_content or args.asset_name), "An APK is required")
    require(tag is not None, "An APK, revision or tag is required")
    tag_code(tag)
    if args.assets_json:
        validate_assets(json.loads(args.assets_json.read_text(encoding="utf-8-sig")), tag)
    print(tag if args.print_tag else f"Verified {tag}")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, BadZipFile, subprocess.CalledProcessError) as error:
        sys.exit(f"Release verification failed: {error}")
