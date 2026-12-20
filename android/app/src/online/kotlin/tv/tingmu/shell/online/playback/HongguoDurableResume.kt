package tv.tingmu.shell.online.playback

import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Partition for one provider-approved, non-secret, app-local pseudonym. Syntax validation
 * is not identity verification. Only the native official binding may supply it, after
 * confirming the exact current QR attempt. Never derive it from a cookie, credential, page
 * text, phone number, raw account ID, device identity, or a guessed/constant fallback.
 */
internal class HongguoResumeScope private constructor(internal val partition: String) {
    companion object {
        fun fromOfficialAppPseudonym(value: String): HongguoResumeScope? {
            if (value.length !in 22..128 || !validHongguoContentId(value)) return null
            val bytes = MessageDigest.getInstance("SHA-256")
                .digest("tingmu:hongguo:bookmark:v1:$value".toByteArray(Charsets.UTF_8))
            val hex = "0123456789abcdef"
            return HongguoResumeScope(buildString(64) {
                for (b in bytes) {
                    append(hex[b.toInt() ushr 4 and 15])
                    append(hex[b.toInt() and 15])
                }
            })
        }
    }
}

/** New instance per verified session, even if the same account authenticates again.
 * Close on account change, revocation, disconnect, background or owner destruction.
 * Not proof of viewing rights; all playback still needs fresh admission. */
internal class HongguoResumeLease(internal val scope: HongguoResumeScope) {
    private val live = AtomicBoolean(true)
    fun isActive(): Boolean = live.get()
    fun close() { live.set(false) }
}

internal interface HongguoResumeStorage {
    /** null only when no data exists; throw on I/O failure or malformed storage. */
    fun read(): String?

    /** Atomically replace the snapshot, or clear when null. Throw on write failure. */
    fun replace(encoded: String?)
}

internal sealed interface HongguoResumeRead {
    data class Found(val bookmark: HongguoBookmark) : HongguoResumeRead
    data object Absent : HongguoResumeRead
    data object Locked : HongguoResumeRead
    data object Unavailable : HongguoResumeRead
}

internal enum class HongguoResumeWrite { SAVED, LOCKED, INVALID_SAMPLE, UNAVAILABLE }

/**
 * Optional persistence, not a login or player. No production caller until the platform
 * provides an approved stable app pseudonym and canonical public identifiers. Use only one
 * repository per process, run bounded disk I/O off the UI thread, and pin the lease at event
 * creation before queuing work. Before acting on a returned bookmark, the UI owner must
 * still have that exact live lease, a verified current catalog entry, and fresh admission.
 */
internal class HongguoDurableResume(private val storage: HongguoResumeStorage) {
    private data class Record(val partition: String, val bookmark: HongguoBookmark)
    private data class Snapshot(val raw: String?, val rows: List<Record>)
    private var uncertain = false
    private val bound = AtomicReference<HongguoResumeLease?>(null)

    /** The current native authority owner, not the disk task, calls this after verification.
     * It is independent of the storage lock so replacing a session invalidates old queued
     * work immediately, even when a disk operation is blocked. */
    fun bindVerifiedScope(scope: HongguoResumeScope): HongguoResumeLease =
        HongguoResumeLease(scope).also { bound.getAndSet(it)?.close() }

    fun owns(lease: HongguoResumeLease): Boolean = bound.get() === lease && lease.isActive()

    @Synchronized
    fun read(lease: HongguoResumeLease, seriesId: String): HongguoResumeRead {
        if (!owns(lease)) return HongguoResumeRead.Locked
        if (!publicId(seriesId)) return HongguoResumeRead.Absent
        val saved = snapshot()
        if (!owns(lease)) return HongguoResumeRead.Locked
        if (saved == null) return HongguoResumeRead.Unavailable
        val record = saved.rows.firstOrNull {
            it.partition == lease.scope.partition && it.bookmark.seriesId == seriesId
        }
        return record?.let { HongguoResumeRead.Found(it.bookmark) } ?: HongguoResumeRead.Absent
    }

    /** From a current native playback sample, not selection, simulated media or a timer guess. */
    @Synchronized
    fun remember(lease: HongguoResumeLease, bookmark: HongguoBookmark): HongguoResumeWrite {
        if (!owns(lease)) return HongguoResumeWrite.LOCKED
        if (!valid(bookmark)) return HongguoResumeWrite.INVALID_SAMPLE
        val saved = snapshot()
        if (!owns(lease)) return HongguoResumeWrite.LOCKED
        if (saved == null) return HongguoResumeWrite.UNAVAILABLE
        val partition = lease.scope.partition
        val (own, others) = saved.rows.partition { it.partition == partition }
        val recent = own.filterNot { it.bookmark.seriesId == bookmark.seriesId }.take(PER_SCOPE - 1)
        val rows = listOf(Record(partition, bookmark)) + recent + others
        // Never evict another viewer's records to make room for a new scope.
        if (rows.size > TOTAL) return HongguoResumeWrite.UNAVAILABLE
        if (rows == saved.rows) return HongguoResumeWrite.SAVED
        return mutate(lease, saved, rows)
    }

    @Synchronized
    fun eraseOwn(lease: HongguoResumeLease): HongguoResumeWrite {
        if (!owns(lease)) return HongguoResumeWrite.LOCKED
        val saved = snapshot()
        if (!owns(lease)) return HongguoResumeWrite.LOCKED
        if (saved == null) return HongguoResumeWrite.UNAVAILABLE
        val rows = saved.rows.filterNot { it.partition == lease.scope.partition }
        if (rows == saved.rows) return HongguoResumeWrite.SAVED
        return mutate(lease, saved, rows)
    }

    private fun mutate(lease: HongguoResumeLease, previous: Snapshot, rows: List<Record>): HongguoResumeWrite {
        if (!owns(lease)) return HongguoResumeWrite.LOCKED
        val success = replace(encode(rows))
        if (owns(lease)) return if (success) HongguoResumeWrite.SAVED else HongguoResumeWrite.UNAVAILABLE
        // Best-effort rollback of a discarded generation, including a failed write of uncertain effect.
        // Queued mutations are serialized. A crash cannot migrate data outside its immutable partition.
        replace(previous.raw)
        return HongguoResumeWrite.LOCKED
    }

    /** For a separately confirmed local privacy reset only. Recovers corrupt/uncertain storage. */
    @Synchronized
    fun eraseAllDeviceBookmarks(): Boolean = replace(null)

    private fun replace(raw: String?): Boolean = try {
        storage.replace(raw)
        uncertain = false
        true
    } catch (_: Exception) {
        uncertain = true
        false
    }

    private fun snapshot(): Snapshot? {
        if (uncertain) return null
        val raw = try { storage.read() } catch (_: Exception) { return null }
        if (raw == null) return Snapshot(null, emptyList())
        return decode(raw)?.let { Snapshot(raw, it) }
    }

    private fun encode(rows: List<Record>): String? = rows.takeIf { it.isNotEmpty() }
        ?.joinToString(separator = "\n", prefix = VERSION) { record ->
            val mark = record.bookmark
            "${record.partition},${mark.seriesId},${mark.episodeId},${mark.positionMs}"
        }

    private fun decode(raw: String): List<Record>? {
        if (raw.length > MAX_TEXT_SIZE || !raw.startsWith(VERSION)) return null
        val lines = raw.removePrefix(VERSION).split('\n', limit = TOTAL + 1)
        if (lines.size > TOTAL) return null
        val counts = mutableMapOf<String, Int>()
        val keys = mutableSetOf<Pair<String, String>>()
        return lines.map { line ->
            val fields = line.split(',', limit = 5)
            if (fields.size != 4 || !keyFormat.matches(fields[0])) return null
            val pos = fields[3].toLongOrNull() ?: return null
            if (fields[3] != pos.toString()) return null
            val mark = HongguoBookmark(fields[1], fields[2], pos)
            if (!valid(mark) || !keys.add(fields[0] to mark.seriesId)) return null
            val count = (counts[fields[0]] ?: 0) + 1
            if (count > PER_SCOPE) return null
            counts[fields[0]] = count
            Record(fields[0], mark)
        }
    }

    companion object {
        private const val VERSION = "1\n"
        private const val PER_SCOPE = 100
        private const val TOTAL = 500
        internal const val MAX_TEXT_SIZE = 60_000
        private const val MAX_POSITION_MS = 24 * 60 * 60 * 1_000L
        private val keyFormat = Regex("[0-9a-f]{64}")
        private val publicIdFormat = Regex("[1-9][0-9]{15,19}")
        private fun publicId(id: String) = id.length in 16..20 && publicIdFormat.matches(id)
        private fun valid(mark: HongguoBookmark) = publicId(mark.seriesId) &&
            publicId(mark.episodeId) && mark.positionMs in 0..MAX_POSITION_MS
    }
}
