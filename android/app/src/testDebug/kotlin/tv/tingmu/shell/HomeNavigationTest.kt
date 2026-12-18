package tv.tingmu.shell

import org.junit.Assert.*
import org.junit.Test

class HomeNavigationTest {
    @Test fun onlyWhitelistedCardIsRestoredNeverItsRouteOrAuthentication() {
        for (id in listOf(null, "", "stale", "DOUYIN", "login", "https://example.invalid")) {
            assertEquals(PlatformId.HONGGUO, HomeNavigation.open(id).platform)
        }
        for (id in PlatformId.entries) {
            val n = HomeNavigation.open(id.id)
            assertEquals(id, n.platform)
            assertEquals(HomePage.Cards, n.page)
            assertFalse(n.shell.canOpenContent)
            PlatformId.entries.forEach { assertSame(DemoStatus.Locked, n.shell.status(it)) }
        }
    }

    @Test fun confirmationVisitsOnlyTheSelectedLockedLoginAndBackRestoresThatCard() {
        var n = HomeNavigation.open()
        repeat(100) {
            val id = PlatformId.entries[it % 2]
            n = n.focus(id).choose(id)
            assertEquals(HomePage.LoginFromCards, n.page)
            assertEquals(id, n.platform)
            assertSame(n, n.focus(PlatformId.entries[(it + 1) % 2]))
            assertFalse(n.shell.canOpenContent)
            n = n.back()
            assertEquals(HomePage.Cards, n.page)
            assertEquals(id, n.platform)
        }
    }

    @Test fun settingsPreviewBackAndHomeExitCancellationPreserveRightCard() {
        val settings = HomeNavigation.open().focus(PlatformId.DOUYIN).settings()
        val returned = settings.previewLogin().back()
        assertEquals(HomePage.Settings, returned.page)
        val home = returned.back()
        assertEquals(HomePage.ExitConfirm, home.back().page)
        val cancelled = home.back().back()
        assertEquals(HomePage.Cards, cancelled.page)
        assertEquals(PlatformId.DOUYIN, cancelled.platform)
    }

    @Test fun lateRetryCannotOpenContentAfterBackSwitchReentryOrBackground() {
        val first = HomeNavigation.open().choose(PlatformId.HONGGUO).retry()
        val ticket = (first.shell.status(first.platform) as DemoStatus.Pending).attempt
        val later = first.back().choose(PlatformId.DOUYIN).complete(ticket)
        assertSame(DemoStatus.Locked, later.shell.status(PlatformId.DOUYIN))
        val same = first.back().choose(PlatformId.HONGGUO).retry().complete(ticket)
        assertTrue(same.shell.status(same.platform) is DemoStatus.Pending)
        val reset = first.background().complete(ticket)
        assertEquals(HomePage.Cards, reset.page)
        assertSame(DemoStatus.Locked, reset.shell.status(reset.platform))
        assertFalse(first.complete(ticket).shell.canOpenContent)
    }
}
