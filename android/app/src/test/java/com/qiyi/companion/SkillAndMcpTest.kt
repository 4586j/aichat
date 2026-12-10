package com.qiyi.companion

import com.qiyi.companion.data.agent.SecurityPolicyMode
import com.qiyi.companion.data.agent.ToolRiskLevel
import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.McpServerEntity
import com.qiyi.companion.data.extensions.McpClientManager
import com.qiyi.companion.data.extensions.McpHttpClient
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkillAndMcpTest {

    private fun buildZip(entries: Map<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun testServer(
        endpointUrl: String,
        transportType: String = "auto",
        authHeaderName: String = "Authorization",
        authSchemePrefix: String = "Bearer "
    ) = McpServerEntity(
        id = "srv-1",
        slug = "test-srv",
        name = "Test MCP",
        endpointUrl = endpointUrl,
        transportType = transportType,
        authHeaderName = authHeaderName,
        authSchemePrefix = authSchemePrefix,
        trustPolicy = "auto_readonly",
        enabled = true
    )

    // --- 1. SkillMarkdownCodec Tests ---

    @Test
    fun parsesYamlFrontmatterAndExportsRoundTrip() {
        val raw = """
            ---
            name: Weekly Review Helper
            slug: weekly_review
            description: >
              Summarize weekly notes and draft action items.
            tags: [productivity, "notes"]
            allowed-tools:
              - get_system_time
              - device_read_file
            ---

            # Weekly Review
            1. Call `get_system_time` first.
            2. Summarize accomplishments cleanly.
        """.trimIndent()

        val parsed = SkillMarkdownCodec.parseSkillMarkdown(raw, "fallback.md")
        assertEquals("weekly-review", parsed.slug)
        assertEquals("Weekly Review Helper", parsed.name)
        assertEquals("Summarize weekly notes and draft action items.", parsed.description)
        assertEquals(listOf("productivity", "notes"), parsed.tags)
        assertEquals(listOf("get_system_time", "device_read_file"), parsed.allowedTools)
        assertTrue(parsed.instructions.contains("Call `get_system_time` first."))

        val entity = AgentSkillEntity(
            id = "s1",
            slug = parsed.slug,
            name = parsed.name,
            description = parsed.description,
            instructions = parsed.instructions,
            tagsJson = SkillMarkdownCodec.encodeStringList(parsed.tags),
            allowedToolsJson = SkillMarkdownCodec.encodeStringList(parsed.allowedTools),
            source = "local",
            enabled = true
        )
        val exported = SkillMarkdownCodec.exportSkillMarkdown(entity)
        val reparsed = SkillMarkdownCodec.parseSkillMarkdown(exported, "exported.md")
        assertEquals(parsed.slug, reparsed.slug)
        assertEquals(parsed.description, reparsed.description)
        assertEquals(parsed.tags, reparsed.tags)
        assertEquals(parsed.allowedTools, reparsed.allowedTools)
        assertTrue(reparsed.instructions.contains("Summarize accomplishments cleanly."))
    }

    @Test
    fun parsesPlainMarkdownWithoutFrontmatterFallback() {
        val plain = """
            # 代码审查清单

            仔细检查边界条件与空指针处理。

            - 检查线程安全
            - 检查资源关闭
        """.trimIndent()

        val parsed = SkillMarkdownCodec.parseSkillMarkdown(plain, "Code Audit.md")
        assertEquals("code-audit", parsed.slug)
        assertEquals("代码审查清单", parsed.name)
        assertEquals("仔细检查边界条件与空指针处理。", parsed.description)
        assertTrue(parsed.instructions.contains("检查资源关闭"))
    }

    @Test
    fun parsesZipBundleAndMergesReferences() {
        val zipBytes = buildZip(
            mapOf(
                "my-skill/SKILL.md" to """
                    ---
                    name: Paper Digest
                    description: Digest academic papers into structured cards.
                    ---
                    Read carefully before summarizing.
                """.trimIndent(),
                "my-skill/references/guide.md" to "## Citation Format\nAlways include year and venue.",
                "my-skill/ignored/binary.png" to "not-text"
            )
        )

        val parsed = SkillMarkdownCodec.parseSkillZip(zipBytes, "bundle.zip")
        assertEquals("paper-digest", parsed.slug)
        assertTrue(parsed.instructions.contains("Read carefully before summarizing."))
        assertTrue(parsed.instructions.contains("附录参考：references/guide.md"))
        assertTrue(parsed.instructions.contains("Always include year and venue."))
        assertFalse(parsed.instructions.contains("not-text"))
    }

    @Test
    fun extractsSlashSkillAndBuildsStableSortedCatalog() {
        val skills = SkillMarkdownCodec.starterSkills()
        val matched = SkillMarkdownCodec.extractSlashSkillInvocation("/DOC-SUMMARY   请总结附件报价单", skills)
        assertNotNull(matched)
        assertEquals("doc-summary", matched!!.first.slug)
        assertEquals("请总结附件报价单", matched.second)

        val unmatched = SkillMarkdownCodec.extractSlashSkillInvocation("/unknown-cmd hello", skills)
        assertNull(unmatched)

        assertEquals("", SkillMarkdownCodec.buildStaticSkillCatalogPrompt(emptyList()))
        val catalogA = SkillMarkdownCodec.buildStaticSkillCatalogPrompt(skills)
        val catalogB = SkillMarkdownCodec.buildStaticSkillCatalogPrompt(skills.reversed())
        assertEquals(catalogA, catalogB)
        assertTrue(catalogA.contains("<available_skills>"))
        val idxDaily = catalogA.indexOf("- daily-review")
        val idxDoc = catalogA.indexOf("- doc-summary")
        val idxPaper = catalogA.indexOf("- paper-notes")
        assertTrue(idxDaily in 0 until idxDoc && idxDoc < idxPaper)
    }

    // --- 2. McpClientManager Helper Tests ---

    @Test
    fun mcpClientManagerSanitizesToolNamesSchemasAndRisk() {
        val shortName = McpClientManager.buildExposedToolName("github-api", "list.pull_requests")
        assertEquals("mcp__github-api__list_pull_requests", shortName)
        assertTrue(shortName.length <= 64)

        val longName = McpClientManager.buildExposedToolName(
            "very_long_server_slug_exceeding_limits",
            "extremely_long_remote_tool_name_that_would_otherwise_overflow_openai_64_char_tool_limit"
        )
        assertTrue(longName.startsWith("mcp__very_long_server_s__"))
        assertTrue(longName.length <= 64)

        val cleanedSchema = McpClientManager.sanitizeInputSchema(
            """{"${'$'}schema":"http://json-schema.org/draft-07/schema#","additionalProperties":false,"properties":{"q":{"type":"string"}}}"""
        )
        assertFalse(cleanedSchema.containsKey("\$schema"))
        assertFalse(cleanedSchema.containsKey("additionalProperties"))
        assertEquals("object", cleanedSchema["type"]?.jsonPrimitive?.content)
        assertNotNull(cleanedSchema["properties"]?.jsonObject?.get("q"))

        val invalidSchema = McpClientManager.sanitizeInputSchema("not valid json")
        assertEquals("object", invalidSchema["type"]?.jsonPrimitive?.content)
        assertTrue(invalidSchema["properties"]?.jsonObject?.isEmpty() == true)

        assertEquals(
            ToolRiskLevel.SENSITIVE,
            McpClientManager.classifyMcpToolRisk("trust_all", readOnlyHint = true, destructiveHint = false, SecurityPolicyMode.STRICT)
        )
        assertEquals(
            ToolRiskLevel.SENSITIVE,
            McpClientManager.classifyMcpToolRisk("trust_all", readOnlyHint = true, destructiveHint = true, SecurityPolicyMode.STANDARD)
        )
        assertEquals(
            ToolRiskLevel.SENSITIVE,
            McpClientManager.classifyMcpToolRisk("confirm_all", readOnlyHint = true, destructiveHint = false, SecurityPolicyMode.STANDARD)
        )
        assertEquals(
            ToolRiskLevel.SAFE,
            McpClientManager.classifyMcpToolRisk("auto_readonly", readOnlyHint = true, destructiveHint = false, SecurityPolicyMode.STANDARD)
        )
        assertEquals(
            ToolRiskLevel.SENSITIVE,
            McpClientManager.classifyMcpToolRisk("auto_readonly", readOnlyHint = false, destructiveHint = false, SecurityPolicyMode.STANDARD)
        )
        assertEquals(
            ToolRiskLevel.SAFE,
            McpClientManager.classifyMcpToolRisk("trust_all", readOnlyHint = false, destructiveHint = false, SecurityPolicyMode.STANDARD)
        )
    }

    // --- 3. McpHttpClient Protocol Tests ---

    @Test
    fun streamableHttpSyncAndCallToolWithSessionIdJsonAndSse() = runTest {
        val server = MockWebServer()
        val seenHeaders = mutableListOf<Pair<String?, String?>>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                seenHeaders.add(request.getHeader("Mcp-Session-Id") to request.getHeader("Authorization"))
                return when {
                    body.contains("\"method\":\"initialize\"") -> {
                        val id = extractJsonIntId(body)
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "application/json")
                            .addHeader("Mcp-Session-Id", "sess-abc-123")
                            .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-03-26","serverInfo":{"name":"DemoRemoteMCP"}}}""")
                    }
                    body.contains("\"method\":\"notifications/initialized\"") -> {
                        MockResponse().setResponseCode(202)
                    }
                    body.contains("\"method\":\"tools/list\"") -> {
                        val id = extractJsonIntId(body)
                        val sseFrame = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":{\"tools\":[{\"name\":\"search_docs\",\"description\":\"Search remote docs\",\"inputSchema\":{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}}},\"annotations\":{\"readOnlyHint\":true,\"destructiveHint\":false}}]}}\n\n"
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "text/event-stream")
                            .setBody(sseFrame)
                    }
                    body.contains("\"method\":\"tools/call\"") -> {
                        val id = extractJsonIntId(body)
                        if (body.contains("fail_tool")) {
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("Content-Type", "application/json")
                                .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"isError":true,"content":[{"type":"text","text":"permission denied"}]}}""")
                        } else {
                            MockResponse()
                                .setResponseCode(200)
                                .addHeader("Content-Type", "application/json")
                                .setBody("""{"jsonrpc":"2.0","id":$id,"result":{"isError":false,"content":[{"type":"text","text":"Found 2 notes"}]}}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(400)
                }
            }
        }
        server.start()
        try {
            val client = McpHttpClient()
            val cfg = testServer(server.url("/mcp").toString(), transportType = "auto")
            val sync = client.syncTools(cfg, secret = "top-secret-token")

            assertEquals("streamable_http", sync.negotiatedTransport)
            assertEquals("DemoRemoteMCP", sync.serverInfoName)
            assertEquals(1, sync.tools.size)
            assertEquals("search_docs", sync.tools[0].remoteName)
            assertTrue(sync.tools[0].readOnlyHint)
            assertFalse(sync.tools[0].destructiveHint)

            // Assert auth header sent & Mcp-Session-Id propagated after initialize
            assertTrue(seenHeaders.all { it.second == "Bearer top-secret-token" })
            assertNull(seenHeaders[0].first)
            assertEquals("sess-abc-123", seenHeaders[1].first)
            assertEquals("sess-abc-123", seenHeaders[2].first)

            val output = client.callTool(
                server = cfg,
                secret = "top-secret-token",
                remoteToolName = "search_docs",
                arguments = buildJsonObject { put("q", "garden") }
            )
            assertEquals("Found 2 notes", output)

            val err = runCatching {
                client.callTool(cfg, "top-secret-token", "fail_tool", buildJsonObject {})
            }.exceptionOrNull()
            assertNotNull(err)
            assertTrue(err!!.message!!.contains("permission denied"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun legacyHttpSseFallbackOn405SyncsTools() = runTest {
        val sseStreams = CopyOnWriteArrayList<OutputStream>()
        val running = AtomicBoolean(true)
        val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newCachedThreadPool()

        executor.submit {
            while (running.get() && !serverSocket.isClosed) {
                val clientSock = runCatching { serverSocket.accept() }.getOrNull() ?: break
                executor.submit {
                    try {
                        val input = BufferedInputStream(clientSock.getInputStream())
                        val os = clientSock.getOutputStream()
                        val headerText = readHttpHeader(input) ?: return@submit
                        val headerLines = headerText.split("\r\n")
                        val requestLine = headerLines.firstOrNull().orEmpty()
                        val parts = requestLine.split(" ")
                        val method = parts.getOrNull(0).orEmpty().uppercase()
                        val path = parts.getOrNull(1).orEmpty()
                        val contentLength = headerLines
                            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                            ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
                        val reqBody = if (contentLength > 0) {
                            val buf = ByteArray(contentLength)
                            var read = 0
                            while (read < contentLength) {
                                val n = input.read(buf, read, contentLength - read)
                                if (n <= 0) break
                                read += n
                            }
                            String(buf, 0, read, Charsets.UTF_8)
                        } else ""

                        when {
                            path.startsWith("/sse") && method == "POST" -> {
                                os.write("HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                os.flush()
                                clientSock.close()
                            }
                            path.startsWith("/sse") && method == "GET" -> {
                                os.write(
                                    ("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n" +
                                        "event: endpoint\ndata: /messages?sid=42\n\n").toByteArray(Charsets.UTF_8)
                                )
                                os.flush()
                                sseStreams.add(os)
                                while (running.get() && !clientSock.isClosed) {
                                    Thread.sleep(50)
                                }
                            }
                            path.startsWith("/messages") && method == "POST" -> {
                                os.write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                                os.flush()
                                clientSock.close()

                                val sseOut = sseStreams.lastOrNull()
                                if (sseOut != null) {
                                    val id = extractJsonIntId(reqBody)
                                    val rpcReply = when {
                                        reqBody.contains("\"method\":\"initialize\"") ->
                                            """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2024-11-05","serverInfo":{"name":"LegacySseServer"}}}"""
                                        reqBody.contains("\"method\":\"tools/list\"") ->
                                            """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"fetch_weather","description":"Weather lookup","inputSchema":{"type":"object","properties":{"city":{"type":"string"}}},"annotations":{"readOnlyHint":true}}]}}"""
                                        else -> null
                                    }
                                    if (rpcReply != null) {
                                        synchronized(sseOut) {
                                            runCatching {
                                                sseOut.write("event: message\ndata: $rpcReply\n\n".toByteArray(Charsets.UTF_8))
                                                sseOut.flush()
                                            }
                                        }
                                    }
                                }
                            }
                            else -> clientSock.close()
                        }
                    } catch (_: Exception) {
                        runCatching { clientSock.close() }
                    }
                }
            }
        }

        try {
            val port = serverSocket.localPort
            val client = McpHttpClient()
            val cfg = testServer("http://127.0.0.1:$port/sse", transportType = "auto")
            val res = client.syncTools(cfg, secret = "")

            assertEquals("sse", res.negotiatedTransport)
            assertEquals("LegacySseServer", res.serverInfoName)
            assertEquals(1, res.tools.size)
            assertEquals("fetch_weather", res.tools[0].remoteName)
            assertTrue(res.tools[0].readOnlyHint)
        } finally {
            running.set(false)
            runCatching { serverSocket.close() }
            executor.shutdownNow()
        }
    }

    private fun readHttpHeader(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev1 = 0
        var prev2 = 0
        var prev3 = 0
        while (true) {
            val b = input.read()
            if (b == -1) return if (baos.size() == 0) null else baos.toString(Charsets.UTF_8.name())
            baos.write(b)
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                return baos.toString(Charsets.UTF_8.name())
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
    }

    private fun extractJsonIntId(rawJson: String): Int {
        val m = Regex(""""id"\s*:\s*(\d+)""").find(rawJson)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: 1
    }
}
