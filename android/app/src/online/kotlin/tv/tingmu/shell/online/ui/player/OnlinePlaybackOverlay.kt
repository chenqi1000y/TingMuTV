package tv.tingmu.shell.online.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import tv.tingmu.shell.PlatformId

private class Units(val scale: Float) { fun d(px: Int) = (px * scale).dp }
private enum class Slot { CLOSE, TRANSPORT, NEXT, EPISODES, SPEED, AUTOPLAY }
private data class ButtonSpec(val slot: Slot, val text: String, val command: PlaybackControl?)
private class Mount { var active = false }
private val Ink = Color(0xFFFAFAFD)
private val Panel = Color(0xEE202127)

/**
 * Full-screen overlay only; does not draw a video, open a site, stop the actual media, or
 * own Back navigation. Mount over an admitted player while visible, and unmount immediately
 * on revocation. The dismiss callback must remove this overlay; the caller owns subtitle
 * clearance, app Back navigation, and restoration of the original player focus.
 * No authorized publication or no native owner, no UI. No in-app caller registers this yet.
 */
@Composable
@OptIn(ExperimentalComposeUiApi::class)
internal fun OnlinePlaybackOverlay(
    publication: PlaybackPublication? = null,
    owner: PlaybackOverlayOwner? = null,
    onDismiss: () -> Unit,
) {
    if (publication == null || owner == null) return
    val item = publication.item
    val mount = remember(item, owner) { Mount() }
    DisposableEffect(mount) {
        mount.active = true
        onDispose { mount.active = false }
    }
    val dismiss by rememberUpdatedState(onDismiss)
    val latestOwner by rememberUpdatedState(owner)
    val window = LocalWindowInfo.current
    val isWindowFocused = window.isWindowFocused
    val input = LocalInputModeManager.current
    val refs = remember { Slot.entries.associateWith { FocusRequester() } }
    var activeSlot by remember { mutableStateOf<Slot?>(null) }
    var positioned by remember { mutableStateOf(false) }
    var initialized by remember(item, owner) { mutableStateOf(false) }

    val primaryLabel = when (publication.phase) {
        PlaybackPhase.PLAYING -> "暂停"
        PlaybackPhase.PAUSED -> "继续播放"
        PlaybackPhase.BUFFERING -> "正在缓冲"
        PlaybackPhase.ENDED -> "播放结束"
    }
    val buttons = buildList {
        add(ButtonSpec(Slot.TRANSPORT, primaryLabel, publication.playPause()))
        add(ButtonSpec(Slot.NEXT, "下一集", publication.next))
        add(ButtonSpec(Slot.EPISODES, "选集", publication.selectEpisode()))
        publication.autoplay?.let { add(ButtonSpec(Slot.AUTOPLAY, if (it) "连播：开" else "连播：关", PlaybackControl.SetAutoplay(!it))) }
        publication.speedLabel?.let { add(ButtonSpec(Slot.SPEED, it, publication.nextSpeed())) }
    }
    val enabled = buttons.filter { it.command != null }.map(ButtonSpec::slot)
    val initial = enabled.firstOrNull() ?: Slot.CLOSE
    LaunchedEffect(item, isWindowFocused, positioned, enabled) {
        if (isWindowFocused && positioned && (!initialized || activeSlot != Slot.CLOSE && activeSlot !in enabled)) {
            input.requestInputMode(InputMode.Keyboard)
            refs.getValue(initial).requestFocus()
            initialized = true
        }
    }
    fun focus(slot: Slot): Modifier {
        val i = enabled.indexOf(slot)
        val current = refs.getValue(slot)
        fun adjacent(target: Slot?) = target?.let(refs::getValue) ?: FocusRequester.Cancel
        return Modifier.focusRequester(current).focusProperties {
            left = adjacent(enabled.getOrNull(i - 1))
            right = adjacent(enabled.getOrNull(i + 1).takeIf { i >= 0 })
            up = adjacent(Slot.CLOSE.takeUnless { slot == it })
            down = adjacent(enabled.firstOrNull().takeIf { slot == Slot.CLOSE })
        }.onFocusChanged {
            if (it.isFocused) activeSlot = slot
            else if (activeSlot == slot) activeSlot = null
        }
    }
    val accent = if (item.platform == PlatformId.HONGGUO) Color(0xFFFF637F) else Color(0xFF47E0DC)

    BoxWithConstraints(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(0f to Color(0xAA000000), .23f to Color.Transparent,
                .55f to Color.Transparent, 1f to Color(0xEE000000))
        ),
        contentAlignment = Alignment.Center,
    ) {
        val u = Units(minOf(maxWidth.value / 1280, maxHeight.value / 720))
        Box(Modifier.size(u.d(1280), u.d(720)).onGloballyPositioned {
            if (it.size.width > 0) positioned = true
        }) {
            val description = listOfNotNull(publication.title, publication.episode?.let { "第 ${it.value} 集" })
                .joinToString("  ")
            OsdButton(
                label = if (description.isBlank()) "‹  返回" else "‹  $description",
                u = u, enabled = true, focused = activeSlot == Slot.CLOSE, accent = accent,
                modifier = Modifier.padding(start = u.d(51), top = u.d(38))
                    .widthIn(max = u.d(700)).then(focus(Slot.CLOSE))
                    .testTag("player-close").semantics { contentDescription = "关闭播放控制" },
                onClick = {
                    if (mount.active && window.isWindowFocused) {
                        mount.active = false
                        dismiss()
                    }
                },
            )
            OsdText(item.platform.label, u.d(17),
                Modifier.align(Alignment.TopEnd).padding(top = u.d(50), end = u.d(51)))

            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(start = u.d(51), end = u.d(51), bottom = u.d(38)),
                verticalArrangement = Arrangement.spacedBy(u.d(22)),
            ) {
                publication.timing?.let { timing ->
                    OsdText(timing.text, u.d(19), Modifier.testTag("player-time"))
                    timing.fraction?.let { fraction -> Progress(fraction, accent, u) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(u.d(11))) {
                    buttons.forEach { button ->
                        val command = button.command
                        OsdButton(button.text, u, command != null, activeSlot == button.slot, accent,
                            Modifier.then(focus(button.slot)).testTag("player-${button.slot.name.lowercase()}")) {
                            if (command != null && mount.active && owner === latestOwner &&
                                activeSlot == button.slot && window.isWindowFocused
                            ) submitPlaybackControl(owner, item, command)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Progress(fraction: Float, accent: Color, u: Units) {
    Canvas(Modifier.fillMaxWidth().height(u.d(16)).testTag("player-progress").semantics {
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
    }) {
        val left = Offset(0f, center.y)
        val progress = Offset(size.width * fraction, center.y)
        val width = u.d(6).toPx()
        drawLine(Color(0x70FFFFFF), left, Offset(size.width, center.y), width, cap = StrokeCap.Round)
        if (fraction > 0) drawLine(accent, left, progress, width, cap = StrokeCap.Round)
        drawCircle(Ink, u.d(7).toPx(), progress)
    }
}

@Composable
private fun OsdButton(
    label: String, u: Units, enabled: Boolean, focused: Boolean, accent: Color,
    modifier: Modifier, onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(u.d(12))
    val highlighted = focused && enabled
    Box(modifier.height(u.d(46)).clip(shape).background(if (highlighted) accent else Panel)
        .border(u.d(2), if (highlighted) Ink else Color.Transparent, shape)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = u.d(18)), contentAlignment = Alignment.Center) {
        OsdText(label, u.d(19), color = when {
            highlighted -> Color(0xFF17121A)
            !enabled -> Color(0xFFB8B8C1)
            else -> Ink
        }, bold = highlighted)
    }
}

@Composable
private fun OsdText(
    text: String, size: Dp, modifier: Modifier = Modifier, color: Color = Ink, bold: Boolean = false,
) = Text(text, modifier, color, fontSize = with(LocalDensity.current) { size.toSp() },
    fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
    maxLines = 1, overflow = TextOverflow.Ellipsis)
