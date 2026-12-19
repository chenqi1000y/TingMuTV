package tv.tingmu.shell.update

import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.URI
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Online-only one-hop adapters. Use with UpdateCoordinator on its serialized worker.
 * No defaults for origins, no access to WebView data, no staging or installation authority.
 */
internal class HttpsUpdateTransport private constructor(
    private val backend: String,
    private val downloads: Set<String>,
    private val channel: String,
    private val limit: Long,
    private val calls: Call.Factory
) : ReleaseQuery, UpdateDownload {
    companion object {
        private const val LATEST = "/api/v1/tv/releases/latest"
        private const val HARD_LIMIT = 1_073_741_824L
        private val query = Regex("packageName=([A-Za-z0-9_.]+)&channel=([a-z0-9_-]+)&versionCode=([1-9][0-9]{0,18})&sdk=([1-9][0-9]{0,9})")
        private val redirects = setOf(301, 302, 303, 307, 308)
        private val jsonType = Regex("""application/json(?:\s*;\s*charset\s*=\s*(?:utf-8|"utf-8"))?""", RegexOption.IGNORE_CASE)
        private val cancelWatcher by lazy {
            ScheduledThreadPoolExecutor(1) { r -> Thread(r, "update-cancellation").apply { isDaemon = true } }
                .apply { removeOnCancelPolicy = true; setKeepAliveTime(5, TimeUnit.SECONDS); allowCoreThreadTimeOut(true) }
        }

        /** Null/incomplete config creates neither a client nor a connection. */
        fun create(config: UpdateConfig?): HttpsUpdateTransport? = bind(config, ::isolatedClient)

        internal fun bind(config: UpdateConfig?, calls: () -> Call.Factory): HttpsUpdateTransport? {
            if (config == null || config.maxDownloadBytes !in 1..HARD_LIMIT ||
                !channelPattern.matches(config.channel)) return null
            val origin = UpdateAddress.backend(config) ?: return null
            val hosts = UpdateAddress.hosts(config) ?: return null
            return HttpsUpdateTransport(origin, hosts, config.channel, config.maxDownloadBytes, calls())
        }

        internal fun isolatedClient() = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE).cache(null)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            // Reject any internal recovery/follow-up (e.g. Retry-After), not just redirects.
            .addNetworkInterceptor { chain ->
                val permit = chain.request().tag(AtomicBoolean::class.java)
                if (permit?.compareAndSet(false, true) != true) throw IOException("extra exchange")
                chain.proceed(chain.request())
            }.build()
    }

    private fun http(url: URI, allowed: Set<String>): HttpUrl? {
        val host = UpdateAddress.host(url)?.takeIf { it in allowed } ?: return null
        val ascii = url.toASCIIString()
        if (ascii.length > 4096 || !url.rawAuthority.equals(host + if (url.port == 443) ":443" else "", true)) return null
        val h = ascii.toHttpUrlOrNull() ?: return null
        // Both parsers must send exactly the approved target (no dot-path normalization, etc.).
        val raw = URI(ascii)
        return h.takeIf { it.isHttps && it.host == host && it.port == 443 &&
            it.encodedPath == raw.rawPath.ifEmpty { "/" } && it.encodedQuery == raw.rawQuery }
    }

    private fun eligibleMeta(url: URI): HttpUrl? {
        if (url.rawPath != LATEST) return null
        val (pkg, candidateChannel, version, sdk) = query.matchEntire(url.rawQuery ?: "")?.destructured ?: return null
        if (pkg.length > 255 || !packagePattern.matches(pkg) || candidateChannel != channel ||
            version.toLongOrNull() == null || sdk.toIntOrNull() == null) return null
        return http(url, setOf(backend))
    }

    private fun call(url: HttpUrl, metadata: Boolean): Call = calls.newCall(Request.Builder()
        .url(url).get().header("Accept", if (metadata) "application/json" else "application/vnd.android.package-archive, application/octet-stream")
        .header("Accept-Encoding", "identity").header("Cache-Control", "no-store")
        .tag(AtomicBoolean::class.java, AtomicBoolean(false)).build())
        .also { it.timeout().timeout(if (metadata) 15 else 240, TimeUnit.SECONDS) }

    override fun get(url: URI): ReleaseReply {
        val end = eligibleMeta(url) ?: return ReleaseReply.Failed
        return try {
            call(end, true).execute().use { response ->
                when (response.code) {
                    204 -> {
                        require(response.headers.values("Content-Length").let { it.isEmpty() || it == listOf("0") })
                        require(response.headers.values("Transfer-Encoding").isEmpty() && response.headers.values("Content-Range").isEmpty())
                        ReleaseReply.NoRelease
                    }
                    200 -> {
                        val types = response.headers.values("Content-Type")
                        require(types.size <= 1)
                        if (types.isNotEmpty()) require(jsonType.matches(types.single().trim()))
                        val n = response.fullBodyLength(ReleaseWireJson.MAX_BYTES.toLong())
                        val out = ByteArrayOutputStream()
                        val input = requireNotNull(response.body).byteStream()
                        val buf = ByteArray(4096)
                        while (true) {
                            val count = input.read(buf, 0, minOf(buf.size, ReleaseWireJson.MAX_BYTES - out.size() + 1))
                            if (count == -1) break
                            require(count > 0 && count <= ReleaseWireJson.MAX_BYTES - out.size())
                            out.write(buf, 0, count)
                        }
                        require(n == null || n == out.size().toLong())
                        val release = ReleaseWireJson.parse(out.toByteArray())
                        require(release.sizeBytes <= limit && http(release.apkUrl, downloads) != null)
                        ReleaseReply.Found(release)
                    }
                    else -> ReleaseReply.Failed // Even a same-origin redirect cannot change the query endpoint.
                }
            }
        } catch (_: Exception) { ReleaseReply.Failed }
    }

    override fun get(url: URI, cancel: UpdateCancel): DownloadReply {
        val end = http(url, downloads) ?: return DownloadReply.Failed
        if (cancel.cancelled) return DownloadReply.Failed
        val request = call(end, false)
        val watch = cancelWatcher.scheduleWithFixedDelay({ if (cancel.cancelled) request.cancel() },
            0, 150, TimeUnit.MILLISECONDS)
        var response: Response? = null
        var handedOff = false
        return try {
            val r = request.execute()
            response = r
            if (cancel.cancelled) return DownloadReply.Failed
            when (r.code) {
                in redirects -> {
                    val raw = r.headers.values("Location").singleOrNull() ?: return DownloadReply.Failed
                    require(raw.isNotBlank() && raw.length <= 4096)
                    val next = url.resolve(URI(raw))
                    if (http(next, downloads) == null) DownloadReply.Failed else DownloadReply.Redirect(next)
                }
                200 -> {
                    val n = r.fullBodyLength(limit)
                    val stream = BoundedBody(requireNotNull(r.body).byteStream(), n, limit, cancel) {
                        watch.cancel(false)
                        request.cancel()
                        r.close()
                    }
                    handedOff = true
                    DownloadReply.Body(stream)
                }
                else -> DownloadReply.Failed
            }
        } catch (_: Exception) { DownloadReply.Failed }
        finally {
            if (!handedOff) {
                watch.cancel(false)
                request.cancel()
                response?.close()
            }
        }
    }

    // Unknown/chunked lengths are bounded while reading. Reject partial/transformed entities.
    private fun Response.fullBodyLength(max: Long): Long? {
        require(headers.values("Content-Encoding").let { it.isEmpty() || (it.size == 1 && it[0].equals("identity", true)) })
        require(headers.values("Content-Range").isEmpty())
        val transfer = headers.values("Transfer-Encoding")
        if (transfer.isNotEmpty()) {
            require(protocol == Protocol.HTTP_1_1 && transfer.singleOrNull()?.equals("chunked", true) == true)
        }
        val lengths = headers.values("Content-Length")
        if (lengths.isEmpty()) return null
        require(lengths.size == 1 && transfer.isEmpty())
        val size = lengths.single()
        require(size.isNotEmpty() && size.all { it in '0'..'9' })
        return size.toLong().also { require(it in 1..max) }
    }
}

/** Does not read more than one sentinel byte over the local ceiling and never returns it. */
private class BoundedBody(
    private val input: InputStream, private val declared: Long?, private val cap: Long,
    private val cancel: UpdateCancel, private val dispose: () -> Unit
) : InputStream() {
    private var total = 0L
    private var closed = false
    private var eof = false
    private val single = ByteArray(1)
    override fun read(): Int = if (read(single, 0, 1) == -1) -1 else single[0].toInt() and 0xff
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || off > b.size - len) throw IndexOutOfBoundsException()
        if (len == 0) return 0
        if (eof) return -1
        if (closed) throw IOException("closed")
        return try {
            if (cancel.cancelled) throw InterruptedIOException("cancelled")
            val max = minOf(declared ?: cap, cap)
            val take = minOf(len.toLong(), max - total + 1).toInt()
            val n = input.read(b, off, take)
            if (cancel.cancelled) throw InterruptedIOException("cancelled")
            if (n == -1) {
                if (declared != null && declared != total) throw IOException("incomplete")
                eof = true
                close()
            } else {
                if (n !in 1..take || n > max - total) throw IOException("over limit")
                total += n
            }
            n
        } catch (e: Exception) { close(); throw e }
    }
    override fun close() { if (!closed) { closed = true; dispose() } }
}
