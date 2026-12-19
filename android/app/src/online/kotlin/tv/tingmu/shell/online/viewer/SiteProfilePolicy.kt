package tv.tingmu.shell.online.viewer

import tv.tingmu.shell.PlatformId

// Fixed app-owned persistence slots; never accept a profile name from a page, intent, or URL.
internal fun PlatformId.webProfile(): String = when (this) {
    PlatformId.HONGGUO -> "tingmu_hongguo_v1"
    PlatformId.DOUYIN -> "tingmu_douyin_v1"
}

internal enum class ProfileProbe { ISOLATED, UNSUPPORTED, BUSY, FAILED }
internal enum class SiteDataResult { CLEARED, NOTHING_STORED, UNSUPPORTED, BUSY, FAILED }

/** Known failure modes include missing, disabled, updating, and incompatible WebView providers. */
private inline fun <T> withProvider(failure: T, action: () -> T): T = try {
    action()
} catch (_: RuntimeException) {
    failure
} catch (_: LinkageError) {
    failure
}

internal fun <V> inspectBlank(
    platform: PlatformId,
    supported: () -> Boolean,
    createBlank: () -> V,
    bindAndVerify: (V, String) -> Boolean,
    destroy: (V) -> Unit
): ProfileProbe = withProvider(ProfileProbe.FAILED) {
    if (!supported()) return@withProvider ProfileProbe.UNSUPPORTED
    val view = createBlank()
    try {
        if (bindAndVerify(view, platform.webProfile())) ProfileProbe.ISOLATED else ProfileProbe.FAILED
    } finally {
        // Report failure even if the binding worked but native resource release did not.
        destroy(view)
    }
}

/** Main-thread only. A second clear must not race the first; no success before WebKit's callback.
 * The platform implementation may only return storage from the verified, named profile. */
internal class SiteDataEraser<S : Any>(
    private val supported: () -> Boolean,
    private val existingStorage: (String) -> S?,
    private val erase: (S, () -> Unit) -> Unit
) {
    private val operations = mutableMapOf<PlatformId, Any>()
    fun busy(platform: PlatformId) = platform in operations

    fun clear(platform: PlatformId, done: (SiteDataResult) -> Unit) {
        if (busy(platform)) { done(SiteDataResult.BUSY); return }
        val operation = Any()
        operations[platform] = operation
        fun finish(result: SiteDataResult) {
            if (operations[platform] !== operation) return
            operations.remove(platform)
            done(result)
        }
        // The Android adapter dispatches successful completion on the main event queue.
        val immediate = withProvider<SiteDataResult?>(SiteDataResult.FAILED) {
            if (!supported()) return@withProvider SiteDataResult.UNSUPPORTED
            val target = existingStorage(platform.webProfile())
                ?: return@withProvider SiteDataResult.NOTHING_STORED
            erase(target) { finish(SiteDataResult.CLEARED) }
            null
        }
        immediate?.let(::finish)
    }
}
