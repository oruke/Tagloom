package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import com.oruke.tagloom.core.markdown.MarkdownImportOptions
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
import com.oruke.tagloom.core.workspace.PresetNoteTypeBundle
import com.oruke.tagloom.core.workspace.PresetNoteTypeLabels
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 按当前界面语言返回仍保持按需启用的 5 个系统推荐预置笔记类型完整定义包
 * （项目、会议纪要、技术方案、问题排查、书影音；其余 4 个高频类型已升级为默认启用的系统内置类型）。
 *
 * @return 本地化后的可选推荐预置类型列表。
 */
@Composable
internal fun rememberLocalizedPresetBundles(): List<PresetNoteTypeBundle> {
    val localeTag = stringResource(Res.string.preset_note_types_locale)
    return remember(localeTag) {
        val labels = if (localeTag.startsWith("zh", ignoreCase = true)) {
            PresetNoteTypeLabels()
        } else {
            PresetNoteTypeLabels.english()
        }
        BuiltinNoteTypePolicy.optionalPresetCatalog(labels)
    }
}

/**
 * 解析当前用户生效时区下的本地日期（`YYYY-MM-DD`）与当前 UTC ISO-8601 时间戳，
 * 供「日记」与「会议纪要」新建时自动填充日期时间初始值。
 *
 * @param dateTimeController 设备日期时间控制器；预览模式可为空。
 * @return `(localDate, isoTimestamp)` 二元组。
 */
internal fun resolveCurrentLocalDateAndIso(
    dateTimeController: DateTimeSettingsController?,
): Pair<String?, String?> {
    if (dateTimeController == null) return null to null
    val platform = dateTimeController.environment.platform
    val parts = platform.currentCivilParts(dateTimeController.preferences, dateTimeController.system)
    val localDate = buildString {
        append(parts.year.toString().padStart(4, '0'))
        append('-')
        append(parts.month.toString().padStart(2, '0'))
        append('-')
        append(parts.day.toString().padStart(2, '0'))
    }
    return localDate to platform.currentTimestamp()
}

/**
 * 将超级标签的模板块列表导出为便于用户快速查看与微调的干净 Markdown 文本。
 *
 * @param templateBlocks 类型定义中保存的模板块列表。
 * @return 标准 Markdown 文本；模板为空时返回空串。
 */
internal fun exportTemplateBlocksToMarkdown(templateBlocks: List<Block>): String {
    val active = templateBlocks.filterNot(Block::deleted)
    if (active.isEmpty()) return ""
    return MarkdownCodec.export(
        note = Note(title = "", directTagIds = emptyList(), blocks = active),
        mode = MarkdownExportMode.STANDARD,
    ).markdown.trimEnd()
}

/**
 * 将用户在类型编辑器中编写的 Markdown 模板文本解析为规范化权威 [Block] 列表。
 *
 * @param markdown 模板 Markdown 原文；空白时表示清空模板。
 * @param importedAt 导入时间戳，仅用于可能出现的扩展元数据。
 * @param idFactory 为每个模板块生成稳定不透明 ID 的工厂。
 * @return 规范化后的模板块列表。
 */
internal fun parseTemplateMarkdownToBlocks(
    markdown: String,
    importedAt: String,
    idFactory: (Int) -> BlockId,
): List<Block> {
    if (markdown.isBlank()) return emptyList()
    return MarkdownCodec.import(
        markdown = markdown,
        options = MarkdownImportOptions(
            defaultTitle = "template",
            firstHeadingAsTitle = false,
            importedAt = importedAt,
            blockIdFactory = idFactory,
        ),
    ).note.blocks.filterNot(Block::deleted)
}

/**
 * 在「笔记类型」管理页的「推荐预置类型」分区中渲染单个未启用预置类型的紧凑扁平卡片。
 *
 * 展示彩色图标徽章、名称、模板标记、一句话用途、绑定属性预览芯片及一键「启用」操作按钮。
 *
 * @param bundle 待展示的预置类型定义包。
 * @param busy 控制器当前是否正在执行持久化事务。
 * @param enabling 当前是否正是此卡片在执行启用。
 * @param onEnable 点击「启用」回调。
 * @param modifier 外部布局修饰符。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SupertagPresetShowcaseCard(
    bundle: PresetNoteTypeBundle,
    busy: Boolean,
    enabling: Boolean,
    onEnable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tag = bundle.tag
    val hasColor = TagloomColorPalette.swatchFor(tag.colorToken) != null
    val chipColors = resolveTagloomChipColors(tag.colorToken)
    val interaction = remember(tag.id) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .hoverable(interaction)
            .testTag("supertag-preset-card-${tag.id.value}"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
        border = BorderStroke(
            width = TagloomSurfaceTokens.HairlineBorderWidth,
            color = if (hovered) MaterialTheme.colorScheme.outline else tagloomPanelBorderColor(),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                        .background(
                            if (hasColor) chipColors.container else MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    SupertagIcon(
                        key = tag.iconKey,
                        modifier = Modifier.size(16.dp),
                        tint = if (hasColor) chipColors.content else MaterialTheme.colorScheme.primary,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = tag.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (tag.templateBlocks.isNotEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(4.dp),
                            ) {
                                Text(
                                    text = stringResource(Res.string.supertag_preset_template_badge),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Text(
                        text = bundle.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val btnInteraction = remember(tag.id) { MutableInteractionSource() }
                val btnHovered by btnInteraction.collectIsHoveredAsState()
                val btnBg by animateFlatInteractiveSurfaceColor(
                    hovered = btnHovered,
                    restingColor = MaterialTheme.colorScheme.surface,
                )
                Surface(
                    modifier = Modifier
                        .hoverable(btnInteraction)
                        .tagloomHandPointer(!busy)
                        .clickable(
                            interactionSource = btnInteraction,
                            indication = null,
                            enabled = !busy,
                            role = Role.Button,
                            onClick = onEnable,
                        )
                        .testTag("supertag-preset-enable-${tag.id.value}"),
                    color = btnBg,
                    contentColor = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                    border = BorderStroke(
                        width = TagloomSurfaceTokens.HairlineBorderWidth,
                        color = if (btnHovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Text(
                        text = stringResource(
                            if (enabling) Res.string.supertag_preset_enabling else Res.string.supertag_preset_enable,
                        ),
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (bundle.properties.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    bundle.properties.forEach { property ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(5.dp),
                            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, tagloomSubtleDividerColor()),
                        ) {
                            Text(
                                text = property.name,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 在「笔记类型」编辑页渲染正文模板维护区，支持基于 Markdown 实时查看、编辑与清空 `templateBlocks`。
 *
 * @param markdown 当前表单中的模板 Markdown 文本。
 * @param onMarkdownChange 文本变化回调。
 * @param parsedBlockCount 当前草稿可解析出的模板块数量。
 * @param readOnly 根 Note 类型时为只读态。
 * @param enabled 表单当前是否允许编辑。
 */
@Composable
internal fun SupertagTemplateEditorSection(
    markdown: String,
    onMarkdownChange: (String) -> Unit,
    parsedBlockCount: Int,
    readOnly: Boolean,
    enabled: Boolean,
) {
    var focused by remember { mutableStateOf(false) }
    TagloomFlatSectionCard(
        title = stringResource(Res.string.supertag_template_title),
        subtitle = stringResource(Res.string.supertag_template_hint),
        trailing = {
            Text(
                text = if (parsedBlockCount > 0) {
                    stringResource(Res.string.supertag_template_block_count, parsedBlockCount)
                } else {
                    stringResource(Res.string.supertag_template_empty)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("supertag-template-count"),
            )
            if (!readOnly && markdown.isNotBlank()) {
                val clearInteraction = remember { MutableInteractionSource() }
                val clearHovered by clearInteraction.collectIsHoveredAsState()
                val clearBg by animateFlatInteractiveSurfaceColor(hovered = clearHovered && enabled)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(clearBg)
                        .hoverable(clearInteraction)
                        .tagloomHandPointer(enabled)
                        .clickable(
                            interactionSource = clearInteraction,
                            indication = null,
                            enabled = enabled,
                            role = Role.Button,
                            onClick = { onMarkdownChange("") },
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .testTag("supertag-template-clear"),
                ) {
                    Text(
                        text = stringResource(Res.string.supertag_template_clear),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = if (enabled && !readOnly) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
            border = BorderStroke(
                width = if (focused) 1.25.dp else TagloomSurfaceTokens.HairlineBorderWidth,
                color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
            ),
        ) {
            BasicTextField(
                value = markdown,
                onValueChange = onMarkdownChange,
                enabled = enabled && !readOnly,
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 112.dp, max = 260.dp)
                    .onFocusChanged { focused = it.isFocused }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("supertag-template-input"),
                decorationBox = { innerTextField ->
                    Box(Modifier.fillMaxWidth()) {
                        if (markdown.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.supertag_template_placeholder),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
    }
}
