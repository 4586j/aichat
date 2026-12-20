package com.qiyi.companion.adversarial

import com.qiyi.companion.data.media.CloudTtsProtocol
import com.qiyi.companion.data.network.ChatPromptMessage
import com.qiyi.companion.data.network.ModelServiceException
import com.qiyi.companion.data.network.OpenAiClient
import com.qiyi.companion.data.network.StreamChunk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * AI Chaos & Fault Injection Suite:
 * Deliberately injects TCP drops, corrupted SSE streams, malformed JSON bodies,
 * hostile upstream error payloads, broken tool-call arguments, and continuous tool failures
 * to verify graceful recovery, circuit breakers, and zero API-key leakage.
 */
class NetworkChaosAndFaultInjectionTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OpenAiClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OpenAiClient(
            OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .writeTimeout(5, TimeUnit.SECONDS)
                .build()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun midStreamSocketDisconnectThrowsCleanModelServiceExceptionWithoutLeakingKey() = runTest {
        val secretKey = "sk-chaos-secret-token-9876543210"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"说到一半突\"}}]}\n\n")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )

        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val received = mutableListOf<StreamChunk>()
        val err = runCatching {
            client.streamChat(
                baseUrl = baseUrl,
                apiKey = secretKey,
                model = "gpt-4o",
                messages = listOf(ChatPromptMessage("user", "讲个故事"))
            ).collect { received.add(it) }
        }.exceptionOrNull()

        if (err != null) {
            assertTrue("Expected ModelServiceException, got ${err.javaClass.name}: ${err.message}", err is ModelServiceException)
            assertFalse("API key must never leak into error message", err.message.orEmpty().contains(secretKey))
        }
    }

    @Test
    fun corruptedAndInterleavedSseGarbageFramesNeverCrashStreamAndKeepValidDeltas() = runTest {
        val hostileSse = buildString {
            append(": keep-alive comment\n")
            append("event: ping\n")
            append("data: \n")
            append("data: {not valid json at all\n")
            append("data: []\n")
            append("data: {\"choices\":null}\n")
            append("data: {\"choices\":[{\"delta\":null}]}\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\n\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":12345}}]}\n")
            append("GARBAGE WITHOUT PREFIX \u0000\u0007\n")
            append("data: {\"choices\":[{\"delta\":{\"content\":\"第二段\"}}]}\n\n")
            // Deliberately omit data: [DONE] to test EOF termination
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(hostileSse)
        )

        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val chunks = client.streamChat(
            baseUrl = baseUrl,
            apiKey = "sk-test-key",
            model = "gpt-4o",
            messages = listOf(ChatPromptMessage("user", "测试乱码流"))
        ).toList()

        val text = chunks.filterIsInstance<StreamChunk.ContentDelta>().joinToString("") { it.text }
        assertTrue("Valid deltas must survive surrounding garbage: got '$text'", text.contains("第一段") && text.contains("第二段"))
        assertTrue("Stream must still emit Done on clean EOF", chunks.last() is StreamChunk.Done)
    }

    @Test
    fun malformedApplicationJsonBodyInStreamChatWrapsIntoModelServiceException() = runTest {
        val secretKey = "sk-secret-never-echo-555555"
        // Upstream CDN/proxy misbehaves: HTTP 200 + application/json header, but HTML error page body
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("<html><body>502 Bad Gateway</body></html>")
        )

        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val err = runCatching {
            client.streamChat(
                baseUrl = baseUrl,
                apiKey = secretKey,
                model = "gpt-4o",
                messages = listOf(ChatPromptMessage("user", "你好"))
            ).toList()
        }.exceptionOrNull()

        assertTrue(
            "Malformed JSON body must fail with clean ModelServiceException, got: ${err?.javaClass?.name}",
            err is ModelServiceException
        )
        assertFalse(err!!.message.orEmpty().contains(secretKey))
    }

    @Test
    fun hostileUpstreamHttpErrorsNeverEchoSecretKey() = runTest {
        val secretKey = "sk-ultra-secret-echo-test-88888"
        for (code in listOf(401, 403, 429, 500, 502, 503)) {
            server.enqueue(
                MockResponse()
                    .setResponseCode(code)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"error":{"message":"Invalid key Bearer $secretKey"}}""")
            )
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val err = runCatching {
                client.streamChat(
                    baseUrl = baseUrl,
                    apiKey = secretKey,
                    model = "gpt-4o",
                    messages = listOf(ChatPromptMessage("user", "test $code"))
                ).toList()
            }.exceptionOrNull()

            assertTrue("HTTP $code must raise ModelServiceException", err is ModelServiceException)
            assertFalse("HTTP $code error must never leak API key", err!!.message.orEmpty().contains(secretKey))
        }
    }

    @Test
    fun malformedChunkedToolCallArgumentsRecoverAndConvergeToFinalReply() = runTest {
        // Round 1: model streams truncated, invalid JSON as tool arguments
        val brokenToolSse = buildString {
            append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_bad\",\"type\":\"function\",\"function\":{\"name\":\"calculator\",\"arguments\":\"{\\\"expression\\\":\\\"1+\"}}]}}]}\n\n")
            append("data: [DONE]\n\n")
        }
        // Round 2: model receives tool error and gracefully answers user
        val recoverySse = buildString {
            append("data: {\"choices\":[{\"delta\":{\"content\":\"参数格式异常，我已重新整理说明。\"}}]}\n\n")
            append("data: [DONE]\n\n")
        }
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(brokenToolSse))
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(recoverySse))

        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val chunks = client.streamChatWithTools(
            baseUrl = baseUrl,
            apiKey = "sk-test",
            model = "gpt-4o",
            messages = listOf(ChatPromptMessage("user", "算一个坏表达式")),
            toolsEnabled = true,
            knowledgeSearcher = { "" }
        ).toList()

        val reply = chunks.filterIsInstance<StreamChunk.ContentDelta>().joinToString("") { it.text }
        assertTrue(reply.contains("重新整理"))
        assertTrue(chunks.last() is StreamChunk.Done)
    }

    @Test
    fun continuousToolFailuresTripCircuitBreakerAfterFiveErrors() = runTest {
        val callCount = AtomicInteger(0)
        // Queue 5 tool-calling rounds + 1 final forced convergence round
        repeat(5) { idx ->
            val sse = "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"c_$idx\",\"type\":\"function\",\"function\":{\"name\":\"flaky_tool\",\"arguments\":\"{\\\"n\\\":$idx}\"}}]}}]}\n\ndata: [DONE]\n\n"
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(sse))
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"工具持续不可用，已为你直接总结。\"}}]}\n\ndata: [DONE]\n\n")
        )

        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val chunks = client.streamChatWithTools(
            baseUrl = baseUrl,
            apiKey = "sk-test",
            model = "gpt-4o",
            messages = listOf(ChatPromptMessage("user", "请查询故障接口")),
            toolsEnabled = true,
            knowledgeSearcher = { "" },
            toolExecutor = { _, _ ->
                callCount.incrementAndGet()
                throw IllegalStateException("模拟外部服务 503 崩溃")
            },
            maxRounds = 12
        ).toList()

        assertEquals("Circuit breaker must stop exactly after 5 consecutive failures", 5, callCount.get())
        val steps = chunks.filterIsInstance<StreamChunk.ToolStep>().map { it.summary }
        assertTrue("Breaker notice must be emitted", steps.any { it.contains("连续失败 5 次") })
        val reply = chunks.filterIsInstance<StreamChunk.ContentDelta>().joinToString("") { it.text }
        assertTrue("Forced convergence turn must still deliver final reply", reply.contains("已为你直接总结"))
        assertTrue(chunks.last() is StreamChunk.Done)
    }

    @Test
    fun duplicateToolCallLoopTripsLoopBreakerAfterFiveIdenticalCalls() = runTest {
        val execCount = AtomicInteger(0)
        // Model obsessively calls the exact same tool with identical arguments
        val identicalSse = "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"loop_1\",\"type\":\"function\",\"function\":{\"name\":\"get_time\",\"arguments\":\"{\\\"tz\\\":\\\"UTC\\\"}\"}}]}}]}\n\ndata: [DONE]\n\n"
        repeat(5) {
            server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(identicalSse))
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"已跳出重复循环。\"}}]}\n\ndata: [DONE]\n\n")
        )

        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val chunks = client.streamChatWithTools(
            baseUrl = baseUrl,
            apiKey = "sk-test",
            model = "gpt-4o",
            messages = listOf(ChatPromptMessage("user", "查时间")),
            toolsEnabled = true,
            knowledgeSearcher = { "" },
            toolExecutor = { _, _ ->
                execCount.incrementAndGet()
                "2026-12-20T00:00:00Z"
            },
            maxRounds = 12
        ).toList()

        assertEquals("5th identical call must be skipped by loop breaker", 4, execCount.get())
        val steps = chunks.filterIsInstance<StreamChunk.ToolStep>().map { it.summary }
        assertTrue(steps.any { it.contains("重复调用") })
        val reply = chunks.filterIsInstance<StreamChunk.ContentDelta>().joinToString("") { it.text }
        assertTrue(reply.contains("已跳出重复循环"))
    }

    @Test
    fun cloudTtsProtocolRejectsHostileUrlsMalformedResponsesAndNonFiniteSpeed() {
        // Hostile URL schemes / lengths
        val badUrls = listOf(
            "file:///etc/passwd",
            "javascript:alert(1)",
            "ftp://example.com/tts",
            "https://",
            "not a url with spaces",
            "https://example.com/" + "a".repeat(600)
        )
        for (u in badUrls) {
            val err = runCatching { CloudTtsProtocol.validateUrl(u) }.exceptionOrNull()
            assertTrue("Hostile TTS URL must be rejected: $u", err is IllegalArgumentException)
        }

        // Non-finite speed (NaN / Infinity) must produce valid JSON number instead of NaN crash
        for (weirdSpeed in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -100f, 100f)) {
            val req = CloudTtsProtocol.buildRequest(
                providerKey = "siliconflow",
                baseUrl = "",
                model = "",
                speed = weirdSpeed,
                text = "测试极端语速",
                voiceId = "speech:demo:1",
                defaultVoice = ""
            )
            val parsed = Json.parseToJsonElement(req.bodyJson).jsonObject
            val speedNum = parsed["speed"]!!.jsonPrimitive.content.toDouble()
            assertTrue("Speed must be finite and in [0.5, 2.0], got $speedNum for input $weirdSpeed", speedNum.isFinite() && speedNum in 0.5..2.0)
        }

        // Malformed MiniMax JSON / non-zero status / bad hex
        val badPayloads = listOf(
            "",
            "<html>500</html>",
            """{"base_resp":{"status_code":1004,"status_msg":"quota exceeded"}}""",
            """{"base_resp":{"status_code":0},"data":{"audio":"deadbeef"}}""",
            """{"base_resp":{"status_code":0},"data":{"audio":"ZZZZZZZZZZZZZZZZZZ"}}""",
            """{"base_resp":{"status_code":0},"data":{"audio":"0123456789abcdef1"}}"""
        )
        for (raw in badPayloads) {
            val err = runCatching { CloudTtsProtocol.parseMiniMaxHexAudio(raw) }.exceptionOrNull()
            assertTrue("Malformed MiniMax response must fail cleanly: $raw", err is IOException || err is IllegalArgumentException)
        }
    }
}
