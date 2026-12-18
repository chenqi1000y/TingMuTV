package tv.tingmu.shell

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import java.text.DateFormat
import java.util.Date
import tv.tingmu.shell.ui.*
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    // Intentionally neither saved nor restored. The only entry point is this offline screen.
    private var shell by mutableStateOf(DemoShell.coldStart())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val pending = (shell.status(shell.selected) as? DemoStatus.Pending)?.attempt
            BackHandler(enabled = pending != null) { shell = shell.cancel() }
            LaunchedEffect(pending) {
                if (pending == null) return@LaunchedEffect
                delay(2000) // Offline demonstration, not an auth signal.
                shell = shell.finish(pending)
            }
            MaterialTheme {
                DemoScreen(shell, { shell = shell.select(it) }, { shell = shell.select(it).start() }, { shell = shell.cancel() })
            }
        }
    }

    override fun onPause() {
        shell = shell.leaveForeground()
        super.onPause()
    }
}

private enum class DemoPanel { Home, Settings, Login }

@Composable
private fun DemoScreen(shell: DemoShell, select: (PlatformId) -> Unit, start: (PlatformId) -> Unit,
                       cancelPending: () -> Unit) {
    var panel by remember { mutableStateOf(DemoPanel.Home) }
    fun back() { panel = if (panel == DemoPanel.Login) DemoPanel.Settings else DemoPanel.Home }
    BackHandler(enabled = panel != DemoPanel.Home) { back() }
    when (panel) {
        DemoPanel.Home -> {
            val clock by produceState(initialValue = "") {
                val format = DateFormat.getTimeInstance(DateFormat.SHORT)
                while (true) { value = format.format(Date()); delay(60_000 - System.currentTimeMillis() % 60_000) }
            }
            TvHome(shell.selected, "选择平台", "本演示不联网，确认键仅模拟状态，不会开始播放。",
                "厅幕 TV  /  离线演示", clock, { p ->
                    when (shell.status(p)) {
                        DemoStatus.Locked -> TileCopy("已锁定", "模拟确认")
                        is DemoStatus.Pending -> TileCopy("演示中 · 仍锁定", "正在模拟")
                        DemoStatus.Simulated -> TileCopy("演示完成 · 仍锁定", "再次模拟")
                    }
                }, { AdNotice.Unavailable }, select, start, {
                    cancelPending(); panel = DemoPanel.Settings
                })
        }
        DemoPanel.Settings -> TvNoticePanel("设置 · 离线演示", "尚未接入真实账号或广告规则。可预览登录不可用时的面板样式。",
            "查看面板", { panel = DemoPanel.Login }, { back() })
        DemoPanel.Login -> {
            var tried by remember { mutableStateOf(false) }
            TvLoginFrame(shell.selected, if (tried) "离线演示：重试后仍无官方网页，无法扫码。"
                else "离线演示：此处不显示登录码，也不能扫码。", LoginNotice.Unsupported,
                { tried = true }, { back() }) { Text("无官方网页 · 演示占位", color = Muted) }
        }
    }
}
