package tv.tingmu.shell.online.playback

import org.junit.Assert.*
import org.junit.Test

class PlaybackStartupDeadlineTest {
    private class Loop {
        var now = 10L
        var acceptPosts = true
        val posted = linkedMapOf<Runnable, Long>()
        fun deadline() = PlaybackStartupDeadline(30L, { now }, { task, wait ->
            if (acceptPosts) posted[task] = now + wait
            acceptPosts
        }, { posted.remove(it) })

        fun advance(delta: Long, dispatch: Boolean = true) {
            now += delta
            if (dispatch) posted.filterValues { it <= now }.keys.forEach(Runnable::run)
        }
    }

    @Test fun missingSurfaceOrNativeCallbackTimesOutOnceAndCannotSaveOrAdvance() {
        val loop = Loop()
        val deadline = loop.deadline()
        val run = HongguoSeriesRun("work", listOf("first", "second"))
        val item = requireNotNull(run.begin("first"))
        var failures = 0
        assertTrue(deadline.start(item) { failures++; run.invalidateItem() })
        val lateTask = loop.posted.keys.single()
        loop.advance(29)
        assertTrue(deadline.stillStarting(item))
        loop.advance(1)
        lateTask.run()
        assertEquals(1, failures)
        assertTrue(loop.posted.isEmpty())
        assertFalse(deadline.firstFrame(item))
        assertFalse(run.firstFrame(item))
        assertNull(run.progress(item, 10L, 20L))
        assertNull(run.naturalEnd(item, autoplay = true))
    }

    @Test fun onlyRealCurrentFirstFrameCanConsumeDeadline() {
        val loop = Loop()
        val deadline = loop.deadline()
        val view = EpisodeRun("same")
        val previous = EpisodeRun("same")
        assertTrue(deadline.start(view) { fail("timely first frame should cancel timeout") })
        val queuedTask = loop.posted.keys.single()
        assertFalse(deadline.firstFrame(previous))
        loop.advance(29)
        assertTrue(deadline.firstFrame(view))
        assertFalse(deadline.firstFrame(view))
        assertTrue(loop.posted.isEmpty())
        queuedTask.run()
    }

    @Test fun aDelayedHandlerCannotLetAFrameAfterDeadlineSucceed() {
        val loop = Loop()
        val deadline = loop.deadline()
        val view = EpisodeRun("episode")
        var expired = 0
        deadline.start(view) { expired++ }
        val oldTask = loop.posted.keys.single()
        loop.advance(30, dispatch = false)
        assertFalse(deadline.firstFrame(view))
        assertEquals(1, expired)
        oldTask.run()
        assertEquals(1, expired)
    }

    @Test fun cancelledAndReplacedGenerationsRemainInertEvenOnSameEpisodeRetry() {
        val loop = Loop()
        val deadline = loop.deadline()
        val old = EpisodeRun("episode")
        val retry = EpisodeRun("episode")
        deadline.start(old) { fail("old generation must not timeout") }
        val oldTask = loop.posted.keys.single()
        deadline.cancel() // revoke, stop, detach or manual change all use this cancellation
        deadline.start(retry) { fail("retry is still within its own deadline") }
        oldTask.run()
        assertFalse(deadline.stillStarting(old))
        assertTrue(deadline.stillStarting(retry))
        assertTrue(deadline.firstFrame(retry))
    }

    @Test fun rejectedTimerCannotCreateAnUnboundedActiveAttempt() {
        val loop = Loop()
        val deadline = loop.deadline()
        val view = EpisodeRun("episode")
        loop.acceptPosts = false
        assertFalse(deadline.start(view) { fail("posting failure is not playback completion") })
        assertFalse(deadline.stillStarting(view))
        assertFalse(deadline.firstFrame(view))
        assertTrue(loop.posted.isEmpty())
    }
}
