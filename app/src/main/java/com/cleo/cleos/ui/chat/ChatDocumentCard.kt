package com.cleo.cleos.ui.chat

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.MessageDocument
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

@Composable
internal fun ChatDocumentCard(
    file: MessageDocument,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    pages: List<Int> = emptyList(),
) {
    val palette = LocalGlassPalette.current
    GlassSurface(
        modifier.widthIn(max = 264.dp).clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClickLabel = "查看文件正文", onLongClick = onLongClick, onClick = onOpen),
        style = palette.card, shape = GlassShape.Rounded(18.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Icon(Icons.Rounded.Description, null, Modifier.size(23.dp), tint = palette.accentContent)
            Column(Modifier.weight(1f, fill = false)) {
                Text(file.name, color = palette.content, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when {
                    pages.isNotEmpty() -> "正文＋第 " + pages.joinToString("、") + " 页图" + if (onRemove != null) " · 可移除页图" else ""
                    file.name.endsWith(".pdf", true) -> "仅文字 · 公式和图形可能缺失"
                    onRemove == null -> "文字正文 · ${file.text.length} 字符"
                    else -> "发送后，模型会收到提取的文字"
                },
                    color = palette.contentSecondary, fontSize = 11.sp)
            }
            if (onRemove != null) IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Rounded.Close, "移除文件", modifier = Modifier.size(17.dp), tint = palette.contentSecondary)
            }
        }
    }
}

@Composable
internal fun ChatDocumentPreview(file: MessageDocument, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(file.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            SelectionContainer {
                Text(file.text, Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
