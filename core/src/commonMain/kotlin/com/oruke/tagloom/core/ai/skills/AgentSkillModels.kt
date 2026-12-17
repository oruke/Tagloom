package com.oruke.tagloom.core.ai.skills

import kotlinx.serialization.Serializable

/**
 * 标识 Agent Skill 的来源通道（为未来工作区自定义 Skill 预留开放扩展点）。
 */
@Serializable
enum class AgentSkillSource {
    /** 随 Tagloom 内核发布的官方内置标准 Skill。 */
    BUILTIN,

    /** 由用户或工作区通过扩展端口注册的自定义 Skill。 */
    WORKSPACE_CUSTOM,
}

/**
 * 表示单个 Skill 中支持按需拉取的命名小节（用于节省上下文 Token）。
 */
@Serializable
data class AgentSkillSection(
    /** 小节稳定短标识（如 `schema`、`examples`、`workflow`）。 */
    val id: String,
    /** 小节中文或双语标题。 */
    val title: String,
    /** 该小节的权威 Markdown 正文。 */
    val content: String,
)

/**
 * 定义一套可被内置 `AgentHarness` 与外部 MCP/CLI 共享的标准 Agent Skill。
 */
@Serializable
data class AgentSkillDefinition(
    /** Skill 稳定短名（kebab-case，如 `tagloom-note-authoring`）。 */
    val name: String,
    /** 简明描述 Skill 职责与自动触发时机（同时写入系统目录与 `SKILL.md` frontmatter）。 */
    val description: String,
    /** 面向系统提示词目录的一句话调用时机提示。 */
    val triggerHint: String,
    /** Skill 协议语义版本。 */
    val version: String,
    /** Skill 来源分类。 */
    val source: AgentSkillSource = AgentSkillSource.BUILTIN,
    /** Skill 顶层导言说明。 */
    val overview: String,
    /** 按阅读顺序排列的命名小节列表（拼接后即完整 Skill 正文）。 */
    val sections: List<AgentSkillSection>,
) {
    /**
     * 渲染不含 frontmatter 的完整 Skill Markdown 正文。
     *
     * @return 由导言与全部小节拼装而成的完整规范文本。
     */
    fun fullBodyMarkdown(): String = buildString {
        appendLine(overview.trim())
        sections.forEach { section ->
            appendLine()
            appendLine("## ${section.title}")
            appendLine()
            appendLine(section.content.trim())
        }
    }.trimEnd() + "\n"

    /**
     * 渲染标准第三方 Agent 可直接安装的 `SKILL.md` 文档（含 YAML frontmatter）。
     *
     * @return 标准 `SKILL.md` 文件全文（与仓库 `skills/<name>/SKILL.md` 单一事实源强校验一致）。
     */
    fun toSkillMdDocument(): String = buildString {
        appendLine("---")
        appendLine("name: $name")
        appendLine("description: $description")
        appendLine("---")
        appendLine()
        append(fullBodyMarkdown())
    }
}

/**
 * 描述面向目录枚举与系统提示词注入的精简 Skill 摘要。
 */
@Serializable
data class AgentSkillSummary(
    /** Skill 稳定短名。 */
    val name: String,
    /** Skill 职责与触发描述。 */
    val description: String,
    /** 一句话触发时机。 */
    val triggerHint: String,
    /** 版本号。 */
    val version: String,
    /** 来源分类。 */
    val source: AgentSkillSource,
    /** 支持按需拉取的小节标识列表。 */
    val sections: List<String>,
)

/**
 * 封装一次 `read_skill` 工具调用的结构化返回结果。
 */
@Serializable
data class AgentSkillReadResult(
    /** Skill 名称。 */
    val name: String,
    /** Skill 版本号。 */
    val version: String,
    /** Skill 描述。 */
    val description: String,
    /** 命中的小节 ID；读取全文时为空。 */
    val section: String? = null,
    /** 全部可用小节 ID 列表，方便模型继续精读其它部分。 */
    val availableSections: List<String>,
    /** 返回给模型的规范 Markdown 正文。 */
    val content: String,
)

/**
 * 定义可插拔的 Skill 来源扩展端口，供未来工作区自定义 Skill 或外部包平滑接入自研 `AgentHarness`。
 */
fun interface AgentSkillProvider {
    /**
     * 返回当前提供方对外暴露的全部 [AgentSkillDefinition]。
     *
     * @return Skill 定义列表。
     */
    fun listSkills(): List<AgentSkillDefinition>
}
