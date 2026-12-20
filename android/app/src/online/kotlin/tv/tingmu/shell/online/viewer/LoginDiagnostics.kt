package tv.tingmu.shell.online.viewer

/** No exception messages, Android IDs, user agents, page text, URLs or storage are reported. */
internal data class LoginEngine(
    val packageId: String?, val version: String?, val profile: Boolean?, val mute: Boolean?
) {
    private fun flag(value: Boolean?) = when (value) { true -> "有"; false -> "无"; null -> "未知" }
    val summary: String get() {
        val name = packageId?.takeIf { it.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) }?.take(60) ?: "未知"
        val number = version?.let { Regex("^[0-9]+(?:\\.[0-9]+){0,5}").find(it)?.value }?.take(32) ?: "未知"
        return "WebView $name $number · 隔离 ${flag(profile)} · 静音 ${flag(mute)}"
    }

    fun requireSupported() {
        if (profile != true || mute != true) throw LoginSetupFailure(
            "H2-能力：无法确认安全隔离或静音。请通过设备系统更新 WebView，再重试。\n$summary"
        )
    }

    fun <T> during(stage: String, action: () -> T): T = try {
        action()
    } catch (e: LoginSetupFailure) {
        throw e
    } catch (e: RuntimeException) {
        throw LoginSetupFailure("H2-$stage：${loginErrorKind(e)}。可重新打开。\n$summary")
    } catch (e: LinkageError) {
        throw LoginSetupFailure("H2-$stage：${loginErrorKind(e)}。请检查系统 WebView。\n$summary")
    }
}

internal class LoginSetupFailure(val safeReport: String) : IllegalStateException(safeReport)

internal fun loginErrorKind(e: Throwable): String = when (e) {
    is java.net.UnknownHostException -> "域名解析失败"
    is javax.net.ssl.SSLException -> "安全连接失败"
    is java.io.InterruptedIOException -> "请求超时或中断"
    is java.net.ConnectException -> "无法连接"
    is java.io.IOException -> "网络读取失败"
    is SecurityException -> "系统权限限制"
    is UnsupportedOperationException -> "内核不支持此操作"
    is IllegalStateException -> "内核状态异常"
    is LinkageError -> "WebView 组件不兼容"
    else -> "内核操作失败"
}

/** Missing metadata is not evidence of a missing provider. Feature probes are independent. */
internal fun <T> probeEnginePart(read: () -> T): T? = try { read() }
catch (_: RuntimeException) { null }
catch (_: LinkageError) { null }
