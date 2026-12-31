package com.cleo.cleos.ui.common

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.glass.LocalGlassPalette

@Composable
internal fun ExpandableHint(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalGlassPalette.current.contentSecondary,
    fontSize: TextUnit = 12.sp,
    lineHeight: TextUnit = 18.sp,
) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    val style = LocalTextStyle.current.merge(TextStyle(color = color, fontSize = fontSize, lineHeight = lineHeight))
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val motion = systemMotionEnabled()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val canExpand = remember(text, style, width, measurer) {
            measurer.measure(text, style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = width)).hasVisualOverflow
        }
        val expanded = canExpand && open
        val toggle = if (canExpand) {
            Modifier.clickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClickLabel = if (expanded) "收起说明" else "展开说明",
            ) { open = !expanded }.semantics { stateDescription = if (expanded) "已展开" else "已收起" }
        } else Modifier
        val resize = if (canExpand && motion) Modifier.animateContentSize(tween(170)) else Modifier
        Row(
            Modifier.fillMaxWidth().then(toggle).then(resize),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text,
                modifier = Modifier.weight(1f),
                style = style,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (canExpand) {
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            }
        }
    }
}
