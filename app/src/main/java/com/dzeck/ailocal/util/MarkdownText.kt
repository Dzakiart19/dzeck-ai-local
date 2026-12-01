package com.dzeck.ailocal.util

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Lightweight markdown renderer for assistant messages. Supports bold, italic,
 * inline code, fenced code blocks, headings (# to ######), bullet/numbered
 * lists, blockquotes and [label](url) links (rendered as colored text).
 * Everything is plain Compose - no web view, no HTML.
 */
object Markdown {

    data class Inline(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val code: Boolean = false,
        val link: String? = null
    )

    sealed class Block {
        data class Paragraph(val inline: List<Inline>) : Block()
        data class Heading(val level: Int, val inline: List<Inline>) : Block()
        data class CodeBlock(val language: String?, val code: String) : Block()
        data class ListItem(val marker: String, val inline: List<Inline>) : Block()
        data class Quote(val inline: List<Inline>) : Block()
    }

    fun parse(text: String): List<Block> {
        val blocks = mutableListOf<Block>()
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        var index = 0
        val paragraphBuffer = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuffer.isEmpty()) return
            val joined = paragraphBuffer.joinToString(" ").trim()
            if (joined.isNotEmpty()) {
                blocks += Block.Paragraph(parseInline(joined))
            }
            paragraphBuffer.clear()
        }

        while (index < lines.size) {
            val raw = lines[index]
            val line = raw.trimEnd()
            val trimmed = line.trim()

            if (trimmed.isEmpty()) {
                flushParagraph()
                index++
                continue
            }

            // Fenced code block.
            if (trimmed.startsWith("```")) {
                flushParagraph()
                val language = trimmed.removePrefix("```").trim().takeIf { it.isNotEmpty() }
                val codeLines = mutableListOf<String>()
                index++
                while (index < lines.size && !lines[index].trim().startsWith("```")) {
                    codeLines += lines[index]
                    index++
                }
                // Skip the closing fence if present.
                if (index < lines.size) index++
                blocks += Block.CodeBlock(language, codeLines.joinToString("\n"))
                continue
            }

            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                flushParagraph()
                val level = headingMatch.groupValues[1].length
                val content = headingMatch.groupValues[2].trim()
                if (content.isNotEmpty()) {
                    blocks += Block.Heading(level, parseInline(content))
                }
                index++
                continue
            }

            val bulletMatch = BULLET_REGEX.matchEntire(trimmed)
            if (bulletMatch != null) {
                flushParagraph()
                blocks += Block.ListItem(bulletMatch.groupValues[1], parseInline(bulletMatch.groupValues[2]))
                index++
                continue
            }

            val orderedMatch = ORDERED_REGEX.matchEntire(trimmed)
            if (orderedMatch != null) {
                flushParagraph()
                blocks += Block.ListItem(orderedMatch.groupValues[1] + ".", parseInline(orderedMatch.groupValues[2]))
                index++
                continue
            }

            if (trimmed.startsWith(">")) {
                flushParagraph()
                blocks += Block.Quote(parseInline(trimmed.removePrefix(">").trim()))
                index++
                continue
            }

            paragraphBuffer += trimmed
            index++
        }
        flushParagraph()
        return blocks
    }

    /**
     * Parses inline styles. Note: the code-span scanner runs first so that
     * markdown markers inside backticks are preserved literally.
     */
    internal fun parseInline(text: String): List<Inline> {
        val output = mutableListOf<Inline>()
        val builder = StringBuilder()
        var bold = false
        var italic = false

        fun flush() {
            if (builder.isNotEmpty()) {
                output += Inline(builder.toString(), bold = bold, italic = italic)
                builder.clear()
            }
        }

        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '`' -> {
                    val closing = text.indexOf('`', index + 1)
                    if (closing > index) {
                        flush()
                        output += Inline(text.substring(index + 1, closing), code = true)
                        index = closing + 1
                    } else {
                        builder.append(char)
                        index++
                    }
                }
                char == '*' && index + 1 < text.length && text[index + 1] == '*' -> {
                    flush()
                    bold = !bold
                    index += 2
                }
                char == '*' -> {
                    flush()
                    italic = !italic
                    index++
                }
                char == '[' -> {
                    val labelEnd = text.indexOf(']', index + 1)
                    if (labelEnd > index && labelEnd + 1 < text.length && text[labelEnd + 1] == '(') {
                        val urlEnd = text.indexOf(')', labelEnd + 2)
                        if (urlEnd > labelEnd) {
                            flush()
                            val label = text.substring(index + 1, labelEnd)
                            val url = text.substring(labelEnd + 2, urlEnd)
                            output += Inline(label, link = url)
                            index = urlEnd + 1
                            continue
                        }
                    }
                    builder.append(char)
                    index++
                }
                else -> {
                    builder.append(char)
                    index++
                }
            }
        }
        flush()
        return output
    }

    private val HEADING_REGEX = Regex("^(#{1,6})\\s+(.*)$")
    private val BULLET_REGEX = Regex("^([-*+])\\s+(.*)$")
    private val ORDERED_REGEX = Regex("^(\\d{1,3})[.)]\\s+(.*)$")
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge
) {
    val blocks = remember(text) { Markdown.parse(text) }
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier = modifier) {
        blocks.forEachIndexed { blockIndex, block ->
            when (block) {
                is Markdown.Block.Paragraph -> {
                    Text(
                        text = annotated(block.inline, codeBackground),
                        style = style,
                        color = color,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                is Markdown.Block.Heading -> {
                    val fontSize = when {
                        block.level <= 1 -> 22.sp
                        block.level == 2 -> 20.sp
                        block.level == 3 -> 18.sp
                        else -> 16.sp
                    }
                    Text(
                        text = annotated(block.inline, codeBackground),
                        style = style.copy(fontSize = fontSize, fontWeight = FontWeight.SemiBold),
                        color = color,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = if (blockIndex == 0) 0.dp else 4.dp)
                    )
                }

                is Markdown.Block.CodeBlock -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(codeBackground, RoundedCornerShape(10.dp))
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        if (block.language != null) {
                            Text(
                                text = block.language,
                                style = style.copy(
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = Color.Gray
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        Text(
                            text = block.code,
                            style = style.copy(
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                fontFamily = FontFamily.Monospace
                            ),
                            color = color
                        )
                    }
                }

                is Markdown.Block.ListItem -> {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = block.marker,
                            style = style,
                            color = color,
                            modifier = Modifier.width(20.dp)
                        )
                        Text(
                            text = annotated(block.inline, codeBackground),
                            style = style,
                            color = color,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                is Markdown.Block.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp)
                    ) {
                        Spacer(
                            Modifier
                                .width(3.dp)
                                .height(18.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = annotated(block.inline, codeBackground),
                            style = style.copy(fontStyle = FontStyle.Italic),
                            color = color,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            if (blockIndex != blocks.lastIndex) {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun annotated(inlines: List<Markdown.Inline>, codeBackground: Color): AnnotatedString {
    val linkColor = MaterialTheme.colorScheme.primary
    return buildAnnotatedString {
        for (inline in inlines) {
            when {
                inline.code -> {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            background = codeBackground
                        )
                    ) { append(inline.text) }
                }

                inline.link != null -> {
                    withStyle(
                        SpanStyle(
                            color = linkColor,
                            textDecoration = TextDecoration.Underline
                        )
                    ) { append(inline.text) }
                }

                else -> {
                    var span = SpanStyle()
                    if (inline.bold) span = span.copy(fontWeight = FontWeight.Bold)
                    if (inline.italic) span = span.copy(fontStyle = FontStyle.Italic)
                    withStyle(span) { append(inline.text) }
                }
            }
        }
    }
}
