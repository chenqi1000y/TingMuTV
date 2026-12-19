package tv.tingmu.shell.online.ui.episodes

import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId

class EpisodeIndexTest {
    private fun index(numbers: List<Int>, total: Int? = null) = VerifiedEpisodeIndex.fromVerifiedMetadata(
        PlatformId.HONGGUO, "测试条目", numbers.map(::EpisodeNumber), reportedTotal = total,
    )

    @Test fun exactGroupsOfThirtyAndFinalPartialGroup() {
        val value = requireNotNull(index((1..86).toList().reversed(), 86))
        assertEquals(listOf("1 – 30", "31 – 60", "61 – 86"), value.groups.map { it.label })
        assertEquals(listOf(30, 30, 26), value.groups.map { it.numbers.size })
        assertEquals(1, value.groupIndex(EpisodeNumber(31)))
        assertEquals(2, value.groupIndex(EpisodeNumber(86)))
    }

    @Test fun noFabricationForGapsAndEmptyMetadata() {
        val value = requireNotNull(index(listOf(2, 29, 63), 86))
        assertEquals(listOf("1 – 30", "61 – 86"), value.groups.map { it.label })
        assertEquals(listOf(2, 29, 63), value.groups.flatMap { g -> g.numbers.map { it.value } })
        assertEquals(listOf("61 – 63"), requireNotNull(index(listOf(63))).groups.map { it.label })
        assertTrue(requireNotNull(index(emptyList())).groups.isEmpty())
    }

    @Test fun rejectDuplicateEpisodesAndInconsistentReportedTotal() {
        assertNull(index(listOf(1, 1)))
        assertNull(index(listOf(6), 5))
        assertNull(index(listOf(1), 0))
        assertNull(VerifiedEpisodeIndex.fromVerifiedMetadata(PlatformId.DOUYIN, "\n", emptyList()))
        assertThrows(IllegalArgumentException::class.java) { EpisodeNumber(0) }
    }

    @Test fun edgeFocusOnlyMovesToAnActualKnownNumber() {
        val groups = requireNotNull(index(listOf(1, 30, 33, 60, 65))).groups
        assertEquals(EpisodeNumber(33), groups.edgeNeighbor(0, 1, forward = true))
        assertEquals(EpisodeNumber(30), groups.edgeNeighbor(1, 0, forward = false))
        assertEquals(EpisodeNumber(65), groups.edgeNeighbor(1, 1, forward = true))
        assertNull(groups.edgeNeighbor(0, 0, forward = true))
        assertNull(groups.edgeNeighbor(2, 0, forward = true))
        assertNull(groups.edgeNeighbor(0, 0, forward = false))
    }
    @Test fun rapidBoundaryThenConfirmCannotDispatchOldOrNotYetFocusedEpisode() {
        val index = requireNotNull(index(listOf(30, 31)))
        val before = EpisodeGroupRender(index, 0, chooseEnabled = true)
        val after = EpisodeGroupRender(index, 1, chooseEnabled = true)
        val (thirty, thirtyOne) = listOf(30, 31).map(::EpisodeNumber)
        val guard = EpisodeDispatchGuard()

        guard.publish(before)
        guard.focus(before, thirty, isFocused = true)
        assertTrue(guard.accepts(before, thirty))
        assertTrue(guard.leave(before))
        // Confirm hit old node before recomposition, followed by a late old focus event.
        assertFalse(guard.accepts(before, thirty))
        guard.focus(before, thirty, isFocused = true)
        guard.publish(after)
        assertFalse(guard.accepts(before, thirty))
        assertFalse(guard.accepts(after, thirtyOne))

        guard.focus(after, thirtyOne, isFocused = true)
        assertTrue(guard.accepts(after, thirtyOne))
        guard.focus(before, thirty, isFocused = false)
        assertTrue(guard.accepts(after, thirtyOne))
        guard.clear()
        assertFalse(guard.accepts(after, thirtyOne))
    }

    @Test fun exactMetadataInstanceAndCapabilityMustStillBeCurrent() {
        val first = requireNotNull(index(listOf(1)))
        val equivalentNewSnapshot = requireNotNull(index(listOf(1)))
        val number = EpisodeNumber(1)
        val old = EpisodeGroupRender(first, 0, chooseEnabled = true)
        val new = EpisodeGroupRender(equivalentNewSnapshot, 0, chooseEnabled = true)
        val readOnly = EpisodeGroupRender(equivalentNewSnapshot, 0, chooseEnabled = false)
        val noSource = EpisodeGroupRender(null, 0, chooseEnabled = true)
        val guard = EpisodeDispatchGuard()

        guard.publish(old)
        guard.focus(old, number, isFocused = true)
        assertTrue(guard.accepts(old, number))
        guard.publish(new)
        guard.focus(old, number, isFocused = true)
        assertFalse(guard.accepts(old, number))
        assertFalse(guard.accepts(new, number))
        guard.focus(new, number, isFocused = true)
        assertTrue(guard.accepts(new, number))
        guard.publish(readOnly)
        guard.focus(readOnly, number, isFocused = true)
        assertFalse(guard.accepts(readOnly, number))
        guard.publish(noSource)
        guard.focus(noSource, number, isFocused = true)
        assertFalse(guard.accepts(noSource, number))
    }

}
