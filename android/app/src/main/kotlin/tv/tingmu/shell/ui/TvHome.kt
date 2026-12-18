package tv.tingmu.shell.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import tv.tingmu.shell.PlatformId

internal val Night = Color(0xFF04191E)
internal val Ink = Color(0xFFF5FAF9)
internal val Muted = Color(0xFFBED0D1)
internal val Mint = Color(0xFF63F5CE)
internal val DarkInk = Color(0xFF03221C)
private val QuietButton = Color(0xFF283C42)

internal class Units(private val step: Dp) {
    fun d(n: Int) = step * n
}

@Composable
internal fun Stage(content: @Composable BoxScope.(Units) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
        val u = Units(TvGuide.scale(maxWidth.value, maxHeight.value).dp)
        Box(Modifier.size(u.d(TvGuide.WIDTH), u.d(TvGuide.HEIGHT))) { content(u) }
    }
}

@Composable
internal fun Label(text: String, size: Dp, color: Color = Ink, modifier: Modifier = Modifier,
                   bold: Boolean = false, lines: Int = 1) {
    Text(text, modifier = modifier, color = color,
        fontSize = with(LocalDensity.current) { size.toSp() },
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = lines)
}

/** Exactly three focus targets. The card action is text, never a second target. */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun TvHome(
    selected: PlatformId, title: String, subtitle: String, brand: String, clock: String,
    copy: (PlatformId) -> TileCopy, adNotice: (PlatformId) -> AdNotice,
    onFocusPlatform: (PlatformId) -> Unit, onPlatform: (PlatformId) -> Unit, onSettings: () -> Unit
) {
    val left = remember { FocusRequester() }
    val right = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    Stage { u ->
        val last = if (selected == PlatformId.HONGGUO) Spot.Left else Spot.Right
        fun requester(spot: Spot?): FocusRequester = when (spot) {
            Spot.Left -> left; Spot.Right -> right; Spot.Settings -> settings; null -> FocusRequester.Cancel
        }
        fun focus(spot: Spot) = Modifier.focusRequester(requester(spot)).focusProperties {
            this.left = requester(target(spot, Direction.Left, last))
            this.right = requester(target(spot, Direction.Right, last))
            this.up = requester(target(spot, Direction.Up, last))
            this.down = requester(target(spot, Direction.Down, last))
        }
        val ref = requester(last)
        Row(Modifier.offset(u.d(TvGuide.SIDE), u.d(TvGuide.TOP)), verticalAlignment = Alignment.CenterVertically) {
            Label("◢◣", u.d(40), Mint)
            Spacer(Modifier.width(u.d(15)))
            Label(brand, u.d(38), bold = true)
        }
        Row(Modifier.align(Alignment.TopEnd).padding(end = u.d(TvGuide.SIDE), top = u.d(TvGuide.TOP)),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u.d(26))) {
            Choice("设置", u, focus(Spot.Settings), onSettings)
            Label(clock, u.d(34), Muted)
        }
        Column(Modifier.offset(u.d(TvGuide.SIDE), u.d(TvGuide.TITLE_Y))) {
            Label(title, u.d(68), bold = true)
            Label(subtitle, u.d(34), Muted)
        }
        Row(Modifier.offset(u.d(TvGuide.SIDE), u.d(TvGuide.CARD_Y)),
            horizontalArrangement = Arrangement.spacedBy(u.d(TvGuide.GAP))) {
            for (platform in PlatformId.entries) {
                val isLeft = platform == PlatformId.HONGGUO
                val modifier = Modifier.size(u.d(TvGuide.CARD_WIDTH), u.d(TvGuide.CARD_HEIGHT))
                    .then(focus(if (isLeft) Spot.Left else Spot.Right))
                Tile(platform, copy(platform), u, modifier, { onFocusPlatform(platform) }, { onPlatform(platform) })
            }
        }
        Row(Modifier.offset(u.d(TvGuide.SIDE), u.d(TvGuide.FOOTER_Y)), verticalAlignment = Alignment.CenterVertically) {
            Shield(u); Spacer(Modifier.width(u.d(14)))
            Label("当前：${selected.label} · ${adNotice(selected).label}", u.d(30), Muted)
        }
        LaunchedEffect(Unit) { ref.requestFocus() }
    }
}

@Composable
internal fun Choice(label: String, u: Units, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fill by animateColorAsState(if (focused) Mint else QuietButton,
        tween(TvGuide.TRANSITION_MS), label = "button")
    val frame by animateColorAsState(if (focused) Night else QuietButton,
        tween(TvGuide.TRANSITION_MS), label = "frame")
    val ring by animateColorAsState(if (focused) Mint else Color.Transparent,
        tween(TvGuide.TRANSITION_MS), label = "choice ring")
    val shape = RoundedCornerShape(u.d(TvGuide.CHOICE_RADIUS))
    val innerShape = RoundedCornerShape(u.d(TvGuide.CHOICE_RADIUS - TvGuide.CHOICE_INSET))
    Box(modifier.onFocusChanged { focused = it.isFocused }
        .clip(shape).background(frame).border(u.d(TvGuide.RING), ring, shape)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(u.d(TvGuide.CHOICE_INSET))) {
        // Narrow dark separation keeps a mint outline visible around a mint action.
        Box(Modifier.background(fill, innerShape).padding(
            horizontal = u.d(28 - TvGuide.CHOICE_INSET),
            vertical = u.d(11 - TvGuide.CHOICE_INSET))) {
            Label(label, u.d(34), if (focused) DarkInk else Ink, bold = true)
        }
    }
}

@Composable
private fun Tile(platform: PlatformId, copy: TileCopy, u: Units, modifier: Modifier,
                 onFocus: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val ring by animateColorAsState(if (focused) Mint else Color.Transparent,
        tween(TvGuide.TRANSITION_MS), label = "ring")
    val fill by animateColorAsState(if (focused) Mint else QuietButton,
        tween(TvGuide.TRANSITION_MS), label = "action")
    val shape = RoundedCornerShape(u.d(TvGuide.RADIUS))
    Box(modifier.onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
        .clip(shape).border(u.d(TvGuide.RING), ring, shape)
        .clickable(role = Role.Button, onClick = onClick)) {
        Motif(platform)
        Column(Modifier.align(Alignment.BottomStart).padding(start = u.d(44), bottom = u.d(42))) {
            Label(copy.status, u.d(27), Muted)
            Label(platform.label, u.d(48), bold = true)
            Label("网页版", u.d(30), Muted)
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(end = u.d(38), bottom = u.d(42))
            .background(fill, RoundedCornerShape(u.d(20))).padding(horizontal = u.d(27), vertical = u.d(14))) {
            Label(copy.action, u.d(34), if (focused) DarkInk else Ink, bold = true)
        }
    }
}

// Original geometric scenery, without downloaded artwork, graphics containing labels, or logos.
@Composable
private fun Motif(platform: PlatformId) {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        val warm = platform == PlatformId.HONGGUO
        drawRect(Brush.linearGradient(if (warm) listOf(Color(0xFF954C38), Color(0xFF452C34))
            else listOf(Color(0xFF377583), Color(0xFF25324F))))
        if (warm) {
            drawCircle(Color(0xFFD99762), w * .10f, Offset(w * .73f, h * .26f))
            // Tiled eaves on a stepped silhouette.
            for (i in 0..2) {
                val y = h * (.32f + i * .12f); val span = w * (.09f + i * .045f); val x = w * .64f
                drawRect(Color(0xFF553135), Offset(x - span * .58f, y), Size(span * 1.16f, h * .16f))
                val roof = Path().apply { moveTo(x - span, y + h * .08f); lineTo(x, y - h * .10f)
                    lineTo(x + span, y + h * .08f); close() }
                drawPath(roof, Color(0xFF3A3036))
            }
        } else {
            val heights = listOf(.37f, .55f, .29f, .68f, .48f, .63f, .40f)
            for ((i, v) in heights.withIndex()) {
                val x = w * (.19f + i * .115f); val y = h * (1f - v)
                drawRect(Color(0xFF234353), Offset(x, y), Size(w * .09f, h * v))
                drawLine(Color(0xFF78ACAC), Offset(x + w * .014f, y), Offset(x + w * .014f, h * .78f), w * .004f)
            }
        }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF30B1A20))))
    }
}

@Composable
private fun Shield(u: Units) {
    Canvas(Modifier.size(u.d(36))) {
        val w = size.width; val h = size.height
        drawPath(Path().apply { moveTo(w*.5f, 0f); lineTo(w*.90f,h*.15f); lineTo(w*.84f,h*.64f)
            lineTo(w*.5f,h); lineTo(w*.16f,h*.64f); lineTo(w*.1f,h*.15f); close() }, Muted)
    }
}
