package com.cleo.cleos.ui.chat

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cleo.cleos.glass.LocalGlassPalette

internal val LocalPlainReplies = staticCompositionLocalOf { false }

@Composable
internal fun ReplySurface(
    plain: Boolean,
    modifier: Modifier = Modifier,
    mine: Boolean = false,
    minBodyHeight: Dp = 0.dp,
    content: @Composable (Color) -> Unit,
) {
    if (plain) {
        Box(Modifier.fillMaxWidth().then(modifier).padding(horizontal=6.dp,vertical=4.dp)) {
            content(LocalGlassPalette.current.content)
        }
    } else {
        ChatBubbleSurface(modifier=Modifier.widthIn(max=bubbleMaxWidth()).then(modifier),
            mine=mine,minBodyHeight=minBodyHeight,content=content)
    }
}

@Composable
internal fun ReplyActions(
    copy: MessageMenuAction, read: MessageMenuAction, reading: Boolean,
    quote: MessageMenuAction?, more: List<MessageMenuAction>, reactions: Set<String>,
    onReact: (String) -> Unit,
) {
    val palette=LocalGlassPalette.current
    var expanded by remember { mutableStateOf(false) }
    @Composable fun action(icon:ImageVector, item:MessageMenuAction, active:Boolean=false) {
        IconButton(onClick=item.run,modifier=Modifier.size(42.dp)) {
            Icon(icon,item.label,Modifier.size(16.dp),tint=if(active) palette.accentContent else palette.contentSecondary.copy(alpha = if (palette.dark) .54f else .46f))
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        action(Icons.Rounded.ContentCopy,copy)
        action(if(reading) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,read,reading)
        if(quote!=null) action(Icons.Rounded.FormatQuote,quote)
        Box {
            action(Icons.Rounded.MoreHoriz,MessageMenuAction("更多操作") { expanded=true })
            MessageActionMenu(expanded,{expanded=false},more,reactions,onReact)
        }
    }
}
