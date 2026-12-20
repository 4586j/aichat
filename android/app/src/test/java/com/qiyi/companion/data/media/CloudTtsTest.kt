package com.qiyi.companion.data.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CloudTtsTest {

    @Test
    fun sanitizeAndEstimateVoiceSeconds() {
        val cleaned = CloudTtsProtocol.sanitizeTextForSpeech(
            "宝宝早安 [1] ||| 记得吃早饭呀 [表情:贴贴] ```kt\nprintln(1)\n``` https://example.com"
        )
        assertEquals("宝宝早安，记得吃早饭呀", cleaned)
        assertEquals(3, CloudTtsProtocol.estimateVoiceSeconds(cleaned))
    }

    @Test
    fun buildsSiliconFlowMiniMaxAndFishRequests() {
        val sf = CloudTtsProtocol.buildRequest(
            providerKey = "siliconflow",
            baseUrl = "",
            model = "",
            speed = 1.05f,
            text = "想你啦",
            voiceId = "speech:xly-01",
            defaultVoice = ""
        )
        assertEquals("https://api.siliconflow.cn/v1/audio/speech", sf.endpoint)
        val sfJson = Json.parseToJsonElement(sf.bodyJson).jsonObject
        assertEquals("speech:xly-01", sfJson["voice"]?.jsonPrimitive?.content)
        assertEquals("想你啦", sfJson["input"]?.jsonPrimitive?.content)

        val mm = CloudTtsProtocol.buildRequest(
            providerKey = "minimax",
            baseUrl = "",
            model = "",
            speed = 1.0f,
            text = "晚安宝宝",
            voiceId = "mm-voice-528",
            defaultVoice = ""
        )
        assertEquals("https://api.minimaxi.com/v1/t2a_v2", mm.endpoint)
        val mmJson = Json.parseToJsonElement(mm.bodyJson).jsonObject
        assertEquals("hex", mmJson["output_format"]?.jsonPrimitive?.content)
        assertEquals("mm-voice-528", mmJson["voice_setting"]?.jsonObject?.get("voice_id")?.jsonPrimitive?.content)

        val fish = CloudTtsProtocol.buildRequest(
            providerKey = "fish",
            baseUrl = "",
            model = "s3-pro",
            speed = 1.0f,
            text = "马上到家",
            voiceId = "fish-ref-999",
            defaultVoice = ""
        )
        assertEquals("https://api.fish.audio/v1/tts", fish.endpoint)
        assertEquals("s3-pro", fish.extraHeaders["model"])
        val fishJson = Json.parseToJsonElement(fish.bodyJson).jsonObject
        assertEquals("fish-ref-999", fishJson["reference_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun decodesMiniMaxHexAudioAndRejectsErrorCodes() {
        val sample = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00, 0x01, 0x02)
        val hex = sample.joinToString("") { "%02x".format(it) }
        val okJson = """{"base_resp":{"status_code":0,"status_msg":"success"},"data":{"audio":"$hex"}}"""
        assertArrayEquals(sample, CloudTtsProtocol.parseMiniMaxHexAudio(okJson))

        val errJson = """{"base_resp":{"status_code":1004,"status_msg":"invalid voice_id"}}"""
        val failed = runCatching { CloudTtsProtocol.parseMiniMaxHexAudio(errJson) }.exceptionOrNull()
        assertTrue(failed is IOException)
        assertTrue(failed!!.message!!.contains("invalid voice_id"))
    }
}
