package tv.tingmu.shell.online

import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId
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
}
