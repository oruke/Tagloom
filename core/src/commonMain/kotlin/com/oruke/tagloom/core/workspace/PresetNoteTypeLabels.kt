package com.oruke.tagloom.core.workspace

/**
 * 定义系统推荐预置笔记类型在首次按需启用时使用的本地化名称、选项与模板标题文案。
 *
 * 与 [MemorySchemaLabels] 保持一致：仅在首次启用写入加密快照时采用当前界面语言，
 * 落盘后仍以稳定内置 ID 为准，用户可在工作区内自由重命名或二次定制。
 */
data class PresetNoteTypeLabels(
    /** 任务类型名称。 */
    val taskName: String = "任务",
    /** 任务类型一句话简介。 */
    val taskDesc: String = "跟踪行动项、优先级、截止日期与关联项目",
    /** 项目类型名称。 */
    val projectName: String = "项目",
    /** 项目类型一句话简介。 */
    val projectDesc: String = "管理阶段目标、完成进度、里程碑与协作者",
    /** 会议纪要类型名称。 */
    val meetingName: String = "会议纪要",
    /** 会议纪要一句话简介。 */
    val meetingDesc: String = "记录会议议题、参会人、核心结论与行动项",
    /** 日记类型名称。 */
    val dailyName: String = "日记",
    /** 日记一句话简介。 */
    val dailyDesc: String = "按天记录计划、思考与复盘，新建自动填当日日期",
    /** 技术方案类型名称。 */
    val designDocName: String = "技术方案",
    /** 技术方案一句话简介。 */
    val designDocDesc: String = "沉淀架构方案、ADR 决策与技术选型评审",
    /** 问题排查类型名称。 */
    val issueName: String = "问题排查",
    /** 问题排查一句话简介。 */
    val issueDesc: String = "记录故障现象、复现环境、根因分析与修复验证",
    /** 书影音类型名称。 */
    val readingName: String = "书影音",
    /** 书影音一句话简介。 */
    val readingDesc: String = "整理书籍、文章、视频或播客的阅读进度、评分与摘录",
    /** 灵感类型名称。 */
    val ideaName: String = "灵感",
    /** 灵感一句话简介。 */
    val ideaDesc: String = "捕捉碎片想法并追踪验证与落地状态",
    /** 人物类型名称。 */
    val personName: String = "人物",
    /** 人物一句话简介。 */
    val personDesc: String = "沉淀协作联系人、角色、组织与互动记录",

    // ---------- 共享属性名称 ----------
    /** 共享优先级属性名称。 */
    val propPriority: String = "优先级",
    /** 共享进度属性名称。 */
    val propProgress: String = "进度",
    /** 共享评分属性名称。 */
    val propRating: String = "评分",
    /** 共享关联项目属性名称。 */
    val propRelatedProject: String = "关联项目",
    /** 共享相关人物属性名称。 */
    val propRelatedPeople: String = "相关人物",
    /** 共享截止/目标日期属性名称。 */
    val propDueDate: String = "截止日期",
    /** 通用内置日期属性回退名称。 */
    val propDate: String = "日期",
    /** 共享来源链接属性名称。 */
    val propSourceUrl: String = "来源链接",

    // ---------- 专属属性名称 ----------
    /** 任务状态属性名称。 */
    val propTaskStatus: String = "任务状态",
    /** 项目状态属性名称。 */
    val propProjectStatus: String = "项目状态",
    /** 会议时间属性名称。 */
    val propMeetingTime: String = "会议时间",
    /** 日记状态/心情属性名称。 */
    val propDailyMood: String = "状态",
    /** 技术方案状态属性名称。 */
    val propDesignStatus: String = "方案状态",
    /** 技术栈多选属性名称。 */
    val propTechStack: String = "技术栈",
    /** 问题排查状态属性名称。 */
    val propIssueStatus: String = "问题状态",
    /** 复现环境属性名称。 */
    val propIssueEnv: String = "复现环境",
    /** 书影音媒介类型属性名称。 */
    val propMediaKind: String = "媒介类型",
    /** 书影音阅读状态属性名称。 */
    val propReadingStatus: String = "阅读状态",
    /** 书影音作者属性名称。 */
    val propAuthor: String = "作者",
    /** 灵感状态属性名称。 */
    val propIdeaStatus: String = "灵感状态",
    /** 人物角色/关系属性名称。 */
    val propPersonRole: String = "关系 / 角色",
    /** 人物组织/公司属性名称。 */
    val propPersonOrg: String = "组织 / 公司",
    /** 人物邮箱属性名称。 */
    val propPersonEmail: String = "邮箱",
    /** 人物主页属性名称。 */
    val propPersonHomepage: String = "主页",

    // ---------- 通用与专属选项文案 ----------
    /** 优先级：高。 */
    val priorityHigh: String = "高",
    /** 优先级：中。 */
    val priorityMedium: String = "中",
    /** 优先级：低。 */
    val priorityLow: String = "低",

    /** 任务状态：待办。 */
    val taskTodo: String = "待办",
    /** 任务状态：进行中。 */
    val taskInProgress: String = "进行中",
    /** 任务状态：已阻塞。 */
    val taskBlocked: String = "已阻塞",
    /** 任务状态：已完成。 */
    val taskDone: String = "已完成",

    /** 项目状态：规划中。 */
    val projectPlanning: String = "规划中",
    /** 项目状态：进行中。 */
    val projectActive: String = "进行中",
    /** 项目状态：已暂停。 */
    val projectPaused: String = "已暂停",
    /** 项目状态：已归档。 */
    val projectArchived: String = "已归档",

    /** 日记状态：充实。 */
    val moodFulfilled: String = "充实",
    /** 日记状态：平稳。 */
    val moodCalm: String = "平稳",
    /** 日记状态：疲惫。 */
    val moodTired: String = "疲惫",
    /** 日记状态：灵感爆发。 */
    val moodInspired: String = "灵感爆发",

    /** 方案状态：草案。 */
    val designDraft: String = "草案",
    /** 方案状态：评审中。 */
    val designReview: String = "评审中",
    /** 方案状态：已采纳。 */
    val designAccepted: String = "已采纳",
    /** 方案状态：已废弃。 */
    val designDeprecated: String = "已废弃",

    /** 问题状态：待排查。 */
    val issueTriage: String = "待排查",
    /** 问题状态：处理中。 */
    val issueInvestigating: String = "处理中",
    /** 问题状态：已解决。 */
    val issueResolved: String = "已解决",
    /** 问题状态：已关闭。 */
    val issueClosed: String = "已关闭",

    /** 媒介类型：书籍。 */
    val mediaBook: String = "书籍",
    /** 媒介类型：文章。 */
    val mediaArticle: String = "文章",
    /** 媒介类型：视频。 */
    val mediaVideo: String = "视频",
    /** 媒介类型：播客。 */
    val mediaPodcast: String = "播客",

    /** 阅读状态：想看。 */
    val readingWant: String = "想看",
    /** 阅读状态：进行中。 */
    val readingInProgress: String = "进行中",
    /** 阅读状态：已完成。 */
    val readingFinished: String = "已完成",

    /** 灵感状态：萌芽。 */
    val ideaSeed: String = "萌芽",
    /** 灵感状态：验证中。 */
    val ideaExploring: String = "验证中",
    /** 灵感状态：已落地。 */
    val ideaShipped: String = "已落地",
    /** 灵感状态：归档。 */
    val ideaArchived: String = "归档",

    /** 人物角色：同事。 */
    val roleColleague: String = "同事",
    /** 人物角色：朋友。 */
    val roleFriend: String = "朋友",
    /** 人物角色：合作方。 */
    val rolePartner: String = "合作方",
    /** 人物角色：导师。 */
    val roleMentor: String = "导师",

    // ---------- 模板标题文案 ----------
    /** 任务模板小节 1。 */
    val tplTaskGoal: String = "目标与验收",
    /** 任务模板默认待办提示。 */
    val tplTaskFirstTodo: String = "拆解关键执行步骤",
    /** 任务模板小节 2。 */
    val tplTaskLog: String = "执行记录",

    /** 项目模板小节 1。 */
    val tplProjectGoal: String = "项目目标",
    /** 项目模板小节 2。 */
    val tplProjectMilestones: String = "里程碑",
    /** 项目模板默认里程碑待办。 */
    val tplProjectFirstMilestone: String = "明确首个阶段交付物",
    /** 项目模板小节 3。 */
    val tplProjectRisks: String = "关键决策与风险",

    /** 会议模板小节 1。 */
    val tplMeetingAgenda: String = "会议议题",
    /** 会议模板小节 2。 */
    val tplMeetingDecisions: String = "核心结论",
    /** 会议模板小节 3。 */
    val tplMeetingActions: String = "行动项",
    /** 会议模板默认行动项。 */
    val tplMeetingFirstAction: String = "明确负责人与跟进时间",

    /** 日记模板小节 1。 */
    val tplDailyPlan: String = "今日计划",
    /** 日记模板默认计划项。 */
    val tplDailyFirstPlan: String = "今天最值得推进的一件事",
    /** 日记模板小节 2。 */
    val tplDailyNotes: String = "记录与思考",
    /** 日记模板小节 3。 */
    val tplDailyReview: String = "晚间复盘",

    /** 技术方案模板小节 1。 */
    val tplDesignBackground: String = "背景与目标",
    /** 技术方案模板小节 2。 */
    val tplDesignProposal: String = "方案设计",
    /** 技术方案模板小节 3。 */
    val tplDesignRisks: String = "风险与备选方案",

    /** 问题排查模板小节 1。 */
    val tplIssueSymptoms: String = "现象与复现步骤",
    /** 问题排查模板小节 2。 */
    val tplIssueRootCause: String = "根因分析",
    /** 问题排查模板小节 3。 */
    val tplIssueResolution: String = "解决方案与验证",

    /** 书影音模板小节 1。 */
    val tplReadingHighlights: String = "核心观点与摘录",
    /** 书影音模板默认摘录。 */
    val tplReadingQuotePlaceholder: String = "摘录最触动自己的一句话或关键论点",
    /** 书影音模板小节 2。 */
    val tplReadingNotes: String = "个人思考",

    /** 灵感模板小节 1。 */
    val tplIdeaOverview: String = "灵感概述",
    /** 灵感模板小节 2。 */
    val tplIdeaNext: String = "延展与验证思路",

    /** 人物模板小节 1。 */
    val tplPersonBackground: String = "背景简介",
    /** 人物模板小节 2。 */
    val tplPersonInteractions: String = "互动与协作记录",
) {
    companion object {
        /**
         * 返回面向英文界面的预置笔记类型默认文案集合。
         *
         * @return 英文文案集合。
         */
        fun english(): PresetNoteTypeLabels = PresetNoteTypeLabels(
            taskName = "Task",
            taskDesc = "Track action items, priority, due date, and related projects",
            projectName = "Project",
            projectDesc = "Manage goals, completion progress, milestones, and collaborators",
            meetingName = "Meeting",
            meetingDesc = "Capture agenda, attendees, key decisions, and follow-up actions",
            dailyName = "Daily Note",
            dailyDesc = "Daily plan, notes, and reflection with today's date prefilled",
            designDocName = "Design Doc",
            designDocDesc = "Document architecture designs, ADRs, and technical trade-offs",
            issueName = "Issue",
            issueDesc = "Log symptoms, reproduction steps, root cause, and verified fixes",
            readingName = "Reading",
            readingDesc = "Organize books, articles, videos, or podcasts with progress and rating",
            ideaName = "Idea",
            ideaDesc = "Capture rough thoughts and track exploration through delivery",
            personName = "Person",
            personDesc = "Keep collaborator context, roles, contact info, and interaction notes",
            propPriority = "Priority",
            propProgress = "Progress",
            propRating = "Rating",
            propRelatedProject = "Project",
            propRelatedPeople = "People",
            propDueDate = "Due date",
            propDate = "Date",
            propSourceUrl = "Source URL",
            propTaskStatus = "Task status",
            propProjectStatus = "Project status",
            propMeetingTime = "Meeting time",
            propDailyMood = "Mood",
            propDesignStatus = "Design status",
            propTechStack = "Tech stack",
            propIssueStatus = "Issue status",
            propIssueEnv = "Environment",
            propMediaKind = "Media type",
            propReadingStatus = "Reading status",
            propAuthor = "Author",
            propIdeaStatus = "Idea status",
            propPersonRole = "Role",
            propPersonOrg = "Organization",
            propPersonEmail = "Email",
            propPersonHomepage = "Homepage",
            priorityHigh = "High",
            priorityMedium = "Medium",
            priorityLow = "Low",
            taskTodo = "To do",
            taskInProgress = "In progress",
            taskBlocked = "Blocked",
            taskDone = "Done",
            projectPlanning = "Planning",
            projectActive = "Active",
            projectPaused = "Paused",
            projectArchived = "Archived",
            moodFulfilled = "Fulfilled",
            moodCalm = "Calm",
            moodTired = "Tired",
            moodInspired = "Inspired",
            designDraft = "Draft",
            designReview = "In review",
            designAccepted = "Accepted",
            designDeprecated = "Deprecated",
            issueTriage = "Triage",
            issueInvestigating = "Investigating",
            issueResolved = "Resolved",
            issueClosed = "Closed",
            mediaBook = "Book",
            mediaArticle = "Article",
            mediaVideo = "Video",
            mediaPodcast = "Podcast",
            readingWant = "Want to read",
            readingInProgress = "Reading",
            readingFinished = "Finished",
            ideaSeed = "Seed",
            ideaExploring = "Exploring",
            ideaShipped = "Shipped",
            ideaArchived = "Archived",
            roleColleague = "Colleague",
            roleFriend = "Friend",
            rolePartner = "Partner",
            roleMentor = "Mentor",
            tplTaskGoal = "Goal & acceptance",
            tplTaskFirstTodo = "Break down the key execution steps",
            tplTaskLog = "Progress log",
            tplProjectGoal = "Project goal",
            tplProjectMilestones = "Milestones",
            tplProjectFirstMilestone = "Define the first deliverable",
            tplProjectRisks = "Decisions & risks",
            tplMeetingAgenda = "Agenda",
            tplMeetingDecisions = "Key decisions",
            tplMeetingActions = "Action items",
            tplMeetingFirstAction = "Assign owner and due date",
            tplDailyPlan = "Today's plan",
            tplDailyFirstPlan = "Most important thing to move forward today",
            tplDailyNotes = "Notes & thoughts",
            tplDailyReview = "Evening review",
            tplDesignBackground = "Context & goals",
            tplDesignProposal = "Proposed design",
            tplDesignRisks = "Risks & alternatives",
            tplIssueSymptoms = "Symptoms & reproduction",
            tplIssueRootCause = "Root cause",
            tplIssueResolution = "Fix & verification",
            tplReadingHighlights = "Key takeaways & quotes",
            tplReadingQuotePlaceholder = "Capture the most resonant quote or argument",
            tplReadingNotes = "Personal reflections",
            tplIdeaOverview = "Overview",
            tplIdeaNext = "Next steps & validation",
            tplPersonBackground = "Background",
            tplPersonInteractions = "Interactions & notes",
        )
    }
}
