package tv.tingmu.shell

import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.settings.*
import tv.tingmu.shell.ui.AdNotice

class OfflineEntryTest {
    private val a = PlatformId.HONGGUO
    private val b = PlatformId.DOUYIN
    private val saved = mutableMapOf<PlatformId, Boolean>()
    private var remembered: PlatformId? = null
    private val prefs = object : AdPreferences {
        override fun get(platform: PlatformId) = saved[platform]
        override fun put(platform: PlatformId, enabled: Boolean) { saved[platform] = enabled }
    }
    private fun open() = OfflineEntry(remembered?.id, prefs, { remembered = it }, {}).apply { active() }

    @Test fun updateOnlyOpensFromSettingsAndReturnsToItsButtonWithoutUnlocking() {
        val e = open()
        e.appUpdate()
        assertEquals(HomePage.Cards, e.snapshot().nav.page)
        e.menu(); e.appUpdate()
        assertEquals(HomePage.AppUpdate, e.snapshot().nav.page)
        e.back()
        assertEquals(HomePage.Settings, e.snapshot().nav.page)
        assertEquals(MenuFocus.UPDATE, e.snapshot().nav.menuFocus)
        assertFalse(e.snapshot().nav.shell.canOpenContent)
    }

    @Test fun platformPreferencesComeFromActualSettingsAndSurviveReconstruction() {
        val e = open()
        e.setAds(a, false)
        assertTrue(saved.isEmpty()) // no settings-side action from the home or an outdated callback
        e.focus(b)
        e.menu()
        e.platformSettings()
        assertEquals(HomePage.PlatformSettings, e.snapshot().nav.page)
        e.setAds(b, false)
        e.back()
        assertEquals(HomePage.Settings, e.snapshot().nav.page)
        e.back()
        val home = e.snapshot()
        assertEquals(HomePage.Cards, home.nav.page)
        assertEquals(b, home.nav.platform)
        assertEquals(AdNotice.Unavailable, home.platforms.getValue(a).adNotice)
        assertEquals(AdNotice.Disabled, home.platforms.getValue(b).adNotice)
        val fresh = open().snapshot()
        assertEquals(home.platforms, fresh.platforms)
        assertEquals(b, fresh.nav.platform)
        assertFalse(fresh.nav.shell.canOpenContent)
    }

    @Test fun unsupportedSiteExitNeverReportsSuccessOrTouchesTheOtherSite() {
        val e = open()
        e.menu(); e.platformSettings()
        val untouched = e.snapshot().platforms.getValue(b)
        e.logout(a)
        val failed = e.snapshot().platforms.getValue(a)
        assertEquals(ExitPhase.FAILED, failed.exitPhase)
        assertEquals(setOf(ExitProblem.OFFICIAL_LOGOUT, ExitProblem.LOCAL_CLEANUP), failed.exitProblems)
        assertFalse(failed.officialLoginShown)
        assertEquals(untouched, e.snapshot().platforms.getValue(b))
        e.back(); e.back(); e.choose(a); e.retry()
        assertSame(DemoStatus.Locked, e.snapshot().nav.shell.status(a))
        e.back(); e.choose(b); e.retry()
        assertTrue(e.snapshot().nav.shell.status(b) is DemoStatus.Pending)
        assertFalse(e.snapshot().nav.shell.canOpenContent)
    }

    @Test fun backgroundAndNavigationDiscardTheOldVisualTicketAndNeverUnlock() {
        val e = open()
        e.choose(a); e.retry()
        val ticket = (e.snapshot().nav.shell.status(a) as DemoStatus.Pending).attempt
        e.back(); e.focus(b); e.choose(b); e.finishRetry(ticket)
        assertSame(DemoStatus.Locked, e.snapshot().nav.shell.status(b))
        e.background(); e.active(); e.finishRetry(ticket)
        val frame = e.snapshot()
        assertEquals(HomePage.Cards, frame.nav.page)
        assertTrue(frame.platforms.values.none { it.officialLoginShown })
        assertFalse(frame.nav.shell.canOpenContent)
        assertSame(DemoStatus.Locked, frame.nav.shell.status(a))
    }
}
