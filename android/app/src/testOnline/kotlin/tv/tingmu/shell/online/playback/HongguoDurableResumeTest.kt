package tv.tingmu.shell.online.playback

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HongguoDurableResumeTest {
    @get:Rule val temp = TemporaryFolder()
    private val first = "test_pseudonym_account_A_v1"
    private val second = "test_pseudonym_account_B_v1"
    private val mark = HongguoBookmark("7212222222222222230", "7212222222222222231", 29_000)
    private val different = mark.copy(positionMs = 47_000)
    private fun HongguoDurableResume.login(value: String = first) =
        bindVerifiedScope(requireNotNull(HongguoResumeScope.fromOfficialAppPseudonym(value)))

    private class FileStore(private val file: File) : HongguoResumeStorage {
        override fun read() = file.takeIf { it.exists() }?.readText()
        override fun replace(encoded: String?) {
            if (encoded == null) file.delete() else file.writeText(encoded)
        }
    }

    private open class MemoryStore : HongguoResumeStorage {
        var raw: String? = null
        override fun read() = raw
        override fun replace(encoded: String?) { raw = encoded }
    }

    @Test fun persistedPositionSurvivesRepositoryReplacementOnlyForTheSameReverifiedScope() {
        val file = File(temp.root, "resume")
        val original = HongguoDurableResume(FileStore(file))
        val one = original.login()
        assertEquals(HongguoResumeWrite.SAVED, original.remember(one, mark))
        assertFalse(file.readText().contains(first))

        // Independent file adapter and repository, different authenticated account, same series.
        val next = HongguoDurableResume(FileStore(file))
        val two = next.login(second)
        assertSame(HongguoResumeRead.Absent, next.read(two, mark.seriesId))
        // Even an active exact token from a different repository cannot be reused.
        assertTrue(original.owns(one))
        assertSame(HongguoResumeRead.Locked, next.read(one, mark.seriesId))
        one.close()
        assertEquals(HongguoResumeWrite.SAVED, next.remember(two, different))

        val three = next.login(first)
        assertFalse(two.isActive())
        assertEquals(HongguoResumeRead.Found(mark), next.read(three, mark.seriesId))
        assertEquals(HongguoResumeWrite.SAVED, next.eraseOwn(three))
        assertSame(HongguoResumeRead.Absent, next.read(three, mark.seriesId))
        assertEquals(HongguoResumeRead.Found(different), next.read(next.login(second), mark.seriesId))
    }

    @Test fun revokedQueuedUpdateCannotReplaceAClosedLeaseOrRebindToAnotherAccount() {
        val s = MemoryStore()
        val repo = HongguoDurableResume(s)
        val a = repo.login()
        assertEquals(HongguoResumeWrite.SAVED, repo.remember(a, mark))
        val b = repo.login(second)
        assertEquals(HongguoResumeWrite.SAVED, repo.remember(b, different))
        assertEquals(HongguoResumeWrite.LOCKED, repo.remember(a, different))
        assertEquals(HongguoResumeWrite.LOCKED, repo.eraseOwn(a))
        assertEquals(HongguoResumeRead.Found(different), repo.read(b, mark.seriesId))
        assertEquals(HongguoResumeRead.Found(mark), repo.read(repo.login(), mark.seriesId))
    }

    @Test fun discardReadAndRollBackMutationIfRevocationArrivesDuringStorageCall() {
        val s = object : MemoryStore() {
            var readHook: (() -> Unit)? = null
            var writeHook: (() -> Unit)? = null
            override fun read(): String? { readHook?.invoke(); return raw }
            override fun replace(encoded: String?) {
                super.replace(encoded)
                writeHook?.let { writeHook = null; it() }
            }
        }
        val repo = HongguoDurableResume(s)
        val a = repo.login()
        assertEquals(HongguoResumeWrite.SAVED, repo.remember(a, mark))
        val existing = s.raw
        s.readHook = a::close
        assertSame(HongguoResumeRead.Locked, repo.read(a, mark.seriesId))
        s.readHook = null
        val b = repo.login()
        // Switching provider account while the exact previous writer is blocked.
        s.writeHook = { repo.login(second) }
        assertEquals(HongguoResumeWrite.LOCKED, repo.remember(b, different))
        assertEquals(existing, s.raw)
        assertEquals(HongguoResumeRead.Found(mark), repo.read(repo.login(), mark.seriesId))
    }

    @Test fun invalidInputAndDamagedOrUncertainStorageFailClosedUntilExplicitErase() {
        for (input in listOf("", "42", "https://example.invalid/opaque_non_secret_01", " ".repeat(30))) {
            assertNull(HongguoResumeScope.fromOfficialAppPseudonym(input))
        }
        val s = object : MemoryStore() {
            var fail = false
            override fun replace(encoded: String?) {
                super.replace(encoded)
                if (fail) throw IOException("write failed")
            }
        }
        val repo = HongguoDurableResume(s)
        val a = repo.login()
        for (bad in listOf(mark.copy(episodeId = "signed_source"), mark.copy(positionMs = -1), mark.copy(positionMs = Long.MAX_VALUE))) {
            assertEquals(HongguoResumeWrite.INVALID_SAMPLE, repo.remember(a, bad))
        }
        s.raw = "invalid"
        assertSame(HongguoResumeRead.Unavailable, repo.read(a, mark.seriesId))
        assertEquals(HongguoResumeWrite.UNAVAILABLE, repo.remember(a, mark))
        assertTrue(repo.eraseAllDeviceBookmarks())
        s.fail = true
        assertEquals(HongguoResumeWrite.UNAVAILABLE, repo.remember(a, mark))
        assertSame(HongguoResumeRead.Unavailable, repo.read(a, mark.seriesId))
        s.fail = false
        assertTrue(repo.eraseAllDeviceBookmarks())
        assertSame(HongguoResumeRead.Absent, repo.read(a, mark.seriesId))
    }

    @Test fun localCapacityEvictsOnlyOwnOldestHistoryAndCapsGlobalStorage() {
        val capacity = 100
        val repo = HongguoDurableResume(MemoryStore())
        fun series(account: Int, index: Int): String = "72122222222222$account" + index.toString().padStart(3, '0')
        for (account in 1..5) {
            val scope = repo.login("test_pseudonym_capacity_$account")
            for (i in 0 until capacity) {
                assertEquals(HongguoResumeWrite.SAVED, repo.remember(scope, mark.copy(seriesId = series(account, i))))
            }
        }
        val newest = mark.copy(seriesId = series(5, capacity))
        val untouched = mark.copy(seriesId = series(1, 0))
        assertEquals(HongguoResumeWrite.UNAVAILABLE, repo.remember(repo.login(), mark))
        val owner = repo.login("test_pseudonym_capacity_5")
        assertEquals(HongguoResumeWrite.SAVED, repo.remember(owner, newest))
        assertSame(HongguoResumeRead.Absent, repo.read(owner, series(5, 0)))
        assertEquals(HongguoResumeRead.Found(newest), repo.read(owner, newest.seriesId))
        assertEquals(HongguoResumeRead.Found(untouched), repo.read(repo.login("test_pseudonym_capacity_1"), untouched.seriesId))
    }
}
