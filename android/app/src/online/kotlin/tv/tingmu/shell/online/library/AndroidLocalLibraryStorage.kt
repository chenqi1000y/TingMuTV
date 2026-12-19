package tv.tingmu.shell.online.library

import android.content.Context
import tv.tingmu.shell.PlatformId

/** Android's app-private, per-site storage. No cookies, WebViews, URLs or account IDs.
 * The base manifest disables backup. Explicit deletion never clears the other site's marks. */
internal class AndroidLocalLibraryStorage(context: Context) : LibraryStorage {
    private val app = context.applicationContext

    override fun load(platform: PlatformId, section: LibrarySection): String? =
        preferences(platform).getString(section.storageKey, null)

    // Synchronous commit is deliberate: the caller must not report durable success before
    // this returns. Dispatch through a serialized owner that can handle bounded disk I/O.
    override fun save(platform: PlatformId, section: LibrarySection, encoded: String?): Boolean =
        preferences(platform).edit().run {
            if (encoded == null) remove(section.storageKey) else putString(section.storageKey, encoded)
            commit()
        }

    private fun preferences(platform: PlatformId) =
        app.getSharedPreferences("tingmu_local_library_${platform.id}", Context.MODE_PRIVATE)
}
