package com.d2pulse.app.domain

/** 一段同样格式的文字 */
data class MdRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false
)

/**
 * 一个块：标题、列表项或普通的一行。
 * @property heading 是否为 Markdown 标题（# 开头）
 * @property marker 列表符号（"•" 或 "1."），普通段落为空
 * @property gap 块前需要空一行（原文这里是空行）
 */
data class MdBlock(
    val runs: List<MdRun>,
    val heading: Boolean = false,
    val marker: String = "",
    val gap: Boolean = false
)

/**
 * 把 AI 回复里的 Markdown 拆成带格式的块。只认聊天回复里常见的写法：
 * 标题（#）、无序 / 有序列表、**加粗**、__加粗__、*斜体*、`代码`、链接（只保留文字）、分隔线。
 * 不认识或没闭合的写法按普通文字原样保留，所以不会因为格式问题丢内容。
 */
object Markdown {
    private val HR = Regex("^(-{3,}|\\*{3,}|_{3,})$")
    private val HEADING = Regex("^(#{1,6})\\s+(.*)$")
    private val BULLET = Regex("^[-*+]\\s+(.*)$")
    private val NUMBERED = Regex("^(\\d{1,3})[.)]\\s+(.*)$")

    fun parse(source: String): List<MdBlock> {
        val blocks = ArrayList<MdBlock>()
        var gap = false
        for (raw in source.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = raw.trim()
            when {
                line.isEmpty() -> gap = true
                HR.matches(line) -> gap = true
                else -> {
                    val heading = HEADING.matchEntire(line)
                    val bullet = BULLET.matchEntire(line)
                    val numbered = NUMBERED.matchEntire(line)
                    val (text, marker, isHeading) = when {
                        heading != null -> Triple(heading.groupValues[2], "", true)
                        bullet != null -> Triple(bullet.groupValues[1], "•", false)
                        numbered != null -> Triple(numbered.groupValues[2], numbered.groupValues[1] + ".", false)
                        else -> Triple(line, "", false)
                    }
                    blocks += MdBlock(inline(text), isHeading, marker, gap && blocks.isNotEmpty())
                    gap = false
                }
            }
        }
        return blocks
    }

    /** 解析一行里的行内格式。[bold] / [italic] 是外层已经生效的样式 */
    fun inline(text: String, bold: Boolean = false, italic: Boolean = false): List<MdRun> {
        val runs = ArrayList<MdRun>()
        val buffer = StringBuilder()

        fun flush() {
            if (buffer.isNotEmpty()) {
                runs += MdRun(buffer.toString(), bold, italic)
                buffer.setLength(0)
            }
        }

        var i = 0
        while (i < text.length) {
            val c = text[i]
            // `代码`
            if (c == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    flush()
                    runs += MdRun(text.substring(i + 1, end).trim(), bold, italic, code = true)
                    i = end + 1
                    continue
                }
            }
            // ***粗斜体***
            if (text.startsWith("***", i)) {
                val end = text.indexOf("***", i + 3)
                if (end > i + 3) {
                    flush()
                    runs += inline(text.substring(i + 3, end), bold = true, italic = true)
                    i = end + 3
                    continue
                }
            }
            // **加粗** / __加粗__
            val boldToken = when {
                text.startsWith("**", i) -> "**"
                text.startsWith("__", i) -> "__"
                else -> null
            }
            if (boldToken != null) {
                val end = text.indexOf(boldToken, i + 2)
                if (end > i + 2) {
                    flush()
                    runs += inline(text.substring(i + 2, end), bold = true, italic = italic)
                    i = end + 2
                    continue
                }
            }
            // *斜体*：星号前面不能是字母或数字，避免把 5*3*2 之类当成斜体；闭合星号后面不能再跟星号（那是加粗的一部分）
            if (c == '*' && (i == 0 || !text[i - 1].isLetterOrDigit())) {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1 && (end + 1 >= text.length || text[end + 1] != '*')) {
                    flush()
                    runs += inline(text.substring(i + 1, end), bold = bold, italic = true)
                    i = end + 1
                    continue
                }
            }
            // [文字](链接)：只保留文字
            if (c == '[') {
                val labelEnd = text.indexOf("](", i + 1)
                if (labelEnd > i) {
                    val urlEnd = text.indexOf(')', labelEnd + 2)
                    if (urlEnd > labelEnd) {
                        flush()
                        runs += inline(text.substring(i + 1, labelEnd), bold, italic)
                        i = urlEnd + 1
                        continue
                    }
                }
            }
            buffer.append(c)
            i++
        }
        flush()
        return runs
    }

    /** 供测试使用：把解析结果拼回纯文本（去掉所有 Markdown 标记） */
    fun toPlain(source: String): String = parse(source).joinToString("\n") { block ->
        val body = block.runs.joinToString("") { it.text }
        if (block.marker.isEmpty()) body else "${block.marker} $body"
    }
}
