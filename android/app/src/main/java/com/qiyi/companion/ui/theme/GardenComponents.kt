package com.qiyi.companion.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qiyi.companion.data.media.AvatarImageHelper
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Authentic iOS-style continuous curvature squircle (G2 smooth corner transitions).
 * Eliminates the abrupt line-to-arc kink of standard RoundedCornerShape.
 */
@Immutable
data class IosSquircleShape(
    val cornerRadius: Dp = 22.dp,
    val smoothing: Float = 0.6f
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return Outline.Generic(Path())

        val r = with(density) { cornerRadius.toPx() }.coerceAtMost(minOf(w, h) / 2f)
        // Extended tangent length for smooth iOS continuous curvature
        val ext = (r * (1f + 0.52f * smoothing)).coerceAtMost(minOf(w, h) / 2f)
        val c1 = ext * 0.42f
        val c2 = r * 0.14f

        val path = Path().apply {
            // Start top edge after top-left continuous curve
            moveTo(ext, 0f)
            // Top edge -> Top-right continuous corner
            lineTo(w - ext, 0f)
            cubicTo(w - c1, 0f, w, c2, w, ext)
            // Right edge -> Bottom-right continuous corner
            lineTo(w, h - ext)
            cubicTo(w, h - c1, w - c2, h, w - ext, h)
            // Bottom edge -> Bottom-left continuous corner
            lineTo(ext, h)
            cubicTo(c1, h, 0f, h - c2, 0f, h - ext)
            // Left edge -> Top-left continuous corner
            lineTo(0f, ext)
            cubicTo(0f, c1, c2, 0f, ext, 0f)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * iOS 26-inspired Liquid Glass container with droplet press-squash & viscous drag follow:
 * - Pressing & holding squashes vertically (scaleY ~ 0.80) and widens horizontally (scaleX ~ 1.11)
 * - Dragging slightly while held produces a subtle viscous liquid follow with elastic spring rebound
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(999.dp),
    tinted: Boolean = false,
    accentColor: Color? = null,
    elevation: Dp = 3.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val garden = LocalGardenColors.current
    val isDark = garden.paper.luminance() < 0.35f
    val density = LocalDensity.current

    var isPressed by remember { mutableStateOf(false) }
    var dragDx by remember { mutableFloatStateOf(0f) }
    var dragDy by remember { mutableFloatStateOf(0f) }

    val scaleX by animateFloatAsState(
        targetValue = if (isPressed) 1.11f else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = Spring.StiffnessMedium),
        label = "lg_surface_sx"
    )
    val scaleY by animateFloatAsState(
        targetValue = if (isPressed) 0.80f else 1f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = Spring.StiffnessMedium),
        label = "lg_surface_sy"
    )
    val transX by animateFloatAsState(
        targetValue = if (isPressed) dragDx else 0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
        label = "lg_surface_tx"
    )
    val transY by animateFloatAsState(
        targetValue = if (isPressed) dragDy else 0f,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
        label = "lg_surface_ty"
    )
    val pressGlow by animateFloatAsState(
        targetValue = if (isPressed) 1f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "lg_surface_glow"
    )

    val topFill = when {
        tinted -> (accentColor ?: garden.bamboo).copy(alpha = if (isDark) 0.88f else 0.90f)
        isDark -> garden.paperCard.copy(alpha = 0.72f)
        else -> Color.White.copy(alpha = 0.76f)
    }
    val midFill = when {
        tinted -> (accentColor ?: garden.bambooDark).copy(alpha = if (isDark) 0.76f else 0.82f)
        isDark -> garden.paper.copy(alpha = 0.52f)
        else -> garden.paperCard.copy(alpha = 0.56f)
    }
    val bottomFill = when {
        tinted -> (accentColor ?: garden.bamboo).copy(alpha = if (isDark) 0.84f else 0.88f)
        isDark -> garden.paperCard.copy(alpha = 0.64f)
        else -> garden.paperDeep.copy(alpha = 0.44f)
    }

    val specularTop = when {
        tinted -> Color.White.copy(alpha = if (isDark) 0.38f else 0.52f)
        isDark -> Color(0xFFDCEEE8).copy(alpha = 0.30f + pressGlow * 0.22f)
        else -> Color.White.copy(alpha = 0.95f)
    }
    val specularBottom = when {
        tinted -> garden.gold.copy(alpha = 0.42f)
        isDark -> garden.gold.copy(alpha = 0.18f + pressGlow * 0.22f)
        else -> garden.line.copy(alpha = 0.48f)
    }

    val currentOnClick = rememberUpdatedState(onClick)
    val interactiveMod = if (onClick != null) {
        val maxDxPx = with(density) { 7.dp.toPx() }
        val maxDyPx = with(density) { 4.dp.toPx() }
        val slopPx = with(density) { 28.dp.toPx() }
        val hitPadPx = with(density) { 24.dp.toPx() }
        Modifier
            .semantics {
                role = Role.Button
                this.onClick {
                    currentOnClick.value?.invoke()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    dragDx = 0f
                    dragDy = 0f
                    var releasedInside = true
                    var maxDist = 0f

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                        if (change == null) break
                        if (change.changedToUpIgnoreConsumed()) {
                            val px = change.position.x
                            val py = change.position.y
                            releasedInside = px in -hitPadPx..(size.width + hitPadPx) &&
                                py in -hitPadPx..(size.height + hitPadPx)
                            break
                        }
                        if (!change.pressed) {
                            releasedInside = false
                            break
                        }
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        maxDist = maxOf(maxDist, hypot(dx, dy))
                        dragDx = (dx * 0.22f).coerceIn(-maxDxPx, maxDxPx)
                        dragDy = (dy * 0.16f).coerceIn(-maxDyPx, maxDyPx)
                    }

                    isPressed = false
                    dragDx = 0f
                    dragDy = 0f
                    if (releasedInside && maxDist <= slopPx) {
                        currentOnClick.value?.invoke()
                    }
                }
            }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                this.scaleX = scaleX
                this.scaleY = scaleY
                translationX = transX
                translationY = transY
            }
            .shadow(
                elevation = elevation + (pressGlow * 2f).dp,
                shape = shape,
                ambientColor = if (isDark) Color.Black.copy(alpha = 0.45f) else garden.ink.copy(alpha = 0.14f),
                spotColor = if (isDark) Color.Black.copy(alpha = 0.55f) else garden.ink.copy(alpha = 0.18f)
            )
            .clip(shape)
            .background(
                brush = Brush.verticalGradient(
                    0.0f to topFill,
                    0.52f to midFill,
                    1.0f to bottomFill
                )
            )
            .drawWithContent {
                drawContent()
                // Glossy top-half liquid meniscus reflection
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to Color.White.copy(alpha = (if (tinted) 0.22f else if (isDark) 0.08f else 0.34f) + pressGlow * 0.18f),
                        0.45f to Color.Transparent
                    ),
                    size = Size(size.width, size.height * 0.55f)
                )
            }
            .border(
                width = (1f + pressGlow * 0.25f).dp,
                brush = Brush.linearGradient(
                    colors = listOf(specularTop, Color.Transparent, specularBottom),
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                ),
                shape = shape
            )
            .then(interactiveMod),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Hybrid Scheme A + D Liquid Glass Segmented Selector:
 * - Scheme A: Volume-conserving dual-spring Head/Tail stretch + vertical press squash.
 * - Scheme D: Morphs on press/drag into a translucent optical droplet lens floating above the track,
 *   magnifying the characters beneath (1.20x) with specular rim highlights, then condensing back into jade.
 */
@Composable
fun LiquidGlassSegmentedControl(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    icons: List<ImageVector?>? = null,
    height: Dp = 38.dp,
    fontSize: TextUnit = 12.5.sp
) {
    if (labels.isEmpty()) return
    val garden = LocalGardenColors.current
    val isDark = garden.paper.luminance() < 0.35f
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val pillShape = RoundedCornerShape(999.dp)

    var isInteracting by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf<Float?>(null) }

    val maxIndexFloat = (labels.size - 1).coerceAtLeast(0).toFloat()
    val targetFraction = (dragFraction ?: selectedIndex.coerceIn(0, labels.lastIndex).toFloat())
        .coerceIn(0f, maxIndexFloat)

    // Scheme A Dual Springs: fast leading head + viscous lagging tail -> natural liquid stretch!
    val headFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(
            dampingRatio = if (isInteracting) 0.80f else 0.68f,
            stiffness = if (isInteracting) 760f else 380f
        ),
        label = "lg_head"
    )
    val tailFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(
            dampingRatio = 0.70f,
            stiffness = 175f
        ),
        label = "lg_tail"
    )

    val pressBulge by animateFloatAsState(
        targetValue = if (isInteracting) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.54f, stiffness = 420f),
        label = "lg_bulge"
    )
    val glassBlend by animateFloatAsState(
        targetValue = if (isInteracting) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.76f, stiffness = 360f),
        label = "lg_glass"
    )

    val trackTop = if (isDark) garden.paperCard.copy(alpha = 0.66f) else Color.White.copy(alpha = 0.56f)
    val trackBottom = if (isDark) garden.paper.copy(alpha = 0.72f) else garden.paperDeep.copy(alpha = 0.62f)
    val trackBorderTop = if (isDark) Color(0xFFD6ECE6).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.92f)
    val trackBorderBottom = if (isDark) Color.Black.copy(alpha = 0.35f) else garden.line.copy(alpha = 0.45f)

    Box(
        modifier = modifier
            .height(height)
            .shadow(
                elevation = 2.dp,
                shape = pillShape,
                ambientColor = garden.ink.copy(alpha = if (isDark) 0.4f else 0.10f),
                spotColor = garden.ink.copy(alpha = if (isDark) 0.45f else 0.14f)
            )
            .clip(pillShape)
            .background(
                brush = Brush.verticalGradient(listOf(trackTop, trackBottom))
            )
            .border(
                width = 0.9.dp,
                brush = Brush.linearGradient(
                    colors = listOf(trackBorderTop, Color.Transparent, trackBorderBottom),
                    start = Offset(0f, 0f),
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                ),
                shape = pillShape
            )
            .padding(3.dp)
    ) {
        val currentOnSelect = rememberUpdatedState(onSelect)
        val currentHeadFraction = rememberUpdatedState(headFraction)

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(labels.size) {
                    val slopPx = with(density) { 6.dp.toPx() }
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val trackW = size.width.toFloat().coerceAtLeast(1f)
                        val segW = trackW / labels.size
                        val curHead = currentHeadFraction.value
                        val thumbCenterPx = (curHead + 0.5f) * segW
                        val grabOffsetPx = if (abs(down.position.x - thumbCenterPx) <= segW * 0.65f) {
                            down.position.x - curHead * segW
                        } else {
                            segW * 0.5f
                        }

                        isInteracting = true
                        var currentSlot = (down.position.x / segW).toInt().coerceIn(0, labels.lastIndex)
                        dragFraction = ((down.position.x - grabOffsetPx) / segW).coerceIn(0f, maxIndexFloat)
                        var dragged = false
                        var cancelled = false

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null) break
                            if (change.changedToUpIgnoreConsumed()) break
                            if (!change.pressed) {
                                cancelled = true
                                break
                            }
                            if (abs(change.position.x - down.position.x) > slopPx) {
                                dragged = true
                                change.consume()
                            }
                            val nextFrac = ((change.position.x - grabOffsetPx) / segW).coerceIn(0f, maxIndexFloat)
                            dragFraction = nextFrac
                            val hoverSlot = (nextFrac + 0.5f).toInt().coerceIn(0, labels.lastIndex)
                            if (hoverSlot != currentSlot) {
                                currentSlot = hoverSlot
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }

                        if (!cancelled) {
                            val finalIdx = if (dragged) {
                                ((dragFraction ?: curHead) + 0.5f).toInt().coerceIn(0, labels.lastIndex)
                            } else {
                                (down.position.x / segW).toInt().coerceIn(0, labels.lastIndex)
                            }
                            currentOnSelect.value(finalIdx)
                        }
                        isInteracting = false
                        dragFraction = null
                    }
                }
        ) {
            if (maxWidth <= 0.dp) return@BoxWithConstraints

            val trackWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val segWidthPx = trackWidthPx / labels.size

            // Scheme A: stretched liquid capsule spanning from tail to head + press bulge
            val rawLeftPx = minOf(headFraction, tailFraction) * segWidthPx
            val rawRightPx = (maxOf(headFraction, tailFraction) + 1f) * segWidthPx
            val baseSpanPx = (rawRightPx - rawLeftPx).coerceAtLeast(segWidthPx)
            val stretchRatio = ((baseSpanPx - segWidthPx) / segWidthPx.coerceAtLeast(1f)).coerceIn(0f, 1.5f)

            val extraWidthPx = segWidthPx * 0.16f * pressBulge
            val dropletWidthPx = (baseSpanPx + extraWidthPx).coerceIn(segWidthPx * 0.85f, trackWidthPx)
            val dropletLeftPx = (rawLeftPx - extraWidthPx * 0.5f)
                .coerceIn(0f, (trackWidthPx - dropletWidthPx).coerceAtLeast(0f))
            val dropletWidthDp = with(density) { dropletWidthPx.toDp() }

            val targetScaleY = ((if (isInteracting) 0.80f else 1f) - stretchRatio * 0.13f).coerceIn(0.70f, 1f)
            val dropletScaleY by animateFloatAsState(
                targetValue = targetScaleY,
                animationSpec = spring(dampingRatio = 0.54f, stiffness = 420f),
                label = "lg_scaleY"
            )

            // Resting jade colors vs Pressed crystal liquid glass colors (Scheme D)
            val jadeTop = if (isDark) Color(0xFF2E6E58).copy(alpha = 0.90f) else garden.bamboo.copy(alpha = 0.88f)
            val jadeMid = if (isDark) Color(0xFF245947).copy(alpha = 0.95f) else garden.bamboo.copy(alpha = 0.95f)
            val jadeBot = if (isDark) Color(0xFF1A4235).copy(alpha = 0.95f) else garden.bambooDark.copy(alpha = 0.93f)

            val glassTop = if (isDark) Color(0xFFBFECE0).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.44f)
            val glassMid = if (isDark) Color(0xFF4B8E76).copy(alpha = 0.16f) else garden.bambooSoft.copy(alpha = 0.24f)
            val glassBot = if (isDark) Color(0xFF1A4235).copy(alpha = 0.26f) else Color.White.copy(alpha = 0.22f)

            val thumbTop = lerp(jadeTop, glassTop, glassBlend)
            val thumbMid = lerp(jadeMid, glassMid, glassBlend)
            val thumbBot = lerp(jadeBot, glassBot, glassBlend)

            val activeFg = if (isDark) Color(0xFFF3F8F5) else garden.paperCard
            val lensInk = if (isDark) Color(0xFFEAFBF4) else garden.bambooDark
            val insideTextColor = lerp(activeFg, lensInk, glassBlend)

            val dropletCenterIdx = (dropletLeftPx + dropletWidthPx * 0.5f) / segWidthPx - 0.5f

            // Layer 1: Base Track Labels
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                labels.forEachIndexed { index, label ->
                    val icon = icons?.getOrNull(index)
                    val dist = abs(index - dropletCenterIdx)
                    val coverFactor = (1f - (dist / 0.65f)).coerceIn(0f, 1f)
                    val baseAlpha = (1f - 0.88f * coverFactor).coerceIn(0.08f, 1f)
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .alpha(baseAlpha)
                            .semantics {
                                selected = index == selectedIndex
                                onClick {
                                    currentOnSelect.value(index)
                                    true
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (icon != null) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = garden.muted,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            text = label,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Medium,
                            fontSize = fontSize,
                            color = garden.muted,
                            maxLines = 1
                        )
                    }
                }
            }

            // Layer 2: Floating Hybrid A+D Liquid Droplet + Clipped Optical Magnified Text Layer
            val trackMaxWidthDp = this@BoxWithConstraints.maxWidth
            val dropletCenterInRowPx = dropletLeftPx + dropletWidthPx * 0.5f
            val mag = 1f + 0.20f * glassBlend
            val magTranslateX = dropletWidthPx * 0.5f - dropletCenterInRowPx * mag
            val borderTopAlpha = if (isDark) (0.42f + 0.34f * glassBlend) else (0.62f + 0.35f * glassBlend)
            val borderBotAlpha = 0.45f + 0.35f * glassBlend

            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = dropletLeftPx
                        this.scaleY = dropletScaleY
                    }
                    .width(dropletWidthDp)
                    .fillMaxHeight()
                    .shadow(
                        elevation = (4f + 4f * glassBlend).dp,
                        shape = pillShape,
                        ambientColor = garden.bambooDark.copy(alpha = 0.28f),
                        spotColor = garden.bambooDark.copy(alpha = 0.38f)
                    )
                    .clip(pillShape)
                    .background(
                        brush = Brush.verticalGradient(
                            0.0f to thumbTop,
                            0.48f to thumbMid,
                            1.0f to thumbBot
                        )
                    )
                    .drawWithContent {
                        drawContent()
                        // Specular curved liquid meniscus highlight inside the droplet
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.White.copy(alpha = (if (isDark) 0.26f else 0.38f) + 0.26f * glassBlend),
                                0.62f to Color.Transparent
                            ),
                            topLeft = Offset(2.dp.toPx(), 1.dp.toPx()),
                            size = Size(
                                (size.width - 4.dp.toPx()).coerceAtLeast(0f),
                                size.height * 0.52f
                            ),
                            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                        )
                        // Luminous gold bottom caustic refraction rim
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    garden.gold.copy(alpha = 0.42f + 0.38f * glassBlend),
                                    Color.Transparent
                                )
                            ),
                            topLeft = Offset(size.width * 0.14f, size.height - 2.2.dp.toPx()),
                            size = Size(size.width * 0.72f, 1.3.dp.toPx()),
                            cornerRadius = CornerRadius(2f, 2f)
                        )
                    }
                    .border(
                        width = (0.9f + 0.4f * glassBlend).dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = borderTopAlpha),
                                Color.White.copy(alpha = 0.14f + 0.20f * glassBlend),
                                garden.gold.copy(alpha = borderBotAlpha)
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY)
                        ),
                        shape = pillShape
                    ),
                contentAlignment = Alignment.CenterStart
            ) {
                // Clipped synchronized full-width text row magnified optically under the water droplet
                Row(
                    modifier = Modifier
                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
                        .width(trackMaxWidthDp)
                        .fillMaxHeight()
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            translationX = magTranslateX
                            scaleX = mag
                            scaleY = mag / dropletScaleY.coerceAtLeast(0.68f)
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    labels.forEachIndexed { index, label ->
                        val icon = icons?.getOrNull(index)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (icon != null) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = insideTextColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                text = label,
                                fontFamily = FontFamily.Serif,
                                fontWeight = FontWeight.Bold,
                                fontSize = fontSize,
                                color = insideTextColor,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * iOS continuous-squircle avatar supporting local uploaded images, emojis, and serif initials.
 */
@Composable
fun GardenSealAvatar(
    label: String,
    size: Dp = 32.dp,
    isUser: Boolean = false
) {
    val garden = LocalGardenColors.current
    val cachedBitmap = remember(label) {
        if (AvatarImageHelper.isImageAvatar(label)) AvatarImageHelper.getCachedAvatarBitmap(label) else null
    }
    val imageBitmap by produceState(initialValue = cachedBitmap, key1 = label) {
        if (value == null && AvatarImageHelper.isImageAvatar(label)) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                AvatarImageHelper.decodeAvatarBitmap(label)
            }
        }
    }
    val text = if (AvatarImageHelper.isImageAvatar(label)) {
        if (isUser) "我" else "望"
    } else {
        label.trim().ifEmpty { if (isUser) "我" else "望" }.take(2)
    }

    val avatarShape = remember(size) { IosSquircleShape(cornerRadius = size * 0.28f) }
    Box(
        modifier = Modifier
            .size(size)
            .clip(avatarShape)
            .background(if (isUser) garden.bambooSoft else garden.paperTint)
            .border(
                width = 0.8.dp,
                color = if (isUser) garden.lineStrong.copy(alpha = 0.55f) else garden.gold.copy(alpha = 0.45f),
                shape = avatarShape
            ),
        contentAlignment = Alignment.Center
    ) {
        val resolvedBitmap = imageBitmap
        if (resolvedBitmap != null) {
            Image(
                bitmap = resolvedBitmap,
                contentDescription = "头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val isDark = garden.paper.luminance() < 0.35f
            Text(
                text = text,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                fontSize = if (size >= 44.dp) 18.sp else 13.sp,
                color = if (isUser && !isDark) garden.bambooDark else garden.ink
            )
        }
    }
}

/**
 * Liquid-glass inspired smooth pill button with subtle specular highlight.
 */
@Composable
fun GardenWindowButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    val isDark = garden.paper.luminance() < 0.35f
    val topColor = when {
        primary && isDark -> Color(0xFF2E6E58)
        primary -> garden.bamboo
        isDark -> garden.paperCard
        else -> Color.White.copy(alpha = 0.84f)
    }
    val bottomColor = when {
        primary && isDark -> Color(0xFF1A4235)
        primary -> garden.bambooDark
        else -> garden.paper
    }
    val fg = when {
        primary && isDark -> Color(0xFFF3F8F5)
        primary -> garden.paperCard
        else -> garden.ink
    }
    val alpha = if (enabled) 1f else 0.46f
    val pillShape = RoundedCornerShape(999.dp)

    Surface(
        modifier = modifier
            .height(36.dp)
            .clip(pillShape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = pillShape,
        color = Color.Transparent,
        shadowElevation = if (enabled && primary) 2.5.dp else 0.5.dp,
        border = BorderStroke(
            width = 0.85.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    (if (primary) Color.White.copy(alpha = 0.48f) else Color.White.copy(alpha = if (isDark) 0.22f else 0.9f)),
                    (if (primary) garden.gold.copy(alpha = 0.5f) else garden.line.copy(alpha = 0.72f))
                )
            )
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(topColor.copy(alpha = alpha), bottomColor.copy(alpha = alpha))
                    )
                )
                .drawWithContent {
                    drawContent()
                    if (enabled) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to Color.White.copy(alpha = if (primary) 0.16f else if (isDark) 0.05f else 0.25f),
                                0.5f to Color.Transparent
                            ),
                            size = Size(size.width, size.height * 0.5f)
                        )
                    }
                }
                .padding(horizontal = 15.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                fontFamily = FontFamily.Serif,
                fontSize = 12.5.sp,
                letterSpacing = 0.5.sp,
                color = fg.copy(alpha = alpha),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

/**
 * Carved vermilion cinnabar liquid pill button with specular top highlight.
 */
@Composable
fun CinnabarPillButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    val alpha = if (enabled) 1f else 0.45f
    val pillShape = RoundedCornerShape(999.dp)
    Surface(
        modifier = modifier
            .height(38.dp)
            .clip(pillShape)
            .clickable(enabled = enabled, onClick = onClick),
        shape = pillShape,
        color = Color.Transparent,
        shadowElevation = if (enabled) 3.dp else 0.dp,
        border = BorderStroke(
            width = 0.9.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.42f * alpha),
                    garden.cinnabarDark.copy(alpha = 0.8f * alpha)
                )
            )
        )
    ) {
        Box(
            modifier = Modifier
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            garden.cinnabar.copy(alpha = alpha),
                            garden.cinnabarDark.copy(alpha = alpha)
                        )
                    )
                )
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.22f * alpha),
                            0.5f to Color.Transparent
                        ),
                        size = Size(size.width, size.height * 0.5f)
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.padding(PaddingValues(horizontal = 16.dp, vertical = 4.dp)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (icon != null) {
                    icon()
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = text,
                    fontFamily = FontFamily.Serif,
                    fontSize = 13.sp,
                    letterSpacing = 0.8.sp,
                    color = garden.paperCard.copy(alpha = alpha),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Small smooth pill badge.
 */
@Composable
fun GardenTagPill(
    text: String,
    accent: Color? = null,
    background: Color? = null
) {
    val garden = LocalGardenColors.current
    val fg = accent ?: garden.cinnabar
    val bg = background ?: garden.cinnabarSoft
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(0.6.dp, fg.copy(alpha = 0.35f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.5.dp)
        )
    }
}

/** Shared pill selector chip used across settings, chat, workshop, and library screens. */
@Composable
fun GardenChoiceChip(
    label: String,
    selected: Boolean,
    softStyle: Boolean = false,
    onClick: () -> Unit
) {
    val garden = LocalGardenColors.current
    val bg = when {
        !selected -> garden.paper
        softStyle -> garden.bambooSoft
        else -> garden.bamboo
    }
    val fg = when {
        !selected -> garden.ink
        softStyle -> garden.bamboo
        else -> garden.paperCard
    }
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(0.8.dp, if (selected) garden.bamboo else garden.lineSoft)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = if (selected && !softStyle) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.5.dp)
        )
    }
}

/** Shared confirmation AlertDialog for destructive and state-changing actions. */
@Composable
fun GardenConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "确认删除",
    dismissText: String = "取消",
    destructive: Boolean = true,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmText,
                    color = if (destructive) MaterialTheme.colorScheme.error else LocalGardenColors.current.bamboo
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(dismissText) }
        }
    )
}

/** Shared password input field with optional "clear saved key on save" checkbox. */
@Composable
fun GardenSecretKeyField(
    value: String,
    onValueChange: (String) -> Unit,
    hasSavedKey: Boolean,
    clearKey: Boolean,
    onClearKeyChange: (Boolean) -> Unit,
    labelWhenSaved: String,
    labelWhenEmpty: String,
    clearLabel: String,
    shape: RoundedCornerShape = RoundedCornerShape(14.dp)
) {
    val garden = LocalGardenColors.current
    OutlinedTextField(
        value = value,
        onValueChange = {
            onValueChange(it)
            if (it.isNotBlank()) onClearKeyChange(false)
        },
        label = { Text(if (hasSavedKey) labelWhenSaved else labelWhenEmpty) },
        visualTransformation = PasswordVisualTransformation(),
        singleLine = true,
        shape = shape,
        modifier = Modifier.fillMaxWidth()
    )
    if (hasSavedKey) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Checkbox(
                checked = clearKey,
                onCheckedChange = {
                    onClearKeyChange(it)
                    if (it) onValueChange("")
                }
            )
            Text(text = clearLabel, style = MaterialTheme.typography.bodySmall, color = garden.muted)
        }
    }
}

/** Shared rounded OutlinedTextField reducing multi-line form boilerplate. */
@Composable
fun GardenFormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 6,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    )
}
