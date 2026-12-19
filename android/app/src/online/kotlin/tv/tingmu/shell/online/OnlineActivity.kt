package tv.tingmu.shell.online

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.tv.material3.MaterialTheme
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.viewer.ProfileProbe
import tv.tingmu.shell.online.viewer.SiteWebViewIsolation
import tv.tingmu.shell.ui.*

private data class Frame(
    val screen: OnlineScreen, val platform: PlatformId, val connected: Boolean,
    val active: Boolean, val pending: ProbeTicket?, val result: EndpointResult?,
    val isolationPending: IsolationTicket?, val isolationResult: ProfileProbe?
)
private val probeSlots = Semaphore(2)

/** The Leanback launcher for online builds. No intent, restored state or media key can supply
 * a platform URL or skip the login boundary. Only the previously focused card is persisted. */
class OnlineActivity : ComponentActivity() {
    private lateinit var entry: OnlineEntry
    private var frame by mutableStateOf<Frame?>(null)
    private val connectivity by lazy { getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager }
    private val monitor = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = syncNetwork()
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("online-home", MODE_PRIVATE)
        val initial = PlatformId.entries.find { it.id == (prefs.all["last_card"] as? String) }
            ?: PlatformId.HONGGUO
        entry = OnlineEntry(initial)
        publish()
        setContent {
            val f = frame ?: return@setContent
            val back = { entry.back(); publish() }
            BackHandler(onBack = back)
            LaunchedEffect(f.pending) {
                val ticket = f.pending ?: return@LaunchedEffect
                val status = probeSlots.withPermit {
                    withContext(Dispatchers.IO) { OfficialEndpointProbe.check(ticket.platform) }
                }
                entry.received(ticket, status)
                publish()
            }
            LaunchedEffect(f.isolationPending) {
                val ticket = f.isolationPending ?: return@LaunchedEffect
                // Explicit TV action only; allow the pending frame before initializing WebView.
                // Do not move this operation to an I/O worker: profile calls require the main thread.
                withFrameNanos {}
                entry.checkIsolation(ticket) { SiteWebViewIsolation.probe(this@OnlineActivity, it) }
                publish()
            }
            MaterialTheme {
                when (f.screen) {
                    OnlineScreen.HOME -> {
                        val clock by produceState(initialValue = "") {
                            val format = DateFormat.getTimeInstance(DateFormat.SHORT)
                            while (true) {
                                value = format.format(Date())
                                delay(60_000 - System.currentTimeMillis() % 60_000)
                            }
                        }
                        // Ask Android to leave touch mode before TvHome requests its first card.
                        // Ownership is established by its real focus event, not by replaying a key.
                        val window = LocalWindowInfo.current
                        val input = LocalInputModeManager.current
                        var ready by remember { mutableStateOf(false) }
                        LaunchedEffect(window.isWindowFocused) {
                            if (window.isWindowFocused && !ready) {
                                input.requestInputMode(InputMode.Keyboard)
                                ready = true
                            }
                        }
                        if (ready) TvHome(f.platform, "选择平台", "请在所选平台完成官方扫码后观看。",
                            "厅幕 TV", clock, { TileCopy("未验证登录", "检查入口") },
                            { AdNotice.Unavailable }, {
                                if (entry.platform != it) {
                                    entry.select(it)
                                    prefs.edit().putString("last_card", it.id).apply()
                                    publish()
                                }
                            }, { entry.enter(it); publish() }, { entry.settings(); publish() })
                    }
                    OnlineScreen.ACCESS -> {
                        val info = when {
                            !f.active -> "回到前台后可重新检查。"
                            !f.connected -> "当前没有可用网络。连接网络后重新检查。"
                            f.pending != null -> "正在检查官方入口的 HTTPS 响应。"
                            f.result != null -> f.result.label
                            else -> "可重新检查官网连接。恢复网络不会自动登录。"
                        }
                        TvLoginFrame(f.platform, info,
                            if (f.connected) LoginNotice.Unsupported else LoginNotice.Offline,
                            { entry.retry(); publish() }, back,
                            secondaryAction = TvPanelAction("检查站点隔离") { entry.requestIsolationCheck(); publish() }) {
                            // Text only: the blank diagnostic WebView is never attached to this region.
                            val status = when (f.isolationResult) {
                                ProfileProbe.ISOLATED -> "已验证独立 WebView 配置；这不是扫码授权。"
                                ProfileProbe.UNSUPPORTED -> "此设备不支持独立 WebView 配置，观看仍锁定。"
                                ProfileProbe.BUSY -> "此站点配置正忙，请稍后重试。"
                                ProfileProbe.FAILED -> "未能验证独立 WebView 配置，观看仍锁定。"
                                null -> if (f.isolationPending != null) "正在检查本机配置…"
                                    else "尚未检查本机站点隔离。"
                            }
                            AccessStatus(status)
                        }
                    }
                    OnlineScreen.SETTINGS -> TvNoticePanel("设置", "请使用电视系统设置调整网络。自建更新服务尚未配置。",
                        "检查当前网络", { syncNetwork(); entry.back(); entry.enter(entry.platform); publish() }, back)
                    OnlineScreen.EXIT -> TvNoticePanel("退出厅幕 TV？", "返回可继续选择平台。",
                        "退出应用", { finish() }, back)
                }
            }
        }
    }
    private fun publish() {
        frame = Frame(entry.screen, entry.platform, entry.connected, entry.active, entry.pending, entry.result,
            entry.isolationPending, entry.isolationResult)
    }
    private fun syncNetwork() {
        val network = connectivity.activeNetwork
        entry.network(network != null && connectivity.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
        publish()
    }
    @Suppress("DEPRECATION") // Foreground-only system broadcast also works on API 23.
    override fun onResume() {
        super.onResume()
        entry.foreground(true)
        registerReceiver(monitor, IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION))
        syncNetwork()
    }
    override fun onPause() {
        entry.foreground(false)
        unregisterReceiver(monitor)
        publish()
        super.onPause()
    }
    override fun onDestroy() {
        entry.viewer.dispose()
        super.onDestroy()
    }
}

@Composable
private fun AccessStatus(isolation: String) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // The region of TvLoginFrame has LOGIN_REGION reference units of width.
        val u = Units(maxWidth / TvGuide.LOGIN_REGION)
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(u.d(24))) {
            Label("尚无经过验证的官方扫码入口", u.d(34), Muted)
            Label(isolation, u.d(31), Muted, lines = 3)
        }
    }
}
