package com.qiyi.companion

import com.qiyi.companion.ui.theme.GardenMarkdownParser
import com.qiyi.companion.ui.theme.MarkdownBlock
import com.qiyi.companion.ui.theme.QiYiRichWidgetsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QiYiRichWidgetsTest {

    @Test
    fun `isSafeHttpUrl allows only http and https`() {
        assertTrue(QiYiRichWidgetsParser.isSafeHttpUrl("https://dash.cloudflare.com/login"))
        assertTrue(QiYiRichWidgetsParser.isSafeHttpUrl("http://127.0.0.1:4317"))
        assertFalse(QiYiRichWidgetsParser.isSafeHttpUrl("javascript:alert(1)"))
        assertFalse(QiYiRichWidgetsParser.isSafeHttpUrl("data:text/html,hi"))
        assertFalse(QiYiRichWidgetsParser.isSafeHttpUrl(""))
    }

    @Test
    fun `sanitizeInlineSvg removes dangerous tags handlers and external refs`() {
        val dirty = """
            <svg viewBox="0 0 200 80" onload="alert(1)">
              <title>架构图</title>
              <script>alert('xss')</script>
              <foreignObject><div>bad</div></foreignObject>
              <style>@import url("https://evil.example/x.css");</style>
              <rect x="10" y="10" width="80" height="30" fill="url(#g1)" onclick="evil()" />
              <path d="M90 25 H150" stroke="#315c47" stroke-dasharray="5 3" filter="url(https://evil.example/f.svg#x)" />
              <a href="javascript:alert(1)"><text x="20" y="30">OK</text></a>
            </svg>
        """.trimIndent()
        val clean = QiYiRichWidgetsParser.sanitizeInlineSvg(dirty)
        assertNotNull(clean)
        assertTrue(clean!!.contains("xmlns=\"http://www.w3.org/2000/svg\""))
        assertTrue(clean.contains("stroke-dasharray=\"5 3\""))
        assertTrue(clean.contains("url(#g1)"))
        assertFalse(clean.contains("<script", ignoreCase = true))
        assertFalse(clean.contains("foreignObject", ignoreCase = true))
        assertFalse(clean.contains("<style", ignoreCase = true))
        assertFalse(clean.contains("onload=", ignoreCase = true))
        assertFalse(clean.contains("onclick=", ignoreCase = true))
        assertFalse(clean.contains("javascript:", ignoreCase = true))
        assertFalse(clean.contains("evil.example", ignoreCase = true))
    }

    @Test
    fun `parseForm parses radio checkbox textarea and defaults first radio`() {
        val raw = """
            {
              "title": "确认条件",
              "submitLabel": "生成方案",
              "fields": [
                { "label": "网络环境", "type": "radio", "options": [{"label": "中国大陆"}, {"label": "海外"}] },
                { "label": "设备", "type": "checkbox", "options": ["手机", "电脑"] },
                { "label": "备注", "type": "textarea", "placeholder": "可选" }
              ]
            }
        """.trimIndent()
        val spec = QiYiRichWidgetsParser.parseForm(raw)
        assertNotNull(spec)
        assertEquals("确认条件", spec!!.title)
        assertEquals(3, spec.fields.size)
        assertTrue(spec.fields[0].options[0].checked)
        assertFalse(spec.fields[0].options[1].checked)
        assertNull(QiYiRichWidgetsParser.parseForm("{broken"))
    }

    @Test
    fun `parseCard filters unsafe action urls`() {
        val raw = """
            {
              "title": "Workers Free",
              "badge": {"text": "免费", "tone": "success"},
              "hero": {"value": "$0/月", "label": "成本"},
              "metrics": [{"value": "100k", "label": "日请求"}],
              "rows": [{"label": "UDP", "value": "不支持", "tone": "danger"}],
              "actions": [
                {"label": "控制台", "url": "https://dash.cloudflare.com"},
                {"label": "危险", "url": "javascript:alert(1)"}
              ]
            }
        """.trimIndent()
        val spec = QiYiRichWidgetsParser.parseCard(raw)
        assertNotNull(spec)
        assertEquals(1, spec!!.actions.size)
        assertEquals("https://dash.cloudflare.com", spec.actions[0].url)
    }

    @Test
    fun `parseStatus and GardenMarkdownParser detect all 4 rich widget fences`() {
        val md = """
            ```svg
            <svg viewBox="0 0 10 10"><rect width="10" height="10"/></svg>
            ```
            ```qiyi-form
            {"fields":[{"label":"A","type":"radio","options":["1","2"]}]}
            ```
            ```qiyi-card
            {"title":"T"}
            ```
            ```qiyi-status
            {"items":[{"status":"ok","title":"TCP OK"}]}
            ```
        """.trimIndent()
        val blocks = GardenMarkdownParser.parse(md)
        assertTrue(blocks[0] is MarkdownBlock.SvgDiagramBlock)
        assertTrue(blocks[1] is MarkdownBlock.QiYiFormBlock)
        assertTrue(blocks[2] is MarkdownBlock.QiYiCardBlock)
        assertTrue(blocks[3] is MarkdownBlock.QiYiStatusBlock)
    }
}
