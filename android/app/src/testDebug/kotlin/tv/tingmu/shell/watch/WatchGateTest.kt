package tv.tingmu.shell.watch

import java.net.URI
import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId

class WatchGateTest {
    private val red = PlatformId.HONGGUO
    private val blue = PlatformId.DOUYIN
    private val targets = PlatformId.values().associateWith { URI("https://example.invalid/${it.id}/catalog") }

    private inner class Model {
        val current = mutableSetOf<ScanAttempt>()
        var stops = 0
        var opens = 0
        var onTargetCheck: () -> Unit = {}
        var onSessionCheck: () -> Unit = {}
        val gate = WatchGate(red, { stops++ }, object : OfficialWatchEvidence {
            override fun hasCurrentOfficialQrSession(attempt: ScanAttempt): Boolean {
                onSessionCheck()
                return attempt in current
            }
            override fun isAllowedShortDramaPage(attempt: ScanAttempt, exactTarget: URI): Boolean {
                onTargetCheck()
                return exactTarget == targets.getValue(attempt.platform)
            }
        })
        fun ready() { gate.foreground(true); gate.connected(true) }
        fun grant(p: PlatformId): ScanAttempt {
            gate.select(p)
            val a = gate.beginScan()!!
            current.add(a)
            assertTrue(gate.completeScan(a))
            return a
        }
        fun open(p: PlatformId = red, entry: WatchEntry = WatchEntry.HOME, uri: URI = targets.getValue(p)) =
            gate.open(p, entry, uri) { exact -> assertEquals(uri, exact); opens++ }
    }

    @Test fun productionDefaultNeverUnlocksEvenWithACompletionCallback() {
        val g = WatchGate(red, {})
        assertNull(g.beginScan())
        g.foreground(true); g.connected(true)
        assertFalse(g.completeScan(g.beginScan()!!))
        for (entry in WatchEntry.values()) {
            assertFalse(g.open(red, entry, targets.getValue(red)) { fail("unexpected viewer") })
        }
    }

    @Test fun coldStartHistoryPlayRestoreAndEpisodeAllRequireFreshCurrentEvidence() = with(Model()) {
        ready()
        for (entry in WatchEntry.values()) assertFalse(open(entry = entry))
        val a = grant(red)
        for (entry in WatchEntry.values().filterNot { it == WatchEntry.EXTERNAL_LINK }) {
            assertTrue(open(entry = entry))
        }
        current.remove(a)
        assertFalse(open(entry = WatchEntry.EPISODE))
        assertEquals(1, stops)
        current.add(a)
        assertFalse(open(entry = WatchEntry.HISTORY)) // lost confirmation cannot resurrect
    }

    @Test fun sameSiteRetryCancellationSwitchAndColdRecreationRejectOldAttemptObjects() = with(Model()) {
        ready()
        val a = gate.beginScan()!!
        val b = gate.beginScan()!!
        current.addAll(listOf(a, b))
        gate.cancelScan(a)
        assertFalse(gate.completeScan(a))
        gate.cancelScan(b)
        assertFalse(gate.completeScan(b))
        val c = gate.beginScan()!!
        current.add(c)
        gate.select(blue); gate.select(red)
        assertFalse(gate.completeScan(c))
        val other = Model()
        other.ready()
        other.gate.beginScan()
        other.current.add(c)
        assertFalse(other.gate.completeScan(c))
        assertFalse(other.open())
    }

    @Test fun successfulScanIsSingleUseAndCannotUnlockTheOtherSite() = with(Model()) {
        ready()
        val a = grant(red)
        assertFalse(gate.completeScan(a))
        assertFalse(open(blue))
        assertTrue(open(red))
        gate.select(blue)
        assertEquals(1, stops)
        assertFalse(open(blue))
        grant(blue)
        assertFalse(open(blue, uri = targets.getValue(red)))
        assertTrue(open(blue))
        gate.invalidate(red)
        assertTrue(open(blue))
        assertEquals(1, stops)
        gate.invalidate(blue)
        assertEquals(2, stops)
        gate.select(red)
        assertFalse(open(red))
    }

    @Test fun onlyCurrentPlatformExactOfficialTargetMayOpenAndDeepLinksNeverLaunch() = with(Model()) {
        ready(); grant(red)
        for (u in listOf("http://example.invalid/a", "file:///a", "https://u@example.invalid/a",
            "https://example.invalid:444/a", "https://example.invalid/a#f", "content:show")) {
            onTargetCheck = { fail("structurally invalid URI reached adapter") }
            assertFalse(open(uri = URI(u)))
        }
        onTargetCheck = {}
        assertFalse(open(uri = URI("https://example.invalid/arbitrary")))
        assertFalse(open(uri = URI("https://example.invalid/${red.id}/catalog?next=x")))
        assertFalse(open(entry = WatchEntry.EXTERNAL_LINK))
        assertEquals(0, opens)
        assertTrue(open())
    }

    @Test fun disconnectOrPauseStopsViewingAndRecoveryNeverRestoresAccess() = with(Model()) {
        ready(); grant(red); assertTrue(open())
        gate.connected(false)
        assertEquals(1, stops); assertNull(gate.beginScan())
        gate.connected(true); assertFalse(open(entry = WatchEntry.PAGE_RESTORE))
        grant(red); assertTrue(open())
        gate.foreground(false); gate.foreground(false)
        assertEquals(2, stops); assertNull(gate.beginScan())
        gate.foreground(true); assertFalse(open(entry = WatchEntry.PLAY_KEY))
        val a = gate.beginScan()!!
        current.add(a)
        gate.connected(false); gate.connected(true)
        assertFalse(gate.completeScan(a))
    }

    @Test fun missingOrFailingProviderNeverUsesPreviousPermission() = with(Model()) {
        ready()
        val a = gate.beginScan()!!
        assertFalse(gate.completeScan(a))
        grant(red); assertTrue(open())
        onTargetCheck = { error("missing destination classification") }
        assertFalse(open())
        assertEquals(1, stops)
        onTargetCheck = {}
        onSessionCheck = { error("provider unavailable") }
        assertFalse(open())
        onSessionCheck = {}
        assertFalse(open())
    }

    @Test fun invalidationDuringProviderChecksNeverOpensOrPromotesStaleEvidence() = with(Model()) {
        ready()
        val a = gate.beginScan()!!
        current.add(a)
        onSessionCheck = { gate.invalidate(red) }
        assertFalse(gate.completeScan(a))
        onSessionCheck = {}
        grant(red); assertTrue(open())
        onTargetCheck = { gate.select(blue); gate.select(red) }
        assertFalse(open())
        assertEquals(1, opens); assertEquals(1, stops)
    }

    @Test fun synchronousRevocationStopsViewingAndOpenReportsNoAdmission() = with(Model()) {
        ready()
        grant(red)
        assertFalse(gate.open(red, WatchEntry.HOME, targets.getValue(red)) {
            opens++
            gate.invalidate(red)
        })
        assertEquals(1, opens)
        assertEquals(1, stops)
        assertFalse(open())
        assertEquals(1, stops)
    }

    @Test fun synchronousPauseDisconnectAndSwitchInvalidateTheExactAdmission() {
        val interruptions: List<(WatchGate) -> Unit> = listOf(
            { it.foreground(false); it.foreground(true) },
            { it.connected(false); it.connected(true) },
            { it.select(blue); it.select(red) }
        )
        for (interrupt in interruptions) with(Model()) {
            ready()
            grant(red)
            assertFalse(gate.open(red, WatchEntry.HOME, targets.getValue(red)) { interrupt(gate) })
            assertEquals(1, stops)
        }
    }

    @Test fun aSynchronousNestedOpenReplacesTheOlderAdmission() = with(Model()) {
        ready()
        grant(red)
        assertFalse(gate.open(red, WatchEntry.HOME, targets.getValue(red)) {
            assertTrue(open(entry = WatchEntry.EPISODE))
        })
        assertEquals(1, opens)
        assertEquals(0, stops)
        gate.invalidate(red)
        assertEquals(1, stops)
    }

    @Test fun actionFailureStopsViewingAndDoesNotRepeatAnAlreadyCompletedStop() {
        for (alreadyStopped in listOf(false, true)) with(Model()) {
            ready()
            grant(red)
            val failure = IllegalStateException("viewer failure")
            val actual = runCatching {
                gate.open(red, WatchEntry.HOME, targets.getValue(red)) {
                    if (alreadyStopped) gate.invalidate(red)
                    throw failure
                }
            }.exceptionOrNull()
            assertSame(failure, actual)
            assertEquals(1, stops)
        }
    }
}
