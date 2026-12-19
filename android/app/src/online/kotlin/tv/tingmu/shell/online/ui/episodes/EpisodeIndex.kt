package tv.tingmu.shell.online.ui.episodes

import java.util.Collections
import tv.tingmu.shell.PlatformId

private const val MAX_EPISODE_NUMBER = 10_000
private const val PAGE_SIZE = 30

@JvmInline
value class EpisodeNumber(val value: Int) {
    init { require(value in 1..MAX_EPISODE_NUMBER) }
}

internal class EpisodeGroup(
    val first: Int, val last: Int, val numbers: List<EpisodeNumber>,
) {
    val label get() = "$first – $last"
}

/**
 * Only source-confirmed presentation metadata. This type validates structural consistency;
 * the adapter/caller, not the component, must establish the source and permission to view.
 * This index carries no URLs, account/session state, rights flags or playback capability.
 */
class VerifiedEpisodeIndex private constructor(
    val platform: PlatformId,
    val title: String,
    val synopsis: String?,
    val reportedTotal: Int?,
    internal val groups: List<EpisodeGroup>,
) {
    internal fun groupIndex(number: EpisodeNumber?) = groups.indexOfFirst { number in it.numbers }
        .takeIf { it >= 0 } ?: 0

    companion object {
        /** Return null for malformed source input. Sparse listings never create missing episodes. */
        fun fromVerifiedMetadata(
            platform: PlatformId,
            title: String,
            numbers: Collection<EpisodeNumber>,
            synopsis: String? = null,
            reportedTotal: Int? = null,
        ): VerifiedEpisodeIndex? {
            val safeTitle = title.trim()
            val safeSynopsis = synopsis?.trim()?.takeIf { it.isNotEmpty() }
            if (safeTitle.isEmpty() || safeTitle.length > 200 ||
                safeTitle.any { it.isISOControl() } || (safeSynopsis?.length ?: 0) > 2_000
            ) return null
            if (reportedTotal != null && reportedTotal !in 1..MAX_EPISODE_NUMBER) return null
            if (numbers.size > MAX_EPISODE_NUMBER) return null
            val sorted = numbers.sortedBy { it.value }
            if (sorted.distinct().size != sorted.size ||
                reportedTotal != null && sorted.any { it.value > reportedTotal }
            ) return null
            val max = reportedTotal ?: sorted.lastOrNull()?.value ?: 0
            val grouped = sorted.groupBy { ((it.value - 1) / PAGE_SIZE) * PAGE_SIZE + 1 }
            val groups = grouped.map { (first, entries) ->
                EpisodeGroup(first, minOf(first + PAGE_SIZE - 1, max), Collections.unmodifiableList(entries))
            }
            return VerifiedEpisodeIndex(platform, safeTitle, safeSynopsis, reportedTotal, Collections.unmodifiableList(groups))
        }
    }
}

/** Adjacent *known* episodes across a group boundary; never a play-next signal. */
internal fun List<EpisodeGroup>.edgeNeighbor(groupIndex: Int, itemIndex: Int, forward: Boolean): EpisodeNumber? {
    val current = getOrNull(groupIndex)?.numbers ?: return null
    return if (forward && itemIndex == current.lastIndex) getOrNull(groupIndex + 1)?.numbers?.firstOrNull()
    else if (!forward && itemIndex == 0) getOrNull(groupIndex - 1)?.numbers?.lastOrNull()
    else null
}
