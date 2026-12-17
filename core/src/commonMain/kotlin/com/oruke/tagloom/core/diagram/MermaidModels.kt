package com.oruke.tagloom.core.diagram

/**
 * 封装一次 Mermaid 源码解析结果；失败时保留 1-based 行号与中文错误提示供源码降级展示。
 */
data class MermaidParseResult(
    /** 成功解析出的结构化图表 AST；失败时为空。 */
    val diagram: MermaidDiagram? = null,
    /** 解析失败对应的 1-based 源码行号；成功或全局错误时可为空。 */
    val errorLine: Int? = null,
    /** 面向用户的中文解析失败说明；成功时为空。 */
    val errorMessage: String? = null,
) {
    /** 当前解析是否成功产出可渲染图表。 */
    val isSuccess: Boolean get() = diagram != null && errorMessage == null
}

/**
 * 定义 Tagloom 原生离线支持的 7 类 Mermaid 图表抽象语法树。
 */
sealed interface MermaidDiagram {
    /** 图表类型的中文展示名。 */
    val displayTypeName: String
}

/**
 * 流程图方向枚举。
 */
enum class FlowDirection {
    /** 自上而下（Top to Down / Top to Bottom）。 */
    TOP_DOWN,

    /** 自下而上（Bottom to Top）。 */
    BOTTOM_TOP,

    /** 自左向右（Left to Right）。 */
    LEFT_RIGHT,

    /** 自右向左（Right to Left）。 */
    RIGHT_LEFT,
}

/**
 * 流程图节点外观形状。
 */
enum class FlowNodeShape {
    /** 矩形 `[text]`。 */
    RECT,

    /** 圆角矩形 `(text)`。 */
    ROUNDED,

    /** 胶囊形 `([text])`。 */
    STADIUM,

    /** 菱形判断 `{text}`。 */
    DIAMOND,

    /** 圆形 `((text))`。 */
    CIRCLE,

    /** 数据库圆柱 `[(text)]`。 */
    CYLINDER,

    /** 六边形 `{{text}}`。 */
    HEXAGON,
}

/**
 * 流程图连线样式。
 */
enum class FlowEdgeStyle {
    /** 实线箭头 `-->`。 */
    SOLID_ARROW,

    /** 虚线箭头 `-.->`。 */
    DOTTED_ARROW,

    /** 加粗箭头 `==>`。 */
    THICK_ARROW,

    /** 无箭头实线 `---`。 */
    OPEN_LINE,

    /** 双向箭头 `<-->`。 */
    BIDIRECTIONAL_ARROW,
}

/**
 * 流程图单个节点定义。
 */
data class FlowNode(
    /** 节点唯一标识。 */
    val id: String,
    /** 节点展示文案。 */
    val label: String,
    /** 节点形状。 */
    val shape: FlowNodeShape = FlowNodeShape.RECT,
    /** 所属子图标识；顶层节点为空。 */
    val subgraphId: String? = null,
)

/**
 * 流程图有向/无向连线定义。
 */
data class FlowEdge(
    /** 起点节点 ID。 */
    val fromId: String,
    /** 终点节点 ID。 */
    val toId: String,
    /** 连线样式。 */
    val style: FlowEdgeStyle = FlowEdgeStyle.SOLID_ARROW,
    /** 可选连线标签。 */
    val label: String? = null,
)

/**
 * 流程图子图分组。
 */
data class FlowSubgraph(
    /** 子图唯一标识。 */
    val id: String,
    /** 子图标题。 */
    val title: String,
    /** 归属该子图的节点 ID 列表。 */
    val nodeIds: List<String>,
)

/**
 * Mermaid 流程图（`flowchart` / `graph`）结构化模型。
 */
data class MermaidFlowchart(
    /** 布局方向。 */
    val direction: FlowDirection,
    /** 按声明顺序排列的节点列表。 */
    val nodes: List<FlowNode>,
    /** 连线列表。 */
    val edges: List<FlowEdge>,
    /** 子图分组列表。 */
    val subgraphs: List<FlowSubgraph> = emptyList(),
) : MermaidDiagram {
    override val displayTypeName: String = "流程图"
}

/**
 * 时序图参与者（`participant` / `actor`）。
 */
data class SequenceParticipant(
    /** 参与者编码标识。 */
    val id: String,
    /** 参与者展示名称。 */
    val label: String,
    /** 是否以人形角色样式渲染（`actor`）。 */
    val isActor: Boolean = false,
)

/**
 * 时序图事件抽象。
 */
sealed interface SequenceEvent

/**
 * 时序图参与者之间的消息传递。
 */
data class SequenceMessage(
    /** 发送方 ID。 */
    val fromId: String,
    /** 接收方 ID。 */
    val toId: String,
    /** 消息标签文本。 */
    val label: String,
    /** 是否为虚线返回消息。 */
    val dashed: Boolean = false,
    /** 是否绘制闭合箭头。 */
    val hasArrow: Boolean = true,
) : SequenceEvent

/**
 * 时序图附注框（`Note left of` / `Note right of` / `Note over`）。
 */
data class SequenceNote(
    /** 附注覆盖的参与者 ID 列表（1 个或 2 个）。 */
    val participantIds: List<String>,
    /** 附注内容文本。 */
    val text: String,
) : SequenceEvent

/**
 * 时序图组合片段框（`alt` / `opt` / `loop` / `par` 等）。
 */
data class SequenceGroupStart(
    /** 分组关键词（如 `alt` / `else` / `opt` / `loop`）。 */
    val kind: String,
    /** 分组条件说明。 */
    val label: String,
) : SequenceEvent

/**
 * 时序图组合片段结束标记。
 */
data object SequenceGroupEnd : SequenceEvent

/**
 * Mermaid 时序图（`sequenceDiagram`）结构化模型。
 */
data class MermaidSequenceDiagram(
    /** 按出现顺序排列的参与者列表。 */
    val participants: List<SequenceParticipant>,
    /** 按时间顺序排列的消息与分组事件列表。 */
    val events: List<SequenceEvent>,
) : MermaidDiagram {
    override val displayTypeName: String = "时序图"
}

/**
 * 状态图单个状态节点。
 */
data class StateNode(
    /** 状态标识；起止伪状态使用 `__start__` / `__end__`。 */
    val id: String,
    /** 状态展示文案。 */
    val label: String,
    /** 是否为起始伪状态。 */
    val isStart: Boolean = false,
    /** 是否为终止伪状态。 */
    val isEnd: Boolean = false,
)

/**
 * 状态图状态转移边。
 */
data class StateTransition(
    /** 源状态 ID。 */
    val fromId: String,
    /** 目标状态 ID。 */
    val toId: String,
    /** 转移触发条件标签。 */
    val label: String? = null,
)

/**
 * Mermaid 状态图（`stateDiagram` / `stateDiagram-v2`）结构化模型。
 */
data class MermaidStateDiagram(
    /** 状态节点列表。 */
    val states: List<StateNode>,
    /** 状态转移列表。 */
    val transitions: List<StateTransition>,
) : MermaidDiagram {
    override val displayTypeName: String = "状态图"
}

/**
 * 类图单个类定义。
 */
data class ClassNode(
    /** 类名标识。 */
    val name: String,
    /** 构造型注解（如 `<<interface>>`）。 */
    val stereotype: String? = null,
    /** 属性成员列表。 */
    val fields: List<String> = emptyList(),
    /** 方法成员列表。 */
    val methods: List<String> = emptyList(),
)

/**
 * 类图类间关系。
 */
data class ClassRelation(
    /** 左侧类名。 */
    val fromName: String,
    /** 右侧类名。 */
    val toName: String,
    /** 关系连接符号（如 `<|--`、`*--`、`o--`、`-->`、`..>`）。 */
    val symbol: String,
    /** 可选关系说明标签。 */
    val label: String? = null,
)

/**
 * Mermaid 类图（`classDiagram`）结构化模型。
 */
data class MermaidClassDiagram(
    /** 类定义列表。 */
    val classes: List<ClassNode>,
    /** 类间关系列表。 */
    val relations: List<ClassRelation>,
) : MermaidDiagram {
    override val displayTypeName: String = "类图"
}

/**
 * ER 图单个实体定义。
 */
data class ErEntity(
    /** 实体名称。 */
    val name: String,
    /** 实体属性行列表（如 `string id PK`）。 */
    val attributes: List<String> = emptyList(),
)

/**
 * ER 图实体关系。
 */
data class ErRelation(
    /** 左侧实体名。 */
    val fromEntity: String,
    /** 右侧实体名。 */
    val toEntity: String,
    /** 左侧基数符号（如 `||` / `}o`）。 */
    val leftCardinality: String,
    /** 右侧基数符号（如 `o{` / `||`）。 */
    val rightCardinality: String,
    /** 是否为虚线非识别关系。 */
    val dashed: Boolean = false,
    /** 关系动作标签。 */
    val label: String? = null,
)

/**
 * Mermaid 实体关系图（`erDiagram`）结构化模型。
 */
data class MermaidErDiagram(
    /** 实体列表。 */
    val entities: List<ErEntity>,
    /** 关系列表。 */
    val relations: List<ErRelation>,
) : MermaidDiagram {
    override val displayTypeName: String = "ER 图"
}

/**
 * 饼图单个扇区。
 */
data class PieSlice(
    /** 扇区标签。 */
    val label: String,
    /** 非负数值。 */
    val value: Double,
)

/**
 * Mermaid 饼图（`pie`）结构化模型。
 */
data class MermaidPieChart(
    /** 可选饼图标题。 */
    val title: String? = null,
    /** 是否显示原始数据值（`showData`）。 */
    val showData: Boolean = false,
    /** 扇区列表。 */
    val slices: List<PieSlice>,
) : MermaidDiagram {
    override val displayTypeName: String = "饼图"
}

/**
 * 思维导图递归树节点。
 */
data class MindmapNode(
    /** 节点展示文案。 */
    val label: String,
    /** 节点外框样式。 */
    val shape: FlowNodeShape = FlowNodeShape.ROUNDED,
    /** 子分支节点列表。 */
    val children: List<MindmapNode> = emptyList(),
)

/**
 * Mermaid 思维导图（`mindmap`）结构化模型。
 */
data class MermaidMindmap(
    /** 思维导图根节点。 */
    val root: MindmapNode,
) : MermaidDiagram {
    override val displayTypeName: String = "思维导图"
}
