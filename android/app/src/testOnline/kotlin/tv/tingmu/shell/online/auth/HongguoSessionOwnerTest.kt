package tv.tingmu.shell.online.auth

import java.net.URI
import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.watch.WatchEntry

class HongguoSessionOwnerTest {
    private val episode = URI("https://example.invalid/series/a/items/e1")
    private class Clock : AuthClock {
        var at = 100L
        var timer: Runnable? = null
        var delay = 0L
        var fail = false
        override fun now() = at
        override fun schedule(afterMs: Long, task: Runnable) {
            check(!fail)
            timer = task; delay = afterMs
        }
        override fun cancel(task: Runnable) { if (task === timer) timer = null }
    }

    private inner class Binding(private val announce: () -> Unit) : OfficialScanBinding {
        var answer: OfficialScanState = OfficialScanState.Pending
        var closed = 0
        var entitled = true
        var whileChecking: (() -> Unit)? = null
        fun emit(value: OfficialScanState) { answer = value; announce() }
        override fun state() = answer
        override fun permits(exactPage: URI): Boolean { whileChecking?.invoke(); return entitled && exactPage == episode }
        override fun close() { closed++; announce() } // queued/late reentrant notification
    }
    private val clock = Clock()
    private val bindings = mutableListOf<Binding>()
    private var stops = 0
    private var changes = 0
    private val owner = HongguoSessionOwner(
        HongguoAuthority { _, cb -> Binding(cb).also { bindings += it } }, { stops++ }, { changes++ }, clock
    )
    private fun activate() { owner.foreground(true); owner.network(true) }
    private fun confirmed(): HongguoSessionId {
        assertTrue(owner.beginScan())
        bindings.last().emit(OfficialScanState.Confirmed(600))
        return requireNotNull(owner.current)
    }
    private fun open(id: HongguoSessionId, act: () -> Unit = {}) =
        owner.openAuthorized(id, WatchEntry.EPISODE, episode, act)

    @Test fun unsignedAndPendingNeverOpenAndOnlyMatchingAttemptCanConfirm() {
        assertFalse(owner.beginScan())
        activate()
        val noAuthority = HongguoSessionOwner(null, {}, {}, clock)
        noAuthority.foreground(true); noAuthority.network(true)
        assertFalse(noAuthority.beginScan()); assertNull(noAuthority.current)
        assertTrue(owner.beginScan())
        val displaced = bindings.single()
        assertNull(owner.current)
        assertTrue(owner.beginScan()); assertEquals(1, displaced.closed)
        displaced.emit(OfficialScanState.Confirmed(900))
        assertNull(owner.current)
        owner.cancel()
        bindings.last().emit(OfficialScanState.Confirmed(900))
        assertNull(owner.current)
        val session = confirmed()
        owner.cancel() // Back after the native adapter confirmed is not logout.
        assertSame(session, owner.current)
        assertFalse(open(HongguoSessionId()) { fail("foreign session") })
        assertFalse(owner.openAuthorized(session, WatchEntry.EPISODE, URI("https://example.invalid/trailer")) { fail() })
        assertTrue(open(session))
    }

    @Test fun recheckAtEachAdmissionAndIgnoreRetiredTimer() {
        activate()
        val first = confirmed(); val oldTimer = requireNotNull(clock.timer)
        assertTrue(open(first))
        val second = confirmed()
        assertEquals(1, stops); assertFalse(open(first))
        oldTimer.run()
        assertSame(second, owner.current)
        assertTrue(open(second))
        bindings.last().whileChecking = { bindings.last().emit(OfficialScanState.Invalid) }
        assertFalse(open(second) { fail("revoke inside entitlement check") })
        assertEquals(2, stops); assertNull(owner.current)
    }

    @Test fun changingEpisodeRightsStopsSynchronouslyEvenWhenAccountHasNotExpired() {
        activate()
        val session = confirmed()
        assertFalse(open(session) {
            val binding = bindings.single()
            binding.entitled = false
            binding.emit(OfficialScanState.Confirmed(600))
            assertEquals(1, stops)
        })
        assertSame(session, owner.current)
        assertFalse(open(session) { fail("entitlement withdrawn") })
        bindings.single().entitled = true
        assertTrue(open(session))
        bindings.single().entitled = false
        bindings.single().emit(OfficialScanState.Confirmed(600))
        assertEquals(2, stops)
        assertSame(session, owner.current)
    }

    @Test fun expiresAtMonotonicDeadlineWithoutAnotherUserAction() {
        activate(); val session = confirmed(); assertTrue(open(session))
        assertEquals(500L, clock.delay)
        clock.at = 599L; clock.timer!!.run()
        assertEquals(1L, clock.delay)
        clock.at = 600L; clock.timer!!.run()
        assertNull(owner.current); assertEquals(1, stops); assertEquals(1, bindings.single().closed)
        bindings.single().emit(OfficialScanState.Confirmed(900))
        assertNull(owner.current)
    }

    @Test fun networkOrForegroundLossStopsActiveViewAndRecoveryDoesNotAutoLogin() {
        activate(); val first = confirmed(); assertTrue(open(first))
        owner.network(false); owner.network(true); assertNull(owner.current)
        assertFalse(open(first)); assertEquals(1, stops)
        val second = confirmed()
        assertFalse(open(second) { owner.foreground(false) })
        assertEquals(2, stops)
        owner.foreground(true); assertNull(owner.current)
    }

    @Test fun unableToArmExpiryCannotGrantAndSynchronousBeginCallbackCannotResurrect() {
        activate(); clock.fail = true
        assertTrue(owner.beginScan())
        bindings.single().emit(OfficialScanState.Confirmed(300))
        assertNull(owner.current); assertEquals(1, bindings.single().closed)
        lateinit var interrupted: HongguoSessionOwner
        lateinit var late: Binding
        interrupted = HongguoSessionOwner(HongguoAuthority { _, cb ->
            late = Binding(cb); late.emit(OfficialScanState.Confirmed(300))
            interrupted.cancel()
            late
        }, {}, {}, clock)
        interrupted.foreground(true); interrupted.network(true)
        assertFalse(interrupted.beginScan()); assertNull(interrupted.current); assertEquals(1, late.closed)
    }
}
