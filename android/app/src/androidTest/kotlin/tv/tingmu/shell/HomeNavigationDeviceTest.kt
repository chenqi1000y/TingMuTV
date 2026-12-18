package tv.tingmu.shell

import android.view.KeyEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource

/** Cold-start tests must not inherit another run's selection. Restore the test app's user preference. */
class CleanCardPreference : ExternalResource() {
    private val pref by lazy {
        InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences("home", 0)
    }
    private var prior: String? = null
    override fun before() {
        prior = pref.all["last_card"] as? String
        check(pref.edit().remove("last_card").commit())
    }
    override fun after() {
        check(pref.edit().putString("last_card", prior).commit())
    }
}

/** Device test source, not host-side evidence. No account or network needed. */
class HomeNavigationDeviceTest {
    @get:Rule(order = 0) val clean = CleanCardPreference()
    @get:Rule(order = 1) val screen = createAndroidComposeRule<MainActivity>()

    private fun key(code: Int) {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(code)
        screen.waitForIdle()
    }

    @Test fun updatesShowsUnconfiguredAndBackRestoresItsButton() {
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        repeat(3) { key(KeyEvent.KEYCODE_DPAD_LEFT) }
        screen.onNodeWithText("应用更新").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("更新服务尚未配置").assertIsDisplayed()
        screen.onNodeWithText("返回设置").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("应用更新").assertIsFocused()
    }

    @Test fun platformSettingsIsReachableByDpadAndReturnsToTheSelectedCard() {
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("返回").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        screen.onNodeWithText("查看登录面板").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        screen.onNodeWithText("平台设置").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("每个平台单独退出和管理广告屏蔽").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        screen.onNodeWithText("设置 · 离线演示").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        screen.onNodeWithText("抖音短剧").assertIsFocused()
    }

    @Test fun rightCardLoginReturnsInPlaceAndExitDefaultsToCancel() {
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("扫码登录抖音短剧").assertIsDisplayed()
        screen.onNodeWithText("当前设备暂不支持扫码登录").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        screen.onNodeWithText("抖音短剧").assertIsFocused()
        key(KeyEvent.KEYCODE_BACK)
        screen.onNodeWithText("取消").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("抖音短剧").assertIsFocused()
        screen.activityRule.scenario.recreate()
        screen.waitForIdle()
        screen.onNodeWithText("抖音短剧").assertIsFocused()
        screen.onAllNodesWithText("已锁定", useUnmergedTree = true).assertCountEquals(2)
    }
}
