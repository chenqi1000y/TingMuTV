package tv.tingmu.shell.online.ui.episodes

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.OnlineActivity

class OnlineEpisodePanelDeviceTest {
    @get:Rule val screen = createAndroidComposeRule<OnlineActivity>()
    private val scenario = requireNotNull(VerifiedEpisodeIndex.fromVerifiedMetadata(
        PlatformId.HONGGUO, "测试条目", listOf(29, 30, 31, 36).map(::EpisodeNumber),
    ))

    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun drawerUsesRealKeysAcrossGroupsAndBackRestoresTheOpener() {
        val picked = mutableListOf<Pair<VerifiedEpisodeIndex, EpisodeNumber>>()
        screen.runOnUiThread {
            screen.activity.setContent {
                MaterialTheme {
                    val opener = remember { FocusRequester() }
                    var show by remember { mutableStateOf(false) }
                    var shown by remember { mutableStateOf(false) }
                    var focusedOnce by remember { mutableStateOf(false) }
                    val input = LocalInputModeManager.current
                    val windowFocused = LocalWindowInfo.current.isWindowFocused
                    Box(Modifier.fillMaxSize().onGloballyPositioned { shown = it.size.width > 0 }) {
                        Text("打开选集", Modifier.focusRequester(opener).testTag("open-picker")
                            .clickable { show = true })
                        if (show) OnlineEpisodePanel(
                            index = scenario, placement = EpisodePanelPlacement.DRAWER,
                            highlightedEpisode = EpisodeNumber(30), onEpisodeChosen = { index, number -> picked += index to number },
                            onDismiss = { show = false },
                        )
                    }
                    LaunchedEffect(windowFocused, shown) {
                        if (windowFocused && shown && !focusedOnce) {
                            input.requestInputMode(InputMode.Keyboard)
                            opener.requestFocus()
                            focusedOnce = true
                        }
                    }
                }
            }
        }
        screen.onNodeWithTag("open-picker").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithTag("episode-number-30").assertIsFocused()
        // No wait/Compose-idle between Right and confirmation at the group boundary.
        // Depending on frame timing the fresh group may accept 31 or still be unsettled,
        // but the old group's 30 must never dispatch.
        val device = InstrumentationRegistry.getInstrumentation()
        device.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        device.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithTag("episode-number-31").assertIsFocused()
        screen.onNodeWithTag("episode-number-32").assertDoesNotExist()
        screen.runOnIdle {
            assertTrue(picked.all { (index, episode) -> index === scenario && episode == EpisodeNumber(31) })
            picked.clear()
        }
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.runOnIdle {
            assertEquals(EpisodeNumber(31), picked.single().second)
            assertSame(scenario, picked.single().first)
        }
        key(KeyEvent.KEYCODE_BACK)
        screen.onNodeWithTag("episode-close").assertDoesNotExist()
        screen.onNodeWithTag("open-picker").assertIsFocused()
    }

    @Test fun absentMetadataIsEmptyAndOmittedActionDisablesEpisodes() {
        mount(null)
        screen.onNodeWithText("暂无经验证的选集数据").assertIsDisplayed()
        screen.onNodeWithTag("episode-close").assertIsFocused()

        mount(scenario)
        screen.onNodeWithTag("episode-group-1").assertIsFocused()
        screen.onNodeWithTag("episode-number-30").assertIsNotEnabled()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        screen.onNodeWithTag("episode-group-1").assertIsFocused()
    }

    private fun mount(index: VerifiedEpisodeIndex?) = screen.runOnUiThread {
        screen.activity.setContent {
            MaterialTheme { OnlineEpisodePanel(index = index, onDismiss = {}) }
        }
    }

    private fun key(code: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        screen.waitForIdle()
    }
}
