package tv.tingmu.shell.update

import java.net.URI
import java.security.MessageDigest
import java.util.UUID

internal data class UpdatePorts(
    val installed: InstalledAppReader, val releases: ReleaseQuery, val download: UpdateDownload,
    val staging: UpdateStaging, val archive: ArchiveVerification,
    val system: SystemInstallConfirmation, val checkpoint: UpgradeCheckpoint,
    val daily: DailyCheckBudget? = null
)

/** Run operations on a single serialized worker. Transport/staging/Android adapters are absent
 * in this change. The cancel token is the only input intended for a concurrent UI callback.
 */
internal class UpdateCoordinator(config: UpdateConfig? = null, private val ports: UpdatePorts? = null) {
    private data class Policy(val metadataHost: String, val downloadHosts: Set<String>,
                              val limit: Long, val channel: String)
    private data class Offer(val release: Release, val installed: InstalledApp) {
        val notice get() = UpdateNotice(release.versionName, release.sizeBytes, release.notes)
    }
    private data class Prepared(val offer: Offer, val file: SealedUpdate, val approval: InstallApproval)

    private val policy = config?.takeIf { channelPattern.matches(it.channel) && it.maxDownloadBytes in 1..MAX_APK }
        ?.let { c -> UpdateAddress.backend(c)?.let { host ->
            UpdateAddress.hosts(c)?.let { Policy(host, it, c.maxDownloadBytes, c.channel) }
        } }
    private var offer: Offer? = null
    private var prepared: Prepared? = null
    private var cleanupFault = false

    var state: UpdateState = if (policy != null && ports != null) UpdateState.Idle else UpdateState.NotConfigured
        private set

    fun notice(playbackOrScanActive: Boolean): UpdateNotice? =
        if (playbackOrScanActive) null else (state as? UpdateState.Offered)?.notice

    /** Caller supplies a real clock's UTC day; persistence is required for automatic checks. */
    fun checkAutomatically(utcEpochDay: Long, playbackOrScanActive: Boolean): UpdateState {
        val p = ports ?: return set(UpdateState.NotConfigured)
        if (policy == null) return set(UpdateState.NotConfigured)
        if (playbackOrScanActive || utcEpochDay < 0 ||
            state == UpdateState.AwaitRestart || state is UpdateState.AwaitUser) return state
        val allowed = try { p.daily?.consume(utcEpochDay) == true } catch (_: Exception) { false }
        return if (allowed) check() else state
    }

    fun check(): UpdateState {
        val p = ports ?: return set(UpdateState.NotConfigured)
        val rules = policy ?: return set(UpdateState.NotConfigured)
        if (pending(p)) return state
        dropPrepared()
        offer = null
        if (cleanupFault) return fail(UpdateError.CLEANUP)
        val installed = readInstalled(p) ?: return fail(UpdateError.CHECK)
        // Only the four public request dimensions from the contract, bounded by local validation.
        val query = "packageName=${installed.packageName}&channel=${rules.channel}" +
            "&versionCode=${installed.versionCode}&sdk=${installed.sdk}"
        val url = URI("https", null, rules.metadataHost, -1, "/api/v1/tv/releases/latest", query, null)
        return try {
            when (val response = fetchRelease(p, url, rules.metadataHost)) {
                ReleaseReply.NoRelease -> set(UpdateState.Current)
                is ReleaseReply.Found -> accept(response.release, installed, rules)
                else -> fail(UpdateError.CHECK)
            }
        } catch (_: Exception) { fail(UpdateError.CHECK) }
    }

    private fun accept(release: Release, old: InstalledApp, rules: Policy): UpdateState {
        if (release.packageName != old.packageName || release.channel != rules.channel ||
            release.versionCode <= old.versionCode || release.versionName.isBlank() ||
            release.versionName.length > 128 || release.notes.length > 4096 || release.minSdk <= 0 ||
            release.sizeBytes !in 1..rules.limit || !sha256Pattern.matches(release.sha256) ||
            UpdateAddress.host(release.apkUrl) !in rules.downloadHosts) return fail(UpdateError.RESPONSE)
        if (release.minSdk > old.sdk) return fail(UpdateError.INCOMPATIBLE)
        val accepted = Offer(release, old)
        offer = accepted
        return set(UpdateState.Offered(accepted.notice))
    }

    fun defer(): UpdateState {
        // Back/later may drop an offer, but a verified stage needs its own cancellation token.
        if (prepared != null || offer == null) return state
        offer = null
        return if (cleanupFault) fail(UpdateError.CLEANUP) else set(UpdateState.Deferred)
    }

    /** Read the stream with the advertised length as a strict write limit and compute its hash. */
    fun download(cancel: UpdateCancel): UpdateState {
        val p = ports ?: return set(UpdateState.NotConfigured)
        val rules = policy ?: return set(UpdateState.NotConfigured)
        if (pending(p)) return state
        val target = offer ?: return state
        dropPrepared()
        if (cleanupFault) return fail(UpdateError.CLEANUP)
        val old = readInstalled(p)
        if (old == null || old != target.installed) { offer = null; return fail(UpdateError.CHANGED) }
        if (prepareDownload(p, rules, target, old, cancel) == UpdateState.Cancelled) offer = null
        return if (cleanupFault) fail(UpdateError.CLEANUP) else state
    }

    private fun prepareDownload(p: UpdatePorts, rules: Policy, target: Offer, old: InstalledApp,
                                cancel: UpdateCancel): UpdateState {
        var draft: StagedDownload? = null
        var sealed: SealedUpdate? = null
        try {
            if (cancel.cancelled) return set(UpdateState.Cancelled)
            val source = fetchBody(p, target.release.apkUrl, rules.downloadHosts, cancel)
                ?: return if (cancel.cancelled) set(UpdateState.Cancelled) else fail(UpdateError.DOWNLOAD)
            val sha = MessageDigest.getInstance("SHA-256")
            source.use { input ->
                if (cancel.cancelled) return set(UpdateState.Cancelled)
                val buffer = ByteArray(32 * 1024)
                val writer = p.staging.create()
                draft = writer
                var written = 0L
                while (true) {
                    if (cancel.cancelled) return set(UpdateState.Cancelled)
                    val len = minOf(buffer.size.toLong(), target.release.sizeBytes - written + 1).toInt()
                    val count = input.read(buffer, 0, len)
                    if (cancel.cancelled) return set(UpdateState.Cancelled)
                    if (count == -1) break
                    if (count <= 0 || count > len || count.toLong() > target.release.sizeBytes - written)
                        return fail(UpdateError.DOWNLOAD)
                    sha.update(buffer, 0, count)
                    writer.write(buffer, count)
                    written += count
                }
                if (written != target.release.sizeBytes ||
                    !sha.digest().hex().equals(target.release.sha256, ignoreCase = true)) return fail(UpdateError.VERIFY)
            }
            if (cancel.cancelled) return set(UpdateState.Cancelled)
            val file = checkNotNull(draft).seal()
            sealed = file
            draft = null
            if (!matchesSealed(file, target.release, cancel)) return if (cancel.cancelled)
                set(UpdateState.Cancelled) else fail(UpdateError.VERIFY)
            val apk = try { p.archive.verify(file) } catch (_: Exception) { null }
            if (cancel.cancelled) return set(UpdateState.Cancelled)
            if (apk == null || apk.packageName != old.packageName || apk.versionCode != target.release.versionCode ||
                apk.minSdk != target.release.minSdk || apk.minSdk > old.sdk ||
                normalizedSigners(apk.signerSha256) != old.signerSha256) return fail(UpdateError.VERIFY)
            val approval = InstallApproval()
            prepared = Prepared(target, file, approval)
            sealed = null
            return set(UpdateState.AwaitUser(target.notice, approval))
        } catch (_: Exception) {
            return if (cancel.cancelled) set(UpdateState.Cancelled) else fail(UpdateError.DOWNLOAD)
        } finally {
            draft?.let { release(it::discard) }
            sealed?.let { release(it::discard) }
        }
    }

    /** Consume only the approval object displayed with this exact stage, including cancellation.
     * A stale callback must not read ports or modify the current verified bytes.
     */
    fun confirmInstall(approval: InstallApproval, userApproved: Boolean): UpdateState {
        val p = ports ?: return set(UpdateState.NotConfigured)
        if (policy == null) return set(UpdateState.NotConfigured)
        if (state !is UpdateState.AwaitUser) return state
        val ready = prepared ?: return fail(UpdateError.CHANGED)
        if (ready.approval !== approval) return state
        prepared = null
        offer = null
        var result: UpdateState
        try {
            result = when {
                !userApproved -> UpdateState.Cancelled
                cleanupFault -> UpdateState.Failed(UpdateError.CLEANUP)
                readInstalled(p) != ready.offer.installed -> UpdateState.Failed(UpdateError.CHANGED)
                p.checkpoint.read() != null -> UpdateState.AwaitRestart
                else -> requestSystem(p, ready)
            }
        } catch (_: Exception) {
            result = UpdateState.Failed(UpdateError.SYSTEM)
        } finally {
            release(ready.file::discard)
        }
        return if (cleanupFault && result != UpdateState.AwaitRestart) fail(UpdateError.CLEANUP) else set(result)
    }

    /** Call from OS rejection/cancellation observer for this one handoff, not a page result. */
    fun systemDidNotInstall(requestId: UUID, cancelled: Boolean): UpdateState {
        val p = ports ?: return set(UpdateState.NotConfigured)
        if (policy == null) return set(UpdateState.NotConfigured)
        // A transient verify failure must not orphan a correctly identified terminal result.
        if (state != UpdateState.AwaitRestart && state != UpdateState.Failed(UpdateError.RESTART)) return state
        return try {
            if (p.checkpoint.read()?.requestId != requestId) return state
            p.checkpoint.clear()
            if (cleanupFault) fail(UpdateError.CLEANUP)
            else if (cancelled) set(UpdateState.Cancelled) else fail(UpdateError.SYSTEM)
        } catch (_: Exception) { set(UpdateState.AwaitRestart) }
    }

    /** Call on process startup with a real installed-version reader. Never install automatically. */
    fun verifyAfterRestart(): UpdateState {
        val p = ports ?: return set(UpdateState.NotConfigured)
        if (policy == null) return set(UpdateState.NotConfigured)
        val marker = try { p.checkpoint.read() } catch (_: Exception) {
            return failAndRetire(UpdateError.RESTART)
        } ?: return state
        dropPrepared()
        offer = null
        val current = readInstalled(p) ?: return fail(UpdateError.RESTART)
        val markerSigners = normalizedSigners(marker.signerSha256)
        val comparable = marker.previousVersion > 0 && marker.targetVersion > marker.previousVersion &&
            current.packageName == marker.packageName && markerSigners != null &&
            current.signerSha256 == markerSigners
        // An unchanged installation only proves the update has not landed yet.
        if (comparable && current.versionCode == marker.previousVersion) return set(UpdateState.AwaitRestart)
        if (!comparable || current.versionCode != marker.targetVersion) return fail(UpdateError.RESTART)
        return try {
            p.checkpoint.clear()
            set(UpdateState.Updated(current.versionCode))
        } catch (_: Exception) { fail(UpdateError.RESTART) }
    }

    private fun requestSystem(p: UpdatePorts, ready: Prepared): UpdateState {
        val old = ready.offer.installed
        val requestId = UUID.randomUUID()
        p.checkpoint.save(PendingUpgrade(requestId, old.packageName, old.versionCode,
            ready.offer.release.versionCode, old.signerSha256))
        val result = try { p.system.request(ready.file, requestId) } catch (_: Exception) {
            // Android may have accepted an immutable copy already. Do not permit a duplicate.
            return UpdateState.AwaitRestart
        }
        if (result == SystemOutcome.HANDED_OFF) return UpdateState.AwaitRestart
        p.checkpoint.clear()
        return if (result == SystemOutcome.CANCELLED) UpdateState.Cancelled else UpdateState.Failed(UpdateError.SYSTEM)
    }

    private fun pending(p: UpdatePorts): Boolean = try {
        if (p.checkpoint.read() == null) false else {
            dropPrepared()
            offer = null
            set(UpdateState.AwaitRestart)
            true
        }
    } catch (_: Exception) {
        failAndRetire(UpdateError.CHANGED)
        true
    }

    private fun failAndRetire(error: UpdateError): UpdateState {
        dropPrepared()
        offer = null
        return fail(if (cleanupFault) UpdateError.CLEANUP else error)
    }

    private fun readInstalled(p: UpdatePorts): InstalledApp? {
        val read = try { p.installed.read() } catch (_: Exception) { null } ?: return null
        if (!packagePattern.matches(read.packageName) || read.packageName.length > 255 ||
            read.versionCode <= 0 || read.sdk <= 0) return null
        return read.copy(signerSha256 = normalizedSigners(read.signerSha256) ?: return null)
    }

    private fun matchesSealed(file: SealedUpdate, release: Release, cancel: UpdateCancel): Boolean {
        return try {
            file.openStream().use { input ->
                val hash = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(32 * 1024)
                var count = 0L
                while (!cancel.cancelled) {
                    val len = minOf(buf.size.toLong(), release.sizeBytes - count + 1).toInt()
                    val n = input.read(buf, 0, len)
                    if (n == -1) return count == release.sizeBytes &&
                        hash.digest().hex().equals(release.sha256, ignoreCase = true) && !cancel.cancelled
                    if (n <= 0 || n > len || n.toLong() > release.sizeBytes - count) return false
                    hash.update(buf, 0, n)
                    count += n
                }
                false
            }
        } catch (_: Exception) { false }
    }

    private fun fetchRelease(p: UpdatePorts, start: URI, host: String): ReleaseReply {
        var url = start
        repeat(6) {
            when (val response = p.releases.get(url)) {
                is ReleaseReply.Redirect -> url = UpdateAddress.redirect(url, response.location, setOf(host))
                    ?: return ReleaseReply.Failed
                else -> return response
            }
        }
        return ReleaseReply.Failed
    }

    private fun fetchBody(p: UpdatePorts, start: URI, hosts: Set<String>, cancel: UpdateCancel): java.io.InputStream? {
        var url = start
        repeat(6) {
            if (cancel.cancelled) return null
            when (val response = p.download.get(url, cancel)) {
                is DownloadReply.Redirect -> url = UpdateAddress.redirect(url, response.location, hosts) ?: return null
                is DownloadReply.Body -> return response.bytes
                DownloadReply.Failed -> return null
            }
        }
        return null
    }

    private fun dropPrepared() {
        val file = prepared?.file
        prepared = null
        if (file != null) release(file::discard)
    }

    private fun release(releaseResource: () -> Unit) {
        try { releaseResource() } catch (_: Exception) { cleanupFault = true }
    }

    private fun set(value: UpdateState): UpdateState { state = value; return value }
    private fun fail(error: UpdateError) = set(UpdateState.Failed(error))
    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    private companion object { const val MAX_APK = 1_073_741_824L }
}
