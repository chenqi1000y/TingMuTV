package tv.tingmu.shell.online

import android.os.Bundle
import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

class OnlineLauncherTest {
    private enum class Phase {
        COLD_RULE_ENTERED,
        SCENARIO_HANDOFF,
        COMPOSE_TEST_BODY,
        HOME_FOCUS_VERIFIED,
        FIRST_DPAD_DISPATCH,
        FIRST_DPAD_IDLE_WAIT,
        FIRST_DPAD_IDLE_COMPLETE,
    }

    private fun phase(reached: Phase) {
        // Optional telemetry only; it must not change the result, inputs or timeouts of a test.
        val token = InstrumentationRegistry.getArguments().getString("tingmuPhaseToken") ?: return
        if (!Regex("[0-9a-f]{32}").matches(token)) return
        try {
            instrumentation.sendStatus(42, Bundle().apply {
                putString("tingmu.phase", reached.name)
                putString("tingmu.token", token)
            })
        } catch (_: RuntimeException) {
            // A missing diagnostic must not turn into (or hide) a test result.
        }
    }

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    @get:Rule(order = 0) val coldStart = object : ExternalResource() {
        private var old: String? = null
        private val prefs get() = instrumentation.targetContext.getSharedPreferences("online-home", 0)
        override fun before() {
            phase(Phase.COLD_RULE_ENTERED)
            old = prefs.getString("last_card", null)
            check(prefs.edit().remove("last_card").commit())
            instrumentation.setInTouchMode(true)
            phase(Phase.SCENARIO_HANDOFF)
        }
        override fun after() {
            check(prefs.edit().putString("last_card", old).commit())
        }
    }
    @get:Rule(order = 1) val screen = createAndroidComposeRule<OnlineActivity>()
    private fun key(key: Int, first: Boolean = false) {
        if (first) phase(Phase.FIRST_DPAD_DISPATCH)
        instrumentation.sendKeyDownUpSync(key)
        if (first) phase(Phase.FIRST_DPAD_IDLE_WAIT)
        screen.waitForIdle()
        if (first) phase(Phase.FIRST_DPAD_IDLE_COMPLETE)
    }

    private fun verifyHomeFocus(platform: String) {
        // Observe Compose's actual focus after the window/layout settles, without a priming key.
        val focused = hasTestTag("onhome-$platform") and isFocused()
        screen.waitUntil(timeoutMillis = 5_000) {
            screen.onAllNodes(focused).fetchSemanticsNodes().size == 1
        }
    }

    @Test fun firstRealDpadRightChoosesDouyinAndBackRestoresFocusWithoutGuestContent() {
        phase(Phase.COMPOSE_TEST_BODY)
        screen.onNodeWithText("选择短剧平台").assertIsDisplayed()
        verifyHomeFocus("hongguo")
        phase(Phase.HOME_FOCUS_VERIFIED)
        key(KeyEvent.KEYCODE_DPAD_RIGHT, first = true)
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
        phase(Phase.COMPOSE_TEST_BODY)
        verifyHomeFocus("hongguo")
        phase(Phase.HOME_FOCUS_VERIFIED)
        key(KeyEvent.KEYCODE_DPAD_CENTER, first = true)
        screen.onNodeWithText("红果短剧登录检查").assertIsDisplayed()
        screen.onNodeWithText("重查官网连接").assertIsDisplayed()
        screen.onNodeWithText("尚未检查本机站点隔离。").assertIsDisplayed()
        screen.onNodeWithText("检查本机支持").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_UP)
        screen.onNodeWithText("返回").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        screen.onNodeWithText("检查本机支持").assertIsFocused()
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
        screen.onNodeWithText("暂时无需用手机扫码").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        verifyHomeFocus("hongguo")

        key(KeyEvent.KEYCODE_DPAD_UP)
        screen.onNodeWithTag("onhome-settings").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("返回").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        val refresh = screen.onNodeWithText("检查当前网络")
        refresh.assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        refresh.assertIsFocused()
        screen.onNodeWithText("上次手动检查：", substring = true).assertIsDisplayed()
        screen.onNode(hasText("已检测到联网能力；这不代表官网可达。", substring = true) or
            hasText("未检测到可用网络。", substring = true)).assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        verifyHomeFocus("hongguo")
    }
}
