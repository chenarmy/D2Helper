package com.d2pulse.app

import com.d2pulse.app.domain.Markdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI 回复的 Markdown 解析：常见写法要认得，不认识的写法原样保留 */
class MarkdownTest {
    private fun plain(md: String) = Markdown.toPlain(md)

    @Test
    fun boldAndNumberedList_areParsed() {
        val blocks = Markdown.parse(
            "**复盘（31:39，夜魇 43:20 胜）**\n\n1. **转折与节奏**：夜魇三核线上压制力强。\n\n2. **MVP与短板**：MVP 琼英碧灵。"
        )
        assertEquals(3, blocks.size)
        val title = blocks[0].runs.single()
        assertTrue(title.bold)
        assertEquals("复盘（31:39，夜魇 43:20 胜）", title.text)
        assertEquals("1.", blocks[1].marker)
        assertEquals("转折与节奏", blocks[1].runs.first().text)
        assertTrue(blocks[1].runs.first().bold)
        assertEquals("：夜魇三核线上压制力强。", blocks[1].runs.last().text)
        assertFalse(blocks[1].runs.last().bold)
        assertFalse(blocks[0].gap)
        assertTrue(blocks[1].gap)
        assertTrue(blocks[2].gap)
        assertEquals("2.", blocks[2].marker)
    }

    @Test
    fun noMarkdownMarkersSurviveInPlainText() {
        val md = "## 复盘\n\n- **优点**：推进快\n- *短板*：控制少\n\n1) **建议**：`BKB`\n\n参考 [攻略](https://example.com/a?b=1)。"
        val text = plain(md)
        assertFalse(text, text.contains("**") || text.contains("##") || text.contains("`") || text.contains("]("))
        assertEquals("复盘\n• 优点：推进快\n• 短板：控制少\n1. 建议：BKB\n参考 攻略。", text)
    }

    @Test
    fun bulletAndNumberedLists_keepTheirMarkers() {
        val bullets = Markdown.parse("- 一\n* 二\n+ 三")
        assertEquals(listOf("•", "•", "•"), bullets.map { it.marker })
        assertEquals(listOf("一", "二", "三"), bullets.map { it.runs.single().text })
        val numbered = Markdown.parse("1. 甲\n12) 乙\n3. 丙")
        assertEquals(listOf("1.", "12.", "3."), numbered.map { it.marker })
    }

    @Test
    fun headings_areMarkedAndHashesRemoved() {
        val one = Markdown.parse("### 核心问题").single()
        assertTrue(one.heading)
        assertEquals("核心问题", one.runs.single().text)
        assertEquals("不是标题 #123", Markdown.parse("不是标题 #123").single().runs.single().text)
    }

    @Test
    fun inlineStyles_andLinks() {
        val runs = Markdown.inline("普通 **加粗** *斜体* `代码` ***都有*** __下划线加粗__ [链接文字](https://example.com)")
        assertEquals(
            listOf("普通 ", "加粗", " ", "斜体", " ", "代码", " ", "都有", " ", "下划线加粗", " ", "链接文字"),
            runs.map { it.text }
        )
        assertTrue(runs[1].bold && !runs[1].italic)
        assertTrue(runs[3].italic && !runs[3].bold)
        assertTrue(runs[5].code)
        assertTrue(runs[7].bold && runs[7].italic)
        assertTrue(runs[9].bold)
        // 嵌套：加粗里还有斜体
        val nested = Markdown.inline("**外层 *内层* 结尾**")
        assertEquals(listOf("外层 ", "内层", " 结尾"), nested.map { it.text })
        assertTrue(nested.all { it.bold })
        assertTrue(nested[1].italic)
    }

    @Test
    fun consecutiveLines_staySeparate_andBlankLinesAddSpacing() {
        val blocks = Markdown.parse("第一行\n第二行\n\n第二段")
        assertEquals(3, blocks.size)
        assertFalse(blocks[1].gap)
        assertTrue(blocks[2].gap)
        assertEquals("第一行\n第二行\n第二段", plain("第一行\n第二行\n\n第二段"))
    }

    @Test
    fun unclosedOrAmbiguousMarkers_areKeptAsText() {
        assertEquals("**没闭合的加粗", plain("**没闭合的加粗"))
        assertEquals("只有一个 * 星号", plain("只有一个 * 星号"))
        assertEquals("5*3*2 = 30", plain("5*3*2 = 30"))
        assertEquals("hero_name_with_underscores", plain("hero_name_with_underscores"))
        assertEquals("`没闭合的代码", plain("`没闭合的代码"))
    }

    @Test
    fun horizontalRules_areDropped() {
        val blocks = Markdown.parse("上\n---\n***\n下")
        assertEquals(listOf("上", "下"), blocks.map { it.runs.single().text })
    }

    @Test
    fun lineEndings_andWhitespace_areNormalised() {
        val text = plain("  第一行 \r\n第二行\r\n\r\n第三行  ")
        assertEquals("第一行\n第二行\n第三行", text)
    }

    @Test
    fun emptyInput_givesNoBlocks() {
        assertTrue(Markdown.parse("").isEmpty())
        assertTrue(Markdown.parse("\n\n  \n").isEmpty())
    }
}
