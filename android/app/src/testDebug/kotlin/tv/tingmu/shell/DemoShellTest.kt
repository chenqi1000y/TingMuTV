package tv.tingmu.shell

import org.junit.Assert.*
import org.junit.Test

class DemoShellTest {
    private val h = PlatformId.HONGGUO
    private val d = PlatformId.DOUYIN
    private fun DemoShell.token() = (status(selected) as DemoStatus.Pending).attempt

    @Test fun coldStartHasExactlyTwoLockedPlatforms() {
        val s = DemoShell.coldStart()
        assertEquals(listOf("hongguo", "douyin"), PlatformId.entries.map { it.id })
        assertEquals(h, s.selected)
        PlatformId.entries.forEach { assertSame(DemoStatus.Locked, s.status(it)) }
        assertFalse(s.canOpenContent)
    }

    @Test fun simulationsIsolateBothDirectionsAndNeverPermitContent() {
        for (platform in PlatformId.entries) {
            val other = PlatformId.entries.single { it != platform }
            val waiting = DemoShell.coldStart().select(platform).start()
            assertFalse(waiting.canOpenContent)
            val done = waiting.finish(waiting.token())
            assertSame(DemoStatus.Simulated, done.status(platform))
            assertSame(DemoStatus.Locked, done.status(other))
            assertFalse(done.canOpenContent)
            assertSame(done, done.finish(waiting.token()))
            val switched = done.select(other)
            assertEquals(other, switched.selected)
            assertSame(DemoStatus.Locked, switched.status(other))
            assertSame(DemoStatus.Simulated, switched.status(platform))
            assertFalse(switched.canOpenContent)
        }
    }

    @Test fun cancelThenRetryRejectsOldCallbackEvenForSamePlatform() {
        val first = DemoShell.coldStart().start()
        val cancelled = first.cancel()
        assertSame(DemoStatus.Locked, cancelled.status(h))
        assertSame(cancelled, cancelled.finish(first.token()))
        val next = cancelled.start()
        assertSame(next, next.finish(first.token()))
        assertSame(DemoStatus.Simulated, next.finish(next.token()).status(h))
    }

    @Test fun switchingAwayAndBackDoesNotRevivePendingAttempt() {
        val first = DemoShell.coldStart().start()
        val second = first.select(d).start()
        assertSame(DemoStatus.Locked, second.status(h))
        assertSame(second, second.finish(first.token()))
        val back = second.select(h).start()
        assertSame(DemoStatus.Locked, back.status(d))
        assertSame(back, back.finish(first.token()))
        assertSame(back, back.finish(second.token()))
        assertSame(DemoStatus.Simulated, back.finish(back.token()).status(h))
    }

    @Test fun restartingInPlaceInvalidatesThePreviousAttempt() {
        val first = DemoShell.coldStart().start()
        val replacement = first.start()
        assertSame(replacement, replacement.finish(first.token()))
        assertNotSame(first.token(), replacement.token())
        assertSame(replacement, replacement.select(h))
    }

    @Test fun backgroundAndProcessRecreationDoNotRestoreStateOrTokens() {
        val first = DemoShell.coldStart().start()
        val second = first.finish(first.token()).select(d).start()
        val stopped = second.leaveForeground()
        PlatformId.entries.forEach { assertSame(DemoStatus.Locked, stopped.status(it)) }
        assertSame(stopped, stopped.finish(second.token()))
        val newProcess = DemoShell.coldStart().select(d).start()
        assertSame(newProcess, newProcess.finish(second.token()))
        assertFalse(newProcess.canOpenContent)
    }
}
