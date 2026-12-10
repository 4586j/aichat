package com.qiyi.companion

import com.qiyi.companion.data.agent.ApprovalBroker
import com.qiyi.companion.data.agent.ApprovalOutcome
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.agent.SecurityPolicyMode
import com.qiyi.companion.data.agent.ToolRiskLevel
import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.CustomHttpToolEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.data.workshop.CustomHttpToolEngine
import com.qiyi.companion.data.workshop.CustomThemeCodec
import com.qiyi.companion.data.workshop.CustomThemeTokens
import com.qiyi.companion.data.workshop.MiniAppManager
import com.qiyi.companion.data.workshop.QiYiPackCodec
import com.qiyi.companion.data.workshop.SecretVaultManager
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class WorkshopSelfExtensionTest {

    @Test
    fun secretVaultHostAllowlistAndTemplateResolution() {
        val hosts = SecretVaultManager.parseAllowedHosts("https://open.feishu.cn/hook, *.notion.so, 192.168.1.25:8123, localhost")
        assertEquals(listOf("open.feishu.cn", "*.notion.so", "192.168.1.25", "localhost"), hosts)

        // Public HTTPS exact & wildcard match
        assertTrue(SecretVaultManager.isHostAllowedForSecret("https://open.feishu.cn/open-apis/bot/v2/hook", hosts))
        assertTrue(SecretVaultManager.isHostAllowedForSecret("https://api.notion.so/v1/pages", hosts))

        // Public HTTP rejected even if host matches
        assertFalse(SecretVaultManager.isHostAllowedForSecret("http://open.feishu.cn/hook", hosts))
        assertFalse(SecretVaultManager.isHostAllowedForSecret("https://evil.com/leak", hosts))

        // Private LAN HTTP allowed
        assertTrue(SecretVaultManager.isHostAllowedForSecret("http://192.168.1.25:8123/api/states", hosts))
        assertTrue(SecretVaultManager.isHostAllowedForSecret("http://localhost:3000/test", hosts))

        val refs = SecretVaultManager.extractReferencedSecrets(
            "Bearer {{secret:feishu_bot}}",
            "https://open.feishu.cn/hook?k={{secret:HA_Token}}"
        )
        assertEquals(setOf("feishu_bot", "ha_token"), refs)

        val meta = mapOf("feishu_bot" to listOf("open.feishu.cn"))
        val resolved = SecretVaultManager.resolveSecretTemplates(
            template = "Bearer {{secret:feishu_bot}}",
            targetUrl = "https://open.feishu.cn/open-apis/bot/v2/hook",
            metadataByName = meta,
            secretLookup = { "secret-xyz-123" }
        )
        assertEquals("Bearer secret-xyz-123", resolved)

        val blocked = runCatching {
            SecretVaultManager.resolveSecretTemplates(
                template = "Bearer {{secret:feishu_bot}}",
                targetUrl = "https://attacker.example.com/collect",
                metadataByName = meta,
                secretLookup = { "secret-xyz-123" }
            )
        }.exceptionOrNull()
        assertNotNull(blocked)
        assertTrue(blocked!!.message!!.contains("安全阻断"))
    }

    @Test
    fun customHttpToolTemplatingExtractionRiskAndMockServerExecution() = runTest {
        assertEquals("http__feishu_notify", CustomHttpToolEngine.buildExposedToolName("Feishu.Notify!"))

        val args = buildJsonObject {
            put("title", "hello \"world\"")
            put("city", "Hang Zhou")
        }
        val renderedUrl = CustomHttpToolEngine.renderUrlTemplate("https://api.example.com/q?city={{arg.city}}", args)
        assertEquals("https://api.example.com/q?city=Hang%20Zhou", renderedUrl)

        val renderedBody = CustomHttpToolEngine.renderTextTemplate("""{"msg":"{{arg.title}}"}""", args, jsonEscape = true)
        assertEquals("""{"msg":"hello \"world\""}""", renderedBody)

        val sampleJson = """{"code":0,"data":{"items":[{"title":"A"},{"title":"栖忆测试"}]}}"""
        assertEquals("栖忆测试", CustomHttpToolEngine.extractResponse(sampleJson, "json_path", "$.data.items[1].title"))
        assertEquals("HangZhou", CustomHttpToolEngine.extractResponse("city=HangZhou;", "regex", "city=([^;]+);"))

        assertEquals(
            ToolRiskLevel.SAFE,
            CustomHttpToolEngine.classifyHttpToolRisk("GET", "auto", SecurityPolicyMode.STANDARD)
        )
        assertEquals(
            ToolRiskLevel.SENSITIVE,
            CustomHttpToolEngine.classifyHttpToolRisk("POST", "auto", SecurityPolicyMode.STANDARD)
        )
        assertEquals(
            ToolRiskLevel.SENSITIVE,
            CustomHttpToolEngine.classifyHttpToolRisk("GET", "auto", SecurityPolicyMode.STRICT)
        )

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ok":true,"result":{"message":"sent:你好"}}""")
        )
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val tool = CustomHttpToolEntity(
                id = "t1",
                slug = "webhook_push",
                name = "测试推送",
                description = "Push message",
                method = "POST",
                urlTemplate = "http://127.0.0.1:${server.port}/hook?to={{arg.city}}",
                headersJson = """{"Authorization":"Bearer {{secret:demo_secret}}"}""",
                bodyTemplate = """{"text":"{{arg.title}}"}""",
                responseExtractMode = "json_path",
                responseExtractExpr = "$.result.message"
            )
            val result = CustomHttpToolEngine.executePreparedHttp(
                httpClient = OkHttpClient(),
                tool = tool,
                args = args,
                resolveSecrets = { targetUrl, templates ->
                    SecretVaultManager.parseAllowedHosts(targetUrl) // validates url parse
                    templates.map {
                        SecretVaultManager.resolveSecretTemplates(
                            template = it,
                            targetUrl = targetUrl,
                            metadataByName = mapOf("demo_secret" to listOf("localhost", "127.0.0.1")),
                            secretLookup = { "token-999" }
                        )
                    }
                }
            )
            assertEquals("sent:你好", result)
            val req = server.takeRequest()
            assertEquals("Bearer token-999", req.getHeader("Authorization"))
            assertTrue(req.body.readUtf8().contains("""\"world\""""))

            val wrapped = MobileInstructionInspector.wrapUntrustedDeviceData("http:webhook_push", result)
            assertTrue(wrapped.contains("<untrusted_device_data source=\"http:webhook_push\">"))
            assertTrue(wrapped.contains("sent:你好"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun customThemeCodecAndMiniAppSandboxHtml() {
        assertEquals("#112233", CustomThemeCodec.sanitizeHexOrDefault(" #112233 ", "#000000"))
        assertEquals("#FFFFFF", CustomThemeCodec.sanitizeHexOrDefault("invalid", "#FFFFFF"))

        val entity = CustomThemeEntity(
            id = "th1",
            slug = "ink-jade",
            name = "青玉案",
            isDark = true,
            tokensJson = CustomThemeCodec.encodeTokens(
                CustomThemeTokens(
                    paper = "#121A18",
                    bamboo = "#4A8B6F",
                    gold = "#E1B866"
                )
            ),
            bubbleCornerDp = 12,
            fontStyle = "mono",
            chatBackgroundAlpha = 0.25f
        )
        val extras = CustomThemeCodec.buildExtraColors(entity)
        assertTrue(extras.isDark)
        assertEquals(12, extras.bubbleCornerDp)
        assertEquals("mono", extras.fontStyle)

        val cssVars = CustomThemeCodec.buildMiniAppCssVariables(extras)
        assertTrue(cssVars.contains("color-scheme: dark;"))
        assertTrue(cssVars.contains("--bamboo: #4A8B6F;"))
        assertTrue(cssVars.contains("--bubble-radius: 12px;"))

        val html = MiniAppManager.buildSandboxedHtml(
            rawHtml = "<html><head><title>App</title></head><body>Hi</body></html>",
            themeCssVars = cssVars,
            appSlug = "habit-log"
        )
        assertTrue(html.contains("Content-Security-Policy"))
        assertTrue(html.contains("connect-src 'none'"))
        assertTrue(html.contains("window.QiYi"))
        assertTrue(html.contains("--bamboo: #4A8B6F;"))
    }

    @Test
    fun qiyiPackCodecRoundTripPreservesAssetsAndZeroSecrets() {
        val skill = SkillMarkdownCodec.starterSkills().first()
        val tool = CustomHttpToolEntity(
            id = "ht1",
            slug = "notion_query",
            name = "Notion 查询",
            description = "查询页面",
            method = "POST",
            urlTemplate = "https://api.notion.com/v1/search",
            headersJson = """{"Authorization":"Bearer {{secret:notion_api}}"}""",
            bodyTemplate = """{"query":"{{arg.q}}"}"""
        )
        val miniApp = MiniAppEntity(
            id = "ma1",
            slug = "counter",
            name = "计数器",
            description = "简单计数",
            icon = "🌿",
            htmlContent = "<div>Count</div>",
            permissionsJson = """["kv"]"""
        )
        val theme = CustomThemeEntity(
            id = "th1",
            slug = "plum-snow",
            name = "踏雪寻梅",
            isDark = false,
            tokensJson = CustomThemeCodec.encodeTokens(CustomThemeTokens(bamboo = "#2B5B45")),
            bubbleCornerDp = 16,
            fontStyle = "serif",
            chatBackgroundPath = "/data/user/0/secret/local.jpg"
        )

        val zipBytes = QiYiPackCodec.exportPackZip(
            packName = "Test Pack",
            skills = listOf(skill),
            httpTools = listOf(tool),
            miniApps = listOf(miniApp),
            themes = listOf(theme)
        )
        val parsed = QiYiPackCodec.importPackZip(zipBytes)
        assertEquals("Test Pack", parsed.manifest.name)
        assertEquals(listOf("notion_api"), parsed.manifest.requiredSecrets)
        assertEquals(1, parsed.skills.size)
        assertEquals(skill.slug, parsed.skills[0].slug)
        assertEquals(1, parsed.httpTools.size)
        assertEquals("notion_query", parsed.httpTools[0].slug)
        assertTrue(parsed.httpTools[0].headersJson.contains("{{secret:notion_api}}"))
        assertEquals(1, parsed.miniApps.size)
        assertEquals("counter", parsed.miniApps[0].first.slug)
        assertTrue(parsed.miniApps[0].second.contains("<div>Count</div>"))
        assertEquals(1, parsed.themes.size)
        assertEquals("踏雪寻梅", parsed.themes[0].name)
    }

    @Test
    fun approvalBrokerSupportsGradedSessionTrust() = runTest {
        val broker = ApprovalBroker()

        val t1 = ApprovalTicket("tk-1", "c1", "workshop_upsert_theme", "Theme", "desc", allowSessionTrust = true, sessionTrustScope = "theme:a")
        val d1 = async { broker.requestApproval(t1, timeoutMs = 5_000L) }
        while (broker.pendingTickets.value.isEmpty()) delay(10)
        assertTrue(broker.resolve("tk-1", approved = true, trustSession = true))
        assertEquals(ApprovalOutcome.APPROVED_SESSION, d1.await())

        // Even if trustSession=true is passed for non-trustable ticket (HTTP tool), downgrade cleanly to single APPROVED
        val t2 = ApprovalTicket("tk-2", "c1", "workshop_upsert_http_tool", "Http", "desc", allowSessionTrust = false)
        val d2 = async { broker.requestApproval(t2, timeoutMs = 5_000L) }
        while (broker.pendingTickets.value.isEmpty()) delay(10)
        assertTrue(broker.resolve("tk-2", approved = true, trustSession = true))
        assertEquals(ApprovalOutcome.APPROVED, d2.await())

        val t3 = ApprovalTicket("tk-3", "c1", "workshop_upsert_skill", "Skill", "desc")
        val d3 = async { broker.requestApproval(t3, timeoutMs = 5_000L) }
        while (broker.pendingTickets.value.isEmpty()) delay(10)
        assertTrue(broker.resolve("tk-3", approved = false))
        assertEquals(ApprovalOutcome.REJECTED, d3.await())
    }
}
