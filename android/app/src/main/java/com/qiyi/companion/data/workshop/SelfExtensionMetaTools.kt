package com.qiyi.companion.data.workshop

import com.qiyi.companion.data.agent.ApprovalBroker
import com.qiyi.companion.data.agent.ApprovalOutcome
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.agent.SecurityPolicyMode
import com.qiyi.companion.data.agent.ToolRiskLevel
import com.qiyi.companion.data.db.AgentAuditLogEntity
import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Conversational Meta-Tools (`workshop_*`) enabling the user to ask AI to inspect, create,
 * and iteratively refine Skills, Custom Themes, Mini-Apps, Personas, and declarative HTTP Tools.
 *
 * Security model:
 * - `workshop_list_assets`: read-only (`SAFE`), never exposes secret values.
 * - `workshop_upsert_http_tool`: ALWAYS strict every-time Diff approval (`allowSessionTrust = false`).
 * - `workshop_upsert_skill` / `theme` / `mini_app` / `persona`: first-time Diff approval with
 *   optional per-conversation session trust checkbox (`allowSessionTrust = true`) in Standard mode.
 */
class SelfExtensionMetaTools(
    private val db: QiYiDatabase,
    private val prefs: SecurePreferences,
    private val revisionManager: ExtensionRevisionManager,
    private val httpToolEngine: CustomHttpToolEngine,
    private val miniAppManager: MiniAppManager
) {
    // Track trusted (conversationId -> Set<scope>) grants within app session
    private val sessionTrustedScopes = ConcurrentHashMap<String, MutableSet<String>>()

    fun clearSessionTrust(conversationId: String) {
        if (conversationId.isNotBlank()) sessionTrustedScopes.remove(conversationId)
    }

    fun metaToolDefinitions(): JsonArray = buildJsonArray {
        add(buildTool("workshop_list_assets", "查看当前已保存的技能(Skill)、小应用(Mini-App)、自定义 HTTP 工具、视觉主题与凭据名称列表（不返回任何密钥明文）。") {
            put("type", "object")
            put("properties", buildJsonObject {})
        })
        add(buildTool("workshop_get_asset", "按类型与标识（slug / 名称 / ID）读取造物工坊已有资产的完整源码或配置（只读，不含密钥明文）。修改现有小应用、技能、主题、HTTP工具或人设前，务必先调用此工具查看原内容以保留数据结构与逻辑。") {
            put("type", "object")
            put("properties", buildJsonObject {
                put("asset_type", buildJsonObject {
                    put("type", "string")
                    put("enum", buildJsonArray {
                        add(JsonPrimitive("mini_app"))
                        add(JsonPrimitive("skill"))
                        add(JsonPrimitive("theme"))
                        add(JsonPrimitive("http_tool"))
                        add(JsonPrimitive("persona"))
                    })
                    put("description", "资产类型：mini_app / skill / theme / http_tool / persona")
                })
                put("slug_or_name", buildJsonObject {
                    put("type", "string")
                    put("description", "目标资产的 slug、名称或 ID")
                })
            })
            put("required", buildJsonArray { add(JsonPrimitive("asset_type")); add(JsonPrimitive("slug_or_name")) })
        })
        add(buildTool("workshop_upsert_skill", "在造物工坊中创建或修订一条工作流技能(SKILL.md)。修改前会自动备份快照并在需要时弹出预览审批。") {
            put("type", "object")
            put("properties", buildJsonObject {
                put("slug", buildJsonObject { put("type", "string"); put("description", "英文标识 slug，例如 weekly-digest") })
                put("name", buildJsonObject { put("type", "string"); put("description", "技能展示名称") })
                put("description", buildJsonObject { put("type", "string"); put("description", "一句简短描述，何时触发该技能") })
                put("instructions", buildJsonObject { put("type", "string"); put("description", "完整 Markdown 操作指南正文") })
                put("tags", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
                put("summary", buildJsonObject { put("type", "string"); put("description", "本次修改摘要") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("slug")); add(JsonPrimitive("name")); add(JsonPrimitive("instructions")) })
        })
        add(buildTool("workshop_upsert_theme", "创建或修改自定义视觉主题（支持调色盘 16 进制色值、亮暗基调、气泡圆角与字体），可选立即激活。自动同步给 Mini-App CSS 变量。") {
            put("type", "object")
            put("properties", buildJsonObject {
                put("slug", buildJsonObject { put("type", "string"); put("description", "主题英文 slug") })
                put("name", buildJsonObject { put("type", "string"); put("description", "主题中文名称，如 烟雨青瓷") })
                put("is_dark", buildJsonObject { put("type", "boolean"); put("description", "是否为深色护眼主题") })
                put("paper", buildJsonObject { put("type", "string"); put("description", "主背景色 #RRGGBB") })
                put("paper_card", buildJsonObject { put("type", "string"); put("description", "卡片背景色 #RRGGBB") })
                put("ink", buildJsonObject { put("type", "string"); put("description", "标题深墨色 #RRGGBB") })
                put("text", buildJsonObject { put("type", "string"); put("description", "正文文字色 #RRGGBB") })
                put("bamboo", buildJsonObject { put("type", "string"); put("description", "主强调色（竹青/主题色）#RRGGBB") })
                put("cinnabar", buildJsonObject { put("type", "string"); put("description", "朱砂警示/点缀色 #RRGGBB") })
                put("gold", buildJsonObject { put("type", "string"); put("description", "泥金装饰色 #RRGGBB") })
                put("bubble_corner_dp", buildJsonObject { put("type", "integer"); put("description", "消息气泡圆角 (6~28)") })
                put("font_style", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { add(JsonPrimitive("serif")); add(JsonPrimitive("sans")); add(JsonPrimitive("mono")) }) })
                put("chat_background_alpha", buildJsonObject { put("type", "number"); put("description", "背景图遮罩透明度 0~0.75") })
                put("activate", buildJsonObject { put("type", "boolean"); put("description", "是否立即切换启用该主题") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("slug")); add(JsonPrimitive("name")) })
        })
        add(buildTool("workshop_upsert_mini_app", "创建或迭代更新一个园林风 HTML/CSS/JS 单页小应用（Mini-App）。内置严格沙箱与 window.QiYi.kv/ai/kb/tool/ui 接口。完成后可在回复里附上 [miniapp:<slug>] 让用户一键打开。") {
            put("type", "object")
            put("properties", buildJsonObject {
                put("slug", buildJsonObject { put("type", "string"); put("description", "小应用唯一英文 slug，如 habit-tracker") })
                put("name", buildJsonObject { put("type", "string"); put("description", "小应用名称") })
                put("description", buildJsonObject { put("type", "string"); put("description", "一句话功能介绍") })
                put("icon", buildJsonObject { put("type", "string"); put("description", "单个 Emoji 图标") })
                put("html_content", buildJsonObject { put("type", "string"); put("description", "完整单页 HTML/CSS/JS 代码（使用 var(--paper) 等主题变量和 window.QiYi.kv 持久化）") })
                put("permissions", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
                put("summary", buildJsonObject { put("type", "string"); put("description", "本次版本更新说明") })
            })
            put("required", buildJsonArray { add(JsonPrimitive("slug")); add(JsonPrimitive("name")); add(JsonPrimitive("html_content")) })
        })
        add(buildTool("workshop_upsert_http_tool", "创建或更新声明式 HTTP/Webhook 工具（如对接飞书/Notion/HomeAssistant）。严禁在参数里硬编码真实 API Key，密钥必须写 {{secret:凭据名}} 占位符；每次增改必经人工强审批。") {
            put("type", "object")
            put("properties", buildJsonObject {
                put("slug", buildJsonObject { put("type", "string"); put("description", "工具英文标识") })
                put("name", buildJsonObject { put("type", "string"); put("description", "工具中文名") })
                put("description", buildJsonObject { put("type", "string"); put("description", "工具用途与参数说明") })
                put("method", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { add(JsonPrimitive("GET")); add(JsonPrimitive("POST")); add(JsonPrimitive("PUT")); add(JsonPrimitive("PATCH")); add(JsonPrimitive("DELETE")) }) })
                put("url_template", buildJsonObject { put("type", "string"); put("description", "URL 模板，支持 {{arg.xxx}} 与 {{secret:xxx}}") })
                put("headers_json", buildJsonObject { put("type", "string"); put("description", "请求头 JSON 对象字符串，如 {\"Authorization\":\"Bearer {{secret:my_key}}\"}") })
                put("body_template", buildJsonObject { put("type", "string"); put("description", "POST/PUT 请求体模板") })
                put("parameters_schema_json", buildJsonObject { put("type", "string"); put("description", "JSON Schema 对象字符串") })
                put("response_extract_mode", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { add(JsonPrimitive("raw")); add(JsonPrimitive("json_path")); add(JsonPrimitive("regex")) }) })
                put("response_extract_expr", buildJsonObject { put("type", "string") })
                put("risk_mode", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { add(JsonPrimitive("auto")); add(JsonPrimitive("confirm")) }) })
            })
            put("required", buildJsonArray { add(JsonPrimitive("slug")); add(JsonPrimitive("name")); add(JsonPrimitive("url_template")) })
        })
        add(buildTool("workshop_update_persona", "按指令优化现有 AI 角色人设的系统提示词、语气或开场白，修改前自动保存历史快照。") {
            put("type", "object")
            put("properties", buildJsonObject {
                put("persona_id", buildJsonObject { put("type", "string"); put("description", "目标角色 ID（留空则修改默认主角色或同名匹配）") })
                put("name", buildJsonObject { put("type", "string"); put("description", "角色名称") })
                put("system_prompt", buildJsonObject { put("type", "string"); put("description", "更新后的人设系统提示词") })
                put("tone", buildJsonObject { put("type", "string") })
                put("greeting", buildJsonObject { put("type", "string") })
            })
        })
    }

    fun handlesTool(toolName: String): Boolean = toolName.trim().lowercase(Locale.US) in TOOL_NAMES

    suspend fun execute(
        conversationId: String,
        toolName: String,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit = {}
    ): String {
        if (prefs.settings.value.safeModeActive) {
            return "安全模式已开启，已暂停对话自修改元工具。请先在顶部横幅排查或退出安全模式后再试。"
        }
        val cleanName = toolName.trim().lowercase(Locale.US)
        if (cleanName == "workshop_list_assets") {
            return listAssetsSummary()
        }
        if (cleanName == "workshop_get_asset") {
            return getAssetDetail(args)
        }

        return when (cleanName) {
            "workshop_upsert_skill" -> upsertSkillWithApproval(conversationId, args, approvalBroker, onWaitingApproval)
            "workshop_upsert_theme" -> upsertThemeWithApproval(conversationId, args, approvalBroker, onWaitingApproval)
            "workshop_upsert_mini_app" -> upsertMiniAppWithApproval(conversationId, args, approvalBroker, onWaitingApproval)
            "workshop_upsert_http_tool" -> upsertHttpToolWithApproval(conversationId, args, approvalBroker, onWaitingApproval)
            "workshop_update_persona" -> updatePersonaWithApproval(conversationId, args, approvalBroker, onWaitingApproval)
            else -> "未知工坊元工具：$toolName"
        }
    }

    private suspend fun listAssetsSummary(): String {
        val skills = db.agentSkillDao().listAll()
        val apps = db.miniAppDao().listAll()
        val httpTools = db.customHttpToolDao().listAll()
        val themes = db.customThemeDao().listAll()
        val secrets = db.secretMetadataDao().listAll()
        val personas = db.personaDao().listAll()
        return buildString {
            append("## 造物工坊当前资产清单\n")
            append("- 技能 (Skills, ${skills.size}): ")
            append(skills.joinToString { "${it.slug}(${it.name}${if (it.enabled) "" else ",停用"})" }.ifEmpty { "无" })
            append('\n')
            append("- 小应用 (Mini-Apps, ${apps.size}): ")
            append(apps.joinToString { "${it.slug}(${it.icon}${it.name})" }.ifEmpty { "无" })
            append('\n')
            append("- 自定义 HTTP 工具 (${httpTools.size}): ")
            append(httpTools.joinToString { "http__${it.slug}[${it.method}]" }.ifEmpty { "无" })
            append('\n')
            append("- 自定义视觉主题 (${themes.size}): ")
            append(themes.joinToString { "${it.slug}(${it.name}${if (it.id == prefs.settings.value.activeCustomThemeId) ",使用中" else ""})" }.ifEmpty { "无" })
            append('\n')
            append("- 凭据库占位名称 (${secrets.size}, 仅展示允许域名不含明文): ")
            append(secrets.joinToString {
                val hosts = SkillMarkdownCodec.decodeStringList(it.allowedHostsJson).joinToString("/")
                "{{secret:${it.name}}}[$hosts]"
            }.ifEmpty { "无" })
            append('\n')
            append("- 角色人设 (${personas.size}): ")
            append(personas.joinToString { "${it.id}:${it.name}" })
        }
    }

    private suspend fun getAssetDetail(args: JsonObject): String {
        val type = args["asset_type"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.US).orEmpty()
        val key = args["slug_or_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(type.isNotEmpty() && key.isNotEmpty()) { "请提供 asset_type 与 slug_or_name。" }
        return when (type) {
            "mini_app" -> {
                val all = db.miniAppDao().listAll()
                val app = all.firstOrNull {
                    it.slug.equals(key, true) || it.name.equals(key, true) || it.id == key
                } ?: all.firstOrNull {
                    it.name.contains(key, true) || it.slug.contains(key, true)
                } ?: return "未找到小应用「$key」。当前已有：${all.joinToString { "${it.slug}(${it.name})" }.ifEmpty { "无" }}"
                val meta = "小应用：${app.icon} ${app.name}\nslug: ${app.slug}\n描述：${app.description}\n权限：${app.permissionsJson}\n\n"
                MobileInstructionInspector.wrapUntrustedDeviceData("workshop_mini_app:${app.slug}", meta + app.htmlContent, maxChars = 24_000)
            }
            "skill" -> {
                val all = db.agentSkillDao().listAll()
                val sk = all.firstOrNull {
                    it.slug.equals(key, true) || it.name.equals(key, true) || it.id == key
                } ?: return "未找到技能「$key」。"
                val meta = "技能：${sk.name} (/${sk.slug})\n描述：${sk.description}\n启用：${sk.enabled}\n\n"
                MobileInstructionInspector.wrapUntrustedDeviceData("workshop_skill:${sk.slug}", meta + sk.instructions, maxChars = 20_000)
            }
            "theme" -> {
                val all = db.customThemeDao().listAll()
                val th = all.firstOrNull {
                    it.slug.equals(key, true) || it.name.equals(key, true) || it.id == key
                } ?: return "未找到视觉主题「$key」。"
                "主题：${th.name} (${th.slug})\n深色：${th.isDark} · 圆角：${th.bubbleCornerDp}dp · 字体：${th.fontStyle}\n色板 JSON：${th.tokensJson}"
            }
            "http_tool" -> {
                val all = db.customHttpToolDao().listAll()
                val tool = all.firstOrNull {
                    it.slug.equals(key.removePrefix("http__"), true) || it.name.equals(key, true) || it.id == key
                } ?: return "未找到自定义 HTTP 工具「$key」。"
                "HTTP 工具：http__${tool.slug} (${tool.name})\n方法：${tool.method}\nURL 模板：${tool.urlTemplate}\n请求头：${tool.headersJson}\n请求体：${tool.bodyTemplate}\n参数 Schema：${tool.parametersSchemaJson}"
            }
            "persona" -> {
                val all = db.personaDao().listAll()
                val p = all.firstOrNull { it.id == key || it.name.equals(key, true) }
                    ?: return "未找到角色人设「$key」。"
                "角色：${p.name} (id=${p.id})\n语气：${p.tone}\n开场白：${p.greeting}\n系统提示词：\n${p.systemPrompt}"
            }
            else -> throw IllegalArgumentException("不支持的 asset_type：$type")
        }
    }

    private suspend fun upsertSkillWithApproval(
        conversationId: String,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String {
        val slug = SkillMarkdownCodec.normalizeSlug(args["slug"]?.jsonPrimitive?.contentOrNull.orEmpty(), "custom-skill")
        val name = args["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { slug }
        val desc = args["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "自定义技能：$name" }
        val instructions = args["instructions"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(instructions.isNotEmpty()) { "instructions 不能为空。" }
        val tags = args["tags"]?.let { el ->
            runCatching { el.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() } }.getOrDefault(emptyList())
        } ?: emptyList()

        val existing = db.agentSkillDao().getBySlug(slug)
        val beforeText = existing?.instructions.orEmpty()
        val diff = MobileInstructionInspector.buildUnifiedLineDiff(beforeText, instructions)
        val scope = "skill:$slug"

        val gate = requestGradedApproval(
            conversationId = conversationId,
            toolName = "workshop_upsert_skill",
            title = "${if (existing == null) "新建" else "更新"}技能：$name (/$slug)",
            summary = "将为造物工坊${if (existing == null) "添加" else "修订"}工作流技能（自动保留上一版历史快照）。",
            diffPreview = diff,
            argsSummary = "slug=$slug, name=$name",
            allowSessionTrust = true,
            trustScope = scope,
            approvalBroker = approvalBroker,
            onWaitingApproval = onWaitingApproval
        ) ?: return "用户拒绝创建或修改技能「$name」。"

        val now = System.currentTimeMillis()
        if (existing != null) {
            revisionManager.recordRevision(
                ExtensionRevisionManager.TYPE_SKILL, existing.id, existing.slug,
                args["summary"]?.jsonPrimitive?.contentOrNull?.take(80) ?: "AI 对话修订",
                ExtensionRevisionManager.encodeSkillSnapshot(existing)
            )
        }
        val entity = AgentSkillEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            slug = slug,
            name = name.take(60),
            description = desc.take(240),
            instructions = instructions.take(24_000),
            tagsJson = SkillMarkdownCodec.encodeStringList(tags.take(10)),
            allowedToolsJson = existing?.allowedToolsJson ?: "[]",
            source = "custom",
            enabled = true,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        db.agentSkillDao().upsert(entity)
        recordAudit(conversationId, "workshop_upsert_skill", gate, "slug=$slug", "已写入技能 /$slug")
        return "技能「${entity.name}」（触发指令 `/$slug`）已保存并启用。"
    }

    private suspend fun upsertThemeWithApproval(
        conversationId: String,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String {
        val slug = SkillMarkdownCodec.normalizeSlug(args["slug"]?.jsonPrimitive?.contentOrNull.orEmpty(), "custom-theme")
        val name = args["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { slug }
        val existing = db.customThemeDao().getBySlug(slug)
        val isDark = args["is_dark"]?.jsonPrimitive?.booleanOrNull ?: existing?.isDark ?: false
        val baseTokens = CustomThemeCodec.decodeTokens(existing?.tokensJson.orEmpty(), isDark)

        val updatedTokens = baseTokens.copy(
            paper = args["paper"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.paper) } ?: baseTokens.paper,
            paperDeep = args["paper_deep"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.paperDeep) } ?: baseTokens.paperDeep,
            paperCard = args["paper_card"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.paperCard) } ?: baseTokens.paperCard,
            paperTint = args["paper_tint"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.paperTint) } ?: baseTokens.paperTint,
            ink = args["ink"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.ink) } ?: baseTokens.ink,
            text = args["text"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.text) } ?: baseTokens.text,
            bamboo = args["bamboo"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.bamboo) } ?: baseTokens.bamboo,
            cinnabar = args["cinnabar"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.cinnabar) } ?: baseTokens.cinnabar,
            gold = args["gold"]?.jsonPrimitive?.contentOrNull?.let { CustomThemeCodec.sanitizeHexOrDefault(it, baseTokens.gold) } ?: baseTokens.gold
        )
        val tokensJson = CustomThemeCodec.encodeTokens(updatedTokens)
        val corner = (args["bubble_corner_dp"]?.jsonPrimitive?.intOrNull ?: existing?.bubbleCornerDp ?: 18).coerceIn(6, 28)
        val fontStyle = CustomThemeCodec.normalizeFontStyle(args["font_style"]?.jsonPrimitive?.contentOrNull ?: existing?.fontStyle ?: "serif")
        val alpha = (args["chat_background_alpha"]?.jsonPrimitive?.floatOrNull ?: existing?.chatBackgroundAlpha ?: 0.16f).coerceIn(0f, 0.75f)
        val activate = args["activate"]?.jsonPrimitive?.booleanOrNull ?: true

        val preview = buildString {
            append("基调：").append(if (isDark) "暗色护眼" else "明朗日间")
            append(" | 圆角：").append(corner).append("dp | 字体：").append(fontStyle).append('\n')
            append("底纸=").append(updatedTokens.paper).append(" 卡片=").append(updatedTokens.paperCard)
            append(" 主色=").append(updatedTokens.bamboo).append(" 点缀=").append(updatedTokens.gold)
        }

        val gate = requestGradedApproval(
            conversationId = conversationId,
            toolName = "workshop_upsert_theme",
            title = "${if (existing == null) "新建" else "更新"}视觉主题：$name",
            summary = if (activate) "将保存视觉 Token 主题并立即应用到全局界面与 Mini-App。" else "将保存视觉 Token 主题配置。",
            diffPreview = preview,
            argsSummary = "slug=$slug, activate=$activate",
            allowSessionTrust = true,
            trustScope = "theme:$slug",
            approvalBroker = approvalBroker,
            onWaitingApproval = onWaitingApproval
        ) ?: return "用户取消了自定义主题修改。"

        if (existing != null) {
            revisionManager.recordRevision(
                ExtensionRevisionManager.TYPE_THEME, existing.id, existing.slug,
                "AI 对话调整主题",
                ExtensionRevisionManager.encodeThemeSnapshot(existing)
            )
        }
        val now = System.currentTimeMillis()
        val theme = CustomThemeEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            slug = slug,
            name = name.take(40),
            isDark = isDark,
            tokensJson = tokensJson,
            bubbleCornerDp = corner,
            fontStyle = fontStyle,
            chatBackgroundPath = existing?.chatBackgroundPath.orEmpty(),
            chatBackgroundAlpha = alpha,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        db.customThemeDao().upsert(theme)
        if (activate) {
            prefs.setActiveCustomThemeId(theme.id)
        }
        recordAudit(conversationId, "workshop_upsert_theme", gate, "slug=$slug", if (activate) "已保存并应用主题" else "已保存主题")
        return "视觉主题「${theme.name}」已保存${if (activate) "并立即切换生效" else ""}（可在 工坊 -> 技能与主题 中随时切回或回滚）。"
    }

    private suspend fun upsertMiniAppWithApproval(
        conversationId: String,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String {
        val slug = SkillMarkdownCodec.normalizeSlug(args["slug"]?.jsonPrimitive?.contentOrNull.orEmpty(), "mini-app")
        val name = args["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { slug }
        val desc = args["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "栖忆园林微应用：$name" }
        val icon = args["icon"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "🪴" }
        val html = args["html_content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        require(html.isNotEmpty()) { "html_content 不能为空。" }
        val perms = args["permissions"]?.let { el ->
            runCatching { el.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() } }.getOrDefault(listOf("kv"))
        } ?: listOf("kv", "ai", "kb")

        val existing = db.miniAppDao().getBySlug(slug)
        val diff = MobileInstructionInspector.buildUnifiedLineDiff(existing?.htmlContent.orEmpty(), html, maxLines = 42)
        val gate = requestGradedApproval(
            conversationId = conversationId,
            toolName = "workshop_upsert_mini_app",
            title = "${if (existing == null) "造物新建" else "迭代更新"}小应用：$icon $name",
            summary = "将在严隔离 WebView 沙箱中创建/更新单页小应用（默认禁止外网直连，修改前自动保存历史快照）。",
            diffPreview = diff,
            argsSummary = "slug=$slug, bytes=${html.length}",
            allowSessionTrust = true,
            trustScope = "mini_app:$slug",
            approvalBroker = approvalBroker,
            onWaitingApproval = onWaitingApproval
        ) ?: return "用户拒绝保存小应用「$name」。"

        val saved = miniAppManager.saveMiniApp(
            existingId = existing?.id,
            slugInput = slug,
            name = name,
            description = desc,
            icon = icon,
            htmlContent = html,
            permissions = perms,
            enabled = true,
            revisionSummary = args["summary"]?.jsonPrimitive?.contentOrNull?.take(80) ?: "AI 对话造物"
        )
        recordAudit(conversationId, "workshop_upsert_mini_app", gate, "slug=${saved.slug}", "已保存小应用 ${saved.name}")
        return "小应用「${saved.icon} ${saved.name}」已保存成功！请在最终回复正文末尾单独另起一行附上 `[miniapp:${saved.slug}]`，以便用户直接在聊天气泡内点击打开体验。"
    }

    private suspend fun upsertHttpToolWithApproval(
        conversationId: String,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String {
        val slug = args["slug"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val name = args["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val urlTpl = args["url_template"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val headersJson = args["headers_json"]?.jsonPrimitive?.contentOrNull ?: "{}"
        val bodyTpl = args["body_template"]?.jsonPrimitive?.contentOrNull ?: ""
        val method = (args["method"]?.jsonPrimitive?.contentOrNull ?: "GET").uppercase(Locale.US)
        val combined = "$urlTpl\n$headersJson\n$bodyTpl"
        if (Regex("""sk-[A-Za-z0-9_-]{12,}""").containsMatchIn(combined) ||
            Regex("""ghp_[A-Za-z0-9]{20,}""").containsMatchIn(combined)
        ) {
            return "安全拦截：检测到你试图在 HTTP 工具模板中硬编码明文 API Key！请改用 `{{secret:凭据名}}` 占位符，并请用户前往 工坊 -> 凭据库 安全录入真实密钥与允许域名。"
        }

        val preview = buildString {
            append("$method $urlTpl\n")
            append("Headers: $headersJson\n")
            if (bodyTpl.isNotBlank()) append("Body:\n${bodyTpl.take(500)}")
        }
        // Strict every-time confirmation (allowSessionTrust = false)
        val gate = requestGradedApproval(
            conversationId = conversationId,
            toolName = "workshop_upsert_http_tool",
            title = "新建/修改声明式 HTTP 工具：$name",
            summary = "外网 HTTP 工具涉及外部网络与凭据绑定，每次创建或改动都必须经你人工强确认：",
            diffPreview = preview,
            argsSummary = "slug=$slug, method=$method, url=$urlTpl",
            allowSessionTrust = false,
            trustScope = "",
            approvalBroker = approvalBroker,
            onWaitingApproval = onWaitingApproval
        ) ?: return "用户拒绝创建或修改 HTTP 工具「$name」。"

        val saved = httpToolEngine.saveTool(
            existingId = null,
            name = name,
            slugInput = slug,
            description = args["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            method = method,
            urlTemplate = urlTpl,
            headersJson = headersJson,
            bodyTemplate = bodyTpl,
            parametersSchemaJson = args["parameters_schema_json"]?.jsonPrimitive?.contentOrNull ?: """{"type":"object","properties":{}}""",
            responseExtractMode = args["response_extract_mode"]?.jsonPrimitive?.contentOrNull ?: "raw",
            responseExtractExpr = args["response_extract_expr"]?.jsonPrimitive?.contentOrNull ?: "",
            riskMode = args["risk_mode"]?.jsonPrimitive?.contentOrNull ?: "confirm",
            enabled = true,
            revisionSummary = "AI 对话配置 HTTP 工具"
        )
        val refs = SecretVaultManager.extractReferencedSecrets(saved.urlTemplate, saved.headersJson, saved.bodyTemplate)
        val missingSecrets = refs.filter { !prefs.hasVaultSecret(it) }
        recordAudit(conversationId, "workshop_upsert_http_tool", gate, "slug=${saved.slug}", "已注册 http__${saved.slug}")
        return buildString {
            append("已注册自定义 HTTP 工具 `http__${saved.slug}`（${saved.method}）。")
            if (missingSecrets.isNotEmpty()) {
                append("\n⚠️ 检测到占位符凭据 ").append(missingSecrets.joinToString { "`$it`" })
                append(" 尚未在「工坊 -> 凭据库」录入密钥与域名白名单，请提醒用户补充录入后再调用。")
            }
        }
    }

    private suspend fun updatePersonaWithApproval(
        conversationId: String,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String {
        val targetId = args["persona_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val all = db.personaDao().listAll()
        val existing = when {
            targetId.isNotEmpty() -> all.firstOrNull { it.id == targetId || it.name == targetId }
            else -> all.firstOrNull()
        } ?: return "未找到匹配的角色人设。"

        val nextName = args["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { existing.name }
        val nextPrompt = args["system_prompt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { existing.systemPrompt }
        val nextTone = args["tone"]?.jsonPrimitive?.contentOrNull?.trim() ?: existing.tone
        val nextGreeting = args["greeting"]?.jsonPrimitive?.contentOrNull?.trim() ?: existing.greeting

        require(
            nextName != existing.name ||
                nextPrompt != existing.systemPrompt ||
                nextTone != existing.tone ||
                nextGreeting != existing.greeting
        ) {
            "请至少提供一项需要调整的人设字段（name / system_prompt / tone / greeting），且与当前内容不同。"
        }

        val diff = MobileInstructionInspector.buildUnifiedLineDiff(existing.systemPrompt, nextPrompt)
        val gate = requestGradedApproval(
            conversationId = conversationId,
            toolName = "workshop_update_persona",
            title = "调整角色人设：${existing.name}",
            summary = "将修改角色系统提示词与语气设定（修改前自动留存快照可回滚）。",
            diffPreview = "名称：$nextName | 语气：$nextTone\n\n$diff",
            argsSummary = "personaId=${existing.id}",
            allowSessionTrust = true,
            trustScope = "persona:${existing.id}",
            approvalBroker = approvalBroker,
            onWaitingApproval = onWaitingApproval
        ) ?: return "用户取消了角色人设修改。"

        revisionManager.recordRevision(
            ExtensionRevisionManager.TYPE_PERSONA, existing.id, existing.name,
            "AI 对话调整人设",
            ExtensionRevisionManager.encodePersonaSnapshot(existing)
        )
        db.personaDao().upsert(
            existing.copy(
                name = nextName.take(40),
                systemPrompt = nextPrompt.take(8000),
                tone = nextTone.take(80),
                greeting = nextGreeting.take(500)
            )
        )
        recordAudit(conversationId, "workshop_update_persona", gate, "persona=${existing.id}", "已更新人设 $nextName")
        return "角色人设「$nextName」已更新（修改前快照已保存）。"
    }

    private suspend fun requestGradedApproval(
        conversationId: String,
        toolName: String,
        title: String,
        summary: String,
        diffPreview: String,
        argsSummary: String,
        allowSessionTrust: Boolean,
        trustScope: String,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String? {
        val globalMode = SecurityPolicyMode.fromKey(prefs.settings.value.deviceSecurityMode)
        val effectiveAllowTrust = allowSessionTrust && globalMode != SecurityPolicyMode.STRICT
        if (effectiveAllowTrust && trustScope.isNotBlank()) {
            val trusted = sessionTrustedScopes[conversationId]
            if (trusted != null && trustScope in trusted) {
                return "session_trusted"
            }
        }

        val ticket = ApprovalTicket(
            ticketId = MobileInstructionInspector.generateTicketId(),
            conversationId = conversationId,
            toolName = toolName,
            title = title,
            summary = summary,
            diffPreview = diffPreview,
            argsSummary = argsSummary,
            allowSessionTrust = effectiveAllowTrust,
            sessionTrustScope = trustScope
        )
        onWaitingApproval(ticket)
        val outcome = try {
            approvalBroker.requestApproval(ticket)
        } finally {
            onWaitingApproval(null)
        }
        return when (outcome) {
            ApprovalOutcome.APPROVED -> "approved"
            ApprovalOutcome.APPROVED_SESSION -> {
                if (effectiveAllowTrust && trustScope.isNotBlank()) {
                    sessionTrustedScopes.computeIfAbsent(conversationId) { mutableSetOf() }.add(trustScope)
                }
                "approved_session"
            }
            ApprovalOutcome.REJECTED, ApprovalOutcome.TIMEOUT, ApprovalOutcome.CANCELLED -> null
        }
    }

    private suspend fun recordAudit(
        conversationId: String,
        toolName: String,
        decision: String,
        argsSummary: String,
        resultSummary: String
    ) {
        db.agentAuditLogDao().insert(
            AgentAuditLogEntity(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                toolName = toolName,
                riskLevel = ToolRiskLevel.SENSITIVE.name,
                argsSummary = MobileInstructionInspector.maskSensitiveArgs(argsSummary),
                decision = decision,
                resultSummary = resultSummary.take(220)
            )
        )
    }

    private fun buildTool(name: String, description: String, paramsBuilder: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", description)
                put("parameters", buildJsonObject(paramsBuilder))
            })
        }

    companion object {
        private val TOOL_NAMES = setOf(
            "workshop_list_assets",
            "workshop_get_asset",
            "workshop_upsert_skill",
            "workshop_upsert_theme",
            "workshop_upsert_mini_app",
            "workshop_upsert_http_tool",
            "workshop_update_persona"
        )
    }
}
