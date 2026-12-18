package tv.tingmu.shell.settings

import android.content.Context
import tv.tingmu.shell.PlatformId

/** App-private preferences, no account, URL, official session or QR data. */
internal class AndroidAdPreferences(context: Context) : AdPreferences {
    private val store = context.getSharedPreferences("tingmu_platform_ad_preferences", Context.MODE_PRIVATE)

    override fun get(platform: PlatformId): Boolean? {
        val name = key(platform)
        return if (store.contains(name)) store.getBoolean(name, true) else null
    }

    // Android updates memory immediately and schedules the disk write. This does not report
    // a confirmed disk flush; rules are still applied only by the later provider adapter.
    override fun put(platform: PlatformId, enabled: Boolean) {
        store.edit().putBoolean(key(platform), enabled).apply()
    }

    private fun key(platform: PlatformId) = "ad_enabled_${platform.id}"
}
