# Tagloom Agent 记忆中心接入指南

本文档说明如何启动常驻 `tagloom-daemon`、签发可撤销的持久化 Agent Token，并将本机 Windows、局域网设备与远程 SSH 开发机上的外部 Agent（Claude Code、Codex、Antigravity、OpenCode 等）接入 Tagloom 记忆中心。

---

## 1. 启动常驻宿主 `tagloom-daemon`

`tagloom-daemon` 是本机唯一的工作区宿主（独占单写入者租约、加密 SQLite 派生索引、可选向量检索与后台双向密文同步）。Desktop GUI 作为客户端连接本机 Daemon，关闭桌面窗口不会锁库，也不会中断外部 Agent 连接。

- **方式 A（推荐）**：直接启动 Tagloom 桌面应用，桌面端会自动检测或后台拉起 `tagloom-daemon` 并连接；在「设置 → 外部接入与记忆中心」查看运行状态与签发长期 Token。
- **方式 B（纯无头启动）**：
  - 使用源码 Gradle 任务：`.\gradlew.bat :app:desktopApp:runDaemon`
  - 或对已打包桌面发行版传入参数：`Tagloom.exe --daemon`
- **解锁行为**：
  - 若最近登记工作区使用 Windows DPAPI 无 PIN 保护，Daemon 启动后自动解锁并立即就绪；
  - 若启用了本机 PIN，Daemon 启动后处于待解锁态（外部请求返回 `423 workspace_locked`），在桌面端或 CLI 完成一次解锁后所有持久化 Agent Token 自动恢复生效。

---

## 2. 签发持久化可撤销 Agent Token

在桌面「设置 → 外部接入与记忆中心」点击「新建 Agent 凭据」，或使用持有者凭据在 CLI 签发（仅展示一次明文 Token，磁盘仅以本机 DPAPI 保护保存 SHA-256 摘要）：

```powershell
tagloom grant --json '{
  "label": "claude-code-win",
  "scopes": ["READ_NOTES", "SEARCH_NOTES", "WRITE_NOTES"],
  "trustedDirectWrite": true,
  "persistent": true
}'
```

- `trustedDirectWrite: true`：允许该受信任 Agent 对「记忆」与全部 `ALLOW` 笔记免审批直写（仍经 `TransactionCoordinator` + Change 历史 + 加密审计，`REFERENCE_ONLY`/`LOCKED` 硬拦截，`delete_note`/`export_note` 仍强制二次确认）。
- 可选字段 `"allowedScopes": ["global", "Tagloom"]` 可将特定 Agent 限定在指定记忆作用域。
- 随时可通过 `tagloom grants` 查看已签发凭据，通过 `tagloom revoke <principalId>` 立即吊销。

---

## 3. 接入外部 Agent（MCP 配置示例）

### 3.1 本机 Windows：Streamable HTTP MCP（推荐，无需每次拉起 JVM 子进程）

适用于支持远程/HTTP MCP 的客户端（Claude Code、Antigravity、Codex、OpenCode、Cursor 等）：

```json
{
  "mcpServers": {
    "tagloom-memory": {
      "type": "http",
      "url": "http://127.0.0.1:18742/mcp",
      "headers": {
        "Authorization": "Bearer <你的持久化 Agent Token>"
      }
    }
  }
}
```

### 3.2 本机 Windows：stdio MCP（传统子进程模式）

先构建可执行 CLI：`.\gradlew.bat :app:automation:installDist`

```json
{
  "mcpServers": {
    "tagloom-memory": {
      "command": "cmd.exe",
      "args": ["/d", "/c", "<仓库路径>\\app\\automation\\build\\install\\tagloom\\bin\\tagloom.bat", "mcp"],
      "env": {
        "TAGLOOM_API_URL": "http://127.0.0.1:18742",
        "TAGLOOM_API_TOKEN": "<你的持久化 Agent Token>"
      }
    }
  }
}
```

### 3.3 局域网与远程 SSH 开发机（零远程安装，Streamable HTTP MCP）

自部署同步服务端保持纯密文零知识；远程开发机通过加密通道直连你主力机上的 `tagloom-daemon` `/mcp` 端点（**无需在远程 Linux 上安装 JDK 或 Tagloom**）：

1. **方式 1：SSH 反向隧道（最简单、零暴露面）**
   连接远程开发机时把本机 Daemon 端口映射过去：
   ```bash
   ssh -R 18742:127.0.0.1:18742 user@remote-dev-box
   ```
   远程开发机上的 Agent 直接连接 `http://127.0.0.1:18742/mcp`（Host 为本机回环，免改任何 Host 白名单）。

2. **方式 2：Tailscale Serve / Caddy / Nginx HTTPS 反代**
   - 在桌面「设置 → 外部接入与记忆中心」或 `daemon-config.json` 将反代域名加入 `allowedHosts`（如 `memory.my-tailnet.ts.net`），Daemon 继续只监听 `127.0.0.1:18742`；
   - 由 Tailscale Serve 或 Caddy/Nginx 终结 TLS 并将 `/mcp` 转发至 `http://127.0.0.1:18742/mcp`；
   - 远程开发机 Agent 配置 `https://memory.my-tailnet.ts.net/mcp` + `Authorization: Bearer <持久化 Agent Token>` 即可。

---

## 4. 安装 Agent 官方 Skills（原生写作 + 记忆管理）

除了 MCP 握手时自动下发的 `instructions` 与内置的 `list_skills` / `read_skill` 工具，可将仓库根目录的标准 Skills 复制到所用 Agent 的全局 Skills 目录（例如 `~/.claude/skills/`、`~/.codex/skills/` 或 `~/.gemini/config/skills/`）：

- [skills/tagloom-note-authoring/SKILL.md](../skills/tagloom-note-authoring/SKILL.md)：Tagloom 原生 `Block` + `RichText.runs` JSON 写作规范（含 `callout`、`tabs`/`tab`、`base-table`、`get_note(format="blocks")` 与 `patch_note_blocks` 最佳实践）。
- [skills/tagloom-memory-management/SKILL.md](../skills/tagloom-memory-management/SKILL.md)：Tagloom 记忆中心冷启动召回、稳定 `memoryKey` 原位更新、去重取代与防密钥泄露纪律（旧路径 `docs/skills/tagloom-memory/SKILL.md` 继续保持同步兼容）。

---

## 5. 开启可选 Embedding 混合向量检索

在 Tagloom「设置 → AI 与模型 → Agent 偏好 → 记忆中心与语义向量检索」中：
1. 选择已有连接（支持云端 OpenAI/Gemini 兼容端点或本机免密 Ollama）；
2. 填写 Embedding 模型 ID（如 `text-embedding-3-small`、`text-embedding-004`、`nomic-embed-text`）；
3. 启用开关并保存。Tagloom 会仅为有效 `AiAccessPolicy == ALLOW` 的笔记在本地加密 SQLite 派生索引维护可重建向量表，并在 `memory_recall` 中通过 `HybridSearchService`（RRF）融合语义与 FTS5 排名；未配置或离线时自动无缝回退增强 FTS5。
