package com.qiyi.companion.data.workshop

import com.qiyi.companion.data.db.AgentSkillEntity
import com.qiyi.companion.data.db.CustomHttpToolEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.MiniAppEntity
import com.qiyi.companion.data.extensions.ParsedSkill
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class QiYiPackManifest(
    val format: String = QiYiPackCodec.FORMAT_NAME,
    val version: Int = QiYiPackCodec.FORMAT_VERSION,
    val name: String = "栖忆扩展包",
    val description: String = "",
    val requiredSecrets: List<String> = emptyList(),
    val skillCount: Int = 0,
    val httpToolCount: Int = 0,
    val miniAppCount: Int = 0,
    val themeCount: Int = 0
)

@Serializable
data class PackedHttpTool(
    val slug: String,
    val name: String,
    val description: String = "",
    val method: String = "GET",
    val urlTemplate: String,
    val headersJson: String = "{}",
    val bodyTemplate: String = "",
    val parametersSchemaJson: String = """{"type":"object","properties":{}}""",
    val responseExtractMode: String = "raw",
    val responseExtractExpr: String = "",
    val riskMode: String = "auto"
)

@Serializable
data class PackedMiniAppMeta(
    val slug: String,
    val name: String,
    val description: String = "",
    val icon: String = "🪴",
    val permissions: List<String> = listOf("kv")
)

@Serializable
data class PackedTheme(
    val slug: String,
    val name: String,
    val isDark: Boolean = false,
    val tokens: CustomThemeTokens = CustomThemeTokens(),
    val bubbleCornerDp: Int = 18,
    val fontStyle: String = "serif",
    val chatBackgroundAlpha: Float = 0.16f
)

data class ParsedQiYiPack(
    val manifest: QiYiPackManifest,
    val skills: List<ParsedSkill>,
    val httpTools: List<PackedHttpTool>,
    val miniApps: List<Pair<PackedMiniAppMeta, String>>,
    val themes: List<PackedTheme>
)

/**
 * Cross-platform compatible `.qiyi-pack.zip` serializer/deserializer.
 * Strictly zero plaintext secrets are ever exported or included.
 */
object QiYiPackCodec {
    const val FORMAT_NAME = "qiyi-extension-pack"
    const val FORMAT_VERSION = 1
    private const val MAX_PACK_ENTRIES = 250
    private const val MAX_PACK_BYTES = 8 * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun exportPackZip(
        packName: String,
        skills: List<AgentSkillEntity>,
        httpTools: List<CustomHttpToolEntity>,
        miniApps: List<MiniAppEntity>,
        themes: List<CustomThemeEntity>
    ): ByteArray {
        val referencedSecrets = httpTools.flatMap { tool ->
            SecretVaultManager.extractReferencedSecrets(tool.urlTemplate, tool.headersJson, tool.bodyTemplate)
        }.distinct().sorted()

        val manifest = QiYiPackManifest(
            name = packName.trim().ifEmpty { "栖忆造物工坊扩展包" },
            description = "包含技能、HTTP工具、Mini-App 与视觉主题（零密钥安全导出）",
            requiredSecrets = referencedSecrets,
            skillCount = skills.size,
            httpToolCount = httpTools.size,
            miniAppCount = miniApps.size,
            themeCount = themes.size
        )

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            writeZipEntry(zos, "manifest.json", json.encodeToString(QiYiPackManifest.serializer(), manifest))

            for (skill in skills) {
                writeZipEntry(zos, "skills/${skill.slug}.md", SkillMarkdownCodec.exportSkillMarkdown(skill))
            }
            for (tool in httpTools) {
                val packed = PackedHttpTool(
                    slug = tool.slug,
                    name = tool.name,
                    description = tool.description,
                    method = tool.method,
                    urlTemplate = tool.urlTemplate,
                    headersJson = tool.headersJson,
                    bodyTemplate = tool.bodyTemplate,
                    parametersSchemaJson = tool.parametersSchemaJson,
                    responseExtractMode = tool.responseExtractMode,
                    responseExtractExpr = tool.responseExtractExpr,
                    riskMode = tool.riskMode
                )
                writeZipEntry(zos, "tools/${tool.slug}.json", json.encodeToString(PackedHttpTool.serializer(), packed))
            }
            for (app in miniApps) {
                val meta = PackedMiniAppMeta(
                    slug = app.slug,
                    name = app.name,
                    description = app.description,
                    icon = app.icon,
                    permissions = SkillMarkdownCodec.decodeStringList(app.permissionsJson)
                )
                writeZipEntry(zos, "miniapps/${app.slug}/meta.json", json.encodeToString(PackedMiniAppMeta.serializer(), meta))
                writeZipEntry(zos, "miniapps/${app.slug}/index.html", app.htmlContent)
            }
            for (theme in themes) {
                val packed = PackedTheme(
                    slug = theme.slug,
                    name = theme.name,
                    isDark = theme.isDark,
                    tokens = CustomThemeCodec.decodeTokens(theme.tokensJson, theme.isDark),
                    bubbleCornerDp = theme.bubbleCornerDp,
                    fontStyle = theme.fontStyle,
                    chatBackgroundAlpha = theme.chatBackgroundAlpha
                )
                writeZipEntry(zos, "themes/${theme.slug}.json", json.encodeToString(PackedTheme.serializer(), packed))
            }
        }
        return baos.toByteArray()
    }

    fun importPackZip(bytes: ByteArray): ParsedQiYiPack {
        val files = LinkedHashMap<String, String>()
        var count = 0
        var totalBytes = 0

        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                count++
                require(count <= MAX_PACK_ENTRIES) { "扩展包条目数量超出安全上限（$MAX_PACK_ENTRIES）。" }
                val path = entry.name.replace('\\', '/').trimStart('/')
                val buf = ByteArray(4096)
                if (!entry.isDirectory && !path.contains("..") && (
                        path.endsWith(".json", true) ||
                            path.endsWith(".md", true) ||
                            path.endsWith(".html", true) ||
                            path.endsWith(".htm", true)
                        )
                ) {
                    val out = ByteArrayOutputStream()
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        totalBytes += n
                        require(totalBytes <= MAX_PACK_BYTES) { "扩展包解压体积超出 8MB 安全限制。" }
                        out.write(buf, 0, n)
                    }
                    files[path] = out.toString(Charsets.UTF_8.name())
                } else if (!entry.isDirectory) {
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        totalBytes += n
                        require(totalBytes <= MAX_PACK_BYTES) { "扩展包解压体积超出 8MB 安全限制。" }
                    }
                }
                zis.closeEntry()
            }
        }

        val manifest = files["manifest.json"]?.let {
            runCatching { json.decodeFromString(QiYiPackManifest.serializer(), it) }.getOrNull()
        } ?: QiYiPackManifest()

        val skills = files.entries
            .filter { (path, _) -> path.startsWith("skills/", true) && path.endsWith(".md", true) }
            .sortedBy { it.key }
            .mapNotNull { (path, raw) ->
                runCatching { SkillMarkdownCodec.parseSkillMarkdown(raw, path.substringAfterLast('/')) }.getOrNull()
            }

        val httpTools = files.entries
            .filter { (path, _) -> path.startsWith("tools/", true) && path.endsWith(".json", true) }
            .sortedBy { it.key }
            .mapNotNull { (_, raw) ->
                runCatching { json.decodeFromString(PackedHttpTool.serializer(), raw) }.getOrNull()
            }

        val themes = files.entries
            .filter { (path, _) -> path.startsWith("themes/", true) && path.endsWith(".json", true) }
            .sortedBy { it.key }
            .mapNotNull { (_, raw) ->
                runCatching { json.decodeFromString(PackedTheme.serializer(), raw) }.getOrNull()
            }

        val miniAppFolders = files.keys
            .filter { it.startsWith("miniapps/", true) }
            .mapNotNull { path ->
                val sub = path.substring("miniapps/".length)
                val folder = sub.substringBefore('/')
                folder.takeIf { it.isNotEmpty() && sub.contains('/') }
            }
            .distinct()
            .sorted()

        val filesByLowerKey = files.entries.associate { it.key.lowercase() to it.value }
        val miniApps = miniAppFolders.mapNotNull { folder ->
            val html = filesByLowerKey["miniapps/${folder.lowercase()}/index.html"] ?: return@mapNotNull null
            val meta = filesByLowerKey["miniapps/${folder.lowercase()}/meta.json"]?.let {
                runCatching { json.decodeFromString(PackedMiniAppMeta.serializer(), it) }.getOrNull()
            } ?: PackedMiniAppMeta(slug = folder, name = folder)
            meta to html
        }

        return ParsedQiYiPack(
            manifest = manifest,
            skills = skills,
            httpTools = httpTools,
            miniApps = miniApps,
            themes = themes
        )
    }

    private fun writeZipEntry(zos: ZipOutputStream, path: String, content: String) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }
}
