package tv.tingmu.shell.online

import tv.tingmu.shell.PlatformId

/** Build-owned navigation policy; never obtained from preferences, intents, or a remote site. */
internal enum class OnlinePhase(val cards: List<PlatformId>) {
    HONGGUO_FIRST(listOf(PlatformId.HONGGUO)),
    BOTH(listOf(PlatformId.HONGGUO, PlatformId.DOUYIN));

    fun restored(id: String?) = cards.firstOrNull { it.id == id } ?: cards.first()

    companion object {
        val current = HONGGUO_FIRST
    }
}
