package com.cleo.cleos.ui.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.FeedPostRules
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.FrostedBottomSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedPostComposerSheet(
    topics: Boolean,
    draft: String,
    photos: List<MessageImage>,
    busy: Boolean,
    problem: String?,
    onEdit: (String) -> Unit,
    onAddPhotos: () -> Unit,
    onOpenImage: (String) -> Unit,
    onRemovePhoto: (MessageImage) -> Unit,
    onDismiss: () -> Unit,
    onPublish: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val canDismiss by rememberUpdatedState(!busy)
    val sheet = rememberModalBottomSheetState(confirmValueChange = { it != SheetValue.Hidden || canDismiss })
    FrostedBottomSheet(
        onDismissRequest = { if (canDismiss) onDismiss() },
        contentModifier = Modifier.fillMaxHeight(0.91f),
        sheetState = sheet,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (topics) "发话题" else "发朋友圈", Modifier.weight(1f),
                color = palette.content, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onPublish, enabled = !busy && (draft.isNotBlank() || photos.isNotEmpty())) {
                Text(if (busy) "处理中…" else "发布")
            }
            IconButton(onClick = onDismiss, enabled = !busy) {
                Icon(Icons.Rounded.Close, "关闭编辑")
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 22.dp), color = palette.content.copy(alpha = 0.10f))
        Column(
            Modifier.fillMaxWidth().weight(1f).imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                draft,
                onEdit,
                modifier = Modifier.fillMaxWidth().onFocusChanged {
                    if (it.isFocused && sheet.hasExpandedState) scope.launch { sheet.expand() }
                },
                minLines = 4,
                maxLines = 8,
                enabled = !busy,
                placeholder = { Text("分享你的想法…") },
            )
            if (photos.isNotEmpty()) {
                FeedPhotos(photos, onOpenImage, compact = true, onRemove = onRemovePhoto.takeUnless { busy })
            }
            TextButton(onClick = onAddPhotos, enabled = !busy && photos.size < FeedPostRules.MAX_PHOTOS) {
                Icon(Icons.Rounded.AddPhotoAlternate, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
                Text("添加照片 · ${photos.size}/${FeedPostRules.MAX_PHOTOS}")
            }
            problem?.let { Text(it, color = palette.error, fontSize = 13.sp) }
        }
    }
}
