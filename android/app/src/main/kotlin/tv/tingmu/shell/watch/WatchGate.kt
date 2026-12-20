package tv.tingmu.shell.watch

import java.net.URI
import tv.tingmu.shell.PlatformId

/** Kept in memory only. A new object binds each scan to its platform and this gate instance. */
internal class ScanAttempt(val platform: PlatformId)

/** Future trusted platform adapters only. No real provider is enabled. Neither function may
 * infer login from a cookie, a scanned phone, the page loading, or the demo timer. Return
 * false for unknown or expired evidence. Do not expose these methods to webpage content. */
internal interface OfficialWatchEvidence {
    fun hasCurrentOfficialQrSession(attempt: ScanAttempt): Boolean
    fun isAllowedShortDramaPage(attempt: ScanAttempt, exactTarget: URI): Boolean
}

private object NoVerifiedPlatform : OfficialWatchEvidence {
    override fun hasCurrentOfficialQrSession(attempt: ScanAttempt) = false
    override fun isAllowedShortDramaPage(attempt: ScanAttempt, exactTarget: URI) = false
}

internal enum class WatchEntry { HOME, HISTORY, EPISODE, PAGE_RESTORE, PLAY_KEY, EXTERNAL_LINK }

/** Single UI-thread coordinator for **every** future viewer entry or navigation, including
 * redirects. The viewer must synchronously open only the URI supplied to its action, without
 * caching a permit. An invalidation during the action stops the viewer and makes open return
 * false; the action must not reattach a stopped viewer. Deliver lifecycle, disconnect, expiry and revocation notifications on the
 * same thread. stopViewing must synchronously stop audio, release/detach the viewer and not
 * navigate to a fallback. Cold start, foreground and network recovery do not restore access. */
internal class WatchGate(
    initialPlatform: PlatformId,
    private val stopViewing: () -> Unit,
    private val evidence: OfficialWatchEvidence = NoVerifiedPlatform
) {
    private var selected = initialPlatform
    private var foreground = false
    private var connected = false
    private var pending: ScanAttempt? = null
    private val confirmed = mutableMapOf<PlatformId, ScanAttempt>()
    // Unique per action, so a synchronous callback cannot make an older open report success.
    private class Viewing(val attempt: ScanAttempt)
    private var viewing: Viewing? = null
    private var revision = Any()
    private val ready get() = foreground && connected

    fun foreground(active: Boolean) {
        if (foreground == active) return
        foreground = active
        reset()
    }

    fun connected(available: Boolean) {
        if (connected == available) return
        connected = available
        reset()
    }

    fun select(platform: PlatformId) {
        if (selected == platform) return
        selected = platform
        pending = null
        invalidateViewer()
    }

    /** Called for return/cancel or a failed/expired operation; stale callbacks are no-ops. */
    fun cancelScan(attempt: ScanAttempt) {
        if (pending === attempt) {
            pending = null
            revision = Any()
        }
    }

    fun beginScan(): ScanAttempt? {
        if (!ready) return null
        confirmed.remove(selected)
        val attempt = ScanAttempt(selected)
        pending = attempt
        invalidateViewer()
        return attempt.takeIf { pending === it }
    }

    /** Called only on completion of the matching official authorization, never on QR rotation. */
    fun completeScan(attempt: ScanAttempt): Boolean {
        if (!ready || pending !== attempt || selected != attempt.platform) return false
        val observed = revision
        val valid = checked { evidence.hasCurrentOfficialQrSession(attempt) }
        if (revision !== observed || pending !== attempt) return false
        pending = null
        if (valid) confirmed[selected] = attempt
        return valid
    }

    /** Applies to logout, expiry or revocation; an inactive site's logout cannot stop the other. */
    fun invalidate(platform: PlatformId) {
        confirmed.remove(platform)
        if (pending?.platform == platform) pending = null
        if (selected == platform || viewing?.attempt?.platform == platform) invalidateViewer()
    }

    fun open(platform: PlatformId, entry: WatchEntry, destination: URI, action: (URI) -> Unit): Boolean {
        if (!ready || platform != selected || entry == WatchEntry.EXTERNAL_LINK || !isHttpsPage(destination)) {
            return denyOpen()
        }
        val attempt = confirmed[platform] ?: return denyOpen()
        val observed = revision
        val current = checked { evidence.hasCurrentOfficialQrSession(attempt) }
        if (revision !== observed) return false
        if (!current) {
            invalidate(platform)
            return false
        }
        val allowed = checked { evidence.isAllowedShortDramaPage(attempt, destination) }
        if (revision !== observed || confirmed[platform] !== attempt) return false
        if (!allowed) return denyOpen()
        val admitted = Viewing(attempt)
        viewing = admitted
        try {
            action(destination)
        } catch (e: Exception) {
            invalidateViewer()
            throw e
        }
        return revision === observed && viewing === admitted && confirmed[platform] === attempt
    }

    /** Stop only the active viewer (e.g. episode entitlement withdrawn). A current QR session
     * may remain usable for another episode after a new per-target check. */
    fun stopWatch() = invalidateViewer()

    private fun reset() {
        pending = null
        confirmed.clear()
        invalidateViewer()
    }

    private fun denyOpen(): Boolean {
        invalidateViewer()
        return false
    }

    private fun invalidateViewer() {
        revision = Any()
        val wasViewing = viewing != null
        viewing = null
        if (wasViewing) stopViewing()
    }

    private inline fun checked(check: () -> Boolean) =
        try { check() } catch (_: Exception) { false }

    private fun isHttpsPage(uri: URI) =
        uri.scheme.equals("https", ignoreCase = true) && !uri.isOpaque &&
            uri.host != null && uri.rawUserInfo == null && uri.rawFragment == null &&
            (uri.port == -1 || uri.port == 443)
}
