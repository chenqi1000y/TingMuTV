package tv.tingmu.shell.settings

import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.ui.AdNotice
import tv.tingmu.shell.watch.ScanAttempt
import tv.tingmu.shell.watch.WatchGate

/** Stores only two booleans. null means that the platform has no prior choice. */
internal interface AdPreferences {
    fun get(platform: PlatformId): Boolean?
    fun put(platform: PlatformId, enabled: Boolean)
}

/** Future owner-thread callbacks. Scope both operations to this platform's official session and
 * isolated local profile, never a global cookies/site-data API. Complete exactly once, including
 * on timeout or unsupported behavior. Remote logout precedes cleanup (it may need the session).
 */
internal interface SiteExit {
    fun requestOfficialLogout(platform: PlatformId, done: (Boolean) -> Unit)
    fun clearLocalSiteData(platform: PlatformId, done: (Boolean) -> Unit)
}

internal enum class ExitProblem { OFFICIAL_LOGOUT, LOCAL_CLEANUP, PLAYBACK_STOP }
internal enum class ExitPhase { IDLE, IN_PROGRESS, COMPLETE, FAILED }

internal data class PlatformSettingsView(
    val platform: PlatformId,
    val officialLoginShown: Boolean,
    val adEnabled: Boolean,
    val adNotice: AdNotice,
    val adSaveFailed: Boolean,
    val exitPhase: ExitPhase,
    val exitProblems: Set<ExitProblem>
)

/** Single owner thread (Android main) shared with WatchGate. Supplies presentation state only:
 * a display observation never permits navigation or validates an official session.
 */
internal class PlatformSettings(
    private val gate: WatchGate,
    private val siteExit: SiteExit,
    private val preferences: AdPreferences,
    private val onChange: (PlatformId) -> Unit = {}
) {
    private class Run(val stopped: Boolean) {
        var officialResult: Boolean? = null
    }

    private class Entry(val platform: PlatformId, var adEnabled: Boolean) {
        var adSaveFailed = false
        var scan: ScanAttempt? = null
        var showVerified = false
        var phase = ExitPhase.IDLE
        var problems: Set<ExitProblem> = emptySet()
        var run: Run? = null
    }

    private val entries = PlatformId.entries.associateWith { platform ->
        Entry(platform, try { preferences.get(platform) ?: true } catch (_: Exception) { true })
    }

    fun view(platform: PlatformId, ruleAvailable: Boolean = false): PlatformSettingsView {
        val entry = entries.getValue(platform)
        val notice = when {
            !entry.adEnabled -> AdNotice.Disabled
            ruleAvailable -> AdNotice.Enabled
            else -> AdNotice.Unavailable
        }
        return PlatformSettingsView(platform, entry.showVerified, entry.adEnabled, notice,
            entry.adSaveFailed, entry.phase, entry.problems.toSet())
    }

    fun setAdEnabled(platform: PlatformId, enabled: Boolean) {
        val entry = entries.getValue(platform)
        if (entry.adEnabled == enabled && !entry.adSaveFailed) return
        val saved = checked { preferences.put(platform, enabled) }
        if (saved) entry.adEnabled = enabled
        entry.adSaveFailed = !saved
        onChange(platform)
    }

    /** Call before starting a scan via WatchGate. Failed cleanup requires a successful retry. */
    fun mayBeginScan(platform: PlatformId): Boolean =
        entries.getValue(platform).phase.let { it != ExitPhase.IN_PROGRESS && it != ExitPhase.FAILED }

    /** Forward only WatchGate's newly returned attempt and result. Also forward invalidation,
     * lifecycle, disconnect and selection changes with the methods below to drop stale UI state.
     */
    fun observeScan(attempt: ScanAttempt) {
        val platform = attempt.platform
        if (!mayBeginScan(platform)) return
        val entry = entries.getValue(platform)
        entry.scan = attempt
        entry.showVerified = false
        entry.phase = ExitPhase.IDLE
        onChange(platform)
    }

    fun observeResult(attempt: ScanAttempt, acceptedByGate: Boolean) {
        val platform = attempt.platform
        val entry = entries.getValue(platform)
        if (!mayBeginScan(platform) || entry.scan !== attempt) return
        entry.scan = null
        entry.showVerified = acceptedByGate
        onChange(platform)
    }

    /** Use for expiry, revocation, disconnect or background after invalidating WatchGate. */
    fun observeLocked(platform: PlatformId) {
        val entry = entries.getValue(platform)
        if (entry.scan == null && !entry.showVerified) return
        entry.scan = null
        entry.showVerified = false
        onChange(platform)
    }

    /** WatchGate cancels pending scans for the previously selected site without dropping its login. */
    fun observeScanCancelled(platform: PlatformId) {
        val entry = entries.getValue(platform)
        if (entry.scan == null) return
        entry.scan = null
        onChange(platform)
    }

    fun logout(platform: PlatformId) {
        val entry = entries.getValue(platform)
        if (entry.phase == ExitPhase.IN_PROGRESS) return
        val earlierStopFailure = ExitProblem.PLAYBACK_STOP in entry.problems
        entry.scan = null
        entry.showVerified = false
        entry.phase = ExitPhase.IN_PROGRESS
        entry.problems = emptySet()
        // Invalidate before a UI callback, network request or cleanup. The gate removes the
        // attempt even if its stop hook throws; do not claim that playback stopped in that case.
        val gateStopped = checked { gate.invalidate(platform) }
        // A no-op retry in the gate is not proof that a previously failed viewer stop recovered.
        val run = Run(gateStopped && !earlierStopFailure)
        entry.run = run
        notifyExit(platform)
        try {
            siteExit.requestOfficialLogout(platform) { officialDone(entry, run, it) }
        } catch (_: Exception) {
            officialDone(entry, run, false)
        }
    }

    private fun officialDone(entry: Entry, run: Run, ok: Boolean) {
        if (entry.run !== run || run.officialResult != null) return
        run.officialResult = ok
        try {
            siteExit.clearLocalSiteData(entry.platform) { cleanupDone(entry, run, it) }
        } catch (_: Exception) {
            cleanupDone(entry, run, false)
        }
    }

    private fun cleanupDone(entry: Entry, run: Run, ok: Boolean) {
        if (entry.run !== run) return
        entry.run = null
        entry.problems = buildSet {
            if (!run.stopped) add(ExitProblem.PLAYBACK_STOP)
            if (run.officialResult != true) add(ExitProblem.OFFICIAL_LOGOUT)
            if (!ok) add(ExitProblem.LOCAL_CLEANUP)
        }
        entry.phase = if (entry.problems.isEmpty()) ExitPhase.COMPLETE else ExitPhase.FAILED
        notifyExit(entry.platform)
    }

    // Rendering failures cannot skip cleanup or falsely change an exit outcome.
    private fun notifyExit(platform: PlatformId) { checked { onChange(platform) } }

    private inline fun checked(action: () -> Unit): Boolean =
        try { action(); true } catch (_: Exception) { false }
}
