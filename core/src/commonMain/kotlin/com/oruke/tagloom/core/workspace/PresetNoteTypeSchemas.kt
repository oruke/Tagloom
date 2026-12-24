package com.oruke.tagloom.core.workspace

import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.DefaultValuePolicy
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyOptionInputMode
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.SemanticColorTokens
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.TagPropertyBinding
import com.oruke.tagloom.core.model.TodoBlockContent
import kotlinx.serialization.json.JsonPrimitive

/**
 * 标识系统推荐预置笔记类型的稳定业务键。
 */
enum class PresetNoteTypeKey {
    /** 任务。 */
    TASK,

    /** 项目。 */
    PROJECT,

    /** 会议纪要。 */
    MEETING,

    /** 日记。 */
    DAILY,

    /** 技术方案 / ADR。 */
    DESIGN_DOC,

    /** 问题排查 / 踩坑。 */
    ISSUE,

    /** 书影音 / 资料阅读。 */
    READING,

    /** 灵感 / 随想。 */
    IDEA,

    /** 人物 / 联系人。 */
    PERSON,
}

/**
 * 封装一个按需启用的系统预置笔记类型完整定义包（类型定义、依赖属性定义、说明与中英文搜索别名）。
 */
data class PresetNoteTypeBundle(
    /** 稳定预置类型枚举键。 */
    val key: PresetNoteTypeKey,
    /** 待按需写入加密工作区的超级标签定义（含颜色、图标、属性绑定与正文模板块）。 */
    val tag: TagDefinition,
    /** 该类型绑定的全部属性定义（含共享属性与专属属性；启用时仅写入工作区缺失项）。 */
    val properties: List<PropertyDefinition>,
    /** 面向用户展示的一句话适用场景说明。 */
    val description: String,
    /** 支持跨语言搜索的关键词别名集合（如 `task`、`adr`、`daily`）。 */
    val searchAliases: List<String>,
)

/**
 * 定义系统推荐的 9 类按需启用笔记类型、混合共享属性与精简正文骨架模板。
 *
 * 遵循「零污染极简工作区」原则：新建工作区不自动写入这批类型；
 * 当用户在「笔记类型」页一键启用或在「新建笔记」弹窗选用时，才通过标准加密事务写入工作区。
 */
object PresetNoteTypeSchemas {
    // ---------- 9 类预置类型稳定 ID ----------
    /** 任务类型稳定 ID。 */
    val TASK_TYPE_ID: TagId = TagId("builtin-preset-task-type")

    /** 项目类型稳定 ID。 */
    val PROJECT_TYPE_ID: TagId = TagId("builtin-preset-project-type")

    /** 会议纪要类型稳定 ID。 */
    val MEETING_TYPE_ID: TagId = TagId("builtin-preset-meeting-type")

    /** 日记类型稳定 ID。 */
    val DAILY_TYPE_ID: TagId = TagId("builtin-preset-daily-type")

    /** 技术方案类型稳定 ID。 */
    val DESIGN_DOC_TYPE_ID: TagId = TagId("builtin-preset-design-doc-type")

    /** 问题排查类型稳定 ID。 */
    val ISSUE_TYPE_ID: TagId = TagId("builtin-preset-issue-type")

    /** 书影音类型稳定 ID。 */
    val READING_TYPE_ID: TagId = TagId("builtin-preset-reading-type")

    /** 灵感类型稳定 ID。 */
    val IDEA_TYPE_ID: TagId = TagId("builtin-preset-idea-type")

    /** 人物类型稳定 ID。 */
    val PERSON_TYPE_ID: TagId = TagId("builtin-preset-person-type")

    // ---------- 跨类型共享属性稳定 ID ----------
    /** 共享优先级属性稳定 ID（高 / 中 / 低）。 */
    val PRIORITY_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-priority-property")

    /** 共享完成进度属性稳定 ID（0–100%）。 */
    val PROGRESS_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-progress-property")

    /** 共享星级评分属性稳定 ID（1–5）。 */
    val RATING_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-rating-property")

    /** 共享关联项目关系属性稳定 ID。 */
    val RELATED_PROJECT_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-related-project-property")

    /** 共享相关人物/参会人关系属性稳定 ID。 */
    val RELATED_PEOPLE_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-related-people-property")

    /** 共享截止/目标日期属性稳定 ID。 */
    val DUE_DATE_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-due-date-property")

    /** 共享来源链接属性稳定 ID。 */
    val SOURCE_URL_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-source-url-property")

    // ---------- 各类型专属属性稳定 ID ----------
    /** 任务状态属性稳定 ID。 */
    val TASK_STATUS_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-task-status-property")

    /** 项目状态属性稳定 ID。 */
    val PROJECT_STATUS_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-project-status-property")

    /** 会议时间（`DATETIME`）属性稳定 ID。 */
    val MEETING_TIME_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-meeting-time-property")

    /** 日记状态/心情属性稳定 ID。 */
    val DAILY_MOOD_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-daily-mood-property")

    /** 技术方案状态属性稳定 ID。 */
    val DESIGN_STATUS_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-design-status-property")

    /** 技术栈自由多选属性稳定 ID。 */
    val TECH_STACK_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-tech-stack-property")

    /** 问题排查状态属性稳定 ID。 */
    val ISSUE_STATUS_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-issue-status-property")

    /** 问题复现环境文本属性稳定 ID。 */
    val ISSUE_ENV_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-issue-env-property")

    /** 书影音媒介类型属性稳定 ID。 */
    val MEDIA_KIND_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-media-kind-property")

    /** 书影音阅读状态属性稳定 ID。 */
    val READING_STATUS_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-reading-status-property")

    /** 书影音作者文本属性稳定 ID。 */
    val AUTHOR_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-author-property")

    /** 灵感状态属性稳定 ID。 */
    val IDEA_STATUS_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-idea-status-property")

    /** 人物关系/角色自由单选属性稳定 ID。 */
    val PERSON_ROLE_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-person-role-property")

    /** 人物组织/公司文本属性稳定 ID。 */
    val PERSON_ORG_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-person-org-property")

    /** 人物邮箱属性稳定 ID。 */
    val PERSON_EMAIL_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-person-email-property")

    /** 人物主页属性稳定 ID。 */
    val PERSON_HOMEPAGE_PROPERTY_ID: PropertyId = PropertyId("builtin-preset-person-homepage-property")

    /** 优先级选项 ID：高。 */
    const val PRIORITY_HIGH: String = "high"

    /** 优先级选项 ID：中。 */
    const val PRIORITY_MEDIUM: String = "medium"

    /** 优先级选项 ID：低。 */
    const val PRIORITY_LOW: String = "low"

    /**
     * 按当前界面语言构造全部 9 个推荐预置笔记类型完整包。
     *
     * @param labels 本地化名称、选项与模板小节文案。
     * @return 按推荐优先级排列的预置类型清单。
     */
    fun catalog(labels: PresetNoteTypeLabels = PresetNoteTypeLabels()): List<PresetNoteTypeBundle> {
        val sharedPriority = PropertyDefinition(
            id = PRIORITY_PROPERTY_ID,
            name = labels.propPriority,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption(PRIORITY_HIGH, labels.priorityHigh, SemanticColorTokens.RED),
                PropertyOption(PRIORITY_MEDIUM, labels.priorityMedium, SemanticColorTokens.YELLOW),
                PropertyOption(PRIORITY_LOW, labels.priorityLow, SemanticColorTokens.GRAY),
            ),
        )
        val sharedProgress = PropertyDefinition(PROGRESS_PROPERTY_ID, labels.propProgress, PropertyTypes.PROGRESS)
        val sharedRating = PropertyDefinition(RATING_PROPERTY_ID, labels.propRating, PropertyTypes.RATING)
        val sharedProject = PropertyDefinition(
            id = RELATED_PROJECT_PROPERTY_ID,
            name = labels.propRelatedProject,
            type = PropertyTypes.RELATION,
            relationMultiple = true,
        )
        val sharedPeople = PropertyDefinition(
            id = RELATED_PEOPLE_PROPERTY_ID,
            name = labels.propRelatedPeople,
            type = PropertyTypes.RELATION,
            relationMultiple = true,
        )
        val sharedDueDate = PropertyDefinition(DUE_DATE_PROPERTY_ID, labels.propDueDate, PropertyTypes.DATE)
        val builtinDate = PropertyDefinition(WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID, labels.propDate, PropertyTypes.DATE)
        val sharedSourceUrl = PropertyDefinition(SOURCE_URL_PROPERTY_ID, labels.propSourceUrl, PropertyTypes.URL)

        return listOf(
            buildTaskBundle(labels, sharedPriority, sharedDueDate, sharedProject),
            buildProjectBundle(labels, sharedProgress, sharedDueDate, sharedPeople),
            buildMeetingBundle(labels, sharedPeople, sharedProject),
            buildDailyBundle(labels, builtinDate, sharedRating),
            buildDesignDocBundle(labels, builtinDate, sharedProject),
            buildIssueBundle(labels, sharedPriority, sharedProject),
            buildReadingBundle(labels, sharedProgress, sharedRating, sharedSourceUrl),
            buildIdeaBundle(labels, sharedPriority, sharedProject),
            buildPersonBundle(labels),
        )
    }

    /**
     * 计算启用目标预置类型时需要在工作区新写入的属性定义（跳过已存在 ID，绝不覆盖用户自定义属性）。
     *
     * @param bundle 目标预置类型定义包。
     * @param existingPropertyIds 工作区当前已存在的属性 ID 集合。
     * @return 尚缺失、应随类型一并持久化的属性定义列表。
     */
    fun resolveMissingProperties(
        bundle: PresetNoteTypeBundle,
        existingPropertyIds: Set<PropertyId>,
    ): List<PropertyDefinition> = bundle.properties.filter { property -> property.id !in existingPropertyIds }

    /**
     * 判断指定搜索词是否匹配某个预置类型的名称、简介或中英文别名。
     *
     * @param bundle 待匹配预置类型。
     * @param query 用户检索词。
     * @return 空白词或命中任意关键词时返回 `true`。
     */
    fun matchesQuery(bundle: PresetNoteTypeBundle, query: String): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        return bundle.tag.name.contains(trimmed, ignoreCase = true) ||
            bundle.description.contains(trimmed, ignoreCase = true) ||
            bundle.searchAliases.any { alias -> alias.contains(trimmed, ignoreCase = true) }
    }

    /** 构造「任务」预置类型定义包。 */
    private fun buildTaskBundle(
        labels: PresetNoteTypeLabels,
        priority: PropertyDefinition,
        dueDate: PropertyDefinition,
        relatedProject: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val statusProp = PropertyDefinition(
            id = TASK_STATUS_PROPERTY_ID,
            name = labels.propTaskStatus,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("todo", labels.taskTodo, SemanticColorTokens.GRAY),
                PropertyOption("in-progress", labels.taskInProgress, SemanticColorTokens.BLUE),
                PropertyOption("blocked", labels.taskBlocked, SemanticColorTokens.RED),
                PropertyOption("done", labels.taskDone, SemanticColorTokens.GREEN),
            ),
        )
        val tag = TagDefinition(
            id = TASK_TYPE_ID,
            name = labels.taskName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "task",
            colorToken = SemanticColorTokens.INDIGO,
            propertyBindings = listOf(
                TagPropertyBinding(
                    propertyId = TASK_STATUS_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive("todo"),
                    order = 0,
                ),
                TagPropertyBinding(
                    propertyId = PRIORITY_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive(PRIORITY_MEDIUM),
                    order = 1,
                ),
                TagPropertyBinding(DUE_DATE_PROPERTY_ID, order = 2),
                TagPropertyBinding(RELATED_PROJECT_PROPERTY_ID, order = 3),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-task-h1", "a0", labels.tplTaskGoal),
                todoBlock("tpl-task-t1", "a1", labels.tplTaskFirstTodo),
                headingBlock("tpl-task-h2", "a2", labels.tplTaskLog),
                emptyParagraphBlock("tpl-task-p1", "a3"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.TASK,
            tag = tag,
            properties = listOf(statusProp, priority, dueDate, relatedProject),
            description = labels.taskDesc,
            searchAliases = listOf("task", "todo", "action", "任务", "待办"),
        )
    }

    /** 构造「项目」预置类型定义包。 */
    private fun buildProjectBundle(
        labels: PresetNoteTypeLabels,
        progress: PropertyDefinition,
        dueDate: PropertyDefinition,
        relatedPeople: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val statusProp = PropertyDefinition(
            id = PROJECT_STATUS_PROPERTY_ID,
            name = labels.propProjectStatus,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("planning", labels.projectPlanning, SemanticColorTokens.GRAY),
                PropertyOption("active", labels.projectActive, SemanticColorTokens.BLUE),
                PropertyOption("paused", labels.projectPaused, SemanticColorTokens.YELLOW),
                PropertyOption("archived", labels.projectArchived, SemanticColorTokens.TEAL),
            ),
        )
        val tag = TagDefinition(
            id = PROJECT_TYPE_ID,
            name = labels.projectName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "briefcase",
            colorToken = SemanticColorTokens.BLUE,
            propertyBindings = listOf(
                TagPropertyBinding(
                    propertyId = PROJECT_STATUS_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive("planning"),
                    order = 0,
                ),
                TagPropertyBinding(PROGRESS_PROPERTY_ID, order = 1),
                TagPropertyBinding(DUE_DATE_PROPERTY_ID, order = 2),
                TagPropertyBinding(RELATED_PEOPLE_PROPERTY_ID, order = 3),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-proj-h1", "a0", labels.tplProjectGoal),
                emptyParagraphBlock("tpl-proj-p1", "a1"),
                headingBlock("tpl-proj-h2", "a2", labels.tplProjectMilestones),
                todoBlock("tpl-proj-t1", "a3", labels.tplProjectFirstMilestone),
                headingBlock("tpl-proj-h3", "a4", labels.tplProjectRisks),
                emptyParagraphBlock("tpl-proj-p2", "a5"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.PROJECT,
            tag = tag,
            properties = listOf(statusProp, progress, dueDate, relatedPeople),
            description = labels.projectDesc,
            searchAliases = listOf("project", "epic", "milestone", "项目", "工程"),
        )
    }

    /** 构造「会议纪要」预置类型定义包。 */
    private fun buildMeetingBundle(
        labels: PresetNoteTypeLabels,
        relatedPeople: PropertyDefinition,
        relatedProject: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val timeProp = PropertyDefinition(MEETING_TIME_PROPERTY_ID, labels.propMeetingTime, PropertyTypes.DATETIME)
        val tag = TagDefinition(
            id = MEETING_TYPE_ID,
            name = labels.meetingName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "meeting",
            colorToken = SemanticColorTokens.TEAL,
            propertyBindings = listOf(
                TagPropertyBinding(MEETING_TIME_PROPERTY_ID, order = 0),
                TagPropertyBinding(RELATED_PEOPLE_PROPERTY_ID, order = 1),
                TagPropertyBinding(RELATED_PROJECT_PROPERTY_ID, order = 2),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-meet-h1", "a0", labels.tplMeetingAgenda),
                emptyParagraphBlock("tpl-meet-p1", "a1"),
                headingBlock("tpl-meet-h2", "a2", labels.tplMeetingDecisions),
                emptyParagraphBlock("tpl-meet-p2", "a3"),
                headingBlock("tpl-meet-h3", "a4", labels.tplMeetingActions),
                todoBlock("tpl-meet-t1", "a5", labels.tplMeetingFirstAction),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.MEETING,
            tag = tag,
            properties = listOf(timeProp, relatedPeople, relatedProject),
            description = labels.meetingDesc,
            searchAliases = listOf("meeting", "minutes", "sync", "会议", "纪要"),
        )
    }

    /** 构造「日记」预置类型定义包（直接复用工作区内置日期属性）。 */
    private fun buildDailyBundle(
        labels: PresetNoteTypeLabels,
        builtinDate: PropertyDefinition,
        rating: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val moodProp = PropertyDefinition(
            id = DAILY_MOOD_PROPERTY_ID,
            name = labels.propDailyMood,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("fulfilled", labels.moodFulfilled, SemanticColorTokens.GREEN),
                PropertyOption("calm", labels.moodCalm, SemanticColorTokens.TEAL),
                PropertyOption("tired", labels.moodTired, SemanticColorTokens.GRAY),
                PropertyOption("inspired", labels.moodInspired, SemanticColorTokens.YELLOW),
            ),
        )
        val tag = TagDefinition(
            id = DAILY_TYPE_ID,
            name = labels.dailyName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "calendar",
            colorToken = SemanticColorTokens.YELLOW,
            propertyBindings = listOf(
                TagPropertyBinding(WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID, order = 0),
                TagPropertyBinding(DAILY_MOOD_PROPERTY_ID, order = 1),
                TagPropertyBinding(RATING_PROPERTY_ID, order = 2),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-daily-h1", "a0", labels.tplDailyPlan),
                todoBlock("tpl-daily-t1", "a1", labels.tplDailyFirstPlan),
                headingBlock("tpl-daily-h2", "a2", labels.tplDailyNotes),
                emptyParagraphBlock("tpl-daily-p1", "a3"),
                headingBlock("tpl-daily-h3", "a4", labels.tplDailyReview),
                emptyParagraphBlock("tpl-daily-p2", "a5"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.DAILY,
            tag = tag,
            properties = listOf(builtinDate, moodProp, rating),
            description = labels.dailyDesc,
            searchAliases = listOf("daily", "journal", "diary", "日记", "日报", "每日"),
        )
    }

    /** 构造「技术方案 / ADR」预置类型定义包。 */
    private fun buildDesignDocBundle(
        labels: PresetNoteTypeLabels,
        builtinDate: PropertyDefinition,
        relatedProject: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val statusProp = PropertyDefinition(
            id = DESIGN_STATUS_PROPERTY_ID,
            name = labels.propDesignStatus,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("draft", labels.designDraft, SemanticColorTokens.GRAY),
                PropertyOption("review", labels.designReview, SemanticColorTokens.YELLOW),
                PropertyOption("accepted", labels.designAccepted, SemanticColorTokens.GREEN),
                PropertyOption("deprecated", labels.designDeprecated, SemanticColorTokens.RED),
            ),
        )
        val techStackProp = PropertyDefinition(
            id = TECH_STACK_PROPERTY_ID,
            name = labels.propTechStack,
            type = PropertyTypes.MULTI_SELECT,
            optionInputMode = PropertyOptionInputMode.FREE,
        )
        val tag = TagDefinition(
            id = DESIGN_DOC_TYPE_ID,
            name = labels.designDocName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "code",
            colorToken = SemanticColorTokens.PURPLE,
            propertyBindings = listOf(
                TagPropertyBinding(
                    propertyId = DESIGN_STATUS_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive("draft"),
                    order = 0,
                ),
                TagPropertyBinding(RELATED_PROJECT_PROPERTY_ID, order = 1),
                TagPropertyBinding(WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID, order = 2),
                TagPropertyBinding(TECH_STACK_PROPERTY_ID, order = 3),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-design-h1", "a0", labels.tplDesignBackground),
                emptyParagraphBlock("tpl-design-p1", "a1"),
                headingBlock("tpl-design-h2", "a2", labels.tplDesignProposal),
                emptyParagraphBlock("tpl-design-p2", "a3"),
                headingBlock("tpl-design-h3", "a4", labels.tplDesignRisks),
                emptyParagraphBlock("tpl-design-p3", "a5"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.DESIGN_DOC,
            tag = tag,
            properties = listOf(statusProp, relatedProject, builtinDate, techStackProp),
            description = labels.designDocDesc,
            searchAliases = listOf("design", "adr", "rfc", "spec", "architecture", "技术方案", "架构", "设计"),
        )
    }

    /** 构造「问题排查 / 踩坑」预置类型定义包。 */
    private fun buildIssueBundle(
        labels: PresetNoteTypeLabels,
        priority: PropertyDefinition,
        relatedProject: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val statusProp = PropertyDefinition(
            id = ISSUE_STATUS_PROPERTY_ID,
            name = labels.propIssueStatus,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("triage", labels.issueTriage, SemanticColorTokens.GRAY),
                PropertyOption("investigating", labels.issueInvestigating, SemanticColorTokens.YELLOW),
                PropertyOption("resolved", labels.issueResolved, SemanticColorTokens.GREEN),
                PropertyOption("closed", labels.issueClosed, SemanticColorTokens.TEAL),
            ),
        )
        val envProp = PropertyDefinition(ISSUE_ENV_PROPERTY_ID, labels.propIssueEnv, PropertyTypes.TEXT)
        val tag = TagDefinition(
            id = ISSUE_TYPE_ID,
            name = labels.issueName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "bug",
            colorToken = SemanticColorTokens.RED,
            propertyBindings = listOf(
                TagPropertyBinding(
                    propertyId = ISSUE_STATUS_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive("triage"),
                    order = 0,
                ),
                TagPropertyBinding(
                    propertyId = PRIORITY_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive(PRIORITY_HIGH),
                    order = 1,
                ),
                TagPropertyBinding(ISSUE_ENV_PROPERTY_ID, order = 2),
                TagPropertyBinding(RELATED_PROJECT_PROPERTY_ID, order = 3),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-issue-h1", "a0", labels.tplIssueSymptoms),
                emptyParagraphBlock("tpl-issue-p1", "a1"),
                headingBlock("tpl-issue-h2", "a2", labels.tplIssueRootCause),
                emptyParagraphBlock("tpl-issue-p2", "a3"),
                headingBlock("tpl-issue-h3", "a4", labels.tplIssueResolution),
                emptyParagraphBlock("tpl-issue-p3", "a5"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.ISSUE,
            tag = tag,
            properties = listOf(statusProp, priority, envProp, relatedProject),
            description = labels.issueDesc,
            searchAliases = listOf("issue", "bug", "debug", "postmortem", "问题", "排查", "踩坑", "故障"),
        )
    }

    /** 构造「书影音 / 资料阅读」预置类型定义包。 */
    private fun buildReadingBundle(
        labels: PresetNoteTypeLabels,
        progress: PropertyDefinition,
        rating: PropertyDefinition,
        sourceUrl: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val mediaKindProp = PropertyDefinition(
            id = MEDIA_KIND_PROPERTY_ID,
            name = labels.propMediaKind,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("book", labels.mediaBook, SemanticColorTokens.GREEN),
                PropertyOption("article", labels.mediaArticle, SemanticColorTokens.BLUE),
                PropertyOption("video", labels.mediaVideo, SemanticColorTokens.RED),
                PropertyOption("podcast", labels.mediaPodcast, SemanticColorTokens.PURPLE),
            ),
        )
        val readingStatusProp = PropertyDefinition(
            id = READING_STATUS_PROPERTY_ID,
            name = labels.propReadingStatus,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("want", labels.readingWant, SemanticColorTokens.GRAY),
                PropertyOption("reading", labels.readingInProgress, SemanticColorTokens.BLUE),
                PropertyOption("finished", labels.readingFinished, SemanticColorTokens.GREEN),
            ),
        )
        val authorProp = PropertyDefinition(AUTHOR_PROPERTY_ID, labels.propAuthor, PropertyTypes.TEXT)
        val tag = TagDefinition(
            id = READING_TYPE_ID,
            name = labels.readingName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "book",
            colorToken = SemanticColorTokens.GREEN,
            propertyBindings = listOf(
                TagPropertyBinding(MEDIA_KIND_PROPERTY_ID, order = 0),
                TagPropertyBinding(
                    propertyId = READING_STATUS_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive("want"),
                    order = 1,
                ),
                TagPropertyBinding(PROGRESS_PROPERTY_ID, order = 2),
                TagPropertyBinding(RATING_PROPERTY_ID, order = 3),
                TagPropertyBinding(AUTHOR_PROPERTY_ID, order = 4),
                TagPropertyBinding(SOURCE_URL_PROPERTY_ID, order = 5),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-read-h1", "a0", labels.tplReadingHighlights),
                quoteBlock("tpl-read-q1", "a1", labels.tplReadingQuotePlaceholder),
                headingBlock("tpl-read-h2", "a2", labels.tplReadingNotes),
                emptyParagraphBlock("tpl-read-p1", "a3"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.READING,
            tag = tag,
            properties = listOf(mediaKindProp, readingStatusProp, progress, rating, authorProp, sourceUrl),
            description = labels.readingDesc,
            searchAliases = listOf("reading", "book", "article", "media", "书影音", "阅读", "读书", "书籍", "文章"),
        )
    }

    /** 构造「灵感 / 随想」预置类型定义包。 */
    private fun buildIdeaBundle(
        labels: PresetNoteTypeLabels,
        priority: PropertyDefinition,
        relatedProject: PropertyDefinition,
    ): PresetNoteTypeBundle {
        val statusProp = PropertyDefinition(
            id = IDEA_STATUS_PROPERTY_ID,
            name = labels.propIdeaStatus,
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("seed", labels.ideaSeed, SemanticColorTokens.PINK),
                PropertyOption("exploring", labels.ideaExploring, SemanticColorTokens.YELLOW),
                PropertyOption("shipped", labels.ideaShipped, SemanticColorTokens.GREEN),
                PropertyOption("archived", labels.ideaArchived, SemanticColorTokens.GRAY),
            ),
        )
        val tag = TagDefinition(
            id = IDEA_TYPE_ID,
            name = labels.ideaName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "bulb",
            colorToken = SemanticColorTokens.PINK,
            propertyBindings = listOf(
                TagPropertyBinding(
                    propertyId = IDEA_STATUS_PROPERTY_ID,
                    defaultPolicy = DefaultValuePolicy.SNAPSHOT,
                    defaultValue = JsonPrimitive("seed"),
                    order = 0,
                ),
                TagPropertyBinding(PRIORITY_PROPERTY_ID, order = 1),
                TagPropertyBinding(RELATED_PROJECT_PROPERTY_ID, order = 2),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-idea-h1", "a0", labels.tplIdeaOverview),
                emptyParagraphBlock("tpl-idea-p1", "a1"),
                headingBlock("tpl-idea-h2", "a2", labels.tplIdeaNext),
                emptyParagraphBlock("tpl-idea-p2", "a3"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.IDEA,
            tag = tag,
            properties = listOf(statusProp, priority, relatedProject),
            description = labels.ideaDesc,
            searchAliases = listOf("idea", "thought", "spark", "灵感", "想法", "随想"),
        )
    }

    /** 构造「人物 / 联系人」预置类型定义包。 */
    private fun buildPersonBundle(labels: PresetNoteTypeLabels): PresetNoteTypeBundle {
        val roleProp = PropertyDefinition(
            id = PERSON_ROLE_PROPERTY_ID,
            name = labels.propPersonRole,
            type = PropertyTypes.SELECT,
            optionInputMode = PropertyOptionInputMode.FREE,
            options = listOf(
                PropertyOption("colleague", labels.roleColleague, SemanticColorTokens.BLUE),
                PropertyOption("friend", labels.roleFriend, SemanticColorTokens.GREEN),
                PropertyOption("partner", labels.rolePartner, SemanticColorTokens.ORANGE),
                PropertyOption("mentor", labels.roleMentor, SemanticColorTokens.PURPLE),
            ),
        )
        val orgProp = PropertyDefinition(PERSON_ORG_PROPERTY_ID, labels.propPersonOrg, PropertyTypes.TEXT)
        val emailProp = PropertyDefinition(PERSON_EMAIL_PROPERTY_ID, labels.propPersonEmail, PropertyTypes.EMAIL)
        val homepageProp = PropertyDefinition(PERSON_HOMEPAGE_PROPERTY_ID, labels.propPersonHomepage, PropertyTypes.URL)
        val tag = TagDefinition(
            id = PERSON_TYPE_ID,
            name = labels.personName,
            parentTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            iconKey = "person",
            colorToken = SemanticColorTokens.ORANGE,
            propertyBindings = listOf(
                TagPropertyBinding(PERSON_ROLE_PROPERTY_ID, order = 0),
                TagPropertyBinding(PERSON_ORG_PROPERTY_ID, order = 1),
                TagPropertyBinding(PERSON_EMAIL_PROPERTY_ID, order = 2),
                TagPropertyBinding(PERSON_HOMEPAGE_PROPERTY_ID, order = 3),
            ),
            templateBlocks = listOf(
                headingBlock("tpl-person-h1", "a0", labels.tplPersonBackground),
                emptyParagraphBlock("tpl-person-p1", "a1"),
                headingBlock("tpl-person-h2", "a2", labels.tplPersonInteractions),
                emptyParagraphBlock("tpl-person-p2", "a3"),
            ),
        )
        return PresetNoteTypeBundle(
            key = PresetNoteTypeKey.PERSON,
            tag = tag,
            properties = listOf(roleProp, orgProp, emailProp, homepageProp),
            description = labels.personDesc,
            searchAliases = listOf("person", "people", "contact", "人物", "联系人", "同事", "朋友"),
        )
    }

    /** 构造二级标题模板块。 */
    private fun headingBlock(id: String, orderKey: String, text: String): Block = Block(
        id = BlockId(id),
        type = BlockTypes.HEADING,
        orderKey = orderKey,
        content = HeadingBlockContent(level = 2, richText = RichText(listOf(InlineRun(text)))),
    )

    /** 构造待办事项模板块。 */
    private fun todoBlock(id: String, orderKey: String, text: String): Block = Block(
        id = BlockId(id),
        type = BlockTypes.TODO,
        orderKey = orderKey,
        content = TodoBlockContent(checked = false, richText = RichText(listOf(InlineRun(text)))),
    )

    /** 构造引用模板块。 */
    private fun quoteBlock(id: String, orderKey: String, text: String): Block = Block(
        id = BlockId(id),
        type = BlockTypes.QUOTE,
        orderKey = orderKey,
        content = RichTextBlockContent(RichText(listOf(InlineRun(text)))),
    )

    /** 构造空白段落模板块，方便用户直接落笔。 */
    private fun emptyParagraphBlock(id: String, orderKey: String): Block = Block(
        id = BlockId(id),
        type = BlockTypes.PARAGRAPH,
        orderKey = orderKey,
        content = RichTextBlockContent(RichText()),
    )
}
