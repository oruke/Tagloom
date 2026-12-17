package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.theme.LocalAppearanceSettings
import com.oruke.tagloom.theme.ThemeMode
import com.oruke.tagloom.time.DateDisplayFormat
import com.oruke.tagloom.time.DateTimePreferences
import com.oruke.tagloom.time.DisplayHourCycle
import com.oruke.tagloom.time.isValidDateDisplayPattern
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染设置中心的「外观与通用」面板，统一承载本机深浅色主题切换与日期时间显示偏好。
 */
@Composable
internal fun GeneralAppearanceSettingsPane() {
    val appearanceController = LocalAppearanceSettings.current
    val dateTimeController = currentDateTimeSettings()
    val scope = rememberCoroutineScope()
    val datePrefs = dateTimeController.preferences
    val systemDate = dateTimeController.system

    var zonePickerOpen by remember { mutableStateOf(false) }
    var customPattern by remember(datePrefs.customDatePattern) { mutableStateOf(datePrefs.customDatePattern) }
    val patternValid = customPattern.isValidDateDisplayPattern()
    val dateEnabled = dateTimeController.loaded && !dateTimeController.saving
    val previewPreferences = if (datePrefs.dateFormat == DateDisplayFormat.CUSTOM && patternValid) {
        datePrefs.copy(customDatePattern = customPattern)
    } else {
        datePrefs
    }

    LaunchedEffect(Unit) {
        dateTimeController.refreshSystem()
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("settings-general-pane"),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        val hasCustomPanelWidths = appearanceController.preferences.sidebarWidthDp != null ||
            appearanceController.preferences.companionWidthDp != null ||
            appearanceController.preferences.hubDiffWidthDp != null
        TagloomSettingsGroup(
            title = stringResource(Res.string.settings_appearance_title),
            subtitle = stringResource(Res.string.settings_appearance_description),
            trailing = {
                TextButton(
                    onClick = { scope.launch { appearanceController.resetPanelWidths() } },
                    enabled = hasCustomPanelWidths,
                    modifier = Modifier.testTag("appearance-reset-panel-widths"),
                ) {
                    Text(
                        stringResource(Res.string.settings_layout_reset_button),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            },
        ) {
            TagloomSettingRow(
                title = stringResource(Res.string.settings_appearance_mode_label),
                description = stringResource(
                    when (appearanceController.preferences.themeMode) {
                        ThemeMode.SYSTEM -> Res.string.settings_theme_system
                        ThemeMode.LIGHT -> Res.string.settings_theme_light
                        ThemeMode.DARK -> Res.string.settings_theme_dark
                    },
                ),
                showDivider = true,
            ) {
                TagloomSegmentedControl(
                    options = listOf(
                        Triple(ThemeMode.SYSTEM, stringResource(Res.string.settings_theme_system), "theme_mode_system"),
                        Triple(ThemeMode.LIGHT, stringResource(Res.string.settings_theme_light), "theme_mode_light"),
                        Triple(ThemeMode.DARK, stringResource(Res.string.settings_theme_dark), "theme_mode_dark"),
                    ),
                    selected = appearanceController.preferences.themeMode,
                    onSelect = { mode -> scope.launch { appearanceController.setThemeMode(mode) } },
                )
            }
            val fullWidth = appearanceController.preferences.editorFullWidth
            TagloomSettingRow(
                title = stringResource(Res.string.settings_editor_width_label),
                description = stringResource(
                    if (fullWidth) Res.string.settings_editor_width_wide_desc
                    else Res.string.settings_editor_width_standard_desc,
                ),
                showDivider = false,
            ) {
                TagloomSegmentedControl(
                    options = listOf(
                        Triple(false, stringResource(Res.string.editor_width_standard), "editor_width_mode_standard"),
                        Triple(true, stringResource(Res.string.editor_width_wide), "editor_width_mode_wide"),
                    ),
                    selected = fullWidth,
                    onSelect = { wide -> scope.launch { appearanceController.setEditorFullWidth(wide) } },
                )
            }
        }

        if (dateTimeController.failed) {
            TagloomInlineBanner(
                text = stringResource(Res.string.datetime_save_failed),
                isError = true,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        TagloomSettingsGroup(
            title = stringResource(Res.string.datetime_title),
            subtitle = stringResource(Res.string.datetime_description),
            trailing = {
                TextButton(
                    onClick = {
                        scope.launch {
                            if (dateTimeController.save(DateTimePreferences())) {
                                customPattern = dateTimeController.preferences.customDatePattern
                            }
                        }
                    },
                    enabled = dateEnabled,
                    modifier = Modifier.testTag("datetime-reset"),
                ) {
                    Text(stringResource(Res.string.datetime_reset), style = MaterialTheme.typography.labelMedium)
                }
            },
        ) {
            // 实时格式预览条
            Surface(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(Res.string.datetime_preview),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = dateTimeController.environment.platform.format(
                                dateTimeController.previewTimestamp,
                                false,
                                previewPreferences,
                                systemDate,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("datetime-preview"),
                        )
                    }
                    TagloomMetaPill(text = datePrefs.zoneId ?: systemDate.zoneId)
                }
            }

            TagloomSettingRow(
                title = stringResource(Res.string.datetime_zone),
                description = datePrefs.zoneId ?: stringResource(Res.string.datetime_system_value, systemDate.zoneId),
            ) {
                TagloomSecondaryButton(
                    text = stringResource(Res.string.datetime_configure),
                    onClick = { zonePickerOpen = true },
                    enabled = dateEnabled,
                    modifier = Modifier.testTag("datetime-zone"),
                )
            }

            TagloomSettingRow(
                title = stringResource(Res.string.datetime_date_format),
                description = datePrefs.dateFormat.localizedLabel(),
            ) {
                CompactEnumDropdown(
                    selected = datePrefs.dateFormat,
                    options = DateDisplayFormat.entries.map { it to it.localizedLabel() },
                    enabled = dateEnabled,
                    testTag = "datetime-date-format",
                    onSelect = { next -> scope.launch { dateTimeController.save(datePrefs.copy(dateFormat = next)) } },
                )
            }

            if (datePrefs.dateFormat == DateDisplayFormat.CUSTOM) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TagloomCompactTextField(
                        value = customPattern,
                        onValueChange = { customPattern = it },
                        label = stringResource(Res.string.datetime_custom_pattern),
                        supportingText = stringResource(
                            if (patternValid) Res.string.datetime_pattern_hint else Res.string.datetime_pattern_invalid,
                        ),
                        isError = !patternValid,
                        enabled = dateEnabled,
                        fieldTestTag = "datetime-custom-pattern",
                        modifier = Modifier.weight(1f),
                    )
                    TagloomPrimaryButton(
                        text = stringResource(Res.string.editor_action_apply),
                        onClick = {
                            scope.launch { dateTimeController.save(datePrefs.copy(customDatePattern = customPattern)) }
                        },
                        enabled = dateEnabled && patternValid && customPattern != datePrefs.customDatePattern,
                        modifier = Modifier.testTag("datetime-apply-pattern"),
                    )
                }
            }

            TagloomSettingRow(
                title = stringResource(Res.string.datetime_hour_cycle),
                description = stringResource(Res.string.datetime_date_only_hint),
                showDivider = false,
            ) {
                CompactEnumDropdown(
                    selected = datePrefs.hourCycle,
                    options = DisplayHourCycle.entries.map { it to it.localizedLabel() },
                    enabled = dateEnabled,
                    testTag = "datetime-hour-cycle",
                    onSelect = { next -> scope.launch { dateTimeController.save(datePrefs.copy(hourCycle = next)) } },
                )
            }
        }
    }

    if (zonePickerOpen) {
        DateTimeZonePicker(dateTimeController, onDismiss = { zonePickerOpen = false }) { zone ->
            zonePickerOpen = false
            scope.launch { dateTimeController.save(datePrefs.copy(zoneId = zone)) }
        }
    }
}

/**
 * 渲染设置行右侧使用的紧凑下拉菜单选择器。
 *
 * @param T 枚举选项类型。
 * @param selected 当前选中项。
 * @param options 候选项与展示文本。
 * @param enabled 是否允许切换。
 * @param testTag 自动化测试定位标识。
 * @param onSelect 选中回调。
 */
@Composable
private fun <T> CompactEnumDropdown(
    selected: T,
    options: List<Pair<T, String>>,
    enabled: Boolean,
    testTag: String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val currentLabel = options.firstOrNull { it.first == selected }?.second.orEmpty()
    Box {
        TagloomSecondaryButton(
            text = "$currentLabel ▾",
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.testTag(testTag),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (option, label) ->
                DropdownMenuItem(
                    text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/**
 * 返回日期显示格式对应的本地化标签。
 *
 * @return 本地化日期格式文案。
 */
@Composable
private fun DateDisplayFormat.localizedLabel(): String = stringResource(
    when (this) {
        DateDisplayFormat.SYSTEM -> Res.string.datetime_system
        DateDisplayFormat.ISO -> Res.string.datetime_date_iso
        DateDisplayFormat.DAY_FIRST -> Res.string.datetime_date_day_first
        DateDisplayFormat.MONTH_FIRST -> Res.string.datetime_date_month_first
        DateDisplayFormat.CUSTOM -> Res.string.datetime_date_custom
    },
)

/**
 * 返回小时制选项对应的本地化标签。
 *
 * @return 本地化时间制文案。
 */
@Composable
private fun DisplayHourCycle.localizedLabel(): String = stringResource(
    when (this) {
        DisplayHourCycle.SYSTEM -> Res.string.datetime_system
        DisplayHourCycle.TWELVE -> Res.string.datetime_hour_12
        DisplayHourCycle.TWENTY_FOUR -> Res.string.datetime_hour_24
    },
)
