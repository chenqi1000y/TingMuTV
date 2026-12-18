package tv.tingmu.shell

import tv.tingmu.shell.settings.*
import tv.tingmu.shell.watch.WatchGate

/** Immutable UI snapshot, never an authorization token. */
internal data class OfflineFrame(
    val nav: HomeNavigation,
    val platforms: Map<PlatformId, PlatformSettingsView>
)

/** Launcher composition root for the offline variant. This build has no verified official
 * adapter, viewer, site profile or network permission. Never turn a retry animation or a
 * preference into evidence. Both settings and navigation invalidate the same WatchGate. */
internal class OfflineEntry(
    initialCard: String?,
    preferences: AdPreferences,
    private val saveCard: (PlatformId) -> Unit,
    private val publish: () -> Unit
) {
    private var nav = HomeNavigation.open(initialCard)
    private val gate = WatchGate(nav.platform, stopViewing = {}) // no viewer exists in this build
    private val settings = PlatformSettings(gate, object : SiteExit {
        // An absent adapter is NOT positive confirmation of logout or storage deletion.
        override fun requestOfficialLogout(platform: PlatformId, done: (Boolean) -> Unit) = done(false)
        override fun clearLocalSiteData(platform: PlatformId, done: (Boolean) -> Unit) = done(false)
    }, preferences) { publish() }

    fun snapshot() = OfflineFrame(nav, PlatformId.entries.associateWith { settings.view(it) })

    fun active() {
        gate.foreground(true)
        // Deliberately never mark connected: the offline variant cannot establish an official session.
    }

    fun background() {
        gate.foreground(false)
        PlatformId.entries.forEach(settings::observeLocked)
        move(nav.background())
    }

    fun focus(id: PlatformId) = move(nav.focus(id))
    fun choose(id: PlatformId) = move(nav.choose(id))
    fun menu() = move(nav.settings())
    fun appUpdate() = move(nav.appUpdate())
    fun platformSettings() = move(nav.platformSettings())
    fun previewLogin() = move(nav.previewLogin())
    fun back() = move(nav.back())

    fun retry() {
        if (!nav.atLogin || !settings.mayBeginScan(nav.platform)) return
        // A transient visual retry only; there is intentionally no official scan, QR or callback.
        move(nav.retry())
    }
    fun finishRetry(ticket: DemoAttempt) = move(nav.complete(ticket))

    fun setAds(platform: PlatformId, enabled: Boolean) {
        if (nav.page == HomePage.PlatformSettings) settings.setAdEnabled(platform, enabled)
    }
    fun logout(platform: PlatformId) {
        if (nav.page == HomePage.PlatformSettings) settings.logout(platform)
    }

    private fun move(next: HomeNavigation) {
        if (next === nav) return
        val previous = nav
        if (next.platform != previous.platform || (previous.atLogin && next.page != previous.page)) {
            gate.invalidate(previous.platform)
            settings.observeLocked(previous.platform)
        }
        if (next.platform != previous.platform) {
            gate.select(next.platform)
            saveCard(next.platform)
        }
        nav = next
        publish()
    }
}
