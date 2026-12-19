package tv.tingmu.shell.online

import java.net.URI
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.viewer.ProfileProbe
import tv.tingmu.shell.viewer.GuardedViewer
import tv.tingmu.shell.viewer.SurfaceId

internal enum class OnlineScreen { HOME, ACCESS, SETTINGS, EXIT }
internal class ProbeTicket(val platform: PlatformId)
internal class IsolationTicket(val platform: PlatformId)

/** Single UI-thread route owner. The official adapter may wire a verified login-only URI,
 * ViewerPages, IsolatedViewerFactory and OfficialWatchEvidence into the existing GuardedViewer.
 * Network presence or the diagnostic HEAD result never grants a viewing or login permit. */
internal class OnlineEntry(
    initial: PlatformId,
    val viewer: GuardedViewer = GuardedViewer(initial),
    private val loginOnly: (PlatformId) -> URI? = { null }
) {
    var platform = initial
        private set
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

    fun foreground(now: Boolean) {
        if (now == active) return
        active = now
        viewer.foreground(now)
        clearAttempt()
    }
    fun network(now: Boolean) {
        if (now == connected) return
        connected = now
        viewer.connected(now)
        clearAttempt()
    }
    fun select(next: PlatformId) {
        if (platform == next) return
        platform = next
        viewer.select(next)
        clearAttempt()
    }
    fun enter(next: PlatformId) {
        if (screen != OnlineScreen.HOME || !active) return
        select(next)
        screen = OnlineScreen.ACCESS
        retry()
    }
    fun retry() {
        if (screen != OnlineScreen.ACCESS || !active || !connected || pending != null || login != null ||
            isolationPending != null) return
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
    fun settings() {
        if (screen == OnlineScreen.HOME) screen = OnlineScreen.SETTINGS
    }
    fun back() {
        if (screen == OnlineScreen.ACCESS) {
            login?.let(viewer::back)
            clearAttempt()
        }
        screen = if (screen == OnlineScreen.HOME) OnlineScreen.EXIT else OnlineScreen.HOME
    }
    private fun clearAttempt() {
        pending = null
        result = null
        isolationPending = null
        isolationResult = null
        login = null
    }
}
