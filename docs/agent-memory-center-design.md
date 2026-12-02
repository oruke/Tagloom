# Tagloom Agent 记忆中心设计方案

状态：设计已定稿（ADR-018），按三阶段持续落地。

本方案将 Tagloom 升级为面向**外部 Agent（Claude Code、Codex、Antigravity、OpenCode 等，覆盖本机、局域网与远程 SSH 开发机）**以及 **Tagloom 内置 `AgentHarness`** 的统一加密记忆中心。设计严格遵守 Tagloom 架构铁律：已确认本地加密快照为唯一真相源、单写入者租约、可重建派生索引、`AiAccessPolicy` 确定性门禁以及自部署同步服务端零知识只存密文。

---

## 1. 核心架构与拍板决策

```mermaid
flowchart LR
    EXT1["本机外部 Agent<br/>Claude Code / Codex / Antigravity"] -->|stdio MCP / HTTP / CLI| D
    EXT2["局域网与远程 SSH Agent"] -->|HTTPS / Tailscale / SSH 隧道<br/>Streamable HTTP MCP /mcp| D
    GUI["Tagloom Desktop GUI<br/>(DaemonWorkspaceGateway)"] -->|本机 HTTP + SSE 变更流| D

    subgraph D["tagloom-daemon（本机唯一工作区宿主）"]
        AUTH["持久化可撤销 Agent Token<br/>(本机 DPAPI 加密保存)"]
        GATE["AiAccessPolicy 硬门禁<br/>(ALLOW / REFERENCE_ONLY / LOCKED)"]
        MEM["记忆应用服务<br/>bootstrap / recall / remember / forget"]
        TX["TransactionCoordinator<br/>加密快照 + Change DAG + 加密审计"]
        IDX["可重建加密 SQLite 派生索引<br/>FTS5 + 属性/双链 + 命中统计 + 可选向量(RRF)"]
        SYNC["后台双向密文同步调度"]
    end

    D -->|仅密文同步| SRV["自部署盲同步 Server"]
    SRV <-->|仅密文同步| AND["Tagloom Android<br/>(进程内宿主 + 内置 Agent)"]
```

1. **统一服务主体**：外部 Agent 与内置 `AgentHarness` 共用同一套记忆中心、同一套语义记忆工具与同一套权限门禁。
2. **存储形态**：存放在当前主工作区，建模为系统内置笔记类型 **`记忆`**（继承根 `Note`），复用加密快照、Change DAG 历史、双链、结构化属性、Database 视图与 Windows/Android 双向密文同步。
3. **混合分层模型**：极少数 **`核心常驻（core）`** 记忆供开场全量加载，搭配按事实/决策/踩坑/项目知识拆分的 **`常规按需（regular）`** 与 **`临时（ephemeral）`** 记忆；同主题通过稳定 `memoryKey` 原位更新，冲突或过时通过 `supersedesMemoryId` 取代旧条并建立双向链接。
4. **外部受信任直写**：经持有者授权开启直写的本机/受控 Agent 对「记忆」及全部 `ALLOW` 笔记可直接免审批落盘（仍经 `TransactionCoordinator`、`expectedRevision` 乐观锁与加密审计）；`REFERENCE_ONLY` 与 `LOCKED` 继续由 `AiAccessPolicy` 硬拦截；`delete_note` 与 `export_note` 保持二次确认。
5. **内置 Agent 差异化交互**：新会话自动注入「核心常驻记忆」（偏好可关；无痕会话仅读不写）；内置 Agent 调用 `memory_remember` / `memory_forget` 免 Diff 直接落盘并在对话流展示轻量轨迹条与跳转入口；修改普通手写笔记继续保留双方位共享原位 Diff 审阅。
6. **常驻唯一宿主 `tagloom-daemon` + Desktop 客户端化**：`tagloom-daemon` 永远作为本机唯一工作区宿主，独占单写入者租约与后台双向密文同步；Desktop GUI 通过 `DaemonWorkspaceGateway` 连接本机 Daemon（Android 维持进程内实现）；关窗可最小化系统托盘，关闭桌面进程不会锁定工作区或中断外部 Agent。
7. **自动解锁与持久鉴权**：Daemon 支持按需自启或随开机启动；无 PIN 工作区复用 Windows DPAPI 自动解锁，启用 PIN/密码时等待一次桌面或 CLI 解锁；按 Agent 签发可撤销的长期 Token（本机 DPAPI 保护），锁定时严格返回 `workspace_locked`，重新解锁后 MCP 客户端自动恢复。
8. **跨机与远程接入**：Daemon 原生提供 **Streamable HTTP MCP（`/mcp`）** + stdio MCP + HTTP REST/CLI；默认仅监听回环地址（支持经 SSH 隧道 / Tailscale / HTTPS 反代与可信 Host 白名单安全暴露，也支持显式配置局域网绑定 + TLS）；自部署同步服务端维持零知识。
9. **渐进混合召回**：开箱即用「核心记忆全量加载 + 记忆目录索引 + 增强 FTS5/BM25 与结构化属性过滤」；打通 `HybridSearchService` 接入可重建加密 SQLite 向量表，在 AI 设置中可选配 Embedding 模型（云端 API 或本机 Ollama），严格仅对 `ALLOW` 笔记建向量，未配时无缝回退。
10. **高信号写入纪律与 UI 隔离**：高信号主动静默记录 + 轻量告知，不记临时流水账和明文口令/Token；侧栏新增受保护内置 **`记忆中心`** Database 投影页，默认将「记忆」类型排除出「最近笔记」以防噪声淹没手写笔记；Daemon 后台不自动跑 LLM 烧 Token，支持在记忆中心一键唤起内置 Agent 执行按需整理去重。

---

## 2. 内置「记忆」笔记类型 Schema 与「记忆中心」视图

### 2.1 稳定身份与内置属性（`MemoryNoteSchemas`）

所有身份均为稳定不透明常量，不按显示名称识别；已有工作区打开时自动补齐缺失定义（不覆盖用户自定义名称或既有属性）。

| 对象 | 稳定 ID | 类型 / 约束 | 预设选项 ID |
| --- | --- | --- | --- |
| 笔记类型「记忆」 | `builtin-memory-note-type` | `TagDefinition`，继承 `default-note-tag`，图标 `memory` | — |
| 记忆层级 | `builtin-memory-tier-property` | `SELECT`（固定选项，默认 `regular`） | `core`（核心常驻）、`regular`（常规按需）、`ephemeral`（临时） |
| 记忆分类 | `builtin-memory-category-property` | `SELECT`（固定选项，默认 `fact`） | `preference`（偏好）、`fact`（事实）、`decision`（决策）、`lesson`（踩坑经验）、`project`（项目上下文）、`person`（人物关系） |
| 作用域 | `builtin-memory-scope-property` | `SELECT`（自由选项 `FREE`，默认 `global`） | `global`（全局）；支持按项目名动态创建选项 |
| 记忆状态 | `builtin-memory-status-property` | `SELECT`（固定选项，默认 `active`） | `active`（有效）、`outdated`（已过时）、`superseded`（已取代） |
| 记忆键 `memoryKey` | `builtin-memory-key-property` | `TEXT`（稳定唯一业务键，如 `pref:coding-style`） | — |
| 来源 Agent | `builtin-memory-source-agent-property` | `TEXT`（如 `claude-code`、`codex`、`tagloom-builtin`） | — |
| 重要度 | `builtin-memory-importance-property` | `SELECT`（固定选项，默认 `medium`） | `high`（高）、`medium`（中）、`low`（低） |

高频读取产生的「最近命中时间」与「命中次数」**绝不写入权威 Note 快照**（避免读取触发 Change 日志和同步风暴），统一写入本地加密可重建 SQLite 派生表 `memory_access_stats`。

### 2.2 「记忆中心」内置投影页与「最近笔记」噪声隔离

- 在 `SystemDatabaseDefinitions` 新增受保护页面 `builtin-memory-center-page` 与内置数据集 `builtin-memory-center-database`，绑定 `sourceTypeId = builtin-memory-note-type`（`includeDescendants = true`）。
- 侧栏位于「全部笔记」下方展示 **`记忆中心`** 入口并显示有效记忆计数；支持表格、按分类/层级/状态看板与画廊视图，附一键唤起内置 Agent 执行「梳理去重」的快捷按钮。
- 侧栏 **`最近笔记 Top 5`** 默认过滤 `MemoryNoteSchemas.TYPE_ID` 及其子类型，避免 Agent 自动记录刷屏手写笔记；「全部笔记」保留全部笔记（含记忆）并支持按类型快速筛选。

---

## 3. 高层语义记忆工具与持久化授权

### 3.1 四个高层语义记忆工具

新增 4 个跨 MCP / CLI / 内置 `AgentHarness` 共享的工具定义，同时完整保留现有 19 个通用笔记工具：

| 工具名 | 所需 Scope | 核心入参 | 行为规约 |
| --- | --- | --- | --- |
| `memory_bootstrap` | `READ_NOTES` | `scope?`, `maxCoreItems?`, `maxScopeSummaryItems?`, `includeCatalog?` | 1 次调用返回全部有效 `core` 核心记忆正文、当前 `scope` 下高优先/近期有效记忆摘要，以及精简记忆标题目录，供新会话极低 Token 冷启动 |
| `memory_recall` | `SEARCH_NOTES` | `query`, `scope?`, `category?`, `tiers?`, `includeInactive?`, `includeNotes?`, `limit?` | 执行增强 FTS5 / 结构化属性过滤；若已配置 Embedding 且存在向量表，自动通过 `HybridSearchService` 融合关键词与向量排名；优先加权 `global` + 当前 `scope` 与重要度；严格分页前应用 `AiAccessPolicy` 与 Token `allowedScopes`；可选 `includeNotes=true` 联查普通 `ALLOW` 笔记 |
| `memory_remember` | `WRITE_NOTES` | `title`, `content`, `memoryKey?`, `noteId?`, `expectedRevision?`, `category?`, `scope?`, `tier?`, `importance?`, `tags?`, `sourceAgent?`, `supersedesMemoryId?`, `relatedNoteIds?`, `mode?` | 自动补齐内置 `记忆` schema 与自由 `scope` 选项；命中相同 `memoryKey`（或给定 `noteId`）时自动原位更新/追加并保留 Change 历史；提供 `supersedesMemoryId` 时同事务将旧记忆标记为 `superseded` 并建立反向链接；新建时执行本地标题/FTS/向量相似度扫描并在结果中返回 `possibleDuplicates` 提示（绝不自动跑后台 LLM）；校验内容拒绝明显明文密钥/Token 模式 |
| `memory_forget` | `WRITE_NOTES` | `noteId?`, `memoryKey?`, `reason?`, `status?`（`outdated` / `superseded`）, `supersededByNoteId?` | 软标记记忆为 `outdated` 或 `superseded` 并在正文尾部追加带时间戳的原因记录，绝不物理删除，可随时在 Tagloom 中恢复 |

### 3.2 持久化可撤销 Agent Token 与全库受信任直写

- `AgentPrincipal` 扩展两个确定性字段：
  - `trustedDirectWrite: Boolean = false`：当为 `true` 时，对 `CREATE_NOTE` / `UPDATE_NOTE` / `ADD_TAG_TO_NOTE` / `PATCH_NOTE_BLOCKS` / `UPDATE_NOTE_METADATA` / `MEMORY_REMEMBER` / `MEMORY_FORGET` 判定 `confirmationLevel = NONE`，直接经 `TransactionCoordinator` 原子落盘并写加密审计；`DELETE_NOTE` 与 `EXPORT_NOTE` 始终维持 `AgentConfirmationLevel.SECOND`，不受直写开关影响。
  - `allowedScopes: Set<String>? = null`：可选记忆作用域白名单；为空表示全域互通，非空时限制 `memory_bootstrap` / `memory_recall` / `memory_remember` / `memory_forget` 仅访问指定作用域（始终允许显式包含 `global`）。
- 持久化 Agent Token 登记文件存放于本机应用私有目录，仅保存不可逆 SHA-256 Token 摘要、人类可读名称（如 `claude-code-win`、`codex-ssh`）、权限配置与创建时间，由 Windows DPAPI（或其他平台安全目录权限）保护；工作区锁定时仍强制返回 `423 workspace_locked`，重新解锁后现有 MCP 客户端自动恢复工作。

---

## 4. `tagloom-daemon` 常驻唯一宿主、Desktop 客户端化与 Streamable HTTP MCP

### 4.1 单宿主进程边界与 Desktop 客户端化

- **`tagloom-daemon`**（位于 `app:desktopApp` 的独立无头入口 `TagloomDaemonMainKt`，并可通过桌面发行包 `--daemon` 参数或 Gradle 任务启动）持有唯一的 `DesktopWorkspaceManager`、`DesktopWorkspaceGateway`、单写入者租约、加密 SQLite 索引、后台双向密文同步调度器与 Ktor HTTP 引擎。
- 启动策略：
  1. 支持配置随系统自启或由 Desktop GUI / CLI 按需自动拉起；
  2. 通过本机状态目录中的受限发现文件（记录 PID、本机回环地址、协议版本，绝不写明文笔记或工作区主密钥）防重复启动；
  3. 若最近登记工作区采用 Windows DPAPI 无 PIN 保护，Daemon 启动后自动解锁并立即启动后台双向密文同步；若启用 PIN/密码，则保持待解锁态，直到 Desktop GUI 或 `tagloom daemon unlock` 完成一次解锁。
- **Desktop GUI 客户端化（`DaemonWorkspaceGateway`）**：
  - Desktop GUI 启动时连接已运行或自动拉起的本机 `tagloom-daemon`，通过 `DaemonWorkspaceGateway` 实现现有 `WorkspaceGateway`、`WorkspaceAgentConfigGateway`、`WorkspaceAgentHarnessGateway`、`WorkspaceServerRecoveryGateway`、`WorkspaceLinkGateway` 端口，复用同一套 Compose UI 零分叉；
  - 通过 Daemon 的 `/v1/daemon/events` SSE 通道实时接收外部 Agent 写入与后台同步变更通知，自动刷新编辑器与记忆中心视图；
  - 关闭窗口支持最小化到系统托盘；即使彻底退出桌面 GUI 进程，Daemon 仍留在后台维持解锁状态、外部 MCP 连接与密文双向同步（仅在用户主动点「锁定工作区」或停止 Daemon 时才释放会话密钥）。
  - Android 端继续沿用进程内 `DesktopWorkspaceGateway`，不引入后台 HTTP Daemon。

### 4.2 Streamable HTTP MCP (`/mcp`) 与远程安全暴露

- 在 `LocalApiRoutes` 新增符合 MCP Streamable HTTP 规范的 `/mcp` 端点（支持 `POST /mcp` JSON-RPC 请求与流式响应、`DELETE /mcp` 结束会话、`GET /mcp` SSE 通知通道），同时在 `InitializeResult.instructions` 注入简洁明确的 Tagloom 记忆中心使用准则。
- 复用同一套 Bearer Token 鉴权、限流、审计与 `AiAccessPolicy` 硬门禁；支持无状态/可重连会话绑定，工作区锁定期间统一返回标准错误，重新解锁后远程开发机无需重启 Agent 即可恢复访问。
- 网络暴露安全约束：
  - 默认绑定 `127.0.0.1`（仅本机回环）；
  - 允许在 Daemon 配置中声明受信任的反向代理 `allowedHosts`（供 SSH 端口转发、Tailscale Serve/Funnel、Caddy/Nginx HTTPS 反代转发至本机回环），严格校验 `Host` 与 Bearer Token；
  - 如用户显式启用局域网直接监听（非回环 bind host），**必须**显式提供 TLS PKCS12/JKS 密钥库证书或明确走受控受信任内网配置开关，严禁默认无认证或默认裸明文公网暴露。

---

## 5. 可选 Embedding 与可重建加密 SQLite 向量索引

- 在 `WorkspaceConfigModels` 的 `AiAgentPreferences` 扩展可选 `AiEmbeddingConfig`（绑定已有 `connectionId` + `embeddingModelId` + 可选维度与启用开关；复用已有的云端 OpenAI/Gemini 兼容端点或本机 Ollama `/embeddings` 接口，API Key 仍遵循本机隔离/可选信封同步规则）。
- 在 `app/index` 的加密 SQLite（SQLCipher）派生索引新增两张可重建表（升级 `SCHEMA_VERSION` 触发安全删库重建，绝不写入权威快照）：
  - `note_vectors(note_id, block_id, model_fingerprint, content_hash, dimensions, vector_blob, updated_at)`
  - `memory_access_stats(note_id, access_count, last_accessed_at)`
- 严格隐私门禁：
  - 仅对有效 `AiAccessPolicy == ALLOW` 的活动笔记异步生成和更新向量；
  - 笔记策略一旦收紧为 `REFERENCE_ONLY` 或 `LOCKED`，或笔记被删除，立即同步清除其所有 `note_vectors` 行，绝不残留语义向量；
  - `memory_recall` 与 `search_notes` 在开启 Embedding 时先用余弦相似度召回候选 Block，再经 `core/vector/HybridSearchService.merge` 与 FTS5 BM25 排名做加权 RRF 融合；未配置 Embedding 或网络离线时自动无缝退回纯增强 FTS5 + 属性过滤。

---

## 6. 内置 `AgentHarness` 记忆闭环与外部 Agent 接入规范

- **内置 `AgentHarness`**：
  - `AiAgentPreferences` 新增 `autoInjectCoreMemories: Boolean = true` 与 `allowDirectMemoryWrite: Boolean = true`。
  - 开启时，每次非无痕/无痕会话构建系统提示词前自动加载有效 `core` 核心记忆注入系统段（严格跳过 `LOCKED`）；无痕会话明确禁用记忆写入工具，确保零落盘。
  - 工具目录暴露 4 个高层记忆工具；当模型调用 `memory_remember` / `memory_forget` 时，经受控直写回调立即原子提交并登记轻量 `AgentToolTrace`（含记忆标题与 `noteId` 便于点击跳转或回退）；普通笔记写入工具（`patch_note_blocks` / `update_note_metadata` / `create_note`）继续生成原位 Diff 提案卡。
- **外部 Agent 接入规范**：
  - 仓库内提供标准可安装的 `docs/skills/tagloom-memory/SKILL.md` 与 `docs/agent-memory-setup.md`，覆盖 Claude Code、Codex、Antigravity、OpenCode 的本地 stdio MCP 与远程 SSH Streamable HTTP MCP 一键配置模板，以及“开场 `memory_bootstrap` → 需上下文时 `memory_recall` → 高信号偏好/决策/纠错/踩坑时静默 `memory_remember` + 轻量告知 → 过时时 `memory_forget` → 严禁记录明文口令/Token”的标准行为准则。

---

## 7. 验收标准

1. **Schema 与 UI**：新/旧工作区均可自动具备内置 `记忆` 类型及全部 7 项结构化属性；侧栏存在防误删「记忆中心」入口且「最近笔记」默认隔离记忆条目；「全部笔记」与双向同步正常兼容。
2. **记忆工具与直写门禁**：`memory_bootstrap` / `memory_recall` / `memory_remember` / `memory_forget` 经真实加密工作区验证 `memoryKey` 原位 upsert、`supersedesMemoryId` 取代建双链、本地重复提示、软失效不可物理删除；受信任直写 Token 可直写 `ALLOW` 笔记且 `REFERENCE_ONLY`/`LOCKED` 硬拒绝、`delete_note`/`export_note` 仍强制二次确认。
3. **持久 Token 与 Daemon 宿主**：持久化 Agent Token 重启 Daemon 后持续有效、锁定时返回 `423 workspace_locked`、撤销后立即失效；无头 `tagloom-daemon` 独立启动、自动解锁、后台同步；Desktop GUI 通过 `DaemonWorkspaceGateway` 完整读写且关闭 GUI 不中断外部 MCP 连接。
4. **Streamable HTTP MCP**：真实 HTTP MCP 客户端完成 `initialize`（含 `instructions`）、`tools/list`、`tools/call` 记忆读写与远程代理 `Host` 校验。
5. **加密混合向量检索**：配置本地/Mock Embedding 端点后可对 `ALLOW` 笔记生成加密 SQLite 向量并通过 `HybridSearchService` 召回同义记忆，切为 `LOCKED`/`REFERENCE_ONLY` 后向量即刻清除，未配置时零报错回退 FTS5。
