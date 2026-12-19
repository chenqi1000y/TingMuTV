package tv.tingmu.shell.online.viewer

import android.content.Context
import android.os.Looper
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import tv.tingmu.shell.PlatformId

/** Online only. A named profile is necessary, NOT sufficient, for a login-only or watch surface.
 * No view escapes, is attached, navigates or enters the viewer registry. Never substitute the
 * global cookie/storage manager on old TV WebViews. A mixed login/player page is still unsafe. */
internal object SiteWebViewIsolation {
    private val eraser = SiteDataEraser<WebStorage>(
        supported = {
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) &&
                WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)
        },
        existingStorage = { name ->
            // Lookup only. No accidental creation, default profile, or origin enumeration.
            ProfileStore.getInstance().getProfile(name)?.let { profile ->
                check(profile.name == name)
                profile.webStorage
            }
        },
        erase = { storage, done -> WebStorageCompat.deleteBrowsingData(storage, Runnable(done)) }
    )

    private fun mainThread() = check(Looper.myLooper() === Looper.getMainLooper()) {
        "WebView profile operations require the Android main thread"
    }

    // Main-thread process-wide lease: rotation/new activities cannot race an asynchronous clear.
    private val writers = mutableMapOf<PlatformId, Any>()
    fun isClearing(platform: PlatformId): Boolean {
        mainThread()
        return eraser.busy(platform)
    }
    fun reserveWriter(platform: PlatformId): Any? {
        mainThread()
        if (eraser.busy(platform) || platform in writers) return null
        return Any().also { writers[platform] = it }
    }
    fun releaseWriter(platform: PlatformId, lease: Any) {
        mainThread()
        if (writers[platform] === lease) writers.remove(platform)
    }

    fun probe(context: Context, platform: PlatformId): ProfileProbe {
        mainThread()
        if (eraser.busy(platform) || platform in writers) return ProfileProbe.BUSY
        return inspectBlank(platform,
            supported = { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) },
            createBlank = { WebView(context) },
            bindAndVerify = ::bindLockedBlank,
            destroy = WebView::destroy
        )
    }

    @Suppress("DEPRECATION")
    private fun bindLockedBlank(view: WebView, expected: String): Boolean {
        // Per the WebKit contract setProfile must be the FIRST call, before settings or getProfile.
        WebViewCompat.setProfile(view, expected)
        if (WebViewCompat.getProfile(view).name != expected) return false
        with(view.settings) {
            blockNetworkLoads = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            javaScriptEnabled = false
            domStorageEnabled = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
        }
        // There is deliberately no navigation API, document, page script, bridge, or grant path.
        // WebViewClient interception alone can't contain redirects/subframes, POST or inline media.
        return true
    }

    /** Call only for an explicit local clear, after revocation and disposal of any site writers.
     * WebKit covers data present at invocation, not writes racing deletion. This is local site data
     * only: neither server logout nor a login signal. No reads/exports of account or cookie data. */
    fun clearLocalData(platform: PlatformId, done: (SiteDataResult) -> Unit) {
        mainThread()
        if (platform in writers) done(SiteDataResult.BUSY) else eraser.clear(platform, done)
    }
}
