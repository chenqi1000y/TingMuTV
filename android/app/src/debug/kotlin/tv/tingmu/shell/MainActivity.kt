package tv.tingmu.shell

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay
import tv.tingmu.shell.settings.AndroidAdPreferences
import tv.tingmu.shell.settings.ExitPhase
import tv.tingmu.shell.settings.TvPlatformSettings
import tv.tingmu.shell.ui.*
import tv.tingmu.shell.update.TvUpdateSettings
import tv.tingmu.shell.update.UpdateCoordinator

class MainActivity : ComponentActivity() {
    private lateinit var entry: OfflineEntry

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("home", MODE_PRIVATE)
        var frame by mutableStateOf<OfflineFrame?>(null)
        entry = OfflineEntry(prefs.all["last_card"] as? String, AndroidAdPreferences(this),
            { prefs.edit().putString("last_card", it.id).apply() }, { frame = entry.snapshot() })
        frame = entry.snapshot()
        setContent {
            val state = frame ?: return@setContent
            val nav = state.nav
            BackHandler(onBack = entry::back)
            val pending = (nav.shell.status(nav.platform) as? DemoStatus.Pending)?.attempt
            LaunchedEffect(pending) {
                if (pending == null) return@LaunchedEffect
                delay(2000) // Local retry feedback, never an authentication result.
                entry.finishRetry(pending)
            }
            MaterialTheme {
                when (nav.page) {
                    HomePage.Cards -> {
                        val clock by produceState(initialValue = "") {
                            val format = DateFormat.getTimeInstance(DateFormat.SHORT)
                            while (true) {
                                value = format.format(Date())
                                delay(60_000 - System.currentTimeMillis() % 60_000)
                            }
                        }
                        TvHome(nav.platform, "选择平台", "两站均需官方扫码；离线演示不联网、不播放。",
                            "厅幕 TV  /  离线演示", clock, { TileCopy("已锁定", "扫码进入") },
                            { state.platforms.getValue(it).adNotice }, entry::focus, entry::choose, entry::menu)
                    }
                    HomePage.Settings -> SettingsMenu(nav.menuFocus, entry::appUpdate, entry::platformSettings,
                        entry::previewLogin, entry::back)
                    HomePage.AppUpdate -> {
                        val updates = remember { UpdateCoordinator() } // no network, installer or backend
                        TvUpdateSettings(state = updates.state, onAction = {}, onBack = entry::back)
                    }
                    HomePage.PlatformSettings -> TvPlatformSettings(
                        { state.platforms.getValue(it) }, entry::setAds, entry::logout, entry::back)
                    HomePage.LoginFromCards, HomePage.LoginFromSettings -> {
                        val exitPhase = state.platforms.getValue(nav.platform).exitPhase
                        val instructions = if (exitPhase == ExitPhase.FAILED || exitPhase == ExitPhase.IN_PROGRESS)
                            "此平台的退出或清理尚未确认，仍保持锁定。请返回平台设置查看。"
                        else when (nav.shell.status(nav.platform)) {
                            DemoStatus.Locked -> "需在官方页面扫码登录。离线演示不显示登录码，不能开始观看。"
                            is DemoStatus.Pending -> "正在模拟重试；未连接官方页面，仍然锁定。"
                            DemoStatus.Simulated -> "离线重试已结束。未取得官方确认，仍然锁定。"
                        }
                        TvLoginFrame(nav.platform, instructions, LoginNotice.Unsupported,
                            entry::retry, entry::back) {
                            Text("无官方网页 · 演示占位", color = Muted)
                        }
                    }
                    HomePage.ExitConfirm -> ExitPrompt(onCancel = entry::back, onExit = { finish() })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        entry.active()
    }

    override fun onPause() {
        entry.background()
        super.onPause()
    }
}

@Composable
private fun SettingsMenu(initial: MenuFocus, update: () -> Unit, platformSettings: () -> Unit,
                         preview: () -> Unit, back: () -> Unit) {
    val focus = remember { MenuFocus.entries.associateWith { FocusRequester() } }
    Stage { u ->
        Column(Modifier.align(Alignment.Center).width(u.d(1600)), verticalArrangement = Arrangement.spacedBy(u.d(28))) {
            Label("设置 · 离线演示", u.d(58), bold = true)
            Label("可分别保存两站的广告开关。未接入官方账号、清理服务或广告规则。", u.d(34), Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(u.d(24))) {
                Choice("应用更新", u, Modifier.focusRequester(focus.getValue(MenuFocus.UPDATE)), update)
                Choice("平台设置", u, Modifier.focusRequester(focus.getValue(MenuFocus.PLATFORMS)), platformSettings)
                Choice("查看登录面板", u, Modifier.focusRequester(focus.getValue(MenuFocus.PREVIEW)), preview)
                Choice("返回", u, Modifier.focusRequester(focus.getValue(MenuFocus.BACK)), back)
            }
        }
        LaunchedEffect(initial) { focus.getValue(initial).requestFocus() }
    }
}

@Composable
private fun ExitPrompt(onCancel: () -> Unit, onExit: () -> Unit) {
    val cancel = remember { FocusRequester() }
    Stage { u ->
        Column(Modifier.align(Alignment.Center).width(u.d(1200)), verticalArrangement = Arrangement.spacedBy(u.d(28))) {
            Label("退出厅幕 TV？", u.d(58), bold = true)
            Row(horizontalArrangement = Arrangement.spacedBy(u.d(24))) {
                Choice("取消", u, Modifier.focusRequester(cancel), onCancel)
                Choice("退出", u, onClick = onExit)
            }
        }
        LaunchedEffect(Unit) { cancel.requestFocus() }
    }
}
