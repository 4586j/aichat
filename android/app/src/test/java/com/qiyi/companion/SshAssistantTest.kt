package com.qiyi.companion

import com.qiyi.companion.data.ssh.SshCommandExtractor
import com.qiyi.companion.data.ssh.SshCommandRisk
import com.qiyi.companion.data.ssh.SshContextPrompt
import com.qiyi.companion.data.ssh.SshHostProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SshAssistantTest {

    @Test
    fun extractsRunnableCommandsFromShellFencesAndStripsPromptsAndComments() {
        val reply = """
            你可以先排查磁盘和日志：

            ```bash
            # 查看根分区占用
            $ df -h /
            journalctl -u nginx \
              -n 50 --no-pager
            ```

            如果是 JSON 示例不应提取：
            ```json
            {"ok": true}
            ```

            清理旧日志（高危示例）：
            ```sh
            rm -rf /tmp/old_logs
            ```
        """.trimIndent()

        val cmds = SshCommandExtractor.extract(reply)
        assertEquals(3, cmds.size)
        assertEquals("df -h /", cmds[0].command)
        assertEquals(SshCommandRisk.SAFE, cmds[0].risk)
        assertEquals("journalctl -u nginx -n 50 --no-pager", cmds[1].command)
        assertEquals("rm -rf /tmp/old_logs", cmds[2].command)
        assertTrue(cmds[2].risk != SshCommandRisk.SAFE)
    }

    @Test
    fun buildsStructuredSingleHostAndMultiHostTurnContexts() {
        val nas = SshHostProfile(
            id = "h1",
            alias = "家里NAS",
            host = "192.168.1.10",
            port = 22,
            username = "admin",
            authType = "key",
            tags = "Docker,存储",
            note = "影音与备份"
        )
        val single = SshContextPrompt.buildSingleHostTurnContext(
            host = nas,
            metricsSummary = "CPU 18%, 内存 42%, 磁盘 71%",
            recentManualLogs = "$ docker ps (exit=0): nginx up"
        )
        assertTrue(single.contains("家里NAS"))
        assertTrue(single.contains("admin@192.168.1.10:22"))
        assertTrue(single.contains("CPU 18%"))
        assertTrue(single.contains("docker ps"))
        assertFalse(single.contains("password"))

        val multi = SshContextPrompt.buildMultiHostTurnContext(
            hosts = listOf(nas),
            metricsSummaryByHost = mapOf("h1" to "CPU 18%")
        )
        assertTrue(multi.contains("跨主机"))
        assertTrue(multi.contains("家里NAS"))
        assertTrue(multi.contains("CPU 18%"))
    }
}
