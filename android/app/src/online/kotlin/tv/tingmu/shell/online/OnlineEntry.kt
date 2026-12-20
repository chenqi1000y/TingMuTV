package tv.tingmu.shell.online

import java.net.URI
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.viewer.ProfileProbe
import tv.tingmu.shell.online.viewer.SiteDataResult
import tv.tingmu.shell.viewer.GuardedViewer
import tv.tingmu.shell.viewer.SurfaceId

internal enum class OnlineScreen { HOME, ACCESS, SETTINGS, EXIT, LIBRARY, DETAIL, WATCH }
internal class ProbeTicket(val platform: PlatformId)
internal class IsolationTicket(val platform: PlatformId)
internal class HongguoClearApproval

/** Single UI-thread route owner. The official adapter may wire a verified login-only URI,
 * ViewerPages, IsolatedViewerFactory and OfficialWatchEvidence into the existing GuardedViewer.
 * Network presence or the diagnostic HEAD result never grants a viewing or login permit. */
internal class OnlineEntry(
    initial: PlatformId,
    viewer: GuardedViewer? = null,
    private val loginOnly: (PlatformId) -> URI? = { null },
    val phase: OnlinePhase = OnlinePhase.current
) {
    var platform = phase.restored(initial.id)
        private set
    val viewer = viewer ?: GuardedViewer(platform)
    init { this.viewer.select(platform) }

    var screen = OnlineScreen.HOME
        private set
    var active = false
        private set
    var connected = false
        private set
    var pending: ProbeTicket? = null
        private set
    var result: EndpointResult? = null
        private set
    var isolationPending: IsolationTicket? = null
        private set
    var isolationResult: ProfileProbe? = null
        private set
    var login: SurfaceId? = null
        private set
    private var settingsScope: Any? = null
    private var hongguoClearTicket: Any? = null
    val hongguoClearBusy get() = hongguoClearTicket != null
    var hongguoClearApproval: HongguoClearApproval? = null
        private set
    var hongguoClearResult: SiteDataResult? = null
        private set

    fun foreground(now: Boolean) {
        if (now == active) return
        active = now
        viewer.foreground(now)
        clearAttempt()
        resetLocalClearView()
    }
    fun network(now: Boolean) {
        if (now == connected) return
        connected = now
        viewer.connected(now)
        clearAttempt()
    }
    fun select(next: PlatformId) {
        if (next !in phase.cards || platform == next) return
        platform = next
        viewer.select(next)
        clearAttempt()
        resetLocalClearView()
    }
    /** Opens only the informational document in a separate pre-auth display. Never creates a
     * WatchGate permit or pretends the document is the adapter's verified LOGIN_ONLY page. */
    fun enterOfficialLogin(next: PlatformId): Boolean {
        if (next !in phase.cards || !active || !connected ||
            (screen != OnlineScreen.HOME && screen != OnlineScreen.ACCESS)) return false
        select(next)
        clearAttempt()
        screen = OnlineScreen.ACCESS
        // Present a local busy notice instead of ignoring OK on the home card. No writer permitted.
        return !(next == PlatformId.HONGGUO && hongguoClearBusy)
    }

    fun enter(next: PlatformId) {
        if (next !in phase.cards || screen != OnlineScreen.HOME || !active || (next == PlatformId.HONGGUO && hongguoClearBusy)) return
        select(next)
        screen = OnlineScreen.ACCESS
        retry()
    }
    fun retry() {
        if (screen != OnlineScreen.ACCESS || !active || !connected || pending != null || login != null ||
            isolationPending != null || (platform == PlatformId.HONGGUO && hongguoClearBusy)) return
        result = null
        // Never offer the public home page as a login-only page; use only the adapter's explicit route.
        login = loginOnly(platform)?.let(viewer::showLogin)
        if (login == null) pending = ProbeTicket(platform)
    }
    fun received(ticket: ProbeTicket, response: EndpointResult) {
        if (pending !== ticket || platform != ticket.platform || screen != OnlineScreen.ACCESS ||
            !active || !connected) return
        pending = null
        result = response
    }
    /** Explicit device-capability check; deliberately works without a network connection. */
    fun requestIsolationCheck() {
        if (!active || screen != OnlineScreen.ACCESS || login != null || isolationPending != null) return
        isolationResult = null
        isolationPending = IsolationTicket(platform)
    }
    fun checkIsolation(ticket: IsolationTicket, inspect: (PlatformId) -> ProfileProbe) {
        fun current() = active && screen == OnlineScreen.ACCESS && login == null &&
            platform == ticket.platform && isolationPending === ticket
        if (!current()) return
        val observed = inspect(ticket.platform)
        if (!current()) return
        isolationPending = null
        isolationResult = observed
        // No call to viewer, authorization evidence, retry(), or website navigation here.
    }
    // Called only by the native owner after pinning the authenticated catalog. No intent route.
    fun catalogReady() { if (active && connected && platform == PlatformId.HONGGUO && screen == OnlineScreen.ACCESS) screen = OnlineScreen.LIBRARY }
    fun detail() { if (screen == OnlineScreen.LIBRARY && active && connected) screen = OnlineScreen.DETAIL }
    fun watch() { if (screen == OnlineScreen.DETAIL && active && connected) screen = OnlineScreen.WATCH }
    fun catalogInvalidated() { if (screen in listOf(OnlineScreen.LIBRARY, OnlineScreen.DETAIL, OnlineScreen.WATCH)) screen = OnlineScreen.HOME }
    fun settings() {
        if (screen != OnlineScreen.HOME) return
        screen = OnlineScreen.SETTINGS
        resetLocalClearView()
    }

    fun askHongguoLocalClear() {
        if (settingsScope == null || hongguoClearBusy || hongguoClearApproval != null) return
        hongguoClearResult = null
        hongguoClearApproval = HongguoClearApproval()
    }

    /** Local deletion only. Neither the confirmation nor the SDK result validates a login. */
    fun confirmHongguoLocalClear(
        approval: HongguoClearApproval,
        clear: (PlatformId, (SiteDataResult) -> Unit) -> Unit,
        changed: () -> Unit
    ) {
        val scope = settingsScope ?: return
        if (hongguoClearApproval !== approval || hongguoClearBusy) return
        hongguoClearApproval = null
        val ticket = Any()
        hongguoClearTicket = ticket
        fun finish(result: SiteDataResult) {
            if (hongguoClearTicket !== ticket) return
            hongguoClearTicket = null
            if (settingsScope === scope) hongguoClearResult = result
            changed()
        }
        try {
            viewer.invalidate(PlatformId.HONGGUO)
            if (viewer.cleanupFailed) finish(SiteDataResult.FAILED)
            else clear(PlatformId.HONGGUO, ::finish)
        } catch (_: RuntimeException) {
            finish(SiteDataResult.FAILED)
        }
    }

    fun back() {
        if (screen == OnlineScreen.SETTINGS && hongguoClearApproval != null) {
            hongguoClearApproval = null
            return
        }
        if (screen == OnlineScreen.ACCESS) {
            login?.let(viewer::back)
            clearAttempt()
        }
        screen = when (screen) {
            OnlineScreen.WATCH -> OnlineScreen.DETAIL
            OnlineScreen.DETAIL -> OnlineScreen.LIBRARY
            OnlineScreen.HOME -> OnlineScreen.EXIT
            else -> OnlineScreen.HOME
        }
        resetLocalClearView()
    }

    private fun resetLocalClearView() {
        settingsScope = if (active && screen == OnlineScreen.SETTINGS && platform == PlatformId.HONGGUO)
            Any() else null
        hongguoClearApproval = null
        hongguoClearResult = null
    }

    private fun clearAttempt() {
        pending = null
        result = null
        isolationPending = null
        isolationResult = null
        login = null
    }
}
