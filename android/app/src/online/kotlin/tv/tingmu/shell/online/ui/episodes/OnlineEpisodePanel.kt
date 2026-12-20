package tv.tingmu.shell.online.ui.episodes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import tv.tingmu.shell.PlatformId

enum class EpisodePanelPlacement { DETAIL, DRAWER }

private val Ink = Color(0xFFF7F7FC)
private val Muted = Color(0xFFBFC0CA)
private val Divider = Color(0xFF33343C)

private class Units(val scale: Float) {
    fun d(value: Int): Dp = (value * scale).dp
}

private sealed interface PanelFocus {
    data object Primary : PanelFocus
    data object Close : PanelFocus
    data class Group(val index: Int) : PanelFocus
    data class Episode(val number: EpisodeNumber) : PanelFocus
}

/**
 * TV detail/picker design only. Make [index] null until verified metadata exists. A null
 * [onEpisodeChosen] renders a read-only list. Explicit confirmation returns the exact
 * index instance from which the number was presented, never a URL or an authorization.
 * A click only dispatches for the still-current render and actually focused episode.
 * The owner must revalidate the index identity, authorization and episode availability.
 * The dialog leaves the caller's original focus tree in its own window on dismiss.
 */
@Composable
fun OnlineEpisodePanel(
    index: VerifiedEpisodeIndex? = null,
    placement: EpisodePanelPlacement = EpisodePanelPlacement.DETAIL,
    highlightedEpisode: EpisodeNumber? = null,
    onEpisodeChosen: ((VerifiedEpisodeIndex, EpisodeNumber) -> Unit)? = null,
    onDismiss: () -> Unit,
    showPrimaryAction: Boolean = false,
    detailPoster: (@Composable () -> Unit)? = null,
) {
    val drawer = placement == EpisodePanelPlacement.DRAWER
    val dispatch = remember { EpisodeDispatchGuard() }
    val latestDismiss by rememberUpdatedState(onDismiss)
    val dismiss: () -> Unit = {
        dispatch.clear()
        latestDismiss()
    }
    DisposableEffect(dispatch) { onDispose { dispatch.clear() } }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(if (drawer) Color(0x30000000) else Color(0x65020308)),
            contentAlignment = if (drawer) Alignment.CenterEnd else Alignment.Center,
        ) {
            val u = Units(minOf(maxWidth.value / 1280, maxHeight.value / 720))
            Column(
                Modifier.size(u.d(if (drawer) 486 else 870), u.d(if (drawer) 720 else 592))
                    .clip(RoundedCornerShape(u.d(if (drawer) 0 else 15)))
                    .background(if (drawer) Color(0xFF17181D) else Color(0xFF1B1C22))
                    .border(u.d(1), Color(0xFF404149), RoundedCornerShape(u.d(if (drawer) 0 else 15)))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = u.d(28), vertical = u.d(24)),
            ) {
                EpisodeBody(index, drawer, u, highlightedEpisode, onEpisodeChosen, dismiss, dispatch, showPrimaryAction, detailPoster)
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun EpisodeBody(
    index: VerifiedEpisodeIndex?,
    drawer: Boolean,
    u: Units,
    highlighted: EpisodeNumber?,
    onEpisodeChosen: ((VerifiedEpisodeIndex, EpisodeNumber) -> Unit)?,
    onDismiss: () -> Unit,
    dispatch: EpisodeDispatchGuard,
    showPrimaryAction: Boolean,
    detailPoster: (@Composable () -> Unit)?,
) {
    val groups = index?.groups.orEmpty()
    val chooseEnabled = index != null && onEpisodeChosen != null
    val start = index?.groupIndex(highlighted) ?: 0
    val canPrimary = !drawer && showPrimaryAction && chooseEnabled && groups.isNotEmpty()
    val initial = when {
        canPrimary -> PanelFocus.Primary
        groups.isEmpty() -> PanelFocus.Close
        chooseEnabled -> PanelFocus.Episode(highlighted?.takeIf { it in groups[start].numbers }
            ?: groups[start].numbers.first())
        else -> PanelFocus.Group(start)
    }
    var activeGroup by remember(index, highlighted) { mutableIntStateOf(start) }
    var requested by remember(index, highlighted, chooseEnabled) { mutableStateOf<PanelFocus?>(initial) }
    val renderedGroup = activeGroup
    val render = remember(index, renderedGroup, chooseEnabled) {
        EpisodeGroupRender(index, renderedGroup, chooseEnabled)
    }
    val latestChoose by rememberUpdatedState(onEpisodeChosen)
    val current = groups.getOrNull(renderedGroup)?.numbers.orEmpty()
    SideEffect { dispatch.publish(render) }
    val close = remember { FocusRequester() }
    val primary = remember { FocusRequester() }
    val chips = remember(groups) { groups.map { FocusRequester() } }
    val grid = remember(render, current) { current.associateWith { FocusRequester() } }
    val keyboard = LocalInputModeManager.current
    val window = LocalWindowInfo.current
    val focusedWindow = window.isWindowFocused
    var laidOut by remember { mutableStateOf(false) }

    LaunchedEffect(focusedWindow, laidOut, render, requested) {
        val target = requested ?: return@LaunchedEffect
        if (!focusedWindow || !laidOut) return@LaunchedEffect
        keyboard.requestInputMode(InputMode.Keyboard)
        // After a group change, wait for the new number nodes to be placed.
        withFrameNanos { }
        val requester = when (target) {
            PanelFocus.Close -> close
            PanelFocus.Primary -> if (canPrimary) primary else close
            is PanelFocus.Group -> chips.getOrNull(target.index) ?: close
            is PanelFocus.Episode -> if (chooseEnabled) grid[target.number] ?: close else close
        }
        requester.requestFocus()
        requested = null
    }

    val accent = if (index?.platform == PlatformId.DOUYIN) Color(0xFF47E0DC) else Color(0xFFFF637F)
    Row(
        Modifier.fillMaxWidth().onGloballyPositioned {
            if (it.size.width != 0) laidOut = true
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(u.d(14)),
    ) {
        val title = when {
            index == null -> "选集"
            drawer -> "选集 · ${index.title}"
            else -> index.title
        }
        EpisodeText(title, u.d(22), Modifier.weight(1f), bold = true)
        PanelButton("×", u, Modifier.size(u.d(43), u.d(38))
            .neighbors(close, down = if (canPrimary) primary else chips.getOrNull(renderedGroup))
            .testTag("episode-close").semantics { contentDescription = "关闭选集" },
            Color(0xFF252630), onClick = onDismiss)
    }
    Line(u, 12)
    if (!drawer && index != null) {
        EpisodeText("选集", u.d(16), bold = true)
        Box(Modifier.padding(top = u.d(7)).width(u.d(40)).height(u.d(2)).background(accent))
        val total = index.reportedTotal
        if (canPrimary) {
            val selectedNumber = highlighted?.takeIf { it in current } ?: current.firstOrNull()
            Row(Modifier.fillMaxWidth().padding(top = u.d(16)),
                horizontalArrangement = Arrangement.spacedBy(u.d(22)), verticalAlignment = Alignment.CenterVertically) {
                detailPoster?.let { poster ->
                    Box(Modifier.size(u.d(120), u.d(180)).clip(RoundedCornerShape(u.d(8)))) { poster() }
                }
                Column(verticalArrangement = Arrangement.spacedBy(u.d(11))) {
                    total?.let { EpisodeText("共 $it 集", u.d(21), color = Ink, bold = true) }
                    index.synopsis?.let { EpisodeText(it, u.d(16), color = Muted, lines = 2) }
                    if (selectedNumber != null) {
                        PanelButton(
                            "▶  ${if (highlighted == selectedNumber) "续看" else "播放"}第 ${selectedNumber.value} 集",
                            u, Modifier.width(u.d(150)).height(u.d(44))
                                .neighbors(primary, toUp = close, down = chips.getOrNull(renderedGroup))
                                .onFocusChanged { dispatch.focus(render, selectedNumber, it.isFocused) }
                                .testTag("episode-primary"),
                            fill = accent, ink = Color(0xFF190D14),
                        ) {
                            if (window.isWindowFocused && dispatch.accepts(render, selectedNumber)) {
                                latestChoose?.invoke(index, selectedNumber)
                            }
                        }
                    }
                }
            }
        } else {
            if (total != null) EpisodeText("共 $total 集", u.d(18), Modifier.padding(top = u.d(18)), color = Muted)
            index.synopsis?.let {
                EpisodeText(it, u.d(16), Modifier.padding(top = u.d(12)), color = Muted, lines = 3)
            }
        }
    }
    if (groups.isEmpty()) {
        EpisodeText("暂无经验证的选集数据", u.d(17), Modifier.padding(top = u.d(30)), color = Muted)
        return
    }

    val first = if (chooseEnabled) grid[current.firstOrNull()] else null
    Row(Modifier.fillMaxWidth().padding(top = u.d(18)).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(u.d(10))) {
        groups.forEachIndexed { i, group ->
            val isActive = i == renderedGroup
            PanelButton(group.label, u,
                Modifier.size(u.d(77), u.d(34)).neighbors(
                    chips[i], chips.getOrNull(i - 1), chips.getOrNull(i + 1), if (canPrimary) primary else close, first
                ).testTag("episode-group-${group.first}"),
                fill = if (isActive) accent else Color(0xFF252630),
                ink = if (isActive) Color(0xFF190D14) else Ink,
                pill = true, onClick = {
                    if (i != renderedGroup && dispatch.leave(render)) activeGroup = i
                },
            )
        }
    }
    val columns = if (drawer) 5 else 10
    val cellWidth = if (drawer) 78 else 72
    val cellHeight = if (drawer) 52 else 46
    // New index with the same displayed numbers still needs new nodes and a fresh
    // focus event; the previous render's settled focus must not carry over.
    key(render) {
        Column(Modifier.padding(top = u.d(16)), verticalArrangement = Arrangement.spacedBy(u.d(10))) {
            current.chunked(columns).forEachIndexed { row, items ->
                Row(horizontalArrangement = Arrangement.spacedBy(u.d(10))) {
                    items.forEachIndexed { col, number ->
                        val i = row * columns + col
                        val down = (i + columns).takeIf { (row + 1) * columns < current.size }
                            ?.coerceAtMost(current.lastIndex)
                        val previous = grid[current.getOrNull(i - 1)] // sequential across row wraps
                        val marked = highlighted == number
                        PanelButton(
                            number.value.toString(), u,
                            Modifier.size(u.d(cellWidth), u.d(cellHeight))
                                .neighbors(
                                    grid.getValue(number), previous, grid[current.getOrNull(i + 1)],
                                    grid[current.getOrNull(i - columns)] ?: chips[renderedGroup], grid[current.getOrNull(down ?: -1)],
                                ).testTag("episode-number-${number.value}")
                                .semantics { contentDescription = "第 ${number.value} 集" }
                                .onFocusChanged { dispatch.focus(render, number, it.isFocused) }
                                .onPreviewKeyEvent { key ->
                                    if (!chooseEnabled || key.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    // Before the new group's nodes are placed, a held key may still be
                                    // dispatched to the old one. Consume, but do not skip another group.
                                    if (groups.getOrNull(activeGroup)?.numbers?.getOrNull(i) != number) {
                                        return@onPreviewKeyEvent key.key == Key.DirectionLeft || key.key == Key.DirectionRight
                                    }
                                    val forward = when (key.key) {
                                        Key.DirectionLeft -> false
                                        Key.DirectionRight -> true
                                        else -> return@onPreviewKeyEvent false
                                    }
                                    val next = groups.edgeNeighbor(renderedGroup, i, forward)
                                        ?: return@onPreviewKeyEvent false
                                    if (dispatch.accepts(render, number) && dispatch.leave(render)) {
                                        activeGroup = renderedGroup + if (forward) 1 else -1
                                        requested = PanelFocus.Episode(next)
                                    }
                                    true
                                },
                            fill = if (marked) accent else Color(0xFF2B2D37),
                            ink = if (marked) Color(0xFF190D14) else Ink,
                            enabled = chooseEnabled, onClick = {
                                val verified = render.index
                                if (verified != null && window.isWindowFocused && dispatch.accepts(render, number)) {
                                    latestChoose?.invoke(verified, number)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.neighbors(
    self: FocusRequester,
    toLeft: FocusRequester? = null,
    toRight: FocusRequester? = null,
    toUp: FocusRequester? = null,
    down: FocusRequester? = null,
) = focusRequester(self).focusProperties {
    left = toLeft ?: FocusRequester.Cancel
    right = toRight ?: FocusRequester.Cancel
    up = toUp ?: FocusRequester.Cancel
    this.down = down ?: FocusRequester.Cancel
}

@Composable
private fun Line(u: Units, margin: Int) {
    Spacer(Modifier.height(u.d(margin)))
    Box(Modifier.fillMaxWidth().height(u.d(1)).background(Divider))
    Spacer(Modifier.height(u.d(margin)))
}

@Composable
private fun PanelButton(
    title: String,
    u: Units,
    modifier: Modifier,
    fill: Color,
    ink: Color = Ink,
    pill: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(u.d(if (pill) 18 else 8))
    var focused by remember { mutableStateOf(false) }
    Box(modifier.onFocusChanged { focused = it.isFocused }.clip(shape).background(fill)
        .border(u.d(2), if (focused) Ink else Color.Transparent, shape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        EpisodeText(title, u.d(16), color = if (enabled) ink else ink.copy(alpha = .57f))
    }
}

@Composable
private fun EpisodeText(
    text: String, size: Dp, modifier: Modifier = Modifier,
    color: Color = Ink, lines: Int = 1, bold: Boolean = false,
) = Text(text, modifier, color, fontSize = with(LocalDensity.current) { size.toSp() },
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = lines,
    overflow = TextOverflow.Ellipsis)
