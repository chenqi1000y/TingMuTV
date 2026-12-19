package tv.tingmu.shell.online.viewer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import tv.tingmu.shell.PlatformId

/** A read-only presentation of the site's own page. Nobody can click a movie/alternate login,
 * type or paste secrets, launch an intent, or create a user-gesture media permission here.
 * Only the native user-initiated, exact public header action below is available. */
private class DisplayWebView(context: Context) : WebView(context) {
    override fun dispatchTouchEvent(event: MotionEvent) = true
    override fun dispatchGenericMotionEvent(event: MotionEvent) = true
    override fun dispatchKeyEvent(event: KeyEvent) = false
    override fun onCheckIsTextEditor() = false
}

internal class OfficialLoginSession private constructor(
    val platform: PlatformId, val view: WebView, private val lease: Any,
    val engine: LoginEngine, private val fail: (OfficialLoginSession, String) -> Unit
) {
    private val ui = Handler(Looper.getMainLooper())
    private val fixedDocumentUrl = modalDocument(platform)
    private val live = AtomicBoolean(true)
    private val claimed = AtomicBoolean(false)
    private val delivered = AtomicBoolean(false)
    private val navigationRefused = AtomicBoolean(false)
    private val call = AtomicReference<Call?>()
    var message by mutableStateOf("正在加载官网网页…")
        private set
    var ready by mutableStateOf(false)
        private set

    private fun failNow(text: String) {
        if (live.get()) fail(this, "$text\n${engine.summary}")
    }
    private fun failSoon(text: String) {
        ui.post { if (live.get()) fail(this, "$text\n${engine.summary}") }
    }
    private val loadDeadline = Runnable {
        if (live.get() && !ready) failNow("H2-渲染超时：官网网页 30 秒内未显示。请检查网络后重新打开。")
    }

    private fun refusal(): WebResourceResponse = WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
        mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(byteArrayOf()))

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun start() {
        // Profile already bound and verified before this constructor was created.
        engine.during("静音初始化") {
            WebViewCompat.setAudioMuted(view, true)
            check(WebViewCompat.isAudioMuted(view))
        }
        val browserAgent = view.settings.userAgentString
        view.apply {
            isFocusable = false
            isFocusableInTouchMode = false
            isLongClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            if (android.os.Build.VERSION.SDK_INT >= 26)
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            setDownloadListener { _, _, _, _, _ -> }
            setOnLongClickListener { true }
            with(settings) {
                cacheMode = WebSettings.LOAD_NO_CACHE
                allowFileAccess = false; allowContentAccess = false
                allowFileAccessFromFileURLs = false; allowUniversalAccessFromFileURLs = false
                javaScriptEnabled = true; domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(true) // new-window requests are always rejected by ChromeClient
                setGeolocationEnabled(false)
                setSupportZoom(false); useWideViewPort = true; loadWithOverviewMode = true
                saveFormData = false; savePassword = false
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) = request.deny()
                override fun onShowCustomView(v: View?, cb: CustomViewCallback?) { cb?.onCustomViewHidden() }
                override fun onJsAlert(v: WebView?, u: String?, m: String?, r: JsResult) = true.also { r.cancel() }
                override fun onJsConfirm(v: WebView?, u: String?, m: String?, r: JsResult) = true.also { r.cancel() }
                override fun onJsPrompt(v: WebView?, u: String?, m: String?, d: String?, r: JsPromptResult) = true.also { r.cancel() }
                override fun onConsoleMessage(m: ConsoleMessage?) = true // never forward site/session logs
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest) = true
                override fun shouldOverrideUrlLoading(v: WebView, destination: String) = true
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    if (!live.get()) return refusal()
                    if (!r.isForMainFrame) {
                        // Direct site-owned browser networking (never read/forward headers, bodies, or QR).
                        return if (r.url.scheme == "https") null else refusal()
                    }
                    if (r.method != "GET" || r.url.toString() != fixedDocumentUrl || !claimed.compareAndSet(false,true)) {
                        navigationRefused.set(true)
                        failSoon("官网尝试再次导航，已关闭。请使用厅幕的「重新加载」。")
                        return refusal()
                    }
                    var current: Call? = null
                    return try {
                        current = OfficialLoginDocument.newCall(platform, browserAgent)
                        call.set(current)
                        if (!live.get()) { current.cancel(); return refusal() }
                        val doc = OfficialLoginDocument.receive(current)
                        if (!live.get()) return refusal()
                        delivered.set(true)
                        WebResourceResponse("text/html", doc.charset, 200, "OK", doc.headers,
                            ByteArrayInputStream(doc.bytes))
                    } catch (e: PageRefusal) {
                        failSoon(e.reasonForTv); refusal()
                    } catch (e: IOException) {
                        failSoon("H2-官网连接：${loginErrorKind(e)}。可检查设备网络后重试。"); refusal()
                    } catch (_: RuntimeException) {
                        failSoon("无法安全加载此网页。"); refusal()
                    } finally { call.compareAndSet(current, null) }
                }
                override fun onPageStarted(v: WebView, page: String?, icon: Bitmap?) {
                    if (page != fixedDocumentUrl) failNow("页面已离开固定登录入口，已关闭。")
                }
                override fun doUpdateVisitedHistory(v: WebView, page: String?, reload: Boolean) {
                    if (page != fixedDocumentUrl) failNow("官网切换了页面，已关闭。")
                }
                override fun onPageCommitVisible(v: WebView, page: String?) {
                    if (page != fixedDocumentUrl || !delivered.get() || navigationRefused.get()) {
                        failNow("未能确认官网文档，已关闭。")
                        return
                    }
                    if (live.get() && !ready) {
                        ui.removeCallbacks(loadDeadline)
                        ready = true
                        message = "官网文档已载入。等待页面出现登录按钮后，再按「显示官网扫码面板」。"
                    }
                }
                override fun onPageFinished(v: WebView, page: String?) {
                    if (live.get() && !ready && !navigationRefused.get() && delivered.get() && page == fixedDocumentUrl && v.url == fixedDocumentUrl) {
                        ui.removeCallbacks(loadDeadline)
                        ready = true
                        message = "官网网页已载入；请选择「显示官网扫码面板」。观看仍锁定。"
                    }
                }
                override fun onReceivedSslError(v: WebView, h: SslErrorHandler, error: SslError) = h.cancel()
                override fun onReceivedHttpAuthRequest(v: WebView?, h: HttpAuthHandler, host: String?, realm: String?) = h.cancel()
                override fun onReceivedClientCertRequest(v: WebView?, request: ClientCertRequest) = request.cancel()
                override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                    if (r.isForMainFrame) failSoon("H2-渲染：网页未显示（WebView 错误 ${e.errorCode}）。")
                }
                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                    failNow("H2-渲染：WebView 进程已结束，可重新打开。")
                    return true
                }
            }
            ui.postDelayed(loadDeadline, 30_000)
            engine.during("网页导航") { loadUrl(this@OfficialLoginSession.fixedDocumentUrl) }
        }
    }

    /** One explicit human click on the site's unique visible, public header button. Never
     * inspect any dialog contents, images, forms, storage, page identity or authentication. */
    fun showVendorPanel() {
        if (!live.get() || navigationRefused.get()) return
        if (!ready) {
            message = "正在等待官网文档。载入后此按钮会变为「显示官网扫码面板」；也可返回或重新加载。"
            return
        }
        if (view.url != fixedDocumentUrl) { failNow("页面已不是固定官方入口，已关闭。"); return }
        val script = """(() => {
            if (location.href !== '$fixedDocumentUrl' || window.top !== window) return false;
            const buttons = [...document.querySelectorAll('header button')].filter(el =>
              !el.disabled && el.getClientRects().length && getComputedStyle(el).visibility === 'visible' &&
              ['登录','Login'].includes(el.textContent.trim()));
            if (buttons.length !== 1) return false;
            buttons[0].click(); return true;
        })()"""
        try { view.evaluateJavascript(script) { result ->
            if (live.get()) message = if (result == "true")
                "已按官网的登录按钮。只扫「扫码登录」面板内的码；若未显示，请勿扫码。观看仍锁定。"
            else "H2-登录面板：未找到唯一登录按钮。可重新加载；不要扫其他二维码。"
        } } catch (e: RuntimeException) {
            failNow("H2-登录面板：${loginErrorKind(e)}。")
        } catch (e: LinkageError) {
            failNow("H2-登录面板：${loginErrorKind(e)}。")
        }
    }

    /** Call synchronously on cancel, pause, network loss, failure or owner destruction. */
    fun dispose() {
        if (!live.compareAndSet(true, false)) return
        ui.removeCallbacks(loadDeadline)
        call.getAndSet(null)?.cancel()
        ready = false
        // The lease remains held if native destruction throws: no other writer or clear
        // can race a WebView whose shutdown wasn't confirmed.
        try {
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading(); view.onPause(); view.destroy()
            SiteWebViewIsolation.releaseWriter(platform, lease)
        } catch (_: RuntimeException) { } catch (_: LinkageError) { }
    }

    companion object {
        fun open(context: Context, platform: PlatformId,
                 fail: (OfficialLoginSession, String) -> Unit): OfficialLoginSession {
            val pkg = probeEnginePart { WebViewCompat.getCurrentWebViewPackage(context) }
            val engine = LoginEngine(pkg?.packageName, pkg?.versionName,
                probeEnginePart { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) },
                probeEnginePart { WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO) })
            engine.requireSupported()
            val lease = SiteWebViewIsolation.reserveWriter(platform) ?: throw LoginSetupFailure(
                "H2-站点占用：" + (if (SiteWebViewIsolation.isClearing(platform)) "清理尚未结束。" else "已有网页占用。") +
                    "稍后再试。\n${engine.summary}"
            )
            var v: WebView? = null
            fun abort() {
                // If teardown cannot be verified, retain the lease. Never risk a second writer.
                try {
                    v?.destroy()
                    SiteWebViewIsolation.releaseWriter(platform, lease)
                } catch (_: RuntimeException) { } catch (_: LinkageError) { }
            }
            try {
                val fresh = engine.during("创建内核") {
                    WebView.setWebContentsDebuggingEnabled(false)
                    DisplayWebView(context)
                }
                v = fresh
                engine.during("绑定隔离") {
                    WebViewCompat.setProfile(fresh, platform.webProfile()) // first call on this instance
                    check(WebViewCompat.getProfile(fresh).name == platform.webProfile())
                }
                return OfficialLoginSession(platform, fresh, lease, engine, fail)
            } catch (e: RuntimeException) {
                abort(); throw e
            } catch (e: LinkageError) {
                abort(); throw e
            }
        }
    }
}
