package com.cleo.cleos.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.WebSources
import com.cleo.cleos.glass.LocalGlassPalette
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun MessageWebSources(messageId: Long, encoded: String?) {
    if (encoded == null) return
    val sources = remember(encoded) {
        WebSources.decode(encoded).mapNotNull { source ->
            val url = source.url.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
            url?.let { source to it }
        }
    }
    if (sources.isEmpty()) return
    val palette = LocalGlassPalette.current
    val uriHandler = LocalUriHandler.current
    var expanded by rememberSaveable(messageId) { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = !expanded }) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("参考来源 · ${sources.size}", color = palette.accentContent, fontSize = 12.sp)
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    null, Modifier.size(16.dp), tint = palette.accentContent)
            }
        }
        if (expanded) for ((source, url) in sources) {
            TextButton(onClick = { runCatching { uriHandler.openUri(url.toString()) } }) {
                Column {
                    Text(source.title.ifBlank { url.host }, color = palette.accentContent,
                        fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(url.host, color = palette.contentSecondary, fontSize = 11.sp)
                }
            }
        }
    }
}
