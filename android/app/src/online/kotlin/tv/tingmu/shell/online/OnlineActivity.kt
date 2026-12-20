package tv.tingmu.shell.online

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.viewinterop.AndroidView
import tv.tingmu.shell.online.viewer.LoginSetupFailure
import tv.tingmu.shell.online.viewer.OfficialLoginSession
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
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
import tv.tingmu.shell.online.auth.HongguoSessionOwner
import tv.tingmu.shell.online.auth.HongguoSessionId
import tv.tingmu.shell.online.auth.HongguoAuthority
import tv.tingmu.shell.online.playback.*
import tv.tingmu.shell.online.ui.episodes.OnlineEpisodePanel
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
    // No built-in demo account, directory or transport. Install both ports only with an
    // approved official adapter; a login webpage cannot supply a native authority.
    private val integratedAuthority: HongguoAuthority? = null
    private val catalogPort: HongguoCatalogPort? = null
    private lateinit var auth: HongguoSessionOwner
    private var bound: HongguoSessionId? = null
    private var works by mutableStateOf<List<HongguoWork>>(emptyList())
    private var work by mutableStateOf<HongguoWork?>(null)
    private var playback by mutableStateOf<NativeHongguoPlayback?>(null)
    private var bookmarks: HongguoBookmarkStore? = null
    private var browse: HongguoBrowseState? = null
    private var continuous by mutableStateOf(true)
    private var official by mutableStateOf<OfficialLoginSession?>(null)
    private var officialError by mutableStateOf<String?>(null)
    private var frame by mutableStateOf<Frame?>(null)
    private val connectivity by lazy { getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager }
    private val monitor = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = syncNetwork()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("online-home", MODE_PRIVATE)
        val initial = OnlinePhase.current.restored(prefs.all["last_card"] as? String)
        entry = OnlineEntry(initial)
        auth = HongguoSessionOwner(integratedAuthority, { playback?.accessLost() }, ::authChanged)
        publish()
        setContent {
            val f = frame ?: return@setContent
            val back: () -> Unit = ::backOne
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
                            phase = entry.phase,
                            onFocusPlatform = {
                                if (entry.platform != it) {
                                    entry.select(it)
                                    prefs.edit().putString("last_card", it.id).apply()
                                    publish()
                                }
                            },
                            onPlatform = {
                                if (entry.active && entry.connected) openOfficial(it) else entry.enter(it)
                                publish()
                            },
                            onSettings = { entry.settings(); publish() }
                        )
                    }
                    OnlineScreen.ACCESS -> {
                        val site = official
                        if (site != null && f.active && f.connected) {
                            key(site) {
                                OfficialDocumentPanel(site, { openOfficial(f.platform) }, {
                                    if (official === site && f.platform == PlatformId.HONGGUO && !auth.beginScan()) site.showVendorPanel()
                                }, back)
                            }
                        } else {
                            TvNoticePanel("${f.platform.label}官方网页登录",
                                officialError ?: if (f.connected) "仅打开官网中带登录按钮的固定页面。未确认扫码前，观看保持锁定。"
                                else "当前未联网，请连接电视网络后重新打开。",
                                "打开官方网页", { openOfficial(f.platform); publish() }, back)
                        }
                    }
                    OnlineScreen.LIBRARY, OnlineScreen.DETAIL -> {
                        // Keep the library composed under the non-interactive detail scrim; when
                        // it closes the previous work can recover focus without a new catalog read.
                        val detail = f.screen == OnlineScreen.DETAIL
                        val recent = works.filter { bookmarks?.get(it.id) != null }.mapTo(mutableSetOf()) { it.id }
                        browse?.let { state -> HongguoLibrary(works, state, recent, active = !detail, { chosen ->
                            if (entry.screen == OnlineScreen.LIBRARY && bound != null &&
                                auth.current === bound && works.any { it === chosen }) {
                                work = chosen; entry.detail(); publish()
                            }
                        }, back) }
                        if (detail) work?.let { series ->
                            val mark = bookmarks?.get(series.id)
                            val previous = series.episodes.firstOrNull { it.id == mark?.episodeId }
                            OnlineEpisodePanel(index = series.index, highlightedEpisode = previous?.number,
                                onEpisodeChosen = { ix, number -> if (ix === series.index) {
                                    series.episodes.firstOrNull { it.number == number }?.let { chosen ->
                                        startPlayer(series, chosen, resume = chosen === previous)
                                    }
                                } }, onDismiss = back, showPrimaryAction = true,
                                detailPoster = series.poster?.let { poster -> { ProviderPoster(poster, Modifier.fillMaxSize()) } })
                        }
                    }
                    OnlineScreen.WATCH -> playback?.let { owner -> key(owner) { HongguoPlayerScreen(owner, back) } } ?: Unit
                    OnlineScreen.SETTINGS -> {
                        var checkedAt by remember { mutableStateOf<String?>(null) }
                        val local = if (f.connected) "已检测到联网能力；这不代表官网可达。" else "未检测到可用网络。"
                        val checked = checkedAt?.let { "上次手动检查：$it。" }.orEmpty()
                        val approval = f.hongguoClearApproval
                        if (approval != null) {
                            TvNoticePanel("清理红果本机站点数据？",
                                "仅清理本应用的红果网页数据。不等于官网退出登录，不会删除本机历史和收藏。",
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
                    OnlineScreen.EXIT -> TvNoticePanel("退出厅幕 TV？", "返回可继续使用厅幕 TV。",
                        "退出应用", { finish() }, back)
                }
            }
        }
    }
    private fun releasePlayer() {
        val old = playback; playback = null; old?.close()
        if (entry.screen == OnlineScreen.WATCH) { entry.back(); publish() }
    }
    private fun clearCatalog() {
        releasePlayer(); bound = null; bookmarks?.close(); bookmarks = null
        work = null; browse = null; works = emptyList(); entry.catalogInvalidated(); publish()
    }
    private fun authChanged() {
        val live = auth.current
        if (live == null) { clearCatalog(); return }
        if (bound === live || entry.screen != OnlineScreen.ACCESS || !entry.connected || !entry.active) return
        val port = catalogPort ?: return
        val listed = try { port.catalog(live).toList() } catch (_: Exception) { return }
        if (auth.current !== live || !entry.active || !entry.connected || entry.screen != OnlineScreen.ACCESS ||
            listed.map { it.id }.distinct().size != listed.size ||
            listed.sumOf { it.poster?.bytes?.toLong() ?: 0L } > 24L * 1024 * 1024) return
        bound = live; works = listed; bookmarks = HongguoBookmarkStore.sessionOnly(); browse = HongguoBrowseState()
        // Dispose only the document. Do not cancel this just-confirmed native session.
        val old = official; official = null; old?.dispose()
        entry.catalogReady(); publish()
    }
    private fun startPlayer(series: HongguoWork, episode: HongguoEpisode, resume: Boolean) {
        val live = bound ?: return; val store = bookmarks ?: return; val port = catalogPort ?: return
        if (auth.current !== live || !entry.active || !entry.connected || entry.screen != OnlineScreen.DETAIL || work !== series) return
        val owner = NativeHongguoPlayback(live, auth, port, series, store)
        owner.autoplay = continuous; playback = owner; entry.watch(); owner.select(episode, resume); publish()
    }
    private fun backOne() {
        val player = playback
        if (player != null && entry.screen == OnlineScreen.WATCH) {
            if (player.showDrawer) { player.showDrawer = false; player.showControls = true; return }
            if (player.showControls && player.error == null) { player.showControls = false; return }
            continuous = player.autoplay; releasePlayer(); return
        }
        if (entry.screen == OnlineScreen.LIBRARY) { auth.invalidate(); clearCatalog(); return }
        closeOfficial(); entry.back(); publish()
    }
    private fun openOfficial(platform: PlatformId) {
        if (!entry.enterOfficialLogin(platform)) {
            if (platform == PlatformId.HONGGUO && entry.hongguoClearBusy && entry.screen == OnlineScreen.ACCESS) {
                closeOfficial()
                officialError = "H2-站点占用：本机数据仍在清理。结束后选择「打开官方网页」，无需退出应用。"
            }
            return
        }
        closeOfficial()
        // Do not include a live vendor code in Android screenshots or task switcher previews.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        try {
            official = OfficialLoginSession.open(this, platform) { failed, why ->
                if (official === failed) {
                    closeOfficial()
                    officialError = why
                }
            }
            // Set ownership first: even a synchronous provider callback may revoke this host.
            official?.let { session -> session.engine.during("配置内核") { session.start() } }
        } catch (e: LoginSetupFailure) {
            closeOfficial()
            officialError = e.safeReport
        } catch (_: RuntimeException) {
            closeOfficial()
            officialError = "无法安全打开官网。电视须支持独立 WebView 配置和网页静音；若正在清理站点，请稍后重试。"
        } catch (_: LinkageError) {
            closeOfficial()
            officialError = "当前系统 WebView 不兼容，未打开官网。"
        }
    }

    private fun closeOfficial() {
        auth.cancel()
        val closing = official
        official = null
        closing?.dispose()
        officialError = null
        // Keep FLAG_SECURE through teardown/next activity; don't race the last frame.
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
        val online = network != null && connectivity.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        if (!online) closeOfficial()
        auth.network(online)
        entry.network(online)
        publish()
    }
    @Suppress("DEPRECATION") // Foreground-only system broadcast also works on API 23.
    override fun onResume() {
        super.onResume()
        entry.foreground(true)
        auth.foreground(true)
        registerReceiver(monitor, IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION))
        syncNetwork()
    }
    override fun onPause() {
        closeOfficial()
        auth.foreground(false)
        entry.foreground(false)
        unregisterReceiver(monitor)
        publish()
        super.onPause()
    }
    override fun onDestroy() {
        closeOfficial()
        auth.invalidate(); clearCatalog()
        entry.viewer.dispose()
        super.onDestroy()
    }
}

@Composable
private fun OfficialDocumentPanel(site: OfficialLoginSession, reload: () -> Unit, show: () -> Unit, back: () -> Unit) {
    val first = remember { FocusRequester() }
    Stage { u ->
        Column(Modifier.fillMaxSize().padding(horizontal = u.d(48), vertical = u.d(26)),
            verticalArrangement = Arrangement.spacedBy(u.d(10))) {
            Row(horizontalArrangement = Arrangement.spacedBy(u.d(20)),
                verticalAlignment = Alignment.CenterVertically) {
                Choice(if (site.ready) "显示官网扫码面板" else "官网加载中…", u, Modifier.focusRequester(first)) { show() }
                Choice("重新加载", u, onClick = reload)
                Choice("返回", u, onClick = back)
                Label("${site.platform.label} · 官网网页", u.d(30), Muted)
            }
            Label(site.engine.summary, u.d(24), Muted, lines = 2)
            Label(site.message, u.d(28), Muted, lines = 2)
            Label(if (site.platform == PlatformId.HONGGUO)
                "不要扫下载页上的下载码。等官方「扫码登录」面板出现，再用红果短剧 App 扫码。"
                else "不要扫帮助文章插图。只用抖音 App 扫官网「扫码登录」面板；不要输入密码或验证码。",
                u.d(26), Muted, lines = 2)
            AndroidView(factory = { site.view }, modifier = Modifier.fillMaxWidth().weight(1f))
        }
        LaunchedEffect(site) { first.requestFocus() }
    }
}
