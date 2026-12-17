package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_error_turn_auth
import tagloom.app.shared.generated.resources.agent_error_turn_failed
import tagloom.app.shared.generated.resources.agent_error_turn_invalid_request
import tagloom.app.shared.generated.resources.agent_error_turn_network
import tagloom.app.shared.generated.resources.agent_error_turn_network_dns
import tagloom.app.shared.generated.resources.agent_error_turn_network_refused
import tagloom.app.shared.generated.resources.agent_error_turn_network_reset
import tagloom.app.shared.generated.resources.agent_error_turn_network_tls
import tagloom.app.shared.generated.resources.agent_error_turn_not_found
import tagloom.app.shared.generated.resources.agent_error_turn_protocol
import tagloom.app.shared.generated.resources.agent_error_turn_rate_limit
import tagloom.app.shared.generated.resources.agent_error_turn_server
import tagloom.app.shared.generated.resources.agent_error_turn_server_503
import tagloom.app.shared.generated.resources.agent_error_turn_server_gateway
import tagloom.app.shared.generated.resources.agent_error_turn_timeout
import tagloom.app.shared.generated.resources.agent_error_turn_timeout_connect
import tagloom.app.shared.generated.resources.agent_error_turn_timeout_first_byte
import tagloom.app.shared.generated.resources.agent_error_turn_timeout_stream
import tagloom.app.shared.generated.resources.agent_msg_action_retry
import tagloom.app.shared.generated.resources.agent_msg_action_withdraw
import tagloom.app.shared.generated.resources.agent_retry_reason_429
import tagloom.app.shared.generated.resources.agent_retry_reason_502
import tagloom.app.shared.generated.resources.agent_retry_reason_503
import tagloom.app.shared.generated.resources.agent_retry_reason_504
import tagloom.app.shared.generated.resources.agent_retry_reason_network
import tagloom.app.shared.generated.resources.agent_retry_reason_timeout
import tagloom.app.shared.generated.resources.agent_turn_error_continue_hint
import tagloom.app.shared.generated.resources.ic_arrow_back
import tagloom.app.shared.generated.resources.ic_refresh

/**
 * 将脱敏后的「错误大类:诊断码」字符串解析为面向用户的精细化中文/英文说明文本，统一供顶部错误横幅与内联失败卡片复用。
 *
 * @param errorCode 归一化脱敏错误编码（如 `server:http_503_UNAVAILABLE`、`timeout:first_byte_timeout`）。
 * @return 可直接展示给用户的完整脱敏错误提示。
 */
@Composable
internal fun formatLocalizedAgentError(errorCode: String): String {
    val category = errorCode.substringBefore(':')
    val detailTag = errorCode.substringAfter(':', "").takeIf { it.isNotBlank() && it != "turn_failed" }
    val detailLower = detailTag.orEmpty().lowercase()
    val baseMessage = when (category) {
        "auth" -> stringResource(Res.string.agent_error_turn_auth)
        "rate_limit" -> stringResource(Res.string.agent_error_turn_rate_limit)
        "invalid_request" -> stringResource(Res.string.agent_error_turn_invalid_request)
        "not_found" -> stringResource(Res.string.agent_error_turn_not_found)
        "server" -> when {
            detailLower.contains("503") -> stringResource(Res.string.agent_error_turn_server_503)
            detailLower.contains("502") || detailLower.contains("504") ->
                stringResource(Res.string.agent_error_turn_server_gateway)
            else -> stringResource(Res.string.agent_error_turn_server)
        }
        "timeout" -> when (detailLower) {
            "connect_timeout" -> stringResource(Res.string.agent_error_turn_timeout_connect)
            "first_byte_timeout" -> stringResource(Res.string.agent_error_turn_timeout_first_byte)
            "stream_read_timeout" -> stringResource(Res.string.agent_error_turn_timeout_stream)
            else -> stringResource(Res.string.agent_error_turn_timeout)
        }
        "network" -> when (detailLower) {
            "dns_unresolved" -> stringResource(Res.string.agent_error_turn_network_dns)
            "tls_handshake_failed" -> stringResource(Res.string.agent_error_turn_network_tls)
            "connection_refused" -> stringResource(Res.string.agent_error_turn_network_refused)
            "connection_reset" -> stringResource(Res.string.agent_error_turn_network_reset)
            else -> stringResource(Res.string.agent_error_turn_network)
        }
        "protocol" -> stringResource(Res.string.agent_error_turn_protocol)
        else -> stringResource(Res.string.agent_error_turn_failed)
    }
    return if (detailTag != null) "$baseMessage ($detailTag)" else baseMessage
}

/**
 * 将首字前自动重试触发原因诊断码解析为简短的本地化原因短语。
 *
 * @param reasonCode 脱敏原因码（如 `http_503_UNAVAILABLE`、`connect_timeout`、`connection_reset`）。
 * @return 简短原因短语（如 `上游繁忙（503）`、`请求超时`）。
 */
@Composable
internal fun formatLocalizedRetryReason(reasonCode: String?): String {
    val lower = reasonCode.orEmpty().lowercase()
    return when {
        lower.contains("503") -> stringResource(Res.string.agent_retry_reason_503)
        lower.contains("429") -> stringResource(Res.string.agent_retry_reason_429)
        lower.contains("502") -> stringResource(Res.string.agent_retry_reason_502)
        lower.contains("504") -> stringResource(Res.string.agent_retry_reason_504)
        lower.contains("timeout") -> stringResource(Res.string.agent_retry_reason_timeout)
        else -> stringResource(Res.string.agent_retry_reason_network)
    }
}

/**
 * 渲染持久化在中断助手消息卡片内的脱敏失败说明卡片；当该消息属于会话最后一轮时直接内联展示「重试」与「撤回」按钮。
 *
 * @param messageId 助手消息稳定 ID。
 * @param errorCode 脱敏错误编码。
 * @param isLastTurn 是否为会话最后一轮（仅最后一轮开放重试与撤回操作）。
 * @param actionsEnabled 当前是否空闲允许点击重试或撤回。
 * @param onRetry 点击「重试」（撤回本轮改动并按当前模型重发）回调。
 * @param onWithdraw 点击「撤回」（移除本轮并回滚直写改动）回调。
 */
@Composable
internal fun AgentInlineTurnErrorCard(
    messageId: String,
    errorCode: String,
    isLastTurn: Boolean,
    actionsEnabled: Boolean,
    onRetry: (() -> Unit)?,
    onWithdraw: (() -> Unit)?,
) {
    val message = formatLocalizedAgentError(errorCode)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-msg-error-card-$messageId"),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.52f),
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            if (isLastTurn) {
                Text(
                    text = stringResource(Res.string.agent_turn_error_continue_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.82f),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onRetry != null) {
                        OutlinedButton(
                            onClick = onRetry,
                            enabled = actionsEnabled,
                            modifier = Modifier.height(30.dp).testTag("agent-msg-error-retry-$messageId"),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_refresh),
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(Res.string.agent_msg_action_retry),
                                modifier = Modifier.padding(start = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    if (onWithdraw != null) {
                        TextButton(
                            onClick = onWithdraw,
                            enabled = actionsEnabled,
                            modifier = Modifier.height(30.dp).testTag("agent-msg-error-withdraw-$messageId"),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_arrow_back),
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = stringResource(Res.string.agent_msg_action_withdraw),
                                modifier = Modifier.padding(start = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
