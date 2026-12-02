package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.platform.WorkspaceStorageMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染设置中心的「同步与备份」面板，整合本地/服务器同步模式、冲突审阅与密文备份导出。
 *
 * @param workspace 当前已解锁工作区控制器。
 * @param scope 宿主协程作用域。
 * @param onBackup 导出当前确认点加密 ZIP 备份的回调。
 */
@Composable
internal fun SyncAndBackupSettingsPane(
    workspace: WorkspaceUiController,
    scope: CoroutineScope,
    onBackup: () -> Unit,
) {
    val controller = workspace.serverRecovery
    var address by remember { mutableStateOf("") }
    var bootstrap by remember { mutableStateOf("") }
    var recoveryKey by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf(WorkspaceStorageMode.LOCAL) }
    val status = controller.status
    val needsKey = status == null || status.requiresRecoveryKey

    LaunchedEffect(controller) {
        if (controller.available) controller.refresh()
    }
    LaunchedEffect(status) {
        status?.let { address = it.serverUrl }
    }
    LaunchedEffect(controller.loaded, status?.mode) {
        if (controller.loaded) {
            selectedMode = status?.mode ?: WorkspaceStorageMode.LOCAL
        }
    }
    LaunchedEffect(controller.published) {
        if (controller.published) {
            bootstrap = ""
            recoveryKey = ""
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("settings-sync-pane"),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (controller.available) {
            TagloomSettingsGroup(
                title = stringResource(Res.string.workspace_mode_title),
                subtitle = stringResource(Res.string.workspace_mode_settings_description),
            ) {
                if (workspace.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (controller.loaded) {
                    TagloomSettingRow(
                        title = stringResource(Res.string.workspace_mode_title),
                        description = stringResource(
                            if (selectedMode == WorkspaceStorageMode.LOCAL) {
                                Res.string.workspace_mode_local_description
                            } else {
                                Res.string.workspace_mode_server_description
                            },
                        ),
                        showDivider = selectedMode == WorkspaceStorageMode.SERVER,
                    ) {
                        TagloomSegmentedControl(
                            options = listOf(
                                Triple(
                                    WorkspaceStorageMode.LOCAL,
                                    stringResource(Res.string.workspace_mode_local),
                                    "workspace-mode-local",
                                ),
                                Triple(
                                    WorkspaceStorageMode.SERVER,
                                    stringResource(Res.string.workspace_mode_server),
                                    "workspace-mode-server",
                                ),
                            ),
                            selected = selectedMode,
                            enabled = !workspace.busy,
                            onSelect = { mode ->
                                if (mode == WorkspaceStorageMode.SERVER || status?.mode != WorkspaceStorageMode.SERVER) {
                                    selectedMode = mode
                                } else {
                                    scope.launch {
                                        controller.useLocalMode()
                                        selectedMode = controller.status?.mode ?: WorkspaceStorageMode.LOCAL
                                    }
                                }
                            },
                        )
                    }

                    if (selectedMode == WorkspaceStorageMode.SERVER) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TagloomCompactTextField(
                                value = address,
                                onValueChange = { address = it },
                                label = stringResource(Res.string.server_recovery_address),
                                supportingText = stringResource(Res.string.server_recovery_address_hint),
                                enabled = !workspace.busy,
                                readOnly = status?.registered == true,
                                fieldTestTag = "server-recovery-address",
                            )
                            status?.uploadedAt?.let { time ->
                                Text(
                                    text = stringResource(
                                        Res.string.server_recovery_uploaded_at,
                                        currentDateTimeSettings().format(time),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (status?.registered != true) {
                                TagloomCompactTextField(
                                    value = bootstrap,
                                    onValueChange = { bootstrap = it },
                                    label = stringResource(Res.string.server_recovery_bootstrap),
                                    supportingText = stringResource(Res.string.server_recovery_bootstrap_hint),
                                    enabled = !workspace.busy,
                                    secret = true,
                                    fieldTestTag = "server-recovery-bootstrap",
                                )
                            }
                            if (needsKey) {
                                if (status?.requiresRecoveryKey == true && status.registered) {
                                    TagloomInlineBanner(text = stringResource(Res.string.server_recovery_key_rotated))
                                }
                                TagloomCompactTextField(
                                    value = recoveryKey,
                                    onValueChange = { recoveryKey = it },
                                    label = stringResource(Res.string.workspace_access_recovery_key_label),
                                    enabled = !workspace.busy,
                                    secret = true,
                                    singleLine = false,
                                    fieldTestTag = "server-recovery-key",
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                TagloomPrimaryButton(
                                    text = stringResource(
                                        if (status?.mode == WorkspaceStorageMode.SERVER) {
                                            Res.string.server_recovery_update
                                        } else {
                                            Res.string.workspace_mode_enable_server
                                        },
                                    ),
                                    onClick = { scope.launch { controller.publish(address, bootstrap, recoveryKey) } },
                                    enabled = !workspace.busy && !controller.updating &&
                                        address.isNotBlank() && (!needsKey || recoveryKey.isNotBlank()),
                                    modifier = Modifier.testTag("server-recovery-publish"),
                                )
                                if (status?.mode == WorkspaceStorageMode.SERVER) {
                                    Text(
                                        text = stringResource(
                                            when {
                                                controller.updating -> Res.string.workspace_mode_updating
                                                status.pendingChanges -> Res.string.workspace_mode_pending
                                                else -> Res.string.workspace_mode_automatic_enabled
                                            },
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                } else if (!workspace.busy) {
                    Row(Modifier.padding(16.dp)) {
                        TagloomSecondaryButton(
                            text = stringResource(Res.string.server_recovery_retry),
                            onClick = { scope.launch { controller.refresh() } },
                        )
                    }
                }
            }

            if (controller.published && selectedMode == WorkspaceStorageMode.SERVER) {
                TagloomInlineBanner(text = stringResource(Res.string.server_recovery_success))
            }
            controller.errorCode?.let { code ->
                SurfaceErrorWrap { ServerRecoveryError(code) }
            }
            if (controller.loaded && status?.registered == true) {
                SyncConflictPanel(controller, scope, !workspace.busy)
            }
        }

        TagloomSettingsGroup(
            title = stringResource(Res.string.workspace_settings_data_section),
        ) {
            TagloomSettingRow(
                title = stringResource(Res.string.workspace_settings_backup_title),
                description = stringResource(Res.string.workspace_settings_backup_description),
                showDivider = false,
            ) {
                TagloomSecondaryButton(
                    text = stringResource(Res.string.workspace_backup_create),
                    onClick = onBackup,
                    enabled = !workspace.busy,
                )
            }
        }
    }
}

/**
 * 渲染设置中心的「安全与隐私」面板，统一管理本机 PIN、工作区锁定与主密钥轮换。
 *
 * @param requiresPin 当前设备是否已启用 PIN。
 * @param busy 是否存在进行中的工作区操作。
 * @param onManagePin 打开 PIN 管理对话框。
 * @param onRotateMasterKey 打开主密钥轮换对话框。
 * @param onLock 立即锁定工作区。
 */
@Composable
internal fun SecuritySettingsPane(
    requiresPin: Boolean,
    busy: Boolean,
    onManagePin: () -> Unit,
    onRotateMasterKey: () -> Unit,
    onLock: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("settings-security-pane"),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        TagloomSettingsGroup(
            title = stringResource(Res.string.workspace_settings_device_section),
        ) {
            TagloomSettingRow(
                title = stringResource(Res.string.workspace_access_pin_label),
                description = stringResource(
                    if (requiresPin) Res.string.workspace_settings_pin_enabled else Res.string.workspace_settings_pin_disabled,
                ),
            ) {
                TagloomSecondaryButton(
                    text = stringResource(
                        if (requiresPin) Res.string.workspace_settings_manage_pin else Res.string.workspace_pin_enable_confirm,
                    ),
                    onClick = onManagePin,
                    enabled = !busy,
                )
            }
            TagloomSettingRow(
                title = stringResource(Res.string.workspace_lock),
                description = stringResource(Res.string.workspace_settings_lock_description),
                showDivider = false,
            ) {
                TagloomSecondaryButton(
                    text = stringResource(Res.string.workspace_lock),
                    onClick = onLock,
                    enabled = !busy,
                )
            }
        }

        TagloomSettingsGroup(
            title = stringResource(Res.string.settings_security_keys_section),
        ) {
            TagloomSettingRow(
                title = stringResource(Res.string.workspace_settings_master_key_title),
                description = stringResource(Res.string.workspace_settings_master_key_description),
                showDivider = false,
            ) {
                TagloomSecondaryButton(
                    text = stringResource(Res.string.workspace_menu_rotate_master_key),
                    onClick = onRotateMasterKey,
                    enabled = !busy,
                )
            }
        }
    }
}

/**
 * 为既有同步错误组件提供统一的轻量提示外框。
 *
 * @param content 内部错误文案内容。
 */
@Composable
private fun SurfaceErrorWrap(content: @Composable () -> Unit) {
    TagloomHairlineCard(containerColor = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(12.dp)) {
            content()
        }
    }
}
