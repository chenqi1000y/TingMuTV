package tv.tingmu.shell.online.playback

/** One store per verified session, held across navigation. Never persisted or reused between
 * accounts in the absence of a documented, privacy-safe provider account namespace. Only known
 * playback samples belong here. On revocation call close() so stale callbacks cannot rewrite it. */
internal class HongguoBookmarkStore private constructor() {
    private val bySeries = LinkedHashMap<String, HongguoBookmark>()
    private var closed = false

    fun put(bookmark: HongguoBookmark) {
        if (closed || !validHongguoContentId(bookmark.seriesId) ||
            !validHongguoContentId(bookmark.episodeId) || bookmark.positionMs < 0) return
        bySeries.remove(bookmark.seriesId)
        bySeries[bookmark.seriesId] = bookmark
        if (bySeries.size > 100) bySeries.remove(bySeries.keys.first())
    }

    fun get(seriesId: String): HongguoBookmark? = bySeries[seriesId]
    fun clear() { bySeries.clear() }
    fun close() { closed = true; clear() }

    companion object {
        fun sessionOnly() = HongguoBookmarkStore()
    }
}
