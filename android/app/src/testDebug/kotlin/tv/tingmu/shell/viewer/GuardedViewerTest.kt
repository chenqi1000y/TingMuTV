package tv.tingmu.shell.viewer

import java.net.URI
import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.watch.OfficialWatchEvidence
import tv.tingmu.shell.watch.ScanAttempt
import tv.tingmu.shell.watch.WatchEntry

class GuardedViewerTest {
    @Test fun defaultAndUnprovenIsolationCannotCreateAPage() {
        val default = ready(GuardedViewer(left))
        assertNull(default.showLogin(leftLogin))
        assertNull(default.openWatch(WatchEntry.HOME, leftShow))
        val h = Harness(verifiedIsolation = false)
        assertNull(h.host.showLogin(leftLogin))
        assertNull(h.host.openWatch(WatchEntry.HOME, leftShow))
        assertTrue(h.surfaces.isEmpty())
    }

    @Test fun loginFrameAloneNeverPermitsMediaAndOfficialEvidenceMustStillPass() {
        val h = Harness()
        assertNull(h.host.openWatch(WatchEntry.HOME, leftShow))
        val login = h.host.showLogin(leftLogin)!!
        assertFalse(h.host.enterFullscreen(login))
        assertFalse(h.host.remote(login, RemoteKey.PLAY))
        assertTrue(h.host.remote(login, RemoteKey.CONFIRM))
        assertTrue(h.host.redirected(login, loginRefresh))
        assertEquals(listOf(leftLogin, loginRefresh), h.surfaces.single().loads)
        assertEquals(listOf(RemoteKey.CONFIRM), h.surfaces.single().keys)
        // Loading the page, pressing confirm and a rotation did not create an official session.
        assertFalse(h.host.confirmOfficialLogin(login))
        assertNull(h.host.openWatch(WatchEntry.HOME, leftShow))
        assertTrue(h.surfaces.single().destroyed)
    }

    @Test fun loginAllowlistNeverAllowsAShowOrAnyExternalScheme() {
        val blocked = listOf(leftShow, rightShow, URI("file:///local"), URI("content://local/image"),
            URI("intent://example"), URI("https://anonymous@left.invalid/scan"),
            URI("https://left.invalid:8080/scan"), URI("https://left.invalid/scan#content"))
        for (url in blocked) {
            val h = Harness()
            val login = h.host.showLogin(leftLogin)!!
            assertFalse(h.host.redirected(login, url))
            assertEquals(listOf(leftLogin), h.surfaces.single().loads)
            assertTrue(h.surfaces.single().destroyed)
        }
    }

    @Test fun watchDoesNotPersistPermitAcrossKeysOrRedirects() {
        val h = Harness()
        val id = h.authorize()
        val viewer = h.surfaces.last()
        assertNull(h.host.openWatch(WatchEntry.EXTERNAL_LINK, leftShow))
        assertTrue(h.host.remote(id, RemoteKey.RIGHT))
        h.allowOfficialPage = false
        assertFalse(h.host.redirected(id, leftEpisode))
        assertEquals(listOf(leftShow), viewer.loads)
        assertTrue(viewer.destroyed)
        assertFalse(h.host.remote(id, RemoteKey.PLAY))
    }

    @Test fun missingCurrentEvidenceStopsBeforeDispatchingEvenAPreviouslyAllowedKey() {
        val h = Harness()
        val id = h.authorize()
        val viewer = h.surfaces.last()
        h.officialSession = false
        assertFalse(h.host.remote(id, RemoteKey.PLAY))
        assertEquals(emptyList<RemoteKey>(), viewer.keys)
        assertTrue(viewer.destroyed)
        assertEquals(listOf("stop", "destroy"), h.events.takeLast(2))
    }

    @Test fun backExitsNativeFullscreenThenLoadsVerifiedHistoryThenCloses() {
        val h = Harness()
        val id = h.authorize()
        val viewer = h.surfaces.last()
        assertTrue(h.host.redirected(id, leftEpisode))
        assertTrue(h.host.enterFullscreen(id))
        viewer.overlay = true
        assertEquals(BackResult.OVERLAY, h.host.back(id))
        assertFalse(viewer.overlay)
        assertEquals(BackResult.FULLSCREEN, h.host.back(id))
        assertEquals("exit-and-stop", h.events.last())
        assertEquals(BackResult.PREVIOUS_PAGE, h.host.back(id))
        assertEquals(listOf(leftShow, leftEpisode, leftShow), viewer.loads)
        assertEquals(BackResult.PLATFORM_CARD, h.host.back(id))
        assertEquals(listOf("stop", "destroy"), h.events.takeLast(2))
        assertEquals(BackResult.IGNORED, h.host.back(id))
    }

    @Test fun backHistoryNeverReloadsDeniedDestination() {
        val h = Harness()
        val id = h.authorize()
        val viewer = h.surfaces.last()
        assertTrue(h.host.redirected(id, leftEpisode))
        h.deniedPage = leftShow
        assertEquals(BackResult.PLATFORM_CARD, h.host.back(id))
        assertEquals(listOf(leftShow, leftEpisode), viewer.loads)
        assertTrue(viewer.destroyed)
    }

    @Test fun switchingDestroysPreviousSurfaceAndIgnoresOldCallbacks() {
        val h = Harness()
        val id = h.authorize()
        val leftView = h.surfaces.last()
        h.host.select(right)
        assertTrue(leftView.destroyed)
        assertNull(h.host.openWatch(WatchEntry.HOME, rightShow))
        val current = h.host.showLogin(rightLogin)!!
        assertNotSame(id, current)
        assertFalse(h.host.confirmOfficialLogin(id))
        assertFalse(h.host.redirected(id, leftEpisode))
        assertFalse(h.host.remote(id, RemoteKey.PLAY))
        assertEquals(BackResult.IGNORED, h.host.back(id))
        assertTrue(h.host.confirmOfficialLogin(current))
        assertNotNull(h.host.openWatch(WatchEntry.HOME, rightShow))
        assertTrue(h.surfaces.dropLast(1).all { it.destroyed })
        assertFalse(h.surfaces.last().destroyed)
    }

    @Test fun lossOfForegroundConnectionOrAuthorizationTearsDownWithoutAutoRestore() {
        val losses: List<(GuardedViewer) -> Unit> = listOf(
            { it.foreground(false) }, { it.connected(false) }, { it.invalidate(left) }, { it.dispose() })
        for (lose in losses) {
            val h = Harness()
            val id = h.authorize()
            val viewer = h.surfaces.last()
            assertTrue(h.host.enterFullscreen(id))
            lose(h.host)
            assertTrue(viewer.destroyed)
            assertFalse(h.host.remote(id, RemoteKey.PLAY))
            h.host.foreground(true)
            h.host.connected(true)
            assertNull(h.host.openWatch(WatchEntry.PAGE_RESTORE, leftShow))
        }
    }

    @Test fun cleanupErrorStillAttemptsDestroyAndPreventsAnyNewSurface() {
        val h = Harness()
        h.authorize()
        val viewer = h.surfaces.last()
        viewer.failStop = true
        h.host.foreground(false)
        assertTrue(viewer.destroyed)
        assertTrue(h.host.cleanupFailed)
        val before = h.surfaces.size
        h.host.foreground(true)
        assertNull(h.host.showLogin(leftLogin))
        assertEquals(before, h.surfaces.size)
    }

    @Test fun lateLoginAfterBackgroundOrBackCannotConfirmOnANewSurface() {
        val h = Harness()
        val old = h.host.showLogin(leftLogin)!!
        h.officialSession = true
        assertEquals(BackResult.PLATFORM_CARD, h.host.back(old))
        h.host.foreground(false)
        assertNull(h.host.showLogin(leftLogin))
        h.host.foreground(true)
        val current = h.host.showLogin(leftLogin)!!
        assertFalse(h.host.confirmOfficialLogin(old))
        assertTrue(h.host.confirmOfficialLogin(current))
    }

    @Test fun factoryCannotSynchronouslyCreateAnotherSurface() {
        val h = Harness()
        h.beforePrepare = { assertNull(h.host.showLogin(leftLogin)) }
        assertNotNull(h.host.showLogin(leftLogin))
        assertEquals(1, h.prepareCalls)
        assertEquals(listOf(leftLogin), h.surfaces.single().loads)
        assertFalse(h.surfaces.single().destroyed)
    }

    @Test fun callbacksCannotCreateDuringReleaseEvenIfCleanupFails() {
        val h = Harness()
        val id = h.host.showLogin(leftLogin)!!
        val old = h.surfaces.single()
        old.onStop = { assertNull(h.host.showLogin(leftLogin)) }
        old.onDestroy = { assertNull(h.host.showLogin(leftLogin)) }
        old.failStop = true
        assertEquals(BackResult.PLATFORM_CARD, h.host.back(id))
        assertEquals(1, h.prepareCalls)
        assertTrue(old.destroyed)
        assertTrue(h.host.cleanupFailed)
        assertNull(h.host.showLogin(leftLogin))
    }

    @Test fun synchronousConnectionChangeDuringStopDoesNotLoadOldWatchHandle() {
        val h = Harness()
        val id = h.authorize()
        val old = h.surfaces.last()
        old.onStop = { h.host.connected(false); h.host.connected(true) }
        assertFalse(h.host.redirected(id, leftEpisode))
        assertTrue(old.destroyed)
        assertEquals(listOf(leftShow), old.loadCalls)
        assertNotNull(h.host.showLogin(leftLogin))
        assertFalse(h.surfaces.last().destroyed)
    }

    @Test fun synchronousForegroundChangeDuringHistoryStopDoesNotReloadOldHandle() {
        val h = Harness()
        val id = h.authorize()
        val old = h.surfaces.last()
        assertTrue(h.host.redirected(id, leftEpisode))
        old.onStop = { h.host.foreground(false); h.host.foreground(true) }
        assertEquals(BackResult.PLATFORM_CARD, h.host.back(id))
        assertTrue(old.destroyed)
        assertEquals(listOf(leftShow, leftEpisode), old.loadCalls)
    }

    @Test fun fullscreenExitThatRevokesAuthorizationDoesNotLoadOldHandle() {
        val h = Harness()
        val id = h.authorize()
        val old = h.surfaces.last()
        assertTrue(h.host.enterFullscreen(id))
        old.onExitFullscreen = { h.host.invalidate(left) }
        assertFalse(h.host.redirected(id, leftEpisode))
        assertTrue(old.destroyed)
        assertEquals(listOf(leftShow), old.loadCalls)
    }

    @Test fun replacementDoesNotContinueAfterSynchronousLifecycleChangeDuringRelease() {
        val h = Harness()
        val previous = h.host.showLogin(leftLogin)!!
        val old = h.surfaces.single()
        old.onDestroy = { h.host.foreground(false); h.host.foreground(true) }
        assertNull(h.host.showLogin(leftLogin))
        assertEquals(1, h.prepareCalls)
        assertFalse(h.host.remote(previous, RemoteKey.CONFIRM))
        assertNotNull(h.host.showLogin(leftLogin))
    }

    @Test fun invalidatedPreparationReleasesItsOwnHandleWithoutAnEarlyReplacement() {
        val h = Harness()
        h.beforePrepare = {
            h.host.connected(false); h.host.connected(true)
            assertNull(h.host.showLogin(leftLogin))
        }
        assertNull(h.host.showLogin(leftLogin))
        val old = h.surfaces.single()
        assertTrue(old.destroyed)
        assertTrue(old.loadCalls.isEmpty())
        assertNotNull(h.host.showLogin(leftLogin))
        assertFalse(h.surfaces.last().destroyed)
    }

    @Test fun revocationDuringConfirmedLoginCleanupNeverReportsSuccess() {
        val h = Harness()
        val id = h.host.showLogin(leftLogin)!!
        val old = h.surfaces.single()
        h.officialSession = true
        old.onStop = { h.host.invalidate(left) }
        assertFalse(h.host.confirmOfficialLogin(id))
        assertTrue(old.destroyed)
        assertNull(h.host.openWatch(WatchEntry.HOME, leftShow))
    }

    @Test fun lifecycleDrivenReleaseWithoutAnOuterRouteCannotAttachEarly() {
        val h = Harness()
        h.authorize()
        val old = h.surfaces.last()
        val prepares = h.prepareCalls
        old.onDestroy = {
            h.host.foreground(true)
            assertNull(h.host.showLogin(leftLogin))
            assertFalse(old.destroyed)
        }
        h.host.foreground(false)
        assertTrue(old.destroyed)
        assertEquals(prepares, h.prepareCalls)
        assertNotNull(h.host.showLogin(leftLogin))
    }

    private class FakeSurface(private val events: MutableList<String>) : IsolatedViewer {
        val loads = mutableListOf<URI>()
        val loadCalls = mutableListOf<URI>()
        val keys = mutableListOf<RemoteKey>()
        var overlay = false
        var failStop = false
        var destroyed = false
        var onStop: (() -> Unit)? = null
        var onDestroy: (() -> Unit)? = null
        var onExitFullscreen: (() -> Unit)? = null
        override fun loadExact(page: URI) { loadCalls += page; check(!destroyed); loads += page }
        override fun sendKey(key: RemoteKey) { check(!destroyed); keys += key }
        override fun dismissOverlay() = overlay.also { overlay = false }
        override fun enterFullscreen() { check(!destroyed); events += "fullscreen" }
        override fun exitFullscreenAndStopMedia() { check(!destroyed); events += "exit-and-stop"; onExitFullscreen?.invoke() }
        override fun stopMedia() { events += "stop"; val callback = onStop; onStop = null; callback?.invoke(); check(!failStop) }
        override fun detachAndDestroy() { events += "destroy"; onDestroy?.invoke(); destroyed = true }
    }

    private class Harness(verifiedIsolation: Boolean = true) {
        var officialSession = false
        var allowOfficialPage = true
        var deniedPage: URI? = null
        val events = mutableListOf<String>()
        val surfaces = mutableListOf<FakeSurface>()
        var prepareCalls = 0
        var beforePrepare: (() -> Unit)? = null
        val host = ready(GuardedViewer(left,
            pages = ViewerPages { p, kind, uri -> when (kind) {
                PageKind.LOGIN_ONLY -> if (p == left) uri == leftLogin || uri == loginRefresh else uri == rightLogin
                PageKind.WATCH -> if (p == left) uri == leftShow || uri == leftEpisode else uri == rightShow
            } },
            factory = IsolatedViewerFactory { _, _, _ ->
                prepareCalls++
                val callback = beforePrepare; beforePrepare = null; callback?.invoke()
                check(surfaces.all { it.destroyed }) { "at most one live surface" }
                if (verifiedIsolation) FakeSurface(events).also { surfaces += it } else null
            },
            evidence = object : OfficialWatchEvidence {
                override fun hasCurrentOfficialQrSession(attempt: ScanAttempt) = officialSession
                override fun isAllowedShortDramaPage(attempt: ScanAttempt, exactTarget: URI) =
                    allowOfficialPage && deniedPage != exactTarget &&
                        if (attempt.platform == left) exactTarget == leftShow || exactTarget == leftEpisode
                        else exactTarget == rightShow
            }
        ))
        fun authorize(): SurfaceId {
            val login = host.showLogin(leftLogin)!!
            officialSession = true
            check(host.confirmOfficialLogin(login))
            return host.openWatch(WatchEntry.HOME, leftShow)!!
        }
    }

    private companion object {
        val left = PlatformId.HONGGUO
        val right = PlatformId.DOUYIN
        val leftLogin = URI("https://left.invalid/scan")
        val loginRefresh = URI("https://left.invalid/scan/refresh")
        val rightLogin = URI("https://right.invalid/scan")
        val leftShow = URI("https://left.invalid/drama")
        val leftEpisode = URI("https://left.invalid/drama/episode")
        val rightShow = URI("https://right.invalid/drama")
        fun ready(host: GuardedViewer): GuardedViewer = host.apply { foreground(true); connected(true) }
    }
}
