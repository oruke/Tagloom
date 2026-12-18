# 本机 API、常驻 Daemon、CLI 与 MCP

在桌面端，常驻无头 **`tagloom-daemon`** 是本机工作区的唯一宿主（拥有单写入者租约、加密会话、加密 SQLite 派生索引与后台双向密文同步），桌面 GUI 作为本机回环瘦客户端连接 Daemon，关闭窗口默认隐藏至托盘不锁库、不中断外部 Agent 连接。REST API、CLI、stdio MCP 与 **Streamable HTTP MCP（`/mcp`）** 全部复用同一加密工作区会话、权限、`AiAccessPolicy` 门禁、事务与加密审计；自部署 `server` 继续只处理密文。

> 如需把 Tagloom 配置为 Claude Code、Codex、Antigravity、OpenCode 等本机或远程 SSH/局域网 Agent 的统一记忆中心，请一并阅读 [Agent 记忆中心设计文档](./agent-memory-center-design.md)、[接入配置指南](./agent-memory-setup.md) 与通用外部 Skill [tagloom-memory SKILL](./skills/tagloom-memory/SKILL.md)。

## 启动常驻 Daemon 与正式版 / 开发态隔离

- **正式安装版**（通过 `.\gradlew.bat :app:desktopApp:packageMsi` 构建的 Windows `.msi` 或各平台发行包）：默认运行在生产态，私有数据目录位于 `%LOCALAPPDATA%\Tagloom\`（macOS/Linux 为 `~/.tagloom/`），Daemon 默认监听 `http://127.0.0.1:18742`，窗口与托盘显示 `Tagloom`。
- **开发运行态**（通过 `.\gradlew.bat :app:desktopApp:run`、`hotRun` 或 `runDaemon` 启动）：Gradle 自动注入 `-Dtagloom.profile=dev`，全套本机状态（`workspace-access.json`、外观/时间偏好、模型与同步凭据、`daemon/`）自动隔离到 `%LOCALAPPDATA%\Tagloom-dev\`，Daemon 默认监听 `http://127.0.0.1:18743`，窗口与托盘显示 `Tagloom [DEV]`，可与本机已安装的正式版同时双开、互不争抢工作区租约与端口。
- 也可手动以纯无头模式启动守护进程：

```powershell
.\gradlew.bat :app:desktopApp:runDaemon
# 或传给桌面发行包入口 --daemon 参数（支持 --port <N> 与 --no-auto-unlock）
```

如需通过环境变量覆写高级选项（优先级高于 Gradle 默认注入的 `-Dtagloom.profile=dev`）：

| 变量 | 用途 |
| --- | --- |
| `TAGLOOM_HOME` | 显式覆写桌面端全套本机私有状态根目录（含工作区登记、偏好、凭据与 `daemon/`） |
| `TAGLOOM_PROFILE` | 切换隔离 Profile（如 `dev` 映射 `Tagloom-dev` + `18743`；设为 `prod` 切回生产态） |
| `TAGLOOM_DAEMON_HOME` | 单独覆写 Daemon 配置、发现文件与 DPAPI 凭据目录 |
| `TAGLOOM_DAEMON_PORT` | 覆写 Daemon 监听端口（默认正式态 `18742`、开发态 `18743`） |
| `TAGLOOM_API_OWNER_TOKEN` | 显式覆写本机 owner Token（32–1024 字符；未设置时由 Daemon 自动生成并经 DPAPI 保护保存） |

桌面端也可直接在「设置 → 外部接入与常驻守护进程」查看运行状态与 `/mcp` 地址、签发/吊销持久化可撤销 Agent Token、热更新受信任反向代理/Tailscale Host 白名单（`/v1/daemon/` 内部 GUI 通道始终硬限定仅限本机回环 + owner 访问）。

### 外部接入与 Streamable HTTP MCP（推荐）

面向本机或经 SSH 隧道 / Tailscale / Caddy HTTPS 反向代理接入的外部 Agent，推荐直接使用内置 Streamable HTTP MCP 端点 `POST/GET/DELETE /mcp`（携带持久化可撤销 Bearer Token）：

- 暴露全部 27 个受控工具（含 4 个高阶记忆语义工具 `memory_bootstrap`、`memory_recall`、`memory_remember`、`memory_forget`、2 个标准技能查询工具 `list_skills` / `read_skill` 与 21 个通用笔记工具）以及 `memory://core` 等 MCP 资源；
- `create_note` 与 `patch_note_blocks` 主推原生结构化 `blocks` JSON（含 `callout`、`tabs`/`tab`、`base-table` 与 `RichText.runs`，短期保留 `markdown` 作旧脚本回退），`get_note` 支持 `format: "compact" | "blocks"`；标准 Agent Skills 见 [skills/tagloom-note-authoring/SKILL.md](../skills/tagloom-note-authoring/SKILL.md) 与 [skills/tagloom-memory-management/SKILL.md](../skills/tagloom-memory-management/SKILL.md)；
- 签发 `persistent: true` 且 `trustedDirectWrite: true` 的 Agent Token 后，跨 Daemon 重启与重解锁自动恢复，记忆与 `ALLOW` 普通笔记免审批经 `TransactionCoordinator` 直写并留审计，而 `REFERENCE_ONLY` / `LOCKED` 仍被硬拒绝、`delete_note` 与 `export_note` 始终要求持有者二次确认；
- 工作区锁定时返回稳定 `423 workspace_locked`，绝不静默降级或绕过解锁。

CLI 同样支持 `tagloom grants` 查看已签发授权、`POST /v1/memories/{bootstrap|recall|remember|forget}` 直接调用记忆 REST 端点，以及传统环境变量配置：

| 变量 | 用途 |
| --- | --- |
| `TAGLOOM_API_URL` | `http://localhost:<实际端口>` 或显式 IPv4 回环 URL |
| `TAGLOOM_API_TOKEN` | 持有者凭据，或通过持有者授予的独立 Agent 凭据 |

构建可执行客户端：

```powershell
.\gradlew.bat :app:automation:installDist
.\app\automation\build\install\tagloom\bin\tagloom.bat help
```

macOS/Linux 使用同目录下的 `bin/tagloom`，需要 JDK 21。分发目录由 Gradle 生成，不入库。桌面发行包的本机 API 也使用上述环境配置。

## CLI

以下示例假定 `tagloom` 已加入终端 PATH；ID 和 revision 必须来自实际读取结果，类型名称不能代替类型 ID。

```text
tagloom tools
tagloom list --limit 20 --offset 0
tagloom search "sample"
tagloom get <noteId>
tagloom block <noteId> <blockId>
tagloom backlinks <noteId>
tagloom tags
tagloom tag-schema <typeId>
tagloom schema
tagloom queries
tagloom saved-query <queryId>
tagloom run-query <queryId>
tagloom create --title "Sample" --content "- item" --tag <typeId>
tagloom update <noteId> --revision <actorId:sequence> --title "Updated sample"
tagloom add-tag <noteId> --revision <actorId:sequence> --tagId <typeId>
tagloom export <noteId> --revision <actorId:sequence> --mode extended
tagloom delete <noteId> --revision <actorId:sequence>
tagloom call <tool_name> --json <JSON对象>
tagloom result <callId>
tagloom cancel <callId>
```

属性精确查询示例使用 JSON 字符串值，PowerShell 通过单引号保留内部双引号：

```powershell
tagloom query --tag '<typeId>' --where '<propertyId> = "option-active"'
```

`get` 返回包含 Block、RichText、属性和 revision 的 JSON。Markdown 导出使用 `export`，标准模式为 `standard`，Tagloom 扩展模式为 `extended`，结果包含能力损失列表。

写入、导出与删除返回 `state: pending` 和 `callId`，此时业务状态尚未变化。持有者审批：

```text
tagloom approvals
tagloom approve <callId>
```

`approve` 先在终端显示具体参数与冻结预览，输入 `confirm` 后执行；删除或导出还要求输入 `confirm-risk`。没有跳过确认的命令行标志。业务结果以 JSON 输出到 stdout，预览和错误写入 stderr。已完成工具失败退出码为 1，参数解析错误为 2。

## Agent 授权

持有者使用自己的凭据授予独立 token，Agent 使用返回的 token。默认授予 `READ_NOTES`、`SEARCH_NOTES`，不具备审批或再授权能力：

```powershell
tagloom grant --json '{"scopes":["READ_NOTES","SEARCH_NOTES"]}'
tagloom grant --json '{"scopes":["READ_NOTES","SEARCH_NOTES","WRITE_NOTES"],"allowedNoteIds":["<noteId>"],"maxItemsPerCall":20}'
tagloom revoke '<principalId>'
```

`allowedNoteIds` 未指定表示当前工作区；空数组表示无笔记权限。限制到已有 Note 的 token 可以修改授权笔记，不能创建未知身份的新笔记。搜索和双链在分页前取授权交集；schema 只返回授权笔记相关类型、祖先和属性。受限 token 不发现工作区保存查询定义，但可以执行已知查询并获得授权命中。

删除还需要 `DELETE_NOTES` scope 和显式 `includeDangerous: true`；持有者仍需二次确认。导出需要 `EXPORT_NOTES`。远程 AI scope 当前不接受授予。

每个独立 token 只在一次解锁会话内有效。锁定、重新解锁或切换工作区后，需要重新授予；撤销后，该身份的缓存结果和待确认计划同时清除，取消记录写入加密审计。持有者配置凭据属于桌面宿主生命周期，重新解锁后可以发起新的管理操作；已启动的 MCP 和正在审批的 CLI 命令绑定原解锁会话，同样不能跨会话继续访问。

## MCP

MCP 使用官方 Kotlin SDK 的 stdio 传输，启动命令是 `tagloom mcp`。启动前须解锁桌面工作区，并配置 API 地址与独立 Agent token。工作区锁定后工具调用立即失效，重新授予后启动新的 MCP 进程。

对于支持 `mcpServers` 的客户端，Windows 配置示例：

```json
{
  "mcpServers": {
    "tagloom": {
      "command": "cmd.exe",
      "args": ["/d", "/c", "<install-directory>\\bin\\tagloom.bat", "mcp"],
      "env": {
        "TAGLOOM_API_URL": "http://localhost:<configured-port>",
        "TAGLOOM_API_TOKEN": "<independent-agent-token>"
      }
    }
  }
}
```

macOS/Linux 可直接使用 `<install-directory>/bin/tagloom`，参数为 `mcp`。具体配置文件位置与字段由所用 MCP 客户端决定。

工具发现按 scope 过滤，包含输入 JSON Schema、风险 annotations 和结构化结果。工具分组：

| 能力 | 工具 |
| --- | --- |
| 笔记读取 | `list_notes`、`get_note`、`get_block` |
| 查询与双链 | `search_notes`、`query_notes`、`get_backlinks` |
| 类型与属性 | `get_tags`、`get_tag_schema`、`get_workspace_schema` |
| 保存查询 | `get_saved_queries`、`get_saved_query`、`run_saved_query` |
| 本地建议 | `suggest_tags`、`suggest_properties` |
| 笔记写入 | `create_note`、`update_note`、`add_tag_to_note`、`delete_note` |
| 导出 | `export_note` |

此外提供 `tagloom_get_call_result` 和 `tagloom_cancel_call`，供 Agent 等待持有者批准或取消自己的提案；MCP 不提供批准工具。

资源支持 `note://<noteId>`、`tag://<typeId>`、`workspace://schema`、`query://saved/<queryId>`，同样经过授权及加密审计。类型建议使用本地名称匹配，属性建议使用已有继承解析器；这两项不调用模型。

按照 [MCP 工具错误规范](https://modelcontextprotocol.io/specification/2025-11-25/server/tools#error-handling)，未知或当前身份未发现的工具返回 JSON-RPC `-32602` 和 `tool_unavailable`；缺少工具名等协议结构错误也返回 `-32602`。已发现工具的参数校验、权限、版本冲突和 API 离线等执行失败返回 `isError: true`，文字内容是 `structuredContent` 的相同 JSON，错误码位于 `errorCode` 或 `result.errorCode`。资源读取失败返回 `-32002` 和稳定失败码。这些错误不会终止 stdio 会话；锁定、撤销或跨解锁会话后，原进程的业务访问仍持续失效。

## API 与业务约束

[OpenAPI 3.1](../app/automation/src/main/resources/openapi.json) 是完整 HTTP 契约，运行时可从 `/v1/openapi` 读取。

| 路径 | 用途 |
| --- | --- |
| `GET /v1/tools` | 可发现工具与当前 sessionId |
| `POST /v1/calls` | 统一工具调用；只读返回 200，待确认返回 202 |
| `GET /v1/calls/{callId}`、`DELETE /v1/calls/{callId}` | 获取结果、取消提案 |
| `GET /v1/approvals`、`PUT /v1/approvals/{callId}` | 持有者预览和确认 |
| `POST /v1/grants`、`DELETE /v1/grants/{principalId}` | 持有者授权和撤销 |
| `/v1/notes`、`/v1/search`、`/v1/tags`、`/v1/schema`、`/v1/saved-queries`、`/v1/resources` | 复用同一工具入口的资源访问 |

认证使用 Bearer。长驻客户端先读取 sessionId，再在每次请求携带 `X-Tagloom-Session-Id`；服务端在同一调用锁中复核，避免会话检查和业务调用之间发生切换。

修改、设定类型、删除、导出必须带 `expectedRevision`，不能用时间戳替代。创建和更新预览冻结完整 Note；批准前 Note revision 或 schema 变化会拒绝旧计划。`update_note` 可提供 `title` / `markdown`，也可提供完整 `note`，两种方式不能混用。完整 Note 值按已实现属性类型校验，固定或自由选项都必须引用已经确认的 option ID；自由选项的创建仍由桌面维护入口完成。只读、公式和未知属性不能被外部覆盖，既有未知值可以原样保留。必填但未填写的属性沿用桌面草稿语义，不阻止空笔记创建。类型模板编辑及模板自动应用不属于本次外部能力。

成功写入审计与 Note/Change 使用同一 manifest 确认事务；读取、拒绝、取消、失败有独立加密审计。审计不保存参数、标题、正文或凭据。外部写入通知桌面刷新已保存文档；脏草稿及其旧 revision 保留，旧版本保存返回冲突。刷新期间锁定或重新打开工作区会丢弃旧会话的返回结果；当前会话的刷新失败显示本地化错误提示。

相同身份在当前会话内重复相同 `requestId` 与参数会返回原结果，改动参数返回 `idempotency_conflict`。确认及幂等缓存保留十分钟；过期的未批准请求取消并记录审计。每身份每分钟最多 120 个请求，每会话最多 128 个授权、256 个保留调用；JSON 请求不超过 1 MiB，客户端响应不超过 16 MiB，集合页最多 100 项。

HTTP 边界失败返回 `application/problem+json` 和稳定 `code`。已执行工具的业务失败在 `result` 中返回 `succeeded: false`：

| 失败 | 含义 |
| --- | --- |
| `unauthorized` / 401 | 凭据缺失、撤销或已跨解锁会话 |
| `owner_required` / 403 | 当前身份不能授权或批准 |
| `workspace_locked`、`session_changed` / 423 | 工作区未解锁或长驻客户端会话过期 |
| `confirmation_required` / 409 | 尚未完成规定的确认 |
| `revision_conflict`、`schema_changed` | 权威版本变化，需要重新读取并生成提案 |
| `property_readonly`、`property_value_invalid` | 完整 Note 写入违反属性约束 |
| `rate_limited`、`call_limit`、`grant_limit` / 429 | 超过本机入口预算 |

本次提供 Windows 桌面本机 API、JVM CLI 和 stdio MCP；类型/属性/保存查询维护写入、Database 外部工具、Streamable HTTP、无桌面宿主的解锁、公开网络 API、远程 AI Provider 和向量检索仍未接入。

## 验证

`./gradlew :app:automation:test`（Windows 使用 `gradlew.bat`）会启动真实加密工作区、SQLite、回环 API 和安装分发的 CLI/MCP 子进程，核对确认事务、授权过滤、撤销、过期、版本冲突及重新解锁后的失效。测试资料和密钥均限制在隔离临时目录中。

独立客户端验收使用官方 TypeScript SDK 和 MCP Inspector，不增加生产依赖，也不修改用户的 MCP 配置或 Inspector catalog。准备 Node.js 22.19 或更新版本后，在仓库根目录运行：

```powershell
npm.cmd install --prefix app/automation/build/mcp-client-acceptance --no-audit --no-fund @modelcontextprotocol/sdk@1.32.0 @modelcontextprotocol/inspector@2.9.0
.\gradlew.bat :app:automation:mcpClientTest
```

macOS/Linux 使用 `npm` 和 `./gradlew`。依赖只写入已忽略的 `build` 目录；已有独立安装目录可通过 `-PmcpClientHome=<directory>` 指定。常规 `test` 不运行这两项需要 Node 的跨客户端场景，`mcpClientTest` 会完整执行，并在缺少依赖时明确失败。

`McpClientAcceptanceTest` 使用独立 SDK 的 initialize、工具与全部资源读取、Inspector 严格 schema 检查、授权分页、异常输入、owner 审阅审批、幂等重试、Unicode 正文、Markdown 导出及取消/删除流程。JVM 宿主独立核对加密 Note、Change 和审计同一事务，删除后重新打开工作区复核持久化结果。另一个场景保持原 MCP 进程，验证撤销、锁定、重新解锁和 API 离线，确认缓存正文不可继续获取、新会话仍可读取已确认笔记。凭据只通过环境传递，不写入配置文件或真实进程命令行。

`McpProtocolIntegrationTest` 进入常规 `test`，不依赖 Node。它验证未知及未获授权工具、非法协议结构、非法业务参数、未知方法、严格资源 URI、失败后的合法读取和 stdin EOF 正常退出。

[固定 MCP 评估问题](../app/automation/src/test/resources/mcp-evaluation.xml) 包含十个独立的只读问题，资料由测试中的 `McpReadWorkflowScenario` 创建。`McpReadWorkflowIntegrationTest` 从实际 stdio 工具返回值推导并核对答案，覆盖保存查询、分页、继承默认值、代码块、链接和归档范围判断。这证明工具资料链能够完成这些场景；尚未进行真实模型效果评估。
