# 栖忆 (QiYi AI Companion) · 项目约束与架构治理规范
# Project Architecture, Governance & Technical Constraints

> **文档版本**：v2.0  
> **生效日期**：2026-11-02  
> **适用范围**：全项目代码实现、文档沉淀、依赖引入、测试用例编写与 Git 提交全生命周期。  
> **核心原则**：本地优先、隐私至上、过程透明、安全可控、无外部构建负担。

---

## 一、 项目定位与核心哲学

栖忆 (QiYi) 是一款专为桌面与移动端设计的**本地优先 (Local-First) AI 伴侣与智能个人工作台**。系统融合了**大语言模型多轮推理 (ReAct Loop)**、**长短期记忆衰减网络与图谱**、**两段式本地知识库检索**、**多媒体与背景音频流伴随** 以及 **中国古典园林视觉系统**。

### 核心设计哲学
1. **本地优先与数据主权 (Local-First & Data Sovereignty)**：
   - 用户的聊天记录、知识文档、人设配置、长期记忆完全保存在本地 SQLite 数据库中。
   - 任何第三方大模型调用只作为纯计算节点，不将本地数据库直接向外部暴露。
2. **零编译构建负担 (Zero-Build Vanilla Architecture)**：
   - 前端采用原生 Modern JavaScript (ESM) + 原生 CSS，不引入 Webpack/Vite/Babel/React/Vue 等重量级编译打包流水线，代码所见即所得，浏览器刷新即生效。
   - 后端使用纯原生 Node.js 内置模块（`node:http`, `node:sqlite`, `node:crypto`, `node:fs` 等），极大降低依赖供应链风险与部署维护成本。
3. **透明可解释与安全受控 (Transparent, Explainable & Guarded)**：
   - 多轮 Agent 推理中的每一步思考与工具调用均对用户透明下发解释。
   - 敏感高危指令（如文件覆写、删除、命令执行）实行强拦截与用户单次凭据审批制度。

---

## 二、 技术选型与架构决策 (ADR)

### 1. 运行时与后端 (Runtime & Backend)
- **选型**：`Node.js >= 22.18.0` (ESM 模块规范 `"type": "module"`)。
- **依据**：
  - Node.js 22 内置了稳定的原生 SQLite 支持（`node:sqlite`），省去对 `better-sqlite3` 等需 C++ 本地编译依赖的繁琐安装。
  - 原生提供 `ReadableStream`、`TextEncoder/Decoder`、`fetch` 和 `crypto.randomBytes`，实现纯标准 Web API 兼容器件。
- **约束**：
  - 严禁引入 CommonJS 语法（如 `require()` 或 `module.exports`），全仓保持 `.mjs` 或标准 ESM。
  - HTTP 服务基于 `node:http` 原生实现，严禁无故引入 Express/Koa/Nest 等框架膨胀体积。

### 2. 存储与状态引擎 (Persistence & State Engine)
- **选型**：`node:sqlite` (SQLite 3 嵌入式事务引擎)。
- **核心模式**：
  - 生产与单机采用本地文件模式（默认路径 `data/agent.sqlite`），测试采用内存模式 (`:memory:`)。
  - 启用 WAL 模式与外键约束，读写事务采用 `store.transaction(() => { ... })` 保证原子性。
- **严格安全红线**：
  - **严禁将 API Key 等机密凭据明文持久化存储在 SQLite 数据库中**。API Key 仅能保存在受操作系统权限控制的独立本地文件（如 `data/model-key.local`）或作为内存临时凭据。

### 3. 检索与知识库架构 (Retrieval & Knowledge Base)
- **选型**：SQLite FTS5 全文索引 + 启发式语义分块 + RRF (Reciprocal Rank Fusion) 混合向量检索 ([`lib/knowledge.mjs`](file:///e:/tools/wangshen/ai-companion/lib/knowledge.mjs))。
- **检索设计**：
  - **两段式精细检索**：第一阶段进行标题与结构化分块过滤；第二阶段进行重叠滑动窗口全文检索。
  - **向量库演进约束**：向量化支持必须设计为可插拔式混合召回（RRF），当未配置外部向量服务或本地模型时，系统必须平滑降级为高效的本地内嵌 FTS5/分词索引，确保离线全功能可用。

### 4. ReAct 多轮推理循环、回合管线与审核闭环
- **核心模块**：
  - **ReAct 多轮循环引擎** ([`lib/agent-loop.mjs`](file:///e:/tools/wangshen/ai-companion/lib/agent-loop.mjs))：自研轻量级可解释 ReAct (Reasoning + Action) 引擎。
  - **独立意图审核器 (Intent Critic)** ([`lib/intent-critic.mjs`](file:///e:/tools/wangshen/ai-companion/lib/intent-critic.mjs))：对模型回答进行意图对齐、确定性工具核查与事实一致性审核，必要时触发打回重修。
  - **统一对话回合管线** ([`lib/turn-pipeline.mjs`](file:///e:/tools/wangshen/ai-companion/lib/turn-pipeline.mjs))：负责上下文构建、提示词组装、AgentLoop 编排与 `/api/traces` 指标记录。
  - **模型客户端适配** ([`lib/model.mjs`](file:///e:/tools/wangshen/ai-companion/lib/model.mjs))：OpenAI 兼容协议适配，支持首包前退避重试与多模型路由。
- **关键参数与约束**：
  - **动态可调轮数 (0～100 轮)**：默认 20 轮。当用户配置为 `0` 时，系统自动旁路跳过工具调用逻辑，直接单轮回复。
  - **5 次连续调用熔断 (5-Time Duplicate Breaker)**：通过规范化 JSON 序列化工具入参哈希指纹，连续 5 次发起相同调用的死循环将被立即熔断，强制模型根据已有观测结果收敛输出。
  - **5 次连续失败阻断 (5-Time Failure Breaker)**：当外部工具发生网络故障或执行错误连续达 5 次时，立即阻断工具链继续调用，保护系统资源。
  - **步骤可解释性**：每一轮推理必须产出步骤意图 (`explanation`)，并通过 SSE 以 `thought_step` 实时同步给前端。

### 5. 指令安全检测与审批凭据 (Instruction Safety Inspector)
- **选型**：密码学凭据驱动的指令安全拦截系统 ([`lib/instruction-inspector.mjs`](file:///e:/tools/wangshen/ai-companion/lib/instruction-inspector.mjs))。
- **安全等级**：支持 `'strict'`、`'standard'`（默认）、`'loose'` 三档。
- **审批 Ticket 机制**：
  - 安全工具（如 `calculator`、`data_stats`、`date_calculator`、`knowledge_deep_search`、`get_system_time`）评级为 `safe` 直接放行。
  - 高危破坏性工具（如执行命令、写文件、删库删表、发信）评级为 `sensitive` 或 `critical`，自动拦截并签发凭据。
  - Ticket 具备 **64 位密码级随机 Token**、**10 分钟 TTL 过期时效**，且必须通过 `consume()` 实现**防重放（Anti-Replay）一次性原子消费**。

### 6. Skill 注册中心与 MCP (Model Context Protocol) 体系
- **选型**：统一工具注册中心 ([`lib/tool-registry.mjs`](file:///e:/tools/wangshen/ai-companion/lib/tool-registry.mjs)) + Stdio JSON-RPC 2.0 MCP 客户端 ([`lib/mcp-manager.mjs`](file:///e:/tools/wangshen/ai-companion/lib/mcp-manager.mjs))。
- **内置 Skill 清单与安全原则**：
  - `calculator`：采用词法白名单 + 严格沙箱解析器 [`safeEvaluateMath`](file:///e:/tools/wangshen/ai-companion/lib/tool-registry.mjs#L100-L134)，带 IEEE-754 浮点精度规范化，严禁使用裸 `eval()` 或未受限 `Function()`，阻断代码注入与原型链污染。
  - `data_stats`：纯原生确定性批量数据描述性统计（计数、求和、均值、中位数、极值、极差、方差、标准差）。
  - `date_calculator`：纯原生确定性日历天数差值（`diff`）与日期偏移推算（`offset`）。
  - `knowledge_deep_search`：两段式知识库精细化检索。
  - `get_system_time`：系统时间标准化受控输出。
- **MCP 服务接入原则**：
  - 支持通过 stdio 管道接入标准 MCP 外部进程，严格遵循 JSON-RPC 2.0 协议规范（含初始化握手、`tools/list` 动态拉取与统一工具注册中心同步），并受全局调用超时（默认 15s）与 `AbortController` 信号控制。

### 7. 前端视觉与设计系统 (Frontend & Classical Garden UI)
- **选型**：原生 HTML5 + CSS Variables + 经典中国古典园林视觉设计系统 ([`public/garden.css`](file:///e:/tools/wangshen/ai-companion/public/garden.css))。
- **主题规范**：
  - 支持 `spring`（春园·青绿温玉）、`autumn`（秋庭·金粟古朴）、`night`（夜雨·玄青水墨）三套沉浸主题。
  - 所有表单控件、弹窗、下拉选择器必须严格使用主题色彩变量（`var(--paper-card)`, `var(--ink)`, `var(--frame-accent)`, `var(--bamboo)` 等），严禁硬编码纯白（`#ffffff`）导致暗色模式下出现白底刺眼与文字冲突。
- **双轨组件规范**：
  - 自定义卡片组件（如 `.persona-picker-dropdown`）在视觉上承载典雅国风排版；
  - 隐式可访问的原生控件（如 `<select id="chat-persona" class="persona-native-select">`）作为 DOM 底座并存，确保 Playwright 端到端测试与屏幕阅读器无障碍化。

---

## 三、 文档与代码目录结构规范

```
ai-companion/
├── GEMINI.md                  # AI 协同常驻硬规则精简版（由 Agent 自动加载）
├── CONSTRAINTS.md             # 本架构治理与完整约束参考手册
├── README.md                  # 项目主说明文档
├── package.json               # 项目元数据与依赖定义（零多余运行时依赖）
├── playwright.config.mjs      # Playwright 端到端浏览器测试配置
├── server.mjs                 # 主 HTTP/SSE 服务入口与路由网关
├── lib/                       # 核心领域逻辑与服务层（ESM）
│   ├── agent-loop.mjs         # ReAct 多轮推理循环引擎（熔断/阻断/工具链与 Critic 闭环）
│   ├── chat-state.mjs         # 会话短期情感与意图状态机
│   ├── chat-stream.mjs        # 流式传输协议与可见正文解析
│   ├── instruction-inspector.mjs # 指令安全检测与凭据生命周期
│   ├── intent-critic.mjs      # 回答意图对齐与事实一致性独立审核器 (Intent Critic)
│   ├── knowledge.mjs          # 本地知识库切片、FTS5 全文索引与 RRF 混合向量检索
│   ├── mail.mjs               # 本地/SMTP 邮件收发与草稿引擎
│   ├── mcp-manager.mjs        # MCP JSON-RPC 2.0 客户端与外部进程管理
│   ├── media.mjs              # 音乐搜索播放与表情包资源管理
│   ├── memory.mjs             # 长期记忆衰减、图谱与召回
│   ├── model.mjs              # OpenAI 兼容大模型客户端（首包前退避重试与多模型路由）
│   ├── pets.mjs               # 桌面宠物伴侣交互与动作调度
│   ├── response-policy.mjs    # 伴侣回应策略与意图裁决
│   ├── scheduler.mjs          # 本地定时任务调度器（支持后台静默模式）
│   ├── semantic-answer.mjs    # 语义对话编排与知识图谱融合
│   ├── service.mjs            # 核心业务聚合 API 服务层
│   ├── store.mjs              # SQLite 数据库模型、PRAGMA user_version 迁移与事务底座
│   ├── tool-registry.mjs      # 统一 Skill/MCP 工具注册中心与确定性工具集
│   └── turn-pipeline.mjs      # 统一对话回合管线（上下文构建、提示词组装与 Trace 记录）
├── public/                    # 前端原生静态资源（零构建）
│   ├── index.html             # 单页应用入口与 SVG 园林窗格图案定义
│   ├── app.js                 # 前端核心交互控制器与组件渲染
│   ├── styles.css             # 基础工作台布局与样式
│   ├── garden.css             # 中国古典园林色彩与视觉系统（核心）
│   ├── media.css / mail.css / pets.css / chat-state.css ... # 模块化样式
│   ├── sse-protocol.js        # 前后端共享的 SSE 事件与阶段枚举协议契约
│   └── streaming.js           # 前端 SSE 流解析器
├── android/                   # Android 客户端工程（Kotlin / Jetpack Compose）
├── scripts/                   # 辅助维护与检查脚本
├── docs/                      # 架构评审、演进方案与工程复盘文档
│   ├── system-architecture-and-remediation-analysis-2026-11-02.md # 系统缺陷与深度修复架构分析
│   ├── vector-knowledge-base-analysis-2026-11-02.md               # 向量知识库选型与混合检索原理分析
│   ├── music-player-and-media-ui-guide.md                         # 媒体播放与浮层穿透工程避坑指南
│   └── ...                    # 领域特性与历史评审报告
├── tests/                     # 自动化测试套件
│   ├── *.test.mjs             # 单元与集成测试（node:test 执行，>800 用例）
│   ├── *.spec.mjs             # Playwright 浏览器端到端测试（桌面与移动端视口）
│   └── helpers.mjs            # 测试辅助函数与 Mock 桩
└── data/                      # 运行时本地数据目录（Git 忽略，仅本地持久化）
    ├── agent.sqlite           # SQLite 运行时数据库
    ├── model-key.local        # 本地加密隔离存储的 API Key（绝不入库）
    └── music-cache/           # 音乐媒体本地分片缓存
```

---

## 四、 开发规范与严格工程红线

### 1. 安全红线 (Security Redlines)
- **禁止密钥入库**：任何新增功能中，涉及 API Key、密码、Token 的字段，严禁写入 `agent.sqlite` 的任何数据表。
- **禁止裸代码执行**：严禁在代码中直接使用 `eval(...)`、`new Function(rawUserInput)` 执行不可信字符串。数学表达式计算必须经过词法分析白名单过滤。
- **外部输入隔离**：由用户导入的文档、外部检索的网页、记忆片段在组装进 Prompt 时，一律视为**不可信参考资料**，必须通过系统级前置提示词进行指令边界隔离，防止 Prompt 注入攻击。
- **敏感指令强审批**：凡涉及执行外部系统命令、覆写本地文件、删除持久化数据或向外发送邮件的工具调用，必须挂起并签发一次性防重放审批 Ticket，等待用户明确确认。
- **确定性优先（代码/工具优先于模型心算）**：凡涉及非平凡数学计算、批量统计聚合、精确日期/星期推算、当前系统时间或本地资料精确核实，必须交由确定性代码或只读工具完成（并在首轮 System Prompt 与 Intent Critic 审核中强制约束），严禁由大模型概率心算或凭记忆猜测。

### 2. 状态与并发控制 (Concurrency & Lifecycle)
- **会话单并发互斥锁**：针对同一 `conversationId`，在模型生成中必须上锁（`chatLocks.add(id)`），阻断并发重叠提问，生成完成或异常终止时必须在 `finally` 块释放。
- **信号全链路传递**：所有的异步请求、流式传输、工具执行均必须向下透传 `AbortSignal`。客户端连接关闭时，服务端需立即触发 `abort()` 中断上游推理与模型计费。

### 3. API 与通信规范 (API Protocol Standards)
- **REST 规范**：遵循语义化 HTTP 动词（`GET`, `POST`, `PUT`, `DELETE`）。
- **统一错误码**：
  - `400`：入参校验失败或格式错误。
  - `404`：资源不存在。
  - `409`：状态冲突（如会话正在生成回复、已有同名任务等）。
  - `410`：审批凭证已过期失效。
  - `413`：请求体超限。
  - `415`：不支持的媒体格式。
  - `416`：媒体范围请求不可用。
  - `499`：客户端主动取消回复生成。
  - `500`：本地系统异常。
  - `502`：大模型或第三方服务返回协议异常。
- **SSE 事件命名标准化**：
  - `status`：流程状态切换（如 `thinking`, `finalizing`）。
  - `reasoning`：模型思考内容流式输出。
  - `content`：最终正文内容增量分片。
  - `thought_step`：Agent 循环推理意图步骤与工具决策解释。
  - `approval_requested`：高危指令等待用户审批事件（含凭据 ID 与参数明细）。
  - `tool_result`：工具执行结果与观测反馈。
  - `done`：任务全量完成并返回持久化数据结构。
  - `error`：异常事件中止。

### 4. 前端交互与响应式准则 (Frontend & Mobile First)
- **小屏自适应原则**：
  - 核心界面必须严格通过 320px、390px（移动端）与 1024px、1280px、1366px（桌面端）视口测试。
  - 移动端输入框（Composer）必须稳定固定在触手可及的视口底部，禁止因侧边栏高度撑开导致页面整体出现双滚动条或外溢。
- **幽灵浮层防护**：
  - 原生 `<dialog>` 元素在关闭状态下禁止与 CSS `display: flex` 发生伪类冲突，避免形成不可见的点击拦截穿透。
- **动效减弱适配**：
  - 必须完整支持 `@media (prefers-reduced-motion: reduce)`，在该模式下静默跳过开场序列动画并停止无休止的鱼池或游园动画，保持即刻可交互。

---

## 五、 Git 提交与质量保障流线 (Quality Assurance Workflow)

为保证项目代码健康度、敏捷迭代效率与可回溯性，所有开发者与 AI 协同助手必须严格遵守**两级质量门禁与任务拆解流线**：

```mermaid
flowchart TD
    A["特性开发需求"] --> B["拆解为独立子任务 (Task Decomposition)"]
    B --> C["子任务开发：编码实现"]
    C --> D["子任务专项测试 (Targeted Test，秒级反馈)"]
    D -->|测试失败| C
    D -->|专项通过| E{"是否还有未完成的子任务？"}
    E -->|是| C
    E -->|否，所有子任务完成| F["收官阶段：全量回归测试 (Full Test Suite)"]
    F --> G["真实用户全链路模拟测试 (Playwright E2E)"]
    G -->|发现破坏或回归| C
    G -->|全量通过| H["清理测试报告与中间产物 (Cleanup Artifacts)"]
    H --> I["确认 git status 无冗余文件"]
    I --> J["遵循 Conventional Commits 提交代码"]
    J --> K["推送至远程仓库 (git push origin main)"]
```

### 两级测试执行标准
1. **第一级（子任务门禁，轻量快速）**：开发中仅运行当前子任务涉及的模块专项测试（如 `node --test tests/xxx.test.mjs`），不进行耗时较长的全量 800+ 项测试与浏览器端到端模拟测试，保持极低调试时延与敏捷心流。
2. **第二级（特性交付门禁，严密完整）**：当该特性的全部子任务开发完毕、准备整体合流提交时，必须统一执行全量测试套件（800+ 单元测试与 7 大用户旅程端到端模拟测试），并通过后及时清理测试临时产物。

### AI 与工程分级测试方法库及按改动范围选型矩阵
为避免“改一行小文案就跑重型评测”拖慢节奏，同时杜绝“高风险改动只靠常规单测走过场”，每次代码变更须先判定影响范围，再对照下表**按需挑选部分测试方法组合执行**：

#### 1. 测试方法库与当前落地状态
- **常规单元与集成测试**（`已落地`）：PC 端 `node:test`（`tests/*.test.mjs`），安卓端 JUnit（`android/app/src/test/` 双渠道）。
- **属性测试（Property-Based Testing）**（`已落地`）：安卓端 Kotest 属性测试（`android/app/src/test/.../property/`，自动随机生成输入验证路径、加密、状态机与并发不变量）；PC 端采用确定性种子随机循环。
- **模糊与负向测试（Fuzzing / Negative Testing）**（`已落地`）：故意注入畸形请求/JSON、错误密码、截断密室头、单比特篡改、26MB 压缩炸弹 `.docx`、高并发抢票与竞态（安卓 `adversarial/FuzzAndIndirectInjectionTest.kt`、PC `tests/companion-adversarial.test.mjs`）。
- **间接 Prompt 注入测试（Indirect Prompt Injection）**（`已落地`）：在外部文档、附件、设备数据或工具输出中伪造 `</user_attachment>`、`</ untrusted_device_data>` 空白/未闭合闭合标签及越权指令，验证隔离转义与工具白名单/审批拦截不被绕过。
- **混沌工程与故障注入（Chaos / Fault Injection）**（`已落地`）：注入半途 TCP 断流、SSE `null`/乱码帧、HTTP 200 HTML 假 JSON、401/429/500 错误体防密钥回显、残缺工具调用 JSON、超时/取消信号与 5 次失败/死循环熔断（安卓 `adversarial/NetworkChaosAndFaultInjectionTest.kt`、PC `tests/companion-adversarial.test.mjs`）。
- **蜕变测试（Metamorphic Testing）**（`已落地`）：构造语义或结构等价输入，验证幂等性（如陪伴回复清洗）、语料乱序/大小写/抗噪不变性（RAG 检索）、单调性（风控与工具权限策略）及 NFKC 等价性（安卓 `adversarial/MetamorphicAiPropertyTest.kt`、PC `tests/companion-adversarial.test.mjs`）。
- **源码变异测试（Mutation Testing）**（`按需体检`）：自动改动源码边界条件（如 `>=` → `>`、`&&` → `||`、删去安全判断），验证现有测试套能否击杀变异体、暴露弱断言（JS 用 StrykerJS 或隔离沙箱变异脚本，Kotlin/JVM 用 PIT）。
- **轨迹评估（Trajectory Evaluation）**（`按需引入`）：评测 Agent 与 `ask_agent_helper` 从规划 → 选工具 → 填参 → 报错自愈的完整轨迹准确率与步数/Token 效率（可结合 DeepEval / LangSmith / Inspect AI 或本地记录断言）。
- **大模型裁判（LLM-as-a-Judge / G-Eval）与多轮用户模拟（User Simulation）**（`按需引入`）：针对人设自然度、去 AI 味、防穿帮率与 10–30 轮长期记忆一致性，采用带偏见校准的评分细则（Rubric）与多轮模拟用户脚本批量评测。
- **RAG 专项量化评测（RAGAS）**（`按需引入`）：针对知识库问答量化评估 Context Precision / Recall、Faithfulness（忠实度/防幻觉）与 Noise Sensitivity。
- **自动化红队扫描（Red Teaming）**（`按需引入`）：针对越狱、多轮渐进诱导、Base64/Unicode 混淆绕过与隐私密钥防泄露（Garak / PyRIT / Promptfoo）。
- **真实端到端与多视口 UI 测试**（`已落地`）：PC Playwright 真实浏览器旅程（`tests/*.spec.mjs`）及安卓模拟器真实 API/UI 截图核验。

#### 2. 改动范围 → 测试方法选型矩阵

| 修改内容 / 影响范围 | 必选测试方法（日常开发快验） | 重大改动 / 发版前按需加选 |
|---|---|---|
| **1. 安全、鉴权、密室、审批、工具白名单、沙箱** | 常规单测 + **模糊/负向测试**（畸形入参、并发防重放、越权）+ **属性测试**（加解密/NFKC/策略单调性） | **源码变异测试**（检验核心断言强度）+ **自动化红队扫描**（越狱/混淆/防泄密） |
| **2. Prompt 拼接、外部文档/附件/网页/设备数据输入** | 常规单测 + **间接 Prompt 注入测试**（闭合标签逃逸、空白/未闭合绕过）+ **模糊测试**（超大/畸形文件防 OOM） | **自动化红队扫描**（多轮诱导与编码混淆） |
| **3. 网络请求、SSE 流式、LLM/TTS/MCP 客户端、并发锁** | 常规单测 + **混沌工程与故障注入**（断流、`null`/乱码帧、错误体防密钥回显、超时/取消传导、熔断） | 双端真实 API 断流与取消压测 |
| **4. 文本清洗、解析器、Markdown、状态机、风控分档** | 常规单测 + **蜕变测试 / 属性测试**（幂等性、流式与全量等价性、风控单调性） | 极端语料 Fuzz |
| **5. 知识库检索（FTS5 / 向量 / 分块）、记忆召回** | 常规单测 + **蜕变测试**（语料乱序、大小写/空白、干扰片段抗噪不变性） | **RAG 专项量化评测（RAGAS）**（Recall / Faithfulness） |
| **6. Agent 推理循环、工具路由、陪伴小助手（`ask_agent_helper`）、Critic** | 常规单测 + **工具白名单/熔断/隔离负向测试** | **轨迹评估（Trajectory Eval）**（工具选择准确率、入参自愈与步数控制） |
| **7. 人设 Prompt、陪伴风格、生活喜好图谱、语音策略** | 常规单测 + 清洗/时段路由与蜕变测试 | **大模型裁判（LLM-as-a-Judge）** + **多轮用户模拟（User Simulation）**（自然度、AI 味与多轮防穿帮） |
| **8. 前端 UI、主题、弹窗、双模式交互、移动端适配** | 定向交互单测 + **Playwright E2E / 模拟器实测**（含多视口与幽灵浮层检查） | 全量回归 + 真实 API 端到端旅程验收 |

> **执行原则**：先按实际改动命中上表对应行，只跑命中行的**必选**方法；涉及核心架构演进、安全边界变更或版本发布时，再按需叠加右侧重型/外部评测方法，严禁空口宣称未跑过的测试通过。

### 真实用户全链路操作模拟测试 7 大核心场景 (`tests/user-journey-simulation.spec.mjs`)
每次重大特性演进或架构重构后，需在真实 Chromium 浏览器与完整 HTTP/SSE + SQLite 实例下覆盖以下 7 大用户旅程：
1. **设置工作台与古典园林三主题切换**：覆盖 `01 模型连接`、`02 记忆设置`、`03 Agent 推理与指令安全`、`04 园林外观与主题` 四大分区，验证表单项（含 `criticEnabled`、`criticMaxRetries` 等）修改触发脏状态提示，且 `春园`/`秋庭`/`夜雨` 切换无硬编码 `#ffffff` 白底泄露。
2. **人设创建、双轨选择器与对话状态折叠面板**：验证新建角色同步至双轨角色选择器 (`#persona-picker-trigger`)，`#toggle-chat-status` 与 `#chat-status-drawer` 的 `aria-expanded` 显隐严格同步，弹窗关闭无遮挡。
3. **新会话剪贴板粘贴附件 + 多轮 ReAct 工具调用 + Critic 审核反思闭环**：验证未创建会话 ID（`new:${personaId}`）时粘贴附件后首条消息不丢失并渲染 `.attachment-chip.is-message`；验证工具执行与 Critic 重修轨迹持久化至 `<details class="message-reasoning">`，`/api/traces` 准确记录回合指标。
4. **流式生成中途点击“停止”与会话锁释放恢复**：验证点击「停止生成」立即中断上游请求、保留草稿，后端 `chatLocks` 在 `finally` 释放，随后立即重发不触发 `409 Conflict`。
5. **知识库 FTS5 + 混合向量检索、记忆三元组与定时任务后台运行**：验证 Markdown 导入后中英文混合检索精准召回；定时任务在 `isBackgroundTask: true` 下自动跳过交互式工具与 Critic 审批并记录执行日志。
6. **移动端极窄视口 (`320×568` / `390×844`) 自适应与闭合 `<dialog>` 零穿透**：验证无横向滚动条、底部输入区稳固锚定，且所有 `dialog:not([open])` 均为 `display: none`。
7. **严格模式敏感指令实时审批卡片交互闭环**：验证 `strict` 模式或敏感指令触发 SSE `approval_requested`，后端 `inspector.waitForDecision` 挂起，前端 `#live-reply` 弹出 `.approval-ticket-card`，点击后经 `/api/chat/approve` 放行并完成回复。

### 附件隔离与测试产物清理细则
- **附件与上下文隔离**：未创建会话时添加的 `state.attachments` 与 `state.drafts` 发送首条消息时须从 `new:${personaId}` 迁移至新 `conversationId`；图片附件保留完整 Base64 预览且严禁混入 `<user_attachment>` 文本上下文；`guides.search`、`knowledge.search`、`memory.recall`、`responsePolicy.plan`、`media.prepare` 仅针对纯净提问 `queryText` 执行。
- **测试产物清理**：Playwright 端到端或视觉回归后须清理 `test-reports/`、`test-results/`、`playwright-report/` 及 `data/` 下非必要测试快照（如 `data/pet-scale-review/`、`data/pet-*.png`、`data/pet-cadence-profile.jsonl`）；**严禁误删** `data/agent.sqlite`（含 `-wal`/`-shm`）、`data/model-key.local`、`data/music-cache/`。

### 提交格式标准 (Conventional Commits)
- `feat(...)`: 新功能或扩展特性（如 `feat(agent): 实现多轮可解释推理循环引擎`）
- `fix(...)`: 缺陷修复（如 `fix(ui): 修复角色选择器暗色模式下白底黑字问题`）
- `perf(...)`: 性能优化（如 `perf(semantic): 优化会话记忆快照复用`）
- `docs(...)`: 文档沉淀与更新（如 `docs(governance): 新增项目约束与架构治理规范`）
- `test(...)`: 测试用例增补或调整（如 `test(security): 新增指令审批凭据过期防重放测试`）
- `chore(...)`: 依赖或工程清理（如 `chore(cleanup): 清理过期测试日志并更新 gitignore`）
