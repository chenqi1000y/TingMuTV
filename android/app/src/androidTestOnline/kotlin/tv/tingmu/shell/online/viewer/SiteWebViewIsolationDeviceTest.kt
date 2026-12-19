package tv.tingmu.shell.online.viewer

import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import java.util.concurrent.FutureTask
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.OnlinePhase
import tv.tingmu.shell.online.OnlineEntry
import tv.tingmu.shell.online.officialEntry
import tv.tingmu.shell.watch.WatchEntry

/** Test the installed provider on a disposable onlineDebug app. No website or account data is loaded. */
class SiteWebViewIsolationDeviceTest {
    private val instrument get() = InstrumentationRegistry.getInstrumentation()

    @Test fun installedProviderFailsClosedWithoutMultiProfile() {
        val supported = onMain {
            val capable = supportsMultipleProfiles()
            if (!capable) assertBothUnsupported()
            capable
        }
        assumeFalse("Provider has MULTI_PROFILE; unsupported-provider behavior not exercised", supported)
    }

    @Test fun installedProviderBindsBothProfilesWithoutLoadingSiteContent() {
        val supported = onMain {
            val capable = supportsMultipleProfiles()
            if (!capable) assertBothUnsupported()
            capable
        }
        // Keep this on the test thread so AndroidJUnitRunner reports a JUnit assumption skip.
        assumeTrue("Provider lacks MULTI_PROFILE; both platforms failed closed, isolation was not exercised",
            supported)

        onMain {
            val profiles = PlatformId.values().map { site ->
                val entry = OnlineEntry(site, phase = OnlinePhase.BOTH)
                try {
                    entry.foreground(true)
                    entry.enter(site)
                    // Exercise the production diagnostic route with real WebView and no HEAD request.
                    entry.requestIsolationCheck()
                    entry.checkIsolation(checkNotNull(entry.isolationPending)) {
                        SiteWebViewIsolation.probe(instrument.targetContext, it)
                    }
                    assertEquals(ProfileProbe.ISOLATED, entry.isolationResult)
                    assertNull("Isolation must not schedule even a reachability request", entry.pending)
                    assertNull(entry.login)

                    // A connected viewer must still refuse public URLs even after successful profile setup.
                    entry.viewer.connected(true)
                    assertNull(entry.viewer.showLogin(officialEntry(site)))
                    for (route in WatchEntry.values()) {
                        assertNull("Profile setup must not admit unauthenticated $site / $route",
                            entry.viewer.openWatch(route, officialEntry(site)))
                    }

                    val profile = checkNotNull(ProfileStore.getInstance().getProfile(site.webProfile()))
                    assertEquals(site.webProfile(), profile.name)
                    assertNotEquals(Profile.DEFAULT_PROFILE_NAME, profile.name)
                    profile
                } finally {
                    entry.viewer.dispose()
                }
            }
            assertNotEquals(profiles[0].name, profiles[1].name)
            assertNotSame("Sites must not use shared WebStorage", profiles[0].webStorage, profiles[1].webStorage)
        }
    }

    private fun assertBothUnsupported() {
        for (site in PlatformId.values()) {
            assertEquals(site.name, ProfileProbe.UNSUPPORTED,
                SiteWebViewIsolation.probe(instrument.targetContext, site))
        }
    }

    private fun supportsMultipleProfiles() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    private fun <T> onMain(block: () -> T): T {
        val checkRuntime = FutureTask<T> { block() }
        instrument.runOnMainSync(checkRuntime)
        return checkRuntime.get() // Propagate assertion failures to the instrumentation thread.
    }
}
