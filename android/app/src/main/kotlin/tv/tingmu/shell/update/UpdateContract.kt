package tv.tingmu.shell.update

import java.io.InputStream
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal data class UpdateConfig(
    val backendOrigin: URI, val downloadHosts: Set<String>, val maxDownloadBytes: Long,
    val channel: String = "stable"
)

internal data class InstalledApp(
    val packageName: String, val versionCode: Long, val sdk: Int, val signerSha256: Set<String>
)

/** Typed response from the trusted HTTP/JSON adapter. Notes are plain text, never markup. */
internal data class Release(
    val packageName: String, val channel: String, val versionCode: Long, val versionName: String,
    val notes: String, val minSdk: Int, val apkUrl: URI, val sizeBytes: Long, val sha256: String
)

internal data class UpdateNotice(val versionName: String, val sizeBytes: Long, val notes: String)
/** Single-use, process-local object identity of one verified staged file; never persisted. */
internal class InstallApproval

internal enum class UpdateError { CHECK, RESPONSE, INCOMPATIBLE, DOWNLOAD, VERIFY, CHANGED, SYSTEM, CLEANUP, RESTART }
internal sealed interface UpdateState {
    object Idle : UpdateState
    object NotConfigured : UpdateState
    object Current : UpdateState
    data class Offered(val notice: UpdateNotice) : UpdateState
    data class AwaitUser(val notice: UpdateNotice, val approval: InstallApproval) : UpdateState
    object Deferred : UpdateState
    object Cancelled : UpdateState
    object AwaitRestart : UpdateState
    data class Updated(val version: Long) : UpdateState
    data class Failed(val reason: UpdateError) : UpdateState
}

internal sealed interface ReleaseReply {
    object NoRelease : ReleaseReply // HTTP 204 only; failure is never a "no release" result.
    data class Found(val release: Release) : ReleaseReply // Valid, strictly typed HTTP 200 JSON.
    data class Redirect(val location: URI) : ReleaseReply
    object Failed : ReleaseReply
}

internal sealed interface DownloadReply {
    /** The caller closes any returned stream. Adapters must dispose other responses. */
    data class Body(val bytes: InputStream) : DownloadReply
    data class Redirect(val location: URI) : DownloadReply
    object Failed : DownloadReply
}

/** These ports make exactly one request to an approved URL and must never auto-follow redirects.
 * Do not send user/device identifiers or credentials. Enforce trusted TLS, timeouts and
 * conservative JSON limits; reject malformed/non-integer metadata rather than coerce it.
 */
internal fun interface ReleaseQuery { fun get(url: URI): ReleaseReply }
internal fun interface UpdateDownload { fun get(url: URI, cancel: UpdateCancel): DownloadReply }
internal fun interface InstalledAppReader { fun read(): InstalledApp? }

internal class UpdateCancel {
    private val flag = AtomicBoolean()
    fun cancel() { flag.set(true) }
    val cancelled get() = flag.get()
}

internal interface StagedDownload {
    fun write(buffer: ByteArray, count: Int)
    // On success ownership transfers; on failure the draft must still support discard().
    fun seal(): SealedUpdate
    fun discard()
}

/** Opaque immutable bytes, private to the app, never backed by mutable/shared input. */
internal interface SealedUpdate {
    fun openStream(): InputStream
    fun discard()
}
internal fun interface UpdateStaging { fun create(): StagedDownload }

/** Inspect exactly the sealed bytes. An adapter must verify the APK signature, not merely
 * parse its metadata/certificate or trust an HTTP header. Return null on uncertainty.
 */
internal data class VerifiedArchive(
    val packageName: String, val versionCode: Long, val minSdk: Int, val signerSha256: Set<String>
)
internal fun interface ArchiveVerification { fun verify(artifact: SealedUpdate): VerifiedArchive? }

internal enum class SystemOutcome { HANDED_OFF, CANCELLED, FAILED }
internal fun interface SystemInstallConfirmation {
    /** Only the native Android system confirmation flow is allowed. No background install.
     * HANDED_OFF means the platform took ownership of an immutable copy before returning.
     * It does not mean the update installed. CANCELLED/FAILED require terminal evidence that
     * Android did not take the package; throwing means the outcome is uncertain. Report async
     * terminal results on the serialized worker after request() returns, with the same ID.
     */
    fun request(artifact: SealedUpdate, requestId: UUID): SystemOutcome
}

/** Persistence adapter stores this atomic, metadata-only marker, without a URL or artifact. */
internal data class PendingUpgrade(
    val requestId: UUID, val packageName: String, val previousVersion: Long,
    val targetVersion: Long, val signerSha256: Set<String>
)
internal interface UpgradeCheckpoint {
    fun read(): PendingUpgrade?
    fun save(value: PendingUpgrade)
    fun clear()
}

/** Persist the last eligible UTC day atomically. Null port disables automatic requests.
 * Return false for the same or an earlier UTC day, even across restart/clock rollback.
 */
internal fun interface DailyCheckBudget { fun consume(utcEpochDay: Long): Boolean }

internal object UpdateAddress {
    private val configuredHost = Regex("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")
    fun host(url: URI): String? {
        if (!url.scheme.equals("https", true) || url.isOpaque || url.rawUserInfo != null ||
            url.rawFragment != null || (url.port != -1 && url.port != 443)) return null
        return url.host?.lowercase(Locale.ROOT)?.takeIf(configuredHost::matches)
    }
    fun backend(config: UpdateConfig): String? = host(config.backendOrigin)?.takeIf {
        config.backendOrigin.rawPath in setOf("", "/") && config.backendOrigin.rawQuery == null
    }
    fun hosts(config: UpdateConfig): Set<String>? = config.downloadHosts
        .map { it.lowercase(Locale.ROOT) }.toSet().takeIf { names ->
            names.isNotEmpty() && names.all { configuredHost.matches(it) && !it.contains("..") }
        }
    fun redirect(from: URI, target: URI, allowed: Set<String>): URI? =
        from.resolve(target).takeIf { host(it) in allowed }
}

internal val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+")
internal val channelPattern = Regex("[a-z][a-z0-9_-]{0,31}")
internal val sha256Pattern = Regex("[0-9a-fA-F]{64}")
internal fun normalizedSigners(signers: Set<String>): Set<String>? =
    signers.takeIf { it.isNotEmpty() && it.all(sha256Pattern::matches) }
        ?.map { it.lowercase(Locale.ROOT) }?.toSet()
