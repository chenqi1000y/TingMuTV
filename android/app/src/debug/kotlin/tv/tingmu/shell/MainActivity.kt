package tv.tingmu.shell

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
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
                DemoScreen(shell, { shell = shell.select(it) }, { shell = shell.select(it).start() })
            }
        }
    }

    override fun onPause() {
        shell = shell.leaveForeground()
        super.onPause()
    }
}

@Composable
private fun DemoScreen(shell: DemoShell, select: (PlatformId) -> Unit, start: (PlatformId) -> Unit) {
    val leftFocus = remember { FocusRequester() }
    val primary = Color(0xFFF5FAF9)
    val secondary = Color(0xFFBED0D1)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF04191E))) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = maxWidth / 24, vertical = maxHeight / 20),
            verticalArrangement = Arrangement.Center
        ) {
            Text("厅幕 TV  /  离线演示", color = Color(0xFF63F5CE), fontSize = 20.sp)
            Spacer(Modifier.height(12.dp))
            Text("选择平台", color = primary, fontSize = 36.sp)
            Text("左右键选择，确认键模拟状态，等待时按返回取消。", color = secondary, fontSize = 18.sp)
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                for (platform in PlatformId.entries) {
                    val left = platform == PlatformId.HONGGUO
                    val focus = if (left) Modifier.focusRequester(leftFocus) else Modifier
                    Button(
                        onClick = { start(platform) },
                        modifier = Modifier.weight(1f).heightIn(min = 88.dp).then(focus)
                            .onFocusChanged { if (it.isFocused) select(platform) },
                        colors = ButtonDefaults.colors(
                            containerColor = if (left) Color(0xFF563934) else Color(0xFF254751),
                            contentColor = primary, focusedContainerColor = Color(0xFF63F5CE),
                            focusedContentColor = Color(0xFF03221C)
                        )
                    ) {
                        Column {
                            Text(platform.label, fontSize = 24.sp)
                            Text(when (shell.status(platform)) {
                                DemoStatus.Locked -> "已锁定"
                                is DemoStatus.Pending -> "演示中 · 仍锁定"
                                DemoStatus.Simulated -> "演示完成 · 仍锁定"
                            }, fontSize = 16.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text("当前：${shell.selected.label}。本演示不联网，不能扫码、登录或播放。", color = secondary, fontSize = 16.sp)
        }
    }
    LaunchedEffect(Unit) { leftFocus.requestFocus() }
}
