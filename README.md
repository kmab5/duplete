# Duplete

Duplete is an Android app that finds every copy of a song on your phone, lets you hear two versions side by side, and removes the ones you don't want.

Downloads pile up: the MP3 you grabbed twice, the FLAC you found later, a live take with the same name. Duplete groups them, shows why they matched, suggests which to keep, and checks every file again before anything is removed.

<p>
  <img src="docs/assets/screens/quick-review-dark.png" alt="Quick review: two versions of a song, one kept and one marked for removal" width="240">
  <img src="docs/assets/screens/library-marked-dark.png" alt="Library tab with cleanup figures" width="240">
  <img src="docs/assets/screens/cleanup-preview-dark.png" alt="Cleanup preview grouped by what will happen to each file" width="240">
</p>

Website and browser demo: <https://kmab5.github.io/duplete/>

## Install

Download an APK from the [latest release](https://github.com/kmab5/duplete/releases/latest). Duplete needs Android 11 or later.

| File | For |
| --- | --- |
| `Duplete-vX.Y.Z-N.apk` | Any phone. Pick this one if you're unsure. |
| `Duplete-vX.Y.Z-N-arm64-v8a.apk` | Nearly every phone made since 2017 |
| `Duplete-vX.Y.Z-N-armeabi-v7a.apk` | Older 32-bit phones |
| `Duplete-vX.Y.Z-N-x86_64.apk` | Emulators and Intel Chromebooks |
| `Duplete-vX.Y.Z-N-x86.apk` | Older 32-bit emulators |

Every release is signed with the same certificate, so a newer APK installs over an older one and keeps your library, sources and choices.

## What it does

- **Scans** the music Android has indexed, plus any folders or files you add. Rescans reuse what they learned about unchanged files.
- **Groups versions of a song**: exact copies, re-encodes, remasters, covers and live takes. It reads embedded tags first and falls back to filenames, including messy ones. Each file shows the clues that put it in its group, and you can correct a group by hand.
- **Quick review** puts two versions face to face. Tap one to hear it, tap the other and playback carries on from the same moment. Keep or remove each, then move to the next group.
- **Suggests keepers.** *Keep best per take* keeps the strongest copy of each recording and leaves different performances alone. *Keep one per song* keeps a single file per group. Quality decides (lossless over lossy, then bitrate); the folder a file sits in never counts. Ties are left for you.
- **Cleans up carefully.** A preview lists what will go to Android's trash, what would be deleted permanently, and what can't be removed. Before removing a file, Duplete confirms it is unchanged since the scan and that a kept copy still exists. Permanent deletion needs its own confirmation.
- **Stays on the phone.** The app requests no internet permission.

## Build

You need JDK 17 and the Android SDK (platform 36, build tools 36.0.0).

```sh
./gradlew :app:assembleDebug          # debug APK
./gradlew :app:testReleaseUnitTest    # unit tests, including JVM renders of every screen
./gradlew :app:lintRelease
```

`testReleaseUnitTest` writes a PNG of each screen in both themes to `app/build/screens`.

Release builds are signed. Set `DUPLETE_KEYSTORE` and `DUPLETE_PASSWORD`, or put `duplete.p12` and `signing.properties` in `~/.duplete`, then run `./gradlew :app:assembleRelease`. Add `-Pduplete.abiSplits=true` to also build one APK per ABI.

## Project layout

| Path | Contents |
| --- | --- |
| `app/` | The single Kotlin and Jetpack Compose application module |
| `ci/` | Release verification, publishing and emulator test scripts |
| `.github/workflows/` | Checks on every push; emulator tests on `main`; releases on tags |
| `docs/` | The product website, served by GitHub Pages |

## Releases

Versions are tagged `vA.B.C-D`, where `D` is the first-parent commit count and the Android version code. Pushing a tag that points at a commit on `main` runs the checks and tests, builds the five signed APKs, verifies each one, and publishes them to GitHub Releases.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

Duplete is free software, released under the [GNU General Public License v3.0](LICENSE). The bundled Space Grotesk and Space Mono fonts are under the SIL Open Font License.
