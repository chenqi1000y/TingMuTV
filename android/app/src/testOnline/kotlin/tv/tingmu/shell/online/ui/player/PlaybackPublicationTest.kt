package tv.tingmu.shell.online.ui.player

import org.junit.Assert.*
import org.junit.Test
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.ui.episodes.EpisodeNumber
import tv.tingmu.shell.viewer.SurfaceId

class PlaybackPublicationTest {
    private val surface = SurfaceId()
    private val item = PlaybackItem(surface, PlatformId.HONGGUO)

    private class Owner(var live: PlaybackPublication?) : PlaybackOverlayOwner {
        val requests = mutableListOf<Pair<PlaybackPublication, PlaybackControl>>()
        override fun currentPublication() = live
        override fun request(publication: PlaybackPublication, command: PlaybackControl) {
            requests += publication to command
        }
    }

    @Test fun optionalTimingOnlyUsesReportedSamples() {
        assertNull(PlaybackPublication(item, PlaybackPhase.BUFFERING).timing)
        val live = PlaybackTiming(6_000)
        assertEquals("00:06", live.text)
        assertNull(live.fraction)
        val completed = PlaybackTiming(3_661_000, 3_661_000)
        assertEquals("1:01:01 / 1:01:01", completed.text)
        assertEquals(1f, requireNotNull(completed.fraction), 0f)
        assertThrows(IllegalArgumentException::class.java) { PlaybackTiming(100, 99) }
        assertThrows(IllegalArgumentException::class.java) { PlaybackTiming(0, 0) }
    }

    @Test fun missingOrUnsupportedCapabilitiesDoNotEnableActions() {
        val empty = PlaybackPublication(item, PlaybackPhase.PLAYING)
        assertNull(empty.title)
        assertNull(empty.episode)
        assertNull(empty.playPause())
        assertNull(empty.next)
        assertNull(empty.selectEpisode())
        assertNull(empty.speedLabel)
        assertNull(empty.nextSpeed())
        assertNull(PlaybackPublication(item, PlaybackPhase.PLAYING, canResume = true).playPause())
        assertNull(PlaybackPublication(item, PlaybackPhase.PAUSED, canPause = true).playPause())
        assertNull(PlaybackPublication(item, PlaybackPhase.BUFFERING, canPause = true, canResume = true).playPause())
    }

    @Test fun onlyActualNextEpisodeAndAdvertisedSpeedAreSent() {
        val speeds = mutableListOf(150, 100, 125)
        val live = PlaybackPublication(
            item, PlaybackPhase.PAUSED, episode = EpisodeNumber(2), canResume = true,
            verifiedNextEpisode = EpisodeNumber(5), currentSpeedPercentage = 125,
            supportedSpeedPercentages = speeds,
        )
        speeds.clear()
        assertEquals(PlaybackControl.Resume, live.playPause())
        assertEquals(PlaybackControl.Next(EpisodeNumber(5)), live.next)
        assertFalse(live.supports(PlaybackControl.Next(EpisodeNumber(3))))
        assertEquals("1.25 倍速", live.speedLabel)
        assertEquals(PlaybackControl.Speed(150), live.nextSpeed())
        assertFalse(live.supports(PlaybackControl.Speed(100)))
        assertNull(PlaybackPublication(item, PlaybackPhase.PLAYING, verifiedNextEpisode = EpisodeNumber(1)).next)
        assertNull(PlaybackPublication(item, PlaybackPhase.PLAYING, currentSpeedPercentage = 100,
            supportedSpeedPercentages = listOf(125, 150)).nextSpeed())
    }

    @Test fun replacedItemOnSameSurfaceOrRevocationCannotAcceptStaleClick() {
        val nextItem = PlaybackItem(surface, PlatformId.HONGGUO)
        val owner = Owner(PlaybackPublication(nextItem, PlaybackPhase.PLAYING, canPause = true))
        assertFalse(submitPlaybackControl(owner, item, PlaybackControl.Pause))
        owner.live = null
        assertFalse(submitPlaybackControl(owner, item, PlaybackControl.Pause))
        assertFalse(submitPlaybackControl(null, item, PlaybackControl.Pause))
        assertTrue(owner.requests.isEmpty())
    }

    @Test fun phaseOrCapabilityLossFailsClosedButFreshSampleRemainsActionable() {
        val current = PlaybackPublication(item, PlaybackPhase.PLAYING, timing = PlaybackTiming(620), canPause = true)
        val owner = Owner(current)
        assertTrue(submitPlaybackControl(owner, item, PlaybackControl.Pause))
        assertSame(current, owner.requests.single().first)
        owner.live = PlaybackPublication(item, PlaybackPhase.PAUSED, canResume = true)
        assertFalse(submitPlaybackControl(owner, item, PlaybackControl.Pause))
        owner.live = PlaybackPublication(item, PlaybackPhase.PLAYING, episode = EpisodeNumber(1))
        assertFalse(submitPlaybackControl(owner, item, PlaybackControl.Next(EpisodeNumber(2))))
        assertEquals(1, owner.requests.size)
    }

    @Test fun failingOwnerLookupDoesNotDispatch() {
        val owner = object : PlaybackOverlayOwner {
            override fun currentPublication(): PlaybackPublication? = error("test failure")
            override fun request(publication: PlaybackPublication, command: PlaybackControl) {
                fail("dispatch after authority lookup failure")
            }
        }
        assertFalse(submitPlaybackControl(owner, item, PlaybackControl.Pause))
    }
    @Test fun throwingRequestIsNotRetriedEvenIfItAlreadyStarted() {
        val publication = PlaybackPublication(item, PlaybackPhase.PLAYING, canPause = true)
        val started = mutableListOf<PlaybackControl>()
        var authorityChecks = 0
        val owner = object : PlaybackOverlayOwner {
            override fun currentPublication(): PlaybackPublication {
                authorityChecks++
                return publication
            }

            override fun request(publication: PlaybackPublication, command: PlaybackControl) {
                started += command
                error("fixture failed after starting the request")
            }
        }

        assertFalse(submitPlaybackControl(owner, item, PlaybackControl.Pause))
        assertEquals(listOf(PlaybackControl.Pause), started)
        assertEquals(1, authorityChecks)
        assertEquals(PlaybackPhase.PLAYING, publication.phase)
    }

}
