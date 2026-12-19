package tv.tingmu.shell.update

import java.net.URI
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.*
import org.junit.Test

/** Only in-memory HTTPS exchange fixtures: no fake server/origin ships in the online app. */
class HttpsUpdateTransportTest {
    private val cfg = UpdateConfig(URI("https://updates.invalid"), setOf("cdn.invalid"), 128)
    private val meta = URI("https://updates.invalid/api/v1/tv/releases/latest?packageName=tv.tingmu.app&channel=stable&versionCode=1&sdk=23")
    private val file = URI("https://cdn.invalid/releases/tv.apk")
    private val json = """{"packageName":"tv.tingmu.app","channel":"stable","versionCode":2,"versionName":"二","notes":"第一行\n第二行","minSdk":21,"apkUrl":"$file","sizeBytes":3,"sha256":"${"1".repeat(64)}"}"""

    private fun fixture(handler: (Interceptor.Chain) -> Response): HttpsUpdateTransport =
        HttpsUpdateTransport.bind(cfg) {
            HttpsUpdateTransport.isolatedClient().newBuilder().addInterceptor { handler(it) }.build()
        }!!
    private fun response(request: Request, code: Int = 200, bytes: ByteArray = byteArrayOf(),
                         headers: List<Pair<String, String>> = emptyList(), body: ResponseBody? = null,
                         protocol: Protocol = Protocol.HTTP_1_1): Response =
        Response.Builder().request(request).code(code).protocol(protocol).message("fixture")
            .apply { headers.forEach { (k,v) -> addHeader(k, v) } }.body(body ?: bytes.toResponseBody()).build()

    private class Watched(private val data: ByteArray): ResponseBody() {
        var closed = false
        var reads = 0
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = -1
        private val source = object : ForwardingSource(Buffer().write(data)) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                reads++
                return super.read(sink, byteCount)
            }
            override fun close() { closed = true; super.close() }
        }.buffer()
        override fun source() = source
    }

    @Test fun noConfigOrInvalidConfigNeverConstructsAnHttpClient() {
        for (invalid in listOf(null, cfg.copy(backendOrigin=URI("http://updates.invalid")),
            cfg.copy(backendOrigin=URI("https://user@updates.invalid")),
            cfg.copy(backendOrigin=URI("https://updates.invalid/prefix")),
            cfg.copy(maxDownloadBytes=0), cfg.copy(downloadHosts=emptySet()),
            cfg.copy(downloadHosts=setOf("*.invalid")), cfg.copy(channel="Stable"))) {
            assertNull(HttpsUpdateTransport.bind(invalid) { error("constructed a client") })
        }
    }

    @Test fun networkClientHasNoCookiesAuthenticationCacheAutomaticRedirectOrRetry() {
        val c = HttpsUpdateTransport.isolatedClient()
        assertSame(CookieJar.NO_COOKIES,c.cookieJar); assertSame(Authenticator.NONE,c.authenticator)
        assertSame(Authenticator.NONE,c.proxyAuthenticator); assertNull(c.cache)
        assertFalse(c.followRedirects); assertFalse(c.followSslRedirects); assertFalse(c.retryOnConnectionFailure)
        assertTrue(c.readTimeoutMillis in 1..15000); assertTrue(c.connectTimeoutMillis in 1..15000)
    }

    @Test fun rejectsWrongMetadataDestinationAndExtraQueryBeforeClient() {
        val t = fixture { error("unexpected request") }
        for (bad in listOf(meta.toString().replace("updates.invalid", "updates.invalid.example"),
            meta.toString().replace("https:", "http:"), meta.toString().replace("stable", "beta"),
            meta.toString().replace("sdk=23", "sdk=2147483648"), "$meta&user=hey", "$meta#fragment",
            meta.toString().replace("versionCode=1","versionCode=01"),
            meta.toString().replace("updates.invalid","updates.invalid:444"),
            meta.toString().replace("releases/latest","other"))) {
            assertEquals(bad, ReleaseReply.Failed, t.get(URI(bad)))
        }
    }

    @Test fun happyMetadataUsesOnlyFourPublicQueryParametersAndParsesUtf8() {
        val hits = AtomicInteger()
        val t = fixture { c ->
            hits.incrementAndGet()
            val r = c.request()
            assertEquals(meta.toASCIIString(), r.url.toString())
            assertEquals("GET", r.method)
            assertEquals(setOf("Accept","Accept-Encoding","Cache-Control"), r.headers.names())
            assertEquals("identity", r.header("Accept-Encoding"))
            assertEquals(15, c.call().timeout().timeoutNanos().let(TimeUnit.NANOSECONDS::toSeconds))
            response(r, bytes=json.toByteArray(), headers=listOf("Content-Type" to "application/json; charset=UTF-8"))
        }
        val found = t.get(meta) as ReleaseReply.Found
        assertEquals("二", found.release.versionName); assertEquals("第一行\n第二行", found.release.notes)
        assertEquals(2L, found.release.versionCode); assertEquals(file, found.release.apkUrl)
        assertEquals(1,hits.get())
    }

    @Test fun onlyValid204SaysNoReleaseAndAllTerminalRepliesAreClosed() {
        for (status in listOf(200, 204, 206, 302, 304, 401, 404, 500)) {
            val b = Watched(byteArrayOf())
            val t = fixture { response(it.request(), status, body=b) }
            assertEquals(if (status == 204) ReleaseReply.NoRelease else ReleaseReply.Failed, t.get(meta))
            assertTrue(b.closed)
        }
        val broken = fixture { response(it.request(),204, headers=listOf("Content-Length" to "4")) }
        assertEquals(ReleaseReply.Failed, broken.get(meta))
        val redirect = fixture { response(it.request(),302, headers=listOf("Location" to meta.toString())) }
        assertEquals(ReleaseReply.Failed, redirect.get(meta))
    }

    @Test fun rejectsCoercedAmbiguousMalformedOrUnboundedJson() {
        val invalid = listOf(
            json.replace("\"minSdk\":21", "\"minSdk\":21,\"minSdk\":23"),
            json.replace("\"stable\"", "false"), json.replace("\"sizeBytes\":3", "\"sizeBytes\":\"3\""),
            json.replace("\"sizeBytes\":3", "\"sizeBytes\":3e0"), json.replace("\"sizeBytes\":3", "\"sizeBytes\":3.0"),
            json.replace("\"sizeBytes\":3", "\"sizeBytes\":9223372036854775808"),
            json.replace("\"minSdk\":21", "\"minSdk\":2147483648"), json.replace("\"sizeBytes\":3", "\"sizeBytes\":129"),
            json + " {}", "$json!", json.replace("\"versionCode\":2,", ""), json.replace("{","{\"extra\":1,"),
            json.replace("第一行","a".repeat(4097)), json.replace("第一行","a".repeat(45000)),
            json.replace("第一行","\u0001"), json.replace("第一行","\\x"), json.replace("\"stable\"", "'stable'"),
            json.replace("cdn.invalid","other.invalid"), json.replace("https://cdn", "http://cdn"),
            json.replace("https://cdn", "https://user@cdn"), json.replace("tv.apk", "tv.apk#fragment"))
        for ((i,input) in invalid.withIndex()) {
            val t = fixture { response(it.request(), bytes=input.toByteArray()) }
            assertEquals("case $i", ReleaseReply.Failed, t.get(meta))
        }
        val invalidUtf8 = json.toByteArray().apply { this[1] = 0xff.toByte() }
        assertEquals(ReleaseReply.Failed, fixture { response(it.request(),bytes=invalidUtf8) }.get(meta))
    }

    @Test fun rejectsPartialAmbiguousCompressedAndTruncatedMetadata() {
        val n = json.toByteArray().size.toString()
        val headers = listOf(listOf("Content-Range" to "bytes 0-2/5"), listOf("Content-Encoding" to "gzip"),
            listOf("Content-Type" to "text/html"), listOf("Content-Type" to "application/json; charset=not-a-charset"),
            listOf("Content-Length" to "4"), listOf("Content-Length" to "50000"),
            listOf("Content-Length" to n,"Content-Length" to n),
            listOf("Transfer-Encoding" to "chunked","Content-Length" to n))
        for (h in headers) assertEquals(ReleaseReply.Failed, fixture { response(it.request(),bytes=json.toByteArray(),headers=h) }.get(meta))
    }

    @Test fun ambiguousOrUnsupportedTransferEncodingFailsBeforeReadingEitherBody() {
        val invalid = listOf(
            listOf(""), listOf("identity"), listOf("unknown"),
            listOf("chunked", "chunked"), listOf("chunked, chunked"),
            listOf("chunked, unknown")
        )
        for (values in invalid) {
            val headers = values.map { "Transfer-Encoding" to it }
            for (declareLength in listOf(false, true)) {
                fun framing(size: Int) = if (declareLength) headers + ("Content-Length" to size.toString()) else headers
                val b = Watched(byteArrayOf(1, 2, 3))
                val d = fixture { response(it.request(), headers = framing(3), body = b) }
                assertEquals(values.toString(), DownloadReply.Failed,
                    d.get(file, UpdateCancel()))
                assertTrue(b.closed)
                assertEquals(0, b.reads)
                val metadataBytes = json.toByteArray()
                val body = Watched(metadataBytes)
                val m = fixture { response(it.request(), headers = framing(metadataBytes.size), body = body) }
                assertEquals(values.toString(), ReleaseReply.Failed, m.get(meta))
                assertTrue(body.closed)
                assertEquals(0, body.reads)
            }
        }
    }

    @Test fun acceptsSingleHttp11ChunkedAndLengthlessHttp2ButRejectsChunkedOutsideHttp11() {
        val chunked = listOf("Transfer-Encoding" to "Chunked")
        val framing = listOf(Triple(Protocol.HTTP_1_1, chunked, true),
            Triple(Protocol.HTTP_2, emptyList(), true),
            Triple(Protocol.HTTP_1_0, chunked, false),
            Triple(Protocol.HTTP_2, chunked, false))
        for ((protocol, headers, expected) in framing) {
            val m = fixture { response(it.request(), bytes = json.toByteArray(), headers = headers, protocol = protocol) }
            assertEquals(expected, m.get(meta) is ReleaseReply.Found)
            val t = fixture { response(it.request(), bytes = byteArrayOf(2, 3), headers = headers, protocol = protocol) }
            val download = t.get(file, UpdateCancel())
            if (expected) assertArrayEquals(byteArrayOf(2, 3), (download as DownloadReply.Body).bytes.use { it.readBytes() })
            else assertEquals(DownloadReply.Failed, download)
        }
    }

    @Test fun acceptsOmittedContentTypeButRejectsAnExplicitNonJsonOrNonUtf8Type() {
        val valid = listOf(emptyList(), listOf("application/json"), listOf("Application/Json; charset=\"UTF-8\""))
        val invalid = listOf(listOf("text/plain"), listOf("application/json; charset=ISO-8859-1"),
            listOf("application/json", "application/json"))
        for (types in valid + invalid) {
            val t = fixture { response(it.request(), bytes = json.toByteArray(), headers = types.map { "Content-Type" to it }) }
            assertEquals(types.toString(), types in valid, t.get(meta) is ReleaseReply.Found)
        }
    }

    @Test fun apkRedirectsOnlyReturnApprovedExactHttpsTargetsNoAutomaticFollow() {
        for ((location, expected) in mapOf("new.apk" to URI("https://cdn.invalid/releases/new.apk"),
            "https://cdn.invalid/a/new.apk?version=2" to URI("https://cdn.invalid/a/new.apk?version=2"),
            "https://not.cdn.invalid/a" to null, "http://cdn.invalid/a" to null,
            "https://cdn.invalid:444/a" to null, "https://x@cdn.invalid/a" to null,
            "https://cdn.invalid/a#f" to null, "https://cdn.invalid/%2e%2e/a" to null)) {
            val body = Watched(byteArrayOf(0))
            var hits=0
            val t=fixture { hits++; response(it.request(),307,headers=listOf("Location" to location),body=body) }
            assertEquals(location, expected?.let { DownloadReply.Redirect(it) } ?: DownloadReply.Failed, t.get(file, UpdateCancel()))
            assertTrue(body.closed); assertEquals(1,hits)
        }
    }

    @Test fun apkChecksLengthEncodingAndBodyCeilingWithOrWithoutContentLength() {
        val empty = UpdateCancel()
        val overHeader = fixture { response(it.request(),headers=listOf("Content-Length" to "129")) }
        assertEquals(DownloadReply.Failed, overHeader.get(file,empty))
        val encoded = fixture { response(it.request(),headers=listOf("Content-Encoding" to "gzip")) }
        assertEquals(DownloadReply.Failed, encoded.get(file,empty))
        for ((n,actual) in listOf(3 to 2,2 to 3, -1 to 129)) {
            val b=Watched(ByteArray(actual))
            val t=fixture { response(it.request(),headers=if(n<0) emptyList() else listOf("Content-Length" to n.toString()),body=b) }
            val bytes=(t.get(file,empty) as DownloadReply.Body).bytes
            assertThrows(IOException::class.java) { bytes.readBytes() }; assertTrue(b.closed)
        }
        val b=Watched(byteArrayOf(1,2,3))
        val t=fixture { response(it.request(),headers=listOf("Content-Length" to "3"),body=b) }
        val stream=(t.get(file,empty) as DownloadReply.Body).bytes
        assertArrayEquals(byteArrayOf(1,2,3),stream.readBytes()); assertEquals(-1,stream.read())
        assertTrue(b.closed)
    }

    @Test fun cancelledOrUnapprovedDownloadNeverConnectsAndInFlightReadCloses() {
        val off=UpdateCancel().apply { cancel() }
        val none=fixture { error("unexpected request") }
        assertEquals(DownloadReply.Failed, none.get(file,off))
        assertEquals(DownloadReply.Failed, none.get(URI("https://other.invalid/a"),UpdateCancel()))
        val b=Watched(byteArrayOf(1,2,3)); val t=fixture { response(it.request(),body=b) }
        val cancel=UpdateCancel(); val stream=(t.get(file,cancel) as DownloadReply.Body).bytes
        assertEquals(1,stream.read()); cancel.cancel()
        assertThrows(IOException::class.java) { stream.read() }; assertTrue(b.closed)
        stream.close()
    }

    @Test fun coordinatorCanOfferAndDownloadButTransportNeverConfersInstallApproval() {
        val payload = byteArrayOf(21, 22, 23)
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }
        val urls = mutableListOf<HttpUrl>()
        val transport = fixture {
            val r = it.request()
            urls += r.url
            when (r.url.host) {
                "updates.invalid" -> response(r,bytes=json.replace("1".repeat(64),hash).toByteArray())
                "cdn.invalid" -> response(r,bytes=payload)
                else -> error("unexpected host")
            }
        }
        var discarded = false
        val coordinator = UpdateCoordinator(cfg, UpdatePorts(
            InstalledAppReader { InstalledApp("tv.tingmu.app",1,23,setOf("0".repeat(64))) },
            transport, transport,
            UpdateStaging { object : StagedDownload {
                val out = java.io.ByteArrayOutputStream()
                override fun write(buffer: ByteArray, count: Int) = out.write(buffer,0,count)
                override fun discard() { discarded=true }
                override fun seal(): SealedUpdate = object : SealedUpdate {
                    private val immutable = out.toByteArray()
                    override fun openStream() = immutable.inputStream()
                    override fun discard() { discarded=true }
                }
            } },
            ArchiveVerification { null }, // Fixture bytes aren't a verified Android archive.
            SystemInstallConfirmation { _, _ -> error("unverified bytes reached installer") },
            object : UpgradeCheckpoint {
                override fun read(): PendingUpgrade? = null
                override fun save(value: PendingUpgrade) { error("unverified install checkpoint") }
                override fun clear() { error("unexpected clear") }
            }
        ))
        assertTrue(coordinator.check() is UpdateState.Offered)
        assertEquals(UpdateState.Failed(UpdateError.VERIFY),coordinator.download(UpdateCancel()))
        assertTrue(discarded)
        assertEquals(listOf(meta.toASCIIString(),file.toASCIIString()),urls.map { it.toString() })
    }

    @Test fun cancelIsDeliveredToCallEvenWhileBlockedOnResponseHeaders() {
        val entered=CountDownLatch(1); val cancel=UpdateCancel()
        val t=fixture {
            entered.countDown()
            val until=System.nanoTime()+TimeUnit.SECONDS.toNanos(3)
            while (!it.call().isCanceled() && System.nanoTime()<until) Thread.sleep(10)
            assertTrue("underlying call not cancelled", it.call().isCanceled())
            throw IOException("fixture cancellation")
        }
        val worker=Executors.newSingleThreadExecutor()
        try {
            val reply=worker.submit<DownloadReply> { t.get(file,cancel) }
            assertTrue(entered.await(3,TimeUnit.SECONDS)); cancel.cancel()
            assertEquals(DownloadReply.Failed,reply.get(4,TimeUnit.SECONDS))
        } finally { worker.shutdownNow() }
    }
}
