package com.cleo.cleos.ui.savings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.launch

internal enum class TicketColors(
    val key: String, val label: String, val paper: Color, val ink: Color, val muted: Color, val seal: Color,
) {
    Cream("cream", "奶油信纸", Color(0xFFFFFAED), Color(0xFF203D37), Color(0xFF536760), Color(0xFFB14434)),
    Rose("rose", "玫瑰牛奶", Color(0xFFFFE5EB), Color(0xFF53283B), Color(0xFF795061), Color(0xFFAA304F)),
    Lilac("lilac", "紫藤花", Color(0xFFEEE6FF), Color(0xFF392C57), Color(0xFF64547B), Color(0xFF7642A3)),
    Sky("sky", "晴空蓝", Color(0xFFDDEFFF), Color(0xFF153557), Color(0xFF405D79), Color(0xFF205E9E)),
    Mint("mint", "薄荷茶", Color(0xFFDFF5E9), Color(0xFF163C35), Color(0xFF40645A), Color(0xFF126B57)),
    Moon("moon", "月光来信", Color(0xFF212541), Color(0xFFFFF5DD), Color(0xFFC4C8E8), Color(0xFFFFCF8A)),
    Pine("pine", "夜松", Color(0xFF202E2B), Color(0xFFFCF5E4), Color(0xFFBFCBC5), Color(0xFFFFAB92));

    companion object {
        fun resolve(key: String, dark: Boolean) = entries.find { it.key == key } ?: if (dark) Pine else Cream
    }
}

@Composable
internal fun ticketColorPicker(dark: Boolean): TicketColors {
    val settings = appContainer().settings
    val key by settings.ticketColor.collectAsStateWithLifecycle("auto")
    val scope = rememberCoroutineScope()
    val current = TicketColors.resolve(key, dark)
    val auto = TicketColors.entries.none { it.key == key }
    val text = LocalGlassPalette.current.content
    Column(Modifier.fillMaxWidth()) {
        Text("小票配色  ·  " + if (auto) "跟随外观" else current.label, color = text, fontSize = 13.sp)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val slot = (maxWidth / (TicketColors.entries.size + 1)).coerceIn(40.dp, 48.dp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.SpaceBetween) {
                for (swatch in listOf(null) + TicketColors.entries) {
                    val selected = if (swatch == null) auto else !auto && swatch == current
                    val name = swatch?.label ?: "跟随外观"
                    Box(Modifier.width(slot).height(48.dp).clip(CircleShape)
                        .semantics { contentDescription = name }
                        .selectable(selected, role = Role.RadioButton) {
                            scope.launch { settings.setTicketColor(swatch?.key ?: "auto") }
                        }, contentAlignment = Alignment.Center) {
                        val fill = if (swatch == null) Modifier.background(Brush.linearGradient(
                            .49f to TicketColors.Cream.paper, .51f to TicketColors.Pine.paper), CircleShape)
                        else Modifier.background(swatch.paper, CircleShape)
                        Box(Modifier.size(39.dp).then(if (selected) Modifier.border(1.5.dp, text, CircleShape) else Modifier)
                            .padding(4.dp).then(fill).border(1.dp, text.copy(alpha = .2f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (selected && swatch != null) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = swatch.ink)
                        }
                    }
                }
            }
        }
    }
    return current
}
