# Contributing to Duplete

Thanks for helping. Bug reports, format quirks, matching mistakes and code are all welcome.

## Reporting a problem

Open an [issue](https://github.com/kmab5/duplete/issues) with:

- your phone model and Android version, and the Duplete version from **settings → about**
- what you did, what you expected and what happened
- for a matching mistake: the filenames and tags involved, with anything personal changed
- for a file that won't play or can't be cleaned up: its extension and the exact message shown

Please don't attach your music or screenshots of a personal library you'd rather keep private.

## Setting up

You need JDK 17 and the Android SDK with platform 36 and build tools 36.0.0.

```sh
git clone https://github.com/kmab5/duplete.git
cd duplete
./gradlew :app:assembleDebug
```

Debug builds need no signing key. Release signing is only needed by the maintainer.

## Making a change

1. Branch from `dev`. `main` only receives approved, tested revisions.
2. Keep each commit small and focused, with a [Conventional Commit](https://www.conventionalcommits.org/) subject such as `fix: skip trashed rows when rechecking a keeper` or `feat: filter groups by format`.
3. Add or update tests. Reproduce a reported bug with a synthetic case where you can: invented filenames and tags, never real library data.
4. Run the checks before opening a pull request:

   ```sh
   ./gradlew :app:testReleaseUnitTest :app:lintRelease
   python3 -m unittest discover -s ci -p 'test_*release.py'
   ```

5. Open the pull request against `dev` and say what you changed, why, and how you tested it. Mention anything you could not test, such as behaviour on a particular phone.

## What to keep in mind

- **Deleting files is the risky part.** Any change near cleanup must keep the rule that a file is rechecked against the scan, and its kept copy confirmed, immediately before it is removed. When a check can't be made, skip the file and say why.
- **Folder never ranks quality.** Keeper suggestions compare format, bitrate and proof of identical bytes, not where a file lives.
- **No network.** Duplete has no internet permission and should not gain one.
- **Interface.** New screens use the tokens in `Theme.kt` and the pieces in `Components.kt`: filled panels separated by space, pill buttons, lowercase headings and labels, and the semantic colours (purple active, green keep, amber open decision, red remove). State changes animate, and reduced-motion settings are respected.
- **Screens are reviewable on the JVM.** `:app:testReleaseUnitTest` renders every screen to `app/build/screens`. If you add a screen, add it to `ScreenRenderTest` and attach the renders to your pull request.
- **Keep the repository clean.** Don't commit APKs, keystores, local settings, logs or personal audio.

## Website

The site in `docs/` is plain HTML, CSS and JavaScript with no build step. Open `docs/index.html` in a browser to preview it. It follows the same palette and fonts as the app.

## License

By contributing you agree that your work is released under the [GNU General Public License v3.0](LICENSE), the same license as the project.
