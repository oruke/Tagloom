# Tagloom（织记）

Tagloom 是一个本地优先、端到端加密的个人知识系统。它以加密对象快照保存权威状态，用 Change DAG 承载恢复、历史和多设备同步，并通过笔记类型、普通标签、属性继承、稳定 Block、双向链接与受控 Agent 接口组织知识。

> 当前状态：文件系统、索引/搜索、同步分别位于 `app:file-system`、`app:index`、`app:sync` 三个 KMP 能力模块，JVM 和 Android 均已接入。SQL 与 HTTP 协议放在 `commonMain`，文件事务和工作区流程通过 `jvmAndroidMain` 复用，平台差异由 `expect/actual` 装配。共享 App 只调用能力接口；`app/desktopApp` 保留窗口入口，Android 宿主管理 Activity、ViewModel 和系统文档选择器。iOS 工厂仍为 `TODO`，服务端盲同步实现独立留在 `server`。

完整产品与技术基线见 [Tagloom 产品与技术设计草案](./Tagloom_产品与技术设计草案.md)，参与开发前请先阅读 [AGENTS.md](./AGENTS.md)。

## 已实现能力

### 领域与内容模型

- Note、Tag、PropertyDef、SavedQuery、Block、Annotation 等稳定对象模型。
- 规范化 `RichText.runs`，支持单词或短语级粗体、斜体、删除线、链接、`code`、语义文字色、语义高亮色与独立加注锚点。
- 多父标签解析、稳定拓扑顺序、循环检测、属性继承和显式冲突。
- 对象级 Change DAG、多个 heads、确定性 LWW、三方合并与 Base/Local/Remote 冲突保留。
- 标准 Markdown 与 Tagloom 扩展 Markdown 导入导出，以及有损能力清单。

### 连续 Block 编辑器

- 工作区采用“左侧笔记导航 + 中央页面编辑器”：新建、过滤与切换始终可见；笔记类型、描述、普通标签、属性和只读快照时间紧跟标题显示，不占用常驻右侧栏。
- 新建笔记先搜索并选择笔记类型：桌面居中弹窗、窄屏底部面板，支持名称过滤、方向键与 Enter 确认；取消不会留下空笔记。侧栏和窄屏均有笔记类型管理入口，使用纵向列表和可展开属性表单维护名称、多父继承、默认值、必填和只读约束。维护页自动显示可继承属性与来源，支持本级覆盖、恢复继承和显式解决多父冲突；属性名称、字段类型及选项目录保持共享定义。图标可搜索选择、更换与清除，随加密定义保存；引用中的笔记类型不可删除，未引用的定义通过 tombstone 删除。
- 正文采用连续页面排版，不再把每个 Block 渲染成独立表单卡片；悬停或聚焦时显示单一六点手柄，点击统一管理块操作，按住拖动可调整位置。
- 支持正文、三级标题、无序/有序列表、待办、引用、代码块与分割线，并可通过不抢占输入焦点的 `/` 菜单、六点手柄菜单或 Markdown 行首快捷方式转换。
- Database 与其他结构化内容使用同一套 Block 创建心智：输入 `/database` 或从 Block 手柄的“在下方插入”菜单选择“数据集”后在当前位置创建，不在侧栏提供独立创建页面；Block 内可直接修改名称、来源类型、视图、筛选和字段。
- `Enter` 拆分并延续 Block，`Backspace` 在行首合并或提升层级，`Tab` / `Shift+Tab` 调整嵌套，方向键可跨 Block 移动，`Ctrl/Cmd+S` 保存。
- 页头单一放大镜按钮或 `Ctrl/Cmd+F` 打开图标下方的查找浮层，覆盖在正文上方，不挤动标题或正文；悬停或长按按钮显示“在笔记中查找 · Ctrl/Cmd+F”。查找当前笔记的实时草稿，支持大小写切换、匹配计数与循环跳转，标题、描述、正文、代码、页签和正文表格均可定位，高亮不会写入笔记。更多菜单中的“搜索整个工作区”查询已确认内容，保留保存查询入口。
- 文本输入保留 Compose `TextFieldValue` 的光标、选区和 IME 组合态；闭合的粗体、斜体、删除线、行内 `code` Markdown 会转成结构化 Mark，多行 Markdown 可直接粘贴成 Block。带表头和分隔行的管道表格会转成可编辑表格，支持空单元格、转义管道和已有行内样式，保留前后正文并可在表格后继续输入；列对齐标记暂不保留。
- 选区浮动工具栏支持粗体、斜体、删除线、行内 `code`、链接、文字颜色、高亮颜色、独立加注与 `✦ 询问 / 润色`（遵循 `AiAccessPolicy` 一键挂载稳定 `BlockId` 至右侧 Agent 伴随栏）；颜色保存语义 token，不把平台色值写进权威快照。Block 六点手柄菜单同时支持将正文、代码、表格、数据集或页签块引用至 Agent。
- 连续正文支持鼠标跨 Block 拖选和边缘滚动、Shift 点击／方向键延伸、Ctrl/Cmd+A 全选，以及跨块复制、剪切、删除、输入替换和格式操作。代码块参与文本选取；表格、数据库、附件及页签边界保留独立选区。选中背景按完整行高绘制，统一处理换行、加粗、行内代码和高亮底色。
- 正文复制同时提供带列表编号／项目符号和缩进的纯文本、标准 HTML 富文本及独立正文片段；笔记内粘贴恢复块类型、层级、行内样式、待办状态和代码语言。局部文字按行内内容粘贴，`Ctrl/Cmd+Shift+V` 可仅粘贴纯文本；代码输入保持纯文本语义。
- 内置 `Note` 是只能查看的根类型；自定义笔记类型使用不带 `#` 的身份 chip，普通标签使用可搜索、可自由输入并跨笔记复用的 `#chip`。
- 属性定义可复用或按“名称 → 字段格式 → 固定/自由选项 → 创建位置”创建，并支持文本、URL、邮箱、数值、布尔、日期、日期时间、单选和多选值编辑。
- “链接”笔记继承 Note，具有必填 URL 和可空级联分组。正文输入 `/link` 后录入网址、回车即可创建并引用，初始标题使用完整网址，后台静默获取网页标题和描述；重复网址复用，获取保留手动内容。失败时描述留空，可直接编辑标题和描述，详情不显示状态、重试或引用列表页脚。引用主体打开笔记，独立外链按钮打开网页，双向关系仍进入派生索引。
- 侧栏“链接”集合支持搜索标题、网址和描述，以及本级／包含下级的分组筛选。层级单选目录支持路径搜索、新增、改名和移动；禁止删除仍被使用或包含子项的选项。实现及验收范围见[链接笔记说明](./docs/link-note-design.md)。
- 日期与时间默认使用设备地区、时区及时间制；可在设置页搜索时区，选择日期预设或自定义格式、12/24 小时制，实时预览并恢复系统默认。偏好仅保存在本机，统一影响笔记时间、日期属性、正文表格和数据集显示，不重写笔记时间；纯日期保持原日历日，日期时间编辑确认后保存标准时间点。
- 界面提供简体中文与英文资源，随系统语言选择；表格、页签、数据集菜单及数量提示使用同一资源体系。新建笔记、列、页签、视图及新工作区默认属性按当前语言命名，已有名称和用户内容在切换语言后保持原样。
- 编辑自动标记 dirty，并在停止输入 900 ms 后保存；保存过程中继续输入不会被旧保存结果误清为已保存。

首次使用链接笔记或层级选项时，工作区最低读取格式会升级到 v2，旧版 v1 客户端会拒绝打开；新版兼容旧工作区，安装更新本身不会触发升级。版本门禁随密钥轮换与密文备份保留。

### 加密、存储与恢复

- Argon2id 密码派生、HKDF 用途隔离、Workspace Master Key、Wrapping Key 与随机 DEK 的跨平台领域协议。
- XChaCha20-Poly1305 版本化信封、认证公开头、对象身份/revision 绑定和篡改拒绝规则。
- `app:file-system` 文件系统能力契约：逻辑路径、原子写入、目录落盘、加密读写、启动恢复和单写入者租约。
- `app:index` 索引与搜索能力契约：派生索引维护、全文/标签/属性/双链查询和从快照重建。
- `app:sync` 同步会话能力契约：密文变更交换、checkpoint 边界和冲突统计。

### 同步与外部入口边界

- AnySync 启发的对象 Change DAG、内容寻址密文、heads/inventory 差集同步。
- Change、Snapshot、Blob、Manifest 密文载荷和 Ed25519 作者签名。
- Ktor 自部署盲同步服务：服务端只验证公开完整性、设备身份、签名和 DAG 父关系，不持有工作区明文密钥。
- 持久化设备登记、访问凭据更新、撤销及历史公钥目录；旧凭据文件仅首次迁移，撤销在重启后继续生效。
- 本地模式与服务器模式：两种模式都能新建和凭 Recovery Key 恢复，可在设置中随时切换。服务器模式自动拉取并合并其他设备的已确认内容，再发布完整密文确认点；不同 Block 的编辑自动合并，无法自动处理的完整双版本在设置中查看和恢复。新设备通过服务器地址与 Recovery Key 找回原工作区，本地模式通过既有文件夹与 Recovery Key 恢复。
- 本机 API、可执行 CLI、stdio MCP 共用桌面已解锁会话，提供笔记读写、类型与属性 schema 读取、查询、双链及 Markdown 导出，统一 Note allow-list、持有者确认和加密审计。
- AI 上下文硬预算、附件原名默认排除，以及可重建 Block 向量和稳定 RRF 混合排序契约。

## 当前产品边界

代码“已实现”不等于入口“已可用”。当前边界如下：

| 能力 | 当前代码状态 | 当前 UI 或运行入口 |
| --- | --- | --- |
| Block/RichText/Markdown | `core` 与 `app/shared` 已实现 | JVM Desktop 与 Android 共用编辑和持久化入口；单篇文档文件导出仍未接入 |
| 文件系统与加密读写 | 共用加密信封、NIO 原子写入、事务恢复和写入租约 | JVM 与 Android actual 已装配；Android 使用私有目录和 `Os.fsync` |
| 索引与搜索 | 共用 SQL/schema、全文、标签、属性和双链查询 | JVM 使用加密 JDBC；Android 使用 SQLCipher，索引均可从快照重建 |
| 同步 | 共用 Ktor HTTP、对象 Change DAG、三方合并和事务确认 | 服务器模式已接入双向快照同步与冲突恢复；传输完整密文归档，按 artifact 差集的增量引擎仍需显式装配，WebDAV 尚未接入 |
| 服务端盲同步 | `server` 独立 JVM 实现，持久化设备管理与恢复确认点 | 支持受控首次登记、设备授权/撤销及 Recovery Key 派生凭据恢复 |
| 工作区模式与恢复 | 完整加密备份、流式 HTTP、版本条件发布、本机设备保护凭据 | 共享欢迎页支持两种模式新建与恢复；服务器模式自动合并远端后发布，本机 PIN、解锁槽和设备凭据独立保留 |
| Android | 私有工作区、Keystore、SQLCipher、Ktor 与共享 App | 支持创建、锁定/解锁、PIN、索引重建、密文备份恢复与主密钥轮换 |
| iOS | 共享 UI 与三项能力契约可交叉编译 | 平台能力工厂为 `TODO`，需 macOS/Xcode 验证 |
| API/CLI/MCP 与常驻 Daemon | `app:desktopApp` 提供独立无头常驻 `tagloom-daemon`（桌面唯一工作区宿主 + 后台双向同步），桌面 GUI 转为本机回环瘦客户端并支持托盘保活；`app:automation` 提供回环/受控反代 REST API、可执行 CLI、stdio MCP 与 Streamable HTTP MCP（`/mcp`），支持 DPAPI 保护的持久化可撤销 Agent Token 与全库受信任直写 | 桌面「设置 → 外部接入与常驻守护进程」可一键签发/吊销持久 Token 并热配置反代 Host 白名单；完整接入指南见 [Agent 记忆中心接入指南](./docs/agent-memory-setup.md) 与 [本机自动化说明](./docs/local-automation.md) |
| AI Agent / 记忆中心 / 向量 | 内置自有 `AgentHarness`（四协议流式适配、`AiAccessPolicy` 三态门禁、`WORKSPACE_CONFIG` / `AGENT_THREAD` 加密同步、原位 Diff、`80%` 两阶段压缩）、内置 `记忆` 笔记类型与 4 个高阶语义记忆工具（`memory_bootstrap` / `memory_recall` / `memory_remember` / `memory_forget`）、加密 SQLite 派生向量表 `note_vectors` 与可选 Embedding（OpenAI 兼容 / 本地 Ollama / Gemini 原生）混合 RRF 检索已实现 | JVM Desktop 与 Android 共用全屏会话、右侧伴随栏、侧栏 `记忆中心` Database 视图与一键整理去重（[Agent 设计](./docs/agent-design.md)、[记忆中心设计](./docs/agent-memory-center-design.md)）；外部 Agent 通用 Skill 位于 [tagloom-memory SKILL](./docs/skills/tagloom-memory/SKILL.md) |

## 架构

```mermaid
flowchart LR
    ENTRY["Compose UI / CLI / MCP"] --> AUTH["Application Services\n权限、确认、事务、审计"]
    AUTH --> DOMAIN["KMP Domain Model"]
    DOMAIN --> PORTS["Ports"]
    PORTS --> SNAPSHOT["Encrypted Snapshots\n权威状态"]
    PORTS --> CHANGE["Change DAG\n恢复、历史、同步"]
    PORTS --> INDEX["Encrypted SQLite\n可重建派生索引"]
    CHANGE --> SYNC["Blind Sync Server\n只见密文和公开描述符"]
```

必须保持的数据边界：

- 已确认的加密对象快照是当前业务状态的唯一权威来源。
- Change DAG 是事务恢复、同步、历史、撤销和审计载体；确认 checkpoint 后可以压缩。
- SQLite、全文、双链和向量索引均为派生数据，可以删除并从权威快照重建。
- UI、CLI、MCP 和 Agent 不能直接写文件，所有业务写入都必须经过相同的应用服务与事务协调器。

## 仓库结构

```text
Tagloom/
├── app/
│   ├── shared/                 # commonMain Compose UI、编辑器状态与能力聚合
│   ├── file-system/            # 文件读写、加密、恢复和写租约能力契约
│   ├── index/                  # 索引与搜索能力契约
│   ├── sync/                   # 同步会话能力契约
│   ├── automation/             # JVM 本机 API、CLI 与 stdio MCP 协议适配器
│   ├── desktopApp/             # 仅 JVM Desktop 窗口入口与发行配置
│   ├── androidApp/             # Android 宿主
│   └── iosApp/                 # SwiftUI/iOS 宿主工程
├── core/                       # KMP 领域模型、协议、用例与 Port
├── server/                     # Ktor 盲同步服务
├── AGENTS.md                   # 仓库开发约束
└── Tagloom_产品与技术设计草案.md
```

Gradle 模块以 [`settings.gradle.kts`](./settings.gradle.kts) 为准：

```text
:app:androidApp
:app:automation
:app:desktopApp
:app:file-system
:app:index
:app:shared
:app:sync
:core
:server
```

## 开发环境

- JDK 21；生成的 JVM 字节码目标为 Java 11。
- Android SDK；Compile/Target/Min SDK 版本以 [`gradle/libs.versions.toml`](./gradle/libs.versions.toml) 为准。
- Windows 桌面发行包需要 WiX 工具链；iOS 宿主构建和模拟器测试需要 macOS 与 Xcode。
- 依赖与插件版本由 version catalog 统一管理，不在模块脚本中复制版本号。

## 运行入口

Windows PowerShell：

```powershell
# 运行桌面窗口入口（JVM 三项能力由共享 actual 工厂装配）
.\gradlew.bat :app:desktopApp:run

# Android Debug 包
.\gradlew.bat :app:androidApp:assembleDebug

# 生成桌面发行包
.\gradlew.bat :app:desktopApp:createDistributable
```

`createDistributable` 的免安装目录位于 `app/desktopApp/build/compose/binaries/main/app`。安装包任务是否可用取决于本机 WiX 工具链；开发验收优先运行该目录中的真实 EXE，而不是只看 Gradle 构建结果。

macOS/Linux 使用 `./gradlew`。iOS 应用需在 macOS 上打开 `app/iosApp/iosApp.xcodeproj`。

本机 API 通过 `TAGLOOM_API_OWNER_TOKEN` 和 `TAGLOOM_API_PORT` 显式启用。CLI/MCP 分发物使用 `:app:automation:installDist` 构建，配置、授权、确认与客户端示例见 [外部入口使用说明](./docs/local-automation.md)。

Android APK 位于 `app/androidApp/build/outputs/apk/debug/androidApp-debug.apk`。工作区与本机解锁登记保存在不参与系统自动备份的应用私有目录；外部 URI 仅用于通过系统文档选择器导入/导出密文 ZIP。卸载应用会删除私有数据与 Keystore 密钥，跨设备恢复需要密文备份和 Recovery Key。旋转屏幕时保留内存草稿与 Recovery Key 确认状态，进程重启后从已确认快照重新认证恢复。

## 启动盲同步服务

服务通过 Ktor `EngineMain` 默认加载 [`server/src/main/resources/application.yaml`](./server/src/main/resources/application.yaml)。监听地址、端口和同步服务参数统一在 YAML 维护；配置中保留原有环境变量替换，也可直接填写部署值。登记访问码使用密码学安全随机数生成至少 32 字节，先编码为文本，再对该文本的 UTF-8 字节计算 SHA-256；服务器只保存摘要，访问码由部署者交给需要首次上传的客户端。

建议复制为已忽略的本地配置文件，填写 `tagloom.sync.dataDir` 和 `tagloom.sync.bootstrapTokenSha256`，再通过 `-config` 加载：

```powershell
Copy-Item 'server/src/main/resources/application.yaml' 'server/application-local.yaml'
# 编辑 server/application-local.yaml，填写本次部署参数。
.\gradlew.bat :server:run --args='-config=application-local.yaml'
```

Gradle 的 `:server:run` 工作目录为 `server`；IDEA 直接运行 `ApplicationKt` 时，可将工作目录设为 `server`，或通过 `-config` 传入配置文件的绝对路径。相对数据目录和旧凭据文件路径均基于进程工作目录。未指定 `-config` 时使用随服务打包的默认 YAML；首次部署必须提供登记摘要或旧凭据文件，已有登记库可留空以关闭新的首次登记。

| YAML 配置项 | 含义与默认值 | 可选环境变量覆盖 |
| --- | --- | --- |
| `ktor.deployment.host` | 监听地址，默认 `0.0.0.0` | `TAGLOOM_SYNC_HOST` |
| `ktor.deployment.port` | 监听端口，默认 `8080` | `TAGLOOM_SYNC_PORT` |
| `tagloom.sync.dataDir` | 密文数据目录，默认 `data` | `TAGLOOM_SYNC_DATA_DIR` |
| `tagloom.sync.bootstrapTokenSha256` | 首次登记访问码摘要，无默认值 | `TAGLOOM_SYNC_BOOTSTRAP_TOKEN_SHA256` |
| `tagloom.sync.credentialsFile` | 一次性导入的旧 JSON 凭据文件，可不配置 | `TAGLOOM_SYNC_CREDENTIALS_FILE` |
| `tagloom.sync.maxRecoveryBytes` | 恢复归档上限，默认 `536870912` 字节（512 MiB），必须为正整数 | `TAGLOOM_SYNC_MAX_RECOVERY_BYTES` |

环境变量覆盖由 YAML 中的 `$变量名:默认值` 或 `$?变量名` 声明，直接填写固定值后不再引用该变量。Ktor 命令行 `-host`、`-port` 和 `-P:tagloom.sync.maxRecoveryBytes=<bytes>` 的覆盖优先于文件配置。配置只保存登记摘要，不保存访问码明文或客户端恢复密钥；本地 YAML 不入库。YAML 加载使用与现有 Ktor 同版本、Apache 2.0 许可的官方 `ktor-server-config-yaml`，依赖仅加入 JVM server。

客户端入口：

桌面客户端默认跟随操作系统代理，网页信息抓取、服务器同步与恢复共用系统的代理及绕过规则，不需要在程序内重复填写代理地址。本机 localhost 和回环地址始终直连，避免本地 API 经过代理。更新后的首次启用需重启桌面程序；Android 使用平台提供的代理设置。

1. **本地模式 → 全新创建**：选择空文件夹并离线生成工作区与 Recovery Key。**从本地文件夹恢复**：输入恢复密钥后选择原工作区文件夹，可设置当前设备 PIN；密文 ZIP 备份导入入口继续保留。
2. **服务器模式 → 全新创建**：填写 HTTPS 地址和登记访问码，确认保存 Recovery Key 后在应用私有目录创建工作区并上传首份密文副本。**从服务器恢复**：只需地址与 Recovery Key，自动分配独立本地副本，无需选择文件夹。
3. **设置 → 工作区模式**可随时切换。本地转服务器时输入地址与 Recovery Key，首次登记新工作区还需要登记访问码；已有服务器副本可凭密钥重新连接，客户端先认证并合并两端已确认内容，再按版本条件发布，离线分支不会被直接覆盖。成功后启用自动同步。服务器转本地取消在途及排队传输，保留原工作区、恢复密钥和服务器已确认副本；切回时复用设备凭据，不重新建库。

服务器模式仅在应用的已解锁会话中运行，每 3 秒检查远端确认点，即使本地没有修改也会接收远端更新；本地有新确认内容时才发布合并副本。网络失败 30 秒后重试，本地编辑和保存继续可用。无法自动合并的内容以完整双版本加密保留，设置提供查看和恢复入口；认证失效或主密钥版本变化时暂停并提示处理。设置提供“立即同步”供手动重试。首次服务器连接失败时，本地创建结果仍然保留；旧版手动上传配置默认保持本地模式，需要主动切换才能启用同步。

有真实共同基线时，类型与属性等定义按字段及稳定选项身份自动合并。笔记冲突可按标题、属性或 Block 逐项选择，恢复只修改所选范围，保留其他已经合并的内容。不同设备的处理进度会合并；同字段并发选择不同版本时重新提示核对。完整历史、删除状态及 Block 位置继续可查看；缺少基线、旧历史与跨对象约束冲突保留整版本恢复。同一 Block 的重叠正文仍按整个 Block 选择，尚未提供任意文本区间恢复。

恢复只包含最近成功发布的内容。不同设备发布使用版本前置条件，竞争时客户端重新拉取、合并后有界重试，不能直接覆盖较新副本。主密钥轮换后需要在设置中输入新 Recovery Key 并再次发布；其他仍持有旧主密钥的设备暂停同步，并需使用新恢复密钥恢复独立副本核对本地未同步内容。新副本确认后，旧恢复定位凭据失效，历史归档保留但不再通过恢复入口提供。

双向同步目前使用完整归档传输，512 MiB 的现有下载限制继续有效；它不等同于 artifact 增量同步或多人实时协作。已连接服务器的工作区保留合并祖先和冲突历史，在有效设备确认与 checkpoint 协议完成前暂停 Change 压缩。架构、失败模式与实际验证范围见[工作区双向同步设计](./docs/workspace-sync-design.md)。

旧部署可设置 `tagloom.sync.credentialsFile`（默认 YAML 也支持 `TAGLOOM_SYNC_CREDENTIALS_FILE`）完成一次性迁移；格式仍是包含 `workspaceId`、`actorId`、`tokenSha256`、`signingPublicKeyHex` 的 JSON 数组。正式登记库建立后不再重读旧凭据文件；损坏或未知版本会拒绝启动，不能回退到旧凭据。登记库位于数据目录的 `.server/devices.json`，同一目录只能启动一个服务写入者；应与密文归档一起备份。

服务仅保存密文、随机身份、公钥与认证摘要。生产部署需在外层配置 HTTPS、数据目录最小权限、备份、认证限流和上传并发限制；客户端拒绝明文 HTTP 和自动重定向。单个客户端下载同样限制为 512 MiB，大于此值请使用本地备份。旧归档自动清理尚未实现，应监控磁盘容量。管理接口契约及错误码见 [OpenAPI 3.1](./server/openapi-device-management.yaml)。

## 验证

Windows PowerShell：

```powershell
# KMP 核心与共享编辑器
.\gradlew.bat :core:jvmTest :app:shared:jvmTest :app:shared:testAndroidHostTest

# 三项能力契约与服务端协议
.\gradlew.bat :app:file-system:jvmTest `
  :app:index:jvmTest `
  :app:sync:jvmTest `
  :server:test

# 桌面入口与 Android 宿主
.\gradlew.bat :app:desktopApp:compileKotlin :app:androidApp:testDebugUnitTest
.\gradlew.bat :app:androidApp:assembleDebug :app:desktopApp:createDistributable

# 已连接 Android 真机或模拟器：真实文件、Keystore、SQLCipher 与回环 HTTP 闭环
.\gradlew.bat :app:androidApp:connectedDebugAndroidTest :app:androidApp:lintDebug
```

macOS 还应运行：

```bash
./gradlew :core:iosSimulatorArm64Test :app:shared:iosSimulatorArm64Test
```

涉及加密、文件系统、恢复或发行包的改动不能只以编译成功作为完成依据；需要执行真实目录恢复、进程重启或打包应用启动验证。

三个能力模块的公共契约位于各自 `commonMain`；`jvmAndroidMain` 复用文件事务、密码学与工作区流程，平台源集只承载目录持久化、设备保护、SQLite 驱动和宿主交互。Android 设备测试使用真实原生库、Keystore、SQLCipher 与回环 TCP，不以 Host Test 或编译替代运行验证。桌面入口负责窗口与本机 API 生命周期装配，服务端同步实现和协议测试继续独立于客户端能力模块。

## v0.2 / MVP 验收状态

JVM 与 Android 已共用三项能力和工作区业务流程。Android 派生数据库采用 SQLCipher，JVM 保持现有加密 SQLite 格式；数据库文件不跨设备复制，通过相同的权威加密快照重建。Android 验收需执行设备测试、实际编辑/重启以及密文备份的系统文档交互；iOS actual 仍未实现。服务器双向快照同步、字段/Block 级冲突恢复和新设备恢复已接入共享 UI，并已完成 Windows 桌面与实体 Android 针对自部署 HTTPS 盲同步服务的 19 阶段现场双端同步、同块冲突恢复、服务容器重启持久化及生产 App 设置页“立即同步”验收（显式隔离验收入口为 `NasSyncAcceptanceRunner` 与 `AndroidNasSyncAcceptanceTest`，常规单测缺少现场参数时不伪装通过）。

Android 已在 API 37、x86_64、16 KB 页大小的模拟器完成设备集成用例，并在实体手机完成加密临时归档真实路径规范化、符号链接边界拒绝及真实 HTTPS 双向同步闭环，覆盖加密持久化、Keystore/PIN、索引损坏重建、备份恢复、主密钥轮换、损坏事务隔离及回环/远端同步。实际 App 已验证编辑、自动保存、全文搜索、横竖屏切换、系统文档备份、服务器模式同步和进程重启。APK 的 arm64/x86_64 原生库及 ZIP 对齐检查通过；API 24 最低版本兼容性、附件录入与大容量压测仍未验证。

## 开发原则

- 公共领域逻辑优先进入 `core/commonMain`，平台能力通过三个 KMP 能力模块的契约隔离。
- Compose UI 不直接读写加密文件、SQLite 或同步协议。
- 所有工作区写入统一经过 `TransactionCoordinator`。
- 所有业务类、业务函数、关键属性和复杂流程按照 [AGENTS.md](./AGENTS.md) 编写中文 KDoc/Doc 注释。
- 不新增语义模糊的 `*Helper`，不在超过约 500 行的文件中继续堆叠职责。
- 不提交本机路径、账号、Token、密钥、Cookie、内网地址、环境文件和生成产物。

## 文档

- [产品与技术设计草案](./Tagloom_产品与技术设计草案.md)
- [本机 API、CLI 与 MCP](./docs/local-automation.md)
- [仓库开发约束](./AGENTS.md)
- [Gradle 模块配置](./settings.gradle.kts)
- [依赖版本目录](./gradle/libs.versions.toml)
