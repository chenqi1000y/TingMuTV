package tv.tingmu.shell.online.ui

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tv.tingmu.shell.online.OnlineActivity
import tv.tingmu.shell.online.playback.HongguoBrowseState
import tv.tingmu.shell.online.playback.LibraryFocus
import tv.tingmu.shell.online.playback.RailContent
import tv.tingmu.shell.online.playback.HongguoEpisode
import tv.tingmu.shell.online.playback.HongguoLibrary
import tv.tingmu.shell.online.playback.HongguoWork
import tv.tingmu.shell.online.ui.episodes.EpisodeNumber
import tv.tingmu.shell.online.ui.episodes.OnlineEpisodePanel

/** Component fixture only. Uses .invalid and never connects to the auth or media adapter. */
class HongguoLibraryDeviceTest {
    @get:Rule val screen = createAndroidComposeRule<OnlineActivity>()

    @Test fun detailUsesVerifiedNumberAndBackRestoresOriginCard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val work = HongguoWork("sample_a", "界面测试专用", listOf(
            HongguoEpisode("part_1", EpisodeNumber(1), URI.create("https://tv-playback.invalid/1")),
            HongguoEpisode("part_31", EpisodeNumber(31), URI.create("https://tv-playback.invalid/31")),
        ))
        val picked = arrayListOf<EpisodeNumber>()
        val browse = HongguoBrowseState().apply {
            focused(RailContent.CATALOG, LibraryFocus.Work(work.id))
        }
        instrumentation.setInTouchMode(false)
        screen.runOnUiThread {
            screen.activity.setContent {
                MaterialTheme {
                    var detail by remember { mutableStateOf(false) }
                    HongguoLibrary(listOf(work), browse, setOf(work.id), active = !detail,
                        choose = { if (it === work) detail = true }, back = {})
                    if (detail) OnlineEpisodePanel(index = work.index, highlightedEpisode = EpisodeNumber(31),
                        onEpisodeChosen = { it, episode -> if (it === work.index) picked += episode },
                        onDismiss = { detail = false }, showPrimaryAction = true)
                }
            }
        }
        fun key(c: Int) { instrumentation.sendKeyDownUpSync(c); screen.waitForIdle() }
        val tile = screen.onNodeWithTag("hongguo-title-sample_a")
        tile.assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        screen.onNodeWithTag("hongguo-rail-catalog").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        tile.assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithTag("episode-primary").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.runOnIdle { assertEquals(listOf(EpisodeNumber(31)), picked) }
        key(KeyEvent.KEYCODE_BACK)
        tile.assertIsFocused()
    }

    private enum class Scene { LIBRARY, DETAIL, WATCH }

    @Test fun continueShelfRestoresScrollAndCardAfterPlayerUnmountsIt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val works = (1..35).map { i ->
            HongguoWork("test_$i", "界面测试作品 $i", listOf(
                HongguoEpisode("part_1", EpisodeNumber(1), URI.create("https://tv-playback.invalid/$i/1")),
            ))
        }
        val wanted = works[22]
        val recent = works.mapTo(mutableSetOf()) { it.id }
        val state = HongguoBrowseState().apply {
            open(RailContent.CONTINUE)
            focused(RailContent.CONTINUE, LibraryFocus.Work(wanted.id))
        }
        var scene by mutableStateOf(Scene.LIBRARY)
        instrumentation.setInTouchMode(false)
        screen.runOnUiThread {
            screen.activity.setContent {
                MaterialTheme {
                    if (scene == Scene.WATCH) Text("播放器占位，仅真机组件测试")
                    else {
                        HongguoLibrary(works, state, recent, active = scene == Scene.LIBRARY,
                            choose = { if (it === wanted) scene = Scene.DETAIL }, back = {})
                        if (scene == Scene.DETAIL) OnlineEpisodePanel(index = wanted.index,
                            onEpisodeChosen = { index, _ -> if (index === wanted.index) scene = Scene.WATCH },
                            onDismiss = { scene = Scene.LIBRARY }, showPrimaryAction = true)
                    }
                }
            }
        }

        fun key(c: Int) { instrumentation.sendKeyDownUpSync(c); screen.waitForIdle() }
        fun scroll() = state.grid(RailContent.CONTINUE).let { it.firstVisibleItemIndex to it.firstVisibleItemScrollOffset }
        val title = screen.onNodeWithTag("hongguo-title-${wanted.id}")
        title.assertIsFocused()
        val before = screen.runOnIdle { scroll().also { check(it.first > 0) } }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithTag("episode-primary").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("播放器占位，仅真机组件测试").assertExists()
        title.assertDoesNotExist()

        screen.runOnUiThread { scene = Scene.DETAIL } // native Back from player, then from detail
        screen.onNodeWithTag("episode-primary").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        title.assertIsFocused()
        screen.runOnIdle {
            assertEquals(RailContent.CONTINUE, state.section)
            assertEquals(before, scroll())
            assertEquals(0, state.grid(RailContent.CATALOG).firstVisibleItemIndex)
            val newSession = HongguoBrowseState()
            assertEquals(RailContent.CATALOG, newSession.section)
            assertEquals(LibraryFocus.Hero, newSession.focus(RailContent.CONTINUE))
            assertEquals(0, newSession.grid(RailContent.CONTINUE).firstVisibleItemIndex)
        }
    }

}
