package com.keltam.kore.agent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

@Immutable
private sealed interface MarkdownBlock {
    data class Paragraph(
        val text: String,
    ) : MarkdownBlock

    data class Heading(
        val level: Int,
        val text: String,
    ) : MarkdownBlock

    data class ListItem(
        val marker: String,
        val text: String,
    ) : MarkdownBlock

    data class Code(
        val text: String,
    ) : MarkdownBlock
}

private val headingPattern = Regex(pattern = """(#{1,6})\s+(.+)""")
private val listPattern = Regex(pattern = """([-+*]|[0-9]+[.)])\s+(.+)""")
private val fencePattern = Regex(pattern = """(`{3,}|~{3,})(.*)""")

// Un delimitador ocupa toda su secuencia. Así una negrita abierta no se convierte en cursiva.
private val inlinePattern = Regex(
    pattern = """`([^`]+)`|\*\*([^*\s](?:[^*]*[^*\s])?)\*\*(?!\*)""" +
        """|__([^_\s](?:[^_]*[^_\s])?)__(?![\w_])""" +
        """|\*([^*\s](?:[^*]*[^*\s])?)\*(?!\*)""" +
        """|_([^_\s](?:[^_]*[^_\s])?)_(?![\w_])""",
)

private fun markdownBlocks(source: String): List<MarkdownBlock> = buildList {
    val paragraph = mutableListOf<String>()

    fun flush() {
        if (paragraph.isEmpty()) {
            return
        }
        add(element = MarkdownBlock.Paragraph(text = paragraph.joinToString(separator = " ")))
        paragraph.clear()
    }

    val lines = source.lineSequence().iterator()
    while (lines.hasNext()) {
        val original = lines.next()
        val line = original.trim()
        val fence = fencePattern.matchEntire(input = line)
        val heading = headingPattern.matchEntire(input = line)
        val listItem = listPattern.matchEntire(input = line)
        when {
            fence != null -> {
                flush()
                val marker = fence.groupValues[1]
                val code = mutableListOf<String>()
                var closed = false
                while (lines.hasNext()) {
                    val codeLine = lines.next()
                    val end = codeLine.trim()
                    if (end.length >= marker.length && end.all { it == marker.first() }) {
                        closed = true
                        break
                    }
                    code += codeLine
                }
                if (!closed) {
                    code.add(
                        index = 0,
                        element = original,
                    )
                }
                add(element = MarkdownBlock.Code(text = code.joinToString(separator = "\n")))
            }
            heading != null -> {
                flush()
                add(
                    element = MarkdownBlock.Heading(
                        level = heading.groupValues[1].length,
                        text = heading.groupValues[2],
                    ),
                )
            }
            listItem != null -> {
                flush()
                val marker = listItem.groupValues[1]
                add(
                    element = MarkdownBlock.ListItem(
                        marker = if (marker.first().isDigit()) marker else "•",
                        text = listItem.groupValues[2],
                    ),
                )
            }
            line.isBlank() -> flush()
            else -> paragraph += line
        }
    }
    flush()
}

internal fun markdownInline(
    text: String,
    style: AgentChatStyle,
) = buildAnnotatedString {
    val code = style.code.toSpanStyle().copy(background = style.container)
    val bold = SpanStyle(fontWeight = FontWeight.Bold)
    val italic = SpanStyle(fontStyle = FontStyle.Italic)
    var cursor = 0
    var searchFrom = 0
    while (searchFrom < text.length) {
        val match = inlinePattern.find(
            input = text,
            startIndex = searchFrom,
        ) ?: break
        val start = match.range.first
        val previous = text.getOrNull(index = start - 1)
        val startsInsideDelimiter = when (text[start]) {
            '*' -> previous == '*'
            '_' -> previous != null && (
                previous == '_' || previous in 'a'..'z' ||
                    previous in 'A'..'Z' || previous in '0'..'9'
            )
            else -> false
        }
        if (startsInsideDelimiter) {
            searchFrom = start + 1
            continue
        }
        append(
            text = text.substring(
                startIndex = cursor,
                endIndex = match.range.first,
            ),
        )
        val groups = match.groupValues
        when {
            groups[1].isNotEmpty() -> withStyle(style = code) { append(text = groups[1]) }
            groups[2].isNotEmpty() -> withStyle(style = bold) { append(text = groups[2]) }
            groups[3].isNotEmpty() -> withStyle(style = bold) { append(text = groups[3]) }
            else -> withStyle(style = italic) { append(text = groups[4].ifEmpty { groups[5] }) }
        }
        cursor = match.range.last + 1
        searchFrom = cursor
    }
    append(text = text.substring(startIndex = cursor))
}

@Composable
internal fun AgentChatMarkdown(
    source: String,
    style: AgentChatStyle,
) {
    val blocks = remember(key1 = source) { markdownBlocks(source = source) }
    Column(verticalArrangement = Arrangement.spacedBy(space = style.gap)) {
        for (block in blocks) {
            MarkdownBlockContent(
                block = block,
                style = style,
            )
        }
    }
}

@Composable
private fun MarkdownBlockContent(
    block: MarkdownBlock,
    style: AgentChatStyle,
) {
    val body = style.body.copy(color = style.text)
    when (block) {
        is MarkdownBlock.Paragraph -> BasicText(
            text = rememberInline(
                text = block.text,
                style = style,
            ),
            style = body,
        )
        is MarkdownBlock.Heading -> BasicText(
            text = rememberInline(
                text = block.text,
                style = style,
            ),
            modifier = Modifier.semantics { heading() },
            style = style.title
                .copy(
                    color = style.text,
                    letterSpacing = 0.sp,
                ).let {
                    val size = if (it.fontSize.isSpecified) it.fontSize else body.fontSize
                    if (size.isSpecified) it.copy(fontSize = size * (1f + (6 - block.level) * 0.06f)) else it
                },
        )
        is MarkdownBlock.ListItem -> Row(horizontalArrangement = Arrangement.spacedBy(space = style.gap)) {
            BasicText(
                text = block.marker,
                style = body,
            )
            BasicText(
                text = rememberInline(
                    text = block.text,
                    style = style,
                ),
                modifier = Modifier.weight(weight = 1f),
                style = body,
            )
        }
        is MarkdownBlock.Code -> BasicText(
            text = block.text,
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape = style.controlShape)
                .background(color = style.container)
                .horizontalScroll(state = rememberScrollState())
                .padding(all = style.gap),
            style = style.code.copy(color = style.text),
        )
    }
}

@Composable
private fun rememberInline(
    text: String,
    style: AgentChatStyle,
) = remember(
    key1 = text,
    key2 = style.code,
    key3 = style.container,
) {
    markdownInline(
        text = text,
        style = style,
    )
}
