package tv.tingmu.shell.ui

/** All coordinates are in the design's 1920×1080 reference units, not physical dp. */
object TvGuide {
    const val WIDTH = 1920
    const val HEIGHT = 1080
    const val SIDE = 80
    const val TOP = 54
    const val TITLE_Y = 170
    const val CARD_Y = 360
    const val CARD_WIDTH = 864
    const val CARD_HEIGHT = 532
    const val GAP = 32
    const val FOOTER_Y = 964
    const val RADIUS = 32
    const val RING = 5
    const val CHOICE_RADIUS = 20
    const val CHOICE_INSET = 8
    const val TRANSITION_MS = 120
    const val LOGIN_REGION = 640

    fun scale(width: Float, height: Float): Float =
        if (width.isFinite() && height.isFinite() && width > 0 && height > 0)
            minOf(width / WIDTH, height / HEIGHT)
        else 0f
}

enum class AdNotice(val label: String) {
    Enabled("广告屏蔽已开启"), Disabled("广告屏蔽已关闭"), Unavailable("广告屏蔽暂不可用")
}

/** Display copy only; never used as evidence of login or as a viewing permission. */
data class TileCopy(val status: String, val action: String)

/** No spatial-search guesswork; blocked edges remain on the current target. */
internal enum class Spot { Left, Right, Settings }
internal enum class Direction { Left, Right, Up, Down }
internal fun target(from: Spot, move: Direction, lastCard: Spot): Spot? = when (from) {
    Spot.Settings -> if (move == Direction.Down) lastCard.takeUnless { it == Spot.Settings } ?: Spot.Left else null
    Spot.Left -> when (move) { Direction.Right -> Spot.Right; Direction.Up -> Spot.Settings; else -> null }
    Spot.Right -> when (move) { Direction.Left -> Spot.Left; Direction.Up -> Spot.Settings; else -> null }
}
