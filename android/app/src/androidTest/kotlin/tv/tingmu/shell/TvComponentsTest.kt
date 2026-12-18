package tv.tingmu.shell

import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

/** Device test source. Do not count as passed unless run on a device. */
class TvComponentsTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()
    private fun key(code: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        screen.waitForIdle()
    }

    @Test fun settingsReturnsToRightCardAndTheLoginPreviewNeverShowsACode() {
        screen.onAllNodes(hasClickAction()).assertCountEquals(3)
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_UP)
        screen.onNodeWithText("设置").assertIsFocused()
        screen.onNodeWithText("当前：抖音短剧", substring = true).assertIsDisplayed()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        screen.onNodeWithText("抖音短剧").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("返回").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("当前设备暂不支持扫码登录").assertIsDisplayed()
        screen.onNodeWithText("无官方网页 · 演示占位").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        screen.onNodeWithText("设置 · 离线演示").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        screen.onNodeWithText("抖音短剧").assertIsFocused()
        screen.onAllNodesWithText("已锁定", useUnmergedTree = true).assertCountEquals(2)
    }
}
