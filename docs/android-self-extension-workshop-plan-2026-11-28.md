# 栖忆 (QiYi AI Companion) · 「造物工坊」用户自修改与自扩展 V1 技术设计方案

> 日期：2026-11-28  
> 分支：`feat/phone-agent`  
> 目标平台：Android 端优先落地，资产包与数据格式（JSON / Markdown / HTML）保持桌面 Web 端前向兼容。

---

## 一、 设计目标与核心架构

Android 原生客户端已编译为 APK，无法安全地热替换 Kotlin/Compose 二进制代码。要让用户能够**用栖忆自身来修改和扩展它自己**（Malleable AI Companion），采用 **“不可变原生安全内核 + 运行时四大可控扩展面 + 防玩坏三道防线”**：

1. **对话自改元工具（Meta-Tools）**：用户在对话中即可指挥 AI 起草、修订、预览和迭代 Skill、人设、自定义主题、声明式 HTTP 工具与 Mini-App。
2. **声明式 HTTP / Webhook 工具 + 独立凭据库**：零代码接入飞书、钉钉、Notion、HomeAssistant 或私有接口；凭据集中存于 Android Keystore，并强制绑定 Host 白名单。
3. **园林风内置 Mini-App 沙箱宿主**：支持 AI 或用户编写单页 HTML/CSS/JS 小应用（记账本、习惯打卡、番茄钟、面板等），使用纯 Android SDK `WebView` + 虚拟域名拦截沙箱运行，自动继承当前园林主题 CSS 变量并经 `window.QiYi` Bridge 持久化本地 KV 或受控调用 AI/书阁/工具。
4. **完整视觉 Token 自定义主题**：支持自定义调色盘、亮暗基调、气泡圆角、字体风格、聊天背景图与透明度，并自动同步给所有 Mini-App。

---

## 二、 信息架构与入口设计

### 1. 顶部液态导航（维持 5 Tab 结构）
- 导航枚举升级为：`对话 | 人设 | 书阁 | 工坊 | 设置`（原第 3 页「任务」合入「工坊」第 4 子分区）。
- **「工坊」内部分区**（复用 `LiquidGlassSegmentedControl`）：
  1. **造物（Mini-App）**：Mini-App 卡片、一键全屏运行、源码查看/编辑、版本快照回滚。
  2. **工具（HTTP / MCP）**：声明式 HTTP 工具列表 + 远程 MCP 服务端；顶部工具条直达 **「凭据库」**、**`.qiyi-pack.zip` 导入导出** 与 **SAF 目录扫描**。
  3. **技能与主题**：`SKILL.md` 技能包管理 + 完整视觉 Token 主题创建/编辑/应用/回滚。
  4. **任务**：完整保留原有 `TasksScreen` 本地定时任务管理。

### 2. 对话气泡双向联动
- AI 通过元工具创建或更新 Mini-App 时，系统提示其在正文附上 `[miniapp:<slug>]`（UI 自动解析并渲染「打开小应用：…」园林胶囊按钮）；用户无需切换 Tab，在聊天气泡内即可一触打开与迭代调试。

---

## 三、 数据存储与迁移（Room `v11 → v12`）

`QiYiDatabase` 升级至 `version = 12`（`MIGRATION_11_12`），新增 6 张表（零第三方依赖，遵循 **凭据零入库** 红线）：

| 表名 | 核心字段 | 说明 |
| :--- | :--- | :--- |
| `secret_metadata` | `name`(PK), `description`, `allowedHostsJson`, `createdAt`, `updatedAt` | 仅存凭据名称与允许访问域名列表；**明文密钥绝不入库** |
| `custom_http_tools` | `id`, `slug`(Unique), `name`, `description`, `method`, `urlTemplate`, `headersJson`, `bodyTemplate`, `parametersSchemaJson`, `responseExtractMode`, `responseExtractExpr`, `riskMode`, `enabled`, `createdAt`, `updatedAt` | 声明式 HTTP 工具模板；模板中以 `{{secret:name}}` 引用凭据 |
| `mini_apps` | `id`, `slug`(Unique), `name`, `description`, `icon`, `htmlContent`, `permissionsJson`, `enabled`, `createdAt`, `updatedAt` | 单页 HTML/CSS/JS 微应用源码与能力声明 |
| `mini_app_kv` | `id`(`"$appSlug:$entryKey"`), `appSlug`(Index), `entryKey`, `entryValue`, `updatedAt` | 各 Mini-App 命名空间隔离的持久化键值存储 |
| `custom_themes` | `id`, `slug`(Unique), `name`, `isDark`, `tokensJson`, `bubbleCornerDp`, `fontStyle`, `chatBackgroundPath`, `chatBackgroundAlpha`, `createdAt`, `updatedAt` | 完整视觉 Token 与聊天气泡/背景配置 |
| `extension_revisions` | `id`, `assetKey`(`"$assetType:$assetId"`), `assetType`, `assetId`, `assetSlug`, `summary`, `snapshotJson`, `createdAt` | Skill / 主题 / HTTP 工具 / Mini-App / 人设版本快照（每项保留最近 20 版） |

---

## 四、 安全与「防玩坏」架构

### 1. 独立 Keystore 凭据库 + Host 白名单
- 所有凭据明文存放在 `SecurePreferences` 的 Android Keystore `EncryptedSharedPreferences` 中（Key 前缀 `vault_secret_`）。
- 每个命名凭据必须配置 `allowedHosts`（精确域名或 `*.suffix` 通配符）。
- 发送请求时由 `SecretVaultManager` 执行强制校验：
  - 公网域名**强制要求 `https://`**；仅内网/回环主机（`localhost`、`127.*`、`10.*`、`192.168.*`、`172.16-31.*`、`*.local`）允许 `http://`。
  - 目标主机不在 `allowedHosts` 中时直接阻断请求并抛出安全错误，杜绝 Prompt 注入或误配工具将 Token 外发到未授权域名。
- 凭据值永不写入 Room、`agent_audit_logs`、AI 上下文、`BackupCodec` 备份及 `.qiyi-pack.zip`。

### 2. 分级审批（`ApprovalBroker` 扩展）
- `ApprovalTicket` 新增 `allowSessionTrust` 与 `sessionTrustScope`；`ApprovalOutcome` 新增 `APPROVED_SESSION`。
- **HTTP 工具增改 / 凭据绑定 / 写方法或严格模式调用**：`allowSessionTrust = false`，**每次必须弹出 Diff 审批卡片强确认**。
- **Skill / 自定义主题 / Mini-App / 人设迭代**：首次变更必审，审批卡片提供「允许并在本会话自动应用此类迭代」开关，仅对当前会话同作用域放行。

### 3. 版本快照 + 崩溃安全模式（Safe Mode）
- 任何扩展写入或覆盖前均通过 `ExtensionRevisionManager` 落盘上一版快照，支持一键回滚还原。
- `SecurePreferences` 记录启动计数 `pendingLaunchCrashes`：Application 启动时加 1；UI 稳定存活 4 秒后归零。若连续 $\ge 2$ 次未成功启动即崩溃，自动开启 `safeModeActive = true`：
  - 跳过自定义主题与聊天背景图加载，退回默认园林主题；
  - 暂停向 AI 暴露 `workshop_*` 自修改工具；
  - 在顶部显示安全模式横幅，引导用户一键退出或回滚最近修改。

### 4. Mini-App WebView 硬隔离沙箱
- 不引入额外第三方库，使用 Android 原生 `WebView` + `shouldInterceptRequest`：
  - 虚拟源 `https://miniapp.qiyi.local/<slug>/index.html` 返回注入了 CSP 与主题变量的 HTML；
  - 除虚拟入口外的任何网络请求（`http`/`https`/`file`/`content`）一律拦截返回 **HTTP 403**；
  - 注入严格的 CSP 响应头与 `<meta>`（`connect-src 'none'`），并禁用 `allowFileAccess`、`allowContentAccess`、`domStorageEnabled`、`databaseEnabled`。
- 宿主通信桥 `window.QiYi`：
  - `kv.get(k)` / `kv.set(k, v)` / `kv.delete(k)` / `kv.list()`：严格绑定当前 `miniApp.slug`；
  - `ai.ask(prompt)` / `kb.search(query)`：受控走当前模型或书阁混合检索；
  - `tool.invoke(name, args)`：仅允许调用已启用工具，敏感工具与 HTTP 写入同样经过 `ApprovalBroker` 确认；
  - `ui.toast(msg)` / `ui.copy(text)` / `ui.close()` / `theme.get()`。

---

## 五、 跨端兼容 `.qiyi-pack.zip` 规范

```text
<pack-name>.qiyi-pack.zip
├── manifest.json          # format="qiyi-extension-pack", version=1, name, requiredSecrets[]
├── skills/<slug>.md       # 标准 YAML Frontmatter + Markdown
├── tools/<slug>.json      # 声明式 HTTP 工具 JSON（含 {{secret:xxx}} 占位符）
├── miniapps/<slug>/
│   ├── meta.json          # id/slug/name/description/icon/permissions
│   └── index.html         # 纯自包含单页应用
└── themes/<slug>.json     # 完整视觉 Token 配置（不含本地绝对文件密文）
```

导出/导入均内置 Zip-Bomb 防护（$\le 250$ 条目、$\le 8\text{MB}$），并与现有 `BackupCodec` 全量备份保持完全向后兼容。
