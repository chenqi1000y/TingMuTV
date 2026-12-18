package tv.tingmu.shell.viewer

import java.net.URI
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.watch.OfficialWatchEvidence
import tv.tingmu.shell.watch.ScanAttempt
import tv.tingmu.shell.watch.WatchEntry
import tv.tingmu.shell.watch.WatchGate

/** In-memory single foreground host. There is no platform adapter enabled by default.
 * Construct and drive it on the UI thread. Supply future devices' actual lifecycle events;
 * creating this controller does not configure a network route or grant playback.
 */
internal class GuardedViewer(
    initialPlatform: PlatformId,
    private val pages: ViewerPages = ViewerPages { _, _, _ -> false },
    private val factory: IsolatedViewerFactory = IsolatedViewerFactory { _, _, _ -> null },
    evidence: OfficialWatchEvidence? = null
) {
    private var selected = initialPlatform
    private var foreground = false
    private var connected = false
    private var revision = Any()
    private var disposed = false
    // If a trusted backend could not confirm synchronous cleanup, no new surface may be made.
    var cleanupFailed = false
        private set
    private val thread = Thread.currentThread()
    private var active: Surface? = null
    private var routing = false
    private var tearingDown = false
    private val gate = if (evidence == null) WatchGate(initialPlatform, ::closeSurface)
        else WatchGate(initialPlatform, ::closeSurface, evidence)

    private class Surface(
        val id: SurfaceId, val platform: PlatformId, val kind: PageKind, val handle: IsolatedViewer,
        val attempt: ScanAttempt?, var page: URI
    ) {
        var fullscreen = false
        val history = ArrayDeque<URI>()
    }

    private val ready get() = foreground && connected && !disposed && !cleanupFailed
    private fun checkThread() = check(Thread.currentThread() === thread) { "Viewer must run on its owner thread" }

    fun foreground(value: Boolean) {
        checkThread()
        if (disposed || foreground == value) return
        foreground = value
        revision = Any()
        gate.foreground(value)
        closeSurface()
    }

    fun connected(value: Boolean) {
        checkThread()
        if (disposed || connected == value) return
        connected = value
        revision = Any()
        gate.connected(value)
        closeSurface()
    }

    fun select(platform: PlatformId) {
        checkThread()
        if (disposed || selected == platform) return
        selected = platform
        revision = Any()
        gate.select(platform)
        closeSurface()
    }

    /** Drive for a specific platform's logout, expiry or authorization revocation. */
    fun invalidate(platform: PlatformId) {
        checkThread()
        if (platform == selected) revision = Any()
        gate.invalidate(platform)
        if (active?.platform == platform) closeSurface()
    }

    fun dispose() {
        checkThread()
        if (disposed) return
        disposed = true
        revision = Any()
        gate.foreground(false)
        closeSurface()
    }

    // Native ports and policy callbacks may synchronously invalidate lifecycle state, but may
    // not start another routed action before this action/release has returned.
    private inline fun <T> route(rejected: T, action: () -> T): T {
        checkThread()
        if (routing || tearingDown) return rejected
        routing = true
        try { return action() } finally { routing = false }
    }

    fun showLogin(exactPage: URI): SurfaceId? = route(null) {
        val previous = active
        if (previous != null && !closeOwned(previous)) return@route null
        val platform = selected
        if (!isAllowed(platform, PageKind.LOGIN_ONLY, exactPage)) return@route null
        val attempt = gate.beginScan() ?: return@route null
        val surface = create(platform, PageKind.LOGIN_ONLY, exactPage, attempt)
        if (surface == null) gate.cancelScan(attempt)
        surface?.id
    }

    /** Trusted official adapter callback; QR display, tap, page load and demo never call it. */
    fun confirmOfficialLogin(id: SurfaceId): Boolean = route(false) {
        val surface = active?.takeIf { it.id === id } ?: return@route false
        val attempt = surface.attempt ?: return@route false
        val observed = revision
        if (!isAllowed(surface.platform, surface.kind, surface.page)) {
            closeOwned(surface)
            return@route false
        }
        if (!owns(surface, observed)) return@route false
        val confirmed = gate.completeScan(attempt)
        if (!owns(surface, observed)) return@route false
        val closed = closeOwned(surface)
        if (cleanupFailed) gate.invalidate(surface.platform)
        confirmed && closed
    }

    /** No browser view is created before fresh WatchGate evidence and isolation authorization. */
    fun openWatch(entry: WatchEntry, exactPage: URI): SurfaceId? = route(null) {
        if (entry == WatchEntry.EXTERNAL_LINK) return@route null
        val platform = selected
        val previous = active
        if (!isAllowed(platform, PageKind.WATCH, exactPage)) {
            previous?.let(::closeOwned)
            return@route null
        }
        if (previous?.kind == PageKind.LOGIN_ONLY && !closeOwned(previous)) return@route null
        if (!ready) return@route null
        val observed = revision
        var opened: Surface? = null
        val accepted = gate.open(platform, entry, exactPage) { allowed ->
            if (revision !== observed || !ready || selected != platform) return@open
            val now = active
            opened = if (now?.kind == PageKind.WATCH && now.platform == platform) {
                now.takeIf { loadWatchPage(it, allowed) }
            } else create(platform, PageKind.WATCH, allowed)
        }
        opened?.takeIf { accepted && owns(it, observed) }?.id
    }

    /** Trusted interception: cancel browser-driven main-frame loads first, then call this.
     * Unverified destinations are not loaded; no fallback to an external browser/intent.
     */
    fun redirected(id: SurfaceId, exactPage: URI): Boolean = route(false) {
        val surface = active?.takeIf { it.id === id } ?: return@route false
        if (!isAllowed(surface.platform, surface.kind, exactPage)) {
            closeOwned(surface)
            return@route false
        }
        when (surface.kind) {
            PageKind.LOGIN_ONLY -> operate(surface) { operation ->
                // Permit a previously verified rotation route only inside the login surface.
                if (surface.page != exactPage && !operation.call { surface.handle.loadExact(exactPage) })
                    return@operate
                surface.page = exactPage
            }
            PageKind.WATCH -> guarded(surface, WatchEntry.EPISODE, exactPage) { loadWatchPage(surface, it) }
        }
    }

    fun enterFullscreen(id: SurfaceId): Boolean = route(false) {
        val surface = active?.takeIf { it.id === id && it.kind == PageKind.WATCH } ?: return@route false
        guarded(surface, WatchEntry.PLAY_KEY, surface.page) {
            operate(surface) { operation ->
                if (!surface.fullscreen && !operation.call { surface.handle.enterFullscreen() }) return@operate
                surface.fullscreen = true
            }
        }
    }

    /** Only the finite remote-key vocabulary is exposed; no raw keycodes, input text or scripts. */
    fun remote(id: SurfaceId, key: RemoteKey): Boolean = route(false) {
        if (key == RemoteKey.BACK) return@route doBack(id) != BackResult.IGNORED
        val surface = active?.takeIf { it.id === id } ?: return@route false
        if (surface.kind == PageKind.LOGIN_ONLY) {
            if (key == RemoteKey.PLAY) return@route false
            if (!isAllowed(surface.platform, surface.kind, surface.page)) {
                closeOwned(surface)
                return@route false
            }
            return@route operate(surface) { it.call { surface.handle.sendKey(key) } }
        }
        guarded(surface, WatchEntry.PLAY_KEY, surface.page) {
            operate(surface) { it.call { surface.handle.sendKey(key) } }
        }
    }

    fun back(id: SurfaceId): BackResult = route(BackResult.IGNORED) { doBack(id) }

    private fun doBack(id: SurfaceId): BackResult {
        val surface = active?.takeIf { it.id === id } ?: return BackResult.IGNORED
        if (surface.kind == PageKind.WATCH) {
            var dismissed = false
            val checked = guarded(surface, WatchEntry.PAGE_RESTORE, surface.page) {
                operate(surface) { it.call { dismissed = surface.handle.dismissOverlay() } }
            }
            if (!checked) return BackResult.PLATFORM_CARD
            if (dismissed) return BackResult.OVERLAY
        }
        if (surface.fullscreen) {
            val finished = guarded(surface, WatchEntry.PAGE_RESTORE, surface.page) {
                operate(surface) { operation ->
                    if (operation.call { surface.handle.exitFullscreenAndStopMedia() }) surface.fullscreen = false
                }
            }
            if (finished) return BackResult.FULLSCREEN
        } else if (surface.kind == PageKind.WATCH && surface.history.isNotEmpty()) {
            val previous = surface.history.last()
            val restored = guarded(surface, WatchEntry.HISTORY, previous) { allowed ->
                operate(surface) { operation ->
                    if (!operation.call { surface.handle.stopMedia() }) return@operate
                    if (!operation.call { surface.handle.loadExact(allowed) }) return@operate
                    surface.page = allowed
                    surface.history.removeLast()
                }
            }
            if (restored) return BackResult.PREVIOUS_PAGE
        }
        closeOwned(surface)
        return BackResult.PLATFORM_CARD
    }

    private fun guarded(surface: Surface, entry: WatchEntry, page: URI, work: (URI) -> Boolean): Boolean {
        val observed = revision
        if (!isAllowed(surface.platform, PageKind.WATCH, page)) { closeOwned(surface); return false }
        if (!owns(surface, observed)) return false
        var done = false
        val accepted = gate.open(surface.platform, entry, page) { allowed ->
            if (owns(surface, observed)) done = work(allowed)
        }
        return accepted && done && owns(surface, observed)
    }

    private fun loadWatchPage(surface: Surface, allowed: URI): Boolean = operate(surface) { operation ->
        if (surface.page == allowed) return@operate
        if (surface.fullscreen) {
            if (!operation.call { surface.handle.exitFullscreenAndStopMedia() }) return@operate
            surface.fullscreen = false
        } else if (!operation.call { surface.handle.stopMedia() }) return@operate
        if (!operation.call { surface.handle.loadExact(allowed) }) return@operate
        if (surface.history.size == 8) surface.history.removeFirst()
        surface.history.addLast(surface.page)
        surface.page = allowed
    }

    private fun create(platform: PlatformId, kind: PageKind, page: URI, attempt: ScanAttempt? = null): Surface? {
        if (!ready || selected != platform || active != null || tearingDown) return null
        val observed = revision
        val id = SurfaceId()
        // The outer route still owns the prepare phase, even before a handle is available.
        val handle = try { factory.prepare(platform, kind, id) }
            catch (_: Exception) { cleanupFailed = true; null } ?: return null
        if (revision !== observed || active != null || !ready || selected != platform) {
            release(handle)
            return null
        }
        val surface = Surface(id, platform, kind, handle, attempt, page)
        active = surface
        return surface.takeIf { operate(it) { call -> call.call { handle.loadExact(page) } } }
    }

    private fun owns(surface: Surface, observed: Any) =
        active === surface && revision === observed && selected == surface.platform && ready

    private inner class Operation(private val surface: Surface, private val observed: Any) {
        fun valid() = owns(surface, observed)

        // A synchronous lifecycle or revocation callback can destroy this surface during a
        // native call. Never touch its handle or update its history after such a callback.
        inline fun call(native: () -> Unit): Boolean {
            if (!valid()) return false
            native()
            return valid()
        }
    }

    private inline fun operate(surface: Surface, work: (Operation) -> Unit): Boolean {
        val operation = Operation(surface, revision)
        if (!operation.valid()) return false
        try { work(operation) } catch (_: Exception) {
            closeOwned(surface)
            return false
        }
        return operation.valid()
    }

    private fun closeSurface() {
        active?.let(::closeOwned)
    }

    private fun closeOwned(closing: Surface): Boolean {
        if (active !== closing) return false
        active = null // Invalidate old callbacks before invoking native cleanup.
        val closingRevision = Any()
        revision = closingRevision
        closing.attempt?.let(gate::cancelScan)
        release(closing.handle)
        return revision === closingRevision && ready
    }

    private fun release(handle: IsolatedViewer) {
        tearingDown = true
        var stopped = false
        var destroyed = false
        try {
            try { handle.stopMedia(); stopped = true } catch (_: Exception) { /* fail closed */ }
            finally {
                try { handle.detachAndDestroy(); destroyed = true } catch (_: Exception) { /* fail closed */ }
            }
        } finally {
            if (!stopped || !destroyed) cleanupFailed = true
            tearingDown = false
        }
    }

    private fun isAllowed(platform: PlatformId, kind: PageKind, page: URI): Boolean {
        if (!ready || selected != platform || !page.scheme.equals("https", ignoreCase = true) ||
            page.isOpaque || page.host == null || page.rawUserInfo != null || page.rawFragment != null ||
            (page.port != -1 && page.port != 443)) return false
        val observed = revision
        val allowed = try { pages.allows(platform, kind, page) } catch (_: Exception) { false }
        return allowed && ready && revision === observed
    }
}
