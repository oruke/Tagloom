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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/** 将稳定图标键映射到随应用打包的线性矢量，未识别的未来图标键保持原样保存。 */
internal data class SupertagIconChoice(
    /** 写入加密 schema 的稳定键。 */
    val key: String,
    /** 当前语言的可搜索名称。 */
    val label: StringResource,
    /** 与操作图标保持一致线宽的矢量资源。 */
    val drawable: DrawableResource,
)

/** 用户可明确选择的内置矢量目录，不依赖外部服务。 */
internal val supertagIcons = listOf(
    SupertagIconChoice("link", Res.string.link_type, Res.drawable.ic_link),
    SupertagIconChoice("memory", Res.string.memory_center_title, Res.drawable.ic_sparkle),
    SupertagIconChoice("task", Res.string.supertag_icon_task, Res.drawable.ic_task_check),
    SupertagIconChoice("meeting", Res.string.supertag_icon_meeting, Res.drawable.ic_meeting),
    SupertagIconChoice("bug", Res.string.supertag_icon_bug, Res.drawable.ic_bug),
    SupertagIconChoice("folder", Res.string.supertag_icon_folder, Res.drawable.ic_folder),
    SupertagIconChoice("book", Res.string.supertag_icon_book, Res.drawable.ic_book),
    SupertagIconChoice("code", Res.string.supertag_icon_code, Res.drawable.ic_code),
    SupertagIconChoice("briefcase", Res.string.supertag_icon_briefcase, Res.drawable.ic_briefcase),
    SupertagIconChoice("person", Res.string.supertag_icon_person, Res.drawable.ic_person),
    SupertagIconChoice("star", Res.string.supertag_icon_star, Res.drawable.ic_star),
    SupertagIconChoice("heart", Res.string.supertag_icon_heart, Res.drawable.ic_heart),
    SupertagIconChoice("bulb", Res.string.supertag_icon_bulb, Res.drawable.ic_bulb),
    SupertagIconChoice("calendar", Res.string.supertag_icon_calendar, Res.drawable.ic_calendar),
    SupertagIconChoice("flag", Res.string.supertag_icon_flag, Res.drawable.ic_flag),
)

/**
 * 只显示用户保存的图标，空值和未知键不自动分配语义图案。
 *
 * @param key 加密 schema 中的显式图标键。
 * @param modifier 图标布局和大小。
 * @param tint 图标着色；默认沿用主题主色，支持透传超级标签自定义主题色。
 */
@Composable
internal fun SupertagIcon(
    key: String?,
    modifier: Modifier = Modifier.size(22.dp),
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    supertagIcons.firstOrNull { it.key == key }?.let { choice ->
        Icon(
            painterResource(choice.drawable),
            contentDescription = null,
            modifier = modifier,
            tint = tint,
        )
    }
}

/**
 * 提供统一扁平细描边风格的可搜索图标选择器；点击仅修改当前表单草稿。
 *
 * @param selectedKey 当前草稿图标键。
 * @param onSelect 选择图标键或清空。
 * @param onDismiss 取消选择并返回编辑表单。
 */
@Composable
internal fun SupertagIconPicker(
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matching = supertagIcons.filter {
        it.key.contains(query, ignoreCase = true) || stringResource(it.label).contains(query, ignoreCase = true)
    }

    TagloomFlatDialog(
        title = stringResource(Res.string.supertag_icon_choose),
        onDismissRequest = onDismiss,
        maxWidth = 440.dp,
        actions = {
            TagloomSecondaryButton(
                text = stringResource(Res.string.supertag_icon_none),
                onClick = { onSelect(null) },
            )
            TagloomSecondaryButton(
                text = stringResource(Res.string.workspace_action_cancel),
                onClick = onDismiss,
            )
        },
    ) {
        TagloomFlatSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(Res.string.supertag_icon_search),
            modifier = Modifier.fillMaxWidth(),
            inputModifier = Modifier.testTag("supertag-icon-search"),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(56.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(matching, key = { it.key }) { choice ->
                val selected = selectedKey == choice.key
                val interaction = remember(choice.key) { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val label = stringResource(choice.label)
                TagloomTooltipBox(tooltip = label) {
                    Surface(
                        modifier = Modifier
                            .size(48.dp)
                            .hoverable(interaction)
                            .tagloomHandPointer()
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Button,
                                onClick = { onSelect(choice.key) },
                            )
                            .testTag("supertag-icon-${choice.key}"),
                        color = when {
                            selected -> MaterialTheme.colorScheme.primaryContainer
                            hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
                            else -> MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                        border = BorderStroke(
                            width = TagloomSurfaceTokens.HairlineBorderWidth,
                            color = if (selected) MaterialTheme.colorScheme.primary else tagloomSubtleDividerColor(),
                        ),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                painter = painterResource(choice.drawable),
                                contentDescription = label,
                                modifier = Modifier.size(20.dp),
                                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
        if (matching.isEmpty()) {
            Text(
                text = stringResource(Res.string.supertag_icon_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
