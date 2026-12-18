package tv.tingmu.shell

import android.view.KeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Device test source. Do not count as passed unless run on a device. */
class TvComponentsTest {
    @get:Rule(order = 0) val clean = CleanCardPreference()
    @get:Rule(order = 1) val screen = createAndroidComposeRule<MainActivity>()
    private fun key(code: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        screen.waitForIdle()
    }

    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun focusedChoicesShowVisibleMintOutline() {
        key(KeyEvent.KEYCODE_DPAD_UP)
        assertMintOutline("设置")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertMintOutline("返回")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertMintOutline("返回")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertMintOutline("刷新")
    }

    private fun assertMintOutline(label: String) {
        val control = screen.onNode(hasText(label) and hasClickAction()).assertIsFocused()
        val pixels = control.captureToImage().toPixelMap()
        val x = pixels.width / 2
        val mint = Color(0xFF63F5CE)
        fun near(a: Color, b: Color) =
            abs(a.red - b.red) < .08f && abs(a.green - b.green) < .08f && abs(a.blue - b.blue) < .08f

        assertTrue("$label: mint top edge", near(pixels[x, 1], mint))
        assertTrue("$label: separate dark gap below the outline",
            (2 until pixels.height / 5).any { y -> near(pixels[x, y], Color(0xFF04191E)) })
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
