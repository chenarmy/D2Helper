package com.d2pulse.app.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.Markdown
import com.d2pulse.app.ui.theme.LocalArco

/**
 * 显示 Markdown 格式的文本（AI 回复）：加粗 / 斜体 / 行内代码、标题、无序列表和有序列表。
 * 解析规则见 [Markdown]；解析不了的写法按原文显示，不会丢内容。
 */
@Composable
fun MarkdownText(
    markdown: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.5.sp,
    lineHeight: TextUnit = 22.sp
) {
    val arco = LocalArco.current
    val blocks = remember(markdown, arco) { Markdown.parse(markdown) }

    Text(
        text = buildAnnotatedString {
            blocks.forEachIndexed { index, block ->
                if (index > 0) append(if (block.gap) "\n\n" else "\n")
                if (block.marker.isNotEmpty()) {
                    withStyle(SpanStyle(color = arco.blue, fontWeight = FontWeight.SemiBold)) {
                        append(block.marker)
                    }
                    append(" ")
                }
                for (run in block.runs) {
                    val heading = block.heading
                    val styled = run.bold || run.italic || run.code || heading
                    if (styled) {
                        withStyle(
                            SpanStyle(
                                fontWeight = if (run.bold || heading) FontWeight.Bold else null,
                                fontStyle = if (run.italic) FontStyle.Italic else null,
                                fontFamily = if (run.code) FontFamily.Monospace else null,
                                fontSize = if (heading) fontSize * 1.15f else fontSize,
                                background = if (run.code) arco.fill2 else Color.Unspecified
                            )
                        ) {
                            append(run.text)
                        }
                    } else {
                        append(run.text)
                    }
                }
            }
        },
        color = color,
        fontSize = fontSize,
        lineHeight = lineHeight,
        modifier = modifier
    )
}
