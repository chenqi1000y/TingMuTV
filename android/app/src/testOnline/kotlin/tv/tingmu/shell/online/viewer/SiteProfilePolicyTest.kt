package tv.tingmu.shell.online.viewer

import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId.DOUYIN
import tv.tingmu.shell.PlatformId.HONGGUO

class SiteProfilePolicyTest {
    @Test fun nonDefaultSlotsAreStableAndDifferent() {
        assertEquals("tingmu_hongguo_v1", HONGGUO.webProfile())
        assertEquals("tingmu_douyin_v1", DOUYIN.webProfile())
        assertNotEquals(HONGGUO.webProfile(), DOUYIN.webProfile())
    }

    @Test fun unsupportedProviderNeverCreatesAWebView() {
        assertEquals(ProfileProbe.UNSUPPORTED, inspectBlank<Any>(HONGGUO, { false },
            { error("must not allocate") }, { _, _ -> error("must not bind") }, { error("no view") }))
    }

    @Test fun matchingProfileMustBindBeforeConfirmedRelease() {
        val events = mutableListOf<String>()
        val view = Any()
        assertEquals(ProfileProbe.ISOLATED, inspectBlank(DOUYIN, { true },
            { events += "new"; view }, { v, name -> assertSame(view, v); events += name; true },
            { assertSame(view, it); events += "release" }))
        assertEquals(listOf("new", DOUYIN.webProfile(), "release"), events)
    }

    @Test fun wrongProfileOrThrownBindBothReleaseAndFail() {
        var releases = 0
        for (throws in listOf(false, true)) {
            assertEquals(ProfileProbe.FAILED, inspectBlank(HONGGUO, { true }, { Any() },
                { _, _ -> if (throws) error("provider updated") else false }, { releases++ }))
        }
        assertEquals(2, releases)
    }

    @Test fun providerAndReleaseFailuresDoNotReportReady() {
        assertEquals(ProfileProbe.FAILED, inspectBlank(HONGGUO, { throw NoClassDefFoundError() },
            { Any() }, { _, _ -> true }, { fail() }))
        assertEquals(ProfileProbe.FAILED, inspectBlank(HONGGUO, { true }, { Any() },
            { _, _ -> true }, { error("destroy failed") }))
    }

    @Test fun absentOrUnsupportedNeverUseAnotherSlot() {
        val selected = mutableListOf<String>()
        var available = false
        val eraser = SiteDataEraser<Any>({ available }, { selected += it; null },
            { _, _ -> error("must not erase") })
        val results = mutableListOf<SiteDataResult>()
        eraser.clear(HONGGUO, results::add)
        available = true
        eraser.clear(DOUYIN, results::add)
        assertEquals(listOf(SiteDataResult.UNSUPPORTED, SiteDataResult.NOTHING_STORED), results)
        assertEquals(listOf(DOUYIN.webProfile()), selected)
        assertFalse(eraser.busy(DOUYIN))
    }

    @Test fun onlyTheRequestedProfileClearsAndOnlyAfterCompletion() {
        val starts = mutableListOf<String>()
        val callbacks = mutableMapOf<String, () -> Unit>()
        val results = mutableListOf<SiteDataResult>()
        val eraser = SiteDataEraser({ true }, { it }, { slot, cb -> starts += slot; callbacks[slot] = cb })
        eraser.clear(HONGGUO, results::add)
        assertTrue(results.isEmpty()); assertTrue(eraser.busy(HONGGUO)); assertFalse(eraser.busy(DOUYIN))
        eraser.clear(HONGGUO, results::add)
        assertEquals(listOf(SiteDataResult.BUSY), results)
        eraser.clear(DOUYIN, results::add)
        callbacks.getValue(DOUYIN.webProfile()).invoke()
        assertFalse(eraser.busy(DOUYIN)); assertTrue(eraser.busy(HONGGUO))
        val first = callbacks.getValue(HONGGUO.webProfile())
        first()
        eraser.clear(HONGGUO, results::add)
        first() // stale native completion cannot finish a later erase.
        assertTrue(eraser.busy(HONGGUO))
        callbacks.getValue(HONGGUO.webProfile()).invoke()
        assertFalse(eraser.busy(HONGGUO))
        assertEquals(listOf(SiteDataResult.BUSY) + List(3) { SiteDataResult.CLEARED }, results)
        assertEquals(listOf(HONGGUO.webProfile(), DOUYIN.webProfile(), HONGGUO.webProfile()), starts)
    }

    @Test fun failingNativeStartNeverClaimsClearAndReleasesOnlyItsOwnRequest() {
        val results = mutableListOf<SiteDataResult>()
        var stale: (() -> Unit)? = null
        val eraser = SiteDataEraser({ true }, { it }, { _, cb -> stale = cb; error("provider failed") })
        eraser.clear(HONGGUO, results::add)
        stale!!()
        assertEquals(listOf(SiteDataResult.FAILED), results)
        assertFalse(eraser.busy(HONGGUO))
    }
}
