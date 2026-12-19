package tv.tingmu.shell.online.ui

import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.MaterialTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.OnlineActivity

class OnlineHomeDeviceTest {
    @get:Rule val screen = createAndroidComposeRule<OnlineActivity>()

    @Test fun homeHasThreeActionsAndFirstRealRightMovesFromHongguoToDouyin() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val opened = mutableListOf<PlatformId>()
        var settingsOpened = 0
        // Mount only the component under test. No service access, persisted preference, or
        // direct focus injection. OnlineLauncherTest separately covers the actual entry.
        instrument.setInTouchMode(true)
        screen.runOnUiThread {
            screen.activity.setContent {
                MaterialTheme {
                    var card by remember { mutableStateOf(PlatformId.HONGGUO) }
                    OnlineHome(card, "09:30", { card = it }, { opened += it }, { settingsOpened++ })
                }
            }
        }
        val left = screen.onNodeWithTag("onhome-${PlatformId.HONGGUO.id}")
        val right = screen.onNodeWithTag("onhome-${PlatformId.DOUYIN.id}")
        val settings = screen.onNodeWithTag("onhome-settings")
        screen.onAllNodes(hasClickAction()).assertCountEquals(3)
        left.assertIsFocused()

        fun key(code: Int) {
            instrument.sendKeyDownUpSync(code)
            screen.waitForIdle()
        }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        right.assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        key(KeyEvent.KEYCODE_DPAD_UP)
        settings.assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        right.assertIsFocused()
        screen.runOnIdle {
            assertEquals(listOf(PlatformId.DOUYIN), opened)
            assertEquals(1, settingsOpened)
        }
    }
}
