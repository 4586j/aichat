# 栖忆 (QiYi Android) Skill 技能包与远程 MCP 扩展设计方案

> **编写日期**：2026-11-28  
> **适用范围**：`android/` 原生 Kotlin + Jetpack Compose 客户端（基于当前 `Room v10`，支持手机助理与 Word/PPT/Excel/PDF 解析）  
> **核心原则**：**渐进披露省 Token（保护 Prompt Cache）、兼容主流 `SKILL.md` 规范、支持 MCP Streamable HTTP + Legacy SSE 双协议、凭据严格进 Android Keystore、外部响应强制审批与数据隔离。**

---

## 一、总体架构全景

当前 Android 端已打通：
- [DeterministicToolRegistry.kt](file:///e:/tools/wangshen/ai-companion/android/app/src/main/java/com/qiyi/companion/data/tools/DeterministicToolRegistry.kt)（计算器、统计、日期、系统时间、书阁深搜）
- [DeviceToolDispatcher.kt](file:///e:/tools/wangshen/ai-companion/android/app/src/main/java/com/qiyi/companion/data/agent/DeviceToolDispatcher.kt) + [MobileInstructionInspector.kt](file:///e:/tools/wangshen/ai-companion/android/app/src/main/java/com/qiyi/companion/data/agent/MobileInstructionInspector.kt)（手机文件/应用/日程/读屏与审批票据）
- [DocumentTextExtractor.kt](file:///e:/tools/wangshen/ai-companion/android/app/src/main/java/com/qiyi/companion/data/document/DocumentTextExtractor.kt)（原生 Word/PPT/Excel/PDF 解析）
- [OpenAiClient.kt](file:///e:/tools/wangshen/ai-companion/android/app/src/main/java/com/qiyi/companion/data/network/OpenAiClient.kt)（`streamChatWithTools` 多轮 ReAct + 熔断保护）

在此基础上引入 **Skill 系统** 与 **远程 MCP 客户端**，形成统一的 **4 源工具与技能协同架构**：

```mermaid
flowchart TB
    UI["ChatScreen (/skill 快捷触发 · 审批卡片 · 工具面板)\nSettingsScreen (05 扩展中心) · ExtensionsSheet"] --> CGM["ChatGenerationManager\n(Application 级协程 + ApprovalBroker)"]
    CGM --> REPO["QiYiRepository.buildPromptContext\n(静态 System 前缀: 仅含启用 Skill 极简目录，稳固 Prompt Cache)"]
    REPO --> OAI["OpenAiClient.streamChatWithTools\n(ReAct 多轮循环 · 5次重复熔断 · 5次失败阻断)"]

    OAI --> ROUTER["UnifiedToolRouter (统一工具路由中心)"]
    ROUTER --> T1["1. 内置确定性工具\ncalculator / data_stats / date / time / knowledge"]
    ROUTER --> T2["2. Skill 按需加载\nload_skill(slug) · 单会话去重缓存"]
    ROUTER --> T3["3. 手机助理沙箱\nDeviceToolDispatcher (SAF文件 / 应用 / 日程 / 读屏)"]
    ROUTER --> T4["4. 远程 MCP 服务\nMcpClientManager (mcp__server__tool)"]

    T3 --> INSP["MobileInstructionInspector\n(安全分级 + 64位防重放审批票据 + 数据边界标签)"]
    T4 --> INSP

    INSP -->|SAFE| EXEC["直接执行 + 写入审计"]
    INSP -->|SENSITIVE| CARD["ApprovalTicketCard 挂起确认\n(允许执行 / 拒绝执行)"]
    INSP -->|<untrusted_device_data>| REPO

    STORE["Room v11 (agent_skills / mcp_servers / mcp_cached_tools)\n+ SecurePreferences (Android Keystore 加密存储 MCP 密钥)"] --- ROUTER
```

### 1.1 四条不可突破的工程与安全红线

1. **凭据零入库（严格遵守 `GEMINI.md`）**：
   - `mcp_servers` 表仅存服务器名称、URL、传输协议、自定义非敏感 Header 键名与信任策略，**严禁将 Bearer Token / API Key / Cookie 明文写入 SQLite 或整库备份 JSON**。
   - 所有 MCP 鉴权密钥统一通过 [SecurePreferences.kt](file:///e:/tools/wangshen/ai-companion/android/app/src/main/java/com/qiyi/companion/data/prefs/SecurePreferences.kt) 存入 Android Keystore 加密存储（键名：`mcp_secret_<serverId>`）。
2. **Prompt 注入与外部不可信数据隔离**：
   - 任何远程 MCP 返回的工具结果（以及用户从外部导入的三方 `SKILL.md` 正文）在送入模型前，均通过 `MobileInstructionInspector.wrapUntrustedDeviceData("mcp:<server>/<tool>", rawText)` 包裹边界标签，截断至安全上限（16KB），防止恶意网页/工具输出劫持模型去改本地文件或乱发消息。
3. **不破坏 Prompt Cache 前缀命中率**：
   - 仅把已启用 Skill 的「极简 1 行目录（`/slug` + `description`）」编入静态 System Prompt 前缀（按 `slug` 升序稳定排序）；完整技能指令绝不一股脑全塞进系统提示词，只在模型调用 `load_skill` 或用户在输入框显式用 `/slug` 触发时才按需加载。
4. **零新增第三方重依赖**：
   - 纯用项目现有的 `OkHttp 4.12`、`kotlinx.serialization` 与 JDK `ZipInputStream`，不引入额外 SDK，保持 `.\gradlew.bat assembleDebug --offline` 零阻力离线编译。

---

## 二、模块一：Skill 技能包系统（兼容 Agent Skills `SKILL.md` 规范）

### 2.1 `SKILL.md` 编解码与多渠道导入 (`SkillMarkdownCodec.kt`)

兼容当前业界通用的 `SKILL.md` 格式（YAML Frontmatter + Markdown 正文）：

```markdown
---
name: doc-summary
description: 提炼 Word/PPT/Excel/PDF 文档的要点与待办，并可追问或记入本地书阁。
tags: [效率, 文档]
allowed-tools: [device_read_file, data_stats]
---

# 文档精读助手
当用户上传或引用文档时，按以下结构输出：
1. 一句话核心结论；
2. 3~5 条关键数据或要点（引用原文数字，数值汇总使用 data_stats）；
3. 待确认事项或下一步建议。
```

- **解析器设计**：
  - 纯 Kotlin 轻量 Frontmatter 解析（提取 `name`、`description`、`tags`、`allowed-tools`，支持单行与简单 YAML 列表，不引 SnakeYAML）；
  - 若导入普通无 Frontmatter 的 `.md` 文档，自动以文件名生成 `slug`（如 `weekly-note`），首段非标题行作为默认 `description`。
- **支持三种导入方式**：
  1. **单个 `SKILL.md` 导入**：通过系统 `OpenDocument` 选择 `.md` 文件直接解析入库；
  2. **`.zip` 技能包导入**：复用防 Zip 炸弹有界解压逻辑，读取顶层或单级子目录中的 `SKILL.md`，并将附带的 `references/*.md` 或 `examples/*.md` 索引合并追加为附录（总长度限 24,000 字符）；
  3. **授权目录一键扫描**：遍历用户在第一阶段 SAF 白名单中授权的目录，自动发现 `.agents/skills/*/SKILL.md`、`.claude/skills/*/SKILL.md` 或 `skills/*/SKILL.md` 批量导入或更新。

### 2.2 渐进式加载与防冗余机制 (`SkillRegistry.kt`)

- **静态目录注入**（写入 `buildPromptContext` 的 `staticSystem` 尾部，仅在存在已启用 Skill 时出现）：
  ```text
  <available_skills>
  以下为已启用的技能包摘要；当用户任务明确匹配某项技能时，可先调用 load_skill(name) 获取完整操作指引后再回答（每轮按需调用，勿重复加载同一技能）：
  - doc-summary: 提炼 Word/PPT/Excel/PDF 文档的要点与待办...
  - daily-review: 结合当日笔记与待办生成精简复盘，并给出明日日程建议。
  </available_skills>
  ```
- **内置工具 `load_skill`（`SAFE` 自动放行）**：
  - 参数：`name`（精确匹配 `slug` 或显示名）；
  - **单轮/单会话去重**：`OpenAiClient` 或 `SkillRegistry` 记录本轮已加载过的 `slug`，若模型重复请求同一技能，直接返回极简提示 `"技能 [$slug] 已在当前上下文中加载完毕，请直接按指引继续执行。"`，避免浪费轮数和 Token。
- **前端 `/slug` 显式点名直达**：
  - 在 `ChatScreen` 输入框输入 `/` 时，输入框上方轻柔浮出匹配的已启用 Skill 胶囊（例如 `/doc-summary`、`/daily-review`）。
  - 用户选择某技能随消息发送时，后台无需模型先浪费 1 轮调用 `load_skill`，而是直接将完整技能正文挂在当轮用户消息动态尾部 `<turn_active_skill name="doc-summary">...</turn_active_skill>` 中，实现零延迟首轮即生效。

### 2.3 内置 3 个可编辑示范技能（开箱即用）

Room 迁移或首次初始化时预置 3 个高质量中文示范技能（用户可随时编辑、禁用或删除，删除后不会强行重建）：
1. **`doc-summary`（文档精读与表格审计）**：引导先读文本或 `Word/PPT/Excel/PDF` 结构，数值计算严格走 `calculator` / `data_stats`。
2. **`daily-review`（晚间复盘与日程落盘）**：引导先调用 `get_system_time`、`device_list_files`、`device_read_file` 查看当天笔记，整理完成项后建议通过 `device_create_calendar_event` 预填明日日程或写入日记。
3. **`paper-notes`（长文摘录入书阁）**：引导提炼结构化知识卡片并给出可复制保存的 Markdown 笔记片段。

---

## 三、模块二：远程 MCP 客户端（Streamable HTTP + Legacy SSE）

由于 Android 系统沙箱无法像 PC Node.js 那样通过 `child_process` 随意拉起 `npx` / `python` 子进程，Android 端定位为 **标准远程 MCP 客户端**，全面覆盖 **MCP Streamable HTTP (2025-03-26)** 与 **Legacy HTTP+SSE (2024-11-05)** 两种业界主流远程传输。

### 3.1 协议栈实现 (`McpHttpClient.kt`)

基于现有 `OkHttpClient`（独立配置 25s 读超时与取消信号联动）：

| 协议模式 | 适用服务端 | 通信流程与状态维护 |
| :--- | :--- | :--- |
| **Streamable HTTP（首选，2025-03）** | 现代远程 MCP Server、Cloudflare Workers MCP、`mcp-proxy` | 1. 向统一 `endpointUrl` 发送 `POST` JSON-RPC 2.0，Header 带 `Accept: application/json, text/event-stream` 与鉴权头；<br>2. 保存服务端返回的 `Mcp-Session-Id` 响应头，后续 `notifications/initialized`、`tools/list`、`tools/call` 自动携带；<br>3. 同时兼容 `application/json` 直出响应体与 `text/event-stream` 流式 JSON-RPC 结果事件；<br>4. 用户点击「停止生成」时立即调用 `Call.cancel()` 中断远端请求。 |
| **Legacy HTTP+SSE（兼容旧版，2024-11）** | 早期 FastMCP / Supergateway SSE 服务端 | 1. 建连 `GET <sseUrl>` 持久 SSE 流，监听首个 `event: endpoint` 事件解析出真实 `postUrl`（自动拼接相对路径）；<br>2. 向 `postUrl` `POST` JSON-RPC 请求并在 SSE `event: message` 流中按请求 `id` `CompletableDeferred` 关联唤醒结果。 |
| **`auto` 自动协商** | 不确定服务端版本时默认选用 | 先尝试 Streamable HTTP `initialize`；若返回 `404 / 405 / 406`，自动无缝回落为 Legacy SSE 模式并记住当前协议类型。 |

- **协议握手步骤**：
  1. `initialize`：`protocolVersion = "2025-03-26"`（降级兼容 `"2024-11-05"`），`clientInfo = { name: "QiYi-Android", version: "1.0.0" }`；
  2. `notifications/initialized`（无 `id` 通知帧，容忍 `202 / 204`）；
  3. `tools/list`（支持 `nextCursor` 分页拉取，单服务上限缓存 80 个工具）。

### 3.2 工具命名空间隔离与 `OpenAiClient` 集成 (`McpClientManager.kt`)

- **唯一安全工具名**：
  - 将 MCP 工具映射为 OpenAI Function Calling 工具名：  
    `mcp__<serverSlug>__<toolName>`（仅保留 `[a-zA-Z0-9_-]`，总长度严格裁剪 `<= 64` 字符，防止某些模型网关报工具名超长错）。
  - 维护内存反查表 `Map<String, ResolvedMcpTool>`（记录 `serverId`、原始 `remoteToolName`、`annotationsJson`），保证路由零冲突。
- **工具参数 Schema 清理**：
  - 清理部分模型不支持的 JSON Schema 扩展键（如 `$schema`、`additionalProperties` 在部分中转网关会报 400），保留标准的 `type / properties / required / enum / description`。
- **结果提取规范**：
  - 解析 MCP `tools/call` 返回的 `content` 数组：提取所有 `type == "text"` 文本块；若包含 `isError == true`，以 `throw IllegalStateException("MCP 工具报错：$msg")` 向上汇报给 ReAct 失败熔断器（连续 5 次失败自动阻断）。

### 3.3 分级安全审批与 `MobileInstructionInspector` 联动

所有远程 MCP 工具调用均强制走 `MobileInstructionInspector` 审查并记入 `agent_audit_logs`：

- 解析 MCP 工具自带的 `annotations` 元数据（`readOnlyHint: Boolean?`、`destructiveHint: Boolean?`）。
- 每个 MCP Server 支持 3 档**信任策略 (`trustPolicy`)**：
  1. **`confirm_all`（默认最稳妥）**：每次调用该服务上的任意 MCP 工具，都在对话中挂起并弹出 `ApprovalTicketCard`（显示服务名、工具名与脱敏后 JSON 入参），由用户点「允许执行 / 拒绝执行」。
  2. **`auto_readonly`（平衡推荐）**：仅当全局手机助理处于「标准模式」、且工具明确声明 `readOnlyHint == true`（且 `destructiveHint != true`）时自动放行；其余写入/执行/未声明只读的工具全部弹审批卡片。
  3. **`trust_all`（自建私人服务免打扰）**：在全局「标准模式」下该服务所有工具免弹窗直接运行（在「严格模式」下仍强制确认），且所有调用照样留审计记录。
- **网络安全提醒**：默认鼓励 `https://`；若填写 `http://192.168.*` / `http://10.*` 内网地址允许直连调试但在卡片显示「明文内网」徽标，防止误把 Token 发往公网非加密端点。

### 3.4 配套云端桥接建议（让 PC/服务器 stdio MCP 也能给手机用）

如果用户在自己的 Linux 服务器（例如 `blog-server`）上跑着本地 stdio MCP（如高德、GitHub、Notion、数据库、文件等），只需用一行 `supergateway` 或 `mcp-proxy` 暴露到 Nginx 反向代理路径（如 `https://123.60.216.193/mcp/<service>` 加上 Bearer Token 校验），栖忆 Android 端即可直接接入并在外网随时安全调用。UI 中内置可折叠的部署命令模板。

---

## 四、数据库演进（Room `v10 → v11`）与备份兼容

### 4.1 Room `v10 → v11` 新增 3 张实体表

1. **`agent_skills`**：
   - `id: String` (PK)
   - `slug: String`（唯一索引，如 `doc-summary`）
   - `name: String`（中文展示名）
   - `description: String`（一句话触发条件，编入静态目录）
   - `instructions: String`（完整 `SKILL.md` 正文指令）
   - `tagsJson: String`
   - `allowedToolsJson: String`
   - `source: String`（`"builtin"` \| `"imported"` \| `"saf"` \| `"custom"`）
   - `enabled: Boolean`
   - `createdAt: Long`, `updatedAt: Long`

2. **`mcp_servers`**（**零密钥字段**）：
   - `id: String` (PK)
   - `slug: String`（唯一索引，用于生成 `mcp__<slug>__<tool>`）
   - `name: String`
   - `endpointUrl: String`
   - `transportType: String`（`"auto"` \| `"streamable_http"` \| `"sse"`）
   - `authHeaderName: String`（默认 `"Authorization"`）
   - `authSchemePrefix: String`（默认 `"Bearer "`，留空则原样传 Key）
   - `trustPolicy: String`（`"confirm_all"` \| `"auto_readonly"` \| `"trust_all"`）
   - `enabled: Boolean`
   - `lastSyncStatus: String`（`"idle"` \| `"ok"` \| `"error"`）
   - `lastSyncMessage: String`
   - `lastSyncedAt: Long`
   - `createdAt: Long`

3. **`mcp_cached_tools`**：
   - `id: String` (PK，格式 `"$serverId:$remoteName"`)
   - `serverId: String`（外键级联删除 `mcp_servers(id)`）
   - `remoteName: String`
   - `exposedName: String`（`mcp__<serverSlug>__<toolName>`）
   - `description: String`
   - `inputSchemaJson: String`
   - `readOnlyHint: Boolean`
   - `destructiveHint: Boolean`
   - `enabled: Boolean`（允许用户针对单个 MCP Server 下只勾选开启其中某几个工具！）

### 4.2 加密存储与整库备份 (`SecurePreferences` + `BackupCodec`)

- **`SecurePreferences.kt` 新增方法**：
  - `saveMcpSecret(serverId: String, newSecret: String?, clearSecret: Boolean)`
  - `getMcpSecret(serverId: String): String`
  - `hasMcpSecret(serverId: String): Boolean`
  - 当删除一个 MCP Server 时同步清理对应的 Keystore 条目。
- **`BackupCodec.kt` 同步扩展**：
  - 整库 JSON 备份导出/导入支持还原 `agent_skills`、`mcp_servers` 与 `mcp_cached_tools` 元数据；
  - 保持安全红线：导出时绝不包含 Keystore 中的任何 MCP Token，导入后在卡片上提示「需重新填写鉴权 Token」。

---

## 五、UI 与交互设计（古典园林 + 液态玻璃）

遵循「不增加顶部 6 格破坏现有 5 格黄金宽度」原则，通过 **双入口 + 统一扩展工作台 Sheet** 呈现：

1. **双入口联动**：
   - **入口 1**：`SettingsScreen`（「设置」页）新增 **「05 技能包 (Skill) 与 MCP 扩展」** 卡片，展示当前已启用 Skill 数、已连接 MCP 服务数与同步工具总数，点击直达工作台。
   - **入口 2**：`ChatScreen` 底部浮动输入框左下方 **「✨ 工具」** 弹窗增加「管理 Skill 技能包与 MCP 工具」快捷按钮。
2. **`ExtensionsSheet` 扩展工作台**（复用混合 `A+D` 液态玻璃分段器 `技能 Skills` \| `MCP 服务`）：
   - **「技能 Skills」页签**：
     - 顶部快捷操作栏：`导入 SKILL.md / .zip`、`扫描授权目录`、`+ 新建技能`；
     - 列表展示每个技能的名称、`/slug` 徽章、一句话触发摘要、启停 `Switch`、编辑与删除操作；点击可展开或弹窗编辑完整正文指令。
   - **「MCP 服务」页签**：
     - 顶部 `+ 添加 MCP 服务` 与可折叠的「服务端部署桥接指南」（含 Nginx HTTPS + `supergateway` 模板）；
     - 服务卡片包含：名称、传输类型徽章、连接状态指示灯（绿=已同步 N 个工具 / 红=报错原因）、密钥状态（「已加密存入 Keystore」/「未设置」）；
     - 操作按钮：**「测试并同步工具」**（实时执行 `initialize` + `tools/list` 并刷新工具列表）、**「配置与信任策略」**、以及可展开的 **工具粒度勾选清单**（可单独禁用某个危险工具，无需屏蔽整个服务！）。
3. **`ChatScreen` 对话联动体验**：
   - 输入 `/` 自动在输入框正上方轻柔展开匹配的 `/slug` 技能胶囊（横滑选择或一键清除）；
   - 流式思考过程展示 `[技能] 加载《doc-summary》` 与 `[MCP] 调用 mcp__github__search_issues` 轨迹；
   - 敏感 MCP 工具调用直接复用现有的 `ApprovalTicketCard` 渲染参数摘要与「拒绝 / 允许执行」按钮。

---

## 六、垂直切片实施排期 (`SM-1` ~ `SM-4`)

遵循两级分级测试机制，分 4 个独立切片在 `feat/phone-agent`（或新分支）推进：

| 切片 | 核心交付 | 专项验证目标 |
| :--- | :--- | :--- |
| **SM-1** | `Room v10→v11` 迁移 + `SecurePreferences` MCP 密钥存取 + `SkillMarkdownCodec`（`.md`/`.zip` 解析）+ `SkillRegistry`（目录生成 & `load_skill` 去重） | 单测 `SkillRegistryTest.kt`：YAML Frontmatter 解析、无头 MD 兜底、Zip 炸弹拦截、静态目录排序稳定性与重复加载提示。 |
| **SM-2** | `McpHttpClient`（Streamable HTTP `Mcp-Session-Id` + SSE 响应 + Legacy SSE 回落）+ `McpClientManager`（工具名隔离与注释解析） | 单测 `McpClientTest.kt`（使用 `MockWebServer`）：握手流、Session-Id 持久化、Streamable SSE/JSON 双响应、Legacy SSE 降级、超时取消、响应脱敏包裹。 |
| **SM-3** | 接入 `DeviceToolDispatcher` / `UnifiedToolRouter`、`MobileInstructionInspector` MCP 三档策略、`QiYiRepository`（Prompt Cache 前缀兼容）、`ChatGenerationManager`、`BackupCodec` | 单测：`PromptCachePrefixTest` 校验增删 Skill 对动态尾不污染静态前缀；`MobileAgentTest` 校验 MCP `confirm_all`/`auto_readonly`/`trust_all` 与密钥脱敏。 |
| **SM-4** | `ExtensionsSheet`（液态分段控制 + Skill 管理 + MCP 服务与工具粒度开关）、`SettingsScreen` Section 05、`ChatScreen` `/` 技能补全胶囊 | 全量 `.\gradlew.bat testDebugUnitTest assembleDebug --offline` + 模拟器真机走查（导入 Skill、`/` 触发、Mock MCP 同步与审批卡片交互）。 |

---

## 七、开工前请确认 3 项产品偏好

1. **远程 MCP 的默认审批策略**
   - **推荐**：默认 **`auto_readonly`**（全局标准模式下，工具明确标记 `readOnlyHint = true` 直接放行，其余写入/执行/未标记工具一律弹审批卡片），同时也支持用户在单个服务卡片切回「每次都审批（`confirm_all`）」。
2. **入口布局**
   - **推荐**：保留顶部干净的 5 个主标签（`对话 / 人设 / 书阁 / 任务 / 设置`），将 **Skill 与 MCP 扩展中心** 放在 `设置 → 05` 和 `聊天框 ✨ 工具` 快捷入口内，点击弹出完整液态玻璃工作台 Sheet。
3. **预置技能与云端桥接示例**
   - **推荐**：首次迁移自动放入 3 个可编辑示范技能（`doc-summary`、`daily-review`、`paper-notes`），并在 MCP 面板内置 `blog-server` 一键可用的 `supergateway` Nginx 桥接模板（方便你把任意服务器 stdio MCP 接入手机）。
