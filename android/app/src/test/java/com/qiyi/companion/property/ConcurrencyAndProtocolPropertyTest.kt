package com.qiyi.companion.property

import com.qiyi.companion.data.agent.ApprovalBroker
import com.qiyi.companion.data.agent.ApprovalOutcome
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.agent.UserQuestionAnswer
import com.qiyi.companion.data.agent.UserQuestionBroker
import com.qiyi.companion.data.agent.UserQuestionTicket
import com.qiyi.companion.data.chat.ConversationJobRegistry
import com.qiyi.companion.data.network.ChatPromptMessage
import com.qiyi.companion.data.network.OpenAiClient
import com.qiyi.companion.data.network.StreamChunk
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalKotest::class)
class ConcurrencyAndProtocolPropertyTest {

    @Test
    fun conversationJobRegistryEnforcesStrictSingleConcurrencyUnderRace() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(40) { round ->
                val registry = ConversationJobRegistry()
                val convId = "conv-$round"
                val threads = 8
                val ready = CountDownLatch(threads)
                val go = CountDownLatch(1)
                val done = CountDownLatch(threads)
                val winners = AtomicInteger(0)
                val winningJobs = mutableListOf<Job>()

                for (t in 0 until threads) {
                    pool.submit {
                        val candidate = Job()
                        ready.countDown()
                        go.await()
                        if (registry.tryRegister(convId, candidate)) {
                            winners.incrementAndGet()
                            synchronized(winningJobs) { winningJobs.add(candidate) }
                        } else {
                            candidate.cancel()
                        }
                        done.countDown()
                    }
                }
                ready.await()
                go.countDown()
                done.await()

                assertEquals("Exactly 1 thread must win the conversation lock", 1, winners.get())
                val winner = winningJobs.single()
                assertTrue(registry.isActive(convId))

                // Releasing a DIFFERENT job must NOT evict the active winner
                registry.release(convId, Job())
                assertTrue("Foreign release must not remove active winner", registry.isActive(convId))

                // Releasing the winner removes it cleanly
                registry.release(convId, winner)
                assertFalse(registry.isActive(convId))
                winner.cancel()
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun approvalAndQuestionBrokersEnforceAtomicOneTimeConsumptionAndImmediateExpiry() = runBlocking {
        val cfg = PropTestConfig(iterations = 25, seed = 20261214L)
        checkAll(cfg, Arb.int(2..10)) { racers ->
            val broker = ApprovalBroker()
            val ticket = ApprovalTicket(
                ticketId = MobileInstructionInspector.generateTicketId(),
                conversationId = "conv-race",
                toolName = "device_write_file",
                title = "t",
                summary = "s"
            )
            val waiter = async(Dispatchers.Default) { broker.requestApproval(ticket, timeoutMs = 5_000L) }
            while (!broker.pendingTickets.value.containsKey(ticket.ticketId)) {
                delay(1)
            }
            val wins = coroutineScope {
                (0 until racers).map { idx ->
                    async(Dispatchers.Default) {
                        broker.resolve(ticket.ticketId, approved = idx % 2 == 0)
                    }
                }.awaitAll().count { it }
            }
            assertEquals("Exactly one resolver may consume ticket", 1, wins)
            val outcome = waiter.await()
            assertTrue(outcome == ApprovalOutcome.APPROVED || outcome == ApprovalOutcome.REJECTED)
            assertTrue(broker.pendingTickets.value.isEmpty())
        }

        // Expired ticket returns TIMEOUT immediately without sleeping 5s
        val broker = ApprovalBroker()
        val expiredTicket = ApprovalTicket(
            ticketId = MobileInstructionInspector.generateTicketId(),
            conversationId = "conv-exp",
            toolName = "device_write_file",
            title = "exp",
            summary = "s",
            createdAt = System.currentTimeMillis() - 20_000L,
            expiresAt = System.currentTimeMillis() - 1_000L
        )
        val t0 = System.currentTimeMillis()
        assertEquals(ApprovalOutcome.TIMEOUT, broker.requestApproval(expiredTicket))
        assertTrue("Expired ticket must return immediately", System.currentTimeMillis() - t0 < 1_000L)

        // cancelConversation delivers reachable ApprovalOutcome.CANCELLED
        val cancelTicket = ApprovalTicket(
            ticketId = MobileInstructionInspector.generateTicketId(),
            conversationId = "conv-cancel",
            toolName = "device_delete_file",
            title = "del",
            summary = "s"
        )
        val cancelWaiter = async { broker.requestApproval(cancelTicket, timeoutMs = 5_000L) }
        delay(10)
        broker.cancelConversation("conv-cancel")
        assertEquals(ApprovalOutcome.CANCELLED, cancelWaiter.await())

        // UserQuestionBroker atomic one-time answer & immediate expiry
        val qBroker = UserQuestionBroker()
        val expiredQ = UserQuestionTicket(
            ticketId = MobileInstructionInspector.generateTicketId(),
            conversationId = "conv-q",
            question = "?",
            expiresAt = System.currentTimeMillis() - 1_000L
        )
        assertTrue(qBroker.ask(expiredQ).timedOut)
        val liveQ = UserQuestionTicket(
            ticketId = MobileInstructionInspector.generateTicketId(),
            conversationId = "conv-q2",
            question = "Choose?"
        )
        val qWaiter = async { qBroker.ask(liveQ, timeoutMs = 5_000L) }
        delay(10)
        assertTrue(qBroker.answer(liveQ.ticketId, UserQuestionAnswer(selectedOptions = listOf("A"))))
        assertFalse(qBroker.answer(liveQ.ticketId, UserQuestionAnswer(selectedOptions = listOf("B"))))
        assertEquals(listOf("A"), qWaiter.await().selectedOptions)
    }

    @Test
    fun openAiReactBreakerPreservesToolCallResponsePairingOnMidBatchTrip() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            // Round 1 returns 6 identical calculator calls in one batch (would previously bypass parallel breaker & leave orphan tool_call_ids on mid-batch break)
            val sixCallsJson = (1..6).joinToString(",") { i ->
                """{"id":"call_$i","type":"function","function":{"name":"calculator","arguments":"{\"expression\":\"1+1\"}"}}"""
            }
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":"","tool_calls":[$sixCallsJson]}}]}""")
            )
            // Convergence turn after breaker trips
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"最终结果是 2"}}]}""")
            )

            val client = OpenAiClient()
            val chunks = client.streamChatWithTools(
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                apiKey = "test-key",
                model = "test-model",
                messages = listOf(ChatPromptMessage("user", "算 1+1")),
                toolsEnabled = true,
                knowledgeSearcher = { "" },
                isParallelSafeTool = { true }
            ).toList()

            assertTrue(chunks.any { it is StreamChunk.ToolStep && it.summary.contains("熔断") })
            assertTrue(chunks.any { it is StreamChunk.ContentDelta && it.text.contains("最终结果是 2") })

            // Verify second HTTP request (convergence turn) has matching role="tool" for ALL 6 tool_call_ids
            server.takeRequest() // request 1
            val req2Body = server.takeRequest().body.readUtf8()
            val messages = Json.parseToJsonElement(req2Body).jsonObject["messages"]!!.jsonArray
            val assistantMsg = messages.first { it.jsonObject["role"]!!.jsonPrimitive.content == "assistant" }.jsonObject
            val expectedIds = assistantMsg["tool_calls"]!!.jsonArray
                .map { it.jsonObject["id"]!!.jsonPrimitive.content }
                .toSet()
            val actualToolRespIds = messages
                .filter { it.jsonObject["role"]!!.jsonPrimitive.content == "tool" }
                .map { it.jsonObject["tool_call_id"]!!.jsonPrimitive.content }
                .toSet()
            assertEquals("Every tool_call_id MUST have a matching role=tool message", expectedIds, actualToolRespIds)
        } finally {
            server.shutdown()
        }
    }
}
