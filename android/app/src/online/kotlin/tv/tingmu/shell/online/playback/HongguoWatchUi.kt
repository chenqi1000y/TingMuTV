package tv.tingmu.shell.online.playback

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.viewinterop.AndroidView
import tv.tingmu.shell.online.ui.episodes.*
import tv.tingmu.shell.online.ui.player.OnlinePlaybackOverlay
import tv.tingmu.shell.ui.TvNoticePanel

@Composable
internal fun HongguoPlayerScreen(playback: NativeHongguoPlayback, back: () -> Unit) {
    val problem = playback.issue
    val ep = playback.selected
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        // Keep the Surface mounted while showing native controls, errors or the episode drawer.
        AndroidView(factory = { context -> SurfaceView(context).apply {
            setSecure(true)
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) = playback.attach(h)
                override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) = playback.attach(h)
                override fun surfaceDestroyed(h: SurfaceHolder) = playback.detach(h)
            })
        } }, modifier = playback.videoAspect?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize())
        if (problem != null) key(problem) {
            TvNoticePanel("红果播放", problem.message, "重试本集", { playback.retry(problem) }, back)
        }
        else if (playback.showDrawer) OnlineEpisodePanel(playback.work.index, EpisodePanelPlacement.DRAWER, ep?.number,
            { index, n -> if (index === playback.work.index) playback.work.episodes.firstOrNull { it.number == n }?.let { playback.select(it) } },
            { playback.showDrawer = false; playback.showControls = true })
        else if (playback.showControls) {
            OnlinePlaybackOverlay(playback.publication, playback) { playback.showControls = false }
        } else {
            val ref = remember { FocusRequester() }
            Box(Modifier.fillMaxSize().focusRequester(ref).onKeyEvent { k ->
                if (k.type == KeyEventType.KeyUp && (k.key == Key.DirectionCenter || k.key == Key.Enter)) { playback.showControls = true; true } else false
            }.focusable())
            LaunchedEffect(playback) { ref.requestFocus() }
        }
    }
}
