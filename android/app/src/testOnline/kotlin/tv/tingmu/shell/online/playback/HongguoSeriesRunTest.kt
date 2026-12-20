package tv.tingmu.shell.online.playback

import org.junit.Assert.*
import org.junit.Test

class HongguoSeriesRunTest {
    private val ids = listOf("episode_99", "episode_7", "episode_371")

    @Test fun nativeEndAdvancesOnceByProviderOrderEvenIfCallbackReenters() {
        val source = ids.toMutableList()
        val run = HongguoSeriesRun("A", source)
        source.reverse()
        val first = run.begin(ids[0])!!
        assertTrue(run.firstFrame(first))
        val launched = mutableListOf<String>()
        fun onNativeEnd(item: EpisodeRun) {
            val next = run.naturalEnd(item, autoplay = true) ?: return
            // The old player may synchronously emit again as the owner stops/disposes it.
            onNativeEnd(item)
            launched += next
            val fresh = run.begin(next)!!
            assertTrue(run.firstFrame(fresh))
            if (next == ids[1]) onNativeEnd(fresh)
        }
        onNativeEnd(first)
        assertEquals(ids.drop(1), launched)
        assertNull(run.progress(first, 100, null))
    }

    @Test fun sameEpisodeReplayAndOtherSessionCannotAdvanceOrWrite() {
        val a = HongguoSeriesRun("A", ids)
        val b = HongguoSeriesRun("A", ids)
        val old = a.begin(ids[0])!!
        val foreign = b.begin(ids[0])!!
        val current = a.begin(ids[0])!!
        assertFalse(a.firstFrame(old))
        assertFalse(a.firstFrame(foreign))
        assertNull(a.progress(old, 25, 60))
        assertNull(a.naturalEnd(foreign, true))
        assertNull(a.naturalEnd(old, true))
        assertTrue(a.firstFrame(current))
        assertEquals(ids[1], a.naturalEnd(current, true))
    }

    @Test fun closeOffLastFrameMissingAndFailedManualSelectionNeverAdvance() {
        val a = HongguoSeriesRun("A", ids)
        val unrendered = a.begin(ids.first())!!
        assertNull(a.naturalEnd(unrendered, true))
        assertFalse(a.firstFrame(unrendered))
        val disabled = a.begin(ids.first())!!
        a.firstFrame(disabled)
        assertNull(a.naturalEnd(disabled, false))
        assertNull(a.naturalEnd(disabled, true))
        val last = a.begin(ids.last())!!
        a.firstFrame(last)
        assertNull(a.naturalEnd(last, true))
        val stale = a.begin(ids.first())!!
        a.firstFrame(stale)
        assertNull(a.begin("absent"))
        assertNull(a.naturalEnd(stale, true))
        val latest = a.begin(ids.first())!!
        a.firstFrame(latest)
        a.close()
        assertFalse(a.isCurrent(latest))
        assertNull(a.naturalEnd(latest, true))
        assertNull(a.begin(ids.last()))
    }

    @Test fun measuredProgressCanResumeOnlyWithinSameVerifiedSessionAndWork() {
        val store = HongguoBookmarkStore.sessionOnly()
        val a = HongguoSeriesRun("A", ids)
        val first = a.begin(ids[1])!!
        assertNull(a.progress(first, 1200, null))
        a.firstFrame(first)
        assertNull(a.progress(first, 1200, 0))
        assertNull(a.progress(first, 1200, 1200))
        val sample = a.progress(first, 1200, 3000)!!
        store.put(sample)
        a.close()
        val fresh = HongguoSeriesRun("A", ids)
        assertEquals(sample, fresh.resume(store.get("A")))
        assertNull(HongguoSeriesRun("B", ids).resume(sample))
        assertNull(HongguoSeriesRun("A", listOf("removed")).resume(sample))
        assertNull(a.resume(sample))
        store.close(); store.put(sample)
        assertNull(store.get("A"))
        assertNull(HongguoBookmarkStore.sessionOnly().get("A"))
    }

    @Test fun malformedOrAmbiguousCatalogAndUnsafeBookmarkRejected() {
        for (invalid in listOf(emptyList(), listOf("dup", "dup"), listOf("https://bad.invalid?q=x"), listOf(" "))) {
            assertThrows(IllegalArgumentException::class.java) { HongguoSeriesRun("A", invalid) }
        }
        val s = HongguoBookmarkStore.sessionOnly()
        s.put(HongguoBookmark("A", "https://bad.invalid", 1))
        s.put(HongguoBookmark("A", "x", -1))
        assertNull(s.get("A"))
        for (i in 0..100) s.put(HongguoBookmark("work_$i", "x", 1))
        assertNull(s.get("work_0"))
        assertNotNull(s.get("work_100"))
    }
}
