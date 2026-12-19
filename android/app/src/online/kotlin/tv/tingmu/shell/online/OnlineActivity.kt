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
import androidx.tv.material3.MaterialTheme
import java.lang.ref.WeakReference
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.ui.OnlineHome
import tv.tingmu.shell.online.viewer.ProfileProbe
import tv.tingmu.shell.online.viewer.SiteDataResult
import tv.tingmu.shell.online.viewer.SiteWebViewIsolation
import tv.tingmu.shell.ui.*

private data class Frame(
    val screen: OnlineScreen, val platform: PlatformId, val connected: Boolean,
    val active: Boolean, val pending: ProbeTicket?, val result: EndpointResult?,
    val isolationPending: IsolationTicket?, val isolationResult: ProfileProbe?,
    val hongguoClearApproval: HongguoClearApproval?, val hongguoClearBusy: Boolean,
    val hongguoClearResult: SiteDataResult?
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
                        OnlineHome(
                            selected = f.platform,
                            clock = clock,
                            onFocusPlatform = {
                                if (entry.platform != it) {
                                    entry.select(it)
                                    prefs.edit().putString("last_card", it.id).apply()
                                    publish()
                                }
                            },
                            onPlatform = { entry.enter(it); publish() },
                            onSettings = { entry.settings(); publish() }
                        )
                    }
                    OnlineScreen.ACCESS -> {
                        val isHongguo = f.platform == PlatformId.HONGGUO
                        val info = when {
                            !f.active -> "回到前台后可重新检查。"
                            !f.connected -> "当前没有可用网络。连接网络后重新检查。"
                            f.pending != null -> "正在检查官方入口的 HTTPS 响应。"
                            f.result != null -> f.result.label
                            else -> "可重新检查官网连接。恢复网络不会自动登录。"
                        }
                        val notice = when {
                            !f.connected -> LoginNotice.Offline
                            isHongguo -> LoginNotice.ProviderNotConnected
                            else -> LoginNotice.Unsupported
                        }
                        TvLoginFrame(f.platform, info, notice, { entry.retry(); publish() }, back,
                            secondaryAction = TvPanelAction(if (isHongguo) "检查本机支持" else "检查站点隔离") {
                                entry.requestIsolationCheck(); publish()
                            },
                            title = if (isHongguo) "红果短剧登录检查" else "扫码登录${f.platform.label}",
                            retryLabel = if (isHongguo) "重查官网连接" else "刷新",
                            focusSecondaryInitially = isHongguo) {
                            // Text only: the blank diagnostic WebView is never attached to this region.
                            val status = when (f.isolationResult) {
                                ProfileProbe.ISOLATED -> "已验证独立 WebView 配置；这不是扫码授权。"
                                ProfileProbe.UNSUPPORTED -> "此设备不支持独立 WebView 配置，观看仍锁定。"
                                ProfileProbe.BUSY -> "此站点配置正忙，请稍后重试。"
                                ProfileProbe.FAILED -> "未能验证独立 WebView 配置，观看仍锁定。"
                                null -> if (f.isolationPending != null) "正在检查本机配置…"
                                    else "尚未检查本机站点隔离。"
                            }
                            AccessStatus(status, isHongguo)
                        }
                    }
                    OnlineScreen.SETTINGS -> {
                        var checkedAt by remember { mutableStateOf<String?>(null) }
                        val local = if (f.connected) "已检测到联网能力；这不代表官网可达。" else "未检测到可用网络。"
                        val checked = checkedAt?.let { "上次手动检查：$it。" }.orEmpty()
                        val approval = f.hongguoClearApproval
                        if (approval != null) {
                            TvNoticePanel("清理红果本机站点数据？",
                                "仅清理本应用的红果网页数据。不等于官网退出登录，不删除本机历史、收藏或抖音数据。",
                                "确认清理", { confirmHongguoLocalClear(approval) }, back, backLabel = "取消")
                        } else {
                            val isHongguo = f.platform == PlatformId.HONGGUO
                            val status = if (!isHongguo) "" else if (f.hongguoClearBusy) "正在清理红果本机站点数据。" else
                                when (f.hongguoClearResult) {
                                    SiteDataResult.CLEARED -> "红果本机站点数据已清理，未执行官网退出。"
                                    SiteDataResult.NOTHING_STORED -> "没有可清理的红果本机站点配置。"
                                    SiteDataResult.UNSUPPORTED -> "本机 WebView 不支持安全的单站清理。"
                                    SiteDataResult.BUSY -> "红果的清理任务正忙；本次未启动。"
                                    SiteDataResult.FAILED -> "未能确认红果本机站点数据已清理。"
                                    null -> ""
                                }
                            TvNoticePanel("设置", "本机网络：$local$checked 请使用电视系统设置调整网络。自建更新服务尚未配置。 $status",
                                "检查当前网络", {
                                    syncNetwork()
                                    checkedAt = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date())
                                }, back,
                                secondaryAction = if (isHongguo && !f.hongguoClearBusy)
                                    TvPanelAction("清理红果本机站点数据") { entry.askHongguoLocalClear(); publish() }
                                else null)
                        }
                    }
                    OnlineScreen.EXIT -> TvNoticePanel("退出厅幕 TV？", "返回可继续选择平台。",
                        "退出应用", { finish() }, back)
                }
            }
        }
    }
    private fun confirmHongguoLocalClear(approval: HongguoClearApproval) {
        val owner = WeakReference(this)
        entry.confirmHongguoLocalClear(approval, SiteWebViewIsolation::clearLocalData) {
            owner.get()?.takeUnless { it.isDestroyed }?.publish()
        }
        publish()
    }

    private fun publish() {
        frame = Frame(entry.screen, entry.platform, entry.connected, entry.active, entry.pending, entry.result,
            entry.isolationPending, entry.isolationResult, entry.hongguoClearApproval,
            entry.hongguoClearBusy, entry.hongguoClearResult)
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
private fun AccessStatus(isolation: String, isHongguo: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // The region of TvLoginFrame has LOGIN_REGION reference units of width.
        val u = Units(maxWidth / TvGuide.LOGIN_REGION)
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(u.d(24))) {
            Label(if (isHongguo) "暂时无需用手机扫码" else "尚无经过验证的官方扫码入口", u.d(34), Muted)
            Label(isolation, u.d(31), Muted, lines = 3)
        }
    }
}
