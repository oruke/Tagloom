package com.oruke.tagloom.core.workspace

import com.oruke.tagloom.core.model.DefaultValuePolicy
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionInputMode
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.TagPropertyBinding
import kotlinx.serialization.json.JsonPrimitive

/**
 * 定义系统内置「记忆」笔记类型首次初始化时使用的本地化标签和属性名称。
 */
data class MemorySchemaLabels(
    /** 笔记类型「记忆」的显示名称。 */
    val typeName: String = "记忆",
    /** 记忆层级属性名称。 */
    val tier: String = "记忆层级",
    /** 核心常驻层级选项名称。 */
    val tierCore: String = "核心常驻",
    /** 常规按需层级选项名称。 */
    val tierRegular: String = "常规按需",
    /** 临时记忆层级选项名称。 */
    val tierEphemeral: String = "临时",
    /** 记忆分类属性名称。 */
    val category: String = "记忆分类",
    /** 偏好分类选项名称。 */
    val categoryPreference: String = "偏好",
    /** 事实分类选项名称。 */
    val categoryFact: String = "事实",
    /** 决策分类选项名称。 */
    val categoryDecision: String = "决策",
    /** 踩坑经验分类选项名称。 */
    val categoryLesson: String = "踩坑经验",
    /** 项目上下文分类选项名称。 */
    val categoryProject: String = "项目上下文",
    /** 人物关系分类选项名称。 */
    val categoryPerson: String = "人物关系",
    /** 作用域属性名称。 */
    val scope: String = "作用域",
    /** 全局默认作用域选项名称。 */
    val scopeGlobal: String = "全局",
    /** 记忆状态属性名称。 */
    val status: String = "记忆状态",
    /** 有效状态选项名称。 */
    val statusActive: String = "有效",
    /** 已过时状态选项名称。 */
    val statusOutdated: String = "已过时",
    /** 已取代状态选项名称。 */
    val statusSuperseded: String = "已取代",
    /** 稳定业务记忆键属性名称。 */
    val memoryKey: String = "记忆键",
    /** 来源 Agent 属性名称。 */
    val sourceAgent: String = "来源 Agent",
    /** 重要度属性名称。 */
    val importance: String = "重要度",
    /** 高重要度选项名称。 */
    val importanceHigh: String = "高",
    /** 中重要度选项名称。 */
    val importanceMedium: String = "中",
    /** 低重要度选项名称。 */
    val importanceLow: String = "低",
)

/**
 * 定义 Agent 记忆中心使用的系统内置「记忆」笔记类型稳定身份、结构化属性与规范化规则。
 *
 * 记忆本体继续采用标准 `Note` 加密快照承载，以原生复用 Change DAG 历史、双链、Database 视图与双向密文同步；
 * 高频读命中统计不写入权威快照，仅保存在可重建的加密派生索引表中。
 */
object MemoryNoteSchemas {
    /** 内置「记忆」笔记类型稳定身份，不按显示名称识别。 */
    val TYPE_ID: TagId = TagId("builtin-memory-note-type")

    /** 记忆层级（核心常驻 / 常规按需 / 临时）固定单选属性 ID。 */
    val TIER_PROPERTY_ID: PropertyId = PropertyId("builtin-memory-tier-property")

    /** 记忆分类（偏好 / 事实 / 决策 / 踩坑经验 / 项目上下文 / 人物关系）固定单选属性 ID。 */
    val CATEGORY_PROPERTY_ID: PropertyId = PropertyId("builtin-memory-category-property")

    /** 记忆作用域（全局或具体项目名）自由单选属性 ID。 */
    val SCOPE_PROPERTY_ID: PropertyId = PropertyId("builtin-memory-scope-property")

    /** 记忆生命周期状态（有效 / 已过时 / 已取代）固定单选属性 ID。 */
    val STATUS_PROPERTY_ID: PropertyId = PropertyId("builtin-memory-status-property")

    /** 用于同主题确定性原位更新的稳定文本键属性 ID。 */
    val MEMORY_KEY_PROPERTY_ID: PropertyId = PropertyId("builtin-memory-key-property")

    /** 写入该记忆的 Agent 来源标识文本属性 ID。 */
    val SOURCE_AGENT_PROPERTY_ID: PropertyId = PropertyId("builtin-memory-source-agent-property")

    /** 记忆重要度（高 / 中 / 低）固定单选属性 ID。 */
    val IMPORTANCE_PROPERTY_ID: PropertyId = PropertyId("builtin-memory-importance-property")

    /** 核心常驻层级选项 ID。 */
    const val TIER_CORE: String = "core"

    /** 常规按需层级选项 ID。 */
    const val TIER_REGULAR: String = "regular"

    /** 临时记忆层级选项 ID。 */
    const val TIER_EPHEMERAL: String = "ephemeral"

    /** 所有合法的记忆层级选项 ID 集合。 */
    val VALID_TIERS: Set<String> = setOf(TIER_CORE, TIER_REGULAR, TIER_EPHEMERAL)

    /** 偏好分类选项 ID。 */
    const val CATEGORY_PREFERENCE: String = "preference"

    /** 事实分类选项 ID。 */
    const val CATEGORY_FACT: String = "fact"

    /** 决策分类选项 ID。 */
    const val CATEGORY_DECISION: String = "decision"

    /** 踩坑经验分类选项 ID。 */
    const val CATEGORY_LESSON: String = "lesson"

    /** 项目上下文分类选项 ID。 */
    const val CATEGORY_PROJECT: String = "project"

    /** 人物关系分类选项 ID。 */
    const val CATEGORY_PERSON: String = "person"

    /** 所有合法的记忆分类选项 ID 集合。 */
    val VALID_CATEGORIES: Set<String> = setOf(
        CATEGORY_PREFERENCE,
        CATEGORY_FACT,
        CATEGORY_DECISION,
        CATEGORY_LESSON,
        CATEGORY_PROJECT,
        CATEGORY_PERSON,
    )

    /** 默认全局作用域选项 ID。 */
    const val SCOPE_GLOBAL: String = "global"

    /** 有效记忆状态选项 ID。 */
    const val STATUS_ACTIVE: String = "active"

    /** 已过时记忆状态选项 ID。 */
    const val STATUS_OUTDATED: String = "outdated"

    /** 已被新记忆取代状态选项 ID。 */
    const val STATUS_SUPERSEDED: String = "superseded"

    /** 所有合法的记忆状态选项 ID 集合。 */
    val VALID_STATUSES: Set<String> = setOf(STATUS_ACTIVE, STATUS_OUTDATED, STATUS_SUPERSEDED)

    /** 高重要度选项 ID。 */
    const val IMPORTANCE_HIGH: String = "high"

    /** 中重要度选项 ID。 */
    const val IMPORTANCE_MEDIUM: String = "medium"

    /** 低重要度选项 ID。 */
    const val IMPORTANCE_LOW: String = "low"

    /** 所有合法的重要度选项 ID 集合。 */
    val VALID_IMPORTANCES: Set<String> = setOf(IMPORTANCE_HIGH, IMPORTANCE_MEDIUM, IMPORTANCE_LOW)

    /** 合法 `memoryKey` 格式（允许字母、数字、冒号、点、斜杠、横线、下划线）。 */
    private val MEMORY_KEY_PATTERN: Regex = Regex("^[A-Za-z0-9:_./-]{1,160}$")

    /**
     * 构造内置「记忆」类型专属的 7 项结构化属性定义。
     *
     * @param labels 当前语言的首次初始化显示名称。
     * @return 按展示顺序排列的属性定义列表。
     */
    fun properties(labels: MemorySchemaLabels = MemorySchemaLabels()): List<PropertyDefinition> = listOf(
        PropertyDefinition(
            id = TIER_PROPERTY_ID,
            name = labels.tier,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption(TIER_CORE, labels.tierCore, "accent-primary"),
                PropertyOption(TIER_REGULAR, labels.tierRegular, "status-neutral"),
                PropertyOption(TIER_EPHEMERAL, labels.tierEphemeral, "status-pending"),
            ),
        ),
        PropertyDefinition(
            id = CATEGORY_PROPERTY_ID,
            name = labels.category,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption(CATEGORY_PREFERENCE, labels.categoryPreference, "accent-primary"),
                PropertyOption(CATEGORY_FACT, labels.categoryFact, "status-info"),
                PropertyOption(CATEGORY_DECISION, labels.categoryDecision, "status-success"),
                PropertyOption(CATEGORY_LESSON, labels.categoryLesson, "status-warning"),
                PropertyOption(CATEGORY_PROJECT, labels.categoryProject, "accent-secondary"),
                PropertyOption(CATEGORY_PERSON, labels.categoryPerson, "status-neutral"),
            ),
        ),
        PropertyDefinition(
            id = SCOPE_PROPERTY_ID,
            name = labels.scope,
            type = PropertyTypes.SELECT,
            optionInputMode = PropertyOptionInputMode.FREE,
            options = listOf(
                PropertyOption(SCOPE_GLOBAL, labels.scopeGlobal, "accent-primary"),
            ),
        ),
        PropertyDefinition(
            id = STATUS_PROPERTY_ID,
            name = labels.status,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption(STATUS_ACTIVE, labels.statusActive, "status-success"),
                PropertyOption(STATUS_OUTDATED, labels.statusOutdated, "status-pending"),
                PropertyOption(STATUS_SUPERSEDED, labels.statusSuperseded, "status-neutral"),
            ),
        ),
        PropertyDefinition(
            id = IMPORTANCE_PROPERTY_ID,
            name = labels.importance,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption(IMPORTANCE_HIGH, labels.importanceHigh, "status-warning"),
                PropertyOption(IMPORTANCE_MEDIUM, labels.importanceMedium, "status-info"),
                PropertyOption(IMPORTANCE_LOW, labels.importanceLow, "status-neutral"),
            ),
        ),
        PropertyDefinition(
            id = MEMORY_KEY_PROPERTY_ID,
            name = labels.memoryKey,
            type = PropertyTypes.TEXT,
        ),
        PropertyDefinition(
            id = SOURCE_AGENT_PROPERTY_ID,
            name = labels.sourceAgent,
            type = PropertyTypes.TEXT,
        ),
    )

    /**
     * 构造继承根 `Note` 的内置「记忆」笔记类型定义。
     *
     * @param labels 当前语言的首次初始化显示名称。
     * @return 绑定 7 项结构化属性与默认值的类型定义。
     */
    fun tag(labels: MemorySchemaLabels = MemorySchemaLabels()): TagDefinition = TagDefinition(
        id = TYPE_ID,
        name = labels.typeName,
        parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
        iconKey = "memory",
        colorToken = "purple",
        propertyBindings = listOf(
            TagPropertyBinding(
                propertyId = TIER_PROPERTY_ID,
                defaultValue = JsonPrimitive(TIER_REGULAR),
                defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                order = 0,
            ),
            TagPropertyBinding(
                propertyId = CATEGORY_PROPERTY_ID,
                defaultValue = JsonPrimitive(CATEGORY_FACT),
                defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                order = 1,
            ),
            TagPropertyBinding(
                propertyId = SCOPE_PROPERTY_ID,
                defaultValue = JsonPrimitive(SCOPE_GLOBAL),
                defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                order = 2,
            ),
            TagPropertyBinding(
                propertyId = STATUS_PROPERTY_ID,
                defaultValue = JsonPrimitive(STATUS_ACTIVE),
                defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                order = 3,
            ),
            TagPropertyBinding(
                propertyId = IMPORTANCE_PROPERTY_ID,
                defaultValue = JsonPrimitive(IMPORTANCE_MEDIUM),
                defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                order = 4,
            ),
            TagPropertyBinding(
                propertyId = MEMORY_KEY_PROPERTY_ID,
                defaultPolicy = DefaultValuePolicy.NONE,
                order = 5,
            ),
            TagPropertyBinding(
                propertyId = SOURCE_AGENT_PROPERTY_ID,
                defaultPolicy = DefaultValuePolicy.NONE,
                order = 6,
            ),
        ),
    )

    /**
     * 判断一篇笔记是否属于内置「记忆」类型或其任意后代子类型。
     *
     * @param note 待判断笔记。
     * @param tagDefinitions 当前工作区标签定义目录（为空时仅检查直接标签）。
     * @return 命中记忆类型体系时返回真。
     */
    fun isMemoryNote(
        note: Note,
        tagDefinitions: Collection<TagDefinition> = emptyList(),
    ): Boolean {
        if (TYPE_ID in note.directTagIds) return true
        if (tagDefinitions.isEmpty()) return false
        val byId = tagDefinitions.associateBy(TagDefinition::id)
        val visited = mutableSetOf<TagId>()
        val queue = ArrayDeque(note.directTagIds)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            if (current == TYPE_ID) return true
            byId[current]?.parentTagIds?.forEach(queue::addLast)
        }
        return false
    }

    /**
     * 将自由输入的作用域名称规范化为稳定的选项 ID（如 `"Tagloom App"` -> `"scope-tagloom-app"`，全局保持 `"global"`）。
     *
     * @param rawScope 原始作用域名称或选项 ID。
     * @return 稳定合法的选项 ID 与人类可读展示名。
     */
    fun normalizeScopeOption(rawScope: String?): Pair<String, String> {
        val trimmed = rawScope?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals(SCOPE_GLOBAL, ignoreCase = true) || trimmed == "全局") {
            return SCOPE_GLOBAL to "全局"
        }
        val slug = buildString {
            var lastDash = false
            for (ch in trimmed.lowercase()) {
                when {
                    ch in 'a'..'z' || ch in '0'..'9' -> {
                        append(ch)
                        lastDash = false
                    }
                    ch == '_' || ch == '-' -> {
                        if (isNotEmpty() && !lastDash) {
                            append('-')
                            lastDash = true
                        }
                    }
                    else -> {
                        if (isNotEmpty() && !lastDash) {
                            append('-')
                            lastDash = true
                        }
                    }
                }
            }
        }.trim('-').take(64)
        val optionId = if (slug.isNotEmpty()) {
            slug
        } else {
            // 纯非 ASCII 项目名使用确定性十六进制编码，确保不透明合法且不碰撞。
            val hex = trimmed.encodeToByteArray().joinToString("") { byte ->
                val v = byte.toInt() and 0xFF
                v.toString(16).padStart(2, '0')
            }.take(48)
            "scope-$hex"
        }
        return optionId to trimmed.take(96)
    }

    /**
     * 校验并规范化记忆键文本。
     *
     * @param rawKey 原始记忆键；为空或纯空白时返回空。
     * @return 合法的规范化记忆键；格式非法时抛出 [IllegalArgumentException]。
     */
    fun normalizeMemoryKey(rawKey: String?): String? {
        val trimmed = rawKey?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        require(MEMORY_KEY_PATTERN.matches(trimmed)) { "memory_key_invalid" }
        return trimmed
    }

    /**
     * 读取记忆笔记的文本/单选字符串属性值。
     *
     * @param note 记忆笔记。
     * @param propertyId 属性稳定 ID。
     * @return 规范化后的字符串值，不存在时返回空。
     */
    fun stringProperty(note: Note, propertyId: PropertyId): String? =
        (note.propertyValues[propertyId]?.value as? JsonPrimitive)
            ?.takeIf(JsonPrimitive::isString)
            ?.content
            ?.trim()
            ?.takeIf(String::isNotEmpty)
}

/**
 * 确定性检查记忆内容是否误夹带明显明文密钥、私钥或 Tagloom Recovery Key，防止记忆中心泄露高敏凭据。
 */
object MemorySecretGuard {
    /** 常见高置信度敏感凭据模式集合。 */
    private val SECRET_PATTERNS: List<Regex> = listOf(
        Regex("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----"),
        Regex("\\bsk-(?:proj-|live-|test-)?[A-Za-z0-9_-]{20,}\\b"),
        Regex("\\bsk-ant-[A-Za-z0-9_-]{20,}\\b"),
        Regex("\\bgh[pousr]_[A-Za-z0-9]{20,}\\b"),
        Regex("\\bAIza[0-9A-Za-z_-]{28,}\\b"),
        Regex("\\bAKIA[0-9A-Z]{16}\\b"),
        Regex("(?i)\\btagloom-rk1-[A-Za-z0-9_-]{16,}\\b"),
    )

    /**
     * 检查给定文本是否包含疑似明文私钥或 API Key。
     *
     * @param text 待写入的记忆标题或正文。
     * @return 命中高置信度凭据特征时返回真。
     */
    fun containsSuspectedSecret(text: String): Boolean =
        SECRET_PATTERNS.any { pattern -> pattern.containsMatchIn(text) }
}
