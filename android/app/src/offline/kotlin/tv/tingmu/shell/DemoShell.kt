package tv.tingmu.shell

/** An in-memory callback capability. Equality is by identity, never by platform alone. */
class DemoAttempt internal constructor(val platform: PlatformId)

sealed interface DemoStatus {
    object Locked : DemoStatus
    class Pending(val attempt: DemoAttempt) : DemoStatus
    object Simulated : DemoStatus // Not a login or authority to load content.
}

/** Immutable snapshots. No saved state, credentials, URLs, clock or networking. */
class DemoShell private constructor(
    val selected: PlatformId,
    private val hongguo: DemoStatus,
    private val douyin: DemoStatus
) {
    companion object {
        fun coldStart() = DemoShell(PlatformId.HONGGUO, DemoStatus.Locked, DemoStatus.Locked)
    }

    // There is deliberately no Viewer route in this build, even after local simulation.
    val canOpenContent: Boolean get() = false

    fun status(platform: PlatformId): DemoStatus = when (platform) {
        PlatformId.HONGGUO -> hongguo
        PlatformId.DOUYIN -> douyin
    }

    private fun withSelectedStatus(status: DemoStatus): DemoShell = when (selected) {
        PlatformId.HONGGUO -> DemoShell(selected, status, douyin)
        PlatformId.DOUYIN -> DemoShell(selected, hongguo, status)
    }

    fun select(target: PlatformId): DemoShell {
        if (selected == target) return this
        val stopped = cancel()
        return DemoShell(target, stopped.hongguo, stopped.douyin)
    }

    fun start(): DemoShell = withSelectedStatus(DemoStatus.Pending(DemoAttempt(selected)))

    fun cancel(): DemoShell =
        if (status(selected) is DemoStatus.Pending) withSelectedStatus(DemoStatus.Locked) else this

    fun finish(attempt: DemoAttempt): DemoShell {
        val current = status(selected) as? DemoStatus.Pending ?: return this
        return if (attempt.platform == selected && attempt === current.attempt)
            withSelectedStatus(DemoStatus.Simulated)
        else this
    }

    fun leaveForeground(): DemoShell = DemoShell(selected, DemoStatus.Locked, DemoStatus.Locked)
}
