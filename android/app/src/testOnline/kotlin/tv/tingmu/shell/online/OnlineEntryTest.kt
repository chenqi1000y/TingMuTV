package tv.tingmu.shell.online

import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.viewer.ProfileProbe
import tv.tingmu.shell.watch.WatchEntry
import tv.tingmu.shell.viewer.GuardedViewer

class OnlineEntryTest {
    private val hg = PlatformId.HONGGUO
    private val dy = PlatformId.DOUYIN
    private fun active() = OnlineEntry(hg).apply { foreground(true); network(true) }
    @Test fun fixedOfficialEntriesDoNotAcceptAnExternalOrGenericDouyinUrl() {
        assertEquals("https://hongguoduanju.com/", officialEntry(hg).toString())
        assertEquals("https://www.douyin.com/series", officialEntry(dy).toString())
    }
    @Test fun redirectAndRejectionRemainDistinctFromAnAnswer() {
        assertEquals(EndpointResult.ANSWERED, EndpointResult.fromHttp(204))
        assertEquals(EndpointResult.REDIRECT, EndpointResult.fromHttp(307))
        assertEquals(EndpointResult.REFUSED, EndpointResult.fromHttp(405))
    }
    @Test fun allLandingResponsesLeaveEveryViewingPathClosed() {
        for (platform in PlatformId.entries) for (response in EndpointResult.entries) {
            val shell = active()
            shell.enter(platform)
            shell.received(requireNotNull(shell.pending), response)
            assertEquals(response, shell.result)
            assertNull(shell.login)
            assertNull(shell.viewer.showLogin(officialEntry(platform)))
            for (entry in WatchEntry.entries) assertNull(shell.viewer.openWatch(entry, officialEntry(platform)))
        }
    }
    @Test fun backAndReenteringTheSamePlatformCannotConsumeTheOldReply() {
        val shell = active()
        shell.enter(hg)
        val old = requireNotNull(shell.pending)
        shell.back(); shell.enter(hg)
        val current = requireNotNull(shell.pending)
        shell.received(old, EndpointResult.ANSWERED)
        assertNull(shell.result)
        assertSame(current, shell.pending)
        shell.received(current, EndpointResult.REDIRECT)
        assertEquals(EndpointResult.REDIRECT, shell.result)
    }
    @Test fun staleReplyCannotCrossPlatforms() {
        val shell = active()
        shell.enter(hg)
        val old = requireNotNull(shell.pending)
        shell.back(); shell.enter(dy)
        shell.received(old, EndpointResult.ANSWERED)
        assertEquals(dy, shell.pending?.platform)
        assertNull(shell.result)
    }
    @Test fun pauseAndDisconnectCancelProbeAndCannotReopenPlayback() {
        for (pause in listOf(false, true)) {
            val shell = active()
            shell.enter(hg)
            val old = requireNotNull(shell.pending)
            if (pause) { shell.foreground(false); shell.foreground(true) }
            else { shell.network(false); shell.network(true) }
            shell.received(old, EndpointResult.ANSWERED)
            assertNull(shell.result)
            assertNull(shell.pending)
            shell.retry()
            assertNotSame(old, requireNotNull(shell.pending))
        }
    }
    @Test fun offlineEntryMakesNoProbeAndNoUnverifiedLoginUrlIsLoaded() {
        val shell = OnlineEntry(hg, GuardedViewer(hg), ::officialEntry)
        shell.foreground(true); shell.enter(hg)
        assertNull(shell.pending)
        shell.network(true); shell.retry()
        assertNull(shell.login)
        assertNotNull(shell.pending)
    }

    @Test fun isolationIsAnExplicitSiteLocalDiagnosticEvenWhenOffline() {
        val shell = OnlineEntry(hg)
        shell.foreground(true)
        shell.requestIsolationCheck()
        assertNull(shell.isolationPending)
        shell.enter(dy)
        assertNull(shell.pending)
        assertNull(shell.isolationPending)
        shell.requestIsolationCheck()
        val ticket = requireNotNull(shell.isolationPending)
        shell.requestIsolationCheck()
        assertSame(ticket, shell.isolationPending)
        var probes = 0
        shell.checkIsolation(ticket) {
            assertEquals(dy, it)
            probes++
            ProfileProbe.ISOLATED
        }
        shell.checkIsolation(ticket) { error("consumed ticket") }
        assertEquals(1, probes)
        assertEquals(ProfileProbe.ISOLATED, shell.isolationResult)
        assertNull(shell.pending)
        assertNull(shell.login)
        assertEquals(OnlineScreen.ACCESS, shell.screen)
    }

    @Test fun allIsolationResultsLeaveOfficialLoginAndWatchLocked() {
        for (result in ProfileProbe.entries) {
            val shell = active()
            shell.enter(hg)
            shell.received(requireNotNull(shell.pending), EndpointResult.ANSWERED)
            shell.requestIsolationCheck()
            shell.checkIsolation(requireNotNull(shell.isolationPending)) { result }
            assertEquals(result, shell.isolationResult)
            assertEquals(EndpointResult.ANSWERED, shell.result)
            assertNull(shell.login)
            assertNull(shell.viewer.showLogin(officialEntry(hg)))
            for (entry in WatchEntry.entries) {
                assertNull(shell.viewer.openWatch(entry, officialEntry(hg)))
            }
        }
    }

    @Test fun platformChangeBackAndBackgroundRejectStaleIsolationBeforeTouchingWebView() {
        for (disrupt in listOf<(OnlineEntry) -> Unit>(
            { it.select(dy) }, { it.back() }, { it.foreground(false) },
            { it.network(false) }
        )) {
            val shell = active()
            shell.enter(hg)
            shell.requestIsolationCheck()
            val stale = requireNotNull(shell.isolationPending)
            disrupt(shell)
            shell.checkIsolation(stale) { error("stale ticket started WebView") }
            assertNull(shell.isolationPending)
            assertNull(shell.isolationResult)
        }
    }

    @Test fun capabilityResultCannotLeakAcrossARecursivelyInvalidatedRoute() {
        val shell = active()
        shell.enter(hg)
        shell.requestIsolationCheck()
        shell.checkIsolation(requireNotNull(shell.isolationPending)) {
            shell.back()
            shell.enter(dy)
            shell.requestIsolationCheck()
            ProfileProbe.ISOLATED
        }
        assertEquals(dy, shell.isolationPending?.platform)
        assertNull(shell.isolationResult)
    }
}
