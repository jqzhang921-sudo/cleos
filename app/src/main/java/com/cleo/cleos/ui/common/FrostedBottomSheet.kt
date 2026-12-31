package com.cleo.cleos.ui.common

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.glass.frostedGlass
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FrostedBottomSheet(
    onDismissRequest: () -> Unit,
    contentModifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalGlassPalette.current
    val backdrop = LocalWallpaperBackdrop.current
    val surface = MaterialTheme.colorScheme.surface
    val tint = when {
        Build.VERSION.SDK_INT < 31 -> 0.93f
        palette.dark -> 0.71f
        else -> 0.64f
    }
    val glass = remember(palette.card, surface, tint) {
        palette.card.copy(blur = 20.dp, tint = surface.copy(alpha = tint))
    }
    val scope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = Color.Transparent,
        contentColor = palette.content,
        dragHandle = null,
        // Inset consumption that follows the drag offset must not affect the measured sheet size.
        // The real bottom inset is applied inside the surface and stays the same at each stop.
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Column(
            Modifier.fillMaxWidth().then(contentModifier)
                .frostedGlass(backdrop, glass)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        ) {
            Box(
                Modifier.fillMaxWidth().height(36.dp).semantics {
                    contentDescription = "拖动面板"
                    if (sheetState.hasPartiallyExpandedState && sheetState.hasExpandedState) {
                        if (sheetState.currentValue == SheetValue.PartiallyExpanded) {
                            expand("展开面板") { scope.launch { sheetState.expand() }; true }
                        } else {
                            collapse("收起面板") { scope.launch { sheetState.partialExpand() }; true }
                        }
                    }
                    dismiss("关闭面板") {
                        scope.launch {
                            sheetState.hide()
                            if (!sheetState.isVisible) onDismissRequest()
                        }
                        true
                    }
                },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width = 32.dp, height = 4.dp)
                    .background(palette.contentSecondary.copy(alpha = 0.38f), CircleShape))
            }
            content()
        }
    }
}
