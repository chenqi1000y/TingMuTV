package tv.tingmu.shell.online.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.tingmu.shell.PlatformId

class LocalLibraryTest {
    private val red = PlatformId.HONGGUO
    private val douyin = PlatformId.DOUYIN
    private var clock = 1L
    private val storage = MemoryLibraryStorage()
    private val redSession = LibrarySession(red)
    private val douyinSession = LibrarySession(douyin)
    private val startingSessions = mapOf(red to redSession, douyin to douyinSession)
    private var active = startingSessions
    private val repo = LocalLibrary(storage, CurrentLibraryAccess { active[it] }) { clock++ }
    private val series = id(1)

    @Test fun doesNotReadOrWriteBeforeCurrentAdmissionAndDefaultsClosed() {
        val closed = LocalLibrary(storage)
        assertEquals(LibraryRead.Locked, closed.read(redSession, LibrarySection.OPENED))
        assertEquals(LibraryWrite.LOCKED, closed.recordOpened(redSession, series))
        assertEquals(LibraryWrite.LOCKED, closed.recordWatchedEpisode(redSession, series, 1))
        assertEquals(LibraryWrite.LOCKED, closed.addFavorite(redSession, series))
        assertEquals(LibraryWrite.LOCKED, closed.addFollow(redSession, series))
        assertEquals(0, storage.reads)
        assertTrue(storage.rows.isEmpty())
    }

    @Test fun newlyAdmittedSiteStartsEmptyNoSeedRecords() {
        for (platform in listOf(red, douyin)) {
            for (section in LibrarySection.entries) {
                assertEquals(LibraryRead.Available(emptyList()), repo.read(startingSessions.getValue(platform), section))
            }
        }
        assertTrue(storage.rows.isEmpty())
    }

    @Test fun rejectsUrlsAndNonCanonicalOrUnboundedInputs() {
        val invalid = listOf(
            "", "1", "0000000000000001", "1".repeat(21), " 1234567890123456",
            "1234567890123456\n", "１２３４５６７８９０１２３４５６", "1234567890123456?tid=1",
            "https://example.invalid/1", "v1_1234567890123456", "+1234567890123456", "1".repeat(10_000),
        )
        for (raw in invalid) assertNull(PublicSeriesId.parse(raw))
        assertEquals("1234567890123456", PublicSeriesId.parse("1234567890123456")?.value)
        assertEquals("12345678901234567890", PublicSeriesId.parse("12345678901234567890")?.value)
    }

    @Test fun openNeverCountsAsPlaybackAndOnlyLastWatchedEpisodeIsRetained() {
        assertEquals(LibraryWrite.SAVED, repo.recordOpened(redSession, series))
        assertEquals(LibraryRead.Available(listOf(LibraryRow(series, 1))), repo.read(redSession, LibrarySection.OPENED))
        assertEquals(LibraryRead.Available(emptyList()), repo.read(redSession, LibrarySection.WATCHED))
        assertEquals(LibraryWrite.SAVED, repo.recordWatchedEpisode(redSession, series, 6))
        assertEquals(LibraryWrite.SAVED, repo.recordWatchedEpisode(redSession, series, 2))
        assertEquals(LibraryRead.Available(listOf(LibraryRow(series, 3, 2))), repo.read(redSession, LibrarySection.WATCHED))
        assertEquals(LibraryRead.Available(listOf(LibraryRow(series, 1))), repo.read(redSession, LibrarySection.OPENED))
    }

    @Test fun numericEpisodeMustBeWithinBoundsAndClockCannotBeInvalid() {
        assertEquals(LibraryWrite.INVALID_EVENT, repo.recordWatchedEpisode(redSession, series, 0))
        assertEquals(LibraryWrite.INVALID_EVENT, repo.recordWatchedEpisode(redSession, series, -1))
        assertEquals(LibraryWrite.INVALID_EVENT, repo.recordWatchedEpisode(redSession, series, 10_001))
        clock = Long.MAX_VALUE
        assertEquals(LibraryWrite.INVALID_EVENT, repo.recordOpened(redSession, series))
        assertTrue(storage.rows.isEmpty())
    }

    @Test fun listsAndRemovalArePerSiteAndPerSectionEvenForMatchingId() {
        assertEquals(LibraryWrite.SAVED, repo.addFavorite(redSession, series))
        assertEquals(LibraryWrite.SAVED, repo.addFollow(redSession, series))
        assertEquals(LibraryWrite.SAVED, repo.addFavorite(douyinSession, series))
        assertEquals(LibraryWrite.SAVED, repo.recordWatchedEpisode(douyinSession, series, 9))
        val redFollow = read(red, LibrarySection.FOLLOWS)
        val douyinFavorite = read(douyin, LibrarySection.FAVORITES)
        active = mapOf(douyin to douyinSession)
        assertEquals(LibraryRead.Locked, repo.read(redSession, LibrarySection.FAVORITES))
        assertEquals(LibraryWrite.SAVED, repo.remove(red, LibrarySection.FAVORITES, series))
        assertEquals(douyinFavorite, read(douyin, LibrarySection.FAVORITES))
        assertEquals(9, read(douyin, LibrarySection.WATCHED).single().episodeNumber)
        val reauthorizedRed = LibrarySession(red)
        active = mapOf(red to reauthorizedRed, douyin to douyinSession)
        assertEquals(LibraryRead.Available(emptyList()), repo.read(reauthorizedRed, LibrarySection.FAVORITES))
        assertEquals(LibraryRead.Available(redFollow), repo.read(reauthorizedRed, LibrarySection.FOLLOWS))
    }

    @Test fun newestHistoryHasBoundedRetentionWithoutTouchingExplicitMarks() {
        assertEquals(LibraryWrite.SAVED, repo.addFavorite(redSession, series))
        repeat(101) { assertEquals(LibraryWrite.SAVED, repo.recordOpened(redSession, id(it + 1))) }
        val history = read(red, LibrarySection.OPENED)
        assertEquals(100, history.size)
        assertEquals(id(101), history.first().series)
        assertFalse(history.any { it.series == series })
        assertEquals(series, read(red, LibrarySection.FAVORITES).single().series)
        // A fixed/backward wall clock may change ordering, but a new explicit open is retained.
        clock = 1
        assertEquals(LibraryWrite.SAVED, repo.recordOpened(redSession, id(102)))
        assertTrue(read(red, LibrarySection.OPENED).any { it.series == id(102) })
    }

    @Test fun fullMarksRejectOverflowAndKeepIdempotentExistingMarks() {
        repeat(200) { assertEquals(LibraryWrite.SAVED, repo.addFollow(redSession, id(it + 1))) }
        val frozen = read(red, LibrarySection.FOLLOWS)
        assertEquals(LibraryWrite.SAVED, repo.addFollow(redSession, series))
        assertEquals(LibraryWrite.FULL, repo.addFollow(redSession, id(201)))
        assertEquals(frozen, read(red, LibrarySection.FOLLOWS))
        assertEquals(LibraryWrite.SAVED, repo.addFollow(douyinSession, id(201)))
        assertEquals(LibraryWrite.SAVED, repo.addFavorite(redSession, id(201)))
    }

    @Test fun malformedDiskDataFailsClosedAndExplicitClearRecoversOnlyItsSection() {
        val invalidRows = listOf(
            "0\n${series.value},1,",
            "1\n${series.value},01,",
            "1\n${series.value},1,3", // opened must have no episode
            "1\n${series.value},1,\n${series.value},2,",
            "1\nhttps://example.invalid/secret,1,",
            "1\n" + "z".repeat(10_000),
        )
        assertEquals(LibraryWrite.SAVED, repo.addFollow(redSession, series))
        for (malformed in invalidRows) {
            val key = red to LibrarySection.OPENED
            storage.rows[key] = malformed
            assertEquals(LibraryRead.Unavailable, repo.read(redSession, LibrarySection.OPENED))
            assertEquals(LibraryWrite.UNAVAILABLE, repo.recordOpened(redSession, series))
            assertEquals(malformed, storage.rows[key])
            assertEquals(LibraryWrite.SAVED, repo.clear(red, LibrarySection.OPENED))
            assertNull(storage.rows[key])
        }
        assertEquals(series, read(red, LibrarySection.FOLLOWS).single().series)
    }

    @Test fun revocationDuringStorageReadDiscardsReadAndWrite() {
        assertEquals(LibraryWrite.SAVED, repo.addFollow(redSession, series))
        storage.onRead = { active = emptyMap() }
        assertEquals(LibraryRead.Locked, repo.read(redSession, LibrarySection.FOLLOWS))
        val reauthorizedRed = LibrarySession(red)
        active = mapOf(red to reauthorizedRed)
        assertEquals(LibraryWrite.LOCKED, repo.addFollow(reauthorizedRed, id(2)))
        assertEquals(1, storage.writes)
    }

    @Test fun storageFailureIsNotReportedAsSavedOrEmpty() {
        storage.writeAllowed = false
        assertEquals(LibraryWrite.UNAVAILABLE, repo.addFollow(redSession, series))
        assertEquals(LibraryRead.Unavailable, repo.read(redSession, LibrarySection.FOLLOWS))
        assertEquals(LibraryWrite.UNAVAILABLE, repo.clear(red, LibrarySection.FOLLOWS))
        assertEquals(LibraryRead.Available(emptyList()), repo.read(douyinSession, LibrarySection.FOLLOWS))
        storage.writeAllowed = true
        assertEquals(LibraryWrite.SAVED, repo.clear(red, LibrarySection.FOLLOWS))
        assertEquals(LibraryRead.Available(emptyList()), repo.read(redSession, LibrarySection.FOLLOWS))
        storage.onRead = { error("local storage unreadable") }
        assertEquals(LibraryRead.Unavailable, repo.read(redSession, LibrarySection.FOLLOWS))
        assertEquals(LibraryWrite.UNAVAILABLE, repo.addFollow(redSession, series))
    }

    @Test fun queuedOldGenerationNeverRunsUnderSameSitesNewSession() {
        val before = repo.read(redSession, LibrarySection.WATCHED)
        val newRed = LibrarySession(red)
        active = mapOf(red to newRed)
        assertTrue(before is LibraryRead.Available)
        assertFalse(repo.isCurrent(redSession)) // discard the previously produced result
        assertTrue(repo.isCurrent(newRed))
        val priorReads = storage.reads
        assertEquals(LibraryRead.Locked, repo.read(redSession, LibrarySection.WATCHED))
        assertEquals(LibraryWrite.LOCKED, repo.recordWatchedEpisode(redSession, series, 1))
        assertEquals(LibraryWrite.LOCKED, repo.addFavorite(LibrarySession(red), series))
        assertEquals(priorReads, storage.reads)
        assertEquals(0, storage.writes)
        assertEquals(LibraryRead.Available(emptyList()), repo.read(newRed, LibrarySection.WATCHED))
    }

    @Test fun reassignmentDuringDiskCommitDoesNotPublishAndRestoresPriorValue() {
        assertEquals(LibraryWrite.SAVED, repo.recordWatchedEpisode(redSession, series, 2))
        val before = storage.rows.toMap()
        val newRed = LibrarySession(red)
        storage.onSave = { active = mapOf(red to newRed) }
        assertEquals(LibraryWrite.LOCKED, repo.recordWatchedEpisode(redSession, series, 3))
        assertEquals(before, storage.rows)
        assertEquals(2, (repo.read(newRed, LibrarySection.WATCHED) as LibraryRead.Available).rows.single().episodeNumber)
    }

    @Test fun revocationDuringFirstCommitRestoresAbsentBucket() {
        storage.onSave = { active = emptyMap() }
        assertEquals(LibraryWrite.LOCKED, repo.recordOpened(redSession, series))
        assertEquals(2, storage.writes)
        assertTrue(storage.rows.isEmpty())
    }

    @Test fun failedRollbackQuarantinesOnlyAffectedBucketInSameOwner() {
        val newRed = LibrarySession(red)
        storage.onSave = {
            active = mapOf(red to newRed, douyin to douyinSession)
            storage.writeAllowed = false
        }
        assertEquals(LibraryWrite.LOCKED, repo.addFollow(redSession, series))
        assertEquals(LibraryRead.Unavailable, repo.read(newRed, LibrarySection.FOLLOWS))
        assertEquals(LibraryRead.Available(emptyList()), repo.read(douyinSession, LibrarySection.FOLLOWS))
        assertEquals(LibraryRead.Available(emptyList()), repo.read(newRed, LibrarySection.FAVORITES))
        storage.onSave = {}
        storage.writeAllowed = true
        assertEquals(LibraryWrite.SAVED, repo.clear(red, LibrarySection.FOLLOWS))
        assertEquals(LibraryRead.Available(emptyList()), repo.read(newRed, LibrarySection.FOLLOWS))
    }

    private fun read(platform: PlatformId, section: LibrarySection): List<LibraryRow> =
        (repo.read(startingSessions.getValue(platform), section) as LibraryRead.Available).rows

    private fun id(number: Int): PublicSeriesId = checkNotNull(PublicSeriesId.parse("70000000000000" + number.toString().padStart(5, '0')))

    private class MemoryLibraryStorage : LibraryStorage {
        val rows = mutableMapOf<Pair<PlatformId, LibrarySection>, String>()
        var reads = 0
        var writes = 0
        var writeAllowed = true
        var onRead = {}
        var onSave = {}

        override fun load(platform: PlatformId, section: LibrarySection): String? {
            reads++
            onRead()
            return rows[platform to section]
        }

        override fun save(platform: PlatformId, section: LibrarySection, encoded: String?): Boolean {
            writes++
            if (!writeAllowed) return false
            if (encoded == null) rows.remove(platform to section)
            else rows[platform to section] = encoded
            onSave()
            return true
        }
    }
}
