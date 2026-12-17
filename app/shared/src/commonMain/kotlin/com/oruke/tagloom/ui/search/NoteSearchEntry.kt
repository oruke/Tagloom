package com.oruke.tagloom.ui.search

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.ui.EDITOR_TOP_BAR_ICON_SIZE
import com.oruke.tagloom.ui.EditorTopBarIconButton
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.editor_find_action
import tagloom.app.shared.generated.resources.editor_find_tooltip
import tagloom.app.shared.generated.resources.ic_search

/**
 * 用单一放大镜打开当前笔记查找，复用顶栏统一图标按钮规范，悬停或长按时在下方说明操作与快捷键。
 *
 * @param active 当前笔记的查找栏是否已打开。
 * @param onClick 打开或重新聚焦当前笔记的查找栏。
 * @param modifier 搜索入口的布局与浮层锚点修饰符。
 */
@Composable
internal fun NoteSearchEntry(
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EditorTopBarIconButton(
        tooltip = stringResource(Res.string.editor_find_tooltip),
        contentDescription = stringResource(Res.string.editor_find_action),
        active = active,
        activeContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        activeContentColor = MaterialTheme.colorScheme.primary,
        onClick = onClick,
        modifier = modifier.testTag("note-search-entry"),
    ) { tint ->
        Icon(
            painter = painterResource(Res.drawable.ic_search),
            contentDescription = null,
            modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
            tint = tint,
        )
    }
}
