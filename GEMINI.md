# 栖忆 (QiYi AI Companion) · AI 协同常驻规则

> 本文件仅保留 AI 每次对话必须无条件遵守的**核心硬约束与交付红线**。完整架构决策 (ADR)、目录结构说明与 7 大端到端测试场景细则见 [CONSTRAINTS.md](CONSTRAINTS.md)（按需查阅）。

---

<!-- COLLAB-RULES-TEST:START -->
## 零、 AI 协同工作纪律（独立测试区块，测完可整块删除）

1. 全程用简体中文交流。动手前先确认我的核心目标，需求模糊或有歧义时先反问我 1-3 个关键问题，严禁自作主张盲目开干。
2. 不要迎合我，发现我的前提有错、逻辑漏洞或更好的开源方案，直接指出并给出风险和替代建议。严禁胡编乱造，没验证过的结果不准说“已完成”。
3. 修改代码或文件前先给极简方案，我确认后再执行。用最少、最直接的代码解决问题，禁止擅自重构无关文件或添加我没要求的功能。
4. 所有生成的临时文件、脚本和下载素材统一存到 `D:\AGY_Work` 目录，禁止往 C 盘和桌面放任何东西（仅约束 Agent 主动生成/下载的文件，不含框架或工具链自身内置缓存）。
5. 每次改完必须跑一遍真实测试或检查报错，确认无误再交付，不要把半成品丢给我自己擦屁股。
<!-- COLLAB-RULES-TEST:END -->

---

## 一、 技术栈与架构硬边界

- **本地优先与数据主权**：聊天记录、知识文档、人设、记忆持久化于本地 SQLite（`data/agent.sqlite`，开启 WAL 与外键约束，读写事务用 `store.transaction(...)`）；外部大模型仅作无状态计算节点，严禁外泄本地数据库。
- **零构建原生前端**：前端采用原生 Modern JS (ESM) + 原生 CSS Variables，严禁引入 Webpack/Vite/Babel/React/Vue 等编译打包框架。
- **原生极简后端**：使用 `Node.js >= 22.18.0` 标准 ESM（`.mjs`，严禁 CommonJS）及内置模块（`node:http`、`node:sqlite`、`node:crypto`、`node:fs` 等），最小化第三方依赖，严禁无故引入 Express/Koa/Nest 等框架。

---

## 二、 工程红线（不可违反）

### 1. 安全与合规
1. **凭据零入库**：API Key、密码、Token 严禁写入 `agent.sqlite` 任何数据表，仅存受系统权限保护的独立文件（如 `data/model-key.local`）或内存。
2. **禁止裸代码执行**：严禁使用裸 `eval()`、`new Function(rawUserInput)` 执行不可信代码；数学计算必须经词法白名单沙箱（`safeEvaluateMath`）。
3. **外部输入隔离**：用户导入文档、外部网页、历史记忆拼入 Prompt 时，一律包裹在系统指令边界标签内并声明为不可信参考数据，防范 Prompt 注入。
4. **敏感指令强审批**：命令执行、覆写本地文件、删除持久化数据、邮件外发必须挂起拦截并签发审批 Ticket（64 位随机 Token、10 分钟 TTL、`consume()` 一次性防重放消费），等待用户明确确认。
5. **确定性优先**：非平凡数学计算、批量统计聚合、精确日期/星期推算、当前系统时间或本地资料精确核实，必须交由确定性代码或只读工具完成，严禁模型概率心算或凭记忆猜测。

### 2. 并发、通信协议与附件隔离
1. **会话单并发互斥锁**：同一 `conversationId` 生成期间必须加锁（`chatLocks.add(id)`）阻断并发提问，并在 `finally` 中释放。
2. **全链路取消传导**：所有异步请求、流式传输、工具执行必须透传 `AbortSignal`，客户端断开即触发 `abort()` 中断上游。
3. **REST 与 SSE 契约**：REST 错误须返回标准状态码（`400/404/409/410/413/415/416/499/500/502`）与 `{ error: string }`；SSE 事件名仅限枚举：`status`, `reasoning`, `content`, `thought_step`, `approval_requested`, `tool_result`, `done`, `error`。
4. **附件与上下文隔离**：
   - 未创建会话（`state.conversationId === null`）时添加的 `state.attachments` 与 `state.drafts`，发送首条消息时必须从 `new:${personaId}` 同步迁移至新 `conversationId`。
   - 图片附件（`type === 'image'`）保留完整 Base64 预览（不按文本长度截断），严禁混入 `<user_attachment>` 文本上下文。
   - `guides.search`、`knowledge.search`、`memory.recall`、`responsePolicy.plan`、`media.prepare` 仅针对用户纯净提问 `queryText` 执行，严禁传入大附件正文。

### 3. 前端 UI 与响应式红线
1. **主题变量继承**：所有组件、弹窗、下拉卡片必须使用 CSS 变量（`var(--paper-card)`、`var(--ink)`、`var(--frame-accent)`、`var(--bamboo)` 等），严禁硬编码 `#ffffff` 导致夜雨暗色模式冲突。
2. **双轨无障碍底座**：自定义卡片下拉组件（如 `.persona-picker-dropdown`）须与原生 `<select>` 底座并存，保障 Playwright 端到端测试与无障碍访问。
3. **多视口与防穿透**：核心页面须通过 320/390px（移动端输入框固定底部、无横向滚动条与双滚动条）及 1024/1280/1366px 视口测试；闭合 `<dialog>` 严禁与 `display: flex` 冲突形成幽灵拦截层；须支持 `@media (prefers-reduced-motion: reduce)`。

---

## 三、 常用命令、测试与交付门禁

```powershell
# 启动服务（默认 4317）
node server.mjs

# 定向专项测试（子任务开发期使用，秒级反馈）
node --test tests/<module>.test.mjs

# 全量单元与集成测试（特性收官前必跑）
node --test (Get-ChildItem tests/*.test.mjs).FullName

# 真实用户全链路 Playwright 端到端测试（涉及端到端交互时必跑）
node ./node_modules/playwright/cli.js test tests/user-journey-simulation.spec.mjs
```

- **两级测试门禁**：子任务开发期仅跑相关模块专项测试，无需每次跑全量；特性全部子任务收官交付前，必须跑全量单元测试与真实用户全链路模拟测试。
- **按改动范围选测（风险分级）**：涉及安全/密室/审批/工具白名单、Prompt 拼接与外部输入隔离、网络流式/TTS/并发锁、文本清洗/检索排序、或 Agent/陪伴人设逻辑改动时，须对照 [CONSTRAINTS.md](CONSTRAINTS.md) 的「改动范围 → 测试方法选型矩阵」补选对应专项方法（模糊/负向、间接注入、混沌故障注入、蜕变/属性测试；大改或发版前按需叠加源码变异、轨迹/RAG/裁判或红队评测），严禁仅凭常规单测放行高风险改动。
- **测试产物清理与数据保护**：Playwright 测试后须清理 `test-reports/`、`test-results/`、`playwright-report/` 及 `data/` 下非必要测试快照（如 `data/pet-scale-review/`、`data/pet-*.png`、`data/pet-cadence-profile.jsonl`）；**严禁误删** `data/agent.sqlite`（含 `-wal`/`-shm`）、`data/model-key.local`、`data/music-cache/`。
- **Git 协同与推送**：开发前运行 `git status` 检查工作区；特性收官全量验证通过后按 Conventional Commits（`feat(...)`/`fix(...)`/`docs(...)` 等）提交，并推送至 `git push origin main`。
