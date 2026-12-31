package com.cleo.cleos.ui.chat

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.DetailSheet
import com.cleo.cleos.data.PhotoCredit
import com.cleo.cleos.data.LongChatText
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun PhotoAttribution(credit: PhotoCredit, modifier: Modifier = Modifier) {
    val palette = LocalGlassPalette.current
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val links = buildAnnotatedString {
        listOf("查看来源" to credit.pageUrl, credit.license to credit.licenseUrl).forEachIndexed { index, (label, url) ->
            if (index > 0) append(" · ")
            val valid = url.toHttpUrlOrNull()?.let { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } == true
            if (valid) withLink(LinkAnnotation.Url(url,
                TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))) {
                runCatching { uriHandler.openUri(url) }.onFailure {
                    Toast.makeText(context, "链接暂时打不开", Toast.LENGTH_SHORT).show()
                }
            }) { append(label) } else append(label)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(credit.title, color = palette.content, fontSize = 12.sp, lineHeight = 17.sp)
        Text("作者：${credit.creator}", color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        Text(links, color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        credit.previewNote?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp) }
    }
}

/** A tap opens only the URL span; the rest of the bubble retains its message menu. */
@Composable
internal fun MessageText(text: String, color: Color, style: TextStyle, modifier: Modifier = Modifier, narration: Boolean = false, render: Boolean = true) {
    if (text.length > LongChatText.PREVIEW_CHARS || LongChatText.isStoredPreview(text)) {
        Column(modifier) {
            Text(LongChatText.preview(text).removeSuffix("\n${LongChatText.STORED_PREVIEW}"), color = color,
                style = style, maxLines = 14, overflow = TextOverflow.Ellipsis)
            Text("长消息预览", color = color.copy(alpha = color.alpha * .78f), fontSize = 12.sp)
        }
        return
    }
    val lines = remember(text, narration) { if (narration) MessageNarration.lines(text) else emptyList() }
    if (lines.any { it.aside }) {
        Column(modifier) {
            val groups = remember(lines) {
                buildList {
                    var prose = mutableListOf<String>()
                    fun flush() { if (prose.isNotEmpty()) { add(MessageNarration.Line(prose.joinToString("\n"), false)); prose = mutableListOf() } }
                    lines.forEach { if (it.aside) { flush(); add(it) } else prose.add(it.text) }
                    flush()
                }
            }
            groups.forEach { line ->
                val asideStyle = if (line.aside) style.copy(
                    fontFamily = FontFamily.Serif, fontStyle = FontStyle.Normal, fontWeight = FontWeight.Normal,
                    fontSize = style.fontSize * .92f, lineHeight = style.lineHeight,
                ) else style
                LinkedMessageText(line.text, if (line.aside) color.copy(alpha = color.alpha * .76f) else color,
                    asideStyle, if (line.aside) Modifier.padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp) else Modifier, render)
            }
        }
    } else LinkedMessageText(text, color, style, modifier, render)
}

@Composable
private fun LinkedMessageText(text: String, color: Color, style: TextStyle, modifier: Modifier = Modifier, render: Boolean = true) {
    val rendering = LocalMessageRendering.current
    if (render && rendering.enabled && style.fontFamily != FontFamily.Monospace && remember(text) { MessageMarkup.needsRendering(text) }) {
        RichMessageText(text, color, style, modifier) { PlainLinkedMessageText(text, color, style) }
    } else PlainLinkedMessageText(text, color, style, modifier)
}

@Composable
private fun PlainLinkedMessageText(text: String, color: Color, style: TextStyle, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val parts = remember(text) { ChatLinks.parts(text) }
    val linked = remember(parts, color, uriHandler, context) {
        buildAnnotatedString {
            parts.forEach { part ->
                val url = part.url
                if (url == null) append(part.text)
                else withLink(LinkAnnotation.Url(url,
                    TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.Medium))) {
                    runCatching { uriHandler.openUri(url) }.onFailure {
                        Toast.makeText(context, "链接暂时打不开，可以长按消息复制", Toast.LENGTH_SHORT).show()
                    }
                }) { append(part.text) }
            }
        }
    }
    Text(linked, color = color, style = style, modifier = modifier)
}

@Composable
internal fun SelectMessageTextSheet(text: String, style: TextStyle, onDismiss: () -> Unit) {
    val palette = LocalGlassPalette.current
    DetailSheet("选择文字", onDismiss) {
        Text("长按文字，拖动两端选取，再点复制", color = palette.contentSecondary, fontSize = 12.sp)
        // One eagerly composed text keeps selections intact across scroll boundaries.
        SelectionContainer {
            Text(text, color = palette.content, style = style, modifier = Modifier.fillMaxWidth())
        }
    }
}
