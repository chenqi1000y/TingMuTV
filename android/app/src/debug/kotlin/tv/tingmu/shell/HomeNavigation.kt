package tv.tingmu.shell

/** Offline navigation only. None of these destinations is a content or media page. */
internal enum class HomePage { Cards, Settings, PlatformSettings, LoginFromCards, LoginFromSettings, ExitConfirm }

internal class HomeNavigation private constructor(val page: HomePage, val shell: DemoShell) {
    val platform get() = shell.selected

    companion object {
        // Restore only the closed-set card ID, never a route, attempt or account state.
        fun open(lastCardId: String? = null): HomeNavigation {
            val platform = PlatformId.entries.find { it.id == lastCardId } ?: PlatformId.HONGGUO
            return HomeNavigation(HomePage.Cards, DemoShell.coldStart().select(platform))
        }
    }

    fun focus(id: PlatformId) = if (page == HomePage.Cards && id != platform)
        HomeNavigation(page, shell.select(id)) else this

    fun choose(id: PlatformId) = if (page == HomePage.Cards)
        HomeNavigation(HomePage.LoginFromCards, shell.leaveForeground().select(id)) else this

    fun settings() = if (page == HomePage.Cards)
        HomeNavigation(HomePage.Settings, shell.leaveForeground()) else this

    fun platformSettings() = if (page == HomePage.Settings)
        HomeNavigation(HomePage.PlatformSettings, shell) else this

    fun previewLogin() = if (page == HomePage.Settings)
        HomeNavigation(HomePage.LoginFromSettings, shell) else this

    val atLogin get() = page == HomePage.LoginFromCards || page == HomePage.LoginFromSettings
    fun retry() = if (atLogin) HomeNavigation(page, shell.start()) else this
    fun complete(attempt: DemoAttempt) = if (atLogin)
        HomeNavigation(page, shell.finish(attempt)) else this

    fun back() = HomeNavigation(when (page) {
        HomePage.Cards -> HomePage.ExitConfirm
        HomePage.LoginFromSettings, HomePage.PlatformSettings -> HomePage.Settings
        HomePage.Settings, HomePage.LoginFromCards, HomePage.ExitConfirm -> HomePage.Cards
    }, shell.leaveForeground())

    fun background() = HomeNavigation(HomePage.Cards, shell.leaveForeground())
}
