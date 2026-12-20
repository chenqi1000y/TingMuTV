package tv.tingmu.shell.online.viewer

import org.junit.Assert.*
import org.junit.Test

class LoginDiagnosticsTest {
    @Test fun recognizedProviderVersionOnly() {
        val info = LoginEngine("com.android.webview", "131.0.0.12-other", true, false)
        assertEquals("WebView com.android.webview 131.0.0.12 · 隔离 有 · 静音 无", info.summary)
        assertEquals("WebView 未知 未知 · 隔离 未知 · 静音 未知",
            LoginEngine("bad\nname", "https://private", null, null).summary)
    }

    @Test fun bothIndependentSafetyFeaturesMustBePositivelyKnown() {
        for (p in listOf(null, false, true)) for (m in listOf(null, false, true)) {
            val info = LoginEngine(null, null, p, m)
            if (p == true && m == true) info.requireSupported()
            else try { info.requireSupported(); fail("unsafe engine") }
            catch (e: LoginSetupFailure) { assertTrue(e.safeReport.contains(info.summary)) }
        }
    }

    @Test fun stageNotExceptionPayloadInUserReport() {
        val info = LoginEngine("com.android.webview", "130", true, true)
        val fault = SecurityException("private detail")
        val thrown = try { info.during("绑定隔离") { throw fault } }
                     catch (e: LoginSetupFailure) { e }
        assertTrue(thrown.safeReport.contains("H2-绑定隔离"))
        assertTrue(thrown.safeReport.contains("系统权限限制"))
        assertFalse(thrown.safeReport.contains("private detail"))
        assertNull(thrown.cause)
        assertEquals(42, info.during("重试") { 42 })
    }

    @Test fun unknownProbeDoesNotPreventCheckingOtherFeature() {
        assertNull(probeEnginePart<Boolean> { throw LinkageError("private detail") })
        assertEquals(true, probeEnginePart { true })
    }
}
