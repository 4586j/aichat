# 栖忆（QiYi AI Companion）项目架构审核与优化建议

| 审核信息 | 内容 |
|---|---|
| 审核日期 | 2026-12-21 |
| 代码基线 | `feat/phone-agent` · `545136943fc75d1a94c8a31ceaf906c1c7449521` |
| 审核范围 | PC/Web 与 Android 双端，含三层记忆、Slash 命令、独立 Agent 提示词 |
| 审核方式 | 源码与项目约束核对、定向自动化测试、内存数据库复现、模拟模型调用、合成数据性能测试 |
| 结论状态 | 记录审核发现与整改建议。审核期间未改动业务代码，文中的修复建议尚未实施 |

## 摘要

栖忆的本地优先架构适合个人 AI 工作台。建议保留 Node.js、SQLite、原生 ESM、Kotlin 和 Compose，优先解决**数据恢复、记忆隔离、执行权限和双端协议**问题。现阶段收益最高的架构改动，是让同一业务规则在所有入口生效。

> **数据恢复提醒**　当前版本的 PC 工作台 JSON 备份在恢复时会丢失部分字段，且检索缓存可能继续返回覆盖前的资料。修复和验证完成前，建议保留独立的原始数据副本，避免把该 JSON 作为唯一恢复手段。

| 优先处理的发现 | 证据 | 影响 |
|---|---|---|
| [备份恢复改变会话和记忆属性](#restore) | 内存数据库已复现 | 陪伴会话变为 Agent，工作记忆变为角色记忆，过期时间丢失 |
| [知识库恢复后仍能检索旧资料](#index) | 内存数据库已复现 | 数据库与模型检索上下文不一致 |
| [记忆作用域检查不统一](#memory-access) | PC 已复现，Android 静态审查 | 角色偏好可能进入工作会话，工具读写与自动召回规则不同 |
| [密室联网能力与界面说明存在差异](#vault) | 静态审查 | 使用远程模型时，无法保证推理内容只留在本机 |
| [局域网同步协议不兼容](#sync) | PC 业务服务已复现，连接策略为静态审查 | 文档、记忆写入被拒绝，跨端同步可能丢失作用域 |
| [附件和流式响应限额不一致](#attachments) | 本地 HTTP 与 SSE 已复现 | 图片被截断，或客户端报错但消息已保存 |

### 阅读导航

1. [整体评价与当前架构](#overview)
2. [数据与隐私问题](#data)
3. [Agent 推理、审核与子代理](#agent)
4. [记忆与知识图谱](#memory)
5. [知识库、RAG 与性能](#rag)
6. [审批、工具和扩展](#tools)
7. [存储、流式通信与并发](#storage)
8. [Android 与 PC 前端](#clients)
9. [其他业务模块逐项建议](#modules)
10. [目标架构与双端契约](#target)
11. [测试证据与覆盖缺口](#tests)
12. [分阶段整改路线](#roadmap)

**证据说明**　“已复现”表示在本次审核中用合成数据或模拟服务观察到了相应行为。“静态审查”表示确认了相关代码路径，实际触发条件和用户影响仍需集成测试验证。P0、P1、P2、P3 分别表示优先修复、近期治理、后续优化、按需改进，均为本次审核建议。

<a id="overview"></a>

## 1. 整体评价与当前架构

### 1.1 架构评分

以下分数为基于源码、实现完整度和测试证据的工程判断，满分 10 分。分数用于比较改进方向，自动化测试结果单独列在[第 11 节](#tests)。

| 架构维度 | 评分 | 评价 |
|---|---:|---|
| 技术选型 | 9.0 | 本地优先、原生技术栈适合个人 AI 产品 |
| 模块化 | 6.5 | 独立能力模块较完善，核心编排层承担任务过多 |
| Agent 推理 | 8.0 | 已有多轮推理、审核、熔断、子代理和断点恢复 |
| 记忆系统 | 7.5 | 作用域、时效与冲突处理齐备，读写入口仍有分歧 |
| 知识库与 RAG | 7.5 | 混合检索设计合理，索引重建成本较高 |
| 数据持久化 | 7.0 | 事务和迁移基础扎实，备份恢复存在字段遗漏 |
| 安全与隐私 | 6.5 | 已有多类权限机制，部分执行入口仍未覆盖 |
| PC 前端 | 6.5 | 交互能力丰富，状态管理和渲染较集中 |
| Android 架构 | 7.0 | 原生能力丰富，Repository 和 UI 职责过多 |
| 双端一致性 | 5.0 | 接口协议、作用域与命令处理出现差异 |
| 自动化测试 | 8.5 | 现有测试覆盖广，缺少跨模块组合验证 |
| 可维护性 | 6.5 | 大型编排文件和双端重复实现增加回归成本 |

### 1.2 当前架构

两端均可独立运行。PC 端由浏览器界面和本地 Node 服务构成，Android 自行实现模型连接、工具执行与持久化。图中虚线表示设计中的局域网同步链路，其实际兼容性见[第 2.5 节](#sync)。

```mermaid
flowchart TB
    U["用户"]
    subgraph PC["PC / Web"]
        W["原生 JS 与 CSS"] --> H["HTTP / REST / SSE"] --> S["Service"]
        S --> P["Turn Pipeline"]
        P --> SA["语义回答"]
        P --> L["ReAct 循环"]
        L --> A["审批与 Critic"]
        L --> T["工具注册表与 MCP 适配"]
        P --> M["记忆与图谱"]
        P --> K["FTS5 与向量混合检索"]
        S --> O["定时任务、媒体、邮件、宠物"]
        M --> D[("SQLite")]
        K --> D
        O --> D
    end
    subgraph Mobile["Android"]
        C["Jetpack Compose"] --> V["QiYiViewModel"]
        V --> R["QiYiRepository"]
        V --> G["ChatGenerationManager"] --> R
        R --> MA["移动端 Agent"]
        MA --> MT["设备、SSH、MCP、工坊"]
        R --> MM["记忆、知识库与图谱"]
        MM --> RD[("Room")]
        R --> RD
        R --> SY["LanSyncEngine"]
    end
    U --> W
    U --> C
    L --> Model["本地或远程模型"]
    SA --> Model
    MA --> Model
    SY -.-> H
```

主要入口包括 [server.mjs](../server.mjs)、[service.mjs](../lib/service.mjs)、[Web 应用](../public/app.js)、[QiYiApplication.kt](../android/app/src/main/java/com/qiyi/companion/QiYiApplication.kt) 和 [QiYiRepository.kt](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt)。项目技术边界见 [GEMINI.md](../GEMINI.md) 与 [CONSTRAINTS.md](../CONSTRAINTS.md)。

<a id="data"></a>

## 2. 数据与隐私问题

<a id="restore"></a>

### 2.1 P0 · 工作台备份恢复遗漏会话与记忆字段

**已复现。** [导出逻辑](../lib/backup.mjs#L97) 读取整行数据，[恢复会话](../lib/backup.mjs#L238) 和[恢复记忆](../lib/backup.mjs#L296) 使用手写字段列表，遗漏的字段在写入时采用[数据库默认值](../lib/store.mjs#L284)。

在源内存库中建立陪伴会话和一条已过期的 Agent 工作记忆，导出备份，随后在另一个内存库中覆盖恢复。读取结果如下。

| 字段 | 备份中的值 | 恢复后的值 |
|---|---|---|
| `conversations.mode` | `chat` | `agent` |
| `memories.scope` | `agent` | `persona` |
| `memories.validUntil` | `2020-02-02T00:00:00.000Z` | `null` |

源码还显示，`validFrom`、`supersededBy` 未在恢复时写回。工作台备份未完整导出图谱关系与证据，覆盖恢复会清空相关表。[密室快照恢复](../lib/hidden-vault.mjs#L320) 也需检查时效和替代关系字段。

**建议**

- 将格式版本与数据库迁移分开管理，维护明确的字段清单和旧版本转换器。
- 在覆盖前校验必需集合、ID 引用、枚举、数值范围和版本兼容性。校验失败时保持原数据不变。
- 合并恢复时建立消息 ID 对照表，检查分支锚点、摘要游标、书签和图谱证据等关联。
- 区分需要完整备份的原始业务数据和可以重建的派生索引，明确显示未包含的内容。

**验收**　对旧版与当前版本分别执行导出、合并恢复、覆盖恢复、再次导出。对关键字段与关联逐项比对，并验证恢复后的实际记忆可见性。

<a id="index"></a>

### 2.2 P0 · 覆盖恢复后知识库仍返回旧资料

**已复现。** [ensureIndex()](../lib/knowledge.mjs#L237) 使用分块总数和最大 `rowid` 作为缓存签名。资料完全替换后，这两个值仍可能相同。[工作台恢复入口](../lib/service.mjs#L1286) 未显式通知检索模块清理缓存。

| 复现步骤 | 结果 |
|---|---|
| 在目标库导入并检索 `willow.md` | 成功命中，建立缓存 |
| 用仅包含 `orchid.md` 的备份覆盖目标库 | 数据库中只剩 `orchid.md` |
| 检索 `orchid` | 无结果 |
| 检索 `willow` | 仍命中旧文档 `willow.md` |

**建议**　先在恢复成功后显式清空检索缓存。随后引入单调递增的 `knowledgeRevision`，让导入、删除、修改、重新分块、备份恢复和同步在数据变更事务中更新版本。后台构建完成时再次核对版本，防止旧索引覆盖新状态。

**验收**　在分块数和最大行号均不变时替换整库，新资料应立即可查，旧资料不能出现在搜索结果或模型上下文中。

<a id="memory-access"></a>

### 2.3 P0 · 记忆权限未覆盖所有入口

目标规则来自 [PC 记忆引擎](../lib/memory-logic.mjs#L24)、[Android 记忆引擎](../android/app/src/main/java/com/qiyi/companion/data/knowledge/MemoryLogicEngine.kt#L66) 和 [PC 记忆编辑界面](../public/app.js#L3615)。

| 使用环境 | 预期可读范围 |
|---|---|
| 单聊 Agent | `agent` 和 `shared` |
| 角色陪伴 | 本角色的 `persona` 和 `shared` |
| 群聊 | 当前发言角色的 `persona` 和 `shared` |
| 密室 | 本密室独立存储中的角色记忆 |

**PC 已复现。** [普通管线](../lib/turn-pipeline.mjs#L171) 对已确认偏好另行查询，未同步检查作用域、有效期与替代关系。[语义管线](../lib/semantic-answer.mjs#L26) 使用 `memory.list(personaId)` 获取候选，再交给[检索计划](../lib/retrieval-plan.mjs#L16)。这两处都可能带入本轮不可见的内容。

在单聊 Agent 中分别准备带有唯一标记的角色专属偏好、Agent 工作记忆，关闭 Critic 后捕获最终回答请求。

| 模式 | 角色专属偏好进入 Agent | 工作记忆进入 Agent |
|---|---|---|
| Legacy + Tags | 是，异常 | 是 |
| Legacy + Native | 是，异常 | 是 |
| Semantic + Tags | 是，异常 | 是 |

**Android 静态审查。** [自动召回](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt#L1446) 使用新作用域规则，[主动搜索](../android/app/src/main/java/com/qiyi/companion/data/agent/AgentMemoryAndHistoryTools.kt#L43) 仍使用旧版角色筛选。[工具写入](../android/app/src/main/java/com/qiyi/companion/data/agent/AgentMemoryAndHistoryTools.kt#L84) 默认全局，并按全文跨角色查重。相同文本在不同作用域中的记录可能被合并。

**建议**　将普通召回、确认偏好、主动工具、子代理、后台任务和社交评论接入统一的记忆访问服务。进入排序、Prompt 组装或图谱推理前，先限定可读范围，再过滤过期、归档和已替代记录。具体设计见[第 4 节](#memory)。

<a id="vault"></a>

### 2.4 P0 · 密室联网能力与离线说明存在差异

**静态审查。** [PC 密室运行时](../lib/hidden-vault.mjs#L475) 使用独立内存数据库，同时共享主系统模型客户端、TTS 和媒体设置。[Android 聊天请求](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt#L2297) 使用当前配置的模型地址。部分[界面提示](../public/app.js#L2678)将密室描述为本地离线隐私空间。

本地存储加密、主库隔离和推理过程禁止联网是三项独立能力。配置远程模型后，现有调用链无法保证推理内容只留在本机。本次没有使用真实密室数据进行外发验证。

| 建议的隐私模式 | 可用能力 |
|---|---|
| 严格离线 | 仅本地模型、本地知识库、本地计算。未配置本地模型时明确提示 |
| 受限联网 | 仅允许用户明确指定的服务，调用前说明会发送哪些内容 |
| 自定义 | 分别设置模型、TTS、音乐、搜索与扩展工具权限 |

还需处理临时状态。[旁白请求](../public/app.js#L2663) 使用全局 `btwCard`，[密室锁定](../public/app.js#L3501) 未清理该状态。建议按会话和密室绑定旁白、流式回复、失败缓存及语音任务，锁定时取消请求并拒绝迟到结果。

**验收**　在严格离线模式下使用模拟网络计数器，确认没有远程请求。生成中锁定密室后，其他会话不能显示其旁白、语音或流式内容。

<a id="sync"></a>

### 2.5 P0 · PC 与 Android 局域网同步协议不兼容

[Android 推送逻辑](../android/app/src/main/java/com/qiyi/companion/data/sync/LanSyncEngine.kt#L221) 与 PC 的[文档导入](../lib/service.mjs#L875)和[记忆保存](../lib/service.mjs#L881)要求不同。

| 项目 | Android 发送或解析 | PC 业务接口 |
|---|---|---|
| 文档 | `title, content, source` | `name, data`，文件内容为 Base64 |
| 记忆 | `content, kind, weight` | `personaId, content, category, importance` 等 |
| 重要性 | 1～5 的整数 | 0～1 的数值 |
| 作用域与有效期 | 当前同步快照未保留 | 支持三层作用域及有效时间 |

**PC 业务服务已复现。** 将手机端当前构造的两组参数分别交给内存库中的桌面服务，得到以下结果。

```text
document 400 文件名称无效。
memory   400 角色 ID不能为空或超过 100 个字符。
```

**连接策略静态审查。** [Android 同步界面](../android/app/src/main/java/com/qiyi/companion/ui/screens/LanSyncDialog.kt#L78) 提示将服务监听地址设为 `0.0.0.0`，但 [PC Host 校验](../server.mjs#L481) 仅接受 localhost 和 127.0.0.1。按界面提示使用普通局域网 IP 直连时，请求会被拒绝。手机端探测与同步还会读取整站备份，传输范围超出文档、记忆和日记的实际需要。

**建议**　保留管理接口的本机访问限制，另设默认关闭、需设备配对和认证的同步接口。接口按 `/api/sync/v1/` 版本化，覆盖设备配对、能力协商、变更列表、文档、记忆、日记与冲突处理。以稳定 ID 和修订号去重，明确记录成功、重复、冲突与失败，拒绝将未识别的私有作用域自动转换成共享记忆。

**验收**　让 Android 请求生成器对接实际 PC 路由，执行双向同步、重复同步、作用域往返和未配对拒绝测试。真实局域网与设备验证仍需单独执行。

<a id="agent"></a>

## 3. Agent 推理、审核与子代理

### 3.1 P1 · 统一对话管线

[业务服务](../lib/service.mjs#L200) 将普通会话交给 [Turn Pipeline](../lib/turn-pipeline.mjs#L309)。[语义模式分支](../lib/turn-pipeline.mjs#L341) 提前返回，后续的命令解析、工具配置、附件组装和审核没有完整复用。群聊、后台任务和断点恢复还分别维护部分编排逻辑。

用同一条普通提问、文本附件和模拟模型分别测试三种模式，另用 `/calc 2+3` 检查命令路由。

| 功能 | Legacy + Tags | Legacy + Native | Semantic + Tags |
|---|---|---|---|
| 测试请求中的普通 Agent 工具数 | 6 | 0 | 0 |
| 当前文本附件进入回答模型 | 是 | 是 | 否 |
| `/calc 2+3` | 本地返回 5 | 未测 | 转交模拟模型 |
| `/calc` 模型调用次数 | 0 | 未测 | 2 |

[Native 音乐工具选择逻辑](../lib/turn-pipeline.mjs#L130) 会在部分场景中替换普通工具集合。语义路径使用纯净提问作为[最终用户消息](../lib/semantic-answer.mjs#L93)，导致当前附件正文丢失。检索阶段使用纯净提问是正确的，回答阶段还要带上经过隔离的附件内容。

**建议的统一流程**

```mermaid
flowchart TD
    A["原始用户输入"] --> B["输入标准化"]
    B --> C["身份、模式与权限判定"]
    C --> D{"Slash 命令路由"}
    D -->|可本地完成| E["按权限执行确定性工具"]
    D -->|需要模型| F["可选意图分析"]
    F --> G["检索计划与上下文预算"]
    G --> H["记忆与知识召回"]
    H --> I["组装回答上下文"]
    I --> J["计算本轮可用工具"]
    J --> K["Agent 推理与工具调用"]
    K --> L["确定性核验与可选 Critic"]
    L --> M["回复和媒体处理"]
    E --> N["统一提交回合结果"]
    M --> N
    N --> O["记录用量与轨迹"]
```

输入对象应保留独立的 `rawInput`、`queryText` 和 `promptContent`。普通工具和音乐工具按能力合并，然后统一应用模式、权限、用户设置及调用预算。群聊和后台任务可以保留独立策略，共用输入校验、数据访问、工具执行和结果提交。

### 3.2 ReAct 推理循环

[agent-loop.mjs](../lib/agent-loop.mjs) 已具备多轮工具交互、调用指纹、连续失败熔断、审批挂起、Critic 重修、限流恢复、流式缓冲和取消能力。建议保留这些实现并明确状态转换。

目前单一循环还负责模型请求、工具执行、审批、SSE、审核、用量统计和检查点。[自定义工具处理器](../lib/agent-loop.mjs#L345) 先于通用重复检测和[审批逻辑](../lib/agent-loop.mjs#L407)执行，音乐、子代理与普通工具走不同路径。

```mermaid
stateDiagram-v2
    [*] --> Thinking
    Thinking --> ToolRequested
    ToolRequested --> ReviewingPermission
    ReviewingPermission --> WaitingApproval
    ReviewingPermission --> Executing
    WaitingApproval --> Executing
    WaitingApproval --> Rejected
    Rejected --> Thinking
    Executing --> Observing
    Observing --> Thinking
    Thinking --> Auditing
    Auditing --> Thinking
    Auditing --> Completed
    Thinking --> Paused
    Paused --> Thinking
    Thinking --> Cancelled
    WaitingApproval --> Cancelled
    Executing --> Cancelled
    Cancelled --> [*]
    Completed --> [*]
```

建议将模型、工具、审批、流事件和检查点分别交给专门组件，执行内核负责状态转换。保存检查点时记录当前阶段、已完成操作、预算和工具调用 ID，恢复时避免重放有副作用的操作。

| 运行预算 | 约束目标 |
|---|---|
| 最大推理轮数 | 限制反复推理，确保配置为 0 时按设计直答 |
| 最大模型调用次数 | 覆盖主代理、子代理、意图分析和 Critic |
| 最大 Token | 控制上下文及模型费用 |
| 最长执行时间 | 避免等待失控 |
| 最大工具调用次数 | 限制跨分支的总操作量 |
| 最大并发数 | 控制设备、网络和模型资源占用 |

### 3.3 Critic 与确定性核验

[Intent Critic](../lib/intent-critic.mjs) 根据用户目标、候选答案和工具轨迹决定是否重修。建议让能用代码判断的问题先由代码处理，再将复杂判断交给模型审核。

| 层级 | 实现方式 | 适用范围 |
|---|---|---|
| L1 | 确定性代码 | 数学结果、日期、JSON、引用编号 |
| L2 | 业务规则 | 必要工具使用、权限与证据完整性 |
| L3 | 模型 Critic | 用户意图、复杂推理、回答完整性 |

例如计算器返回值可以直接与候选答案核对。需要判断解释是否充分、多个目标是否均已完成时，再使用 Critic。记录每层的耗时、打回原因和审核后改善比例，以评估收益。

### 3.4 子代理、并行调研与用量统计

当前支持只读子代理与最多三路并行调研。[子代理循环](../lib/turn-pipeline.mjs#L466) 未接入与主代理相同的完整用量回调，[主回合轨迹](../lib/turn-pipeline.mjs#L927) 使用主循环调用计数。

**已复现。** 使用两个模拟调研分支和一次汇总，关闭 Critic 后观察到以下结果。

| 指标 | 结果 |
|---|---:|
| 模拟模型实际收到的请求 | 3 |
| `turn_traces.modelCalls` | 1 |
| `token_usage_logs` 行数 | 1 |

本次还捕获到未定义的检索阶段值。[发送端](../lib/turn-pipeline.mjs#L543) 使用 `SSE_PHASES.SEARCHING_SOURCES`，而[共享常量](../public/sse-protocol.js#L16) 未定义该属性。另一个统计偏差来自[语义模式](../lib/turn-pipeline.mjs#L369)，模型调用次数直接写为 2。

**建议**　用 `runId`、`parentRunId`、`conversationId` 和 `agentType` 关联执行记录。由模型客户端按每次真实请求记录用量，保留供应商上报值与估算值的区别。主运行聚合子运行成本、取消状态和失败原因。对共享事件名和阶段名增加协议测试。

<a id="memory"></a>

## 4. 记忆与知识图谱

### 4.1 已有能力与优化方向

| 能力 | 当前方法 | 建议 |
|---|---|---|
| 长期记忆 | SQLite / Room 结构化保存 | 保留，补齐来源信息 |
| 记忆衰减 | 分类半衰期、访问与强化次数 | 统计误归档和重复召回 |
| 作用域 | `shared`、`persona`、`agent` | 统一所有读写入口 |
| 矛盾消解 | 谓词规则和优先级比较 | 保存冲突证据，歧义时交给用户确认 |
| 时效记忆 | 有效时间区间 | 补充明确日期和时区边界测试 |
| 关联推理 | 有界两跳 Horn 规则 | 关联有效来源，来源失效后撤销推论 |
| 冗余控制 | MMR 多样性筛选 | 同时评测候选召回率和最终内容覆盖率 |
| 知识图谱 | PC 已有实体、关系和证据 | Android 补齐来源和作用域 |
| 自动总结 | 消息游标、批量提取 | 重新核对原文变化与回合版本 |

### 4.2 单一记忆访问入口

```mermaid
flowchart LR
    A["普通与群聊"] --> M["MemoryService"]
    B["主代理与子代理"] --> M
    C["语义分析与定时任务"] --> M
    D["主动记忆工具与社交评论"] --> M
    M --> P["角色、密室、作用域"]
    P --> V["有效期、归档与替代关系"]
    V --> R["召回、排序与多样性"]
    R --> G["基于有效证据推理"]
    G --> O["本轮可用记忆"]
```

建议定义 `MemoryContext`，包含 `personaId`、`conversationId`、`conversationMode`、`isGroup`、`vaultSlotId`、`operation` 与 `currentTime`。访问服务根据上下文先选定存储和可读范围，主动搜索与自动召回可以使用不同的相关性阈值。

每条记忆建议维护稳定 ID、所属范围、所属对象、内容、类别、置信度、重要性、来源会话、来源消息、有效期、替代记录、修订号和证据。允许用户查看产生原因、原文来源和当前是否有效。

### 4.3 按作用域去重与图谱证据

- [PC 自动总结](../lib/memory.mjs#L174) 使用 `personaId + content` 查重。建议加入作用域、所属对象和规范化内容，防止不同模式的同文记录互相强化。
- [Android 记忆编辑入口](../android/app/src/main/java/com/qiyi/companion/ui/QiYiViewModel.kt#L1381) 未传入已有作用域，[保存逻辑](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt#L1312) 对已有记录重建实体。建议编辑时保留未修改的作用域、创建时间和时效，记忆写入与旧记录替代使用同一事务。
- [Android 三元组实体](../android/app/src/main/java/com/qiyi/companion/data/db/Entities.kt#L207) 没有来源记忆和作用域字段。[非密室推理](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt#L1470) 读取全部三元组。建议参考 [PC 图谱证据](../lib/graph.mjs#L51)，建立记忆、证据、关系、推论之间的关联。

**验收**　删除、归档、替代或过期后，失去全部有效证据的推论应停止出现。若另有独立有效证据，推论应保留并指向剩余来源。

<a id="rag"></a>

## 5. 知识库、RAG 与性能

### 5.1 当前实现

PC 的[知识库](../lib/knowledge.mjs)已有文档解析 Worker、默认 1,000 字符分块、140 字符重叠、Markdown 标题路径、中文二元分词、SQLite FTS5、内存 BM25、向量相似度和 RRF 融合。语义模式还使用[多查询检索计划](../lib/retrieval-plan.mjs)控制文档占比和上下文预算。

[PC 本地向量](../lib/vector.mjs#L163) 由语义特征、子词和哈希投影构成，共 256 维。建议保留离线能力，通过同义改写、跨语言问答和干扰文档样本量化语义召回质量，再决定是否切换向量方案。

### 5.2 检索性能实测

使用内存 SQLite 和中英文混合合成文档。每个规模测量一次导入后的首次检索，随后对同一个查询执行 40 次热查询。查询词为 `garden orchid`，返回前 5 个结果。

| 文档分块数 | 导入后首次检索 | 热查询 P50 | 热查询 P95 |
|---:|---:|---:|---:|
| 205 | 109.59 ms | 1.09 ms | 1.92 ms |
| 1,640 | 934.12 ms | 6.38 ms | 8.56 ms |

**优先优化索引重建。** 在 1,640 个分块的测试中，第一次查询接近一秒，热查询 P95 为 8.56 毫秒。[ensureIndex()](../lib/knowledge.mjs#L237) 缓存失效后重载所有分块并生成分词、倒排索引和向量特征。[缺失向量回填](../lib/knowledge.mjs#L320) 还在循环内反复调用 `items.find()`。同步重建可能延迟其他 HTTP 和流式请求。

这是本机合成数据的单次基线，不包含真实磁盘、并发用户和模型推理。首次检索仅采样一次，不能据此推算生产环境延迟。

| 建议顺序 | 优化措施 | 预期收益 | 成本 |
|---:|---|---|---|
| 1 | 显式版本号与恢复后缓存失效 | 很高 | 低 |
| 2 | 使用按 ID 建立的 Map 替代循环内查找 | 高 | 低 |
| 3 | 文本、向量和倒排索引增量更新 | 很高 | 中 |
| 4 | Worker 后台构建并按版本切换 | 高 | 中 |
| 5 | 限定候选集合后再做向量精排 | 高，需同时验证召回率 | 中 |
| 6 | 按查询、权限范围和索引版本做有界缓存 | 中 | 低 |
| 7 | 可插拔 Embedding 服务与模型版本管理 | 依语料评测而定 | 中 |
| 8 | 独立向量数据库 | 当前收益待验证 | 高 |

### 5.3 Android 文档向量化

[Android 导入流程](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt#L1134) 对前 64 个分块顺序请求 Embedding，随后才写入文档和分块。长文档后续部分没有同等的向量覆盖。[检索逻辑](../android/app/src/main/java/com/qiyi/companion/data/knowledge/KnowledgeEngine.kt#L1045) 已具备本地词项索引，可以先提供关键词检索。

建议先提交文档与分块，再由后台任务按批生成向量。每个分块记录状态、模型标识、内容版本和重试次数。模型切换时按版本重建，失败时保留本地关键词检索能力。评测时单独统计长文档后半部分的召回率。

<a id="tools"></a>

## 6. 审批、工具和扩展

现有系统已有一次性审批凭据、过期控制、设备操作分级、SSH 命令确认、不可信数据标签、数学表达式解析以及独立凭据存储。当前需要解决的是不同工具入口的规则覆盖差异。

| 模块 | 当前实现 | 优化建议 |
|---|---|---|
| PC 内置工具 | [工具注册表](../lib/tool-registry.mjs#L137) | 声明来源、权限、适用模式与超时 |
| PC MCP | [动态注册](../lib/mcp-manager.mjs#L138) | 增加来源命名空间、重名检查和完整生命周期 |
| PC 审批 | [名称与参数检查](../lib/instruction-inspector.mjs#L28) | 优先使用本地审核过的能力元数据，未知权限默认需确认 |
| 子代理 | 只读工具白名单 | 与主代理共用权限计算器，子权限不得超出父权限 |
| Android 设备工具 | [Dispatcher 与审批](../android/app/src/main/java/com/qiyi/companion/data/agent/DeviceToolDispatcher.kt#L236) | 统一审计格式，执行前后验证设备状态 |
| Android SSH | [风险分级与审批](../android/app/src/main/java/com/qiyi/companion/data/ssh/SshAgentTools.kt#L89) | 保留，绑定目标主机、用户和会话 |
| Android 工坊 | [自定义 HTTP 工具](../android/app/src/main/java/com/qiyi/companion/data/workshop/CustomHttpToolEngine.kt#L173) | 统一外发权限、密钥使用范围与调用限制 |
| Android 记忆工具 | [直接访问 DAO](../android/app/src/main/java/com/qiyi/companion/data/agent/AgentMemoryAndHistoryTools.kt#L106) | 接入记忆服务，持久化删除要求预览和明确审批 |

**优先补齐删除审批。** Android 的 `memory_delete` 在精确命中后直接删除记录，当前执行路径没有使用设备和 SSH 已有的 `ApprovalBroker`。还需一并核对三元组删除。建议审批时展示目标、作用域和影响，绑定具体操作，拒绝、取消或过期时保持数据不变。

**统一工具身份与权限。** PC 注册表保存了 `safe` 和 `source` 属性，当前审批主要根据工具名和参数判断。建议工具描述包含 `id`、`namespace`、`source`、`inputSchema`、`riskLevel`、`readOnly`、`requiresNetwork`、`requiresApproval`、`allowedModes`、`timeout` 和执行函数。外部扩展声明的只读属性仍需本地策略核准。

统一执行顺序建议为“核对注册身份 → 校验模式与作用域 → 校验参数 → 评估风险 → 必要时审批 → 检查预算与取消 → 执行 → 记录结果”。所有自定义处理器也经过这一入口。

审核时在 PC 启动及业务源码中未找到完整的 MCP 服务注册、自动同步与关闭调用链。建议对启停、重连、工具移除、重名和未完成请求增加生命周期测试。

<a id="storage"></a>

## 7. 存储、流式通信与并发

### 7.1 数据库与长对话

[PC 存储层](../lib/store.mjs) 已有 WAL、外键、事务、版本迁移、预编译语句缓存与 FTS 索引。建议保留 SQLite，优先缩小读取范围。

[bootstrap()](../lib/service.mjs#L329) 集中加载角色、会话、文档、记忆、任务与运行记录。[前端每次聊天结束](../public/app.js#L2890) 又会刷新这些数据。[会话读取](../lib/service.mjs#L478) 返回整个消息列表，[聊天页面](../public/app.js#L2425) 遍历全部消息生成内容。

**长对话实测**　同一内存会话写入 5,000 条合成文字消息，不含图片。读取整段会话并完成 JSON 序列化，结果为 3,831,817 字节，约 3.65 MiB。三次测量分别为 81.88、210.61 和 154.05 毫秒，未计算网络传输、浏览器 DOM 构建、Markdown 渲染和布局耗时。

| 数据 | 建议读法 |
|---|---|
| 启动数据 | 基础设置、当前身份和必要摘要 |
| 会话列表 | 按更新时间分页 |
| 消息 | 首次读取最近 30～50 条，向上滚动再按 ID 游标取数 |
| 记忆和文档 | 按作用域查询摘要，按需取详情 |
| 聊天完成后的变化 | 根据回合结果或增量事件更新局部状态 |

<a id="attachments"></a>

### 7.2 P0 · 图片截断和 SSE 超限

**已复现。** 上传、持久化与流式回传使用不同的大小限制。

| 位置 | 当前限制 |
|---|---:|
| [前端单附件](../public/app.js#L713) | 8 MiB |
| [HTTP JSON 请求体](../server.mjs#L66) | 12 MiB |
| [后端单张图片内容](../lib/service.mjs#L169) | 2,000,000 字符 |
| [SSE 累计接收量](../public/streaming.js#L2) | 2 MiB |

2 MiB 合成图片载荷编码后的 Data URL 有 2,796,226 个字符，写入数据库后仅剩 2,000,000 个字符。另用本地 HTTP 服务、模拟模型、内存 SQLite 和项目实际使用的 SSE 读取器进行回传测试。

| 合成载荷 | 客户端读取结果 | 数据库消息数 |
|---|---|---:|
| 1 个 850 KiB 图片附件 | 收到 `done` | 2 |
| 2 个 850 KiB 图片附件 | 数据流超过大小限制 | 2 |

第二次测试中用户消息和助手回复均已入库。客户端将回复判为失败，重试可能重复提交。

**建议**

1. 在接收时统一校验单文件与整轮总大小，超限时明确拒绝，禁止静默截断图片。
2. 附件按独立资源存储，数据库保存 ID、所属范围、类型、大小、摘要和引用。密室附件使用对应的独立加密存储。
3. SSE 完成事件只回传附件元数据，客户端按需读取预览。保留流量上限作为资源保护。
4. 每次发送携带稳定的客户端请求 ID。断流后可查询提交结果，重试同一请求应返回原结果。

**验收**　覆盖单张大图、多图、混合附件、超限拒绝、断流重试和密室锁定。校验图片内容完整性、消息数及最终 UI 状态。

### 7.3 请求取消、后台任务与恢复

现有普通聊天使用会话锁，SSE 在断开时中止请求，并处理输出背压。[后台调度器](../lib/scheduler.mjs#L91) 维护运行集合和并发限制，[Android 任务调度](../android/app/src/main/java/com/qiyi/companion/data/tasks/ScheduledTaskCoordinator.kt#L87) 有任务认领与失败退避。

仍需补齐以下生命周期。

- [普通回合媒体准备](../lib/turn-pipeline.mjs#L400) 没有把本轮取消信号交给支持该参数的 [media.prepare](../lib/media.mjs#L180)。
- [MCP 调用](../lib/mcp-manager.mjs#L116) 在 RPC 开始前检查取消状态，执行中缺少对应的取消处理。关闭时仅清空等待队列和计时器，未主动结束所有等待中的 Promise。
- [普通 HTTP 路由](../server.mjs#L224) 和[密室旁白入口](../server.mjs#L283) 未完整向 `/btw` 传递取消信号。
- [断点恢复](../lib/service.mjs#L1300) 与正常回合分别维护上下文重建和提交逻辑，建议抽取共用操作，并对已完成的副作用保留幂等记录。

建议统一 `RunContext`，让模型、工具、子代理及媒体操作继承同一取消信号和截止时间。取消后验证上游已停止、待审批请求已释放、会话可立即重发、迟到结果不会进入当前页面。

<a id="clients"></a>

## 8. Android 与 PC 前端

### 8.1 核心文件规模与职责

| 文件 | 行数 | 主要职责与拆分方向 |
|---|---:|---|
| [public/app.js](../public/app.js) | 5,015 | 全局状态、路由、聊天、设置、附件、密室及 DOM 事件 |
| [ChatScreen.kt](../android/app/src/main/java/com/qiyi/companion/ui/screens/ChatScreen.kt) | 4,846 | 聊天展示、输入、语音、附件和平台交互 |
| [QiYiRepository.kt](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt) | 4,672 | 持久化、上下文、模型、工具、任务、媒体与备份 |
| [QiYiViewModel.kt](../android/app/src/main/java/com/qiyi/companion/ui/QiYiViewModel.kt) | 2,419 | 多个功能区共享页面状态和操作 |
| [lib/service.mjs](../lib/service.mjs) | 1,492 | 服务装配、群聊、消息提交、记忆、工作台与恢复 |
| [KnowledgeEngine.kt](../android/app/src/main/java/com/qiyi/companion/data/knowledge/KnowledgeEngine.kt) | 1,286 | 分块、索引、排序、引用和提示词 |
| [OpenAiClient.kt](../android/app/src/main/java/com/qiyi/companion/data/network/OpenAiClient.kt) | 1,191 | 网络协议、流式解析与多轮工具编排 |
| [lib/turn-pipeline.mjs](../lib/turn-pipeline.mjs) | 962 | 上下文、命令、工具选择、子代理、模型与结果处理 |

判断拆分边界时重点看独立变化的业务职责、状态所有权和测试难度。文件行数用于定位审查点。

### 8.2 Android 分层与提取顺序

建议先在现有 Gradle 模块内按职责分包，保持构建方式稳定。

```text
android/app/src/main/java/com/qiyi/companion/
├── core/       数据库、网络、安全、模型协议、统计
├── domain/     Agent、聊天、记忆、知识、工具、任务
├── data/       仓储、持久化、扩展、同步
└── feature/    聊天、书阁、人设、工坊、音乐、SSH、设置
```

| 当前职责 | 建议独立组件 |
|---|---|
| Prompt 构建 | `PromptContextBuilder` |
| Agent 推理 | `AgentOrchestrator` |
| 工具分发 | `ToolExecutionService` |
| Slash 命令 | `SlashCommandRouter` |
| 记忆、知识、会话读写 | `MemoryRepository`、`KnowledgeRepository`、`ConversationRepository` |
| 备份恢复 | `BackupRepository` |
| 定时任务 | `TaskExecutionService` |
| 媒体控制 | `MediaCoordinator` |

保留 `QiYiRepository` 作为兼容入口，每次只迁移一种职责，先用当前行为测试固定输入和结果。保留 [ChatGenerationManager](../android/app/src/main/java/com/qiyi/companion/data/chat/ChatGenerationManager.kt) 已实现的分会话任务管理。

### 8.3 Android Slash 命令的输入边界

**静态审查，未做真机复现。** [Prompt 组装](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt#L1758) 将动态上下文追加到最后一条用户消息，[命令调度](../android/app/src/main/java/com/qiyi/companion/data/QiYiRepository.kt#L2090) 再从这条消息提取命令。[命令解析器](../android/app/src/main/java/com/qiyi/companion/data/agent/SubAgentRunner.kt#L166) 会读取命令后的全部参数。

例如用户输入 `/calc 2+3`，时间标签、会话状态或知识片段可能一并进入表达式参数，导致校验失败。应在 Prompt 组装前对原始输入解析一次，向执行器传递结构化命令。增加带附件、带时间上下文、带知识命中和无模型配置的命令测试。

### 8.4 PC 零构建前端

现有 [媒体](../public/media.js)、[宠物](../public/pets.js)、[邮件](../public/mail.js) 和[记忆图谱](../public/memory-graph.js)已采用原生模块。建议沿用这一方式拆分入口。

```text
public/
├── app.js            应用初始化与模块装配
├── core/             API、路由、状态与事件
├── chat/             控制器、渲染、输入、附件、流与命令
├── memory/           记忆编辑与图谱
├── knowledge/        文档、检索与引用
├── settings/         模型、偏好和主题
├── personas/         角色与关系
├── vault/            解锁、锁定与状态清理
├── media/            音乐、语音、表情
└── components/       通用交互与无障碍组件
```

优先实现消息窗口化、流式局部更新和有界 Markdown 缓存。按会话与密室管理旁白、草稿、附件和取消控制器。最后再拆分主题、布局、组件和页面样式，保留 CSS 变量、原生表单底座及减少动画偏好。

<a id="modules"></a>

## 9. 其他业务模块逐项建议

下表是基于模块设计的优化方向，具体问题的复现与证据见前文。优先级反映建议实施顺序。

| 模块 | 当前方法 | 建议优化 | 优先级 |
|---|---|---|---|
| 角色人设 | 独立配置与专属模型 | 增加版本、修改历史和回退 | P2 |
| [陪伴模式](../lib/companion-mode.mjs) | 独立 Prompt、轻量工具、生活偏好 | 与 Agent 共用权限检查和输入处理 | P1 |
| [群聊导演](../lib/group-director.mjs) | 发言选择、关系和轮次控制 | 引入群聊总预算与共享事实快照 | P2 |
| [对话状态](../lib/chat-state.mjs) | 状态预测、证据消息、熟悉程度 | 记录状态变化原因和版本 | P2 |
| [回复策略](../lib/response-policy.mjs) | 场景规则控制歌曲与表情 | 提取可独立测试的规则配置 | P2 |
| [定时任务](../lib/scheduler.mjs) | 执行锁、失败处理、自动停用 | 统一任务预算与幂等标识 | P1 |
| [自主行为](../lib/autonomy.mjs) | 冷却时间、频率限制、忙碌检查 | 记录用户反馈，提交前复核上下文是否过期 | P2 |
| [断点恢复](../lib/resumable-runs.mjs) | 配额暂停、检查点、自动恢复 | 保留运行阶段及步骤执行状态 | P1 |
| [邮件](../lib/mail.mjs) | 预览、确认凭据、SMTP | 跟踪发送结果，保护重复提交 | P1 |
| [社交评论](../lib/social-comment.mjs) | 人设与记忆辅助生成 | 明确记忆可见范围与外部数据边界 | P1 |
| [音乐](../lib/music.mjs) | 在线检索、缓存和 Range | 将缓存清理等同步文件操作移出请求路径 | P2 |
| [表情包](../lib/media.mjs) | 本地与远程检索、场景策略 | 有界缓存、配置变更失效和完整取消 | P2 |
| [TTS](../lib/tts.mjs) | 远程合成与播放缓存 | 统一取消、队列和隐私策略 | P1 |
| [宠物](../lib/pets.mjs) | 动画状态、行为与互动 | 管理动画生命周期，减少后台开销 | P3 |
| [文件解析](../lib/document-worker.mjs) | Worker、PDF、DOCX | 引入队列和解析资源预算 | P2 |
| [内置指南](../lib/guides.mjs) | 本地索引与更新 | 关联应用、资料与索引版本 | P3 |
| [Android SSH](../android/app/src/main/java/com/qiyi/companion/data/ssh/SshAgentTools.kt) | 命令分级、主机管理、审批 | 独立会话生命周期与结果审计 | P1 |
| [Android 无障碍](../android/app/src/main/java/com/qiyi/companion/data/agent/a11y/QiYiAccessibilityService.kt) | 设备调度、屏幕隐私、操作审批 | 增加操作前后状态核对 | P1 |
| [Android 工坊](../android/app/src/main/java/com/qiyi/companion/data/workshop/SelfExtensionMetaTools.kt) | 自定义 HTTP、MiniApp、版本恢复 | 统一扩展权限与资源上限 | P1 |
| [Skill 与 MCP](../android/app/src/main/java/com/qiyi/companion/data/extensions/McpClientManager.kt) | 技能目录、动态工具与远端客户端 | 对齐注册协议和生命周期 | P1 |
| [用量统计](../lib/usage.mjs) | Token、缓存命中率与耗时 | 补齐子代理、语义路径及后台调用 | P1 |
| [备份](../lib/backup.mjs)与[同步](../android/app/src/main/java/com/qiyi/companion/data/sync/LanSyncEngine.kt) | JSON、归档、局域网 | 版本协议、字段一致性和增量同步 | P0 |

<a id="target"></a>

## 10. 目标架构与双端契约

建议采用模块化单体架构，在 PC 与 Android 端分别保留原生实现，共享业务契约和测试样例。下图表示两端都应具备的逻辑分层，不要求运行共同的后端服务。

```mermaid
flowchart TB
    subgraph Clients["客户端"]
        W["Web"]
        A["Android"]
    end
    E["应用入口 · 单聊、群聊、命令、任务与自主行为"]
    subgraph Core["Agent 执行内核"]
        C["RunContext"] --> R["意图与模式路由"]
        R --> P["任务与检索计划"]
        P --> B["Prompt 构建"]
        B --> G["Agent 状态机"]
        G --> F["确定性核验与 Critic"]
        F --> O["结果处理"]
    end
    subgraph Cap["能力模块"]
        M["记忆服务"] --> KG["知识图谱"]
        K["知识检索"]
        T["统一工具执行"]
        T --> X["MCP 与 Skill"]
        T --> D["媒体与设备"]
    end
    subgraph Infra["基础设施"]
        L["模型客户端"]
        S["权限、审批与联网策略"]
        DB[("SQLite 或 Room")]
        FS["附件存储"]
        LOG["事件与审计"]
        SY["备份与同步"]
    end
    W --> E
    A --> E
    E --> C
    P --> M
    P --> K
    G --> T
    G --> L
    T --> S
    L --> S
    M --> DB
    K --> DB
    O --> DB
    O --> FS
    O --> LOG
    DB --> SY
```

四项架构约定应优先落地。

1. **统一运行上下文。** 每个任务携带身份、会话模式、权限、预算、取消信号与追踪 ID。
2. **统一数据访问。** 业务模块通过领域服务访问角色、记忆、知识库、图谱与附件，避免各自重复实现过滤条件。
3. **统一工具执行。** 普通工具、子代理、MCP、SSH 和设备操作共用权限检查、审批与审计规则。
4. **统一双端契约。** JavaScript 和 Kotlin 分别执行同一组输入样例与预期结果，独立实现平台特有功能。

建议的契约目录如下，供后续实施时参考。

```text
contracts/
├── memory-scope.json
├── conversation-mode.json
├── slash-commands.json
├── tool-permissions.json
├── sync-schema.json
├── backup-schema.json
├── agent-events.json
└── fixtures/
    ├── memory-cases.json
    ├── command-cases.json
    ├── permission-cases.json
    └── sync-cases.json
```

<a id="tests"></a>

## 11. 测试证据与覆盖缺口

### 11.1 本次执行结果

PC 使用 Node.js 22.18.0，选取 29 个测试文件。Android 使用 Gradle 离线重新执行标准版与密室版的调试单元测试，核对两个渠道各 42 份测试报告。

| 测试范围 | 执行 | 通过 | 失败 | 跳过 |
|---|---:|---:|---:|---:|
| PC 核心架构相关测试，18 个文件 | 348 | 348 | 0 | 0 |
| PC 媒体、流式、用量等，11 个文件 | 320 | 320 | 0 | 0 |
| Android Standard Debug | 218 | 218 | 0 | 0 |
| Android CompanionVault Debug | 218 | 218 | 0 | 0 |
| **累计执行次数** | **1,104** | **1,104** | **0** | **0** |

两个 Android 渠道包含相同用例的重复执行。内存复现、模拟模型、SSE 复现与性能测量独立于此表，未计入 1,104 次执行。

```text
BUILD SUCCESSFUL in 49s
48 actionable tasks: 2 executed, 46 up-to-date
```

**验证边界**　本次未执行 PC 全量测试、完整 Playwright 用户旅程、Android 模拟器交互或真机局域网联调。没有使用真实聊天资料、真实密室内容或真实云端模型进行复现。安全相关内容为架构与源码审查，未进行运行环境安全认证。性能数据来自合成样本。

### 11.2 建议补充的测试

| 测试类型 | 验收重点 |
|---|---|
| 记忆权限矩阵 | Agent、陪伴、群聊、密室、子代理和定时任务的可见范围 |
| 最终 Prompt 快照 | 捕获模型实际收到的内容，检查不应出现的唯一标记 |
| 备份往返 | 关键字段、图谱、分支和引用关系保持一致 |
| 双端契约 | 手机端生成的真实请求能通过桌面端路由及校验 |
| 模式组合 | Legacy、Semantic、Native、Slash 与工具开关的组合 |
| 附件完整性 | 单图、多图、超限与重复发送，验证流事件和入库结果 |
| 运行轨迹 | 用量、模型调用次数、子代理成本与工具顺序 |
| 故障恢复 | 断网、取消、限流与重复恢复不产生重复副作用 |
| 性能基线 | 长会话、万级记忆、大知识库与并发流式响应 |
| RAG 质量 | Recall@K、MRR、引用正确率和抗无关资料干扰能力 |

现有单元测试能验证许多函数内部规则。下一步应在模型请求、工具执行、持久化和客户端回传等最终边界上进行断言，尤其重视跨模块组合后的行为。

<a id="roadmap"></a>

## 12. 分阶段整改路线

规模为相对估算，未进行工期承诺。每项整改应先补充能复现当前行为的专项测试，再对受影响模块实施改动。

### 12.1 第一阶段 · 数据正确性与隐私

| 编号 | 任务 | 规模 | 完成标志 |
|---|---|---|---|
| A01 | 补齐备份字段、版本迁移与往返测试 | 小至中 | 恢复后关键字段和关联一致 |
| A02 | 修复知识库索引失效 | 小 | 等量替换数据后只返回新资料 |
| A03 | 统一记忆权限和有效性过滤 | 中 | 所有入口通过同一组权限样例 |
| A04 | Android 记忆删除接入审批 | 小至中 | 未确认、已拒绝或过期时无数据变化 |
| A05 | 明确密室联网策略与锁定清理 | 中 | 离线模式无远程请求，锁定后无迟到内容 |
| A06 | 修复图片截断和 SSE 超限 | 中 | 附件完整，发送状态与入库结果一致 |
| A07 | 修正局域网同步协议与访问控制 | 中至大 | 设备配对、双向同步、去重和权限往返通过 |

### 12.2 第二阶段 · 统一 Agent 执行架构

| 编号 | 任务 | 规模 |
|---|---|---|
| B01 | 引入统一 RunContext | 中 |
| B02 | 合并普通与语义模式的公共管线 | 中至大 |
| B03 | 在 Prompt 组装前解析 Slash 命令 | 小至中 |
| B04 | 统一工具注册、权限和执行器 | 中 |
| B05 | 增加主子代理统一预算 | 中 |
| B06 | 统一取消和超时传导 | 中 |
| B07 | 补齐调用统计、事件协议与审计 | 中 |

### 12.3 第三阶段 · 性能与可维护性

| 编号 | 任务 | 规模 |
|---|---|---|
| C01 | 知识库增量索引与后台重建 | 中至大 |
| C02 | PC 消息分页与窗口化渲染 | 中 |
| C03 | 附件独立存储与迁移 | 中至大 |
| C04 | Bootstrap 增量更新 | 中 |
| C05 | 拆分 PC app.js | 中 |
| C06 | 拆分 QiYiRepository | 大 |
| C07 | 按功能拆分 ChatScreen 和 ViewModel | 大 |
| C08 | 将双端契约样例扩展为常规回归测试 | 中 |

### 12.4 第四阶段 · AI 能力提升

在权限、数据一致性和运行机制稳定后，再持续推进长期记忆质量评测与纠错、任务记忆、多代理协作、可插拔 Embedding、上下文动态预算、模型路由、成本控制、执行轨迹评估及长期陪伴人格一致性。按真实语料和设备指标决定投入顺序。

**结论**　保留原生技术栈和现有的推理、记忆与知识检索能力。第一批改动宜从备份往返、检索缓存和记忆权限开始。这些问题已有稳定的复现条件，可以通过小范围改动直接验证。其后再逐步统一执行管线与双端契约，降低功能演进的回归成本。

---

## 附录 · 本次自动化测试范围

以下命令列出本次使用的测试文件与任务。PC 在项目根目录执行，Android 在 `android/` 目录执行。命令未包含本次运行环境的凭据隔离和输出截取步骤。

### PC 第一批

```powershell
node --test --test-reporter=spec tests/agent-loop.test.mjs `
  tests/autonomy.test.mjs `
  tests/companion-adversarial.test.mjs `
  tests/group-chat.test.mjs `
  tests/instruction-inspector.test.mjs `
  tests/intent-critic.test.mjs `
  tests/knowledge.test.mjs `
  tests/memory-logic.test.mjs `
  tests/memory.test.mjs `
  tests/model-settings.test.mjs `
  tests/music-tools.test.mjs `
  tests/persona-model.test.mjs `
  tests/resumable-runs.test.mjs `
  tests/scheduler.test.mjs `
  tests/semantic-intent.test.mjs `
  tests/semantic-output.test.mjs `
  tests/service.test.mjs `
  tests/workspace-features.test.mjs
```

### PC 第二批

```powershell
node --test --test-reporter=spec tests/autonomy-http.test.mjs `
  tests/guides.test.mjs `
  tests/mail.test.mjs `
  tests/media-http.test.mjs `
  tests/media.test.mjs `
  tests/pet-clips.test.mjs `
  tests/pet-motion.test.mjs `
  tests/semantic-acceptance-checks.test.mjs `
  tests/social-comment.test.mjs `
  tests/streaming.test.mjs `
  tests/usage.test.mjs
```

### Android 双渠道

```powershell
.\gradlew.bat --offline --console=plain :app:testStandardDebugUnitTest --rerun :app:testCompanionVaultDebugUnitTest --rerun
```
