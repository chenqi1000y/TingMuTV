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
}
