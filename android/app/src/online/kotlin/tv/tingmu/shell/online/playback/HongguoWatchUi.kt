package tv.tingmu.shell.online.playback

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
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
import tv.tingmu.shell.ui.*

@Composable
internal fun HongguoLibrary(works: List<HongguoWork>, focusedId: String?, choose: (HongguoWork) -> Unit, back: () -> Unit) {
    Stage { u ->
        val ref = remember { FocusRequester() }
        val target = works.indexOfFirst { it.id == focusedId }.coerceAtLeast(0)
        val grid = rememberLazyGridState(initialFirstVisibleItemIndex = target)
        Column(Modifier.fillMaxSize().padding(u.d(48)), verticalArrangement = Arrangement.spacedBy(u.d(22))) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u.d(28))) {
                Label("红果短剧 · 剧库", u.d(48), bold = true)
                Choice("返回", u, if (works.isEmpty()) Modifier.focusRequester(ref) else Modifier, back)
            }
            if (works.isEmpty()) Label("当前账号没有可浏览的作品。", u.d(30), Muted)
            LazyVerticalGrid(GridCells.Fixed(7), state = grid, horizontalArrangement = Arrangement.spacedBy(u.d(12)), verticalArrangement = Arrangement.spacedBy(u.d(18))) {
                itemsIndexed(works, key = { _, w -> w.id }) { i, w ->
                    Choice(w.title, u, if (i == target) Modifier.focusRequester(ref) else Modifier) { choose(w) }
                    if (i == target) LaunchedEffect(w.id) { ref.requestFocus() }
                }
            }
        }
        if (works.isEmpty()) LaunchedEffect(Unit) { ref.requestFocus() }
    }
}

@Composable
internal fun HongguoPlayerScreen(playback: NativeHongguoPlayback, back: () -> Unit) {
    val problem = playback.error
    val ep = playback.selected
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        // Keep the Surface mounted while showing native controls, errors or the episode drawer.
        AndroidView(factory = { context -> SurfaceView(context).apply {
            setSecure(true)
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(h: SurfaceHolder) = playback.attach(h)
                override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) = Unit
                override fun surfaceDestroyed(h: SurfaceHolder) = playback.detach(h)
            })
        } }, modifier = playback.videoAspect?.let { Modifier.aspectRatio(it) } ?: Modifier.fillMaxSize())
        if (problem != null) TvNoticePanel("红果播放", problem, "重试本集", { ep?.let { playback.select(it, true) } }, back)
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
