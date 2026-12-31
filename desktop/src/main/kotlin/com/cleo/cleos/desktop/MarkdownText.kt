package com.cleo.cleos.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal sealed interface MarkdownSegment {
    data class Prose(val raw: String) : MarkdownSegment
    data class CodeFence(val language: String, val code: String) : MarkdownSegment
}

internal fun splitMarkdownSegments(source: String): List<MarkdownSegment> {
    if (!source.contains("```")) return listOf(MarkdownSegment.Prose(source))
    val result = mutableListOf<MarkdownSegment>()
    val lines = source.split('\n')
    val buffer = StringBuilder()
    var inFence = false
    var fenceLang = ""
    val codeBuffer = StringBuilder()

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inFence) {
                if (buffer.isNotEmpty()) {
                    result += MarkdownSegment.Prose(buffer.toString().trimEnd('\n'))
                    buffer.setLength(0)
                }
                inFence = true
                fenceLang = trimmed.removePrefix("```").trim()
                codeBuffer.setLength(0)
            } else {
                result += MarkdownSegment.CodeFence(fenceLang, codeBuffer.toString().trimEnd('\n'))
                inFence = false
                fenceLang = ""
                codeBuffer.setLength(0)
            }
        } else if (inFence) {
            if (codeBuffer.isNotEmpty()) codeBuffer.append('\n')
            codeBuffer.append(line)
        } else {
            if (buffer.isNotEmpty()) buffer.append('\n')
            buffer.append(line)
        }
    }
    if (inFence) {
        // Unclosed streaming code fence
        result += MarkdownSegment.CodeFence(fenceLang, codeBuffer.toString())
    } else if (buffer.isNotEmpty()) {
        result += MarkdownSegment.Prose(buffer.toString())
    }
    return if (result.isEmpty()) listOf(MarkdownSegment.Prose(source)) else result
}

private val InlineTokenRegex = Regex("""(`[^`\n]+`|\*\*[^*\n]+\*\*)""")

internal fun buildInlineMarkdown(raw: String, codeBg: Color, accent: Color): AnnotatedString {
    // Fast path: when plain chat text contains no markdown syntax, preserve exact raw text 1:1
    if ('`' !in raw && "**" !in raw) return AnnotatedString(raw)
    return buildAnnotatedString {
        var cursor = 0
        for (match in InlineTokenRegex.findAll(raw)) {
            if (match.range.first > cursor) {
                append(raw.substring(cursor, match.range.first))
            }
            val token = match.value
            when {
                token.startsWith("`") && token.endsWith("`") && token.length >= 2 -> {
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = codeBg,
                            color = accent,
                            fontSize = 12.5.sp,
                        ),
                    )
                    append(token.substring(1, token.length - 1))
                    pop()
                }
                token.startsWith("**") && token.endsWith("**") && token.length >= 4 -> {
                    pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                    append(token.substring(2, token.length - 2))
                    pop()
                }
                else -> append(token)
            }
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) append(raw.substring(cursor))
    }
}

@Composable
internal fun ChatMarkdownText(
    text: String,
    color: Color,
    fontSize: TextUnit = 14.sp,
    lineHeight: TextUnit = 22.sp,
) {
    val colors = LocalCleosColors.current
    val segments = remember(text) { splitMarkdownSegments(text) }
    if (segments.size == 1 && segments[0] is MarkdownSegment.Prose) {
        val styled = remember(text, colors.codeBg, colors.accent) {
            buildInlineMarkdown(text, colors.codeBg, colors.accent)
        }
        SelectionContainer {
            Text(styled, color = color, fontSize = fontSize, lineHeight = lineHeight)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        segments.forEach { segment ->
            when (segment) {
                is MarkdownSegment.Prose -> if (segment.raw.isNotBlank()) {
                    val styled = remember(segment.raw, colors.codeBg, colors.accent) {
                        buildInlineMarkdown(segment.raw, colors.codeBg, colors.accent)
                    }
                    SelectionContainer {
                        Text(styled, color = color, fontSize = fontSize, lineHeight = lineHeight)
                    }
                }
                is MarkdownSegment.CodeFence -> CodeBlockCard(segment.language, segment.code)
            }
        }
    }
}

@Composable
private fun CodeBlockCard(language: String, code: String) {
    val colors = LocalCleosColors.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.codeBg)
            .border(1.dp, colors.border, RoundedCornerShape(8.dp)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(colors.border.copy(alpha = 0.45f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                language.ifBlank { "code" },
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = colors.muted,
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (copied) "已复制" else "复制代码",
                fontSize = 11.sp,
                color = if (copied) colors.accent else colors.muted,
                fontStyle = FontStyle.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .pointerHoverIcon(HandCursor)
                    .clickable {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                        scope.launch {
                            delay(1500)
                            copied = false
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        SelectionContainer {
            Text(
                code,
                color = colors.ink,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(12.dp),
            )
        }
    }
}
