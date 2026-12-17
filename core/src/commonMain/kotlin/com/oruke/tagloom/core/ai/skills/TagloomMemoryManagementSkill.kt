package com.oruke.tagloom.core.ai.skills

/**
 * 定义 Tagloom 官方权威的「Agent 长期记忆中心管理规范」内置 Skill（单一事实源）。
 *
 * 与仓库 `skills/tagloom-memory-management/SKILL.md` 及兼容路径 `docs/skills/tagloom-memory/SKILL.md` 保持强一致。
 */
object TagloomMemoryManagementSkill {
    /** 规范 Skill 名称。 */
    const val NAME: String = "tagloom-memory-management"

    /** 当前规范语义版本。 */
    const val VERSION: String = "1.0.0"

    /** 完整 Skill 定义对象。 */
    val definition: AgentSkillDefinition = AgentSkillDefinition(
        name = NAME,
        description = "使用 Tagloom 作为 Agent 跨会话、跨项目的加密长期记忆中心。当开启新会话需要加载用户长期偏好/项目上下文、查找历史决策与踩坑经验，或用户明确要求“记住”、纠正习惯、敲定重要偏好/架构决策/环境事实/排错复盘时主动激活。",
        triggerHint = "会话冷启动召回偏好/项目背景，或沉淀/更新/淘汰跨会话长期记忆时读取。",
        version = VERSION,
        source = AgentSkillSource.BUILTIN,
        overview = """
# Tagloom Agent 记忆中心工作流

Tagloom 是用户本地端到端加密且跨设备同步的长期记忆中心与个人知识库。通过以下 4 个高层语义工具管理长期记忆（若要精修普通笔记或复杂块排版，请配合读取 `tagloom-note-authoring` Skill）：

- `memory_bootstrap`：会话冷启动，一次加载全部有效「核心常驻（`core`）」记忆、当前项目 `scope` 下的高优摘要与紧凑目录。
- `memory_recall`：按自然语言查询 + 作用域/分类召回相关记忆（开启 Embedding 时自动融合语义向量与 FTS5 排名）；需联查普通 `ALLOW` 笔记时传入 `includeNotes: true`。
- `memory_remember`：新建或按稳定 `memoryKey` 原位更新记忆，支持 `supersedesMemoryId` 取代旧条并建双向链接；新建时返回本地 `possibleDuplicates` 提示。
- `memory_forget`：软标记过时或已取代记忆，绝不物理删除。
        """.trimIndent(),
        sections = listOf(
            AgentSkillSection(
                id = "recall",
                title = "1. 读取与召回纪律",
                content = """
1. **会话开场冷启动**：开始处理新任务或切换代码仓库/项目时，优先调用一次 `memory_bootstrap`（传入当前项目名作为 `scope`，例如 `scope: "Tagloom"`），一次性掌握用户核心偏好与当前项目背景。
2. **按需精准回忆**：遇到不确定用户习惯、历史技术选型、环境配置、常用命令或既往踩坑记录时，先调用 `memory_recall(query=..., scope=..., includeNotes=true)`，避免重复询问用户已经交代过的事实。
3. **尊重隐私门禁**：若收到 `ai_access_policy_locked`、`ai_access_policy_reference_only` 或 `workspace_locked`，诚实说明状态，严禁尝试绕过或套取受保护笔记内容。
                """.trimIndent(),
            ),
            AgentSkillSection(
                id = "remember",
                title = "2. 写入与防垃圾化纪律（高信号静默记录 + 轻量告知）",
                content = """
### 何时主动调用 `memory_remember`

仅当出现**高信号、跨会话可复用**信息时主动写入，并在回复末尾用简短一句告知用户（例如：`已记入 Tagloom 记忆：「编码与注释规范」`）：

- 用户明确说“记住这个”“以后都按这个来”“存到 Tagloom”；
- 用户纠正了你的行为、沟通风格、代码风格或工作流习惯（`category: "preference"`，`tier: "core"` 或 `"regular"`）；
- 敲定了重要架构决策、技术选型、不可破坏约束（`category: "decision"`，`scope: "<项目名>"`）；
- 排错后确认的隐蔽根因与可复用避坑经验（`category: "lesson"`）；
- 稳定的本机/远端开发环境、构建命令、端口约定、人物协作角色（`category: "fact"` / `"project"` / `"person"`）。

### 严禁写入的内容

- **绝不写入一次性临时对话流水账**、单次构建日志、临时 TODO 清单；
- **绝不写入任何明文凭据**：密码、API Key、Bearer Token、SSH 私钥、Cookie、Tagloom Recovery Key（Tagloom 也会确定性拦截明显密钥模式）。
                """.trimIndent(),
            ),
            AgentSkillSection(
                id = "lifecycle",
                title = "3. 去重、原位更新与软失效",
                content = """
1. **优先原位更新**：对长期演进的主题（如用户编码习惯、某项目构建环境），分配稳定 `memoryKey`（如 `pref:coding-style`、`project:tagloom:build`），后续变化直接传相同 `memoryKey` 原位更新（保留完整加密 Change 历史）。
2. **查看重复提示**：新建记忆后如 `possibleDuplicates` 返回高度相似旧条，确认重复时可合并到旧条或标记新条 `supersedesMemoryId: "<旧noteId>"`。
3. **冲突即取代**：旧决策被新决策推翻时，传 `supersedesMemoryId` 标记旧记忆为 `superseded` 并自动建立双链；单纯过时不再适用时调用 `memory_forget(noteId=..., reason=...)`。
                """.trimIndent(),
            ),
        ),
    )
}
