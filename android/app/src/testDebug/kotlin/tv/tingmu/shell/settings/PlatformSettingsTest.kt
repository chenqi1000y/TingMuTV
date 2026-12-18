package tv.tingmu.shell.settings

import java.net.URI
import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.PlatformId.DOUYIN
import tv.tingmu.shell.PlatformId.HONGGUO
import tv.tingmu.shell.ui.AdNotice
import tv.tingmu.shell.watch.OfficialWatchEvidence
import tv.tingmu.shell.watch.ScanAttempt
import tv.tingmu.shell.watch.WatchEntry
import tv.tingmu.shell.watch.WatchGate

class PlatformSettingsTest {
    private class Store : AdPreferences {
        val values = mutableMapOf<PlatformId, Boolean>()
        var fail = false
        override fun get(platform: PlatformId) = values[platform]
        override fun put(platform: PlatformId, enabled: Boolean) {
            check(!fail)
            values[platform] = enabled
        }
    }

    private class Exit(private val calls: MutableList<String>) : SiteExit {
        var officialThrows = false
        var cleanupThrows = false
        val official = mutableListOf<Pair<PlatformId, (Boolean) -> Unit>>()
        val cleanup = mutableListOf<Pair<PlatformId, (Boolean) -> Unit>>()
        override fun requestOfficialLogout(platform: PlatformId, done: (Boolean) -> Unit) {
            calls += "official:${platform.id}"
            check(!officialThrows)
            official += platform to done
        }
        override fun clearLocalSiteData(platform: PlatformId, done: (Boolean) -> Unit) {
            calls += "clear:${platform.id}"
            check(!cleanupThrows)
            cleanup += platform to done
        }
    }

    private class Fixture(val store: Store = Store()) {
        var stopThrows = false
        var uiThrows = false
        val calls = mutableListOf<String>()
        private val page = URI("https://settings-test.invalid/series")
        val gate = WatchGate(HONGGUO, { calls += "stop"; check(!stopThrows) },
            object : OfficialWatchEvidence {
                override fun hasCurrentOfficialQrSession(attempt: ScanAttempt) = true
                override fun isAllowedShortDramaPage(attempt: ScanAttempt, exactTarget: URI) =
                    exactTarget == page
            })
        val exit = Exit(calls)
        val settings = PlatformSettings(gate, exit, store) {
            calls += "changed:${it.id}"; check(!uiThrows)
        }

        init { gate.foreground(true); gate.connected(true) }

        fun begin(platform: PlatformId): ScanAttempt {
            check(settings.mayBeginScan(platform))
            gate.select(platform)
            return gate.beginScan()!!.also(settings::observeScan)
        }

        fun complete(attempt: ScanAttempt) {
            assertTrue(gate.completeScan(attempt))
            settings.observeResult(attempt, true)
        }

        fun watch(platform: PlatformId) = gate.open(platform, WatchEntry.HOME, page) {}
    }

    @Test fun defaultsRespectActualRuleAvailabilityAndPersistenceIsPerPlatform() {
        val f = Fixture()
        assertTrue(f.settings.view(HONGGUO).adEnabled)
        assertEquals(AdNotice.Unavailable, f.settings.view(HONGGUO).adNotice)
        assertEquals(AdNotice.Enabled, f.settings.view(DOUYIN, true).adNotice)
        f.settings.setAdEnabled(HONGGUO, false)
        assertEquals(AdNotice.Disabled, f.settings.view(HONGGUO, true).adNotice)
        assertTrue(f.settings.view(DOUYIN).adEnabled)
        assertEquals(mapOf(HONGGUO to false), f.store.values)
        assertFalse(Fixture(f.store).settings.view(HONGGUO).adEnabled)
        assertFalse(f.settings.view(HONGGUO).officialLoginShown)
    }

    @Test fun failedPreferenceWriteDoesNotShowItAsSavedOrChangeTheOtherPlatform() {
        val f = Fixture()
        f.store.fail = true
        f.settings.setAdEnabled(DOUYIN, false)
        assertTrue(f.settings.view(DOUYIN).adEnabled)
        assertTrue(f.settings.view(DOUYIN).adSaveFailed)
        assertFalse(f.settings.view(HONGGUO).adSaveFailed)
        assertTrue(f.store.values.isEmpty())
        f.store.fail = false
        f.settings.setAdEnabled(DOUYIN, false)
        assertFalse(f.settings.view(DOUYIN).adSaveFailed)
        assertFalse(f.settings.view(DOUYIN).adEnabled)
    }

    @Test fun activeExitLocksStopsThenSignsOutAndClearsEvenAfterLateResults() {
        val f = Fixture()
        val prior = f.begin(HONGGUO)
        f.complete(prior)
        assertTrue(f.watch(HONGGUO))
        f.calls.clear()

        f.settings.logout(HONGGUO)
        assertEquals(listOf("stop", "changed:hongguo", "official:hongguo"), f.calls)
        assertFalse(f.watch(HONGGUO))
        assertFalse(f.settings.mayBeginScan(HONGGUO))
        assertTrue(f.settings.mayBeginScan(DOUYIN))
        assertEquals(ExitPhase.IN_PROGRESS, f.settings.view(HONGGUO).exitPhase)
        f.exit.official.single().second(true)
        assertEquals("clear:hongguo", f.calls.last())
        f.exit.cleanup.single().second(true)
        f.settings.observeResult(prior, true)
        assertEquals(ExitPhase.COMPLETE, f.settings.view(HONGGUO).exitPhase)
        assertFalse(f.settings.view(HONGGUO).officialLoginShown)
        assertFalse(f.watch(HONGGUO))
        assertTrue(f.settings.mayBeginScan(HONGGUO))
        f.complete(f.begin(HONGGUO))
        assertTrue(f.settings.view(HONGGUO).officialLoginShown)
    }

    @Test fun inactiveExitDoesNotStopOrLogOutTheOtherActiveSite() {
        val f = Fixture()
        f.complete(f.begin(HONGGUO))
        f.complete(f.begin(DOUYIN))
        assertTrue(f.watch(DOUYIN))
        f.calls.clear()
        f.settings.logout(HONGGUO)
        f.exit.official.single().also { assertEquals(HONGGUO, it.first) }.second(true)
        f.exit.cleanup.single().also { assertEquals(HONGGUO, it.first) }.second(true)
        assertFalse(f.calls.contains("stop"))
        assertTrue(f.settings.view(DOUYIN).officialLoginShown)
        assertTrue(f.watch(DOUYIN))
        f.gate.select(HONGGUO)
        assertFalse(f.watch(HONGGUO))
    }

    @Test fun pendingSignInAndDuplicateExitCallbacksCannotUndoLogout() {
        val f = Fixture()
        val pending = f.begin(DOUYIN)
        f.settings.logout(DOUYIN)
        f.settings.logout(DOUYIN)
        assertFalse(f.gate.completeScan(pending))
        f.settings.observeResult(pending, true)
        val officialDone = f.exit.official.single().second
        officialDone(true)
        officialDone(false)
        val clearDone = f.exit.cleanup.single().second
        clearDone(true)
        clearDone(false)
        assertFalse(f.settings.view(DOUYIN).officialLoginShown)
        assertEquals(ExitPhase.COMPLETE, f.settings.view(DOUYIN).exitPhase)
    }

    @Test fun officialFailureStillClearsLocalDataAndRequiresRetriableLockedState() {
        val f = Fixture()
        f.exit.officialThrows = true
        f.settings.logout(HONGGUO)
        val previous = f.exit.cleanup.single().second
        previous(true)
        assertEquals(setOf(ExitProblem.OFFICIAL_LOGOUT), f.settings.view(HONGGUO).exitProblems)
        assertFalse(f.settings.mayBeginScan(HONGGUO))
        f.exit.officialThrows = false
        f.settings.logout(HONGGUO)
        previous(false)
        assertEquals(ExitPhase.IN_PROGRESS, f.settings.view(HONGGUO).exitPhase)
        f.exit.official.single().second(true)
        f.exit.cleanup.last().second(true)
        assertTrue(f.settings.mayBeginScan(HONGGUO))
        assertFalse(f.settings.view(HONGGUO).officialLoginShown)
    }

    @Test fun failedCleanupStaysLockedAndSeparateConcurrentPlatformCanFinish() {
        val f = Fixture()
        f.settings.logout(DOUYIN)
        f.settings.logout(HONGGUO)
        f.exit.official[1].second(true) // finish the second call first
        f.exit.cleanup.single().second(false)
        f.exit.official[0].second(true)
        f.exit.cleanup.last().second(true)
        assertEquals(setOf(ExitProblem.LOCAL_CLEANUP), f.settings.view(HONGGUO).exitProblems)
        assertFalse(f.settings.mayBeginScan(HONGGUO))
        assertEquals(ExitPhase.COMPLETE, f.settings.view(DOUYIN).exitPhase)
        assertTrue(f.settings.mayBeginScan(DOUYIN))
    }

    @Test fun playbackStopExceptionIsReportedAndNoOpRetryCannotClaimSuccess() {
        val f = Fixture()
        f.complete(f.begin(HONGGUO))
        assertTrue(f.watch(HONGGUO))
        f.stopThrows = true
        f.settings.logout(HONGGUO)
        f.exit.official.single().second(true)
        f.exit.cleanup.single().second(true)
        assertEquals(setOf(ExitProblem.PLAYBACK_STOP), f.settings.view(HONGGUO).exitProblems)
        assertFalse(f.watch(HONGGUO))
        f.stopThrows = false
        f.settings.logout(HONGGUO)
        f.exit.official.last().second(true)
        f.exit.cleanup.last().second(true)
        assertEquals(ExitPhase.FAILED, f.settings.view(HONGGUO).exitPhase)
        assertFalse(f.settings.mayBeginScan(HONGGUO))
    }

    @Test fun cleanupExceptionAndNotificationExceptionAreNotReportedAsSuccess() {
        val f = Fixture()
        f.uiThrows = true
        f.exit.cleanupThrows = true
        f.settings.logout(DOUYIN)
        f.exit.official.single().second(true)
        assertEquals(setOf(ExitProblem.LOCAL_CLEANUP), f.settings.view(DOUYIN).exitProblems)
        assertFalse(f.settings.mayBeginScan(DOUYIN))
    }

    @Test fun invalidationAndScanCancellationDiscardDisplayWithoutAuthorisingPlayback() {
        val f = Fixture()
        val pending = f.begin(HONGGUO)
        f.gate.cancelScan(pending)
        f.settings.observeScanCancelled(HONGGUO)
        f.settings.observeResult(pending, true)
        assertFalse(f.settings.view(HONGGUO).officialLoginShown)
        f.complete(f.begin(HONGGUO))
        assertTrue(f.settings.view(HONGGUO).officialLoginShown)
        f.gate.connected(false)
        f.settings.observeLocked(HONGGUO)
        assertFalse(f.settings.view(HONGGUO).officialLoginShown)
        assertFalse(f.watch(HONGGUO))
    }
}
