package com.qiyi.companion.data.workshop

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.ui.theme.GardenExtraColors
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class CustomThemeTokens(
    val paper: String = "#F4F1E8",
    val paperDeep: String = "#E9E3D4",
    val paperCard: String = "#FCFAF4",
    val paperTint: String = "#EEF3ED",
    val ink: String = "#17221E",
    val text: String = "#22302B",
    val muted: String = "#5A6961",
    val bamboo: String = "#284D3B",
    val bambooDark: String = "#1B3629",
    val bambooSoft: String = "#E3ECE5",
    val cinnabar: String = "#A33227",
    val cinnabarDark: String = "#7A2017",
    val cinnabarSoft: String = "#FAECE9",
    val gold: String = "#947034",
    val goldSoft: String = "#F6EEDC",
    val line: String = "#CABFA9",
    val lineStrong: String = "#9FB0A4",
    val lineSoft: String = "#DFD8C8"
)

/**
 * Serializes, validates and converts full-visual-token CustomThemeEntity into Compose theme tokens
 * and synchronized Mini-App CSS variables.
 */
object CustomThemeCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val defaultLightTokens = CustomThemeTokens()
    val defaultDarkTokens = CustomThemeTokens(
        paper = "#151E1B",
        paperDeep = "#0F1614",
        paperCard = "#1D2925",
        paperTint = "#23322D",
        ink = "#F2EEE4",
        text = "#E2DDD0",
        muted = "#96A69E",
        bamboo = "#396650",
        bambooDark = "#284A39",
        bambooSoft = "#263B33",
        cinnabar = "#B84337",
        cinnabarDark = "#8C2E24",
        cinnabarSoft = "#3D2320",
        gold = "#D4AE66",
        goldSoft = "#362E1F",
        line = "#354740",
        lineStrong = "#4D695D",
        lineSoft = "#283832"
    )

    fun decodeTokens(rawJson: String, isDark: Boolean): CustomThemeTokens {
        val base = if (isDark) defaultDarkTokens else defaultLightTokens
        if (rawJson.isBlank()) return base
        return runCatching {
            val parsed = json.decodeFromString(CustomThemeTokens.serializer(), rawJson)
            CustomThemeTokens(
                paper = sanitizeHexOrDefault(parsed.paper, base.paper),
                paperDeep = sanitizeHexOrDefault(parsed.paperDeep, base.paperDeep),
                paperCard = sanitizeHexOrDefault(parsed.paperCard, base.paperCard),
                paperTint = sanitizeHexOrDefault(parsed.paperTint, base.paperTint),
                ink = sanitizeHexOrDefault(parsed.ink, base.ink),
                text = sanitizeHexOrDefault(parsed.text, base.text),
                muted = sanitizeHexOrDefault(parsed.muted, base.muted),
                bamboo = sanitizeHexOrDefault(parsed.bamboo, base.bamboo),
                bambooDark = sanitizeHexOrDefault(parsed.bambooDark, base.bambooDark),
                bambooSoft = sanitizeHexOrDefault(parsed.bambooSoft, base.bambooSoft),
                cinnabar = sanitizeHexOrDefault(parsed.cinnabar, base.cinnabar),
                cinnabarDark = sanitizeHexOrDefault(parsed.cinnabarDark, base.cinnabarDark),
                cinnabarSoft = sanitizeHexOrDefault(parsed.cinnabarSoft, base.cinnabarSoft),
                gold = sanitizeHexOrDefault(parsed.gold, base.gold),
                goldSoft = sanitizeHexOrDefault(parsed.goldSoft, base.goldSoft),
                line = sanitizeHexOrDefault(parsed.line, base.line),
                lineStrong = sanitizeHexOrDefault(parsed.lineStrong, base.lineStrong),
                lineSoft = sanitizeHexOrDefault(parsed.lineSoft, base.lineSoft)
            )
        }.getOrDefault(base)
    }

    fun encodeTokens(tokens: CustomThemeTokens): String =
        json.encodeToString(CustomThemeTokens.serializer(), tokens)

    fun parseHexColor(rawHex: String, fallback: Color): Color {
        val cleaned = rawHex.trim().removePrefix("#")
        return runCatching {
            when (cleaned.length) {
                6 -> {
                    val rgb = cleaned.toLong(16)
                    Color((0xFF000000L or rgb).toInt())
                }
                8 -> {
                    val argb = cleaned.toLong(16)
                    Color(argb.toInt())
                }
                else -> fallback
            }
        }.getOrDefault(fallback)
    }

    fun sanitizeHexOrDefault(rawHex: String, fallback: String): String {
        val trimmed = rawHex.trim()
        val body = trimmed.removePrefix("#")
        val valid = (body.length == 6 || body.length == 8) && body.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }
        return if (valid) "#${body.uppercase(Locale.US)}" else fallback
    }

    fun buildExtraColors(entity: CustomThemeEntity): GardenExtraColors {
        val fallback = if (entity.isDark) defaultDarkTokens else defaultLightTokens
        val tokens = decodeTokens(entity.tokensJson, entity.isDark)
        val paper = parseHexColor(tokens.paper, parseHexColor(fallback.paper, Color(0xFFF4F1E8)))
        val paperDeep = parseHexColor(tokens.paperDeep, parseHexColor(fallback.paperDeep, Color(0xFFE9E3D4)))
        val paperCard = parseHexColor(tokens.paperCard, parseHexColor(fallback.paperCard, Color(0xFFFCFAF4)))
        val paperTint = parseHexColor(tokens.paperTint, parseHexColor(fallback.paperTint, Color(0xFFEEF3ED)))
        val ink = parseHexColor(tokens.ink, parseHexColor(fallback.ink, Color(0xFF17221E)))
        val text = parseHexColor(tokens.text, parseHexColor(fallback.text, Color(0xFF22302B)))
        val muted = parseHexColor(tokens.muted, parseHexColor(fallback.muted, Color(0xFF5A6961)))
        val bamboo = parseHexColor(tokens.bamboo, parseHexColor(fallback.bamboo, Color(0xFF284D3B)))
        val bambooDark = parseHexColor(tokens.bambooDark, parseHexColor(fallback.bambooDark, Color(0xFF1B3629)))
        val bambooSoft = parseHexColor(tokens.bambooSoft, parseHexColor(fallback.bambooSoft, Color(0xFFE3ECE5)))
        val cinnabar = parseHexColor(tokens.cinnabar, parseHexColor(fallback.cinnabar, Color(0xFFA33227)))
        val cinnabarDark = parseHexColor(tokens.cinnabarDark, parseHexColor(fallback.cinnabarDark, Color(0xFF7A2017)))
        val cinnabarSoft = parseHexColor(tokens.cinnabarSoft, parseHexColor(fallback.cinnabarSoft, Color(0xFFFAECE9)))
        val gold = parseHexColor(tokens.gold, parseHexColor(fallback.gold, Color(0xFF947034)))
        val goldSoft = parseHexColor(tokens.goldSoft, parseHexColor(fallback.goldSoft, Color(0xFFF6EEDC)))
        val line = parseHexColor(tokens.line, parseHexColor(fallback.line, Color(0xFFCABFA9)))
        val lineStrong = parseHexColor(tokens.lineStrong, parseHexColor(fallback.lineStrong, Color(0xFF9FB0A4)))
        val lineSoft = parseHexColor(tokens.lineSoft, parseHexColor(fallback.lineSoft, Color(0xFFDFD8C8)))

        return GardenExtraColors(
            paper = paper,
            paperDeep = paperDeep,
            paperCard = paperCard,
            paperTint = paperTint,
            ink = ink,
            text = text,
            muted = muted,
            bamboo = bamboo,
            bambooDark = bambooDark,
            bambooSoft = bambooSoft,
            cinnabar = cinnabar,
            cinnabarDark = cinnabarDark,
            cinnabarSoft = cinnabarSoft,
            gold = gold,
            goldSoft = goldSoft,
            line = line,
            lineStrong = lineStrong,
            lineSoft = lineSoft,
            userBubble = bambooDark,
            onUserBubble = if (entity.isDark) ink else paperCard,
            assistantBubble = paperCard,
            onAssistantBubble = text,
            reasoningBg = paperTint,
            reasoningBorder = line,
            goldAccent = gold,
            subtleBorder = line,
            isDark = entity.isDark,
            bubbleCornerDp = entity.bubbleCornerDp.coerceIn(6, 28),
            fontStyle = normalizeFontStyle(entity.fontStyle),
            chatBackgroundPath = entity.chatBackgroundPath,
            chatBackgroundAlpha = entity.chatBackgroundAlpha.coerceIn(0f, 0.75f)
        )
    }

    fun buildColorScheme(isDark: Boolean, extras: GardenExtraColors): ColorScheme =
        if (isDark) {
            darkColorScheme(
                primary = extras.bamboo,
                onPrimary = extras.ink,
                primaryContainer = extras.bambooSoft,
                onPrimaryContainer = extras.ink,
                secondary = extras.gold,
                onSecondary = extras.paperDeep,
                secondaryContainer = extras.goldSoft,
                onSecondaryContainer = extras.ink,
                tertiary = extras.cinnabar,
                onTertiary = extras.ink,
                tertiaryContainer = extras.cinnabarSoft,
                onTertiaryContainer = extras.ink,
                background = extras.paper,
                onBackground = extras.text,
                surface = extras.paperCard,
                onSurface = extras.text,
                surfaceVariant = extras.paperTint,
                onSurfaceVariant = extras.muted,
                surfaceContainerLowest = extras.paperDeep,
                surfaceContainerLow = extras.paper,
                surfaceContainer = extras.paperCard,
                surfaceContainerHigh = extras.paperTint,
                surfaceContainerHighest = extras.bambooSoft,
                outline = extras.line,
                outlineVariant = extras.lineSoft,
                error = extras.cinnabar,
                onError = extras.ink
            )
        } else {
            lightColorScheme(
                primary = extras.bamboo,
                onPrimary = extras.paperCard,
                primaryContainer = extras.bambooSoft,
                onPrimaryContainer = extras.bambooDark,
                secondary = extras.gold,
                onSecondary = extras.paperCard,
                secondaryContainer = extras.goldSoft,
                onSecondaryContainer = extras.ink,
                tertiary = extras.cinnabar,
                onTertiary = extras.paperCard,
                tertiaryContainer = extras.cinnabarSoft,
                onTertiaryContainer = extras.cinnabarDark,
                background = extras.paper,
                onBackground = extras.text,
                surface = extras.paperCard,
                onSurface = extras.text,
                surfaceVariant = extras.paperDeep,
                onSurfaceVariant = extras.muted,
                surfaceContainerLowest = extras.paperCard,
                surfaceContainerLow = extras.paperCard,
                surfaceContainer = extras.paperCard,
                surfaceContainerHigh = extras.paper,
                surfaceContainerHighest = extras.paperDeep,
                outline = extras.line,
                outlineVariant = extras.lineSoft,
                error = extras.cinnabar,
                onError = extras.paperCard
            )
        }

    fun normalizeFontStyle(raw: String): String = when (raw.trim().lowercase(Locale.US)) {
        "sans", "sans-serif" -> "sans"
        "mono", "monospace" -> "mono"
        else -> "serif"
    }

    fun buildTypography(fontStyle: String): Typography {
        val style = normalizeFontStyle(fontStyle)
        val headingFamily = when (style) {
            "mono" -> FontFamily.Monospace
            "sans" -> FontFamily.SansSerif
            else -> FontFamily.Serif
        }
        val bodyFamily = when (style) {
            "mono" -> FontFamily.Monospace
            else -> FontFamily.SansSerif
        }
        return Typography(
            titleLarge = TextStyle(
                fontFamily = headingFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 28.sp,
                letterSpacing = 0.5.sp
            ),
            titleMedium = TextStyle(
                fontFamily = headingFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                letterSpacing = 0.4.sp
            ),
            titleSmall = TextStyle(
                fontFamily = headingFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.3.sp
            ),
            bodyMedium = TextStyle(
                fontFamily = bodyFamily,
                fontSize = 14.5.sp,
                lineHeight = 22.sp
            ),
            bodySmall = TextStyle(
                fontFamily = bodyFamily,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            ),
            labelMedium = TextStyle(
                fontFamily = headingFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                letterSpacing = 0.4.sp
            ),
            labelSmall = TextStyle(
                fontFamily = bodyFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 11.sp
            )
        )
    }

    fun buildMiniAppCssVariables(extras: GardenExtraColors): String {
        fun hex(c: Color): String {
            val a = ((c.alpha * 255f) + 0.5f).toInt().coerceIn(0, 255)
            val r = ((c.red * 255f) + 0.5f).toInt().coerceIn(0, 255)
            val g = ((c.green * 255f) + 0.5f).toInt().coerceIn(0, 255)
            val b = ((c.blue * 255f) + 0.5f).toInt().coerceIn(0, 255)
            return if (a == 255) {
                String.format(Locale.US, "#%02X%02X%02X", r, g, b)
            } else {
                String.format(Locale.US, "rgba(%d,%d,%d,%.2f)", r, g, b, c.alpha)
            }
        }
        return """
            :root {
              color-scheme: ${if (extras.isDark) "dark" else "light"};
              --paper: ${hex(extras.paper)};
              --paper-deep: ${hex(extras.paperDeep)};
              --paper-card: ${hex(extras.paperCard)};
              --paper-tint: ${hex(extras.paperTint)};
              --ink: ${hex(extras.ink)};
              --text: ${hex(extras.text)};
              --muted: ${hex(extras.muted)};
              --bamboo: ${hex(extras.bamboo)};
              --bamboo-dark: ${hex(extras.bambooDark)};
              --bamboo-soft: ${hex(extras.bambooSoft)};
              --cinnabar: ${hex(extras.cinnabar)};
              --cinnabar-dark: ${hex(extras.cinnabarDark)};
              --cinnabar-soft: ${hex(extras.cinnabarSoft)};
              --gold: ${hex(extras.gold)};
              --gold-soft: ${hex(extras.goldSoft)};
              --line: ${hex(extras.line)};
              --line-strong: ${hex(extras.lineStrong)};
              --line-soft: ${hex(extras.lineSoft)};
              --bubble-radius: ${extras.bubbleCornerDp}px;
            }
            html, body {
              background: var(--paper);
              color: var(--text);
              font-family: ${when (extras.fontStyle) {
                "mono" -> "ui-monospace, monospace"
                "sans" -> "-apple-system, BlinkMacSystemFont, sans-serif"
                else -> "\"Noto Serif SC\", Georgia, serif"
              }};
            }
        """.trimIndent()
    }
}
