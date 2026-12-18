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

    fun showLogin(exactPage: URI): SurfaceId? {
        checkThread()
        closeSurface()
        val platform = selected
        if (!isAllowed(platform, PageKind.LOGIN_ONLY, exactPage)) return null
        val attempt = gate.beginScan() ?: return null
        val surface = create(platform, PageKind.LOGIN_ONLY, exactPage, attempt)
        if (surface == null) gate.cancelScan(attempt)
        return surface?.id
    }

    /** Trusted official adapter callback; QR display, tap, page load and demo never call it. */
    fun confirmOfficialLogin(id: SurfaceId): Boolean {
        checkThread()
        val surface = active?.takeIf { it.id === id } ?: return false
        val attempt = surface.attempt ?: return false
        if (!isAllowed(surface.platform, surface.kind, surface.page)) {
            if (active === surface) closeSurface()
            return false
        }
        if (active !== surface) return false
        val confirmed = gate.completeScan(attempt)
        if (active !== surface) return false
        closeSurface()
        if (cleanupFailed) gate.invalidate(surface.platform)
        return confirmed && ready
    }

    /** No browser view is created before fresh WatchGate evidence and isolation authorization. */
    fun openWatch(entry: WatchEntry, exactPage: URI): SurfaceId? {
        checkThread()
        if (entry == WatchEntry.EXTERNAL_LINK) return null
        val platform = selected
        if (!isAllowed(platform, PageKind.WATCH, exactPage)) { closeSurface(); return null }
        if (active?.kind == PageKind.LOGIN_ONLY) closeSurface()
        if (!ready) return null
        var opened: Surface? = null
        val accepted = gate.open(platform, entry, exactPage) { allowed ->
            val now = active
            opened = if (now?.kind == PageKind.WATCH && now.platform == platform) {
                now.takeIf { loadWatchPage(it, allowed) }
            } else create(platform, PageKind.WATCH, allowed)
        }
        return opened?.takeIf { accepted && ready && active === it }?.id
    }

    /** Trusted interception: cancel browser-driven main-frame loads first, then call this.
     * Unverified destinations are not loaded; no fallback to an external browser/intent.
     */
    fun redirected(id: SurfaceId, exactPage: URI): Boolean {
        checkThread()
        val surface = active?.takeIf { it.id === id } ?: return false
        if (!isAllowed(surface.platform, surface.kind, exactPage)) { closeSurface(); return false }
        return when (surface.kind) {
            PageKind.LOGIN_ONLY -> operate(surface) {
                // Permit a previously verified rotation route only inside the login surface.
                if (surface.page != exactPage) surface.handle.loadExact(exactPage)
                surface.page = exactPage
            }
            PageKind.WATCH -> guarded(surface, WatchEntry.EPISODE, exactPage) { loadWatchPage(surface, it) }
        }
    }

    fun enterFullscreen(id: SurfaceId): Boolean {
        checkThread()
        val surface = active?.takeIf { it.id === id && it.kind == PageKind.WATCH } ?: return false
        return guarded(surface, WatchEntry.PLAY_KEY, surface.page) {
            operate(surface) {
                if (!surface.fullscreen) surface.handle.enterFullscreen()
                surface.fullscreen = true
            }
        }
    }

    /** Only the finite remote-key vocabulary is exposed; no raw keycodes, input text or scripts. */
    fun remote(id: SurfaceId, key: RemoteKey): Boolean {
        checkThread()
        if (key == RemoteKey.BACK) return back(id) != BackResult.IGNORED
        val surface = active?.takeIf { it.id === id } ?: return false
        if (surface.kind == PageKind.LOGIN_ONLY) {
            if (key == RemoteKey.PLAY) return false
            if (!isAllowed(surface.platform, surface.kind, surface.page)) { closeSurface(); return false }
            return operate(surface) { surface.handle.sendKey(key) }
        }
        return guarded(surface, WatchEntry.PLAY_KEY, surface.page) {
            operate(surface) { surface.handle.sendKey(key) }
        }
    }

    fun back(id: SurfaceId): BackResult {
        checkThread()
        val surface = active?.takeIf { it.id === id } ?: return BackResult.IGNORED
        if (surface.kind == PageKind.WATCH) {
            var dismissed = false
            val checked = guarded(surface, WatchEntry.PAGE_RESTORE, surface.page) {
                operate(surface) { dismissed = surface.handle.dismissOverlay() }
            }
            if (!checked) return BackResult.PLATFORM_CARD
            if (dismissed) return BackResult.OVERLAY
        }
        if (surface.fullscreen) {
            val finished = guarded(surface, WatchEntry.PAGE_RESTORE, surface.page) {
                operate(surface) {
                    surface.handle.exitFullscreenAndStopMedia()
                    surface.fullscreen = false
                }
            }
            if (finished) return BackResult.FULLSCREEN
        } else if (surface.kind == PageKind.WATCH && surface.history.isNotEmpty()) {
            val previous = surface.history.last()
            val restored = guarded(surface, WatchEntry.HISTORY, previous) { allowed ->
                operate(surface) {
                    surface.handle.stopMedia()
                    surface.handle.loadExact(allowed)
                    surface.page = allowed
                    surface.history.removeLast()
                }
            }
            if (restored) return BackResult.PREVIOUS_PAGE
        }
        closeSurface()
        return BackResult.PLATFORM_CARD
    }

    private fun guarded(surface: Surface, entry: WatchEntry, page: URI, work: (URI) -> Boolean): Boolean {
        if (!isAllowed(surface.platform, PageKind.WATCH, page)) { closeSurface(); return false }
        if (active !== surface) return false
        var done = false
        val accepted = gate.open(surface.platform, entry, page) { allowed ->
            if (active === surface) done = work(allowed)
        }
        return accepted && done && ready && active === surface
    }

    private fun loadWatchPage(surface: Surface, allowed: URI): Boolean = operate(surface) {
        if (surface.page == allowed) return@operate
        if (surface.fullscreen) {
            surface.handle.exitFullscreenAndStopMedia()
            surface.fullscreen = false
        } else surface.handle.stopMedia()
        surface.handle.loadExact(allowed)
        if (surface.history.size == 8) surface.history.removeFirst()
        surface.history.addLast(surface.page)
        surface.page = allowed
    }

    private fun create(platform: PlatformId, kind: PageKind, page: URI, attempt: ScanAttempt? = null): Surface? {
        if (!ready || selected != platform || active != null) return null
        val observed = revision
        val id = SurfaceId()
        val handle = try { factory.prepare(platform, kind, id) }
            catch (_: Exception) { cleanupFailed = true; null } ?: return null
        if (revision !== observed || active != null || !ready) { release(handle); return null }
        val surface = Surface(id, platform, kind, handle, attempt, page)
        active = surface
        return surface.takeIf { operate(it) { handle.loadExact(page) } }
    }

    private inline fun operate(surface: Surface, work: () -> Unit): Boolean {
        if (active !== surface || !ready) return false
        try { work() } catch (_: Exception) { closeSurface(); return false }
        return active === surface && ready
    }

    private fun closeSurface() {
        val closing = active ?: return
        active = null  // Invalidate old callbacks before invoking native cleanup.
        closing.attempt?.let(gate::cancelScan)
        release(closing.handle)
    }

    private fun release(handle: IsolatedViewer) {
        try { handle.stopMedia() } catch (_: Exception) { cleanupFailed = true }
        try { handle.detachAndDestroy() } catch (_: Exception) { cleanupFailed = true }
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
