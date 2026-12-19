package tv.tingmu.shell.online.ui

import android.os.Build
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.test.platform.app.InstrumentationRegistry
import androidx.tv.material3.MaterialTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.OnlinePhase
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
                    OnlineHome(card, "09:30", { card = it }, { opened += it }, { settingsOpened++ }, phase = OnlinePhase.BOTH)
                }
            }
        }
        val left = screen.onNodeWithTag("onhome-${PlatformId.HONGGUO.id}")
        val right = screen.onNodeWithTag("onhome-${PlatformId.DOUYIN.id}")
        val settings = screen.onNodeWithTag("onhome-settings")
        screen.onAllNodes(hasClickAction()).assertCountEquals(3)
        val originalLeft = left.assertIsFocused().fetchSemanticsNode().boundsInRoot
        val originalRight = right.fetchSemanticsNode().boundsInRoot
        if (Build.VERSION.SDK_INT >= 26) assertOuterRing(left, right)

        fun key(code: Int) {
            instrument.sendKeyDownUpSync(code)
            screen.waitForIdle()
        }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(originalLeft, left.fetchSemanticsNode().boundsInRoot)
        assertEquals(originalRight, right.assertIsFocused().fetchSemanticsNode().boundsInRoot)
        if (Build.VERSION.SDK_INT >= 26) assertOuterRing(right, left)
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
    private fun assertOuterRing(
        focused: SemanticsNodeInteraction, unfocused: SemanticsNodeInteraction,
    ) {
        val stage = screen.onNodeWithTag("onhome-stage")
        val frame = stage.fetchSemanticsNode().boundsInRoot
        val pixels = stage.captureToImage().toPixelMap()
        val scale = frame.width / HomeCardGeometry.SCREEN_WIDTH
        fun nearMint(c: Color) =
            abs(c.red - .435f) < .10f && abs(c.green - .98f) < .10f && abs(c.blue - .84f) < .10f
        fun hasOuterFocusColor(target: SemanticsNodeInteraction): Boolean {
            val card = target.fetchSemanticsNode().boundsInRoot
            // One sample midway along the exterior stroke; never search other UI/scene pixels.
            val x = (card.center.x - frame.left).roundToInt()
            val y = (card.top - frame.top).roundToInt() -
                (HomeCardGeometry.FOCUS_STROKE * scale * .5f).roundToInt().coerceAtLeast(1)
            return nearMint(pixels[x, y])
        }
        assertTrue(hasOuterFocusColor(focused))
        assertFalse(hasOuterFocusColor(unfocused))
    }
}
