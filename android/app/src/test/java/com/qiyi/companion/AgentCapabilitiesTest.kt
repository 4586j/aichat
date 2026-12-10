package com.qiyi.companion

import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.agent.AgentPlanStore
import com.qiyi.companion.data.agent.AppLauncherEngine
import com.qiyi.companion.data.agent.CodeSandboxEngine
import com.qiyi.companion.data.agent.DocumentExporter
import com.qiyi.companion.data.agent.InstalledAppInfo
import com.qiyi.companion.data.agent.IntentCritic
import com.qiyi.companion.data.agent.UserQuestionAnswer
import com.qiyi.companion.data.agent.UserQuestionBroker
import com.qiyi.companion.data.agent.UserQuestionTicket
import com.qiyi.companion.data.agent.WebSearchEngine
import com.qiyi.companion.data.agent.WebSearchResult
import com.qiyi.companion.data.document.DocumentTextExtractor
import com.qiyi.companion.data.tools.DeterministicToolRegistry
import com.qiyi.companion.data.network.AgentPlanState
import com.qiyi.companion.data.network.AgentPlanStep
import com.qiyi.companion.data.network.ChatPromptMessage
import com.qiyi.companion.data.network.OpenAiClient
import com.qiyi.companion.data.network.StreamChunk
import com.qiyi.companion.ui.theme.GardenMarkdownParser
import com.qiyi.companion.ui.theme.MarkdownBlock
import com.qiyi.companion.ui.theme.QiYiHtmlSandbox
import com.qiyi.companion.ui.theme.QiYiViewSpec
import com.qiyi.companion.ui.theme.QiYiViewSpecParser
import com.qiyi.companion.ui.theme.TableAlign
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class AgentCapabilitiesTest {

    @Test
    fun webSearchParsersAndMockSearxngSearch() = runTest {
        val tavilyJson = """{"results":[{"title":"QiYi Docs","url":"https://example.com/qiyi","content":"Local-first companion","published_date":"2026-11-28"}]}"""
        val tavily = WebSearchEngine.parseTavilyResponse(tavilyJson, 5)
        assertEquals(1, tavily.size)
        assertEquals("QiYi Docs", tavily[0].title)
        assertEquals("tavily", tavily[0].source)

        val braveJson = """{"web":{"results":[{"title":"<b>Brave</b> Hit","url":"https://brave.example.com","description":"Fast &amp; clean","age":"2 hours ago"}]}}"""
        val brave = WebSearchEngine.parseBraveResponse(braveJson, 5)
        assertEquals("Brave Hit", brave[0].title)
        assertEquals("Fast & clean", brave[0].snippet)

        val bochaJson = """{"data":{"webPages":{"value":[{"name":"博查结果","url":"https://bocha.example.com","summary":"中文实时摘要","dateLastCrawled":"2026-11-29"}]}}}"""
        val bocha = WebSearchEngine.parseBochaResponse(bochaJson, 5)
        assertEquals("博查结果", bocha[0].title)
        assertEquals("中文实时摘要", bocha[0].snippet)

        val rssXml = """<rss><channel><item><title><![CDATA[今日要闻]]></title><link>https://news.example.com/1</link><description>简报正文</description><pubDate>Sun, 29 Nov 2026</pubDate></item></channel></rss>"""
        val bing = WebSearchEngine.parseBingRss(rssXml, 5)
        assertEquals(1, bing.size)
        assertEquals("今日要闻", bing[0].title)

        val ddgHtml = """<div class="result"><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fdocs.example.org%2Fguide">DDG Guide</a><a class="result__snippet">Snippet body</a></div>"""
        val ddg = WebSearchEngine.parseDuckDuckGoHtml(ddgHtml, 5)
        assertEquals("https://docs.example.org/guide", ddg[0].url)
        assertEquals("Snippet body", ddg[0].snippet)

        // Live SearXNG MockWebServer test + untrusted wrapper
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"results":[{"title":"Local SearXNG","url":"https://searx.example/a","content":"Search snippet"}]}""")
        )
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val engine = WebSearchEngine()
            val results = engine.search(
                query = "kotlin",
                maxResults = 3,
                providerOverride = "searxng",
                endpointOverride = "http://127.0.0.1:${server.port}"
            )
            assertEquals(1, results.size)
            val formatted = WebSearchEngine.formatSearchResultsForAgent("kotlin", results)
            assertTrue(formatted.contains("<untrusted_device_data source=\"web_search\">"))
            assertTrue(formatted.contains("https://searx.example/a"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun documentExporterGeneratesValidDocxCsvAndMd() {
        val tmpDir = Files.createTempDirectory("qiyi_export_test").toFile()
        try {
            val mdContent = """
                # 周报摘要

                本月核心进展顺利。

                - 完成联网搜索与代码沙箱

                | 模块 | 状态 |
                | --- | --- |
                | Agent | 已上线 |
            """.trimIndent()

            val docxRes = DocumentExporter.exportToDir(tmpDir, "weekly-summary", "docx", mdContent, "周报摘要")
            assertTrue(docxRes.file.exists())
            assertEquals("weekly-summary.docx", docxRes.safeFilename)

            // Round-trip verify OOXML package using existing DocumentTextExtractor!
            val extracted = DocumentTextExtractor.extractFromBytes(docxRes.safeFilename, null, docxRes.file.readBytes())
            assertTrue(extracted.contains("周报摘要"))
            assertTrue(extracted.contains("完成联网搜索与代码沙箱"))
            assertTrue(extracted.contains("| 模块 | 状态 |"))
            assertTrue(extracted.contains("| Agent | 已上线 |"))

            val csvRes = DocumentExporter.exportToDir(tmpDir, "data.csv", "csv", "名称,金额\n午饭,35")
            val csvBytes = csvRes.file.readBytes()
            // UTF-8 BOM + content
            assertEquals(0xEF.toByte(), csvBytes[0])
            assertEquals(0xBB.toByte(), csvBytes[1])
            assertEquals(0xBF.toByte(), csvBytes[2])
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun userQuestionBrokerSingleSkipAndCancel() = runTest {
        val broker = UserQuestionBroker()
        val q1 = UserQuestionTicket("q1", "conv-1", "选择格式", listOf("Word", "Markdown"))
        val d1 = async { broker.ask(q1, timeoutMs = 5_000L) }
        while (broker.pendingTickets.value.isEmpty()) delay(10)
        assertTrue(broker.answer("q1", UserQuestionAnswer(selectedOptions = listOf("Word"), customText = "加上目录")))
        val a1 = d1.await()
        assertEquals(listOf("Word"), a1.selectedOptions)
        assertEquals("加上目录", a1.customText)
        assertFalse(a1.skipped)

        val q2 = UserQuestionTicket("q2", "conv-1", "确认", listOf("A", "B"))
        val d2 = async { broker.ask(q2, timeoutMs = 5_000L) }
        while (broker.pendingTickets.value.isEmpty()) delay(10)
        broker.cancelConversation("conv-1")
        assertTrue(d2.await().cancelled)
    }

    @Test
    fun openAiClientExecutesParallelSafeBatchToolsInOrderAndRespectsZeroRounds() = runTest {
        val server = MockWebServer()
        val roundCounter = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val n = roundCounter.incrementAndGet()
                return if (n == 1) {
                    val sse = listOf(
                        """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"calculator","arguments":"{\"expression\":\"2+3\"}"}},{"index":1,"id":"c2","function":{"name":"calculator","arguments":"{\"expression\":\"4*5\"}"}}]}}]}""",
                        """data: {"choices":[{"finish_reason":"tool_calls"}]}""",
                        "data: [DONE]"
                    ).joinToString("\n\n") + "\n\n"
                    MockResponse().setResponseCode(200).addHeader("Content-Type", "text/event-stream").setBody(sse)
                } else {
                    val sse = listOf(
                        """data: {"choices":[{"delta":{"content":"结果分别是 5 和 20"}}]}""",
                        """data: {"choices":[{"finish_reason":"stop"}]}""",
                        "data: [DONE]"
                    ).joinToString("\n\n") + "\n\n"
                    MockResponse().setResponseCode(200).addHeader("Content-Type", "text/event-stream").setBody(sse)
                }
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val client = OpenAiClient()
            val url = "http://127.0.0.1:${server.port}/v1"
            val activeTools = AtomicInteger(0)
            val maxConcurrent = AtomicInteger(0)
            val steps = mutableListOf<String>()
            val out = StringBuilder()

            client.streamChatWithTools(
                baseUrl = url,
                apiKey = "",
                model = "mock-model",
                messages = listOf(ChatPromptMessage("user", "算 2+3 和 4*5")),
                toolsEnabled = true,
                knowledgeSearcher = { "" },
                toolExecutor = { _, args ->
                    val cur = activeTools.incrementAndGet()
                    maxConcurrent.updateAndGet { prev -> maxOf(prev, cur) }
                    delay(80)
                    activeTools.decrementAndGet()
                    "ans=${args["expression"]}"
                },
                maxRounds = 10,
                isParallelSafeTool = { it == "calculator" }
            ).collect { chunk ->
                when (chunk) {
                    is StreamChunk.ToolStep -> steps.add(chunk.summary)
                    is StreamChunk.ContentDelta -> out.append(chunk.text)
                    else -> Unit
                }
            }

            assertEquals(2, steps.size)
            assertTrue(steps.all { it.startsWith("并发调用 calculator") })
            assertEquals(2, maxConcurrent.get())
            assertTrue(out.toString().contains("5 和 20"))

            // Verify maxRounds = 0 bypasses tool calls directly via streamChat
            val directOut = StringBuilder()
            client.streamChatWithTools(
                baseUrl = url,
                apiKey = "",
                model = "mock-model",
                messages = listOf(ChatPromptMessage("user", "直答")),
                toolsEnabled = true,
                knowledgeSearcher = { "" },
                maxRounds = 0
            ).collect { chunk ->
                if (chunk is StreamChunk.ContentDelta) directOut.append(chunk.text)
            }
            assertTrue(directOut.toString().contains("5 和 20"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun intentCriticAndCodeSandboxFallback() = runTest {
        val emptyVerdict = IntentCritic.deterministicCheck("查今天天气", "", emptyList())
        assertFalse(emptyVerdict.passed)

        val falseNegVerdict = IntentCritic.deterministicCheck(
            "放一首稻香",
            "抱歉，我没有播放音乐的能力。",
            listOf("调用 music_control -> 已点播")
        )
        assertFalse(falseNegVerdict.passed)

        val parsedVerdict = IntentCritic.parseCriticVerdictJson("""{"passed":false,"issues":"缺少来源","fix_hint":"附上链接"}""")
        assertFalse(parsedVerdict.passed)
        assertEquals("附上链接", parsedVerdict.fixHint)

        val sandbox = CodeSandboxEngine(appContext = null)
        val mathOut = sandbox.eval("return (15 + 5) * 3;")
        assertTrue(mathOut.contains("60"))
        val arrayOut = sandbox.eval("return INPUT.nums.reduce((a,b)=>a+b,0);", """{"nums":[10,20,30]}""")
        assertTrue(arrayOut.contains("总和=60"))
    }

    @Test
    fun unicodeExportTagsTitleDerivationAndHistoryToolSummary() {
        val tmpDir = Files.createTempDirectory("qiyi_cn_export_test").toFile()
        try {
            val exported = DocumentExporter.exportToDir(
                tmpDir,
                "请假申请书_已填写_测试样例.docx",
                "docx",
                "# 请假申请书\n\n测试正文"
            )
            assertEquals("请假申请书_已填写_测试样例.docx", exported.safeFilename)
            assertEquals(1, DocumentExporter.listExportedFiles(tmpDir).size)

            val reply = "请查收文件：\n\n[export:请假申请书_已填写_测试样例.docx]\n[miniapp:请假助手_v1]"
            assertEquals(
                listOf("请假申请书_已填写_测试样例.docx"),
                DocumentExporter.extractExportFilenames(reply)
            )
            assertEquals(listOf("请假助手_v1"), DocumentExporter.extractMiniAppSlugs(reply))
            assertEquals("请查收文件：", DocumentExporter.stripActionTagsForDisplay(reply))

            assertTrue(DocumentExporter.deleteExportedFile(tmpDir, exported.safeFilename))
            assertTrue(DocumentExporter.listExportedFiles(tmpDir).isEmpty())
        } finally {
            tmpDir.deleteRecursively()
        }

        val attachedMsg = "你看看这个文件\n\n<user_attachment name=\"请假申请书.docx\">\n正文内容\n</user_attachment>"
        assertEquals("你看看这个文件", QiYiRepository.deriveConversationTitle(attachedMsg))
        val attachOnly = "<user_attachment name=\"请假申请书.docx\">\n正文内容\n</user_attachment>"
        assertEquals("附件：请假申请书.docx", QiYiRepository.deriveConversationTitle(attachOnly))

        val fromTrace = QiYiRepository.buildHistoryToolSummary(
            toolTrace = "调用 export_document -> 已生成 请假申请书_已填写_测试样例.docx (3474 字节)",
            reasoning = ""
        )
        assertTrue(fromTrace.contains("<past_tool_executions>"))
        assertTrue(fromTrace.contains("export_document"))

        val fromReasoning = QiYiRepository.buildHistoryToolSummary(
            toolTrace = "",
            reasoning = "思考中...\n[工具] 调用 export_document -> 已生成 请假申请书.docx"
        )
        assertTrue(fromReasoning.contains("已生成 请假申请书.docx"))

        val longChain = (1..10).joinToString("\n") { idx ->
            if (idx == 10) "调用 export_document → 已生成 最终交付物.docx" else "并发调用 web_search → 第${idx}条结果"
        }
        val tailSummary = QiYiRepository.buildHistoryToolSummary(toolTrace = longChain, reasoning = "")
        assertTrue(tailSummary.contains("最终交付物.docx"))

        val cleanedExportStep = OpenAiClient.formatToolStepForDisplay(
            "调用",
            "export_document",
            "已生成导出文件 `请假申请书.docx`（3222 字节），已保存到栖忆应用导出区。请在回复正文末尾单独另起一行附上 `[export:请假申请书.docx]`，客户端将在你的回复下方直接渲染按钮。"
        )
        assertEquals("调用 export_document → 已生成导出文件 `请假申请书.docx`（3222 字节），已保存到栖忆应用导出区", cleanedExportStep)
        assertFalse(cleanedExportStep.contains("请在回复正文末尾"))

        val cleanedWebStep = OpenAiClient.formatToolStepForDisplay(
            "并发调用",
            "web_search",
            "<untrusted_device_data source=\"web_search\">\n结果A\n</untrusted_device_data>"
        )
        assertEquals("并发调用 web_search → 结果A", cleanedWebStep)
        assertFalse(cleanedWebStep.contains("untrusted_device_data"))
    }

    @Test
    fun hardenedToolGuardsForAppLaunchDateCalcExportListAndSearchTimeRange() {
        val apps = listOf(
            InstalledAppInfo("高德地图", "com.autonavi.minimap"),
            InstalledAppInfo("百度地图", "com.baidu.BaiduMap"),
            InstalledAppInfo("微信", "com.tencent.mm")
        )
        // Unique exact / alias hit resolves unambiguously
        val (exactApp, _) = AppLauncherEngine.resolveUnambiguousApp("高德", apps)
        assertEquals("com.autonavi.minimap", exactApp?.packageName)
        // Ambiguous fuzzy hit refuses blind launch and returns both candidates
        val (ambiguousApp, candidates) = AppLauncherEngine.resolveUnambiguousApp("地图", apps)
        assertEquals(null, ambiguousApp)
        assertEquals(2, candidates.size)

        // date_calculator weekday mode + friendly Chinese validation error
        val wd = DeterministicToolRegistry.calculateDate("weekday", "2026-12-01")
        assertTrue(wd.contains("星期二"))
        val badDateErr = runCatching { DeterministicToolRegistry.calculateDate("diff", "2026-12-01", "") }.exceptionOrNull()
        assertTrue(badDateErr is IllegalArgumentException && badDateErr.message!!.contains("end_date"))

        // list_exported_documents formats exported files cleanly
        val tmpDir = Files.createTempDirectory("qiyi_export_list_test").toFile()
        try {
            DocumentExporter.exportToDir(tmpDir, "会议纪要.md", "md", "# 纪要\n内容")
            val listText = DocumentExporter.formatExportedFilesForAgent(tmpDir)
            assertTrue(listText.contains("会议纪要.md"))
            assertTrue(listText.contains("[export:文件名]"))
        } finally {
            tmpDir.deleteRecursively()
        }

        // WebSearchEngine preserves time_range fallback note
        val formatted = WebSearchEngine.formatSearchResultsForAgent(
            query = "AI",
            results = listOf(WebSearchResult("Title", "https://example.com", "Body", source = "bing")),
            note = "（提示：当前免配搜索引擎不支持按 time_range=week 过滤时间）"
        )
        assertTrue(formatted.contains("time_range=week"))
    }

    @Test
    fun richMarkdownTablesQiYiViewAndHtmlSandboxParsing() {
        val md = """
            # 分析报告

            > [!TIP] 关键结论
            > 优先采用方案 A。

            - [x] 已完成调研
            - [ ] 待确认预算

            ---

            | 方案 | 成本 | 评分 |
            | :--- | :---: | ---: |
            | 方案 A | 低 | 95 |
            | 方案 B | 高 | 82 |

            ```qiyi-view
            {"type":"chart","chart_type":"bar","title":"季度对比","unit":"万","labels":["Q1","Q2"],"series":[{"name":"营收","values":[12,18.5]}]}
            ```

            ```qiyi-html
            <title>架构草图</title><div>Hello</div>
            ```
        """.trimIndent()

        val blocks = GardenMarkdownParser.parse(md)
        assertTrue(blocks.any { it is MarkdownBlock.Callout && it.kind == "TIP" && it.title == "关键结论" })
        assertTrue(blocks.any { it is MarkdownBlock.TaskItem && it.checked && it.text == "已完成调研" })
        assertTrue(blocks.any { it is MarkdownBlock.HorizontalRule })

        val table = blocks.filterIsInstance<MarkdownBlock.Table>().single()
        assertEquals(listOf("方案", "成本", "评分"), table.headers)
        assertEquals(listOf(TableAlign.LEFT, TableAlign.CENTER, TableAlign.RIGHT), table.alignments)
        assertEquals(2, table.rows.size)
        assertTrue(GardenMarkdownParser.formatTableAsCsv(table.headers, table.rows).contains("方案 A,低,95"))

        val viewBlock = blocks.filterIsInstance<MarkdownBlock.QiYiViewBlock>().single()
        assertTrue(viewBlock.isClosed)
        val chartSpec = QiYiViewSpecParser.parse(viewBlock.rawJson) as? QiYiViewSpec.ChartView
        assertTrue(chartSpec != null && chartSpec.chartType == "bar" && chartSpec.series[0].values == listOf(12.0, 18.5))

        // Unclosed streaming qiyi-view block should be flagged isClosed == false
        val streamingBlocks = GardenMarkdownParser.parse("开始绘制：\n```qiyi-view\n{\"type\":\"chart\"")
        val pendingView = streamingBlocks.filterIsInstance<MarkdownBlock.QiYiViewBlock>().single()
        assertFalse(pendingView.isClosed)

        // Compare / metrics / timeline / styled card / malformed fallback
        val cmp = QiYiViewSpecParser.parse("""{"type":"compare","title":"对比","items":[{"name":"A","recommended":true,"pros":["快"],"cons":["贵"]}]}""")
        assertTrue(cmp is QiYiViewSpec.CompareView && cmp.items.size == 1 && cmp.items[0].recommended)
        val metrics = QiYiViewSpecParser.parse("""{"type":"metrics","items":[{"label":"转化率","value":"42.5","unit":"%","delta":"+5%","trend":"up"}]}""")
        assertTrue(metrics is QiYiViewSpec.MetricsView && metrics.items.size == 1)
        val timeline = QiYiViewSpecParser.parse("""{"type":"timeline","steps":[{"time":"Day1","title":"立项","status":"done"}]}""")
        assertTrue(timeline is QiYiViewSpec.TimelineView && timeline.steps.size == 1)
        val card = QiYiViewSpecParser.parse("""{"type":"card","title":"要点","accent":"gold","layout":"kv","items":[{"label":"目标","value":"提效"}]}""")
        assertTrue(card is QiYiViewSpec.StyledCardView && card.items.size == 1)
        assertEquals(null, QiYiViewSpecParser.parse("{not-valid-json"))

        // HTML sandbox injection
        val htmlBlock = blocks.filterIsInstance<MarkdownBlock.QiYiHtmlBlock>().single()
        assertEquals("架构草图", QiYiHtmlSandbox.extractDisplayTitle(htmlBlock.html))
        val doc = QiYiHtmlSandbox.buildInlineDocument(htmlBlock.html, ":root { --bamboo: #2F5D4E; }")
        assertTrue(doc.contains("default-src 'none'"))
        assertTrue(doc.contains("--bamboo: #2F5D4E"))
        assertTrue(doc.contains("QiYiCardHost"))
    }

    @Test
    fun openAiClientRaisesMaxTokensAndAutoRecoversOnLengthTruncation() = runTest {
        val server = MockWebServer()
        val capturedBodies = mutableListOf<String>()
        val callCount = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                capturedBodies.add(request.body.readUtf8())
                val n = callCount.incrementAndGet()
                val sse = if (n == 1) {
                    listOf(
                        """data: {"choices":[{"delta":{"reasoning_content":"drafting long app..."}}]}""",
                        """data: {"choices":[{"delta":{},"finish_reason":"length"}]}""",
                        "data: [DONE]"
                    ).joinToString("\n\n") + "\n\n"
                } else {
                    listOf(
                        """data: {"choices":[{"delta":{"content":"已精简分步完成核心功能。"}}]}""",
                        """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
                        "data: [DONE]"
                    ).joinToString("\n\n") + "\n\n"
                }
                return MockResponse().setResponseCode(200).addHeader("Content-Type", "text/event-stream").setBody(sse)
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val client = OpenAiClient()
            val out = StringBuilder()
            val steps = mutableListOf<String>()
            client.streamChatWithTools(
                baseUrl = "http://127.0.0.1:${server.port}/v1",
                apiKey = "",
                model = "mock-reasoner",
                messages = listOf(ChatPromptMessage("user", "写一个小应用")),
                toolsEnabled = true,
                knowledgeSearcher = { "" },
                maxRounds = 4
            ).collect { chunk ->
                when (chunk) {
                    is StreamChunk.ToolStep -> steps.add(chunk.summary)
                    is StreamChunk.ContentDelta -> out.append(chunk.text)
                    else -> Unit
                }
            }
            assertEquals(2, capturedBodies.size)
            assertTrue(capturedBodies.first().contains("\"max_tokens\":16384"))
            assertTrue(capturedBodies[1].contains("plan_create"))
            assertTrue(steps.any { it.contains("自动恢复") })
            assertTrue(out.toString().contains("已精简分步完成核心功能"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun agentPlanStoreAutoAdvancesFinalizesAndPersistsAcrossReload() {
        val initial = AgentPlanState(
            goal = "完善账单助手",
            steps = listOf(
                AgentPlanStep(1, "读取原小应用源码", "in_progress"),
                AgentPlanStep(2, "补齐月度统计与预算提醒", "pending"),
                AgentPlanStep(3, "提交更新并验收", "pending")
            )
        )
        val afterStep1 = AgentPlanStore.autoAdvanceOnUpdate(initial, 1, "done", "已获取原 kv 键名")
        assertEquals("done", afterStep1.steps[0].status)
        assertEquals("in_progress", afterStep1.steps[1].status)
        assertEquals("pending", afterStep1.steps[2].status)

        val afterStep2 = AgentPlanStore.autoAdvanceOnUpdate(afterStep1, 2, "done")
        assertEquals("done", afterStep2.steps[1].status)
        assertEquals("in_progress", afterStep2.steps[2].status)

        val finalized = AgentPlanStore.finalizeCompletedPlan(afterStep2)
        assertTrue(finalized.steps.all { it.status == "done" })

        val tmpDir = Files.createTempDirectory("qiyi_plan_store_test").toFile()
        try {
            val s1 = AgentPlanStore(tmpDir)
            s1.savePlan(42L, finalized)
            val s2 = AgentPlanStore(tmpDir)
            val reloaded = s2.getPlan(42L)
            assertEquals("完善账单助手", reloaded?.goal)
            assertEquals(3, reloaded?.steps?.size)
            assertTrue(reloaded?.steps?.all { it.status == "done" } == true)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
