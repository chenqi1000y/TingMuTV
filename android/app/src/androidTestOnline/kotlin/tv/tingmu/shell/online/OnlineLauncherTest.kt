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
            check(prefs.edit().putString("last_card", "douyin").commit())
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

    @Test fun parkedPreferenceCannotOpenHiddenProviderAndSettingsKeepsReturnTarget() {
        phase(Phase.COMPOSE_TEST_BODY)
        screen.onNodeWithText("红果剧场").assertIsDisplayed()
        screen.onNodeWithTag("onhome-douyin").assertDoesNotExist()
        verifyHomeFocus("hongguo")
        phase(Phase.HOME_FOCUS_VERIFIED)
        key(KeyEvent.KEYCODE_DPAD_RIGHT, first = true)
        verifyHomeFocus("hongguo")
        key(KeyEvent.KEYCODE_DPAD_UP)
        screen.onNodeWithTag("onhome-settings").assertIsFocused()
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        verifyHomeFocus("hongguo")
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        screen.onNodeWithText("检查当前网络").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BACK)
        verifyHomeFocus("hongguo")
    }
}
