package tv.tingmu.shell.online.playback

import android.content.res.AssetFileDescriptor
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceHolder
import androidx.compose.runtime.*
import java.net.URI
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.online.auth.HongguoSessionId
import tv.tingmu.shell.online.auth.HongguoSessionOwner
import tv.tingmu.shell.online.ui.episodes.*
import tv.tingmu.shell.online.ui.player.*
import tv.tingmu.shell.viewer.SurfaceId
import tv.tingmu.shell.watch.WatchEntry

/** The official provider supplies an immutable catalog snapshot for this exact session. Page is
 * the public episode entitlement target, never a stream locator. No intents, files or WebView
 * messages implement this port. Only provider-licensed, MediaPlayer-compatible assets belong here. */
internal interface HongguoCatalogPort {
    // Page/downsample provider thumbnails before returning. This snapshot may use at most 24 MiB for art.
    fun catalog(session: HongguoSessionId): List<HongguoWork>
    // Synchronous handoff of an already available descriptor; no UI-thread networking.
    fun asset(session: HongguoSessionId, work: String, episode: String): AssetFileDescriptor?
}
internal data class HongguoEpisode(val id: String, val number: EpisodeNumber, val officialPage: URI)
internal class HongguoWork(
    val id: String, title: String, episodes: List<HongguoEpisode>,
    synopsis: String? = null, reportedTotal: Int? = null, val poster: HongguoPoster? = null,
) {
    val episodes = episodes.toList()
    val index = requireNotNull(VerifiedEpisodeIndex.fromVerifiedMetadata(PlatformId.HONGGUO, title, this.episodes.map { it.number },
        synopsis?.takeIf { text -> text.length <= 2_000 && text.none(Char::isISOControl) }, reportedTotal))
    val title: String get() = index.title
    init {
        require(validHongguoContentId(id) && this.episodes.isNotEmpty() && this.episodes.all { validHongguoContentId(it.id) })
        require(this.episodes.map { it.id }.distinct().size == this.episodes.size)
        require(this.episodes.map { it.officialPage }.distinct().size == this.episodes.size)
    }
}

internal class PlaybackIssue(val message: String)

/** Main thread. One physical decoder per generation. The natural-end signal is delivered only
 * by MediaPlayer, never by displayed position, a timer, network error or a manual command. */
internal class NativeHongguoPlayback(
    private val session: HongguoSessionId, private val auth: HongguoSessionOwner,
    private val port: HongguoCatalogPort, val work: HongguoWork,
    private val bookmarks: HongguoBookmarkStore,
) : PlaybackOverlayOwner {
    private val run = HongguoSeriesRun(work.id, work.episodes.map { it.id })
    private val ui = Handler(Looper.getMainLooper())
    private val startup = PlaybackStartupDeadline(30_000L, SystemClock::uptimeMillis,
        { task, delay -> ui.postDelayed(task, delay) }, { task -> ui.removeCallbacks(task) })
    private var holder: SurfaceHolder? = null
    private var player: MediaPlayer? = null
    private var token: EpisodeRun? = null
    private var item: PlaybackItem? = null
    private var startedFrame = false
    private var disposed = false
    private var pendingResume = 0L
    var videoAspect by mutableStateOf<Float?>(null); private set
    var selected by mutableStateOf<HongguoEpisode?>(null); private set
    var publication by mutableStateOf<PlaybackPublication?>(null); private set
    var issue by mutableStateOf<PlaybackIssue?>(null); private set
    val error: String? get() = issue?.message
    var showDrawer by mutableStateOf(false)
    var showControls by mutableStateOf(true)
    var autoplay by mutableStateOf(true)

    fun select(episode: HongguoEpisode, resume: Boolean = false) {
        if (disposed || auth.current !== session || work.episodes.none { it === episode }) return
        stopItem()
        selected = episode
        issue = null; showDrawer = false; showControls = true
        pendingResume = if (resume) run.resume(bookmarks.get(work.id))?.takeIf { it.episodeId == episode.id }?.positionMs ?: 0L else 0L
        val next = run.begin(episode.id) ?: return
        token = next
        item = PlaybackItem(SurfaceId(), PlatformId.HONGGUO)
        publish(PlaybackPhase.BUFFERING)
        // Begin before the surface attaches: a missing surface must not buffer forever either.
        val armed = startup.start(next) {
            val message = if (auth.current === session) "30 秒内没有出现画面。可重试本集或返回。"
                else "当前集的观看资格未能确认。请返回。"
            fail(next, message)
        }
        if (!armed) fail(next, "无法安全开始播放。可重试本集或返回。")
        else attachIfReady()
    }

    /** A D-pad action, never automatic. Ignore stale error overlays, and re-admit the same item
     * through the current session's exact entitlement before attaching a new decoder. */
    fun retry(shown: PlaybackIssue) {
        if (disposed || issue !== shown || token != null || auth.current !== session) return
        selected?.let { select(it, resume = true) }
    }

    fun attach(value: SurfaceHolder) { if (!disposed) { holder = value; attachIfReady() } }
    fun detach(value: SurfaceHolder) {
        if (holder !== value) return
        holder = null; stopItem()
        if (!disposed) showIssue("播放画面已关闭。可重试本集或返回。")
    }
    fun close() { disposed = true; holder = null; stopItem(); run.close() }
    fun accessLost() { stopItem(); if (!disposed) showIssue("当前集的观看资格未能确认。请返回或重试。") }
    private fun showIssue(message: String) { showDrawer = false; issue = PlaybackIssue(message) }
    private fun stopItem() {
        val old = player
        player = null; token = null; item = null; publication = null; startedFrame = false; videoAspect = null
        run.invalidateItem(); startup.cancel(); ui.removeCallbacks(sample)
        old?.release()
    }
    private fun owns(t: EpisodeRun, p: MediaPlayer) = !disposed && player === p && token === t && run.isCurrent(t) && auth.current === session
    private fun fail(t: EpisodeRun, message: String = "该集未能继续播放。可重试或返回选集。") {
        if (disposed || token !== t || !run.isCurrent(t)) return
        // Invalidate generation and delayed work before synchronously releasing the player.
        stopItem(); showIssue(message)
    }
    private fun checked(t: EpisodeRun, action: () -> Unit): Boolean {
        if (disposed || token !== t || !run.isCurrent(t)) return false
        val e = selected ?: return false
        var acted = false
        val ok = try { auth.openAuthorized(session, WatchEntry.EPISODE, e.officialPage) {
            if (!disposed && token === t && auth.current === session) { action(); acted = true }
        } } catch (_: Exception) { false }
        if (!ok || !acted) { fail(t); return false }
        return !disposed && token === t && auth.current === session
    }
    private fun attachIfReady() {
        val h = holder?.takeIf { it.surface.isValid } ?: return
        val e = selected ?: return; val t = token ?: return
        if (player != null || !startup.stillStarting(t)) return
        checked(t) {
            val asset = port.asset(session, work.id, e.id) ?: error("no licensed asset")
            asset.use { fd ->
                if (disposed || token !== t || auth.current !== session || !startup.stillStarting(t)) return@use
                val p = MediaPlayer(); player = p
                p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                p.setDisplay(h)
                // The AssetFileDescriptor overload is API 24+. Use the bounded descriptor on
                // every supported version, preserving the provider's authorized asset range.
                val length = fd.length
                require(fd.startOffset >= 0 && length > 0)
                p.setOnErrorListener { _, _, _ -> fail(t); true }
                p.setDataSource(fd.fileDescriptor, fd.startOffset, length)
                p.setOnVideoSizeChangedListener { _, w, hgt ->
                    if (owns(t,p) && w > 0 && hgt > 0) videoAspect = w.toFloat() / hgt
                }
                p.setOnPreparedListener {
                    if (owns(t,p)) checked(t) prepared@ {
                        if (!startup.stillStarting(t)) return@prepared
                        if (pendingResume > 0 && p.duration > 0 && pendingResume < p.duration) {
                            val position = pendingResume; pendingResume = 0
                            p.setOnSeekCompleteListener {
                                if (owns(t,p)) checked(t) resumeStart@ {
                                    if (!startup.stillStarting(t)) return@resumeStart
                                    p.setOnSeekCompleteListener(null)
                                    p.start()
                                }
                            }
                            p.seekTo(position.toInt())
                        } else p.start()
                    }
                }
                p.setOnInfoListener { _, info, _ ->
                    if (info == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && owns(t,p) && !startedFrame) checked(t) rendered@ {
                        if (!startup.firstFrame(t)) return@rendered
                        startedFrame = run.firstFrame(t)
                        if (startedFrame) { publish(PlaybackPhase.PLAYING); ui.removeCallbacks(sample); ui.post(sample) }
                    }
                    false
                }
                p.setOnCompletionListener {
                    if (owns(t,p) && checked(t) { /* renew episode entitlement */ }) {
                        if (!startedFrame) {
                            fail(t, "还没有出现画面，播放已结束。可重试本集或返回。")
                            return@setOnCompletionListener
                        }
                        val n = run.naturalEnd(t, autoplay); ui.removeCallbacks(sample)
                        publish(PlaybackPhase.ENDED)
                        work.episodes.firstOrNull { it.id == n }?.let { select(it) }
                    }
                }
                if (startup.stillStarting(t) && owns(t,p)) p.prepareAsync()
            }
        }
    }
    private val sample = object : Runnable {
        override fun run() {
            val t = token ?: return; val p = player ?: return
            if (!owns(t,p) || !startedFrame) return
            if (checked(t) {
                val pos = p.currentPosition.toLong(); val dur = p.duration.toLong().takeIf { it > 0 }
                if (pos >= 0 && (dur == null || pos <= dur)) {
                    if (p.isPlaying) run.progress(t,pos,dur)?.let(bookmarks::put)
                    publish(if (p.isPlaying) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED, PlaybackTiming(pos,dur))
                }
            } && owns(t,p)) ui.postDelayed(this, 750L)
        }
    }
    private fun publish(phase: PlaybackPhase, timing: PlaybackTiming? = null) {
        val current = selected ?: return
        publication = item?.let { PlaybackPublication(it, phase, work.title, current.number, timing,
            canPause = phase == PlaybackPhase.PLAYING, canResume = phase == PlaybackPhase.PAUSED,
            canSelectEpisode = true, autoplay = autoplay, verifiedNextEpisode = work.episodes.getOrNull(work.episodes.indexOf(current)+1)?.number) }
    }
    override fun currentPublication() = publication?.takeIf { auth.current === session && !disposed }
    override fun request(publication: PlaybackPublication, command: PlaybackControl) {
        val live = currentPublication() ?: return
        if (live.item !== publication.item || !live.supports(command)) return
        val t = token ?: return
        when (command) {
            PlaybackControl.SelectEpisode -> showDrawer = true
            is PlaybackControl.Next -> work.episodes.firstOrNull { it.number == command.episode }?.let { select(it) }
            PlaybackControl.Pause, PlaybackControl.Resume -> checked(t) {
                val p = player ?: return@checked
                if (command == PlaybackControl.Pause) p.pause() else p.start()
                publish(if (p.isPlaying) PlaybackPhase.PLAYING else PlaybackPhase.PAUSED)
            }
            is PlaybackControl.SetAutoplay -> { autoplay = command.enabled; publish(live.phase, live.timing) }
            is PlaybackControl.Speed -> Unit
        }
    }
}
