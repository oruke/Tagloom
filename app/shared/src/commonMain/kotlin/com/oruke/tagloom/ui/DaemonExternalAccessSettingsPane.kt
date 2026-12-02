package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.platform.WorkspaceDaemonConfigUpdate
import com.oruke.tagloom.platform.WorkspaceDaemonManagementGateway
import com.oruke.tagloom.platform.WorkspaceDaemonStatus
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrant
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreateRequest
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreated
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染桌面设置中心的「外部接入与记忆服务」分区。
 *
 * 用于查看 `tagloom-daemon` 运行态与 Streamable HTTP `/mcp` 地址、签发与吊销持久化 Agent Token、
 * 复制开箱即用的 MCP 客户端 JSON 配置以及维护远程反代 Host 白名单与后台同步间隔。
 */
@Composable
internal fun DaemonExternalAccessSettingsPane(
    gateway: WorkspaceDaemonManagementGateway,
    coroutineScope: CoroutineScope,
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var status by remember { mutableStateOf<WorkspaceDaemonStatus?>(null) }
    var grants by remember { mutableStateOf<List<WorkspaceExternalAgentGrant>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var createdGrant by remember { mutableStateOf<WorkspaceExternalAgentGrantCreated?>(null) }

    var labelInput by remember { mutableStateOf("claude-code-win") }
    var scopesInput by remember { mutableStateOf("") }
    var trustedDirectWrite by remember { mutableStateOf(true) }
    var allowedHostsInput by remember { mutableStateOf("") }
    var syncIntervalInput by remember { mutableStateOf("60") }

    val savedNoticeText = stringResource(Res.string.daemon_saved_notice)
    val copiedText = stringResource(Res.string.daemon_status_copied)

    suspend fun refresh() {
        busy = true
        try {
            val loadedStatus = gateway.status()
            status = loadedStatus
            allowedHostsInput = loadedStatus.allowedHosts.joinToString(", ")
            syncIntervalInput = loadedStatus.autoSyncIntervalSeconds.toString()
            grants = gateway.listGrants()
        } catch (err: Throwable) {
            notice = err.message ?: "daemon_unavailable"
        } finally {
            busy = false
        }
    }

    LaunchedEffect(gateway) { refresh() }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("daemon_external_access_pane"),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        notice?.let { msg ->
            TagloomInlineBanner(text = msg)
        }

        // 1. Daemon 状态与 MCP 接入地址
        TagloomSettingsGroup(title = stringResource(Res.string.daemon_status_section)) {
            val s = status
            if (s != null) {
                TagloomSettingRow(
                    title = stringResource(Res.string.daemon_status_mcp_url),
                    description = "${s.streamableMcpUrl}  ·  " + stringResource(Res.string.daemon_status_running, s.pid),
                    showDivider = false,
                ) {
                    TagloomSecondaryButton(
                        text = stringResource(Res.string.daemon_status_copy),
                        onClick = {
                            clipboard.setText(AnnotatedString(s.streamableMcpUrl))
                            notice = copiedText
                        },
                        enabled = !busy,
                    )
                }
            }
        }

        // 2. 持久化可撤销 Agent Token 管理
        TagloomSettingsGroup(
            title = stringResource(Res.string.daemon_tokens_section),
            subtitle = stringResource(Res.string.daemon_tokens_desc),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TagloomCompactTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    label = stringResource(Res.string.daemon_token_label),
                    placeholder = stringResource(Res.string.daemon_token_label_placeholder),
                    enabled = !busy,
                    fieldTestTag = "daemon_token_label_input",
                    modifier = Modifier.fillMaxWidth(),
                )
                TagloomCompactTextField(
                    value = scopesInput,
                    onValueChange = { scopesInput = it },
                    label = stringResource(Res.string.daemon_token_scopes_label),
                    enabled = !busy,
                    fieldTestTag = "daemon_token_scopes_input",
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            TagloomSettingRow(
                title = stringResource(Res.string.daemon_token_direct_write_title),
                description = stringResource(Res.string.daemon_token_direct_write_desc),
            ) {
                Switch(
                    checked = trustedDirectWrite,
                    onCheckedChange = { trustedDirectWrite = it },
                    enabled = !busy,
                    modifier = Modifier.testTag("daemon_token_direct_write_switch"),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TagloomPrimaryButton(
                    text = stringResource(Res.string.daemon_token_issue_button),
                    onClick = {
                        coroutineScope.launch {
                            busy = true
                            try {
                                val parsedScopes = scopesInput.split(',', '，')
                                    .map(String::trim)
                                    .filter(String::isNotEmpty)
                                    .toSet()
                                    .takeIf { it.isNotEmpty() }
                                createdGrant = gateway.createGrant(
                                    WorkspaceExternalAgentGrantCreateRequest(
                                        label = labelInput.trim().ifEmpty { "external-agent" },
                                        trustedDirectWrite = trustedDirectWrite,
                                        allowedScopes = parsedScopes,
                                        persistent = true,
                                    ),
                                )
                                grants = gateway.listGrants()
                            } catch (err: Throwable) {
                                notice = err.message ?: "grant_failed"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy && labelInput.isNotBlank(),
                    modifier = Modifier.testTag("daemon_token_issue_button"),
                )
            }

            createdGrant?.let { fresh ->
                val mcpSnippet = buildMcpHttpSnippet(fresh.streamableMcpUrl, fresh.token)
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(Res.string.daemon_token_created_banner),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            fresh.token,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TagloomSecondaryButton(
                                text = stringResource(Res.string.daemon_status_copy),
                                onClick = {
                                    clipboard.setText(AnnotatedString(fresh.token))
                                    notice = copiedText
                                },
                            )
                            TagloomPrimaryButton(
                                text = stringResource(Res.string.daemon_token_copy_mcp_json),
                                onClick = {
                                    clipboard.setText(AnnotatedString(mcpSnippet))
                                    notice = copiedText
                                },
                            )
                        }
                    }
                }
            }

            if (grants.isEmpty()) {
                Text(
                    stringResource(Res.string.daemon_token_empty),
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                grants.forEachIndexed { idx, grant ->
                    val scopeLabel = grant.allowedScopes?.joinToString(", ") ?: "全域互通"
                    val writeLabel = if (grant.trustedDirectWrite) "受信任直写" else "需审批"
                    TagloomSettingRow(
                        title = grant.label,
                        description = "$writeLabel · 作用域: $scopeLabel · ${grant.createdAt.take(19)}",
                        showDivider = idx != grants.lastIndex,
                    ) {
                        TagloomSecondaryButton(
                            text = stringResource(Res.string.daemon_token_revoke),
                            onClick = {
                                coroutineScope.launch {
                                    busy = true
                                    try {
                                        gateway.revokeGrant(grant.principalId)
                                        grants = gateway.listGrants()
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.testTag("daemon_revoke_${grant.principalId}"),
                        )
                    }
                }
            }
        }

        // 3. 远程反代 Host 白名单与后台自动双向同步配置
        TagloomSettingsGroup(title = stringResource(Res.string.daemon_network_section)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TagloomCompactTextField(
                    value = allowedHostsInput,
                    onValueChange = { allowedHostsInput = it },
                    label = stringResource(Res.string.daemon_allowed_hosts_label),
                    placeholder = stringResource(Res.string.daemon_allowed_hosts_placeholder),
                    enabled = !busy,
                    fieldTestTag = "daemon_allowed_hosts_input",
                    modifier = Modifier.fillMaxWidth(),
                )
                TagloomCompactTextField(
                    value = syncIntervalInput,
                    onValueChange = { syncIntervalInput = it.filter(Char::isDigit) },
                    label = stringResource(Res.string.daemon_sync_interval_label),
                    enabled = !busy,
                    fieldTestTag = "daemon_sync_interval_input",
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TagloomPrimaryButton(
                        text = stringResource(Res.string.daemon_save_network_button),
                        onClick = {
                            val currentStatus = status ?: return@TagloomPrimaryButton
                            val interval = syncIntervalInput.toIntOrNull()?.coerceIn(0, 86_400) ?: 60
                            val hosts = allowedHostsInput.split(',', '，')
                                .map(String::trim)
                                .filter(String::isNotEmpty)
                                .distinct()
                            coroutineScope.launch {
                                busy = true
                                try {
                                    status = gateway.updateConfig(
                                        WorkspaceDaemonConfigUpdate(
                                            port = currentStatus.port,
                                            bindHost = currentStatus.bindHost,
                                            allowedHosts = hosts,
                                            allowHttpsOrigins = true,
                                            autoSyncIntervalSeconds = interval,
                                        ),
                                    )
                                    notice = savedNoticeText
                                } catch (err: Throwable) {
                                    notice = err.message ?: "save_failed"
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy && status != null,
                        modifier = Modifier.testTag("daemon_save_network_button"),
                    )
                }
            }
        }
    }
}

/** 构造开箱即用的 Streamable HTTP MCP 客户端配置片段。 */
private fun buildMcpHttpSnippet(url: String, token: String): String = """
{
  "mcpServers": {
    "tagloom-memory": {
      "type": "http",
      "url": "$url",
      "headers": {
        "Authorization": "Bearer $token"
      }
    }
  }
}
""".trimIndent()
