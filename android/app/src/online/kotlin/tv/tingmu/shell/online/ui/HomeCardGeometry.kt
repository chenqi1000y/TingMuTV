package tv.tingmu.shell.online.ui

/** The handoff's 1280×720 horizontal TV frame; convert these to fit the actual stage uniformly. */
internal object HomeCardGeometry {
    const val SCREEN_WIDTH = 1280
    const val SCREEN_HEIGHT = 720
    const val LEFT = 56
    const val TOP = 266
    const val WIDTH = 573
    const val HEIGHT = 353
    const val GAP = 22
    const val CORNER = 22
    const val ART_HEIGHT = 247 // .art:before uses 70% of card height.
    const val PILL_WIDTH = 131
    const val PILL_HEIGHT = 53
    const val FOCUS_STROKE = 3
    const val FOCUS_HALO_OUTSET = 10
}
