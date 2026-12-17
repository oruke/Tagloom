package com.oruke.tagloom.core.ai.skills

/**
 * 统一管理自研 `AgentHarness` 与外部 MCP/CLI 共享的标准 Skills 目录与按需渐进式读取。
 *
 * 架构边界：
 * - 默认加载官方内置标准 Skills（`tagloom-note-authoring`、`tagloom-memory-management`）；
 * - 支持通过 [extraProviders] 注入未来工作区自定义 Skill（同名时后者覆盖前者），不绑定具体存储层。
 */
class AgentSkillRegistry(
    /** 可选扩展 Skill 提供方列表（预留工作区自定义 Skill 接入）。 */
    private val extraProviders: List<AgentSkillProvider> = emptyList(),
) {
    /**
     * 列出当前生效的全部 Skill 定义（按名称稳定去重排序，后注册的扩展提供方可覆盖内置同名项）。
     *
     * @return 生效的 [AgentSkillDefinition] 列表。
     */
    fun allSkills(): List<AgentSkillDefinition> {
        val merged = linkedMapOf<String, AgentSkillDefinition>()
        BUILTIN_SKILLS.forEach { skill -> merged[skill.name] = skill }
        extraProviders.forEach { provider ->
            provider.listSkills().forEach { skill -> merged[skill.name] = skill }
        }
        return merged.values.toList()
    }

    /**
     * 返回供 `list_skills` 工具与系统提示词目录使用的精简 Skill 摘要列表。
     *
     * @return 精简 [AgentSkillSummary] 列表。
     */
    fun listSummaries(): List<AgentSkillSummary> = allSkills().map { skill ->
        AgentSkillSummary(
            name = skill.name,
            description = skill.description,
            triggerHint = skill.triggerHint,
            version = skill.version,
            source = skill.source,
            sections = skill.sections.map(AgentSkillSection::id),
        )
    }

    /**
     * 按稳定名称查找 Skill 定义（忽略首尾空白与大小写）。
     *
     * @param name Skill 名称。
     * @return 命中的定义；不存在时返回 `null`。
     */
    fun findSkill(name: String): AgentSkillDefinition? {
        val normalized = name.trim().lowercase()
        if (normalized.isEmpty()) return null
        return allSkills().firstOrNull { it.name.equals(normalized, ignoreCase = true) }
    }

    /**
     * 按名称与可选小节标识读取 Skill 规范正文；若未指定小节则返回完整正文。
     *
     * @param name Skill 名称。
     * @param section 可选小节短标识（如 `examples`、`block-types`）；空或空白表示返回全文。
     * @return 命中时返回 [AgentSkillReadResult]；Skill 不存在返回 `null`。
     */
    fun readSkill(
        name: String,
        section: String? = null,
    ): AgentSkillReadResult? {
        val skill = findSkill(name) ?: return null
        val availableIds = skill.sections.map(AgentSkillSection::id)
        val requestedSection = section?.trim()?.takeIf(String::isNotEmpty)
        if (requestedSection == null) {
            return AgentSkillReadResult(
                name = skill.name,
                version = skill.version,
                description = skill.description,
                section = null,
                availableSections = availableIds,
                content = skill.fullBodyMarkdown(),
            )
        }
        val matched = skill.sections.firstOrNull { it.id.equals(requestedSection, ignoreCase = true) }
        val body = if (matched != null) {
            "## ${matched.title}\n\n${matched.content.trim()}\n"
        } else {
            "未找到小节 `$requestedSection`（可选小节：${availableIds.joinToString(", ")}），以下返回该 Skill 完整规范：\n\n" +
                skill.fullBodyMarkdown()
        }
        return AgentSkillReadResult(
            name = skill.name,
            version = skill.version,
            description = skill.description,
            section = matched?.id,
            availableSections = availableIds,
            content = body,
        )
    }

    /**
     * 生成面向系统提示词的紧凑 Skill 目录段（仅占极少 Token，引导模型按需调用 `read_skill`）。
     *
     * @return 格式化后的系统提示词目录片段；无注册 Skill 时返回空串。
     */
    fun formatCatalogForSystemPrompt(): String {
        val summaries = listSummaries()
        if (summaries.isEmpty()) return ""
        return buildString {
            appendLine("## 可用 Skills（按需调用 `read_skill(name, section?)` 加载完整规范）")
            summaries.forEach { skill ->
                appendLine("- `${skill.name}`（小节：${skill.sections.joinToString("/")}）：${skill.triggerHint}")
            }
        }.trimEnd()
    }

    companion object {
        /** 随 Tagloom 内核发布的默认内置标准 Skill 列表。 */
        val BUILTIN_SKILLS: List<AgentSkillDefinition> = listOf(
            TagloomNoteAuthoringSkill.definition,
            TagloomMemoryManagementSkill.definition,
        )

        /** 仅含官方内置标准 Skills 的共享默认注册表实例。 */
        val DEFAULT: AgentSkillRegistry = AgentSkillRegistry()
    }
}
