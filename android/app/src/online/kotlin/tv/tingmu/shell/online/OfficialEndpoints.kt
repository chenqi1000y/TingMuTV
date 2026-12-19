package tv.tingmu.shell.online

import java.io.IOException
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import tv.tingmu.shell.PlatformId

/** These public addresses are diagnostic entry points, NOT LOGIN_ONLY or WATCH policies. */
internal fun officialEntry(platform: PlatformId): URI = when (platform) {
    PlatformId.HONGGUO -> URI.create("https://hongguoduanju.com/")
    PlatformId.DOUYIN -> URI.create("https://www.douyin.com/series")
}

internal enum class EndpointResult(val label: String) {
    ANSWERED("官网已响应；尚未验证扫码登录。"),
    REDIRECT("官网返回跳转；未跟随，无法确认目标页面。"),
    REFUSED("官网未接受本次连通检查；不能据此判断登录状态。"),
    UNREACHABLE("未能连接官网。请检查电视网络后重试。");

    companion object {
        fun fromHttp(code: Int) = when (code) {
            in 200..299 -> ANSWERED
            in 300..399 -> REDIRECT
            else -> REFUSED
        }
    }
}

/** HEAD only: no page/QR/body is rendered, no redirects are followed, and no account data
 * is supplied or persisted. Status does not enter the viewer's authorization machinery. */
internal object OfficialEndpointProbe {
    fun check(platform: PlatformId): EndpointResult {
        val connection = try {
            officialEntry(platform).toURL().openConnection() as HttpsURLConnection
        } catch (_: IOException) { return EndpointResult.UNREACHABLE }
        return try {
            connection.apply {
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 4000
                readTimeout = 5000
                requestMethod = "HEAD"
            }
            EndpointResult.fromHttp(connection.responseCode)
        } catch (_: IOException) {
            EndpointResult.UNREACHABLE
        } finally {
            connection.disconnect()
        }
    }
}
