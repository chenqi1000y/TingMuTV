package tv.tingmu.shell.online.auth

import java.net.URI
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.watch.OfficialWatchEvidence
import tv.tingmu.shell.watch.ScanAttempt
import tv.tingmu.shell.watch.WatchEntry
import tv.tingmu.shell.watch.WatchGate

/** In-process object identity, never a bearer credential or a persisted login. */
internal class HongguoSessionId

/**
 * Trusted native platform integration only, on the main thread. begin must bind the concrete
 * official QR attempt AND application, not a pre-existing browser login. A QR rotation or exit
 * invalidates the old binding. Return null if this cannot be demonstrated. No website or IPC
 * caller may implement or invoke this interface. No implementation is enabled in the app.
 */
internal fun interface HongguoAuthority {
    fun begin(attempt: ScanAttempt, changed: () -> Unit): OfficialScanBinding?
}

internal interface OfficialScanBinding {
    /** A local monotonic expiry based on verified official validity, never a locally invented TTL. */
    fun state(): OfficialScanState
    /** Fresh positive title/episode entitlement for this exact canonical page and this session. */
    fun permits(exactPage: URI): Boolean
    /** Unsubscribe/cancel this binding; never logs the user out of unrelated sessions. */
    fun close()
}

internal sealed interface OfficialScanState {
    object Pending : OfficialScanState
    object Invalid : OfficialScanState
    data class Confirmed(val untilElapsedMs: Long) : OfficialScanState
}

internal interface AuthClock {
    fun now(): Long
    fun schedule(afterMs: Long, task: Runnable)
    fun cancel(task: Runnable)
}

/** Owner-thread lifetime for library access and every native player entry. All authority checks
 * are side-effect-free synchronous snapshots from the native adapter, never webpage data. The adapter must
 * deliver changes (including revocation) promptly on the owner thread. */
internal class HongguoSessionOwner internal constructor(
    private val authority: HongguoAuthority?,
    stopViewing: () -> Unit,
    private val changed: () -> Unit,
    private val clock: AuthClock,
) {
    constructor(authority: HongguoAuthority?, stopViewing: () -> Unit, changed: () -> Unit = {}) :
        this(authority, stopViewing, changed, AndroidAuthClock())

    private class Binding(val attempt: ScanAttempt) {
        val id = HongguoSessionId()
        var source: OfficialScanBinding? = null
        var confirmed = false
        var deadline: Runnable? = null
        var expiry = 0L
    }

    private val thread = Thread.currentThread()
    private fun onOwner() = check(Thread.currentThread() === thread)
    private var active: Binding? = null
    private var inForeground = false
    private var connected = false
    private val platform = PlatformId.HONGGUO
    private class Admission(val binding: Binding, val exactPage: URI)
    private var admitted: Admission? = null
    private val gate = WatchGate(platform, { admitted = null; stopViewing() }, object : OfficialWatchEvidence {
        override fun hasCurrentOfficialQrSession(attempt: ScanAttempt): Boolean {
            val b = active ?: return false
            return b.attempt === attempt && valid(b)
        }
        override fun isAllowedShortDramaPage(attempt: ScanAttempt, exactTarget: URI): Boolean {
            val b = active ?: return false
            if (b.attempt !== attempt || !valid(b)) return false
            val allowed = try { b.source?.permits(exactTarget) == true } catch (_: Exception) { false }
            return allowed && active === b && valid(b)
        }
    })

    val current: HongguoSessionId?
        get() {
            onOwner()
            val b = active ?: return null
            if (!b.confirmed) return null
            if (!valid(b)) { release(b); return null }
            return b.id
        }

    fun foreground(value: Boolean) {
        onOwner()
        if (inForeground == value) return
        inForeground = value
        gate.foreground(value)
        active?.let(::release)
    }

    fun network(value: Boolean) {
        onOwner()
        if (connected == value) return
        connected = value
        gate.connected(value)
        active?.let(::release)
    }

    /** A false result means no trusted native attempt, not that the official web panel failed. */
    fun beginScan(): Boolean {
        onOwner()
        active?.let(::release)
        if (active != null || !inForeground || !connected) return false
        val provider = authority ?: return false
        val b = Binding(gate.beginScan() ?: return false)
        active = b
        val source = try { provider.begin(b.attempt) { onOwner(); if (b.source != null) refresh(b) } }
            catch (_: Exception) { null }
        if (active !== b) { try { source?.close() } catch (_: Exception) {} ; return false }
        b.source = source
        if (source == null) { release(b); return false }
        refresh(b)
        return active === b
    }

    /** Back abandons only a pending attempt. Explicit logout, destruction and permission loss
     * use invalidate(), which synchronously stops an admitted viewer too. */
    fun cancel() { onOwner(); active?.takeUnless { it.confirmed }?.let(::release) }
    fun invalidate() { onOwner(); active?.let(::release) }

    fun openAuthorized(session: HongguoSessionId, entry: WatchEntry, exactPage: URI, open: () -> Unit): Boolean {
        onOwner()
        val b = active ?: return false
        if (!b.confirmed || b.id !== session || current !== session) return false
        val admission = Admission(b, exactPage)
        return gate.open(platform, entry, exactPage) {
            admitted = admission // track it before open: a synchronous revoke must stop it too.
            open()
        } && admitted === admission && current === session
    }

    private fun read(b: Binding) = try { b.source?.state() ?: OfficialScanState.Invalid }
        catch (_: Exception) { OfficialScanState.Invalid }

    private fun valid(b: Binding): Boolean {
        if (active !== b || !inForeground || !connected) return false
        val state = read(b)
        return active === b && state is OfficialScanState.Confirmed && state.untilElapsedMs > clock.now()
            && (!b.confirmed || b.expiry > clock.now())
    }

    private fun refresh(b: Binding) {
        if (active !== b) return
        val state = read(b)
        if (active !== b) return
        if (state === OfficialScanState.Pending && !b.confirmed) return
        val now = clock.now()
        if (state !is OfficialScanState.Confirmed || state.untilElapsedMs <= now ||
            (b.confirmed && b.expiry <= now)) { release(b); return }
        if (!b.confirmed) {
            if (!gate.completeScan(b.attempt) || active !== b) { release(b); return }
            b.confirmed = true
        }
        val first = b.deadline == null
        if (first || b.expiry != state.untilElapsedMs) {
            b.expiry = state.untilElapsedMs
            b.deadline?.let(clock::cancel)
            val timer = object : Runnable {
                override fun run() {
                    if (active !== b || b.deadline !== this) return
                    val remaining = b.expiry - clock.now()
                    if (remaining <= 0) release(b) else arm(b, remaining, this)
                }
            }
            b.deadline = timer
            arm(b, b.expiry - now, timer)
        }
        // The publisher may withdraw just one episode while the account is still valid.
        // Gate identity changes on stop, so an interrupted open() cannot return success.
        val playing = admitted
        if (active === b && playing?.binding === b) {
            val allowed = try { b.source?.permits(playing.exactPage) == true } catch (_: Exception) { false }
            if (!allowed && active === b && admitted === playing) gate.stopWatch()
        }
        if (first && active === b) changed()
    }

    private fun arm(b: Binding, delayMs: Long, timer: Runnable) {
        try { clock.schedule(delayMs.coerceAtMost(86_400_000L), timer) }
        catch (_: RuntimeException) { release(b) } // Cannot guarantee stop at expiry.
    }

    private fun release(b: Binding) {
        if (active !== b) return
        active = null
        b.deadline?.let(clock::cancel)
        gate.invalidate(platform)
        try { b.source?.close() } catch (_: Exception) { /* Detached; callbacks no longer own a binding. */ }
        if (b.confirmed) changed()
    }
}
