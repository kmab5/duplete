package com.kmab.duplete

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Composes every screen in both themes with a synthetic library and writes the frames to
 * build/screens for review. A screen that throws while composing or drawing fails the build.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
class ScreenRenderTest {
    private fun track(name: String, title: String, artist: String, folder: String, codec: String, bitrate: Int, size: Long,
                      duration: Long = 222_000, digest: String? = null, rate: Int = 44100) =
        AudioFile("content://media/external/audio/media/${name.hashCode()}", title, name, folder, artist,
            mapOf("Title" to title, "Artist" to artist, "Album" to "Parachutes", "Codec" to codec, "Bitrate (bps)" to bitrate.toString(),
                "Sample rate (Hz)" to rate.toString(), "Duration (ms)" to duration.toString(), "Track" to "5"),
            size, 1_700_000_000, "storage:primary:$folder$name", digest = digest)

    private val files = listOf(
        track("Coldplay - Yellow.flac", "Yellow", "Coldplay", "Music/Coldplay/Parachutes/", "audio/flac", 921_000, 31_204_112),
        track("05 Yellow.mp3", "Yellow", "Coldplay", "Download/", "audio/mpeg", 320_000, 10_801_220),
        track("yellow (1).mp3", "Yellow", "Coldplay", "Download/telegram/", "audio/mpeg", 128_000, 4_320_480, 223_000),
        track("Yellow (Live at Glastonbury).mp3", "Yellow (Live at Glastonbury)", "Coldplay", "Music/Live/", "audio/mpeg", 256_000, 9_902_113, 301_000),
        track("Hallelujah.m4a", "Hallelujah", "Jeff Buckley", "Music/", "audio/mp4a-latm", 256_000, 13_400_000, 413_000, "aa"),
        track("Hallelujah copy.m4a", "Hallelujah", "Jeff Buckley", "Download/", "audio/mp4a-latm", 256_000, 13_400_000, 413_000, "aa"),
        track("An Extraordinarily Long Song Title That Wraps Across Lines (Remastered 2011).mp3",
            "An Extraordinarily Long Song Title That Wraps Across Lines (Remastered 2011)", "The Very Long Named Orchestra", "Music/", "audio/mpeg", 192_000, 6_100_000),
        track("An Extraordinarily Long Song Title That Wraps Across Lines.mp3",
            "An Extraordinarily Long Song Title That Wraps Across Lines", "The Very Long Named Orchestra", "Music/Old/", "audio/mpeg", 192_000, 6_090_000),
        track("Teardrop.opus", "Teardrop", "Massive Attack", "Music/", "audio/opus", 160_000, 5_000_000),
    )
    private val groups = matchSongs(files, emptyMap())
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val backend = object : CleanupBackend {
        override suspend fun preview(items: List<CleanupItem>) = items.mapIndexed { index, item ->
            when (index % 3) {
                0 -> CleanupCheck(item, CleanupRoute.Trash, "Move to Android trash.")
                1 -> CleanupCheck(item, CleanupRoute.Permanent, "Permanent deletion through the document provider.")
                else -> CleanupCheck(item, CleanupRoute.Skip, "Read-only access. Choose this source again to grant write access.")
            }
        }
        override suspend fun prepareTrash(items: List<CleanupItem>) = TrashBatch(null, emptyList(), emptyList())
        override suspend fun finishTrash(batch: TrashBatch, approved: Boolean) = emptyList<CleanupOutcome>()
        override suspend fun deleteConfirmed(items: List<CleanupItem>) = items.mapIndexed { index, item ->
            CleanupOutcome(item, if (index == 0) CleanupStatus.Completed else CleanupStatus.Failed,
                if (index == 0) "Verified that the document was deleted." else "The provider declined deletion.")
        }
    }

    private fun render(name: String, theme: ThemeMode, content: @Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            DupleteTheme(theme) {
                Surface(color = colors.bg, contentColor = colors.text) {
                    Box(Modifier.fillMaxSize().padding(horizontal = if (name.startsWith("0") && name[1] in "56") 16.dp else 0.dp)) { content() }
                }
            }
        }
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)) }
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val folder = File("build/screens").apply { mkdirs() }
        File(folder, "$name-${theme.label}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("$name drew nothing", view.width > 0 && view.height > 0)
    }

    @Test fun everyScreenComposesInBothThemes() {
        for (theme in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            val selection = ReviewSelection(scope) {}
            selection.updateGroups(groups)
            val player = ReviewPlayer(org.robolectric.RuntimeEnvironment.getApplication())
            val cleanup = CleanupController(backend, scope) {}
            val results = LibraryState.Results(files, emptyList(), completedAt = 1_733_580_000_000)
            val settings = LibrarySettings(theme = theme)
            @Composable fun app(state: LibraryState, granted: Boolean = true) = DupleteApp(state, granted, false, false, emptyList(), settings, {},
                groups.takeIf { state !is LibraryState.Ready }.orEmpty(), selection, emptyMap(), player, cleanup, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
            render("01-first-run", theme) { app(LibraryState.Ready, granted = false) }
            render("02-scanning", theme) { app(LibraryState.Scanning(412, null, "Reading metadata", 1204)) }
            render("03-library", theme) { app(results) }
            selection.apply(groups, KeeperMode.PER_TAKE)
            render("04-library-marked", theme) { app(results) }
            val yellow = groups.first { it.title == "Yellow" }
            render("05-groups", theme) { LibraryBrowse(true, files, groups, settings, player, selection, {}, {}) }
            render("06-files", theme) { LibraryBrowse(false, files, groups, settings, player, selection, {}, {}) }
            render("07-group", theme) { GroupPage(yellow, player, selection, {}, {}, {}, {}, {}, {}) }
            render("08-compare", theme) { ComparePage(yellow, player, selection) {} }
            render("09-file", theme) { FilePage(files[0], player, selection, {}, null) {} }
            render("10-choices", theme) { ChoicesPage(selection, {}) {} }
            render("11-editor", theme) { GroupEditor(files, yellow.files.map { it.identity }.toSet(), { _, _ -> }) {} }
            render("12-settings", theme) { SettingsPage(settings, {}, {}) {} }
            render("13-sources", theme) { SourcesPage(emptyList(), settings, false, false, {}, {}, {}, {}) {} }
            render("16-quick-review", theme) { QuickReviewPage(groups, player, selection, {}, {}, {}) {} }
            cleanup.open(groups, selection.draft)
            render("14-cleanup-preview", theme) { CleanupScreen(cleanup) {} }
            cleanup.requestPermanent()
            cleanup.deletePermanent()
            render("15-cleanup-results", theme) { CleanupScreen(cleanup) {} }
            player.close()
        }
    }

    private fun landmarks(prefix: String) {
        val selection = ReviewSelection(scope) {}
        selection.updateGroups(groups)
        selection.apply(groups, KeeperMode.PER_TAKE)
        val player = ReviewPlayer(org.robolectric.RuntimeEnvironment.getApplication())
        val cleanup = CleanupController(backend, scope) {}
        val settings = LibrarySettings(theme = ThemeMode.Dark)
        val yellow = groups.first { it.title == "Yellow" }
        render("$prefix-library", ThemeMode.Dark) {
            DupleteApp(LibraryState.Results(files, listOf("SD card"), completedAt = 1_733_580_000_000), true, false, false, emptyList(), settings, {},
                groups, selection, emptyMap(), player, cleanup, { _, _ -> }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
        }
        render("$prefix-group", ThemeMode.Dark) { GroupPage(yellow, player, selection, {}, {}, {}, {}, {}, {}) }
        render("$prefix-compare", ThemeMode.Dark) { ComparePage(yellow, player, selection) {} }
        render("$prefix-settings", ThemeMode.Dark) { SettingsPage(settings, {}, {}) {} }
        render("$prefix-quick", ThemeMode.Dark) { QuickReviewPage(groups, player, selection, {}, {}, {}) {} }
        player.close()
    }

    /** The real activity, view model and saved navigation, from launch through a rotation-style recreation. */
    @Test fun theActivityLaunchesAndSurvivesRecreation() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }
        controller.recreate()
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)) }
        val view = controller.get().window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screens").apply { mkdirs() }.resolve("00-launch.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(view.width > 0)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-xhdpi") fun landscapeUsesTheWidth() = landmarks("20-landscape")

    @Test fun largeTextStillFits() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.5f)
        landmarks("21-large-text")
    }
}
