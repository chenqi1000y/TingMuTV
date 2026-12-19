package tv.tingmu.shell.online.viewer

import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import java.util.concurrent.FutureTask
import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId

/** Real installed WebView feature check, never scans/loads a site or inspects session data.
 * Run on a disposable onlineDebug test installation. Does not claim TV login/playback coverage. */
class SiteWebViewIsolationDeviceTest {
    @Test fun realRuntimeMustBindBothNamedProfilesOrDeclineWhenUnsupported() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val checkRuntime = FutureTask<Unit> {
            val supported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
            val expected = if (supported) ProfileProbe.ISOLATED else ProfileProbe.UNSUPPORTED
            for (site in PlatformId.values()) {
                assertEquals(expected, SiteWebViewIsolation.probe(instrument.targetContext, site))
                if (supported) {
                    assertEquals(site.webProfile(), ProfileStore.getInstance().getProfile(site.webProfile())?.name)
                }
            }
        }
        instrument.runOnMainSync(checkRuntime)
        checkRuntime.get() // Propagate provider/assertion failures to the instrumentation thread.
    }
}
