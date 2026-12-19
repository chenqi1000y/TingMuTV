package tv.tingmu.shell.online.ui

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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import tv.tingmu.shell.online.OnlinePhase
import tv.tingmu.shell.PlatformId

private val Mint = Color(0xFF6FFAD6)
private val Ink = Color(0xFFF6FBFA)
private val Muted = Color(0xFFB2C7CA)
private val Night = Color(0xFF041419)
private val Panel = Color(0xFF283138)
private val Line = Color(0xFF45545B)

private class Units(val multiplier: Float) {
    fun d(px: Int): Dp = (px * multiplier).dp
}

private enum class Spot { Hongguo, Douyin, Settings }
private fun PlatformId.spot() = if (this == PlatformId.HONGGUO) Spot.Hongguo else Spot.Douyin

/**
 * Native layout matching the supplied 1280 × 720 TV homepage reference. Focus is independent
 * of the last selected platform. No creative asset, account, or network state leaves this UI.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun OnlineHome(
    selected: PlatformId,
    clock: String,
    onFocusPlatform: (PlatformId) -> Unit,
    onPlatform: (PlatformId) -> Unit,
    onSettings: () -> Unit,
    phase: OnlinePhase = OnlinePhase.current,
) {
    val displaySelection = phase.restored(selected.id)
    val single = phase.cards.size == 1
    val left = remember { FocusRequester() }
    val right = remember { FocusRequester() }
    val settings = remember { FocusRequester() }
    val initial = remember(phase) { displaySelection.spot() }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val input = LocalInputModeManager.current
    var laidOut by remember { mutableStateOf(false) }
    var initialized by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<Spot?>(null) }
    fun ref(spot: Spot): FocusRequester = when (spot) {
        Spot.Hongguo -> left
        Spot.Douyin -> right
        Spot.Settings -> settings
    }

    LaunchedEffect(windowFocused, laidOut) {
        if (windowFocused && laidOut && (!initialized || active == null)) {
            // Android can otherwise spend the first D-pad press only leaving touch mode.
            input.requestInputMode(InputMode.Keyboard)
            ref(if (initialized) displaySelection.spot() else initial).requestFocus()
            initialized = true
        }
    }

    fun target(spot: Spot, onFocused: () -> Unit = {}) = Modifier
        .focusRequester(ref(spot))
        .focusProperties {
            this.left = if (spot == Spot.Douyin) ref(Spot.Hongguo) else FocusRequester.Cancel
            this.right = if (spot == Spot.Hongguo && !single) ref(Spot.Douyin) else FocusRequester.Cancel
            up = if (spot != Spot.Settings) ref(Spot.Settings) else FocusRequester.Cancel
            down = if (spot == Spot.Settings) ref(displaySelection.spot()) else FocusRequester.Cancel
        }
        .onFocusChanged {
            if (it.isFocused) {
                if (active != spot) {
                    active = spot
                    if (initialized) onFocused()
                }
            } else if (active == spot) {
                active = null
            }
        }

    BoxWithConstraints(Modifier.fillMaxSize().background(Night), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val cool = (active ?: displaySelection.spot()) == Spot.Douyin ||
                active == Spot.Settings && displaySelection == PlatformId.DOUYIN
            drawRect(Brush.linearGradient(listOf(
                if (cool) Color(0xFF05151D) else Color(0xFF061E22), Color(0xFF031216)
            )))
            drawRect(Brush.radialGradient(
                listOf(if (cool) Color(0xFF213B57) else Color(0xFF12343A), Color.Transparent),
                center = Offset(size.width * (if (cool) .76f else .2f), size.height * .3f),
                radius = size.width * (if (cool) .59f else .52f),
            ))
        }
        val g = HomeCardGeometry
        val u = Units(minOf(maxWidth.value / g.SCREEN_WIDTH, maxHeight.value / g.SCREEN_HEIGHT))
        Box(Modifier.size(u.d(g.SCREEN_WIDTH), u.d(g.SCREEN_HEIGHT)).testTag("onhome-stage").onGloballyPositioned {
            if (it.size.width > 0 && it.size.height > 0) laidOut = true
        }) {
            Row(
                Modifier.offset(u.d(57), u.d(53)),
                horizontalArrangement = Arrangement.spacedBy(u.d(11)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(u.d(49), u.d(38))) {
                    scale(size.width / 66, size.height / 46, Offset.Zero) { mark() }
                }
                HomeText("厅幕 TV", u.d(29), weight = FontWeight.Bold)
            }
            Row(
                Modifier.align(Alignment.TopEnd).padding(top = u.d(51), end = u.d(57)),
                horizontalArrangement = Arrangement.spacedBy(u.d(18)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val focused = active == Spot.Settings
                val shape = CircleShape
                Box(
                    Modifier.size(u.d(43)).then(target(Spot.Settings)).testTag("onhome-settings")
                        .semantics { contentDescription = "设置" }
                        .clip(shape)
                        .background(if (focused) Mint else Color.Transparent)
                        .clickable(role = Role.Button, onClick = onSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(u.d(28))) { gear(if (focused) Night else Ink) }
                }
                HomeText(clock, u.d(25))
            }
            HomeText(if (single) "红果剧场" else "选择短剧平台", u.d(46), Modifier.offset(u.d(57), u.d(143)), weight = FontWeight.Bold)
            HomeText(if (single) "请先通过红果官网扫码登录" else "需在所选平台完成官方登录", u.d(21), Modifier.offset(u.d(57), u.d(204)), Muted)
            Row(
                Modifier.offset(u.d(g.LEFT), u.d(g.TOP)),
                horizontalArrangement = Arrangement.spacedBy(u.d(g.GAP)),
            ) {
                for (p in phase.cards) {
                    val spot = p.spot()
                    PlatformTile(
                        p, active == spot, u, target(spot) { onFocusPlatform(p) },
                        onClick = { onPlatform(p) },
                    )
                }
            }
            if (single) {
                // This is static help, not a disabled second service or a second focus stop.
                Column(
                    Modifier.offset(u.d(g.LEFT + g.WIDTH + g.GAP + 45), u.d(g.TOP + 82)),
                    verticalArrangement = Arrangement.spacedBy(u.d(14)),
                ) {
                    HomeText("用手机扫码登录", u.d(30), weight = FontWeight.Bold)
                    HomeText("按确定，打开红果官网。", u.d(20), color = Muted)
                    HomeText("只扫官网登录面板内的二维码。", u.d(20), color = Muted)
                    HomeText("下载页上的安装码不是登录码。", u.d(20), color = Muted)
                }
            }
            Row(
                Modifier.offset(u.d(57), u.d(648)),
                horizontalArrangement = Arrangement.spacedBy(u.d(11)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(u.d(22))) { shield() }
                HomeText("广告屏蔽暂不可用", u.d(18), color = Muted)
            }
            Row(
                Modifier.align(Alignment.TopEnd).padding(top = u.d(648), end = u.d(57)),
                horizontalArrangement = Arrangement.spacedBy(u.d(8)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyHint("方向键", "选择", u)
                KeyHint("确认", "进入", u)
                KeyHint("返回", "", u)
            }
        }
    }
}

@Composable
private fun PlatformTile(p: PlatformId, focused: Boolean, u: Units, focus: Modifier, onClick: () -> Unit) {
    val g = HomeCardGeometry
    val shape = RoundedCornerShape(u.d(g.CORNER))
    val warm = p == PlatformId.HONGGUO
    val fill = if (warm) Color(0xFF120E0F) else Color(0xFF09131A)
    Box(Modifier.size(u.d(g.WIDTH), u.d(g.HEIGHT)).then(focus).testTag("onhome-${p.id}")
        .cardRing(focused, u)
        .clip(shape).background(fill)
        .border(u.d(1), if (focused) Color.Transparent else Line, shape)
        .clickable(role = Role.Button, onClick = onClick)) {
        HomeArt(warm, Modifier.size(u.d(g.WIDTH), u.d(g.ART_HEIGHT)))
        Column(Modifier.align(Alignment.BottomStart).padding(start = u.d(32), bottom = u.d(29))) {
            HomeText(p.label, u.d(32), weight = FontWeight.Bold)
            HomeText("网页版 · 未验证登录", u.d(17), color = Muted)
        }
        val pill = RoundedCornerShape(50)
        Box(Modifier.align(Alignment.BottomEnd).padding(end = u.d(32), bottom = u.d(39))
            .size(u.d(g.PILL_WIDTH), u.d(g.PILL_HEIGHT))
            .clip(pill).background(if (focused) Mint else Panel)
            .border(u.d(1), if (focused) Mint else Line, pill),
            contentAlignment = Alignment.Center) {
            HomeText("打开官网", u.d(21), color = if (focused) Night else Ink, weight = FontWeight.Bold)
        }
    }
}

/** Visual only. Draw outside the body, before its clip, without resizing the focus/click target. */
private fun Modifier.cardRing(focused: Boolean, u: Units): Modifier {
    if (!focused) return this
    val g = HomeCardGeometry
    return drawWithCache {
        val corner = u.d(g.CORNER).toPx()
        val halo = u.d(g.FOCUS_HALO_OUTSET).toPx()
        val stroke = u.d(g.FOCUS_STROKE).toPx()
        onDrawBehind {
            // Layered shadow without a large texture, blur, or layout padding.
            drawOuterCardStroke(Mint.copy(alpha = .05f), corner, halo)
            drawOuterCardStroke(Mint.copy(alpha = .09f), corner, halo * .62f)
            drawOuterCardStroke(Mint, corner, stroke)
        }
    }
}

private fun DrawScope.drawOuterCardStroke(color: Color, radius: Float, width: Float) {
    val half = width * .5f
    drawRoundRect(
        color = color, topLeft = Offset(-half, -half),
        size = Size(size.width + width, size.height + width),
        cornerRadius = CornerRadius(radius + half),
        style = Stroke(width),
    )
}

@Composable
private fun KeyHint(key: String, action: String, u: Units) {
    Row(horizontalArrangement = Arrangement.spacedBy(u.d(4)), verticalAlignment = Alignment.CenterVertically) {
        HomeText(key, u.d(14), Modifier.border(u.d(1), Line, RoundedCornerShape(u.d(4)))
            .padding(horizontal = u.d(6), vertical = u.d(2)), Muted)
        if (action.isNotEmpty()) HomeText(action, u.d(14), color = Muted)
    }
}

@Composable
private fun HomeText(
    text: String, size: Dp, modifier: Modifier = Modifier,
    color: Color = Ink, weight: FontWeight = FontWeight.Normal,
) = Text(text, modifier, color, fontSize = with(LocalDensity.current) { size.toSp() },
    fontWeight = weight, maxLines = 1)

private fun DrawScope.mark() {
    // The project's own simple screen/play mark, from the supplied header design.
    val p = Path().apply {
        moveTo(2f, 6f); quadraticBezierTo(2f, 1f, 8f, 1f); lineTo(58f, 1f)
        quadraticBezierTo(64f, 1f, 64f, 7f); lineTo(64f, 40f)
        quadraticBezierTo(64f, 45f, 58f, 45f); lineTo(51f, 45f); lineTo(45f, 29f)
        quadraticBezierTo(54f, 22f, 64f, 22f); quadraticBezierTo(39f, 21f, 34f, 1f)
        lineTo(32f, 1f); quadraticBezierTo(27f, 21f, 2f, 22f)
        quadraticBezierTo(12f, 22f, 21f, 29f); lineTo(15f, 45f); lineTo(8f, 45f)
        quadraticBezierTo(2f, 45f, 2f, 40f); close()
        moveTo(27f, 24f); quadraticBezierTo(27f, 21f, 30f, 23f); lineTo(43f, 31f)
        quadraticBezierTo(45f, 33f, 42f, 35f); lineTo(30f, 43f)
        quadraticBezierTo(27f, 44f, 27f, 41f); close()
    }
    drawPath(p, Mint)
}

private fun DrawScope.gear(color: Color) {
    val r = size.minDimension / 2
    val outline = Path().apply {
        for (i in 0 until 32) {
            val angle = i * PI / 16 - PI / 2
            val radius = r * if (i % 4 in 1..2) .92f else .71f
            val x = center.x + cos(angle).toFloat() * radius
            val y = center.y + sin(angle).toFloat() * radius
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    drawPath(outline, color, style = Stroke(r * .145f))
    drawCircle(color, r * .32f, style = Stroke(r * .145f))
}

private fun DrawScope.shield() {
    scale(size.width / 24, size.height / 24, Offset.Zero) {
        drawPath(Path().apply {
            moveTo(12f, 2f); quadraticBezierTo(17f, 5f, 22f, 5f); lineTo(22f, 11f)
            quadraticBezierTo(22f, 18f, 12f, 22f); quadraticBezierTo(2f, 18f, 2f, 11f)
            lineTo(2f, 5f); quadraticBezierTo(7f, 5f, 12f, 2f); close()
            moveTo(7f, 11f); lineTo(11f, 15f); lineTo(17f, 9f)
        }, Mint, style = Stroke(1.9f))
    }
}
