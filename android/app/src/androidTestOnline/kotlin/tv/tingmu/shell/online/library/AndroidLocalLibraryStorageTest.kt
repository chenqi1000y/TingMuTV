package tv.tingmu.shell.online.library

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import tv.tingmu.shell.PlatformId

@RunWith(AndroidJUnit4::class)
class AndroidLocalLibraryStorageTest {
    @Test fun privatePerSitePreferencesPersistAcrossRepositoryInstances() {
        // Prefix test files so instrumentation cannot modify a real library on this device.
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val sandbox = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("instrumentation_$name", mode)
        }
        val red = PlatformId.HONGGUO
        val douyin = PlatformId.DOUYIN
        val favorite = LibrarySection.FAVORITES
        val series = checkNotNull(PublicSeriesId.parse("7000000000000000001"))
        val redSession = LibrarySession(red)
        val douyinSession = LibrarySession(douyin)
        val sessions = mapOf(red to redSession, douyin to douyinSession)
        val authority = CurrentLibraryAccess { sessions[it] }
        val first = LocalLibrary(AndroidLocalLibraryStorage(sandbox), authority) { 42L }
        try {
            assertEquals(LibraryWrite.SAVED, first.clear(red, favorite))
            assertEquals(LibraryWrite.SAVED, first.clear(douyin, favorite))
            assertEquals(LibraryWrite.SAVED, first.addFavorite(redSession, series))
            assertEquals(LibraryWrite.SAVED, first.addFavorite(douyinSession, series))
            val reloaded = LocalLibrary(AndroidLocalLibraryStorage(sandbox), authority)
            val saved = LibraryRead.Available(listOf(LibraryRow(series, 42)))
            assertEquals(saved, reloaded.read(redSession, favorite))
            assertEquals(saved, reloaded.read(douyinSession, favorite))
            val locked = LocalLibrary(AndroidLocalLibraryStorage(sandbox))
            assertEquals(LibraryRead.Locked, locked.read(redSession, favorite))
            assertEquals(LibraryWrite.SAVED, locked.clear(red, favorite))
            assertEquals(LibraryRead.Available(emptyList()), reloaded.read(redSession, favorite))
            assertEquals(saved, reloaded.read(douyinSession, favorite))
        } finally {
            first.clear(red, favorite)
            first.clear(douyin, favorite)
        }
    }
}
