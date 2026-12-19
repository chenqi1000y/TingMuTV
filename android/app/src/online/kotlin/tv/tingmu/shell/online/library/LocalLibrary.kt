package tv.tingmu.shell.online.library

import tv.tingmu.shell.PlatformId

/** Accept only a verified public catalogue's decimal series ID, never the page URL, a
 * share/deep-link token or an account ID. Syntax validation is not proof of provenance;
 * a platform without a verified stable catalogue identifier cannot populate this library. */
@JvmInline
internal value class PublicSeriesId private constructor(val value: String) {
    companion object {
        private val format = Regex("[1-9][0-9]{15,19}")

        fun parse(raw: String): PublicSeriesId? =
            if (raw.length in 16..20 && format.matches(raw)) PublicSeriesId(raw) else null
    }
}

internal enum class LibrarySection(
    val storageKey: String,
    val capacity: Int,
    val needsEpisode: Boolean = false,
    val userMark: Boolean = false,
) {
    OPENED("opened", 100),
    WATCHED("watched", 100, needsEpisode = true),
    FAVORITES("favorites", 200, userMark = true),
    FOLLOWS("follows", 200, userMark = true),
}

internal data class LibraryRow(
    val series: PublicSeriesId,
    val recordedAtMillis: Long,
    val episodeNumber: Int? = null,
)

internal sealed interface LibraryRead {
    data class Available(val rows: List<LibraryRow>) : LibraryRead
    object Locked : LibraryRead
    object Unavailable : LibraryRead
}

internal enum class LibraryWrite { SAVED, LOCKED, INVALID_EVENT, FULL, UNAVAILABLE }

/** Opaque library scope, minted only by the future verified WatchGate owner. One new
 * instance for each admitted viewer generation; never serialize it or reuse it after revocation. */
internal class LibrarySession(val platform: PlatformId)

/** Not an authorization provider. The owner exposes its exact currently admitted viewer
 * generation (or null), never a value derived from the library or site cookies. */
internal fun interface CurrentLibraryAccess {
    fun current(platform: PlatformId): LibrarySession?
}

internal interface LibraryStorage {
    /** null means never written/cleared. Corruption or I/O failures must not look like absence. */
    fun load(platform: PlatformId, section: LibrarySection): String?
    fun save(platform: PlatformId, section: LibrarySection, encoded: String?): Boolean
}

/** One repository owner per process, consuming current, trusted app events only. Pin the
 * session at event creation, not when queued work is dispatched. The caller must serialize
 * authorization/generation transitions and the bounded storage transaction on one owner,
 * forbid reentrant storage mutations, and recheck the pinned session on that owner before
 * publishing asynchronous results. Do not enable wiring if the owner cannot preserve this.
 * This code neither opens pages nor makes a playback decision. Do not bind it to external
 * intents, the login WebView or a native JS bridge. */
internal class LocalLibrary(
    private val storage: LibraryStorage,
    private val access: CurrentLibraryAccess = CurrentLibraryAccess { null },
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    // Android's preference cache can change even if its disk commit fails. Don't present
    // those in-memory values as saved. A successful explicit clear recovers the section.
    private val uncertain = mutableSetOf<Pair<PlatformId, LibrarySection>>()

    @Synchronized
    fun read(session: LibrarySession, section: LibrarySection): LibraryRead {
        if (!isCurrent(session)) return LibraryRead.Locked
        val rows = checked { load(session.platform, section) }
        if (!isCurrent(session)) return LibraryRead.Locked
        return rows?.let { LibraryRead.Available(it.rows) } ?: LibraryRead.Unavailable
    }

    /** Invoke on the owner again before publishing data if this result crossed a queue. */
    fun isCurrent(session: LibrarySession): Boolean =
        checked { access.current(session.platform) } === session

    /** User explicitly selected and successfully opened an authorized series detail. Not watched. */
    fun recordOpened(session: LibrarySession, series: PublicSeriesId): LibraryWrite =
        append(session, LibrarySection.OPENED, series)

    /** Only after a trusted official player actually reports playback for this episode.
     * Do not call when the media page loads, when episode selection changes, or on a timer. */
    fun recordWatchedEpisode(session: LibrarySession, series: PublicSeriesId, episodeNumber: Int): LibraryWrite =
        append(session, LibrarySection.WATCHED, series, episodeNumber)

    fun addFavorite(session: LibrarySession, series: PublicSeriesId): LibraryWrite =
        append(session, LibrarySection.FAVORITES, series)

    fun addFollow(session: LibrarySession, series: PublicSeriesId): LibraryWrite =
        append(session, LibrarySection.FOLLOWS, series)

    /** Local privacy controls may delete data even while logged out. No access is granted. */
    @Synchronized
    fun remove(platform: PlatformId, section: LibrarySection, series: PublicSeriesId): LibraryWrite {
        val current = checked { load(platform, section) } ?: return LibraryWrite.UNAVAILABLE
        val remaining = current.rows.filterNot { it.series == series }
        return if (remaining.size == current.rows.size) LibraryWrite.SAVED
        else persist(platform, section, encode(remaining))
    }

    /** Clear a whole section even if its underlying storage is no longer readable. */
    @Synchronized
    fun clear(platform: PlatformId, section: LibrarySection): LibraryWrite =
        persist(platform, section, null)

    @Synchronized
    private fun append(
        session: LibrarySession,
        section: LibrarySection,
        series: PublicSeriesId,
        episodeNumber: Int? = null,
    ): LibraryWrite {
        if (!isCurrent(session)) return LibraryWrite.LOCKED
        val timestamp = checked { nowMillis() }
        if (!isCurrent(session)) return LibraryWrite.LOCKED
        if (timestamp == null) return LibraryWrite.UNAVAILABLE
        val row = LibraryRow(series, timestamp, episodeNumber)
        if (!LibraryEncoding.valid(section, row)) return LibraryWrite.INVALID_EVENT
        val platform = session.platform
        val current = checked { load(platform, section) }
        if (!isCurrent(session)) return LibraryWrite.LOCKED
        if (current == null) return LibraryWrite.UNAVAILABLE
        if (section.userMark) {
            // Repeated marks are idempotent. Never silently evict an explicit user choice.
            if (current.rows.any { it.series == series }) return LibraryWrite.SAVED
            if (current.rows.size >= section.capacity) return LibraryWrite.FULL
        }
        // Reserve a slot for the new open/watch even if two events have the same clock
        // tick, or the local wall clock moved backwards.
        val records = sort(current.rows.filterNot { it.series == series }.take(section.capacity - 1) + row)
        val encoded = encode(records)
        if (!isCurrent(session)) return LibraryWrite.LOCKED
        val result = persist(platform, section, encoded)
        if (isCurrent(session)) return result

        // Owner-contract violation: authority changed during I/O. Suppress publication,
        // and try to put back the exact prior value (including absence). A failed rollback
        // quarantines the section until explicit clear. This cannot replace serialization:
        // no SharedPreferences rollback can be guaranteed across process death/I/O failure.
        persist(platform, section, current.encoded)
        return LibraryWrite.LOCKED
    }

    private data class StoredRecords(val encoded: String?, val rows: List<LibraryRow>)

    private fun load(platform: PlatformId, section: LibrarySection): StoredRecords? {
        if ((platform to section) in uncertain) return null
        val encoded = storage.load(platform, section) ?: return StoredRecords(null, emptyList())
        return LibraryEncoding.decode(section, encoded)?.let { StoredRecords(encoded, sort(it)) }
    }

    private fun encode(rows: List<LibraryRow>): String? =
        rows.takeUnless { it.isEmpty() }?.let(LibraryEncoding::encode)

    private fun persist(platform: PlatformId, section: LibrarySection, encoded: String?): LibraryWrite {
        val key = platform to section
        if (checked { storage.save(platform, section, encoded) } == true) {
            uncertain.remove(key)
            return LibraryWrite.SAVED
        }
        uncertain.add(key)
        return LibraryWrite.UNAVAILABLE
    }

    private fun sort(rows: List<LibraryRow>): List<LibraryRow> =
        rows.sortedWith(compareByDescending<LibraryRow> { it.recordedAtMillis }.thenBy { it.series.value })

    private inline fun <T> checked(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    }
}

/** Tiny versioned, bounded format. There is no string field for URLs, account or site data. */
internal object LibraryEncoding {
    private const val VERSION = "1\n"
    private const val MAX_ROW_LENGTH = 43
    private const val MAX_TIMESTAMP = 253_402_300_799_999L
    private const val MAX_EPISODE = 10_000

    fun valid(section: LibrarySection, row: LibraryRow): Boolean =
        row.recordedAtMillis in 1..MAX_TIMESTAMP &&
            if (section.needsEpisode) row.episodeNumber != null && row.episodeNumber in 1..MAX_EPISODE
            else row.episodeNumber == null

    fun encode(rows: List<LibraryRow>): String =
        rows.joinToString(separator = "\n", prefix = VERSION) {
            "${it.series.value},${it.recordedAtMillis},${it.episodeNumber ?: ""}"
        }

    fun decode(section: LibrarySection, raw: String): List<LibraryRow>? {
        if (raw.length > VERSION.length + section.capacity * (MAX_ROW_LENGTH + 1)) return null
        if (!raw.startsWith(VERSION)) return null
        val rows = raw.removePrefix(VERSION).split('\n', limit = section.capacity + 1)
        if (rows.size > section.capacity) return null
        val seen = mutableSetOf<PublicSeriesId>()
        return rows.map {
            if (it.length > MAX_ROW_LENGTH) return null
            val fields = it.split(',', limit = 4)
            if (fields.size != 3) return null
            val id = PublicSeriesId.parse(fields[0]) ?: return null
            val timestamp = fields[1].toLongOrNull() ?: return null
            if (fields[1] != timestamp.toString()) return null
            val episode = if (fields[2].isEmpty()) null else fields[2].toIntOrNull() ?: return null
            if (episode != null && fields[2] != episode.toString()) return null
            val row = LibraryRow(id, timestamp, episode)
            if (!valid(section, row) || !seen.add(id)) return null
            row
        }
    }
}
