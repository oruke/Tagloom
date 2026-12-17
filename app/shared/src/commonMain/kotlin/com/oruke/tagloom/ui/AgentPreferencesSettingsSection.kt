package com.oruke.tagloom.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AiAgentPreferences
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.AiWebSearchProviderKind
import com.oruke.tagloom.core.ai.WorkspaceConfigValidator
import com.oruke.tagloom.platform.WorkspaceAgentConfigSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染「Agent 偏好」子页，采用分组设置行承载默认模型、检索范围、通用知识模式、联网搜索引擎、
 * 80% 自动压缩与单轮护栏配置。
 *
 * 布尔开关、默认模型、检索范围与搜索引擎切换改动后即时自动保存；数值与密钥字段提供显式保存确认。
 *
 * @param snapshot 当前脱敏配置快照。
 * @param controller Agent 设置异步控制器。
 * @param coroutineScope 宿主会话协程作用域。
 */
@Composable
internal fun AgentPreferencesSettingsSection(
    snapshot: WorkspaceAgentConfigSnapshot,
    controller: WorkspaceAgentSettingsController,
    coroutineScope: CoroutineScope,
) {
    val prefs = snapshot.config.preferences
    val enabledModels = snapshot.config.models.filter { it.enabled }

    var autoCompactPercentInput by remember(prefs) { mutableStateOf(prefs.autoCompactPercent.toString()) }
    var retainPercentInput by remember(prefs) { mutableStateOf(prefs.retainPercent.toString()) }
    var maxToolRoundsInput by remember(prefs) { mutableStateOf(prefs.maxToolRounds.toString()) }
    var maxNotesInput by remember(prefs) { mutableStateOf(prefs.maxNotes.toString()) }
    var maxBlocksInput by remember(prefs) { mutableStateOf(prefs.maxBlocks.toString()) }
    var webSearchBaseUrlInput by remember(prefs.webSearchBaseUrl) { mutableStateOf(prefs.webSearchBaseUrl.orEmpty()) }
    var webSearchApiKeyInput by remember { mutableStateOf("") }
    var revealWebSearchKey by remember { mutableStateOf(false) }
    var modelDropdownOpen by remember { mutableStateOf(false) }
    var titleModelDropdownOpen by remember { mutableStateOf(false) }

    val parsedAutoCompact = autoCompactPercentInput.toIntOrNull()
    val parsedRetain = retainPercentInput.toIntOrNull()
    val parsedToolRounds = maxToolRoundsInput.toIntOrNull()
    val parsedMaxNotes = maxNotesInput.toIntOrNull()
    val parsedMaxBlocks = maxBlocksInput.toIntOrNull()

    val isNumericValid = parsedAutoCompact != null && parsedAutoCompact in 50..95 &&
        parsedRetain != null && parsedRetain in 8..40 && parsedRetain < parsedAutoCompact &&
        parsedToolRounds != null && parsedToolRounds in 0..200 &&
        parsedMaxNotes != null && parsedMaxNotes in 1..100 &&
        parsedMaxBlocks != null && parsedMaxBlocks in 1..500

    val trimmedSearchBaseUrl = webSearchBaseUrlInput.trim()
    val isSearchBaseUrlValid = trimmedSearchBaseUrl.isEmpty() ||
        WorkspaceConfigValidator.isValidEndpointBaseUrl(trimmedSearchBaseUrl)

    fun saveImmediate(transform: (AiAgentPreferences) -> AiAgentPreferences) {
        coroutineScope.launch { controller.savePreferences(transform(prefs)) }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("agent_preferences_section"),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // 1. 默认行为与知识来源模式（即时自动保存）
        TagloomSettingsGroup(title = stringResource(Res.string.agent_tab_preferences)) {
            val selectedModelName = enabledModels.firstOrNull { it.id == prefs.defaultModelId }?.displayName
                ?: stringResource(Res.string.agent_pref_default_model_none)
            TagloomSettingRow(
                title = stringResource(Res.string.agent_pref_default_model_label),
                description = selectedModelName,
            ) {
                Box {
                    TagloomSecondaryButton(
                        text = "$selectedModelName ▾",
                        onClick = { modelDropdownOpen = true },
                        enabled = !snapshot.readOnly && !controller.busy,
                        modifier = Modifier.testTag("pref_default_model_dropdown"),
                    )
                    DropdownMenu(
                        expanded = modelDropdownOpen,
                        onDismissRequest = { modelDropdownOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.agent_pref_default_model_none)) },
                            onClick = {
                                modelDropdownOpen = false
                                saveImmediate { it.copy(defaultModelId = null) }
                            },
                            modifier = Modifier.testTag("pref_default_model_auto"),
                        )
                        enabledModels.forEach { model ->
                            DropdownMenuItem(
                                text = { Text(model.displayName) },
                                onClick = {
                                    modelDropdownOpen = false
                                    saveImmediate { it.copy(defaultModelId = model.id) }
                                },
                                modifier = Modifier.testTag("pref_default_model_${model.id}"),
                            )
                        }
                    }
                }
            }

            val selectedTitleModelName = enabledModels.firstOrNull { it.id == prefs.titleModelId }?.displayName
                ?: stringResource(Res.string.agent_pref_title_model_follow)
            TagloomSettingRow(
                title = stringResource(Res.string.agent_pref_title_model_label),
                description = selectedTitleModelName,
            ) {
                Box {
                    TagloomSecondaryButton(
                        text = "$selectedTitleModelName ▾",
                        onClick = { titleModelDropdownOpen = true },
                        enabled = !snapshot.readOnly && !controller.busy,
                        modifier = Modifier.testTag("pref_title_model_dropdown"),
                    )
                    DropdownMenu(
                        expanded = titleModelDropdownOpen,
                        onDismissRequest = { titleModelDropdownOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.agent_pref_title_model_follow)) },
                            onClick = {
                                titleModelDropdownOpen = false
                                saveImmediate { it.copy(titleModelId = null) }
                            },
                            modifier = Modifier.testTag("pref_title_model_follow"),
                        )
                        enabledModels.forEach { model ->
                            DropdownMenuItem(
                                text = { Text(model.displayName) },
                                onClick = {
                                    titleModelDropdownOpen = false
                                    saveImmediate { it.copy(titleModelId = model.id) }
                                },
                                modifier = Modifier.testTag("pref_title_model_${model.id}"),
                            )
                        }
                    }
                }
            }

            TagloomSettingRow(
                title = stringResource(Res.string.agent_pref_default_scope_label),
            ) {
                TagloomSegmentedControl(
                    options = listOf(
                        Triple(
                            AiRetrievalScope.CITED_ONLY,
                            stringResource(Res.string.agent_scope_referenced_only),
                            "pref_scope_cited_only",
                        ),
                        Triple(
                            AiRetrievalScope.ALL_NOTES,
                            stringResource(Res.string.agent_scope_all_notes),
                            "pref_scope_all_notes",
                        ),
                    ),
                    selected = prefs.defaultScope,
                    onSelect = { nextScope -> saveImmediate { it.copy(defaultScope = nextScope) } },
                    enabled = !snapshot.readOnly && !controller.busy,
                )
            }

            TagloomSettingRow(
                title = stringResource(Res.string.agent_pref_general_knowledge_title),
                description = stringResource(
                    if (prefs.allowGeneralKnowledge) {
                        Res.string.agent_pref_general_knowledge_on_desc
                    } else {
                        Res.string.agent_pref_general_knowledge_off_desc
                    },
                ),
            ) {
                Switch(
                    checked = prefs.allowGeneralKnowledge,
                    onCheckedChange = { checked -> saveImmediate { it.copy(allowGeneralKnowledge = checked) } },
                    enabled = !snapshot.readOnly && !controller.busy,
                    modifier = Modifier.testTag("pref_general_knowledge_switch"),
                )
            }

            TagloomSettingRow(
                title = stringResource(Res.string.agent_pref_auto_organize_save_title),
                description = stringResource(Res.string.agent_pref_auto_organize_save_desc),
                showDivider = false,
            ) {
                Switch(
                    checked = prefs.autoSuggestNoteOrganizeOnSave,
                    onCheckedChange = { checked ->
                        saveImmediate { it.copy(autoSuggestNoteOrganizeOnSave = checked) }
                    },
                    enabled = !snapshot.readOnly && !controller.busy,
                    modifier = Modifier.testTag("pref_auto_organize_save_switch"),
                )
            }
        }

        // 2. 统一联网搜索服务配置（支持内置免 Key 与 Tavily / Brave / SearXNG）
        TagloomSettingsGroup(
            title = stringResource(Res.string.agent_pref_web_search_section),
            subtitle = stringResource(Res.string.agent_pref_web_search_desc),
        ) {
            val needsExtraConfig = prefs.webSearchProvider != AiWebSearchProviderKind.BUILTIN_FREE
            TagloomSettingRow(
                title = stringResource(Res.string.agent_pref_web_search_provider_label),
                showDivider = needsExtraConfig,
            ) {
                TagloomSegmentedControl(
                    options = listOf(
                        Triple(
                            AiWebSearchProviderKind.BUILTIN_FREE,
                            stringResource(Res.string.agent_pref_web_provider_free),
                            "pref_web_provider_free",
                        ),
                        Triple(
                            AiWebSearchProviderKind.TAVILY,
                            stringResource(Res.string.agent_pref_web_provider_tavily),
                            "pref_web_provider_tavily",
                        ),
                        Triple(
                            AiWebSearchProviderKind.BRAVE,
                            stringResource(Res.string.agent_pref_web_provider_brave),
                            "pref_web_provider_brave",
                        ),
                        Triple(
                            AiWebSearchProviderKind.SEARXNG,
                            stringResource(Res.string.agent_pref_web_provider_searxng),
                            "pref_web_provider_searxng",
                        ),
                    ),
                    selected = prefs.webSearchProvider,
                    onSelect = { provider -> saveImmediate { it.copy(webSearchProvider = provider) } },
                    enabled = !snapshot.readOnly && !controller.busy,
                )
            }

            if (needsExtraConfig) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (prefs.webSearchProvider == AiWebSearchProviderKind.SEARXNG) {
                        TagloomCompactTextField(
                            value = webSearchBaseUrlInput,
                            onValueChange = { webSearchBaseUrlInput = it },
                            label = stringResource(Res.string.agent_pref_web_search_base_url_label),
                            placeholder = stringResource(Res.string.agent_pref_web_search_base_url_placeholder),
                            isError = !isSearchBaseUrlValid,
                            enabled = !snapshot.readOnly && !controller.busy,
                            fieldTestTag = "pref_web_search_base_url_input",
                        )
                    }
                    TagloomCompactTextField(
                        value = webSearchApiKeyInput,
                        onValueChange = { webSearchApiKeyInput = it },
                        label = stringResource(Res.string.agent_pref_web_search_api_key_label),
                        placeholder = stringResource(
                            if (snapshot.hasWebSearchApiKey) {
                                Res.string.agent_pref_web_search_api_key_saved
                            } else {
                                Res.string.agent_provider_api_key_placeholder
                            },
                        ),
                        secret = !revealWebSearchKey,
                        enabled = !snapshot.readOnly && !controller.busy,
                        fieldTestTag = "pref_web_search_api_key_input",
                        trailing = {
                            Text(
                                text = stringResource(
                                    if (revealWebSearchKey) Res.string.agent_provider_hide_key else Res.string.agent_provider_show_key,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { revealWebSearchKey = !revealWebSearchKey },
                            )
                        },
                    )
                    if (!snapshot.readOnly) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TagloomPrimaryButton(
                                text = stringResource(Res.string.agent_pref_web_search_api_key_save),
                                onClick = {
                                    coroutineScope.launch {
                                        if (prefs.webSearchProvider == AiWebSearchProviderKind.SEARXNG) {
                                            controller.savePreferences(
                                                prefs.copy(webSearchBaseUrl = trimmedSearchBaseUrl.ifEmpty { null }),
                                            )
                                        }
                                        if (webSearchApiKeyInput.isNotBlank()) {
                                            controller.saveWebSearchApiKey(webSearchApiKeyInput)
                                            webSearchApiKeyInput = ""
                                        }
                                    }
                                },
                                enabled = !controller.busy && isSearchBaseUrlValid &&
                                    (webSearchApiKeyInput.isNotBlank() ||
                                        (prefs.webSearchProvider == AiWebSearchProviderKind.SEARXNG &&
                                            trimmedSearchBaseUrl != prefs.webSearchBaseUrl.orEmpty())),
                                modifier = Modifier.testTag("pref_web_search_save_button"),
                            )
                            if (snapshot.hasWebSearchApiKey) {
                                TagloomSecondaryButton(
                                    text = stringResource(Res.string.agent_pref_web_search_api_key_clear),
                                    onClick = {
                                        coroutineScope.launch {
                                            controller.saveWebSearchApiKey("", clearSaved = true)
                                            webSearchApiKeyInput = ""
                                        }
                                    },
                                    enabled = !controller.busy,
                                    modifier = Modifier.testTag("pref_web_search_clear_key_button"),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. 自动压缩与单轮护栏
        TagloomSettingsGroup(
            title = stringResource(Res.string.agent_pref_auto_compact_title),
            subtitle = stringResource(Res.string.agent_pref_auto_compact_description),
        ) {
            TagloomSettingRow(
                title = stringResource(Res.string.agent_pref_auto_compact_title),
            ) {
                Switch(
                    checked = prefs.autoCompactEnabled,
                    onCheckedChange = { checked -> saveImmediate { it.copy(autoCompactEnabled = checked) } },
                    enabled = !snapshot.readOnly && !controller.busy,
                    modifier = Modifier.testTag("pref_auto_compact_switch"),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TagloomSegmentedControl(
                    options = listOf(70, 80, 85, 90).map { percent ->
                        Triple(percent, "$percent%", "pref_compact_chip_$percent")
                    },
                    selected = parsedAutoCompact ?: prefs.autoCompactPercent,
                    onSelect = { presetPercent ->
                        autoCompactPercentInput = presetPercent.toString()
                        val retain = parsedRetain?.takeIf { it in 8..40 && it < presetPercent } ?: prefs.retainPercent
                        saveImmediate { it.copy(autoCompactPercent = presetPercent, retainPercent = retain) }
                    },
                    enabled = !snapshot.readOnly && !controller.busy,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TagloomCompactTextField(
                        value = autoCompactPercentInput,
                        onValueChange = { autoCompactPercentInput = it.filter(Char::isDigit) },
                        label = stringResource(Res.string.agent_pref_auto_compact_percent_label),
                        enabled = !snapshot.readOnly && !controller.busy,
                        fieldTestTag = "pref_auto_compact_percent_input",
                        modifier = Modifier.weight(1f),
                    )
                    TagloomCompactTextField(
                        value = retainPercentInput,
                        onValueChange = { retainPercentInput = it.filter(Char::isDigit) },
                        label = stringResource(Res.string.agent_pref_retain_percent_label),
                        enabled = !snapshot.readOnly && !controller.busy,
                        fieldTestTag = "pref_retain_percent_input",
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TagloomCompactTextField(
                        value = maxToolRoundsInput,
                        onValueChange = { maxToolRoundsInput = it.filter(Char::isDigit) },
                        label = stringResource(Res.string.agent_pref_max_tool_rounds_label),
                        enabled = !snapshot.readOnly && !controller.busy,
                        fieldTestTag = "pref_max_tool_rounds_input",
                        modifier = Modifier.weight(1f),
                    )
                    TagloomCompactTextField(
                        value = maxNotesInput,
                        onValueChange = { maxNotesInput = it.filter(Char::isDigit) },
                        label = stringResource(Res.string.agent_pref_max_notes_label),
                        enabled = !snapshot.readOnly && !controller.busy,
                        fieldTestTag = "pref_max_notes_input",
                        modifier = Modifier.weight(1f),
                    )
                    TagloomCompactTextField(
                        value = maxBlocksInput,
                        onValueChange = { maxBlocksInput = it.filter(Char::isDigit) },
                        label = stringResource(Res.string.agent_pref_max_blocks_label),
                        enabled = !snapshot.readOnly && !controller.busy,
                        fieldTestTag = "pref_max_blocks_input",
                        modifier = Modifier.weight(1f),
                    )
                }

                if (!snapshot.readOnly) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TagloomPrimaryButton(
                            text = stringResource(Res.string.agent_pref_save),
                            onClick = {
                                val updated = prefs.copy(
                                    maxToolRounds = requireNotNull(parsedToolRounds),
                                    maxNotes = requireNotNull(parsedMaxNotes),
                                    maxBlocks = requireNotNull(parsedMaxBlocks),
                                    autoCompactPercent = requireNotNull(parsedAutoCompact),
                                    retainPercent = requireNotNull(parsedRetain),
                                )
                                coroutineScope.launch { controller.savePreferences(updated) }
                            },
                            enabled = !controller.busy && isNumericValid,
                            modifier = Modifier.testTag("pref_save_button"),
                        )
                    }
                }
            }
        }

        // 4. 记忆中心与可选 Embedding 语义向量检索配置
        AgentMemoryPreferencesSection(
            snapshot = snapshot,
            controller = controller,
            coroutineScope = coroutineScope,
        )
    }
}
