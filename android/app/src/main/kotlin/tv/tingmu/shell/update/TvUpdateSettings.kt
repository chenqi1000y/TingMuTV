package tv.tingmu.shell.update

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import tv.tingmu.shell.ui.Choice
import tv.tingmu.shell.ui.Label
import tv.tingmu.shell.ui.Muted
import tv.tingmu.shell.ui.Stage
import tv.tingmu.shell.ui.TvGuide

internal enum class UpdateAction(val label: String) {
    CHECK("检查更新"), RETRY("重新检查"), DOWNLOAD("下载更新"), LATER("稍后"),
    CANCEL("取消"), CONFIRM("前往系统确认安装"), BACK("返回设置")
}
internal enum class UpdateBusy { NONE, CHECKING, DOWNLOADING }

internal data class UpdateActionRequest(val action: UpdateAction, val approval: InstallApproval? = null)
internal data class UpdatePanel(
    val status: String, val detail: String, val actions: List<UpdateAction>,
    val approval: InstallApproval? = null
) {
    fun request(action: UpdateAction) = UpdateActionRequest(
        action, approval.takeIf { action == UpdateAction.CONFIRM || action == UpdateAction.CANCEL }
    )
}

internal fun updatePanel(state: UpdateState, busy: UpdateBusy = UpdateBusy.NONE): UpdatePanel {
    fun panel(status: String, detail: String = "", vararg choices: UpdateAction) =
        UpdatePanel(status, detail, choices.toList() + UpdateAction.BACK)
    fun details(notice: UpdateNotice) = "版本 ${notice.versionName} · ${notice.sizeBytes} 字节\n${notice.notes}"
    if (state == UpdateState.NotConfigured) return panel("更新服务尚未配置", "当前版本不会连接更新后台。")
    if (busy == UpdateBusy.DOWNLOADING) return panel("正在下载并校验", "可取消，保留当前版本。", UpdateAction.CANCEL)
    if (busy == UpdateBusy.CHECKING) return panel("正在检查更新")
    return when (state) {
        UpdateState.Idle -> panel("手动检查是否有新版", "", UpdateAction.CHECK)
        UpdateState.NotConfigured -> error("Handled above")
        UpdateState.Current -> panel("当前没有可用更新", "", UpdateAction.CHECK)
        is UpdateState.Offered -> panel("发现新版", details(state.notice), UpdateAction.LATER, UpdateAction.DOWNLOAD)
        is UpdateState.AwaitUser -> panel("安装包已校验", details(state.notice), UpdateAction.CANCEL, UpdateAction.CONFIRM)
            .copy(approval = state.approval)
        UpdateState.Deferred -> panel("已选择稍后更新", "", UpdateAction.CHECK)
        UpdateState.Cancelled -> panel("更新已取消", "当前版本保留。", UpdateAction.CHECK)
        UpdateState.AwaitRestart -> panel("等待系统安装结果", "重新打开应用后核对实际版本。")
        is UpdateState.Updated -> panel("已确认更新完成", "当前安装版本号：${state.version}", UpdateAction.CHECK)
        is UpdateState.Failed -> when (state.reason) {
            UpdateError.CLEANUP -> panel("临时文件清理失败", "本次已停止更新，等待清理完成。")
            else -> panel(when (state.reason) {
                UpdateError.CHECK -> "检查失败，请重试"
                UpdateError.RESPONSE -> "发布信息无效"
                UpdateError.INCOMPATIBLE -> "新版不兼容当前设备"
                UpdateError.DOWNLOAD -> "下载失败，请检查网络和剩余空间"
                UpdateError.VERIFY -> "安装包校验未通过"
                UpdateError.CHANGED -> "本机状态已改变，请重新检查"
                UpdateError.SYSTEM -> "系统未能确认安装"
                UpdateError.RESTART -> "未能确认升级结果"
                UpdateError.CLEANUP -> error("Handled above")
            }, "", UpdateAction.RETRY)
        }
    }
}

/** Pure settings subpage. No network, implicit install or access to credentials. Wire BACK to
 * the enclosing settings route. Dispatch actions on the serialized worker. Back queues the
 * cancellation bound to the displayed stage (or the active download token), then navigates.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvUpdateSettings(
    state: UpdateState, onAction: (UpdateActionRequest) -> Unit, onBack: () -> Unit,
    busy: UpdateBusy = UpdateBusy.NONE
) {
    val panel = updatePanel(state, busy)
    val requesters = remember(panel.approval) { UpdateAction.entries.associateWith { FocusRequester() } }
    val back = {
        when {
            UpdateAction.CANCEL in panel.actions -> onAction(panel.request(UpdateAction.CANCEL))
            UpdateAction.LATER in panel.actions -> onAction(panel.request(UpdateAction.LATER))
        }
        onBack()
    }
    Stage { u ->
        Column(Modifier.offset(u.d(TvGuide.SIDE), u.d(85)).width(u.d(TvGuide.WIDTH - 2 * TvGuide.SIDE)),
            verticalArrangement = Arrangement.spacedBy(u.d(28))) {
            Label("应用更新", u.d(68), bold = true)
            Label(panel.status, u.d(44))
            if (panel.detail.isNotEmpty()) Label(panel.detail, u.d(32), Muted, lines = 6)
            // Recreate the controls on a new approval, even for identical visible release notes.
            // It prevents a held button gesture on the old control approving a new stage.
            key(panel.approval) {
                Row(horizontalArrangement = Arrangement.spacedBy(u.d(24))) {
                    panel.actions.forEachIndexed { i, action ->
                        val request = panel.request(action)
                        Choice(action.label, u, Modifier.focusRequester(requesters.getValue(action)).focusProperties {
                            left = panel.actions.getOrNull(i - 1)?.let(requesters::getValue) ?: FocusRequester.Cancel
                            right = panel.actions.getOrNull(i + 1)?.let(requesters::getValue) ?: FocusRequester.Cancel
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                        }) {
                            if (action == UpdateAction.BACK) back() else onAction(request)
                        }
                    }
                }
            }
        }
        // Offer: focus "later"; verified file: focus "cancel". Never preselect an install.
        LaunchedEffect(panel.actions, panel.approval) { requesters.getValue(panel.actions.first()).requestFocus() }
    }
    BackHandler(onBack = back)
}
