package tv.tingmu.shell.online.playback

/**
 * Main-thread, one generation. Timeout is failure only, never a render or completion event.
 * The clock and delayed task both use the handler's monotonic clock; a delayed onInfo callback
 * may not race past a deadline even if the timeout task has not been delivered yet.
 */
internal class PlaybackStartupDeadline(
    private val timeoutMs: Long,
    private val uptime: () -> Long,
    private val schedule: (Runnable, Long) -> Boolean,
    private val unschedule: (Runnable) -> Unit,
) {
    init { require(timeoutMs > 0) }

    private inner class Pending(val item: EpisodeRun, val started: Long, val onTimeout: () -> Unit) : Runnable {
        override fun run() { if (pending === this) expire(this) }
    }

    private var pending: Pending? = null

    fun start(item: EpisodeRun, onTimeout: () -> Unit): Boolean {
        cancel()
        val attempt = Pending(item, uptime(), onTimeout)
        pending = attempt
        if (schedule(attempt, timeoutMs)) return true
        if (pending === attempt) cancel()
        return false
    }

    /** Check before pending native setup/prepare/start, not after a successful first frame. */
    fun stillStarting(item: EpisodeRun): Boolean {
        val attempt = pending?.takeIf { it.item === item } ?: return false
        if (uptime() - attempt.started < timeoutMs) return true
        expire(attempt)
        return false
    }

    /** Only a matching timely native video-render signal can consume startup successfully. */
    fun firstFrame(item: EpisodeRun): Boolean {
        if (!stillStarting(item)) return false
        cancel()
        return true
    }

    fun cancel() {
        val old = pending
        pending = null
        old?.let(unschedule)
    }

    private fun expire(attempt: Pending) {
        cancel()
        attempt.onTimeout()
    }
}
