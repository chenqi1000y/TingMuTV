package tv.tingmu.shell.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import tv.tingmu.shell.PlatformId

enum class LoginNotice(val text: String) {
    Waiting("等待扫码"), PhoneConfirmation("请在手机上确认"), Expired("二维码已过期"),
    Rejected("手机端已拒绝"), Offline("网络不可用"), Unsupported("当前设备暂不支持扫码登录"),
    ProviderNotConnected("厅幕 TV 尚未接通红果官方扫码")
}

data class TvPanelAction(val label: String, val onClick: () -> Unit)

/** Status is provided by the caller. This view never reads or synthesizes a login signal.
 * The unmodified official region is the single child of its box; controls never cover it.
 */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun TvLoginFrame(platform: PlatformId, instructions: String, notice: LoginNotice,
                 onRetry: () -> Unit, onBack: () -> Unit,
                 secondaryAction: TvPanelAction? = null,
                 title: String = "扫码登录${platform.label}", retryLabel: String = "刷新",
                 focusSecondaryInitially: Boolean = false, region: @Composable () -> Unit) {
    val back = remember { FocusRequester() }
    val secondary = remember { FocusRequester() }
    val toSecondary = if (secondaryAction == null) Modifier else Modifier.focusProperties { down = secondary }
    Stage { u ->
        Column(Modifier.offset(u.d(TvGuide.SIDE), u.d(TvGuide.TITLE_Y)).width(u.d(800)),
            verticalArrangement = Arrangement.spacedBy(u.d(28))) {
            Label(title, u.d(58), bold = true)
            Label(instructions, u.d(33), Muted, lines = 3)
            Label(notice.text, u.d(40), Mint)
            Row(horizontalArrangement = Arrangement.spacedBy(u.d(24))) {
                Choice(retryLabel, u, toSecondary, onRetry)
                Choice("返回", u, Modifier.focusRequester(back).then(toSecondary), onBack)
            }
            secondaryAction?.let {
                Choice(it.label, u, Modifier.focusRequester(secondary).focusProperties { up = back }, it.onClick)
            }
        }
        Box(Modifier.offset(u.d(1100), u.d(216)).size(u.d(TvGuide.LOGIN_REGION)),
            contentAlignment = Alignment.Center) { region() }
        LaunchedEffect(Unit) {
            if (focusSecondaryInitially && secondaryAction != null) secondary.requestFocus()
            else back.requestFocus()
        }
    }
}

/** A reusable message surface, no navigation or settings persistence inside the component. */
@Composable
fun TvNoticePanel(title: String, description: String, action: String,
                  onAction: () -> Unit, onBack: () -> Unit,
                  secondaryAction: TvPanelAction? = null, backLabel: String = "返回") {
    val back = remember { FocusRequester() }
    Stage { u ->
        Column(Modifier.align(Alignment.Center).width(u.d(1312))
            .background(Color(0xFF123037), RoundedCornerShape(u.d(32)))
            .padding(u.d(64)), verticalArrangement = Arrangement.spacedBy(u.d(28))) {
            Label(title, u.d(58), bold = true)
            Label(description, u.d(35), Muted, lines = 4)
            Row(horizontalArrangement = Arrangement.spacedBy(u.d(24))) {
                Choice(action, u, onClick = onAction)
                secondaryAction?.let { Choice(it.label, u, onClick = it.onClick) }
                Choice(backLabel, u, Modifier.focusRequester(back), onBack)
            }
        }
        LaunchedEffect(Unit) { back.requestFocus() }
    }
}
