package tv.tingmu.shell.online.playback

/** A fresh instance for each preparation, even when retrying the same episode. Not a permit. */
internal class EpisodeRun internal constructor(val episodeId: String)

/** Non-secret content references and measured position only; never URLs or login state. */
internal data class HongguoBookmark(val seriesId: String, val episodeId: String, val positionMs: Long)

internal fun validHongguoContentId(id: String): Boolean =
    id.length in 1..128 && id.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }

/**
 * Main-thread playback state for ONE authorized session and ONE work. Owner closes on loss of
 * authority and destroys its actual player. This sequence cannot grant a right or open media.
 * The supplied catalog must be the provider's real contiguous listing in canonical order; a
 * paged/filtered response must not cross unknown gaps. End-of-list is always a safe stop.
 */
internal class HongguoSeriesRun(val seriesId: String, orderedEpisodeIds: List<String>) {
    private val order = orderedEpisodeIds.toList()
    private val indices = order.withIndex().associate { (i, id) -> id to i }
    private var active: EpisodeRun? = null
    private var rendered = false
    private var closed = false

    init {
        require(validHongguoContentId(seriesId) && order.size in 1..10_000)
        require(indices.size == order.size && order.all(::validHongguoContentId))
    }

    /** A failed manual selection also invalidates the obsolete player's callbacks. */
    fun begin(episodeId: String): EpisodeRun? {
        invalidateItem()
        if (closed || episodeId !in indices) return null
        return EpisodeRun(episodeId).also { active = it }
    }

    fun isCurrent(item: EpisodeRun): Boolean = !closed && active === item

    fun firstFrame(item: EpisodeRun): Boolean {
        if (!isCurrent(item)) return false
        rendered = true
        return true
    }

    /** No timer synthesis. Invalid/unknown, or end-of-stream, is not a usable resume position. */
    fun progress(item: EpisodeRun, positionMs: Long, durationMs: Long?): HongguoBookmark? {
        if (!isCurrent(item) || !rendered || positionMs < 0 ||
            (durationMs != null && (durationMs <= 0 || positionMs >= durationMs))) return null
        return HongguoBookmark(seriesId, item.episodeId, positionMs)
    }

    /** Call only on a native NATURAL end, never from UI state, a timer, a seek or an error.
     * Consumption precedes returning a target so synchronous re-entry cannot advance twice. */
    fun naturalEnd(item: EpisodeRun, autoplay: Boolean): String? {
        if (!isCurrent(item)) return null
        val next = if (rendered && autoplay) order.getOrNull(indices.getValue(item.episodeId) + 1) else null
        invalidateItem()
        return next
    }

    /** Resume is just a suggestion. Re-admit exact episode and clamp against the real duration. */
    fun resume(bookmark: HongguoBookmark?): HongguoBookmark? = bookmark?.takeIf {
        !closed && it.seriesId == seriesId && it.episodeId in indices && it.positionMs >= 0
    }

    fun invalidateItem() {
        active = null
        rendered = false
    }

    fun close() {
        closed = true
        invalidateItem()
    }
}
