package tv.tingmu.shell.online

import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class OnlineLauncherTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    @get:Rule(order = 0) val coldStart = object : ExternalResource() {
        private var old: String? = null
        private val prefs get() = instrumentation.targetContext.getSharedPreferences("online-home", 0)
        override fun before() {
            old = prefs.getString("last_card", null)
            check(prefs.edit().remove("last_card").commit())
            instrumentation.setInTouchMode(true)
        }
        override fun after() {
            check(prefs.edit().putString("last_card", old).commit())
        }
    }
    @get:Rule(order = 1) val screen = createAndroidComposeRule<OnlineActivity>()
    private fun key(key: Int) { instrumentation.sendKeyDownUpSync(key); screen.waitForIdle() }

    private fun verifyHomeFocus(platform: String) {
        // Observe Compose's actual focus after the window/layout settles, without a priming key.
        val focused = hasTestTag("onhome-$platform") and isFocused()
        screen.waitUntil(timeoutMillis = 5_000) {
            screen.onAllNodes(focused).fetchSemanticsNodes().size == 1
        }
    }

    @Test fun firstRealDpadRightChoosesDouyinAndBackRestoresFocusWithoutGuestContent() {
        screen.onNodeWithText("选择短剧平台").assertIsDisplayed()
        verifyHomeFocus("hongguo")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        verifyHomeFocus("douyin")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("扫码登录抖音短剧").assertIsDisplayed()
        screen.onNodeWithText("尚无经过验证的官方扫码入口").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        verifyHomeFocus("douyin")
        key(KeyEvent.KEYCODE_DPAD_UP)
        screen.onNodeWithTag("onhome-settings").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("检查当前网络").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        verifyHomeFocus("douyin")
    }

    @Test fun explicitDpadActionReportsDeviceCapabilityButDoesNotOpenLogin() {
        verifyHomeFocus("hongguo")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("扫码登录红果短剧").assertIsDisplayed()
        screen.onNodeWithText("尚未检查本机站点隔离。").assertIsDisplayed()
        screen.onNodeWithText("返回").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        screen.onNodeWithText("检查站点隔离").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        val terminal = listOf("已验证独立 WebView 配置；这不是扫码授权。",
            "此设备不支持独立 WebView 配置，观看仍锁定。",
            "此站点配置正忙，请稍后重试。",
            "未能验证独立 WebView 配置，观看仍锁定。")
            .map { hasText(it) }.reduce { a, b -> a or b }
        screen.waitUntil(timeoutMillis = 10_000) {
            screen.onAllNodes(terminal).fetchSemanticsNodes().size == 1
        }
        screen.onNode(terminal).assertIsDisplayed()
        screen.onNodeWithText("尚无经过验证的官方扫码入口").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        verifyHomeFocus("hongguo")
    }
}
