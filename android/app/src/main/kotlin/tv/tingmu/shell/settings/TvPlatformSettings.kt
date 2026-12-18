package tv.tingmu.shell.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import tv.tingmu.shell.PlatformId
import tv.tingmu.shell.ui.AdNotice
import tv.tingmu.shell.ui.Choice
import tv.tingmu.shell.ui.Label
import tv.tingmu.shell.ui.Muted
import tv.tingmu.shell.ui.Stage
import tv.tingmu.shell.ui.TvGuide

/** No credentials, sign-in action, runtime ad rules or approval logic in this screen. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvPlatformSettings(
    view: (PlatformId) -> PlatformSettingsView,
    onAdChange: (PlatformId, Boolean) -> Unit,
    onLogout: (PlatformId) -> Unit,
    onBack: () -> Unit
) {
    val back = remember { FocusRequester() }
    val ads = remember { List(2) { FocusRequester() } }
    val exits = remember { List(2) { FocusRequester() } }
    val states = PlatformId.entries.map(view)
    Stage { u ->
        Column(Modifier.offset(u.d(TvGuide.SIDE), u.d(80)).width(u.d(TvGuide.WIDTH - 2 * TvGuide.SIDE)),
            verticalArrangement = Arrangement.spacedBy(u.d(36))) {
            Label("平台设置", u.d(68), bold = true)
            Label("每个平台单独退出和管理广告屏蔽", u.d(34), Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(u.d(TvGuide.GAP))) {
                states.forEachIndexed { index, state ->
                    val other = 1 - index
                    val busy = state.exitPhase == ExitPhase.IN_PROGRESS
                    val otherBusy = states[other].exitPhase == ExitPhase.IN_PROGRESS
                    val panel = Color(0xFF123037)
                    Column(Modifier.width(u.d(TvGuide.CARD_WIDTH))
                        .height(u.d(560)).background(panel, RoundedCornerShape(u.d(TvGuide.RADIUS)))
                        .padding(u.d(38)), verticalArrangement = Arrangement.spacedBy(u.d(18))) {
                        Label(state.platform.label, u.d(50), bold = true)
                        Label(if (state.officialLoginShown) "已确认登录" else "未登录 · 已锁定", u.d(34), Muted)
                        val adLabel = if (state.adNotice == AdNotice.Unavailable)
                            "${state.adNotice.label}（开关已开启）" else state.adNotice.label
                        Label(adLabel, u.d(31), Muted)
                        Choice(if (state.adEnabled) "关闭广告屏蔽" else "开启广告屏蔽", u,
                            Modifier.focusRequester(ads[index]).focusProperties {
                                left = if (index == 0) FocusRequester.Cancel else ads[other]
                                right = if (index == 0) ads[other] else FocusRequester.Cancel
                                up = FocusRequester.Cancel
                                down = if (busy) back else exits[index]
                            }) { onAdChange(state.platform, !state.adEnabled) }
                        if (busy) {
                            Label("退出及清理中", u.d(34), Muted)
                        } else {
                            Choice(if (state.exitPhase == ExitPhase.FAILED) "重试退出" else "退出登录",
                                u, Modifier.focusRequester(exits[index]).focusProperties {
                                    val across = if (otherBusy) ads[other] else exits[other]
                                    left = if (index == 0) FocusRequester.Cancel else across
                                    right = if (index == 0) across else FocusRequester.Cancel
                                    up = ads[index]
                                    down = back
                                }) { onLogout(state.platform) }
                        }
                        if (state.adSaveFailed) Label("保存广告设置失败", u.d(28), Muted)
                        val exitNotice = when (state.exitPhase) {
                            ExitPhase.COMPLETE -> "已退出并清理本站数据"
                            ExitPhase.FAILED -> state.exitProblems.joinToString("、", postfix = "；仍锁定") {
                                when (it) {
                                    ExitProblem.OFFICIAL_LOGOUT -> "站点退出失败"
                                    ExitProblem.LOCAL_CLEANUP -> "本站清理失败"
                                    ExitProblem.PLAYBACK_STOP -> "停止播放失败"
                                }
                            }
                            else -> null
                        }
                        if (exitNotice != null) Label(exitNotice, u.d(29), Muted, lines = 2)
                    }
                }
            }
            Choice("返回", u, Modifier.focusRequester(back).focusProperties {
                up = if (states[0].exitPhase == ExitPhase.IN_PROGRESS) ads[0] else exits[0]
                down = FocusRequester.Cancel
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
            }, onBack)
        }
        LaunchedEffect(Unit) { back.requestFocus() }
        states.forEachIndexed { index, state ->
            LaunchedEffect(state.exitPhase) {
                if (state.exitPhase == ExitPhase.IN_PROGRESS) ads[index].requestFocus()
            }
        }
    }
    BackHandler(onBack = onBack)
}
