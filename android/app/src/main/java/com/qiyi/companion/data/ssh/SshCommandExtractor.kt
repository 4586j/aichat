package com.qiyi.companion.data.ssh

import java.util.Locale

data class ExtractedSshCommand(
    val command: String,
    val risk: SshCommandRisk,
    val riskReason: String
)

/**
 * Extracts runnable shell commands from Markdown fenced code blocks in AI replies,
 * strips shell prompts (`$ `) and comments, joins line continuations, and classifies risk.
 */
object SshCommandExtractor {
    private val FENCE_REGEX = Regex("""```([A-Za-z0-9_-]*)[ \t]*\r?\n([\s\S]*?)```""")
    private val SHELL_LANGS = setOf("bash", "sh", "shell", "zsh", "console", "fish", "terminal")

    fun extract(markdown: String, maxCommands: Int = 6): List<ExtractedSshCommand> {
        if (markdown.isBlank() || maxCommands <= 0) return emptyList()
        val results = LinkedHashMap<String, ExtractedSshCommand>()

        for (match in FENCE_REGEX.findAll(markdown)) {
            if (results.size >= maxCommands) break
            val lang = match.groupValues[1].trim().lowercase(Locale.US)
            val body = match.groupValues[2]
            val isExplicitShell = lang in SHELL_LANGS
            val isPromptPrefixedPlain = lang.isEmpty() && body.lines().any { it.trimStart().startsWith("$ ") }
            if (!isExplicitShell && !isPromptPrefixedPlain) continue

            val commands = parseBlockLines(body, requirePromptPrefix = isPromptPrefixedPlain)
            for (cmd in commands) {
                if (results.size >= maxCommands) break
                if (cmd in results) continue
                val (risk, reason) = SshClientEngine.classifyCommand(cmd)
                results[cmd] = ExtractedSshCommand(command = cmd, risk = risk, riskReason = reason)
            }
        }
        return results.values.toList()
    }

    private fun parseBlockLines(body: String, requirePromptPrefix: Boolean): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        var inContinuation = false

        for (rawLine in body.replace("\r\n", "\n").split('\n')) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                flushCommand(buf, out)
                inContinuation = false
                continue
            }
            if (!inContinuation && trimmed.startsWith("#")) {
                continue
            }
            val cleaned = when {
                !inContinuation && trimmed.startsWith("$ ") -> trimmed.removePrefix("$ ").trim()
                !inContinuation && requirePromptPrefix -> continue
                else -> trimmed
            }
            if (cleaned.isEmpty()) continue

            if (cleaned.endsWith("\\")) {
                val piece = cleaned.dropLast(1).trimEnd()
                if (buf.isNotEmpty() && piece.isNotEmpty()) buf.append(' ')
                buf.append(piece)
                inContinuation = true
            } else {
                if (buf.isNotEmpty()) buf.append(' ')
                buf.append(cleaned)
                flushCommand(buf, out)
                inContinuation = false
            }
        }
        flushCommand(buf, out)
        return out
    }

    private fun flushCommand(buf: StringBuilder, out: MutableList<String>) {
        val cmd = buf.toString().trim()
        buf.clear()
        if (cmd.isEmpty() || cmd.length > 500) return
        // Skip obvious non-command output lines
        if (cmd.startsWith("[stderr]") || cmd.startsWith("exit=") || cmd.startsWith("total ")) return
        out.add(cmd)
    }
}
