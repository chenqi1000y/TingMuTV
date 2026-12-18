package tv.tingmu.shell

import android.view.KeyEvent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class TvEntryTest {
    @get:Rule(order = 0) val clean = CleanCardPreference()
    @get:Rule(order = 1) val screen = createAndroidComposeRule<MainActivity>()

    @Test fun actualTvEntryStartsLockedAndDpadSelectsOnlyTheOtherPlatform() {
        screen.onNodeWithText("厅幕 TV  /  离线演示").assertIsDisplayed()
        screen.onAllNodesWithText("已锁定", useUnmergedTree = true).assertCountEquals(2)
        screen.onNodeWithText("当前：红果短剧", substring = true).assertIsDisplayed()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT)
        screen.waitForIdle()
        screen.onNodeWithText("当前：抖音短剧", substring = true).assertIsDisplayed()
        screen.onAllNodesWithText("已锁定", useUnmergedTree = true).assertCountEquals(2)
    }
}
