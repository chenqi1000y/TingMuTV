package tv.tingmu.shell.viewer

import java.net.URI
import tv.tingmu.shell.PlatformId

internal enum class PageKind { LOGIN_ONLY, WATCH }
internal enum class RemoteKey { UP, DOWN, LEFT, RIGHT, CONFIRM, PLAY, BACK }
internal enum class BackResult { OVERLAY, FULLSCREEN, PREVIOUS_PAGE, PLATFORM_CARD, IGNORED }

/** Identity belongs to one attached surface, not a platform, URL, credential or saved state. */
internal class SurfaceId

/** Native verified adapter only. Check the exact page and scope, never infer from a domain. */
internal fun interface ViewerPages {
    fun allows(platform: PlatformId, kind: PageKind, page: URI): Boolean
}

/** Native trusted port, not exposed to page scripts. Null means isolation cannot be proven.
 *
 * A future implementation may return a surface only with a proven platform-specific profile
 * and request boundary. It must install restrictions before attaching or loading: no shared
 * profile, local/content files, script bridge, external intents/windows or autoplay; intercept
 * redirects and top-level loads before they proceed. The login-only profile additionally must
 * prevent viewing via subframes, requests, inline media or input. If the underlying browser
 * cannot enforce those restrictions, return null. Never return an already loaded surface.
 * If setup fails, clean all partially allocated resources before returning or throwing.
 * Route requests made synchronously during preparation are rejected; queue browser callbacks.
 *
 * Only use supported, verified mechanisms. This patch has no Android/WebView implementation,
 * registered platform URLs or credentials; no generic WebView is passed off as isolation.
 */
internal fun interface IsolatedViewerFactory {
    fun prepare(platform: PlatformId, kind: PageKind, id: SurfaceId): IsolatedViewer?
}

/** Single UI-thread surface. Queue browser callbacks with the supplied SurfaceId; synchronous
 * route requests are rejected. Lifecycle/revocation may invalidate and clean up a handle
 * synchronously, so never use a destroyed handle after such a callback. No unguarded back()
 * or external route.
 */
internal interface IsolatedViewer {
    fun loadExact(page: URI)
    fun sendKey(key: RemoteKey)
    // Only a known, safely dismissible overlay; no script injection or blind browser back.
    fun dismissOverlay(): Boolean = false
    fun enterFullscreen()
    fun exitFullscreenAndStopMedia()
    fun stopMedia()
    fun detachAndDestroy()
}
