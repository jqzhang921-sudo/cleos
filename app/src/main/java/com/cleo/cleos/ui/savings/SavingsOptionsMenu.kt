package com.cleo.cleos.ui.savings

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.cleo.cleos.glass.Backdrop
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette

internal data class SavingsOption(
    val label: String,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val select: () -> Unit,
)

@Composable
internal fun SavingsOptionsMenu(backdrop: Backdrop, motion: Boolean, options: List<SavingsOption>) {
    val palette = LocalGlassPalette.current
    var expanded by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (expanded || !motion) 1f else .9f,
        animationSpec = when {
            !motion -> snap()
            expanded -> spring(dampingRatio = .66f, stiffness = Spring.StiffnessMedium)
            else -> tween(120)
        },
        label = "wallet options",
    )
    Box {
        GlassIconButton(Icons.Rounded.MoreHoriz, "卡片菜单", { expanded = true }, backdrop)
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(216.dp),
            offset = DpOffset(0.dp, 6.dp),
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            shape = RoundedCornerShape(20.dp),
        ) {
            GlassSurface(
                Modifier.fillMaxWidth().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(1f, 0f)
                },
                backdrop = backdrop,
                style = palette.card.copy(tint = palette.card.tint.copy(alpha = .82f)),
                shape = GlassShape.Rounded(20.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                Column {
                    for (option in options) {
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            enabled = expanded && option.enabled,
                            colors = MenuDefaults.itemColors(
                                textColor = if (option.destructive) palette.error else palette.content,
                                disabledTextColor = palette.contentSecondary.copy(alpha = .55f),
                            ),
                            onClick = {
                                expanded = false
                                option.select()
                            },
                        )
                    }
                }
            }
        }
    }
}
