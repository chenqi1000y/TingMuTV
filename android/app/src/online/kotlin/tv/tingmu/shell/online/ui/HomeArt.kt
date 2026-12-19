package tv.tingmu.shell.online.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale

/** Native illustrations, composed expressly as decorative artwork, never as a title or poster. */
@Composable
internal fun HomeArt(warm: Boolean, modifier: Modifier) {
    val fill = if (warm) Color(0xFF120E0F) else Color(0xFF09131A)
    Box(modifier.clipToBounds().drawWithCache {
        val fade = Brush.verticalGradient(
            0f to Color.Transparent, .53f to Color.Transparent, 1f to fill, endY = size.height
        )
        onDrawWithContent {
            drawContent()
            drawRect(fade)
        }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 573, size.height / 260, pivot = Offset.Zero) {
                if (warm) lanternStreet() else rainCity()
            }
        }
    }
}

private fun DrawScope.lanternStreet() {
    drawRect(Brush.verticalGradient(listOf(
        Color(0xFF261821), Color(0xFF442420), Color(0xFF2A1512)), endY = 260f),
        size = Size(573f, 260f))
    drawRect(Brush.radialGradient(listOf(Color(0x935B4C48), Color.Transparent),
        center = Offset(330f, 110f), radius = 210f), size = Size(573f, 260f))
    roof(159f, 134f, 306f, .65f, lit = false)
    roof(-48f, 161f, 231f, 1.15f, lit = true)
    roof(340f, 126f, 275f, 1.10f, lit = true)
    roof(201f, 164f, 114f, .60f, lit = false)
    for (i in 0..17) {
        val x = 111f + (i * 131 % 431)
        val y = 67f + (i * 103 % 104)
        drawCircle(Color(0x205F3B23), 2.5f + i % 4, Offset(x, y))
    }
    lantern(404f, 164f, 21f, 30f)
    lantern(23f, 123f, 28f, 39f)
    lantern(546f, 30f, 55f, 91f)
    lantern(96f, -14f, 98f, 133f)

    val branch = Path().apply {
        moveTo(573f, 8f); cubicTo(495f, -8f, 467f, 32f, 385f, 3f)
        moveTo(519f, 4f); quadraticBezierTo(513f, 20f, 472f, 33f)
    }
    drawPath(branch, Color(0xFF442420), style = Stroke(5f))
    for (i in 0..19) {
        val x = 390f + (i * 37 % 168)
        val y = 3f + (i * 11 % 30)
        drawCircle(if (i % 2 == 0) Color(0xFFB64535) else Color(0xFF964028),
            2.2f + i % 3, Offset(x, y))
    }
}

private fun DrawScope.roof(x: Float, y: Float, w: Float, depth: Float, lit: Boolean) {
    val dark = Color(0xFF21171C)
    val rim = Color(if (lit) 0xFF754941 else 0xFF4D3331)
    drawRect(Color(if (lit) 0xFF533126 else 0xFF332125), Offset(x + w * .16f, y),
        Size(w * .68f, 122f * depth))
    for (i in 0..5) {
        val pillar = x + w * (.16f + i * .128f)
        drawRect(Color(0xFF281A1B), Offset(pillar, y), Size(w * .028f, 110f * depth))
        if (lit && i in 1..4) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF995429), Color(0xFF633324)),
                startY = y, endY = y + 90f * depth),
                Offset(pillar + w * .032f, y + 8f), Size(w * .084f, 65f * depth))
            for (line in 1..3) {
                val height = y + 10f + (line * 13f * depth)
                drawLine(dark, Offset(pillar, height), Offset(pillar + w * .124f, height), 2f)
            }
        }
    }
    val awning = Path().apply {
        moveTo(x, y - 9 * depth)
        quadraticBezierTo(x + w * .25f, y - 22 * depth, x + w * .40f, y - 58 * depth)
        lineTo(x + w * .60f, y - 58 * depth)
        quadraticBezierTo(x + w * .78f, y - 18 * depth, x + w, y - 9 * depth)
        quadraticBezierTo(x + w * .82f, y + 11 * depth, x + w * .5f, y + 7 * depth)
        quadraticBezierTo(x + w * .17f, y + 11 * depth, x, y - 9 * depth)
        close()
    }
    drawPath(awning, dark)
    drawPath(awning, rim, style = Stroke(1.8f * depth))
    for (i in 1..15) {
        val offset = i / 16f
        drawLine(rim.copy(alpha = .42f), Offset(x + w * (.40f + offset * .2f), y - 53 * depth),
            Offset(x + w * offset, y + (2 + 3 * offset) * depth), 1.35f)
    }
}

private fun DrawScope.lantern(cx: Float, y: Float, w: Float, h: Float) {
    val glow = Offset(cx, y + h / 2)
    val radius = w * 1.35f
    drawCircle(Brush.radialGradient(listOf(Color(0x77FC633E), Color.Transparent), glow, radius),
        radius, glow)
    val lip = CornerRadius(w * .32f)
    val rect = Offset(cx - w / 2, y)
    val size = Size(w, h)
    drawRoundRect(Brush.horizontalGradient(listOf(
        Color(0xFF7A1F21), Color(0xFFD64B33), Color(0xFFFF9A65), Color(0xFFCC3226), Color(0xFF6A1A20)
    ), startX = rect.x, endX = rect.x + w), rect, size, lip)
    drawRoundRect(Color(0xFF662627), rect, size, lip, style = Stroke(w * .027f))
    val ribs = Path().apply {
        for (i in -2..2) {
            moveTo(cx + i * w * .12f, y + h * .045f)
            cubicTo(cx + i * w * .24f, y + h * .28f, cx + i * w * .24f, y + h * .73f,
                cx + i * w * .12f, y + h * .96f)
        }
    }
    drawPath(ribs, Color(0xAA802324), style = Stroke(w * .026f))
    drawRoundRect(Color(0xFFBD713D), Offset(cx - w * .165f, y + h * .98f),
        Size(w * .33f, h * .055f), CornerRadius(w * .037f))
    val knotTop = y + h * 1.03f
    drawLine(Color(0xFFB9583B), Offset(cx, knotTop), Offset(cx, knotTop + h * .20f), w * .041f)
    drawLine(Color(0xFFD59D58), Offset(cx, knotTop), Offset(cx, knotTop + h * .08f), w * .026f)
}

private data class Tower(
    val x: Float, val top: Float, val w: Float, val tint: Color, val light: Color
)

private val skyline = listOf(
    Tower(10f, 49f, 53f, Color(0xFF101E36), Color(0xFF4CCDF4)),
    Tower(48f, 96f, 52f, Color(0xFF23344C), Color(0xFFFF96CE)),
    Tower(95f, 70f, 38f, Color(0xFF15263F), Color(0xFF60ADF7)),
    Tower(139f, 18f, 43f, Color(0xFF263C58), Color(0xFF9AD9FF)),
    Tower(187f, 69f, 50f, Color(0xFF111F31), Color(0xFF4C9BE1)),
    Tower(244f, 44f, 53f, Color(0xFF1C2F49), Color(0xFF51BDF1)),
    Tower(305f, 80f, 60f, Color(0xFF0E2540), Color(0xFF82E3FF)),
    Tower(374f, 14f, 46f, Color(0xFF203856), Color(0xFF49C5FF)),
    Tower(428f, 50f, 48f, Color(0xFF1A2C47), Color(0xFFFFA4DB)),
    Tower(482f, 27f, 25f, Color(0xFF224463), Color(0xFF58CFFF)),
    Tower(520f, 10f, 63f, Color(0xFF293B58), Color(0xFFA7E3FF)),
)

private fun DrawScope.rainCity() {
    drawRect(Brush.verticalGradient(listOf(Color(0xFF0B1F36), Color(0xFF144367),
        Color(0xFF153357), Color(0xFF102436)), endY = 260f), size = Size(573f, 260f))
    for ((i, b) in skyline.withIndex()) {
        val front = Color(0xFF0A192A)
        drawRect(Brush.horizontalGradient(listOf(b.tint, front), b.x, b.x + b.w),
            Offset(b.x, b.top), Size(b.w, 175f - b.top))
        drawRect(Color(0xB23C6D96), Offset(b.x, b.top), Size(2.5f, 175f - b.top))
        val sign = Offset(b.x + b.w * .24f, b.top + 5)
        val width = b.w * .53f
        val circle = Offset(sign.x + width / 2, sign.y + 3f)
        drawCircle(Brush.radialGradient(listOf(b.light.copy(alpha = .42f), Color.Transparent),
            circle, width), width, circle)
        drawRoundRect(b.light, sign, Size(width, 4f), CornerRadius(2f))
        for (row in 1..8) for (col in 0..2) {
            val y = b.top + row * 15f + col * .6f
            if (y < 165f && (row + col * 3 + i) % 5 != 0) {
                val dim = if ((row * 3 + col + i * 2) % 5 == 0) .52f else .14f
                drawRect(b.light.copy(alpha = dim),
                    Offset(b.x + b.w * (.12f + col * .29f), y), Size(b.w * .16f, 2.2f))
            }
        }
    }
    // Lights on the far bank and broken reflections on the darker water below.
    drawLine(Color(0x775080AA), Offset(0f, 170f), Offset(573f, 170f), 2f)
    for (i in 0..46) {
        val x = (i * 55 % 572).toFloat()
        val y = 166f + (i * 23 % 14)
        val light = when (i % 5) {
            0 -> Color(0xFFFFCF9E)
            1 -> Color(0xFFF9A2CD)
            else -> Color(0xFF72C7F0)
        }
        val point = Offset(x, y)
        val r = if (i % 6 == 0) 9.5f else 5.5f
        drawCircle(Brush.radialGradient(listOf(light.copy(alpha = .6f), Color.Transparent),
            point, r), r, point)
        drawCircle(light.copy(alpha = .8f), r * .23f, point)
        drawLine(Brush.verticalGradient(listOf(light.copy(alpha = .36f), Color.Transparent),
            y + 4f, y + 61f), Offset(x, y + 4f), Offset(x - (i % 7) + 3f, y + 61f), 2f + i % 3)
    }
    for (i in 0..108) {
        val x = (i * 157 % 600).toFloat()
        val y = (i * 73 % 218 - 18).toFloat()
        val length = 12f + i % 46
        drawLine(Color(0xFF8ACAFE).copy(alpha = if (i % 5 == 0) .28f else .11f),
            Offset(x, y), Offset(x - length * .30f, y + length), if (i % 7 == 0) 1.8f else .85f)
    }
}
