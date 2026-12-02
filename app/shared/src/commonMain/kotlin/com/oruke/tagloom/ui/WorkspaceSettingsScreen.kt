package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 标识设置中心左侧导航的一级分类。
 */
internal enum class SettingsCategory {
    /** 外观主题与日期时间等本机通用偏好。 */
    GENERAL,

    /** AI 服务商、模型目录与 Agent 压缩运行偏好。 */
    AI,

    /** 桌面常驻 `tagloom-daemon`、外部 Agent 持久化 Token 与远程 MCP 接入管理。 */
    EXTERNAL_ACCESS,

    /** 本地/服务器同步模式、冲突恢复与密文备份。 */
    SYNC,

    /** 本机 PIN 码、锁屏与主密钥轮换。 */
    SECURITY,
}

/**
 * 渲染侧栏和窄屏共用的设置导航按钮。
 *
 * @param selected 当前是否位于设置页面。
 * @param onClick 打开设置页面。
 * @param modifier 外部尺寸与留白。
 */
@Composable
internal fun WorkspaceSettingsEntry(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier.semantics { this.selected = selected }.testTag("workspace-settings-entry"),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_settings),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            Text(
                text = stringResource(Res.string.workspace_settings_title),
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

/**
 * 渲染 Notion / Obsidian / Linear 风格设置中心：
 * 桌面宽屏（`>= 760.dp`）以居中大模态双栏浮层呈现（左分类导航 + 右内容详情，支持 `Esc` 或遮罩关闭）；
 * 窄屏自动切换为全屏分组列表与下钻详情，保证双端原生顺滑体验。
 *
 * @param controller 已解锁工作区主控制器。
 * @param coroutineScope 宿主会话协程作用域。
 * @param initialCategory 打开设置时默认定位的分类。
 * @param onDismiss 关闭设置中心并返回笔记。
 * @param onManagePin 打开 PIN 管理对话框。
 * @param onBackup 创建密文 ZIP 备份。
 * @param onRotateMasterKey 打开主密钥轮换对话框。
 * @param onLock 锁定工作区。
 */
@Composable
internal fun WorkspaceSettingsCenterModal(
    controller: WorkspaceUiController,
    coroutineScope: CoroutineScope,
    initialCategory: SettingsCategory = SettingsCategory.GENERAL,
    onDismiss: () -> Unit,
    onManagePin: () -> Unit,
    onBackup: () -> Unit,
    onRotateMasterKey: () -> Unit,
    onLock: () -> Unit,
) {
    val availableCategories = remember(controller.agentSettings.available, controller.gateway.daemonManagement != null) {
        buildList {
            add(SettingsCategory.GENERAL)
            if (controller.agentSettings.available) add(SettingsCategory.AI)
            if (controller.gateway.daemonManagement != null) add(SettingsCategory.EXTERNAL_ACCESS)
            add(SettingsCategory.SYNC)
            add(SettingsCategory.SECURITY)
        }
    }
    var selectedCategory by remember(initialCategory, availableCategories) {
        mutableStateOf(if (initialCategory in availableCategories) initialCategory else SettingsCategory.GENERAL)
    }
    var compactShowingDetail by remember(initialCategory) {
        mutableStateOf(initialCategory != SettingsCategory.GENERAL)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .testTag("workspace-settings-modal"),
    ) {
        val isDesktopModal = maxWidth >= 760.dp
        if (isDesktopModal) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                // 半透明遮罩作为平级底层节点，避免嵌套 clickable 劫持弹窗内按钮与导航项点击
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                )
                Surface(
                    modifier = Modifier
                        .widthIn(max = 1_040.dp)
                        .fillMaxWidth(0.90f)
                        .heightIn(max = 760.dp)
                        .fillMaxHeight(0.86f)
                        .pointerInput(Unit) { detectTapGestures { } },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 16.dp,
                ) {
                    Row(Modifier.fillMaxSize()) {
                        SettingsNavSidebar(
                            categories = availableCategories,
                            selected = selectedCategory,
                            onSelect = { selectedCategory = it },
                            modifier = Modifier.width(204.dp).fillMaxHeight(),
                        )
                        VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                        SettingsCategoryDetailHost(
                            category = selectedCategory,
                            controller = controller,
                            coroutineScope = coroutineScope,
                            showBackButton = false,
                            onBack = onDismiss,
                            onClose = onDismiss,
                            onManagePin = onManagePin,
                            onBackup = onBackup,
                            onRotateMasterKey = onRotateMasterKey,
                            onLock = onLock,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }
        } else {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface,
            ) {
                if (!compactShowingDetail) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.size(34.dp).testTag("settings_close_button"),
                            ) {
                                Icon(
                                    painterResource(Res.drawable.ic_arrow_back),
                                    contentDescription = stringResource(Res.string.workspace_settings_back),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(Res.string.workspace_settings_title),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TagloomHairlineCard {
                                availableCategories.forEachIndexed { index, category ->
                                    CompactCategoryRow(
                                        category = category,
                                        showDivider = index != availableCategories.lastIndex,
                                        onClick = {
                                            selectedCategory = category
                                            compactShowingDetail = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    SettingsCategoryDetailHost(
                        category = selectedCategory,
                        controller = controller,
                        coroutineScope = coroutineScope,
                        showBackButton = true,
                        onBack = { compactShowingDetail = false },
                        onClose = onDismiss,
                        onManagePin = onManagePin,
                        onBackup = onBackup,
                        onRotateMasterKey = onRotateMasterKey,
                        onLock = onLock,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/**
 * 渲染桌面设置模态窗左侧分类导航栏。
 *
 * @param categories 当前平台可用的分类列表。
 * @param selected 当前高亮分类。
 * @param onSelect 切换分类回调。
 * @param modifier 外部尺寸修饰符。
 */
@Composable
private fun SettingsNavSidebar(
    categories: List<SettingsCategory>,
    selected: SettingsCategory,
    onSelect: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(Res.string.workspace_settings_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
        categories.forEach { category ->
            val isSelected = category == selected
            val navTag = when (category) {
                SettingsCategory.GENERAL -> "settings_nav_general"
                SettingsCategory.AI -> "settings_open_agent"
                SettingsCategory.EXTERNAL_ACCESS -> "settings_nav_external_access"
                SettingsCategory.SYNC -> "settings_nav_sync"
                SettingsCategory.SECURITY -> "settings_nav_security"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    )
                    .clickable(role = Role.Tab) { onSelect(category) }
                    .semantics { this.selected = isSelected }
                    .testTag(navTag)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Icon(
                    painter = painterResource(category.iconResource()),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Text(
                    text = category.localizedTitle(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
            }
        }
    }
}

/**
 * 渲染窄屏设置首页的一级分类入口行。
 *
 * @param category 目标分类。
 * @param showDivider 是否绘制行底分隔线。
 * @param onClick 下钻点击回调。
 */
@Composable
private fun CompactCategoryRow(
    category: SettingsCategory,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    val navTag = when (category) {
        SettingsCategory.GENERAL -> "settings_nav_general"
        SettingsCategory.AI -> "settings_open_agent"
        SettingsCategory.EXTERNAL_ACCESS -> "settings_nav_external_access"
        SettingsCategory.SYNC -> "settings_nav_sync"
        SettingsCategory.SECURITY -> "settings_nav_security"
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .testTag(navTag)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(category.iconResource()),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = category.localizedTitle(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "›",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

/**
 * 承载当前选中分类的顶部标题栏与内容滚动区。
 *
 * @param category 当前展示分类。
 * @param controller 工作区控制器。
 * @param coroutineScope 宿主协程作用域。
 * @param showBackButton 窄屏模式下是否显示返回列表按钮。
 * @param onBack 窄屏返回回调。
 * @param onClose 关闭整个设置中心回调。
 * @param onManagePin 管理 PIN 回调。
 * @param onBackup 导出加密备份回调。
 * @param onRotateMasterKey 轮换主密钥回调。
 * @param onLock 锁定工作区回调。
 * @param modifier 外部布局修饰符。
 */
@Composable
private fun SettingsCategoryDetailHost(
    category: SettingsCategory,
    controller: WorkspaceUiController,
    coroutineScope: CoroutineScope,
    showBackButton: Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onManagePin: () -> Unit,
    onBackup: () -> Unit,
    onRotateMasterKey: () -> Unit,
    onLock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.background(MaterialTheme.colorScheme.surface)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showBackButton) {
                IconButton(onClick = onBack, modifier = Modifier.size(30.dp)) {
                    Icon(
                        painterResource(Res.drawable.ic_arrow_back),
                        contentDescription = stringResource(Res.string.workspace_settings_back),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = category.localizedTitle(),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(30.dp).testTag("settings_close_button"),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.settings_close),
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
        if (controller.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        if (category == SettingsCategory.AI) {
            // AI 与模型面板内含独立左栏服务商列表与右栏滚动区，铺满可用高度以获得最佳 Cherry Studio 体验。
            AgentSettingsScreen(
                controller = controller.agentSettings,
                coroutineScope = coroutineScope,
                onBack = onClose,
                embeddedInModal = true,
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                controller.statusMessage?.let { message ->
                    TagloomInlineBanner(
                        text = message.localizedText(),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                when (category) {
                    SettingsCategory.GENERAL -> GeneralAppearanceSettingsPane()
                    SettingsCategory.EXTERNAL_ACCESS -> controller.gateway.daemonManagement?.let { daemonGw ->
                        DaemonExternalAccessSettingsPane(daemonGw, coroutineScope)
                    }
                    SettingsCategory.SYNC -> SyncAndBackupSettingsPane(controller, coroutineScope, onBackup)
                    SettingsCategory.SECURITY -> SecuritySettingsPane(
                        requiresPin = controller.recentWorkspace?.requiresPin == true,
                        busy = controller.busy,
                        onManagePin = onManagePin,
                        onRotateMasterKey = onRotateMasterKey,
                        onLock = onLock,
                    )
                    SettingsCategory.AI -> Unit
                }
            }
        }
    }
}

/**
 * 保留供独立组件预览或既有测试调用的独立设置页入口。
 *
 * @param requiresPin 当前设备是否已启用 PIN。
 * @param busy 是否正在执行工作区操作。
 * @param statusMessage 最近操作反馈。
 * @param onBack 返回回调。
 * @param onManagePin 打开 PIN 管理。
 * @param onBackup 创建密文备份。
 * @param onRotateMasterKey 轮换主密钥。
 * @param onLock 锁定工作区。
 * @param onServerRecovery 打开服务器恢复设置。
 * @param onAgentSettings 打开 Agent 设置。
 */
@Composable
internal fun WorkspaceSettingsScreen(
    requiresPin: Boolean,
    busy: Boolean,
    statusMessage: WorkspaceUiMessage?,
    onBack: () -> Unit,
    onManagePin: () -> Unit,
    onBackup: () -> Unit,
    onRotateMasterKey: () -> Unit,
    onLock: () -> Unit,
    onServerRecovery: (() -> Unit)? = null,
    onAgentSettings: (() -> Unit)? = null,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
                    Icon(
                        painterResource(Res.drawable.ic_arrow_back),
                        contentDescription = stringResource(Res.string.workspace_settings_back),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(stringResource(Res.string.workspace_settings_title), style = MaterialTheme.typography.titleLarge)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .widthIn(max = 820.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                statusMessage?.let { TagloomInlineBanner(text = it.localizedText()) }
                GeneralAppearanceSettingsPane()
                if (onAgentSettings != null) {
                    TagloomSettingsGroup(title = stringResource(Res.string.agent_settings_title)) {
                        TagloomSettingRow(
                            title = stringResource(Res.string.agent_settings_title),
                            description = stringResource(Res.string.agent_settings_entry_description),
                            showDivider = false,
                        ) {
                            TagloomSecondaryButton(
                                text = stringResource(Res.string.agent_settings_entry_action),
                                onClick = onAgentSettings,
                                enabled = !busy,
                                modifier = Modifier.testTag("settings_open_agent"),
                            )
                        }
                    }
                }
                SecuritySettingsPane(requiresPin, busy, onManagePin, onRotateMasterKey, onLock)
                if (onServerRecovery != null) {
                    TagloomSettingsGroup(title = stringResource(Res.string.workspace_settings_data_section)) {
                        TagloomSettingRow(
                            title = stringResource(Res.string.workspace_settings_backup_title),
                            description = stringResource(Res.string.workspace_settings_backup_description),
                        ) {
                            TagloomSecondaryButton(
                                text = stringResource(Res.string.workspace_backup_create),
                                onClick = onBackup,
                                enabled = !busy,
                            )
                        }
                        TagloomSettingRow(
                            title = stringResource(Res.string.workspace_mode_title),
                            description = stringResource(Res.string.workspace_mode_settings_description),
                            showDivider = false,
                        ) {
                            TagloomSecondaryButton(
                                text = stringResource(Res.string.workspace_mode_manage),
                                onClick = onServerRecovery,
                                enabled = !busy,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 返回设置分类对应的统一线性图标资源。
 *
 * @return 对应图标资源。
 */
private fun SettingsCategory.iconResource(): DrawableResource = when (this) {
    SettingsCategory.GENERAL -> Res.drawable.ic_settings
    SettingsCategory.AI -> Res.drawable.ic_sparkle
    SettingsCategory.EXTERNAL_ACCESS -> Res.drawable.ic_link
    SettingsCategory.SYNC -> Res.drawable.ic_cloud
    SettingsCategory.SECURITY -> Res.drawable.ic_lock
}

/**
 * 返回设置分类的本地化导航标题。
 *
 * @return 分类名称文本。
 */
@Composable
private fun SettingsCategory.localizedTitle(): String = stringResource(
    when (this) {
        SettingsCategory.GENERAL -> Res.string.settings_nav_general
        SettingsCategory.AI -> Res.string.settings_nav_ai
        SettingsCategory.EXTERNAL_ACCESS -> Res.string.settings_nav_external_access
        SettingsCategory.SYNC -> Res.string.settings_nav_sync
        SettingsCategory.SECURITY -> Res.string.settings_nav_security
    },
)
