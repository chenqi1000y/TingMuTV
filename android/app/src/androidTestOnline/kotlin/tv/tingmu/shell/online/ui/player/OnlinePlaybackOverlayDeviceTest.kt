package tv.tingmu.shell.online.ui.player

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.MaterialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.OnlineActivity
import tv.tingmu.shell.viewer.SurfaceId

class OnlinePlaybackOverlayDeviceTest {
    @get:Rule val screen = createAndroidComposeRule<OnlineActivity>()

    @Test fun noAuthorityNoOverlayAndNoFabricatedTime() {
        mount()
        screen.onNodeWithTag("player-close").assertDoesNotExist()
        screen.onNodeWithTag("player-time").assertDoesNotExist()
        screen.onNodeWithTag("player-progress").assertDoesNotExist()
    }

    @Test fun dpadSkipsUnavailableNextAndSpeedDoesNotUpdateOptimistically() {
        val playback = PlaybackPublication(
            PlaybackItem(SurfaceId(), PlatformId.DOUYIN), PlaybackPhase.PLAYING,
            timing = PlaybackTiming(11_000, 60_000), canPause = true, canSelectEpisode = true,
            currentSpeedPercentage = 100, supportedSpeedPercentages = listOf(100, 150),
        )
        val intents = mutableListOf<PlaybackControl>()
        val owner = object : PlaybackOverlayOwner {
            override fun currentPublication() = playback
            override fun request(publication: PlaybackPublication, command: PlaybackControl) { intents += command }
        }
        mount(playback, owner)
        screen.onNodeWithTag("player-transport").assertIsFocused()
        screen.onNodeWithText("00:11 / 01:00").assertIsDisplayed()
        screen.onNodeWithTag("player-next").assertIsNotEnabled()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        screen.onNodeWithTag("player-episodes").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        screen.onNodeWithTag("player-speed").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("1 倍速").assertIsDisplayed()
        screen.runOnIdle { assertEquals(listOf(PlaybackControl.Speed(150)), intents) }
    }

    private fun mount(publication: PlaybackPublication? = null, owner: PlaybackOverlayOwner? = null) {
        screen.runOnUiThread {
            screen.activity.setContent { MaterialTheme { OnlinePlaybackOverlay(publication, owner) {} } }
        }
    }

    private fun key(code: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        screen.waitForIdle()
    }
}
