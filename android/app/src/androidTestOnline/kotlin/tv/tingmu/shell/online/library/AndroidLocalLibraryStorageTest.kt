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
        val first = LocalLibrary(AndroidLocalLibraryStorage(sandbox), CurrentLibraryAccess { true }) { 42L }
        try {
            assertEquals(LibraryWrite.SAVED, first.clear(red, favorite))
            assertEquals(LibraryWrite.SAVED, first.clear(douyin, favorite))
            assertEquals(LibraryWrite.SAVED, first.addFavorite(red, series))
            assertEquals(LibraryWrite.SAVED, first.addFavorite(douyin, series))
            val reloaded = LocalLibrary(AndroidLocalLibraryStorage(sandbox), CurrentLibraryAccess { true })
            val saved = LibraryRead.Available(listOf(LibraryRow(series, 42)))
            assertEquals(saved, reloaded.read(red, favorite))
            assertEquals(saved, reloaded.read(douyin, favorite))
            val locked = LocalLibrary(AndroidLocalLibraryStorage(sandbox))
            assertEquals(LibraryRead.Locked, locked.read(red, favorite))
            assertEquals(LibraryWrite.SAVED, locked.clear(red, favorite))
            assertEquals(LibraryRead.Available(emptyList()), reloaded.read(red, favorite))
            assertEquals(saved, reloaded.read(douyin, favorite))
        } finally {
            first.clear(red, favorite)
            first.clear(douyin, favorite)
        }
    }
}
