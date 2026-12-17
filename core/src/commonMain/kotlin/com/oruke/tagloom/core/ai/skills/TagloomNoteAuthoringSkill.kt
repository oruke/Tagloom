package com.oruke.tagloom.core.ai.skills

/**
 * 定义 Tagloom 官方权威的「原生 Block JSON 笔记写作规范」内置 Skill（单一事实源）。
 *
 * 本定义同时驱动：
 * 1. 内置自研 `AgentHarness` 的 `read_skill(name="tagloom-note-authoring")` 工具；
 * 2. 外部 MCP / CLI / REST 暴露的 `list_skills` 与 `read_skill`；
 * 3. 仓库根目录面向第三方 Agent 的 `skills/tagloom-note-authoring/SKILL.md`（由单测强制零漂移校验）。
 */
object TagloomNoteAuthoringSkill {
    /** 规范 Skill 名称。 */
    const val NAME: String = "tagloom-note-authoring"

    /** 当前规范语义版本。 */
    const val VERSION: String = "1.1.0"

    /** 完整 Skill 定义对象。 */
    val definition: AgentSkillDefinition = AgentSkillDefinition(
        name = NAME,
        description = "Tagloom 原生结构化 Block 与 RichText.runs JSON 权威写作规范。调用 create_note、patch_note_blocks 或需要按原生块（含 callout 提示卡片、diagram 图表、math 公式、columns 多栏、code-diff 对比、tabs 页签、base-table 表格、note-reference 嵌入与行内富文本标记）读写笔记前必须读取并遵循。",
        triggerHint = "新建笔记、局部修改正文、排版优化或使用 callout/diagram/math/columns/code-diff/tabs/表格/富文本样式前必须先读取。",
        version = VERSION,
        source = AgentSkillSource.BUILTIN,
        overview = """
# Tagloom 原生 Block JSON 写作规范

Tagloom 的权威笔记数据是强类型加密 Block 树，而不是 Markdown 文本。向 Tagloom 创建或修改笔记时（`create_note`、`patch_note_blocks`），**必须严格按底层 `Block` + `RichText.runs` JSON 编写 `blocks` 数组**，禁止把 Markdown 语法（如 `**粗体**`、`` `代码` ``、`- 列表`、`> 引用`）塞进普通文本字符串里指望自动转换。
        """.trimIndent(),
        sections = listOf(
            AgentSkillSection(
                id = "workflow",
                title = "1. 标准读写工作流",
                content = """
1. **修改前先读结构**：修改既有笔记前，先调用 `get_note(noteId, format="blocks")`（或 `get_block(noteId, blockId)`）查看目标区域的真实 `blockId`、父子层级、`_contentType` 与 `revision`。日常快速检索仍可使用默认 `format="compact"` 省 Token。
2. **递归 `children` 表达嵌套，系统生成 ID**：`blocks` 中的每个块对象只写 4 个合法字段：
   - `type`（必填）：块类型编码。
   - `content`（必填）：带 `_contentType` 的底层结构化载荷。
   - `attributes`（可选）：扩展属性对象（如 `{ "defaultCollapsed": true }` 表示打开时默认折叠，或 `note-reference` 的 `{ "referenceDisplay": "embed" }` 表示原位只读嵌入）；无特殊属性时省略。
   - `children`（可选）：嵌套子块数组（用于 `callout` 正文子块、`tabs -> tab -> 子块`、`columns -> column -> 子块`、多级列表）。
   - **禁止手写 `id`、`parentId`、`orderKey`**——系统落盘时自动分配不透明稳定 `BlockId` 与排序键。
3. **写操作精准定位**：
   - `patch_note_blocks` 支持 5 种操作：`replace_block`（传 `blockId` + `blocks`）、`insert_after_block`（传 `blockId` + `blocks`）、`prepend_blocks`（传 `blocks`）、`append_blocks`（传 `blocks`）、`remove_block`（仅传 `blockId`）。
   - `replace_block` 替换容器块（如 `callout`、`columns`）或单块时，首块保留原稳定 `blockId`，同时原子替换其原有子树并展开新的 `children`。
   - 若校验失败，工具会返回精确 JSON 路径错误（如 `blocks[1].content._contentType`），请根据报错直接修正并重试。
                """.trimIndent(),
            ),
            AgentSkillSection(
                id = "block-types",
                title = "2. Block 类型与 `_contentType` 完整对照表",
                content = """
| `type` | `content._contentType` | `content` 必填/可选字段 | `children` / `attributes` 规则 |
|---|---|---|---|
| `paragraph` | `"rich-text"` | `richText: { runs }` | 可选子块 |
| `heading` | `"heading"` | `level: 1..6`, `richText: { runs }` | 支持按级别折叠，可设 `attributes.defaultCollapsed: true` |
| `bulleted-list` | `"rich-text"` | `richText: { runs }` | 可嵌套子列表/段落，带子块时原生可折叠 |
| `numbered-list` | `"rich-text"` | `richText: { runs }` | 可嵌套子列表/段落，带子块时原生可折叠 |
| `todo` | `"todo"` | `checked: boolean`, `richText: { runs }` | 可嵌套子待办/段落 |
| `quote` | `"rich-text"` | `richText: { runs }` | **仅用于单句重点/引语**；多条提示请用 `callout` |
| `callout` | `"callout"` | `tone: "info"\|"tip"\|"warning"\|"danger"`, `title: { runs }` | **承载多块提示卡片**（段落、列表、待办、代码、表格）；禁止嵌套 `callout`/`tabs`/`tab`/`columns`/`column`；可设 `defaultCollapsed: true` 承载默认收起细节 |
| `code` | `"code"` | `language?: string`, `text: string` | 叶子块，禁止 `children`；长日志/配置可设 `defaultCollapsed: true` |
| `code-diff` | `"code-diff"` | `language?: string`, `before: string`, `after: string`, `beforeLabel?: string`, `afterLabel?: string` | 叶子块，禁止 `children`；用于展示配置/命令/代码改造前后高亮对比 |
| `diagram` | `"diagram"` | `engine?: "mermaid"`, `source: string`, `caption?: { runs }` | 叶子块，禁止 `children`；离线支持 `flowchart`/`graph`、`sequenceDiagram`、`stateDiagram-v2`、`classDiagram`、`erDiagram`、`pie`、`mindmap` |
| `math` | `"math"` | `expression: string`, `caption?: { runs }` | 叶子块，禁止 `children`；填写纯 LaTeX（不含外层 `$$`） |
| `divider` | `"divider"` | （无其他字段） | 叶子块，禁止 `children` |
| `note-reference` | `"note-reference"` | `noteId: string`, `blockId?: string` | 叶子块，禁止 `children`；`attributes.referenceDisplay` 支持 `"preview"` / `"inline"` / `"embed"`（原位只读嵌入） |
| `tabs` | `"tabs"` | （无其他字段） | 必须包含至少 1 个 `tab` 直接子块，且只能含 `tab` |
| `tab` | `"tab"` | `title: { runs }` | 只能位于 `tabs` 下；内部可放普通块/`callout`/`columns`/`base-table` |
| `columns` | `"columns"` | （无其他字段） | 必须包含 **2–4 个** `column` 直接子块；禁止嵌套 `columns` |
| `column` | `"column"` | `weight?: number`（0.2–5.0，默认 1.0） | 只能位于 `columns` 下；宽屏并排、窄屏自动垂直堆叠 |
| `base-table` | `"base-table"` | `schemaVersion: 1`, `title?: { runs }`, `columns: [...]`, `rows: [...]` | 叶子块，禁止 `children` |

> **安全边界**：`image` 与 `file` 依赖工作区真实加密 Blob，严禁由 AI 凭空创建或伪造不存在的 `blobId`。
                """.trimIndent(),
            ),
            AgentSkillSection(
                id = "richtext-marks",
                title = "3. `RichText.runs` 与 `InlineMark` 规范",
                content = """
所有富文本字段（`richText`、`title`、`caption`）必须是 `{ "runs": [ ... ] }` 对象，每个 Run 结构为：

```json
{ "text": "片段原文", "marks": [ { "type": "bold" } ] }
```

- 普通无样式文本可省略 `marks`（默认 `[]`）。
- 支持的全部 `InlineMark.type`：
  - 无参样式：`"bold"`、`"italic"`、`"underline"`、`"strikethrough"`、`"code"`（行内代码/命令/参数名）、`"math"`（行内 LaTeX 公式，`text` 写纯 LaTeX 不带 `$`）。
  - `"highlight"`：背景高亮，需传 `attributes: { "color-token": "<颜色>" }`。
  - `"text-color"`：文字着色，需传 `attributes: { "color-token": "<颜色>" }`。
  - `"link"`：超链接，必填 `attributes: { "href": "https://..." }`。
- 支持的 9 个语义 `color-token`：`"gray"`、`"red"`、`"orange"`、`"yellow"`、`"green"`、`"teal"`、`"blue"`、`"purple"`、`"pink"`。
- **严禁把 Markdown 符号写进 `text`**：例如写行内代码必须拆成独立 run 并加 `{"type":"code"}`，不能在 `text` 里写反引号 `` "`cmd`" ``；写行内公式必须加 `{"type":"math"}`，不能在 `text` 里写 `${'$'}E=mc^2${'$'}`；写粗体必须加 `{"type":"bold"}`，不能写 `"**重点**"`。
                """.trimIndent(),
            ),
            AgentSkillSection(
                id = "examples",
                title = "4. 标准原生 JSON 黄金示例",
                content = """
### 示例 A：代码块 + 带多条列表与行内代码的 `callout` 提示卡片

```json
[
  {
    "type": "code",
    "content": {
      "_contentType": "code",
      "language": "bash",
      "text": "# 覆盖写入日志文件（~ 不能放在双引号内）\nrclone sync -v Onedrive:/DRIVEX Gdrive:/DRIVEX > ~/DRIVEX.log 2>&1"
    }
  },
  {
    "type": "callout",
    "content": {
      "_contentType": "callout",
      "tone": "tip",
      "title": {
        "runs": [
          { "text": "提示", "marks": [{ "type": "bold" }] }
        ]
      }
    },
    "children": [
      {
        "type": "bulleted-list",
        "content": {
          "_contentType": "rich-text",
          "richText": {
            "runs": [
              { "text": "原写法 " },
              { "text": "\"~/DRIVEX.log\"", "marks": [{ "type": "code" }] },
              { "text": " 将 " },
              { "text": "~", "marks": [{ "type": "code" }] },
              { "text": " 放在双引号中会导致 Shell 无法展开家目录，应改用 " },
              { "text": "~/DRIVEX.log", "marks": [{ "type": "code" }] },
              { "text": " 或 " },
              { "text": "\"${'$'}HOME/DRIVEX.log\"", "marks": [{ "type": "code" }] },
              { "text": "。" }
            ]
          }
        }
      },
      {
        "type": "bulleted-list",
        "content": {
          "_contentType": "rich-text",
          "richText": {
            "runs": [
              { "text": ">", "marks": [{ "type": "code" }] },
              { "text": " 为覆盖写入，" },
              { "text": ">>", "marks": [{ "type": "code" }] },
              { "text": " 为追加写入；" },
              { "text": "2>&1", "marks": [{ "type": "code" }] },
              { "text": " 用于将标准错误一并写入日志。" }
            ]
          }
        }
      }
    ]
  }
]
```

### 示例 B：`diagram`（Mermaid）、`math`（LaTeX）、`code-diff` 与 `columns` 多栏对照

```json
[
  {
    "type": "diagram",
    "content": {
      "_contentType": "diagram",
      "engine": "mermaid",
      "source": "flowchart LR\n  A[本地编辑] --> B{加密签名}\n  B --> C[(加密快照)]",
      "caption": { "runs": [{ "text": "本地事务提交链路" }] }
    }
  },
  {
    "type": "math",
    "content": {
      "_contentType": "math",
      "expression": "H(p) = -\\sum_{i=1}^{n} p_i \\log_2 p_i",
      "caption": { "runs": [{ "text": "香农信息熵" }] }
    }
  },
  {
    "type": "code-diff",
    "content": {
      "_contentType": "code-diff",
      "language": "bash",
      "beforeLabel": "原写法（不会展开 ~）",
      "afterLabel": "推荐写法",
      "before": "rclone sync -v src: dst: > \"~/sync.log\" 2>&1",
      "after": "rclone sync -v src: dst: > \"${'$'}HOME/sync.log\" 2>&1"
    }
  },
  {
    "type": "columns",
    "content": { "_contentType": "columns" },
    "children": [
      {
        "type": "column",
        "content": { "_contentType": "column", "weight": 1.0 },
        "children": [
          { "type": "paragraph", "content": { "_contentType": "rich-text", "richText": { "runs": [{ "text": "左侧要点", "marks": [{ "type": "bold" }] }] } } }
        ]
      },
      {
        "type": "column",
        "content": { "_contentType": "column", "weight": 1.0 },
        "children": [
          { "type": "paragraph", "content": { "_contentType": "rich-text", "richText": { "runs": [{ "text": "右侧说明" }] } } }
        ]
      }
    ]
  }
]
```

### 示例 C：`tabs` 多平台页签与 `base-table` 结构化表格

```json
[
  {
    "type": "tabs",
    "content": { "_contentType": "tabs" },
    "children": [
      {
        "type": "tab",
        "content": { "_contentType": "tab", "title": { "runs": [{ "text": "Linux / macOS" }] } },
        "children": [
          {
            "type": "code",
            "content": { "_contentType": "code", "language": "bash", "text": "curl -fsSL https://example.com/install.sh | bash" }
          }
        ]
      },
      {
        "type": "tab",
        "content": { "_contentType": "tab", "title": { "runs": [{ "text": "Windows" }] } },
        "children": [
          {
            "type": "code",
            "content": { "_contentType": "code", "language": "powershell", "text": "winget install Example.Tool" }
          }
        ]
      }
    ]
  },
  {
    "type": "base-table",
    "content": {
      "_contentType": "base-table",
      "schemaVersion": 1,
      "title": { "runs": [{ "text": "常用参数对比" }] },
      "columns": [
        { "columnId": "c1", "orderKey": "0000000000", "name": { "runs": [{ "text": "参数" }] }, "type": "text" },
        { "columnId": "c2", "orderKey": "0000000001", "name": { "runs": [{ "text": "作用" }] }, "type": "text" }
      ],
      "rows": [
        {
          "rowId": "r1",
          "orderKey": "0000000000",
          "cells": {
            "c1": { "_cellType": "text", "richText": { "runs": [{ "text": "--dry-run", "marks": [{ "type": "code" }] }] } },
            "c2": { "_cellType": "text", "richText": { "runs": [{ "text": "仅演练不真正改动远端文件" }] } }
          }
        }
      ]
    }
  }
]
```
                """.trimIndent(),
            ),
            AgentSkillSection(
                id = "anti-patterns",
                title = "5. 常见反模式与自检清单",
                content = """
- **禁止把多条提示塞进多个 `quote` 块**：凡带标题、图标语义（信息/技巧/警告/危险）或内含列表/代码块的提示框，一律使用 `callout` + `children`。
- **禁止把 Mermaid 图表、LaTeX 块级公式或配置前后对比退化写进普通 `code` 块**：优先使用原生 `diagram`、`math` 与 `code-diff`。
- **不要造不存在的 `toggle` 或 `toc` 块**：需要默认收起长日志/排错说明时给 `heading` / `callout` / `code` 加 `attributes: { "defaultCollapsed": true }`；目录由编辑器实时扫描标题自动渲染。
- **禁止在 `text` 里混入 Markdown 标记**：`run.text` 始终是字面纯文本，样式全靠 `marks` 数组表达。
- **禁止凭空捏造 `blockId`、`noteId`、`blobId`、`tagId` 或 `propertyId`**：所有 ID 必须来自实际读取工具返回结果。
- **禁止在 `callout` 中直接嵌套 `callout`、`tabs` 或 `columns`，且禁止 `columns` 嵌套 `columns`**：违反 `NoteValidator` 结构约束会被拦截。
                """.trimIndent(),
            ),
        ),
    )
}
