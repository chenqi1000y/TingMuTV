package tv.tingmu.shell.online.viewer

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import tv.tingmu.shell.PlatformId

/** Each is a public informational document with a vendor-operated login modal, NOT a
 * login-only API, an authenticated state, a watch URL, or an arbitrary browser address. */
internal fun modalDocument(platform: PlatformId): String = when (platform) {
    PlatformId.HONGGUO -> "https://hongguoduanju.com/download"
    PlatformId.DOUYIN -> "https://www.douyin.com/help?tab=login_registration"
}

internal class PageRefusal(val reasonForTv: String) : IOException()
internal data class PublicHtml(val bytes: ByteArray, val charset: String, val headers: Map<String,String>)

internal object OfficialLoginDocument {
    private const val MAX = 4L * 1024 * 1024
    // A browser-enforced second policy. The first-party document may further restrict everything.
    // No CSS overlays or after-the-fact JS patches to media APIs. This applies before site JS.
    const val BOUNDARY = "sandbox allow-scripts allow-same-origin; media-src 'none'; object-src 'none'; frame-src 'none'; child-src 'none'; worker-src 'none'; form-action 'none'; manifest-src 'none'; base-uri 'self'; block-all-mixed-content"
    private val client = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(14, TimeUnit.SECONDS)
        .build()

    /** No WebView request headers or body are accepted. No Cookie, token, Set-Cookie or
     * page contents are inspected or logged. Only the exact public top document is fetched.
     * Subresources and official QR/session interactions never pass through this client. */
    fun newCall(platform: PlatformId, browserAgent: String): Call = client.newCall(
        Request.Builder().url(modalDocument(platform)).header("Accept", "text/html")
            .header("User-Agent", browserAgent).header("Cache-Control","no-store").get().build()
    )

    fun receive(call: Call): PublicHtml = call.execute().use { response ->
        if (response.code != 200) throw PageRefusal(if (response.isRedirect)
            "官网要求离开固定登录入口，已停止。" else "官网未提供此页面（HTTP ${response.code}）。")
        val body = response.body ?: throw PageRefusal("官网未返回网页。")
        val type = body.contentType()
        if (type?.type != "text" || type.subtype != "html")
            throw PageRefusal("官网返回的不是 HTML 网页。")
        val source = body.source()
        if (body.contentLength() > MAX || source.request(MAX + 1)) throw PageRefusal("网页超过安全加载上限。")
        val bytes = source.readByteArray()
        if (bytes.isEmpty()) throw PageRefusal("官网返回了空网页。")
        val headers = linkedMapOf("Cache-Control" to "no-store",
            "Content-Security-Policy" to (response.headers.values("Content-Security-Policy") +
                BOUNDARY).joinToString(", "))
        // Fail closed instead of converting an attachment into a document.
        if (response.header("Content-Disposition")?.substringBefore(';')?.trim()?.equals("attachment", true) == true)
            throw PageRefusal("此入口返回下载文件，不作为登录页面。")
        for (name in listOf("Permissions-Policy", "Document-Policy", "Referrer-Policy",
            "Cross-Origin-Opener-Policy", "Cross-Origin-Embedder-Policy", "Cross-Origin-Resource-Policy",
            "Origin-Agent-Cluster", "X-Content-Type-Options", "X-Frame-Options")) {
            response.headers.values(name).takeIf { it.isNotEmpty() }?.let { headers[name] = it.joinToString(", ") }
        }
        PublicHtml(bytes, type.charset(Charsets.UTF_8)?.name() ?: "UTF-8", headers)
    }
}
