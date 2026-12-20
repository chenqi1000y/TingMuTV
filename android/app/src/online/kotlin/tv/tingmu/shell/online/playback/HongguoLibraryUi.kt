package tv.tingmu.shell.online.playback

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import tv.tingmu.shell.online.ui.HomeArt
import tv.tingmu.shell.ui.Label
import tv.tingmu.shell.ui.Stage
import kotlinx.coroutines.flow.first
import tv.tingmu.shell.ui.Units

private val Page = Color(0xFF111217)
private val Rail = Color(0xFF17181D)
private val Secondary = Color(0xFFBFC0CA)
private val Warm = Color(0xFFFF6380)
private val WarmQuiet = Color(0xFF422730)
private val Border = Color(0xFF353540)
private val Focus = Color(0xFFFAFAFF)

internal enum class RailContent { CATALOG, CONTINUE }

internal sealed interface LibraryFocus {
    data object Hero : LibraryFocus
    data class Work(val id: String) : LibraryFocus
}

/** Born only for one verified session, outside composition. No saved instance state, disk
 * keys, or account identifiers. A new session always receives clean section/scroll/focus. */
internal class HongguoBrowseState {
    private class Shelf {
        val grid = LazyGridState()
        var focus: LibraryFocus = LibraryFocus.Hero
    }
    private val shelves = RailContent.entries.associateWith { Shelf() }
    var section by mutableStateOf(RailContent.CATALOG)
        private set

    fun open(value: RailContent) { section = value }
    fun grid(value: RailContent) = shelves.getValue(value).grid
    fun focus(value: RailContent) = shelves.getValue(value).focus
    fun focused(value: RailContent, focus: LibraryFocus) {
        if (section == value) shelves.getValue(value).focus = focus
    }
}

/** Presentation of the admitted catalog only. The hero's branded art is not a work's poster.
 * Net, authorization, and media operations remain with the native owner. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun HongguoLibrary(
    works: List<HongguoWork>,
    browse: HongguoBrowseState,
    resumedIds: Set<String>,
    active: Boolean,
    choose: (HongguoWork) -> Unit,
    back: () -> Unit,
) {
    Stage { u ->
        val section = browse.section
        val rendered = remember(section, works, resumedIds) {
            if (section == RailContent.CATALOG) works else works.filter { it.id in resumedIds }
        }
        val hero = rendered.firstOrNull()
        val grid = browse.grid(section)
        val sidebar = remember { FocusRequester() }
        val resume = remember { FocusRequester() }
        val backRef = remember { FocusRequester() }
        val primary = remember(section) { FocusRequester() }
        val cardRefs = remember(browse, section) { mutableStateMapOf<String, FocusRequester>() }
        val window = LocalWindowInfo.current
        fun contentFocus(): FocusRequester {
            val target = (browse.focus(section) as? LibraryFocus.Work)?.id
            return when {
                target != null && grid.layoutInfo.visibleItemsInfo.any { it.key == target } ->
                    cardRefs[target] ?: FocusRequester.Default
                grid.layoutInfo.visibleItemsInfo.any { it.key == "catalog:banner" } -> primary
                else -> FocusRequester.Default
            }
        }

        LaunchedEffect(active, window.isWindowFocused, section, rendered) {
            if (!active || !window.isWindowFocused) return@LaunchedEffect
            if (hero == null) {
                withFrameNanos {}
                sidebar.requestFocus()
                return@LaunchedEffect
            }
            val anchor = (browse.focus(section) as? LibraryFocus.Work)?.id
            val target = rendered.indexOfFirst { it.id == anchor }
            val desired = if (target >= 0) rendered[target].id else "catalog:banner"
            // Await the new layout rather than taking the persisted state's previous measurement.
            withFrameNanos {}
            snapshotFlow { grid.layoutInfo.totalItemsCount > 0 && grid.layoutInfo.viewportSize.height > 0 }.first { it }
            if (grid.layoutInfo.visibleItemsInfo.none { it.key == desired }) {
                // The banner (item 0) and shelf heading (item 1) span seven columns.
                grid.scrollToItem(if (target >= 0) target + 2 else 0)
            }
            val requester = snapshotFlow {
                if (grid.layoutInfo.visibleItemsInfo.none { it.key == desired }) null
                else if (target >= 0) cardRefs[desired] else primary
            }.first { it != null }
            withFrameNanos {}
            if (window.isWindowFocused) requester?.requestFocus()
        }

        Row(Modifier.fillMaxSize().background(Page)) {
            Column(Modifier.fillMaxHeight().width(u.d(240)).background(Rail).padding(u.d(18))) {
                Label("厅幕 TV · 红果", u.d(29), modifier = Modifier.padding(u.d(12)), bold = true)
                Spacer(Modifier.height(u.d(28)))
                val toBody = Modifier.focusProperties { right = contentFocus() }
                LibraryButton("▤   剧库", u, Modifier.fillMaxWidth().focusRequester(sidebar).then(toBody).testTag("hongguo-rail-catalog"),
                    selected = section == RailContent.CATALOG, active = active) { browse.open(RailContent.CATALOG) }
                if (resumedIds.isNotEmpty()) {
                    Spacer(Modifier.height(u.d(10)))
                    LibraryButton("▶   继续观看", u, Modifier.fillMaxWidth().focusRequester(resume).then(toBody).testTag("hongguo-rail-continue"),
                        selected = section == RailContent.CONTINUE, active = active) { browse.open(RailContent.CONTINUE) }
                }
                Spacer(Modifier.weight(1f))
                LibraryButton("‹   返回首页", u, Modifier.fillMaxWidth().focusRequester(backRef).then(toBody),
                    selected = false, active = active, invoke = back)
            }
            Column(Modifier.fillMaxHeight().weight(1f).padding(horizontal = u.d(42))) {
                Row(Modifier.fillMaxWidth().height(u.d(100)), verticalAlignment = Alignment.CenterVertically) {
                    Label("红果短剧  /  ${if (section == RailContent.CATALOG) "剧库" else "继续观看"}", u.d(24), bold = true)
                    Spacer(Modifier.weight(1f))
                    Label("官方授权", u.d(21), Secondary)
                }
                if (hero == null) {
                    Label("当前没有可显示的作品", u.d(35), Secondary, Modifier.padding(top = u.d(60)))
                } else {
                    LazyVerticalGrid(GridCells.Fixed(7), Modifier.fillMaxSize(), state = grid,
                        contentPadding = PaddingValues(bottom = u.d(32)),
                        horizontalArrangement = Arrangement.spacedBy(u.d(22)), verticalArrangement = Arrangement.spacedBy(u.d(16))) {
                        item(key = "catalog:banner", span = { GridItemSpan(maxLineSpan) }) {
                            CatalogBanner(hero, u, active, Modifier.focusRequester(primary).focusProperties {
                                left = if (section == RailContent.CATALOG) sidebar else resume
                            }.onFocusChanged {
                                if (it.isFocused && active) browse.focused(section, LibraryFocus.Hero)
                            }) { choose(hero) }
                        }
                        item(key = "catalog:heading", span = { GridItemSpan(maxLineSpan) }) {
                            Label(if (section == RailContent.CATALOG) "剧库作品" else "本次会话观看记录", u.d(34),
                                modifier = Modifier.padding(top = u.d(16), bottom = u.d(6)), bold = true)
                        }
                        itemsIndexed(rendered, key = { _, work -> work.id }) { i, w ->
                            val card = remember(w.id, section) { FocusRequester() }
                            DisposableEffect(card, cardRefs) {
                                cardRefs[w.id] = card
                                onDispose { if (cardRefs[w.id] === card) cardRefs.remove(w.id) }
                            }
                            CatalogTile(w, u, active, Modifier.focusRequester(card).focusProperties {
                                if (i % 7 == 0) left = if (section == RailContent.CATALOG) sidebar else resume
                            }.onFocusChanged {
                                if (it.isFocused && active) browse.focused(section, LibraryFocus.Work(w.id))
                            }) { choose(w) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogBanner(work: HongguoWork, u: Units, active: Boolean, modifier: Modifier, choose: () -> Unit) {
    val shape = RoundedCornerShape(u.d(22))
    Box(Modifier.fillMaxWidth().height(u.d(410)).clip(shape).background(Color(0xFF140B10)).border(u.d(1), Border, shape)) {
        HomeArt(warm = true, Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.69f))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to Color(0xFF0B0B0E), .32f to Color(0xF50B0B0E), .65f to Color(0x50110B0F), 1f to Color(0x160B0B0E))))
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.57f).padding(horizontal = u.d(48), vertical = u.d(30)),
            verticalArrangement = Arrangement.spacedBy(u.d(16))) {
            Label("红果剧库", u.d(25), Warm, bold = true)
            Label(work.title, u.d(56), bold = true)
            work.index.reportedTotal?.let { Label("共 $it 集", u.d(23), Secondary) }
            work.index.synopsis?.let { Label(it, u.d(23), Secondary, lines = 2) }
            LibraryButton("详情与选集", u, modifier.widthIn(min = u.d(190)).testTag("hongguo-hero-detail"),
                selected = true, active = active, invoke = choose, bright = true)
        }
    }
}

@Composable
private fun CatalogTile(work: HongguoWork, u: Units, active: Boolean, modifier: Modifier, choose: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(u.d(13))
    Column(modifier.onFocusChanged { focused = it.isFocused }.testTag("hongguo-title-${work.id}")
        .clickable(enabled = active, role = Role.Button, onClick = choose),
        verticalArrangement = Arrangement.spacedBy(u.d(9))) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape).background(Brush.verticalGradient(
            listOf(Color(0xFF282029), Color(0xFF25171C), Color(0xFF19161D)))).border(u.d(if (focused) 4 else 1),
            if (focused) Focus else Border, shape)) {
            ProviderPoster(work.poster, Modifier.fillMaxSize())
            if (work.poster == null) Label(work.title, u.d(25), modifier = Modifier.align(Alignment.Center).padding(u.d(16)), bold = true, lines = 3)
            work.index.reportedTotal?.let {
                Label("共 $it 集", u.d(18), modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(u.d(9)).background(Color(0xBB100D13), RoundedCornerShape(u.d(4))).padding(u.d(4)))
            }
        }
        Label(work.title, u.d(23), if (focused) Warm else Focus, bold = true, lines = 1)
    }
}

@Composable
private fun LibraryButton(
    title: String, u: Units, modifier: Modifier, selected: Boolean, active: Boolean,
    bright: Boolean = false, invoke: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(u.d(11))
    val fill = if (bright) Warm else if (selected) WarmQuiet else Color(0xFF23242B)
    Box(modifier.height(u.d(64)).onFocusChanged { focused = it.isFocused }
        .clip(shape).background(fill).border(u.d(if (focused) 4 else 1), if (focused) Focus else Color.Transparent, shape)
        .semantics { if (selected && !bright) this.selected = true }
        .clickable(enabled = active, role = Role.Button, onClick = invoke).padding(horizontal = u.d(14)),
        contentAlignment = if (bright) Alignment.Center else Alignment.CenterStart,
    ) {
        Label(title, u.d(25), if (bright) Color(0xFF190B13) else if (selected) Warm else Focus, bold = selected)
    }
}

@Composable
internal fun ProviderPoster(poster: HongguoPoster?, modifier: Modifier) {
    if (poster != null && !poster.image.isRecycled) {
        val art = remember(poster) { poster.image.asImageBitmap() }
        Image(art, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
    }
}
