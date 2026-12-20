package tv.tingmu.shell.online.ui.player

import java.util.Collections
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.ui.episodes.EpisodeNumber
import tv.tingmu.shell.viewer.SurfaceId

/** A fresh identity for the exact admitted item on this surface. Changing episodes must change
 * this identity even when the viewer reuses its surface. Not a permit, credential, or saved ID. */
internal class PlaybackItem(val surface: SurfaceId, val platform: PlatformId)

internal enum class PlaybackPhase { PLAYING, PAUSED, BUFFERING, ENDED }

/** A sample from the real player, never advanced locally. Unknown duration gives no progress bar. */
internal class PlaybackTiming(val positionMs: Long, val durationMs: Long? = null) {
    init {
        require(positionMs >= 0 && (durationMs == null || durationMs > 0 && positionMs <= durationMs))
    }

    val fraction: Float? get() = durationMs?.let { (positionMs.toDouble() / it).toFloat() }
    val text: String get() = durationMs?.let { "${formatPlaybackTime(positionMs)} / ${formatPlaybackTime(it)}" }
        ?: formatPlaybackTime(positionMs)
}

private fun formatPlaybackTime(millis: Long): String {
    fun part(value: Long) = value.toString().padStart(2, '0')
    val seconds = millis / 1_000
    val minutes = seconds / 60
    return if (minutes < 60) "${part(minutes)}:${part(seconds % 60)}"
    else "${minutes / 60}:${part(minutes % 60)}:${part(seconds % 60)}"
}

internal sealed interface PlaybackControl {
    data object Pause : PlaybackControl
    data object Resume : PlaybackControl
    data class SetAutoplay(val enabled: Boolean) : PlaybackControl
    data object SelectEpisode : PlaybackControl
    data class Next(val episode: EpisodeNumber) : PlaybackControl
    data class Speed(val percentage: Int) : PlaybackControl
}

/**
 * Presentation only. The trusted native WatchGate owner can publish these facts only for its
 * current admitted item. Never derive a publication from page load, cookies, markup or a timer.
 * The UI has no means to create a viewer or check the official session itself.
 */
internal class PlaybackPublication(
    val item: PlaybackItem,
    val phase: PlaybackPhase,
    title: String? = null,
    val episode: EpisodeNumber? = null,
    val timing: PlaybackTiming? = null,
    private val canPause: Boolean = false,
    private val canResume: Boolean = false,
    private val canSelectEpisode: Boolean = false,
    verifiedNextEpisode: EpisodeNumber? = null,
    val currentSpeedPercentage: Int? = null,
    supportedSpeedPercentages: Collection<Int> = emptyList(),
    val autoplay: Boolean? = null,
) {
    init {
        require(currentSpeedPercentage == null || currentSpeedPercentage in 25..400)
        require(supportedSpeedPercentages.all { it in 25..400 })
    }

    val title = title?.trim()?.takeIf { it.isNotBlank() && it.length <= 200 && it.none(Char::isISOControl) }
    private val rates = Collections.unmodifiableList(supportedSpeedPercentages.distinct().sorted())
    // Never guess n + 1. The adapter must publish the exact next target with current availability.
    val next: PlaybackControl.Next? = verifiedNextEpisode?.takeIf { episode != null && it.value > episode.value }
        ?.let { PlaybackControl.Next(it) }

    val speedLabel get() = currentSpeedPercentage?.let {
        val fraction = (it % 100).toString().padStart(2, '0').trimEnd('0')
        val display = if (fraction.isEmpty()) "${it / 100}" else "${it / 100}.$fraction"
        "$display 倍速"
    }

    fun playPause(): PlaybackControl? = when (phase) {
        PlaybackPhase.PLAYING -> PlaybackControl.Pause.takeIf { canPause }
        PlaybackPhase.PAUSED -> PlaybackControl.Resume.takeIf { canResume }
        PlaybackPhase.BUFFERING, PlaybackPhase.ENDED -> null
    }

    fun selectEpisode(): PlaybackControl? = PlaybackControl.SelectEpisode.takeIf { canSelectEpisode }
    fun nextSpeed(): PlaybackControl.Speed? {
        val current = currentSpeedPercentage ?: return null
        val index = rates.indexOf(current)
        return if (rates.size < 2 || index < 0) null else PlaybackControl.Speed(rates[(index + 1) % rates.size])
    }

    fun supports(control: PlaybackControl): Boolean = when (control) {
        PlaybackControl.Pause, PlaybackControl.Resume -> playPause() == control
        PlaybackControl.SelectEpisode -> selectEpisode() == control
        is PlaybackControl.Next -> next == control
        is PlaybackControl.SetAutoplay -> autoplay != null && control.enabled != autoplay
        is PlaybackControl.Speed -> nextSpeed() == control
    }
}

/** Native main-thread owner only. Return null as soon as the current WatchGate authority is
 * gone. Recheck it with the exact item on [request] too, before touching the actual player. */
internal interface PlaybackOverlayOwner {
    fun currentPublication(): PlaybackPublication?
    fun request(publication: PlaybackPublication, command: PlaybackControl)
}

/** Avoid dispatching clicks from an earlier item, capability, or phase. Frequent new clock
 * samples for the exact same item are harmless; pass the latest publication, not the old one.
 *
 * Returns true only when the owner callback returns normally, not when playback accepted or
 * completed the command. False can also mean the callback threw after starting work. Never
 * retry here or infer player state from the return value; use the next verified publication. */
internal fun submitPlaybackControl(
    owner: PlaybackOverlayOwner?,
    item: PlaybackItem,
    command: PlaybackControl,
): Boolean {
    if (owner == null) return false
    val live = try { owner.currentPublication() } catch (_: Exception) { return false }
    if (live == null || live.item !== item || !live.supports(command)) return false
    return try {
        owner.request(live, command)
        true
    } catch (_: Exception) {
        false
    }
}
