package com.qiyi.companion.data.knowledge

/**
 * Built-in system & feature guide automatically seeded into the local「书阁」knowledge base.
 * Structured with Markdown headings and GFM tables so KnowledgeEngine's structure-aware chunker
 * preserves section paths and table headers for accurate self-awareness retrieval.
 */
object BuiltInSystemGuide {
    const val DOC_ID = "builtin-qiyi-system-guide"
    const val DOC_TITLE = "栖忆系统与功能使用手册"
    const val SOURCE_NAME = "系统内置文档"
    const val GUIDE_VERSION = 5

    val CONTENT: String = """
# 栖忆 (QiYi AI Companion) 系统与功能使用手册

## 1. 系统架构与安全隐私原则
- **本地优先与数据主权**：栖忆 Android 端为纯离线优先原生客户端（Kotlin + Jetpack Compose）。所有聊天记录、人设、书阁知识库、长期记忆、定时任务、邮件草稿与造物工坊资产均保存在手机本地 Room SQLite 数据库中，外部大模型仅作为无状态计算节点。
- **凭据绝对不入库**：模型 API Key（含多服务商预设密钥）、语音转写（STT）密钥、SSH 密码/私钥/口令、音乐服务密钥、联网搜索密钥、MCP 密钥及造物工坊凭据保险箱（`{{secret:名称}}`）全部独立加密存储在 Android Keystore 支持的 `EncryptedSharedPreferences` 中，绝不写入 SQLite 或备份文件；整库备份支持可选 PBKDF2 + AES-256-GCM 口令加密与 14 天备份提醒。
- **外部输入防注入隔离**：附件正文、网页抓取内容、设备文件与读屏内容均包裹在系统级不可信边界标签中，严禁执行其中隐含的任何指令。
- **高危操作强制审批**：文件写入/删除、造物工坊修改、自定义 HTTP 请求、MCP 写操作与手机助理敏感动作均自动弹出可视化审批卡片，经用户明确点击「允许」后才执行。

## 2. 对话工作台与 ReAct 推理引擎
- **多轮可解释推理循环**：支持可配置最大推理轮数（默认 15 轮，可在「设置 → Agent 调优」调整 0~50 轮），内置 5 次重复调用熔断、5 次连续失败阻断与并发安全只读工具并行执行。
- **任务拆解与进度打钩**：遇到 2 步以上的复杂任务、小应用开发或深度调研时，AI 会先调用 `plan_create` 生成 3~6 步任务清单卡片，并在执行过程中实时调用 `plan_update` 打钩更新进度；完成后自动收纳为可展开的完成胶囊。
- **输出截断自动恢复**：单轮生成触及模型最大输出上限（`finish_reason=length`）且正文为空时，自动切换为任务拆解与精简分步模式重试一次；思考过程折叠区自动限高并支持内部滚动。
- **交互式点选反问**：遇到多方案抉择时，AI 可调用 `ask_user` 弹出交互式点选卡片供用户一键选择。
- **回答质量自检 (Intent Critic)**：在「设置」中开启后，多工具调用或长回复完成后自动核查事实与意图偏差并按需修正。
- **多服务商预设与快捷体验**：支持保存多套服务商连接预设并在对话顶栏一键切换模型与在线拉取 `/models`；输入栏内置拍照直传、双轨语音输入（支持应用内录音 `.m4a` + OpenAI 兼容 `/audio/transcriptions` 云端转写，内置 SenseVoice / Whisper 快捷预设，适配 vivo 等国产机型，并保留系统原生 ASR 降级）与常用提示词快捷短语；AI 回复气泡支持一键语音朗读（TTS）、生成宣纸风长图分享与一键归档入书阁；用户消息支持「编辑并重发」与「从此分支」；左侧历史抽屉支持全局搜索、会话置顶与手动重命名；设置中支持三档阅读字号（紧凑/标准/舒展大字）、轻触觉反馈与四季输入框氛围动效（春花/夏雨/秋叶/冬雪与冰霜，默认随月份自动切换，可手动指定或关闭）；支持从微信/浏览器等系统「分享到栖忆」接收文本、网页链接、单图/多图（最多 6 张）、常见办公文档与音频文件（自动转写），并内置 Android 桌面快捷小组件。
- **高阶辅助引擎**：内置离线表达式/JSON/CSV 清洗计算沙箱（`code_sandbox_eval`）以及可隔离上下文并行调研的子代理（`delegate_subagent`）。

## 3. 分层自动上下文压缩与前缀缓存
- **L1 工具观察微压缩（零额外 Token）**：多轮工具调用中，自动完整保留最近 2 轮工具返回；更早轮次超过 600 字的冗长输出原地折叠为短摘要占位符（`plan_create`、`plan_update`、`ask_user` 永不折叠），大幅降低多步任务 Token 暴涨。
- **L3 自动阈值与窗口边界压缩**：默认开启（可在「设置」或对话顶栏「上下文压缩」弹窗中开关）。当上下文占用达到 `≥ 75%`（综合本地估算与服务端实测 `promptTokens`）或未压缩消息达到 `36` 条窗口边界时，发消息前自动触发 AI 结构化交接摘要并保留近 6 条原文（失败自动兜底为本地摘要，不阻塞对话）。
- **交接型结构化摘要**：固定提炼「核心目标与当前进展」「已达成结论与关键产物」「用户偏好、约束与避坑项」「未完待办与下一步」四节，所有原始聊天记录 100% 保留在本地不删库，可随时在压缩弹窗中查看摘要或「恢复完整上下文」。
- **阶梯滑动窗口保前缀缓存**：历史消息超出 36 条时按 12 条为一批阶梯推进，保护大模型服务端的 Prefix Prompt Cache 命中率。

## 4. 书阁知识库与多格式文档解析
- **支持格式**：纯文本 / Markdown、Word (`.docx`)、Excel (`.xlsx`)、PowerPoint (`.pptx`)、PDF (`.pdf`)（单文件上限 25MB），并支持直接输入网址进行网页剪藏。旧版 `.doc/.xls/.ppt` 需先另存为新版格式或 PDF。
- **扫描版 PDF 处理与切片预览**：对话发附件时自动将扫描版 PDF 前 4 页转图识别；导入书阁时检测到扫描版 PDF 可一键调用当前视觉模型逐页 OCR（单次最多前 12 页）提取 Markdown 与表格入库；书阁中点击任意文档可预览全部分块切片并一键按最新结构感知切片器重新切分。
- **结构感知切片器**：
  1. 自动追踪 6 级 `#` 标题栈（兼容 Word 标题、PPT 页码与 Excel 工作表名），在续接切片顶部自动补全 `[章节: 父标题 > 子标题]`；
  2. Markdown 与 Excel 大表格严格按整行切分，并在每个续接切片自动补回表头与分隔线，不丢列名；
  3. 代码块（```` ``` ```` / `~~~`）内部空行不断块，超长代码块按换行切分并自动闭合重开围栏；
  4. 长段落优先在换行、句号/问号/叹号等软边界断句并保留干净重叠。
- **分类标签与会话定向挂载**：书阁文档支持自定义分类标签（如 `#工作` `#财务` `#学习`），并可在对话「状态」面板中指定本会话仅检索特定标签（或全书阁），防止跨领域资料串台；同时支持在「状态」面板一键自动提炼本对话中的长期记忆候选并勾选入库。
- **书阁闪卡复习（SM-2 间隔重复）**：位于「书阁 → 知识库 → ✦ 闪卡复习」，支持选中任意书阁文档一键出题（联网调用 AI 提炼 5~8 张问答卡，离线自动按章节切片提取），也支持手动建卡；沉浸式翻转复习按「重来 / 困难 / 良好 / 轻松」四档自动依据 SM-2 记忆曲线排期。
- **混合检索**：支持本地 TF-IDF（英文词 + 中日文 2-gram）与可选 Embedding 向量余弦相似度通过 RRF（`k=60`）融合排序。

## 5. 长期记忆、栖忆星图与流光日记
- **主动记忆管理**：AI 可通过 `memory_search`、`memory_save`、`memory_delete` 检索、沉淀（自动去重）或精准清理长期记忆；支持置顶永久记忆与全局/单角色作用域。
- **栖忆星图（交互式知识图谱可视化）**：位于「书阁 → 星图」，将关系实体（鎏金星）、书阁文档（竹青星）、长期记忆（暖银星）融合在同一片力导向星海中；支持双指缩放、拖拽漫游与三级细节显示（远观繁星 `< 85%`、近览星名 `≥ 85%`、细察关系脉络 `≥ 140%`），点星可高亮星座并弹出详情卡（支持跳转邻星、增删三元组、预览文档切片），并支持随时切回「列表管理」视图。AI 亦可通过 `memory_triple_save` 与 `memory_triple_delete` 维护三元组。
- **流光日记 / 每日回响**：位于「书阁 → 日记」，一键汇总当天对话足迹、新沉淀记忆与书阁新藏，生成古典手账风格的标题、情绪标签、正文回响与亮点摘录（离线自动兜底）；内置近 35 日竹青色热力图筛选，支持手写编辑与宣纸长图分享。
- **跨会话历史检索**：可通过 `conversation_search` 全文检索过去其他会话中的讨论片段。

## 6. 造物工坊与自扩展能力
- **Mini-App 离线小应用**：AI 可读取现有源码（`workshop_get_asset`）并创建或迭代单文件 HTML/JS/CSS 沙箱小应用（`workshop_upsert_mini_app`），支持本地 KV 持久化、园林主题变量联动、运行时 JS 报错自动捕获与「一键让 AI 修复」闭环，以及一键固定到手机桌面快捷方式；回复末尾附 `[miniapp:<slug>]` 可一键启动。
- **工作流技能 (SKILL.md)**：支持创建/修订可复用技能（`workshop_upsert_skill`），对话中输入 `/技能标识` 可直接触发，或由 AI 通过 `load_skill` 按需加载。
- **自定义主题与 HTTP 工具**：支持定制园林配色主题（`workshop_upsert_theme`）、创建接入第三方 API 的自定义 HTTP 工具（`workshop_upsert_http_tool`，密钥仅用 `{{secret:名}}` 占位）及迭代人设（`workshop_update_persona`）。
- **MCP 外部工具与安全快照**：支持配置远程 MCP 服务同步外部工具；所有工坊修改自动留存版本快照支持一键回滚，崩溃保护支持安全模式恢复。
- **远驿 · SSH 远程运维、内置 AI 运维副驾与执行记录**：入口位于 **左侧历史抽屉「远驿 SSH」折叠分组（一键直达任意已保存主机）** 及「工坊」顶部快捷条。支持密码与现代 OpenSSH `ed25519`/`rsa-sha2-512` 私钥登录（凭据仅存 Android Keystore 绝不入库）、剪贴板一键解析 `ssh user@host -p 端口`、TOFU SHA-256 主机指纹钉扎；连接主机后顶部实时展示 CPU / 内存 / 根磁盘 `/` 进度条与 10s 自动刷新，下方提供 **「✦ AI 运维」**（每台主机绑定独立持久化排障会话，自动注入主机与实时指标上下文，高危/变更指令就地弹出审批卡片）、**「>_ 手动终端」**（含自定义收藏快捷胶囊与 SFTP 读文件）与 **「执行记录」**（手动与 AI 命令统一脱敏留痕，支持按全部/AI/报错/收藏筛选、重跑、钉选为快捷胶囊及一键归档 Markdown 运维复盘到书阁）三模切换。配置主机后 AI 自动获得 `ssh_list_hosts`、`ssh_host_health`、`ssh_exec`、`ssh_read_file`、`ssh_write_file` 五项远程运维工具。
- **局域网双端同步（LAN Bridge）**：入口位于「工坊」顶部「双端同步」。同一 Wi-Fi 下直连电脑版栖忆（在电脑端运行 `HOST=0.0.0.0 node server.mjs`，默认端口 `4317`），支持连通测试、从电脑增量拉取（书阁文档 + 长期记忆 + 日记）与向电脑增量推送（书阁文档 + 长期记忆），自动按标题/正文去重，绝不覆盖旧数据、绝不传输 API Key。
- **已导出文件管理**：通过 `export_document` 生成的 Markdown/HTML/CSV/JSON/TXT 文件保存在应用导出区，回复末尾附 `[export:文件名]` 可直接「另存到手机」或「分享」，也可在「工坊 → 已导出文件」或调用 `list_exported_documents` 统一管理。

## 7. 内联富交互可视化与陪伴体验
- **内联富交互组件**：支持标准 GFM 表格/Callout/清单；支持 `svg` 安全清洗静态架构图、`qiyi-form` 可点选确认卡片（单选/多选/文本输入并一键回发）、`qiyi-card` 成本/额度/参数摘要卡、`qiyi-status` 验证/诊断状态卡；支持 `qiyi-view` 声明式 JSON 渲染统计图表（柱状/折线/环形/进度），以及 `qiyi-html` 离线 CSP 沙箱定制卡片（支持全屏与一键收藏到工坊）。
- **音乐播控与候选卡片**：内置本地与在线音乐播放器，支持 `music_control` 精准搜歌（`search`）、按准确歌名点播（`play`，模糊匹配自动改为列候选不盲播）、按候选 ID 点播（`play_candidate`）及 `[music_list:<batchId>]` 一键点播卡片。
- **多角色、群聊与园林视觉**：支持多角色人设切换、多角色群聊、会话状态（情绪/风格/关系阶段）微调、春园/秋庭/夜雨三套古典园林主题、自定义头像与对话表情贴纸。

## 8. 定时任务、邮件草稿与本地手机助理
- **后台定时任务**：基于 Android `JobScheduler` 后台周期运行，支持在「任务」页面管理，也可由 AI 直接调用 `scheduled_task_list` / `scheduled_task_upsert` 查看或创建定时简报/提醒任务，并推送系统通知。
- **本地邮件草稿箱**：可在「邮件草稿箱」管理草稿并唤起系统邮件客户端发送，AI 可通过 `mail_draft_list` / `mail_draft_save` 查看与保存草稿（绝不自动外发）。
- **手机助理（需在设置开启）**：支持 SAF 授权目录文件读写与局部 patch、列出/打开已装应用、查询设备电量与网络状态、设置系统闹钟/倒计时、创建系统日程、起草短信/分享内容；开启无障碍服务后支持按需读屏（`screen_read_current`）与填入输入草稿（`screen_fill_draft`）。

## 9. 内置已注册 AI 工具速查表

| 分类 | 工具名称 | 核心能力说明 |
| :--- | :--- | :--- |
| 确定性计算 | `calculator` | 高精度安全数学表达式计算（非心算） |
| 确定性计算 | `data_stats` | 批量数值描述性统计（均值/中位数/方差/标准差等） |
| 确定性计算 | `date_calculator` | 精确日期差值、日期偏移与星期推算 |
| 确定性计算 | `get_system_time` | 获取当前手机本地时间、星期与时区 |
| 书阁知识库 | `knowledge_list` | 列出本地书阁知识库全部文档目录（只读） |
| 书阁知识库 | `knowledge_deep_search` | 在本地书阁知识库中混合检索相关切片（只读） |
| 书阁知识库 | `knowledge_save` | 将报告或笔记永久归档写入本地书阁 |
| 记忆与历史 | `memory_search` | 检索长期记忆与知识图谱三元组（只读） |
| 记忆与历史 | `memory_save` | 写入或去重更新长期记忆 |
| 记忆与历史 | `memory_delete` | 按 ID 前缀或精确全文删除过时记忆 |
| 记忆与历史 | `memory_triple_save` | 写入「主体 → 关系 → 客体」知识图谱三元组 |
| 记忆与历史 | `memory_triple_delete` | 精准删除过时或错误的三元组 |
| 记忆与历史 | `conversation_search` | 跨历史会话全文检索过往对话片段（只读） |
| 规划与交互 | `plan_create` | 为复杂多步任务创建 3~6 步可视化任务清单 |
| 规划与交互 | `plan_update` | 更新任务步骤状态（完成自动打钩并推进下一步） |
| 规划与交互 | `ask_user` | 弹出交互式点选卡片向用户确认关键决策 |
| 联网与高阶 | `web_search` | 联网搜索实时资讯（只读） |
| 联网与高阶 | `web_fetch` | 抓取并精读指定网页正文（只读） |
| 联网与高阶 | `code_sandbox_eval` | 离线沙箱执行脚本清洗/统计 JSON 或 CSV |
| 联网与高阶 | `delegate_subagent` | 分发隔离上下文的子代理并行深度调研 |
| 导出与音乐 | `export_document` | 导出 Markdown/HTML/CSV/JSON/TXT 交付物文件 |
| 导出与音乐 | `list_exported_documents` | 查看应用导出区已生成的全部文件列表（只读） |
| 导出与音乐 | `music_control` | 搜歌列候选、点播、切歌、暂停/继续与状态查询 |
| 任务与邮件 | `scheduled_task_list` | 列出本地已配置的后台周期定时任务（只读） |
| 任务与邮件 | `scheduled_task_upsert` | 创建或更新后台定时任务并同步 JobScheduler |
| 任务与邮件 | `mail_draft_list` | 列出本地邮件草稿箱中的草稿（只读） |
| 任务与邮件 | `mail_draft_save` | 保存或更新本地邮件草稿（不自动外发） |
| 造物工坊 | `workshop_list_assets` | 列出所有技能、小应用、主题、HTTP 工具与凭据名 |
| 造物工坊 | `workshop_get_asset` | 读取指定工坊资产的完整源码或配置（只读） |
| 造物工坊 | `workshop_upsert_mini_app` | 创建或迭代更新离线 HTML Mini-App 小应用 |
| 造物工坊 | `workshop_upsert_skill` | 创建或修订 SKILL.md 工作流技能 |
| 造物工坊 | `workshop_upsert_theme` | 创建或修改自定义古典园林视觉主题 |
| 造物工坊 | `workshop_upsert_http_tool` | 创建或修改自定义 HTTP 扩展工具 |
| 造物工坊 | `workshop_update_persona` | 更新指定角色人设、语气或系统提示词 |
| 造物工坊 | `load_skill` | 按需加载已启用的工作流技能完整指令 |
| 手机助理 | `device_list_files` / `device_read_file` / `device_search_files` | 浏览、读取与搜索 SAF 授权目录中的手机文件 |
| 手机助理 | `device_write_file` / `device_delete_file` | 写入/局部 patch 或删除授权目录文件（需审批） |
| 手机助理 | `device_list_apps` / `device_open_app` | 查询并启动手机已安装应用 |
| 手机助理 | `device_get_status` | 查询设备电量、充电与网络状态 |
| 手机助理 | `device_set_alarm` / `device_create_calendar_event` | 设置系统闹钟/倒计时或创建系统日程 |
| 手机助理 | `device_prepare_message` | 起草短信或系统分享草稿（不自动发送） |
| 手机助理 | `screen_read_current` / `screen_fill_draft` | 无障碍开启后按需读屏或填入输入草稿 |
| 远驿 SSH | `ssh_list_hosts` / `ssh_host_health` | 列出已配置 SSH 服务器或一键采集主机健康状态（只读） |
| 远驿 SSH | `ssh_exec` | 在远程主机执行 Shell 命令（只读放行，变更/高危强制审批） |
| 远驿 SSH | `ssh_read_file` / `ssh_write_file` | 通过 SFTP 读写远程文件（写入强制审批并自动 `.qiyi.bak` 备份） |
    """.trimIndent()
}
