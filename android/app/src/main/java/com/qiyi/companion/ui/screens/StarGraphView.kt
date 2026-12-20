package com.qiyi.companion.ui.screens

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.qiyi.companion.data.db.MemoryTripleEntity
import com.qiyi.companion.data.knowledge.StarEdge
import com.qiyi.companion.data.knowledge.StarGraphEngine
import com.qiyi.companion.data.knowledge.StarGraphModel
import com.qiyi.companion.data.knowledge.StarNode
import com.qiyi.companion.data.knowledge.StarNodeKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private val SkyTop = Color(0xFF080E1A)
private val SkyMid = Color(0xFF0F192D)
private val SkyBottom = Color(0xFF16243D)

private val StarGold = Color(0xFFF6CA6E)
private val StarJade = Color(0xFF5ED8AC)
private val StarSilver = Color(0xFFC8DAFA)

private val HudGlass = Color(0xCC0D1729)
private val HudBorder = Color(0x448AA8D6)
private val HudText = Color(0xFFEAF1FC)
private val HudMuted = Color(0xFF9EB3D4)

private fun starColorFor(kind: StarNodeKind): Color = when (kind) {
    StarNodeKind.ENTITY -> StarGold
    StarNodeKind.DOCUMENT -> StarJade
    StarNodeKind.MEMORY -> StarSilver
}

private data class BgStar(
    val nx: Float,
    val ny: Float,
    val radius: Float,
    val phase: Float,
    val baseAlpha: Float
)

@Composable
fun StarGraphCanvasPanel(
    model: StarGraphModel,
    triples: List<MemoryTripleEntity>,
    selectedFilter: StarNodeKind?,
    onSelectFilter: (StarNodeKind?) -> Unit,
    onAddTripleClick: (prefillSubject: String?) -> Unit,
    onDeleteTriple: (MemoryTripleEntity) -> Unit,
    onOpenDocumentChunks: (docId: String, title: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var scale by remember { mutableFloatStateOf(0.72f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var selectedNodeId by remember { mutableStateOf<String?>(null) }

    val nodeById = remember(model.nodes) { model.nodes.associateBy { it.id } }
    val tripleById = remember(triples) { triples.associateBy { it.id } }
    val selectedNode = selectedNodeId?.let { nodeById[it] }

    // Clear selection if node disappeared after filter or deletion
    LaunchedEffect(model.nodes) {
        if (selectedNodeId != null && !nodeById.containsKey(selectedNodeId)) {
            selectedNodeId = null
        }
    }

    val connectedEdges = remember(selectedNodeId, model.edges) {
        if (selectedNodeId == null) emptyList()
        else model.edges.filter { it.fromId == selectedNodeId || it.toId == selectedNodeId }
    }
    val neighborIds = remember(selectedNodeId, connectedEdges) {
        if (selectedNodeId == null) emptySet()
        else buildSet {
            add(selectedNodeId!!)
            connectedEdges.forEach {
                add(it.fromId)
                add(it.toId)
            }
        }
    }

    // Deterministic background micro-stars for deep starry-sky ambience
    val bgStars = remember {
        List(78) { i ->
            val seed1 = ((i * 73856093) xor 0x5F3759DF) and 0x7FFFFFFF
            val seed2 = ((i * 19349663) xor 0x1B873593) and 0x7FFFFFFF
            val seed3 = ((i * 83492791) xor 0x27D4EB2D) and 0x7FFFFFFF
            BgStar(
                nx = (seed1 % 1000) / 1000f,
                ny = (seed2 % 1000) / 1000f,
                radius = 0.8f + (seed3 % 18) / 10f,
                phase = (seed3 % 360) * (PI.toFloat() / 180f),
                baseAlpha = 0.18f + (seed1 % 45) / 100f
            )
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "starfield_twinkle")
    val twinklePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "twinkle_phase"
    )

    val titlePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            setShadowLayer(6f, 0f, 1.5f, android.graphics.Color.argb(220, 6, 10, 20))
        }
    }
    val edgePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            setShadowLayer(4f, 0f, 1f, android.graphics.Color.argb(210, 6, 10, 20))
        }
    }

    fun focusOnNode(node: StarNode, targetScale: Float = maxOf(scale, 1.45f)) {
        scale = targetScale.coerceIn(0.4f, 2.8f)
        offsetX = -node.x * scale
        offsetY = -node.y * scale - 48f
        selectedNodeId = node.id
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(SkyTop, SkyMid, SkyBottom)))
            .onSizeChanged { canvasSize = it }
    ) {
        // Interactive Starfield Canvas
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        val oldScale = scale
                        val newScale = (oldScale * zoom).coerceIn(0.38f, 3.0f)
                        val cx = canvasSize.width / 2f
                        val cy = canvasSize.height / 2f
                        val ratio = newScale / oldScale
                        // Keep zoom anchored around pinch centroid
                        offsetX = (offsetX + cx - centroid.x) * ratio - cx + centroid.x + pan.x
                        offsetY = (offsetY + cy - centroid.y) * ratio - cy + centroid.y + pan.y
                        scale = newScale
                    }
                }
                .pointerInput(model.nodes, scale, offsetX, offsetY, canvasSize) {
                    detectTapGestures(
                        onTap = { tap ->
                            val cx = canvasSize.width / 2f
                            val cy = canvasSize.height / 2f
                            val worldX = (tap.x - cx - offsetX) / scale
                            val worldY = (tap.y - cy - offsetY) / scale
                            val hitRadius = (36f / scale).coerceIn(18f, 68f)
                            val hit = StarGraphEngine.findNearestNode(
                                nodes = model.nodes,
                                worldX = worldX,
                                worldY = worldY,
                                hitRadiusWorld = hitRadius
                            )
                            selectedNodeId = hit?.id
                        },
                        onDoubleTap = { tap ->
                            val cx = canvasSize.width / 2f
                            val cy = canvasSize.height / 2f
                            if (scale < 1.25f) {
                                val worldX = (tap.x - cx - offsetX) / scale
                                val worldY = (tap.y - cy - offsetY) / scale
                                val newScale = 1.65f
                                scale = newScale
                                offsetX = -worldX * newScale
                                offsetY = -worldY * newScale
                            } else {
                                scale = 0.72f
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    )
                }
        ) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f

            // Subtle nebula glow washes
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x223E669E), Color.Transparent),
                    center = Offset(w * 0.28f, h * 0.30f),
                    radius = w * 0.58f
                ),
                radius = w * 0.58f,
                center = Offset(w * 0.28f, h * 0.30f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0x1C3B8B77), Color.Transparent),
                    center = Offset(w * 0.74f, h * 0.65f),
                    radius = w * 0.55f
                ),
                radius = w * 0.55f,
                center = Offset(w * 0.74f, h * 0.65f)
            )

            // 1. Background twinkling micro-stars (subtle parallax)
            val parallaxX = offsetX * 0.08f
            val parallaxY = offsetY * 0.08f
            for (s in bgStars) {
                val sx = ((s.nx * w + parallaxX) % w + w) % w
                val sy = ((s.ny * h + parallaxY) % h + h) % h
                val twinkle = 0.55f + 0.45f * sin(twinklePhase + s.phase)
                drawCircle(
                    color = Color(0xFFDDEAFF).copy(alpha = (s.baseAlpha * twinkle).coerceIn(0.05f, 0.75f)),
                    radius = s.radius,
                    center = Offset(sx, sy)
                )
            }

            fun toScreen(nx: Float, ny: Float): Offset =
                Offset(cx + offsetX + nx * scale, cy + offsetY + ny * scale)

            // 2. Constellation edges
            val edgeLabelAlpha = ((scale - 1.32f) / 0.35f).coerceIn(0f, 1f)
            val hasSelection = selectedNodeId != null

            for (edge in model.edges) {
                val from = nodeById[edge.fromId] ?: continue
                val to = nodeById[edge.toId] ?: continue
                val p1 = toScreen(from.x, from.y)
                val p2 = toScreen(to.x, to.y)

                val isHighlighted = hasSelection && (edge.fromId == selectedNodeId || edge.toId == selectedNodeId)
                val lineAlpha = when {
                    isHighlighted -> 0.78f
                    hasSelection -> 0.08f
                    scale < 0.85f -> 0.22f
                    else -> 0.34f
                }
                val lineColor = if (isHighlighted) StarGold else Color(0xFF8FB4E8)
                val strokeW = if (isHighlighted) 2.2f else (1.15f * sqrt(scale.coerceIn(0.5f, 2f)))

                drawLine(
                    color = lineColor.copy(alpha = lineAlpha),
                    start = p1,
                    end = p2,
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )

                // Edge label when zoomed in (or highlighted)
                val showEdgeText = (edgeLabelAlpha > 0.05f && !hasSelection) || (isHighlighted && scale >= 0.85f)
                if (showEdgeText && edge.label.isNotBlank()) {
                    val midX = (p1.x + p2.x) / 2f
                    val midY = (p1.y + p2.y) / 2f
                    if (midX in -80f..(w + 80f) && midY in -40f..(h + 40f)) {
                        val alphaInt = ((if (isHighlighted) 0.92f else edgeLabelAlpha * 0.78f) * 255f).toInt().coerceIn(0, 255)
                        edgePaint.textSize = (10.5f * density * (0.85f + (scale - 1f).coerceIn(0f, 0.5f) * 0.35f))
                        edgePaint.color = android.graphics.Color.argb(
                            alphaInt,
                            if (isHighlighted) 246 else 185,
                            if (isHighlighted) 216 else 210,
                            if (isHighlighted) 140 else 242
                        )
                        drawContext.canvas.nativeCanvas.drawText(edge.label, midX, midY - 4f, edgePaint)
                    }
                }
            }

            // 3. Stars (Nodes) + 3-level LOD labels
            val titleAlphaAll = ((scale - 0.80f) / 0.28f).coerceIn(0f, 1f)
            for ((idx, node) in model.nodes.withIndex()) {
                val pos = toScreen(node.x, node.y)
                if (pos.x < -120f || pos.x > w + 120f || pos.y < -120f || pos.y > h + 120f) continue

                val isSelected = node.id == selectedNodeId
                val isNeighbor = hasSelection && neighborIds.contains(node.id)
                val dimFactor = when {
                    !hasSelection -> 1f
                    isSelected -> 1f
                    isNeighbor -> 0.92f
                    else -> 0.18f
                }

                val baseColor = starColorFor(node.kind)
                val twinkle = 0.86f + 0.14f * sin(twinklePhase * 1.2f + idx * 0.73f)
                val coreRadius = (3.6f + min(node.degree, 8) * 0.95f) * sqrt(scale.coerceIn(0.42f, 2.2f))
                val haloRadius = coreRadius * (if (isSelected) 4.4f else 3.2f) * twinkle

                // Outer radial halo glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            baseColor.copy(alpha = (0.58f * dimFactor * twinkle).coerceIn(0f, 1f)),
                            baseColor.copy(alpha = (0.16f * dimFactor).coerceIn(0f, 1f)),
                            Color.Transparent
                        ),
                        center = pos,
                        radius = haloRadius.coerceAtLeast(6f)
                    ),
                    radius = haloRadius.coerceAtLeast(6f),
                    center = pos
                )

                // Star body
                drawCircle(
                    color = baseColor.copy(alpha = (0.95f * dimFactor).coerceIn(0f, 1f)),
                    radius = coreRadius,
                    center = pos
                )

                // Bright incandescent core
                drawCircle(
                    color = Color.White.copy(alpha = (0.92f * dimFactor).coerceIn(0f, 1f)),
                    radius = (coreRadius * 0.46f).coerceAtLeast(1.5f),
                    center = pos
                )

                // 4-point star sparkle for hub stars or selected star
                if (isSelected || (node.degree >= 3 && dimFactor > 0.5f)) {
                    val arm = coreRadius * (if (isSelected) 3.0f else 2.0f) * twinkle
                    val crossColor = Color.White.copy(alpha = (if (isSelected) 0.78f else 0.35f) * dimFactor)
                    drawLine(crossColor, Offset(pos.x - arm, pos.y), Offset(pos.x + arm, pos.y), strokeWidth = 1.2f)
                    drawLine(crossColor, Offset(pos.x, pos.y - arm), Offset(pos.x, pos.y + arm), strokeWidth = 1.2f)
                }

                // Orbital ring on selected star
                if (isSelected) {
                    drawCircle(
                        color = baseColor.copy(alpha = 0.85f),
                        radius = coreRadius * 2.35f,
                        center = pos,
                        style = Stroke(width = 1.8f)
                    )
                }

                // LOD Title rendering
                val labelAlpha = when {
                    isSelected -> 1f
                    isNeighbor -> maxOf(0.88f, titleAlphaAll)
                    hasSelection -> titleAlphaAll * 0.18f
                    titleAlphaAll > 0.02f -> titleAlphaAll
                    node.degree >= 4 -> 0.48f // Brightest hub constellations subtly whisper their names even zoomed out
                    else -> 0f
                }

                if (labelAlpha > 0.04f) {
                    val displayTitle = if (node.title.length > 12) node.title.take(11) + "…" else node.title
                    val fontSp = if (isSelected) 13f else (11.5f + ((scale - 0.85f).coerceIn(0f, 1.2f) * 1.4f))
                    titlePaint.textSize = fontSp * density
                    titlePaint.color = android.graphics.Color.argb(
                        (labelAlpha * 255f).toInt().coerceIn(0, 255),
                        if (isSelected) 255 else 235,
                        if (isSelected) 244 else 242,
                        if (isSelected) 210 else 255
                    )
                    val labelY = pos.y + coreRadius + (14.5f * density)
                    drawContext.canvas.nativeCanvas.drawText(displayTitle, pos.x, labelY, titlePaint)
                }
            }
        }

        // Empty sky guidance if no nodes at all
        if (model.nodes.isEmpty()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp),
                shape = RoundedCornerShape(16.dp),
                color = HudGlass,
                border = BorderStroke(0.8.dp, HudBorder)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "星图暂空，静候点亮",
                        style = MaterialTheme.typography.titleSmall,
                        color = HudText
                    )
                    Text(
                        text = "添加关系三元组、导入书阁文档或沉淀长期记忆后，这里将汇聚成属于你的知识星图。",
                        style = MaterialTheme.typography.bodySmall,
                        color = HudMuted
                    )
                }
            }
        }

        // Top HUD: Filter pills (left) + Zoom & Add buttons (right)
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Filter Chips
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StarFilterChip(
                        label = "全部(${model.nodes.size})",
                        dotColor = null,
                        selected = selectedFilter == null,
                        onClick = { onSelectFilter(null) }
                    )
                    StarFilterChip(
                        label = "实体",
                        dotColor = StarGold,
                        selected = selectedFilter == StarNodeKind.ENTITY,
                        onClick = { onSelectFilter(if (selectedFilter == StarNodeKind.ENTITY) null else StarNodeKind.ENTITY) }
                    )
                    StarFilterChip(
                        label = "书阁",
                        dotColor = StarJade,
                        selected = selectedFilter == StarNodeKind.DOCUMENT,
                        onClick = { onSelectFilter(if (selectedFilter == StarNodeKind.DOCUMENT) null else StarNodeKind.DOCUMENT) }
                    )
                    StarFilterChip(
                        label = "记忆",
                        dotColor = StarSilver,
                        selected = selectedFilter == StarNodeKind.MEMORY,
                        onClick = { onSelectFilter(if (selectedFilter == StarNodeKind.MEMORY) null else StarNodeKind.MEMORY) }
                    )
                }

                Spacer(Modifier.width(6.dp))

                // Quick add relationship button
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = StarGold.copy(alpha = 0.22f),
                    border = BorderStroke(0.8.dp, StarGold.copy(alpha = 0.65f)),
                    modifier = Modifier.clickable { onAddTripleClick(null) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "新增关系", tint = StarGold, modifier = Modifier.size(14.dp))
                        Text("关系", style = MaterialTheme.typography.labelSmall, color = StarGold)
                    }
                }
            }

            // Second row: Zoom stage indicator + zoom buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val lodHint = when {
                    scale < 0.85f -> "远观繁星 · 放大显名"
                    scale < 1.4f -> "近览星名 · 再放大显脉络"
                    else -> "细察星轨 · 点星览详"
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = HudGlass,
                    border = BorderStroke(0.6.dp, HudBorder)
                ) {
                    Text(
                        text = "$lodHint · ${(scale * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = HudMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = HudGlass,
                    border = BorderStroke(0.6.dp, HudBorder)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    ) {
                        IconButton(
                            onClick = { scale = (scale * 0.78f).coerceIn(0.38f, 3.0f) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "缩小", tint = HudText, modifier = Modifier.size(15.dp))
                        }
                        IconButton(
                            onClick = {
                                scale = 0.72f
                                offsetX = 0f
                                offsetY = 0f
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.CenterFocusStrong, contentDescription = "复位", tint = HudMuted, modifier = Modifier.size(14.dp))
                        }
                        IconButton(
                            onClick = { scale = (scale * 1.28f).coerceIn(0.38f, 3.0f) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Default.ZoomIn, contentDescription = "放大", tint = HudText, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }

        // Bottom Star Detail Card when a star is selected
        AnimatedVisibility(
            visible = selectedNode != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(10.dp)
        ) {
            selectedNode?.let { node ->
                StarDetailCard(
                    node = node,
                    connectedEdges = connectedEdges,
                    nodeById = nodeById,
                    tripleById = tripleById,
                    onClose = { selectedNodeId = null },
                    onFocusStar = { target -> focusOnNode(target) },
                    onAddTripleForNode = { onAddTripleClick(node.title) },
                    onDeleteTriple = onDeleteTriple,
                    onOpenDocumentChunks = { onOpenDocumentChunks(node.sourceId, node.title) }
                )
            }
        }
    }
}

@Composable
private fun StarFilterChip(
    label: String,
    dotColor: Color?,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) Color(0x554E7CC2) else HudGlass,
        border = BorderStroke(0.8.dp, if (selected) Color(0xAA9FC4FF) else HudBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) Color.White else HudMuted
            )
        }
    }
}

@Composable
private fun StarDetailCard(
    node: StarNode,
    connectedEdges: List<StarEdge>,
    nodeById: Map<String, StarNode>,
    tripleById: Map<String, MemoryTripleEntity>,
    onClose: () -> Unit,
    onFocusStar: (StarNode) -> Unit,
    onAddTripleForNode: () -> Unit,
    onDeleteTriple: (MemoryTripleEntity) -> Unit,
    onOpenDocumentChunks: () -> Unit
) {
    val accent = starColorFor(node.kind)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xEE0D1729),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = accent.copy(alpha = 0.2f),
                        border = BorderStroke(0.6.dp, accent.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = node.kind.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = node.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = HudText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = HudMuted, modifier = Modifier.size(16.dp))
                }
            }

            if (node.subtitle.isNotBlank()) {
                Text(
                    text = node.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = HudMuted
                )
            }

            // Full content body
            if (node.detailBody.isNotBlank() && node.detailBody != node.title) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 96.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = node.detailBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = HudText.copy(alpha = 0.92f)
                    )
                }
            }

            // Connected relationships
            if (connectedEdges.isNotEmpty()) {
                Text(
                    text = "关联星轨（${connectedEdges.size}）",
                    style = MaterialTheme.typography.labelSmall,
                    color = HudMuted
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 112.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    connectedEdges.forEach { edge ->
                        val isOutgoing = edge.fromId == node.id
                        val neighborId = if (isOutgoing) edge.toId else edge.fromId
                        val neighbor = nodeById[neighborId] ?: return@forEach
                        val triple = edge.tripleId?.let { tripleById[it] }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0x33273B5E),
                            border = BorderStroke(0.6.dp, HudBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onFocusStar(neighbor) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(starColorFor(neighbor.kind))
                                    )
                                    Text(
                                        text = if (isOutgoing) "— ${edge.label} → ${neighbor.title}"
                                        else "${neighbor.title} — ${edge.label} →",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = HudText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (triple != null) {
                                    IconButton(
                                        onClick = { onDeleteTriple(triple) },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.DeleteOutline,
                                            contentDescription = "删除关系",
                                            tint = Color(0xFFE57373),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Action bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (node.kind == StarNodeKind.ENTITY) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = StarGold.copy(alpha = 0.2f),
                        border = BorderStroke(0.8.dp, StarGold.copy(alpha = 0.6f)),
                        modifier = Modifier.clickable(onClick = onAddTripleForNode)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = StarGold, modifier = Modifier.size(14.dp))
                            Text("以此新增关系", style = MaterialTheme.typography.labelSmall, color = StarGold)
                        }
                    }
                }
                if (node.kind == StarNodeKind.DOCUMENT && node.sourceId.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = StarJade.copy(alpha = 0.2f),
                        border = BorderStroke(0.8.dp, StarJade.copy(alpha = 0.6f)),
                        modifier = Modifier.clickable(onClick = onOpenDocumentChunks)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, tint = StarJade, modifier = Modifier.size(14.dp))
                            Text("查看文档切片", style = MaterialTheme.typography.labelSmall, color = StarJade)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0x333E5F8F),
                    border = BorderStroke(0.8.dp, HudBorder),
                    modifier = Modifier.clickable { onFocusStar(node) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Default.CenterFocusStrong, contentDescription = null, tint = HudText, modifier = Modifier.size(13.dp))
                        Text("聚焦此星", style = MaterialTheme.typography.labelSmall, color = HudText)
                    }
                }
            }
        }
    }
}
