package com.qiyi.companion

import com.qiyi.companion.data.agent.SubAgentRunner
import com.qiyi.companion.data.knowledge.MemoryLogicEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class SharedContractsTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun loadFixture(name: String) = json.parseToJsonElement(
        listOf(
            File("../contracts/fixtures/$name"),
            File("contracts/fixtures/$name"),
            File("../../contracts/fixtures/$name")
        ).first { it.exists() }.readText(Charsets.UTF_8)
    ).jsonObject

    @Test
    fun memoryCasesMatchSharedContract() {
        val data = loadFixture("memory-cases.json")

        for (el in data["allowedReadScopes"]!!.jsonArray) {
            val c = el.jsonObject
            val actual = MemoryLogicEngine.allowedReadScopes(
                isVault = c["isVault"]!!.jsonPrimitive.boolean,
                conversationMode = c["conversationMode"]!!.jsonPrimitive.content,
                isGroup = c["isGroup"]!!.jsonPrimitive.boolean
            )
            val expected = c["expected"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
            assertEquals(expected, actual)
        }

        for (el in data["resolveWriteScope"]!!.jsonArray) {
            val c = el.jsonObject
            val req = c["requestedScope"]?.jsonPrimitive?.contentOrNull
            val actual = MemoryLogicEngine.resolveWriteScope(
                isVault = c["isVault"]!!.jsonPrimitive.boolean,
                conversationMode = c["conversationMode"]!!.jsonPrimitive.content,
                requestedScope = req
            )
            assertEquals(c["expected"]!!.jsonPrimitive.content, actual)
        }

        for (el in data["parseRememberScopePrefix"]!!.jsonArray) {
            val c = el.jsonObject
            val res = MemoryLogicEngine.parseRememberScopePrefix(
                rawArg = c["input"]!!.jsonPrimitive.content,
                isVault = c["isVault"]!!.jsonPrimitive.boolean,
                conversationMode = c["conversationMode"]!!.jsonPrimitive.content
            )
            assertEquals(c["expectedScope"]!!.jsonPrimitive.content, res.scope)
            assertEquals(c["expectedContent"]!!.jsonPrimitive.content, res.content)
            assertEquals(c["blockedVaultShared"]!!.jsonPrimitive.boolean, res.blockedVaultShared)
        }
    }

    @Test
    fun commandCasesMatchSharedContract() {
        val data = loadFixture("command-cases.json")

        for (el in data["parseSlashCommand"]!!.jsonArray) {
            val c = el.jsonObject
            val input = c["input"]!!.jsonPrimitive.content
            val expectedId = c["expectedId"]?.jsonPrimitive?.contentOrNull
            val res = SubAgentRunner.parseSlashCommand(input)
            if (expectedId == null) {
                assertNull("expected null for $input", res)
            } else {
                assertNotNull("expected match for $input", res)
                assertEquals(expectedId, res!!.id)
                assertEquals(c["expectedArg"]!!.jsonPrimitive.content, res.arg)
                val expectedBranches = c["expectedBranches"]!!.jsonArray.map { it.jsonPrimitive.content }
                assertEquals(expectedBranches, res.branches)
            }
        }
    }
}
