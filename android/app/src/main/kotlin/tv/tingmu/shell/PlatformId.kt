package tv.tingmu.shell

/** Closed set shared with later Shell, WatchGate and Viewer work. Not URLs or account IDs. */
enum class PlatformId(val id: String, val label: String) {
    HONGGUO("hongguo", "红果短剧"),
    DOUYIN("douyin", "抖音短剧")
}
