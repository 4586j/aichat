package com.qiyi.companion.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class ComposerSeason(val key: String, val label: String) {
    SPRING("spring", "春 · 落花"),
    SUMMER("summer", "夏 · 细雨"),
    AUTUMN("autumn", "秋 · 落叶"),
    WINTER("winter", "冬 · 飞雪");

    companion object {
        fun resolve(modeKey: String, month1Based: Int = Calendar.getInstance().get(Calendar.MONTH) + 1): ComposerSeason? {
            return when (modeKey.trim().lowercase()) {
                "off", "none" -> null
                "spring" -> SPRING
                "summer" -> SUMMER
                "autumn" -> AUTUMN
                "winter" -> WINTER
                else -> seasonForMonth(month1Based)
            }
        }

        fun seasonForMonth(month1Based: Int): ComposerSeason = when (month1Based) {
            3, 4, 5 -> SPRING
            6, 7, 8 -> SUMMER
            9, 10, 11 -> AUTUMN
            else -> WINTER
        }
    }
}

private data class SeasonalParticle(
    val xFrac: Float,
    val yOffset: Float,
    val speed: Float,
    val sizeDp: Float,
    val swayAmp: Float,
    val swayFreq: Float,
    val phase: Float,
    val variant: Int
)

private val DETERMINISTIC_PARTICLES: List<SeasonalParticle> = listOf(
    SeasonalParticle(0.05f, 0.12f, 0.85f, 3.2f, 6f, 1.4f, 0.2f, 0),
    SeasonalParticle(0.11f, 0.64f, 1.10f, 2.4f, 4f, 1.8f, 1.1f, 1),
    SeasonalParticle(0.18f, 0.35f, 0.92f, 3.8f, 7f, 1.2f, 2.3f, 2),
    SeasonalParticle(0.24f, 0.81f, 1.25f, 2.6f, 5f, 1.5f, 0.7f, 0),
    SeasonalParticle(0.31f, 0.22f, 0.78f, 3.5f, 6f, 1.1f, 3.1f, 1),
    SeasonalParticle(0.38f, 0.56f, 1.05f, 2.8f, 5f, 1.7f, 1.9f, 2),
    SeasonalParticle(0.45f, 0.08f, 0.96f, 3.3f, 7f, 1.3f, 4.0f, 0),
    SeasonalParticle(0.52f, 0.72f, 1.18f, 2.5f, 4f, 1.9f, 2.7f, 1),
    SeasonalParticle(0.59f, 0.41f, 0.88f, 3.6f, 6f, 1.2f, 0.5f, 2),
    SeasonalParticle(0.66f, 0.89f, 1.08f, 2.7f, 5f, 1.6f, 3.6f, 0),
    SeasonalParticle(0.73f, 0.19f, 0.82f, 3.4f, 7f, 1.3f, 1.4f, 1),
    SeasonalParticle(0.80f, 0.62f, 1.20f, 2.6f, 4f, 1.8f, 2.9f, 2),
    SeasonalParticle(0.87f, 0.30f, 0.94f, 3.7f, 6f, 1.1f, 0.9f, 0),
    SeasonalParticle(0.93f, 0.77f, 1.12f, 2.5f, 5f, 1.5f, 4.4f, 1),
    SeasonalParticle(0.15f, 0.48f, 1.30f, 2.2f, 4f, 2.0f, 2.1f, 2),
    SeasonalParticle(0.62f, 0.14f, 1.28f, 2.3f, 4f, 1.9f, 3.8f, 0)
)

/**
 * Ambient seasonal drift strip rendered right above the chat composer top edge:
 * - Spring: swaying cherry/begonia petals + soft pink floral rim
 * - Summer: gentle slanted rain streaks + water shimmer ripples on top rim
 * - Autumn: tumbling maple/ginkgo leaves + warm golden-amber leaf rim
 * - Winter: drifting snow particles + organic snowdrift ridge hugging the top edge
 */
@Composable
fun SeasonalComposerTopStrip(
    season: ComposerSeason,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val cycleMs = when (season) {
        ComposerSeason.SUMMER -> 2_600
        ComposerSeason.WINTER -> 7_200
        ComposerSeason.SPRING -> 8_400
        ComposerSeason.AUTUMN -> 7_800
    }
    val transition = rememberInfiniteTransition(label = "seasonal_composer_${season.key}")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = cycleMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "seasonal_progress"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // 1. Falling seasonal particles
        for (p in DETERMINISTIC_PARTICLES) {
            val t = (p.yOffset + progress * p.speed) % 1f
            val y = t * (h - 2.dp.toPx())
            val sway = sin((t * 2f * PI * p.swayFreq + p.phase).toDouble()).toFloat() * p.swayAmp.dp.toPx()
            val x = (p.xFrac * w + sway).coerceIn(4f, w - 4f)
            val edgeAlpha = when {
                t < 0.15f -> t / 0.15f
                t > 0.82f -> ((1f - t) / 0.18f).coerceAtLeast(0f)
                else -> 1f
            }
            val sz = p.sizeDp.dp.toPx()

            when (season) {
                ComposerSeason.SPRING -> drawSpringPetal(x, y, sz, t, p, isDark, edgeAlpha)
                ComposerSeason.SUMMER -> drawSummerRaindrop(x, y, sz, isDark, edgeAlpha)
                ComposerSeason.AUTUMN -> drawAutumnLeaf(x, y, sz, t, p, isDark, edgeAlpha)
                ComposerSeason.WINTER -> drawWinterSnowflake(x, y, sz, isDark, edgeAlpha)
            }
        }

        // 2. Organic top rim resting along the composer's upper edge
        when (season) {
            ComposerSeason.WINTER -> drawSnowdriftRidge(w, h, isDark)
            ComposerSeason.SPRING -> drawSpringPetalRim(w, h, isDark)
            ComposerSeason.SUMMER -> drawSummerRippleRim(w, h, progress, isDark)
            ComposerSeason.AUTUMN -> drawAutumnLeafRim(w, h, isDark)
        }
    }
}

/**
 * Delicate corner motif drawn softly inside the composer Surface behind text
 * (winter frost crystals, spring blossom branchlets, summer rain mist, autumn maple veins).
 */
@Composable
fun SeasonalComposerCornerOverlay(
    season: ComposerSeason,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val cornerRadius = minOf(w * 0.34f, h * 1.15f).coerceAtLeast(60f)
        val glowCenter = Offset(w, 0f)

        val glowColor = when (season) {
            ComposerSeason.SPRING -> if (isDark) Color(0x28F4A6B8) else Color(0x30F29BB0)
            ComposerSeason.SUMMER -> if (isDark) Color(0x2467B8C8) else Color(0x2A6CBFD4)
            ComposerSeason.AUTUMN -> if (isDark) Color(0x26D8934A) else Color(0x2EE09A48)
            ComposerSeason.WINTER -> if (isDark) Color(0x28A7CBE8) else Color(0x36A4CBEB)
        }
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(glowColor, Color.Transparent),
                center = glowCenter,
                radius = cornerRadius
            ),
            radius = cornerRadius,
            center = glowCenter
        )

        when (season) {
            ComposerSeason.WINTER -> drawFrostCrystals(w, h, isDark)
            ComposerSeason.SPRING -> drawCornerPetals(w, h, isDark)
            ComposerSeason.SUMMER -> drawCornerDroplets(w, h, isDark)
            ComposerSeason.AUTUMN -> drawCornerAutumnLeaves(w, h, isDark)
        }
    }
}

private fun DrawScope.drawSpringPetal(
    x: Float,
    y: Float,
    sz: Float,
    t: Float,
    p: SeasonalParticle,
    isDark: Boolean,
    alphaFactor: Float
) {
    val palette = if (isDark) {
        listOf(Color(0xFFF6B5C6), Color(0xFFFAD2DC), Color(0xFFEFA0B5))
    } else {
        listOf(Color(0xFFE988A2), Color(0xFFF3AFC1), Color(0xFFD96D8B))
    }
    val color = palette[p.variant % palette.size].copy(alpha = (0.72f * alphaFactor).coerceIn(0f, 1f))
    val angle = (t * 210f + p.phase * 57f) % 360f
    rotate(degrees = angle, pivot = Offset(x, y)) {
        drawOval(
            color = color,
            topLeft = Offset(x - sz * 0.85f, y - sz * 0.45f),
            size = Size(sz * 1.7f, sz * 0.9f)
        )
    }
}

private fun DrawScope.drawSummerRaindrop(
    x: Float,
    y: Float,
    sz: Float,
    isDark: Boolean,
    alphaFactor: Float
) {
    val color = (if (isDark) Color(0xFF8CD3E6) else Color(0xFF4A9AB5))
        .copy(alpha = (0.58f * alphaFactor).coerceIn(0f, 1f))
    val len = sz * 2.5f
    drawLine(
        color = color,
        start = Offset(x + len * 0.22f, y - len * 0.5f),
        end = Offset(x - len * 0.22f, y + len * 0.5f),
        strokeWidth = 1.15.dp.toPx(),
        cap = StrokeCap.Round
    )
}

private fun DrawScope.drawAutumnLeaf(
    x: Float,
    y: Float,
    sz: Float,
    t: Float,
    p: SeasonalParticle,
    isDark: Boolean,
    alphaFactor: Float
) {
    val palette = if (isDark) {
        listOf(Color(0xFFE5A952), Color(0xFFD97254), Color(0xFFCFA049))
    } else {
        listOf(Color(0xFFD4882A), Color(0xFFC5543A), Color(0xFFDF9E3B))
    }
    val color = palette[p.variant % palette.size].copy(alpha = (0.78f * alphaFactor).coerceIn(0f, 1f))
    val angle = (t * 250f + p.phase * 64f) % 360f
    rotate(degrees = angle, pivot = Offset(x, y)) {
        val leafPath = Path().apply {
            moveTo(x, y - sz)
            quadraticTo(x + sz * 0.9f, y, x, y + sz)
            quadraticTo(x - sz * 0.9f, y, x, y - sz)
            close()
        }
        drawPath(leafPath, color = color)
    }
}

private fun DrawScope.drawWinterSnowflake(
    x: Float,
    y: Float,
    sz: Float,
    isDark: Boolean,
    alphaFactor: Float
) {
    val color = (if (isDark) Color(0xFFDCECFB) else Color(0xFF7CAFD8))
        .copy(alpha = (0.65f * alphaFactor).coerceIn(0f, 1f))
    drawCircle(color = color, radius = sz * 0.52f, center = Offset(x, y))
}

private fun DrawScope.drawSnowdriftRidge(w: Float, h: Float, isDark: Boolean) {
    val inset = 18.dp.toPx()
    val startX = inset
    val endX = (w - inset).coerceAtLeast(startX + 10f)
    val baseY = h
    val path = Path().apply {
        moveTo(startX, baseY)
        val steps = 28
        for (i in 0..steps) {
            val frac = i.toFloat() / steps
            val x = startX + (endX - startX) * frac
            val edgeTaper = sin(frac * PI).toFloat().coerceAtLeast(0f)
            val bump = (
                sin(frac * PI * 7.0) * 0.45 +
                    cos(frac * PI * 13.0 + 0.8) * 0.35 +
                    sin(frac * PI * 21.0 + 1.5) * 0.20
                ).toFloat()
            val ridgeHeight = (2.8.dp.toPx() + bump * 1.8.dp.toPx()) * edgeTaper
            lineTo(x, (baseY - ridgeHeight).coerceAtLeast(0f))
        }
        lineTo(endX, baseY)
        close()
    }
    val fill = if (isDark) Color(0x42C8E2F8) else Color(0x529BC5E8)
    val rim = if (isDark) Color(0x70E6F3FF) else Color(0x787FB0DC)
    drawPath(path, color = fill)
    drawPath(path, color = rim, style = Stroke(width = 1.dp.toPx()))
}

private fun DrawScope.drawSpringPetalRim(w: Float, h: Float, isDark: Boolean) {
    val inset = 22.dp.toPx()
    val span = (w - inset * 2).coerceAtLeast(20f)
    val baseY = h - 1.5.dp.toPx()
    val rimColor = if (isDark) Color(0x45F6B5C6) else Color(0x4AE988A2)
    drawLine(
        brush = Brush.horizontalGradient(listOf(Color.Transparent, rimColor, rimColor, Color.Transparent)),
        start = Offset(inset, baseY),
        end = Offset(w - inset, baseY),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round
    )
    // Resting fallen petals perched along the top edge
    val spots = listOf(0.08f, 0.21f, 0.37f, 0.54f, 0.71f, 0.86f)
    spots.forEachIndexed { idx, f ->
        val x = inset + span * f
        val col = (if (idx % 2 == 0) Color(0xFFE988A2) else Color(0xFFF3B3C5))
            .copy(alpha = if (isDark) 0.55f else 0.65f)
        rotate(degrees = if (idx % 2 == 0) -14f else 18f, pivot = Offset(x, baseY - 1.5.dp.toPx())) {
            drawOval(
                color = col,
                topLeft = Offset(x - 4.dp.toPx(), baseY - 3.dp.toPx()),
                size = Size(8.dp.toPx(), 3.6.dp.toPx())
            )
        }
    }
}

private fun DrawScope.drawSummerRippleRim(w: Float, h: Float, progress: Float, isDark: Boolean) {
    val inset = 20.dp.toPx()
    val span = (w - inset * 2).coerceAtLeast(20f)
    val baseY = h - 1.5.dp.toPx()
    val mistColor = if (isDark) Color(0x3E7CCAE0) else Color(0x425AA8C2)
    drawLine(
        brush = Brush.horizontalGradient(listOf(Color.Transparent, mistColor, mistColor, Color.Transparent)),
        start = Offset(inset, baseY),
        end = Offset(w - inset, baseY),
        strokeWidth = 2.2.dp.toPx(),
        cap = StrokeCap.Round
    )
    val rippleCenters = listOf(0.16f, 0.42f, 0.68f, 0.84f)
    rippleCenters.forEachIndexed { idx, f ->
        val local = (progress + idx * 0.25f) % 1f
        val rx = (3f + local * 12f).dp.toPx()
        val alpha = (1f - local) * (if (isDark) 0.48f else 0.55f)
        val cx = inset + span * f
        drawOval(
            color = (if (isDark) Color(0xFF9CDCEE) else Color(0xFF4A9AB5)).copy(alpha = alpha),
            topLeft = Offset(cx - rx, baseY - 2.2.dp.toPx()),
            size = Size(rx * 2f, 3.2.dp.toPx()),
            style = Stroke(width = 0.9.dp.toPx())
        )
    }
}

private fun DrawScope.drawAutumnLeafRim(w: Float, h: Float, isDark: Boolean) {
    val inset = 20.dp.toPx()
    val span = (w - inset * 2).coerceAtLeast(20f)
    val baseY = h - 1.5.dp.toPx()
    val rimColor = if (isDark) Color(0x45DFA34E) else Color(0x48D4882A)
    drawLine(
        brush = Brush.horizontalGradient(listOf(Color.Transparent, rimColor, rimColor, Color.Transparent)),
        start = Offset(inset, baseY),
        end = Offset(w - inset, baseY),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round
    )
    val spots = listOf(0.10f, 0.27f, 0.48f, 0.66f, 0.82f)
    spots.forEachIndexed { idx, f ->
        val x = inset + span * f
        val col = (if (idx % 2 == 0) Color(0xFFD4882A) else Color(0xFFC5543A))
            .copy(alpha = if (isDark) 0.55f else 0.65f)
        rotate(degrees = if (idx % 2 == 0) 15f else -20f, pivot = Offset(x, baseY - 1.5.dp.toPx())) {
            val sz = 4.5.dp.toPx()
            val leaf = Path().apply {
                moveTo(x - sz, baseY - 1.5.dp.toPx())
                quadraticTo(x, baseY - 4.2.dp.toPx(), x + sz, baseY - 1.5.dp.toPx())
                quadraticTo(x, baseY + 1.dp.toPx(), x - sz, baseY - 1.5.dp.toPx())
                close()
            }
            drawPath(leaf, color = col)
        }
    }
}

private fun DrawScope.drawFrostCrystals(w: Float, h: Float, isDark: Boolean) {
    val stroke = (if (isDark) Color(0x38D4ECFF) else Color(0x447AAED9))
    val branches = listOf(
        Offset(w - 14.dp.toPx(), 6.dp.toPx()) to Offset(w - 42.dp.toPx(), 26.dp.toPx()),
        Offset(w - 6.dp.toPx(), 18.dp.toPx()) to Offset(w - 30.dp.toPx(), 48.dp.toPx()),
        Offset(w - 34.dp.toPx(), 4.dp.toPx()) to Offset(w - 58.dp.toPx(), 18.dp.toPx()),
        Offset(w - 22.dp.toPx(), 12.dp.toPx()) to Offset(w - 18.dp.toPx(), 34.dp.toPx())
    )
    branches.forEach { (start, end) ->
        drawLine(stroke, start, end, strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round)
        val mid = Offset((start.x + end.x) / 2f, (start.y + end.y) / 2f)
        drawLine(stroke, mid, Offset(mid.x - 6.dp.toPx(), mid.y - 4.dp.toPx()), strokeWidth = 0.8.dp.toPx())
        drawLine(stroke, mid, Offset(mid.x + 2.dp.toPx(), mid.y + 7.dp.toPx()), strokeWidth = 0.8.dp.toPx())
    }
    // Delicate frost dots near right edge
    listOf(
        Offset(w - 18.dp.toPx(), h * 0.25f),
        Offset(w - 36.dp.toPx(), h * 0.18f),
        Offset(w - 12.dp.toPx(), h * 0.52f),
        Offset(w - 48.dp.toPx(), h * 0.12f)
    ).forEach { pt ->
        drawCircle(stroke, radius = 1.4.dp.toPx(), center = pt)
    }
}

private fun DrawScope.drawCornerPetals(w: Float, h: Float, isDark: Boolean) {
    val col = (if (isDark) Color(0x38F4A6B8) else Color(0x42E6819D))
    val pts = listOf(
        Triple(w - 20.dp.toPx(), 14.dp.toPx(), -22f),
        Triple(w - 40.dp.toPx(), 10.dp.toPx(), 18f),
        Triple(w - 14.dp.toPx(), 34.dp.toPx(), 40f),
        Triple(w - 32.dp.toPx(), 28.dp.toPx(), -10f)
    )
    pts.forEach { (cx, cy, deg) ->
        rotate(deg, Offset(cx, cy)) {
            drawOval(col, Offset(cx - 5.dp.toPx(), cy - 2.6.dp.toPx()), Size(10.dp.toPx(), 5.2.dp.toPx()))
        }
    }
}

private fun DrawScope.drawCornerDroplets(w: Float, h: Float, isDark: Boolean) {
    val col = (if (isDark) Color(0x3688D1E6) else Color(0x4054A2BE))
    listOf(
        Triple(w - 18.dp.toPx(), 16.dp.toPx(), 3.2.dp.toPx()),
        Triple(w - 36.dp.toPx(), 11.dp.toPx(), 2.2.dp.toPx()),
        Triple(w - 14.dp.toPx(), 36.dp.toPx(), 2.6.dp.toPx()),
        Triple(w - 46.dp.toPx(), 22.dp.toPx(), 1.8.dp.toPx())
    ).forEach { (cx, cy, r) ->
        drawCircle(col, radius = r, center = Offset(cx, cy), style = Stroke(width = 1.dp.toPx()))
    }
}

private fun DrawScope.drawCornerAutumnLeaves(w: Float, h: Float, isDark: Boolean) {
    val col1 = (if (isDark) Color(0x3AE2A44D) else Color(0x44D4882A))
    val col2 = (if (isDark) Color(0x36D46C52) else Color(0x3EC5543A))
    val pts = listOf(
        Triple(w - 22.dp.toPx(), 16.dp.toPx(), -25f),
        Triple(w - 42.dp.toPx(), 12.dp.toPx(), 22f),
        Triple(w - 16.dp.toPx(), 36.dp.toPx(), 38f)
    )
    pts.forEachIndexed { idx, (cx, cy, deg) ->
        val sz = 5.5.dp.toPx()
        rotate(deg, Offset(cx, cy)) {
            val leaf = Path().apply {
                moveTo(cx, cy - sz)
                quadraticTo(cx + sz * 0.85f, cy, cx, cy + sz)
                quadraticTo(cx - sz * 0.85f, cy, cx, cy - sz)
                close()
            }
            drawPath(leaf, color = if (idx % 2 == 0) col1 else col2)
        }
    }
}
