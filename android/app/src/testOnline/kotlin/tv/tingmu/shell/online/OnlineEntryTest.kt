package tv.tingmu.shell.online

import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.viewer.ProfileProbe
import tv.tingmu.shell.online.viewer.SiteDataResult
import tv.tingmu.shell.watch.WatchEntry
import tv.tingmu.shell.viewer.GuardedViewer

class OnlineEntryTest {
    private val hg = PlatformId.HONGGUO
    private val dy = PlatformId.DOUYIN
    private fun active() = OnlineEntry(hg, phase = OnlinePhase.BOTH).apply { foreground(true); network(true) }
    @Test fun redPhaseRejectsParkedPreferencesFocusAndOfficialRoutes() {
        assertEquals(listOf(hg), OnlinePhase.current.cards)
        for (stale in listOf(dy.id, "bad", null)) assertEquals(hg, OnlinePhase.current.restored(stale))
        val shell = OnlineEntry(dy)
        shell.foreground(true); shell.network(true)
        assertEquals(hg, shell.platform)
        shell.select(dy); shell.enter(dy)
        assertFalse(shell.enterOfficialLogin(dy))
        assertNull(shell.pending)
        assertEquals(OnlineScreen.HOME, shell.screen)
        assertEquals(hg, shell.platform)
        assertTrue(shell.enterOfficialLogin(hg))
        shell.back()
        assertEquals(OnlineScreen.HOME, shell.screen)
        assertEquals(hg, shell.platform)
    }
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
        val shell = OnlineEntry(hg, phase = OnlinePhase.BOTH)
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

    @Test fun redLocalCleanupRequiresCurrentSettingsAndOneConfirmation() {
        val shell = active()
        fun eraseCannotStart(): Nothing = error("cleanup without current confirmation")
        shell.askHongguoLocalClear()
        assertNull(shell.hongguoClearApproval)
        shell.settings()
        shell.askHongguoLocalClear()
        val first = requireNotNull(shell.hongguoClearApproval)
        shell.askHongguoLocalClear()
        assertSame(first, shell.hongguoClearApproval)
        shell.back()
        assertEquals(OnlineScreen.SETTINGS, shell.screen)
        shell.askHongguoLocalClear()
        val second = requireNotNull(shell.hongguoClearApproval)
        shell.confirmHongguoLocalClear(first, { _, _ -> eraseCannotStart() }, {})
        assertSame(second, shell.hongguoClearApproval)
        shell.select(dy)
        shell.askHongguoLocalClear()
        assertNull(shell.hongguoClearApproval)
        shell.confirmHongguoLocalClear(second, { _, _ -> eraseCannotStart() }, {})
        assertFalse(shell.hongguoClearBusy)
    }

    @Test fun busyOfficialLoginShowsReadOnlyNoticeAndCanRetryAfterClear() {
        val shell = active()
        shell.settings()
        shell.askHongguoLocalClear()
        lateinit var finish: (SiteDataResult) -> Unit
        shell.confirmHongguoLocalClear(requireNotNull(shell.hongguoClearApproval), { _, done -> finish = done }, {})
        shell.back()
        assertFalse(shell.enterOfficialLogin(hg))
        assertEquals(OnlineScreen.ACCESS, shell.screen)
        assertNull(shell.login)
        assertNull(shell.pending)
        finish(SiteDataResult.CLEARED)
        assertTrue(shell.enterOfficialLogin(hg))
        assertNull(shell.login)
    }

    @Test fun redLocalCleanupOnlyUsesOwnSlotAndWaitsForSdkOutcome() {
        val shell = active()
        shell.settings()
        shell.askHongguoLocalClear()
        val approval = requireNotNull(shell.hongguoClearApproval)
        var completions = 0
        lateinit var finish: (SiteDataResult) -> Unit
        shell.confirmHongguoLocalClear(approval, { platform, done ->
            assertEquals(hg, platform)
            assertTrue(shell.hongguoClearBusy)
            assertNull(shell.pending)
            assertNull(shell.login)
            finish = done
        }) { completions++ }
        shell.confirmHongguoLocalClear(approval, { _, _ -> error("repeated approval") }, {})
        shell.askHongguoLocalClear()
        assertNull(shell.hongguoClearApproval)
        assertNull(shell.hongguoClearResult)
        assertEquals(0, completions)
        finish(SiteDataResult.CLEARED)
        finish(SiteDataResult.FAILED)
        assertFalse(shell.hongguoClearBusy)
        assertEquals(SiteDataResult.CLEARED, shell.hongguoClearResult)
        assertEquals(1, completions)
        assertNull(shell.login)
        assertNull(shell.pending)
    }

    @Test fun redLocalCleanupSurvivesBackgroundButDoesNotPublishAStaleResult() {
        val shell = active()
        shell.settings()
        shell.askHongguoLocalClear()
        lateinit var finish: (SiteDataResult) -> Unit
        shell.confirmHongguoLocalClear(requireNotNull(shell.hongguoClearApproval),
            { _, done -> finish = done }, {})
        shell.foreground(false)
        shell.foreground(true)
        shell.askHongguoLocalClear()
        assertNull(shell.hongguoClearApproval)
        shell.back()
        shell.enter(hg)
        assertEquals(OnlineScreen.HOME, shell.screen)
        shell.enter(dy)
        assertEquals(dy, shell.pending?.platform)
        shell.back()
        shell.select(hg)
        shell.settings()
        finish(SiteDataResult.NOTHING_STORED)
        assertFalse(shell.hongguoClearBusy)
        assertNull(shell.hongguoClearResult)
        assertNull(shell.login)
        assertNull(shell.pending)
    }

    @Test fun redLocalCleanupProviderFailureDoesNotBecomeSuccessOrRetry() {
        val shell = active()
        shell.settings()
        shell.askHongguoLocalClear()
        var starts = 0
        var finishes = 0
        shell.confirmHongguoLocalClear(requireNotNull(shell.hongguoClearApproval), { _, _ ->
            starts++
            error("native adapter failed")
        }) { finishes++ }
        assertFalse(shell.hongguoClearBusy)
        assertNull(shell.hongguoClearApproval)
        assertEquals(SiteDataResult.FAILED, shell.hongguoClearResult)
        assertEquals(1, starts)
        assertEquals(1, finishes)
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
