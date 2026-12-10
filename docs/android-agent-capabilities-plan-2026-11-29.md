# 栖忆 (QiYi AI Companion) · Agent 全量核心能力补齐技术方案

> 日期：2026-11-29  
> 分支：`feat/phone-agent`  
> 范围：P0 联网搜索与网页精读 + P1 主动记忆/书阁归档/跨会话检索/并发可调推理循环/任务规划清单/`JobScheduler` 真后台定时推送 + P2 `ask_user` 结构化反问/`IntentCritic` 质量自检 + P3 JS 代码沙箱/隔离子代理调研/`FileProvider` 文档交付物导出（不含语音 STT/TTS 与 AI 生图）。

---

## 一、 零新增外部依赖原则（严格离线构建安全）

项目运行在离线 Gradle 环境下，所有新增能力全部基于 **Kotlin 标准库 + 已引入的 `OkHttp` / `kotlinx.serialization` / `Room` + Android 原生 SDK** 实现，**不引入任何新增 Maven 依赖**：
- 后台定时执行：使用 Android 原生 `android.app.job.JobScheduler` + `JobService`（`setPersisted(true)` + `NotificationManager`）。
- 轻量代码沙箱：使用 Android 原生离屏无头 `WebView`（V8 引擎，4s 超时、零文件权限、全外网拦截 返回 HTTP 403、纯 `evaluateJavascript` 执行）+ 纯 Kotlin 确定性算式/JSON/CSV 兜底（供 JVM 单测使用）。
- `.docx` / `.md` / `.csv` / `.html` 导出：使用纯 Kotlin `ZipOutputStream` 构建标准 OOXML（`.docx`）并用 `androidx.core.content.FileProvider` 拉起系统分享/保存。

---

## 二、 分层能力架构设计

### 1. P0｜联网信息获取（`WebSearchEngine.kt` + `SecurePreferences`）
- **`web_search(query, max_results?, time_range?)`**：
  - `auto` 默认免配双路引擎：**Bing RSS**（`https://www.bing.com/search?q=...&format=rss`）→ 失败/空结果自动回退 **DuckDuckGo HTML Lite**（`https://html.duckduckgo.com/html/`）。
  - 专业检索源按需切换：**Tavily**、**Brave Search**、**博查 Bocha**、**自建 SearXNG**；检索 API Key 严格隔离存储在 Android Keystore `EncryptedSharedPreferences`（`web_search_api_key`），绝不落盘 Room 或备份。
- **`web_fetch(url, max_chars?)`**：复用 `WebClipper.clipUrl` 抓取并清洗网页正文。
- 全部外部搜索与网页结果经 `MobileInstructionInspector.wrapUntrustedDeviceData` 包裹 `<untrusted_device_data>` 安全标签防间接 Prompt 注入。

### 2. P1｜记忆闭环、推理循环增强与真后台任务
- **AI 主动记忆、书阁与历史检索（`AgentMemoryAndHistoryTools.kt`）**：
  - `memory_search`：融合 `memories` 与 `memory_triples` 检索；
  - `memory_save`：去重后持久化长期记忆；
  - `memory_delete`：按 ID 或无歧义关键词精准遗忘；
  - `memory_triple_save`：写入主谓宾图谱三元组；
  - `knowledge_save`：把调研纪要或笔记一键切片/向量化写入本地书阁；
  - `conversation_search`：全库跨会话扫描命中历史对话片段。
- **可调 ReAct 轮数 + 并发只读工具调度 + 实时步骤清单（`OpenAiClient.kt`）**：
  - `maxAgentRounds` 可在 `0~50` 之间配置（默认 `15`；设为 `0` 时直出正文不挂工具）；
  - 当单轮模型返回多个 `tool_calls` 且全部命中只读安全白名单（`web_search`、`web_fetch`、`knowledge_deep_search`、`conversation_search`、`memory_search`、`calculator`、`data_stats`、`date_calculator`、`get_system_time`、`code_sandbox_eval`、`delegate_subagent`、`device_read_file`、`device_list_files`、`device_search_files`）时，通过 `coroutineScope + async/awaitAll` 并发执行并按原始顺序组装 `tool_call_id` 结果；
  - 新增 `plan_create` / `plan_update`，通过 `StreamChunk.PlanUpdate` 实时驱动聊天气泡内的「推理步骤清单」组件。
- **真后台周期任务（`QiYiScheduledTaskJobService.kt` + `ScheduledTaskScheduler.kt`）**：
  - 使用 `JobScheduler` 调度持久化周期任务，并在设备重启后保留；
  - `runScheduledTaskNow` 升级为带安全非交互工具链运行（允许 `web_search` / `web_fetch` / 记忆 / 书阁 / 计算 / 沙箱，严禁弹出人工审批与读屏工具），结果发送至通知渠道 `qiyi_task_results`（支持点击打开主界面查看完整摘要）。

### 3. P2｜交互式反问与质量自检
- **`ask_user(question, options, allow_multiple?, allow_custom_input?)`（`UserQuestionBroker.kt`）**：
  - 对话中遇到多方案抉择或参数缺失时，挂起本轮并推送 `UserQuestionTicket` 到聊天气泡展示单选/多选胶囊与自由输入框，一次消费后自动继续推理。
- **`IntentCritic.kt`**：
  - 先跑纯 Kotlin 确定性自检（检测空回复、宣称失败未核实或明显违背工具结果），在设置启用 `criticEnabled` 时对多工具长回复追加一轮轻量 LLM 一致性核查与静默精修。

### 4. P3｜本地沙箱、隔离子代理与交付物导出
- **`code_sandbox_eval(code, input_json?)`（`CodeSandboxEngine.kt`）**：
  - 在严隔离离屏 `WebView`（`allowFileAccess=false`、`shouldInterceptRequest -> 403`、CSP `default-src 'none'`、4 秒超时即销毁）执行 JS 数据清洗/统计/计算；无 Android Context 时走纯 Kotlin 确定性兜底引擎。
- **`delegate_subagent(goal, context?, max_rounds?)`（`SubAgentRunner.kt`）**：
  - 开启独立隔离子上下文执行调研汇总（深度固定为 1，禁止嵌套 `delegate_subagent` 与所有写改/交互工具），支持并发扇出最多 3 个子代理并行调研。
- **`export_document(filename, format, content, title?)`（`DocumentExporter.kt` + `FileProvider`）**：
  - 原生导出 `.md` / `.csv` / `.txt` / `.html` / `.docx`（纯 Kotlin 生成完整 OOXML 结构含标题、列表、Markdown 表格与转义）到私有 `exports/`，并在气泡渲染 `[export:<filename>]` 一键通过 `FileProvider` 分享或保存。
