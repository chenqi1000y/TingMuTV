package tv.tingmu.shell.online.auth

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

internal class AndroidAuthClock : AuthClock {
    private val ui = Handler(Looper.getMainLooper())
    override fun now() = SystemClock.elapsedRealtime()
    override fun schedule(afterMs: Long, task: Runnable) { check(ui.postDelayed(task, afterMs)) }
    override fun cancel(task: Runnable) { ui.removeCallbacks(task) }
}
