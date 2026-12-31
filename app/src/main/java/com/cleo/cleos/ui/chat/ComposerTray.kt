package com.cleo.cleos.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.glass.*

@Composable
internal fun TrayDismissArea(close: () -> Unit) {
    // Behind the editor and tray, above messages. Never activate an obscured message.
    Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null,
        onClickLabel = "收起更多操作", onClick = close))
}

@Composable
internal fun GroupComposerTray(visible: Boolean, page: Backdrop, modifier: Modifier, mentions: Int, photos: Int, maxPhotos: Int, photoEnabled: Boolean,
    onMention: () -> Unit, onPhoto: () -> Unit, onCamera: () -> Unit) {
    ComposerTray(visible, page, modifier) {
        ComposerTrayAction(Icons.Rounded.AlternateEmail, if (mentions > 0) "点名 $mentions" else "点名",
            visible, description = "点名成员", onClick = onMention)
        ComposerTrayAction(Icons.Rounded.AddPhotoAlternate, if (photos > 0) "图片 $photos/$maxPhotos" else "图片",
            visible && photoEnabled, description = "发群图片", onClick = onPhoto)
        ComposerTrayAction(Icons.Rounded.PhotoCamera, "拍照", visible && photoEnabled, onClick = onCamera)
    }
}

@Composable
internal fun ComposerTray(visible: Boolean, backdrop: Backdrop, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val pivot = TransformOrigin(0f, 1f)
    AnimatedVisibility(
        visible, modifier,
        enter = fadeIn(tween(115)) +
            scaleIn(spring(dampingRatio = .68f, stiffness = Spring.StiffnessMediumLow), initialScale = .88f, transformOrigin = pivot) +
            slideInVertically(spring(dampingRatio = .72f, stiffness = Spring.StiffnessMediumLow)) { (it / 8).coerceAtMost(22) },
        exit = fadeOut(tween(105)) + scaleOut(tween(145), targetScale = .94f, transformOrigin = pivot) +
            slideOutVertically(tween(145)) { (it / 12).coerceAtMost(14) },
        label = "聊天更多操作",
    ) {
        GlassSurface(Modifier.width(208.dp).heightIn(max = 300.dp), backdrop = backdrop, style = LocalGlassPalette.current.floatingPanel,
            shape = GlassShape.Rounded(22.dp), contentPadding = PaddingValues(6.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()), content = content)
        }
    }
}

@Composable
internal fun ComposerTrayAction(icon: ImageVector, label: String, enabled: Boolean, description: String? = null, onClick: () -> Unit) {
    val palette = LocalGlassPalette.current
    val ink = palette.content.copy(alpha = if (enabled) 1f else .35f)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick)
        .padding(horizontal = 12.dp).then(if (description == null) Modifier else Modifier.semantics { contentDescription = description }),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(20.dp))
        Text(label, color = ink, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
