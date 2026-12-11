package com.qiyi.companion.data.knowledge

import com.qiyi.companion.data.db.KnowledgeDocumentEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class StarNodeKind(val label: String) {
    ENTITY("关系实体"),
    DOCUMENT("书阁文档"),
    MEMORY("长期记忆")
}

data class StarNode(
    val id: String,
    val title: String,
    val kind: StarNodeKind,
    val subtitle: String,
    val detailBody: String,
    val degree: Int,
    val x: Float,
    val y: Float,
    val sourceId: String = ""
)

data class StarEdge(
    val fromId: String,
    val toId: String,
    val label: String,
    val tripleId: String? = null
)

data class StarGraphModel(
    val nodes: List<StarNode>,
    val edges: List<StarEdge>
)

/**
 * Pure-Kotlin unified starry knowledge-graph builder & deterministic force-directed layout engine.
 * Combines relationship triples (ENTITY), knowledge base documents (DOCUMENT), and long-term memories (MEMORY)
 * into a constellation layout in normalized world coordinates [-460, 460].
 */
object StarGraphEngine {

    private val WHITESPACE_REGEX = Regex("\\s+")
    private const val MAX_TRIPLES = 180

    private data class MutableNode(
        val id: String,
        val title: String,
        val kind: StarNodeKind,
        val subtitle: String,
        val detailBody: String,
        val sourceId: String,
        var x: Float = 0f,
        var y: Float = 0f,
        var dx: Float = 0f,
        var dy: Float = 0f,
        var degree: Int = 0
    )

    fun buildGraph(
        triples: List<MemoryTripleEntity>,
        documents: List<KnowledgeDocumentEntity>,
        memories: List<MemoryEntity>,
        docTagsMap: Map<String, List<String>> = emptyMap(),
        filterKind: StarNodeKind? = null
    ): StarGraphModel {
        val nodeMap = LinkedHashMap<String, MutableNode>()
        val edges = mutableListOf<StarEdge>()
        val edgeKeys = HashSet<String>()

        fun addEdge(from: String, to: String, label: String, tripleId: String? = null) {
            if (from == to) return
            if (!nodeMap.containsKey(from) || !nodeMap.containsKey(to)) return
            val key = "$from->$to|$label"
            if (edgeKeys.add(key)) {
                edges.add(StarEdge(from, to, label, tripleId))
                nodeMap[from]!!.degree++
                nodeMap[to]!!.degree++
            }
        }

        // 1. Relationship Triples -> Golden ENTITY stars
        val includeEntities = filterKind == null || filterKind == StarNodeKind.ENTITY
        if (includeEntities) {
            for (t in triples.take(MAX_TRIPLES)) {
                val subj = t.subject.trim()
                val obj = t.objectValue.trim()
                val pred = t.predicate.trim().ifEmpty { "关联" }
                if (subj.isEmpty() || obj.isEmpty()) continue

                val subjId = "ent:$subj"
                val objId = "ent:$obj"
                nodeMap.getOrPut(subjId) {
                    MutableNode(
                        id = subjId,
                        title = subj,
                        kind = StarNodeKind.ENTITY,
                        subtitle = "知识图谱实体",
                        detailBody = subj,
                        sourceId = subj
                    )
                }
                nodeMap.getOrPut(objId) {
                    MutableNode(
                        id = objId,
                        title = obj,
                        kind = StarNodeKind.ENTITY,
                        subtitle = "知识图谱实体",
                        detailBody = obj,
                        sourceId = obj
                    )
                }
                addEdge(subjId, objId, pred, tripleId = t.id)
            }
        }

        // 2. Knowledge Base Documents -> Bamboo-Jade DOCUMENT stars
        val includeDocs = filterKind == null || filterKind == StarNodeKind.DOCUMENT
        val docNodes = mutableListOf<Pair<String, KnowledgeDocumentEntity>>()
        if (includeDocs) {
            for (doc in documents.take(60)) {
                val docNodeId = "doc:${doc.id}"
                val tags = docTagsMap[doc.id].orEmpty()
                val tagText = if (tags.isNotEmpty()) " · " + tags.joinToString(" ") { "#$it" } else ""
                nodeMap[docNodeId] = MutableNode(
                    id = docNodeId,
                    title = doc.title.trim().ifEmpty { "未命名文档" },
                    kind = StarNodeKind.DOCUMENT,
                    subtitle = "${doc.chunkCount}片 · ${doc.charCount}字$tagText",
                    detailBody = "来源：${doc.sourceName.ifBlank { "本地导入" }}\n共 ${doc.chunkCount} 个结构切片，${doc.charCount} 字$tagText",
                    sourceId = doc.id
                )
                docNodes.add(docNodeId to doc)
            }

            // Connect documents sharing a tag (chain within same tag to avoid dense cliques)
            val byTag = LinkedHashMap<String, MutableList<String>>()
            for ((docNodeId, doc) in docNodes) {
                for (tag in docTagsMap[doc.id].orEmpty()) {
                    byTag.getOrPut(tag) { mutableListOf() }.add(docNodeId)
                }
            }
            for ((tag, ids) in byTag) {
                for (i in 0 until ids.size - 1) {
                    addEdge(ids[i], ids[i + 1], "#$tag")
                }
            }
        }

        // 3. Long-Term Memories -> Warm-Silver MEMORY stars
        val includeMemories = filterKind == null || filterKind == StarNodeKind.MEMORY
        val memNodes = mutableListOf<Pair<String, MemoryEntity>>()
        if (includeMemories) {
            val catMap = mapOf("fact" to "事实", "preference" to "偏好", "event" to "经历", "relationship" to "关系", "habit" to "习惯", "plan" to "计划")
            for (mem in memories.take(60)) {
                val memNodeId = "mem:${mem.id}"
                val clean = mem.content.trim().replace(WHITESPACE_REGEX, " ")
                val shortTitle = if (clean.length > 14) clean.take(14) + "…" else clean
                val catLabel = catMap[mem.category] ?: mem.category
                val pinMark = if (mem.isPinned) " · 置顶" else ""
                nodeMap[memNodeId] = MutableNode(
                    id = memNodeId,
                    title = shortTitle,
                    kind = StarNodeKind.MEMORY,
                    subtitle = "$catLabel · ${"★".repeat(mem.importance.coerceIn(1, 5))}$pinMark",
                    detailBody = mem.content.trim(),
                    sourceId = mem.id
                )
                memNodes.add(memNodeId to mem)
            }

            // Gently chain memories of the same category when no cross-entity edges exist
            val byCat = LinkedHashMap<String, MutableList<String>>()
            for ((memNodeId, mem) in memNodes) {
                byCat.getOrPut(mem.category) { mutableListOf() }.add(memNodeId)
            }
            for ((cat, ids) in byCat) {
                val label = when (cat) {
                    "preference" -> "同属偏好"
                    "fact" -> "同属事实"
                    "plan" -> "同属计划"
                    "habit" -> "同属习惯"
                    else -> "同属记忆"
                }
                for (i in 0 until min(ids.size - 1, 8)) {
                    addEdge(ids[i], ids[i + 1], label)
                }
            }
        }

        // 4. Cross-domain semantic links (when showing unified constellation)
        if (filterKind == null) {
            val entityNodes = nodeMap.values.filter { it.kind == StarNodeKind.ENTITY && it.title.length >= 2 }
            if (entityNodes.isNotEmpty()) {
                val docSearchable = docNodes.map { (id, doc) ->
                    Triple(id, doc.title.lowercase(), doc.sourceName.lowercase())
                }
                val memSearchable = memNodes.map { (id, mem) ->
                    id to mem.content.lowercase()
                }
                for (ent in entityNodes) {
                    val needle = ent.title.lowercase()
                    for ((docNodeId, lowTitle, lowSource) in docSearchable) {
                        if (lowTitle.contains(needle) || lowSource.contains(needle)) {
                            addEdge(ent.id, docNodeId, "相关文档")
                        }
                    }
                    for ((memNodeId, lowContent) in memSearchable) {
                        if (lowContent.contains(needle)) {
                            addEdge(ent.id, memNodeId, "相关记忆")
                        }
                    }
                }
            }
        }

        val list = nodeMap.values.toList()
        if (list.isEmpty()) return StarGraphModel(emptyList(), emptyList())

        // 5. Deterministic Golden-Angle Spiral initial positions + Fruchterman-Reingold layout
        val goldenAngle = 2.3999632f // ~137.5 deg
        val nCount = list.size
        val xs = FloatArray(nCount)
        val ys = FloatArray(nCount)
        val dxs = FloatArray(nCount)
        val dys = FloatArray(nCount)
        for (idx in 0 until nCount) {
            val r = if (nCount == 1) 0f else 52f * sqrt((idx + 1).toFloat())
            val theta = idx * goldenAngle
            xs[idx] = cos(theta) * r
            ys[idx] = sin(theta) * r
        }

        if (nCount > 1) {
            val area = 720f * 720f
            val k = sqrt(area / nCount.toFloat()).coerceIn(65f, 180f)
            val kSq = k * k
            val invAttractDenom = 1f / (k * 1.15f)
            val iterations = 55
            val indexById = HashMap<String, Int>(nCount * 2)
            for (idx in 0 until nCount) indexById[list[idx].id] = idx

            // Pre-resolve edges to primitive IntArrays once (eliminates 55 * 2E String HashMap lookups)
            val edgeFrom = IntArray(edges.size)
            val edgeTo = IntArray(edges.size)
            var edgeCount = 0
            for (e in edges) {
                val ui = indexById[e.fromId] ?: continue
                val vi = indexById[e.toId] ?: continue
                edgeFrom[edgeCount] = ui
                edgeTo[edgeCount] = vi
                edgeCount++
            }

            for (iter in 0 until iterations) {
                val temp = 110f * (1f - iter.toFloat() / iterations)
                dxs.fill(0f)
                dys.fill(0f)

                // Repulsive forces between all pairs using fast sqrt instead of JNI StrictMath.hypot
                for (i in 0 until nCount) {
                    val uxi = xs[i]
                    val uyi = ys[i]
                    var udx = dxs[i]
                    var udy = dys[i]
                    for (j in i + 1 until nCount) {
                        var vx = uxi - xs[j]
                        var vy = uyi - ys[j]
                        val distSq = vx * vx + vy * vy
                        val fx: Float
                        val fy: Float
                        if (distSq < 0.01f) {
                            vx = 1f
                            vy = 0.5f
                            val scaleF = kSq / (1.12f * 1.12f)
                            fx = vx * scaleF
                            fy = vy * scaleF
                        } else {
                            // (vx / dist) * (k^2 / dist) == vx * k^2 / distSq (saves sqrt completely!)
                            val scaleF = kSq / distSq
                            fx = vx * scaleF
                            fy = vy * scaleF
                        }
                        udx += fx
                        udy += fy
                        dxs[j] -= fx
                        dys[j] -= fy
                    }
                    dxs[i] = udx
                    dys[i] = udy
                }

                // Attractive forces along edges: (vx / dist) * (dist^2 / (k*1.15)) == vx * dist / (k*1.15)
                for (eIdx in 0 until edgeCount) {
                    val ui = edgeFrom[eIdx]
                    val vi = edgeTo[eIdx]
                    val vx = xs[ui] - xs[vi]
                    val vy = ys[ui] - ys[vi]
                    val dist = sqrt(vx * vx + vy * vy).coerceAtLeast(1f)
                    val factor = dist * invAttractDenom
                    val fx = vx * factor
                    val fy = vy * factor
                    dxs[ui] -= fx
                    dys[ui] -= fy
                    dxs[vi] += fx
                    dys[vi] += fy
                }

                // Gentle gravity toward center
                for (i in 0 until nCount) {
                    val dx = dxs[i] - xs[i] * 0.06f
                    val dy = dys[i] - ys[i] * 0.06f
                    val disp = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
                    val step = min(disp, temp) / disp
                    xs[i] += dx * step
                    ys[i] += dy * step
                }
            }

            // Normalize coordinates centered at (0, 0) within [-420, 420]
            var minX = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (i in 0 until nCount) {
                val x = xs[i]
                val y = ys[i]
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            val cx = (minX + maxX) / 2f
            val cy = (minY + maxY) / 2f
            val maxSpan = max(maxX - minX, maxY - minY).coerceAtLeast(1f)
            val targetSpan = min(780f, max(220f, nCount * 34f))
            val scale = targetSpan / maxSpan
            for (i in 0 until nCount) {
                list[i].x = (xs[i] - cx) * scale
                list[i].y = (ys[i] - cy) * scale
            }
        } else {
            list[0].x = xs[0]
            list[0].y = ys[0]
        }

        val finalNodes = list.map {
            StarNode(
                id = it.id,
                title = it.title,
                kind = it.kind,
                subtitle = it.subtitle,
                detailBody = it.detailBody,
                degree = it.degree,
                x = it.x,
                y = it.y,
                sourceId = it.sourceId
            )
        }
        return StarGraphModel(nodes = finalNodes, edges = edges)
    }

    fun findNearestNode(
        nodes: List<StarNode>,
        worldX: Float,
        worldY: Float,
        hitRadiusWorld: Float = 38f
    ): StarNode? {
        var best: StarNode? = null
        var bestDistSq = hitRadiusWorld * hitRadiusWorld
        for (n in nodes) {
            val dx = n.x - worldX
            val dy = n.y - worldY
            val dSq = dx * dx + dy * dy
            if (dSq <= bestDistSq) {
                bestDistSq = dSq
                best = n
            }
        }
        return best
    }
}
