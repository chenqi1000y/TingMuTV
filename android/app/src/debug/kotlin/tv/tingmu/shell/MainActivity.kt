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
import tv.tingmu.shell.ui.*

class MainActivity : ComponentActivity() {
    private var nav by mutableStateOf(HomeNavigation.open())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("home", MODE_PRIVATE)
        nav = HomeNavigation.open(prefs.all["last_card"] as? String)
        fun update(next: HomeNavigation) {
            if (next.platform != nav.platform) prefs.edit().putString("last_card", next.platform.id).apply()
            nav = next
        }
        setContent {
            BackHandler { update(nav.back()) }
            val pending = (nav.shell.status(nav.platform) as? DemoStatus.Pending)?.attempt
            LaunchedEffect(pending) {
                if (pending == null) return@LaunchedEffect
                delay(2000) // Local retry feedback, never an authentication result.
                update(nav.complete(pending))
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
                            { AdNotice.Unavailable }, { update(nav.focus(it)) },
                            { update(nav.choose(it)) }, { update(nav.settings()) })
                    }
                    HomePage.Settings -> TvNoticePanel("设置 · 离线演示",
                        "尚未接入真实账号或广告规则。可预览当前平台的登录面板。",
                        "查看面板", { update(nav.previewLogin()) }, { update(nav.back()) })
                    HomePage.LoginFromCards, HomePage.LoginFromSettings -> {
                        val instructions = when (nav.shell.status(nav.platform)) {
                            DemoStatus.Locked -> "需在官方页面扫码登录。离线演示不显示登录码，不能开始观看。"
                            is DemoStatus.Pending -> "正在模拟重试；未连接官方页面，仍然锁定。"
                            DemoStatus.Simulated -> "离线重试已结束。未取得官方确认，仍然锁定。"
                        }
                        TvLoginFrame(nav.platform, instructions, LoginNotice.Unsupported,
                            { update(nav.retry()) }, { update(nav.back()) }) {
                            Text("无官方网页 · 演示占位", color = Muted)
                        }
                    }
                    HomePage.ExitConfirm -> ExitPrompt(onCancel = { update(nav.back()) }, onExit = { finish() })
                }
            }
        }
    }

    override fun onPause() {
        nav = nav.background()
        super.onPause()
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
