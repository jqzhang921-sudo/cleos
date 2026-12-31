package com.cleo.cleos.desktop

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.awt.Cursor

internal data class ProviderPreset(
    val name: String,
    val baseUrl: String,
    val models: List<String>,
    val supportsVisionByDefault: Boolean = false,
    val allowHttpByDefault: Boolean = false,
)

internal val BuiltinProviderPresets = listOf(
    ProviderPreset("DeepSeek", "https://api.deepseek.com", listOf("deepseek-chat", "deepseek-reasoner")),
    ProviderPreset("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", listOf("glm-4.5-flash", "glm-4.5v"), supportsVisionByDefault = true),
    ProviderPreset("硅基流动", "https://api.siliconflow.cn/v1", listOf("deepseek-ai/DeepSeek-V3", "Qwen/Qwen2.5-VL-72B-Instruct")),
    ProviderPreset("OpenAI", "https://api.openai.com/v1", listOf("gpt-4o-mini", "gpt-4o"), supportsVisionByDefault = true),
    ProviderPreset("Kimi 月之暗面", "https://api.moonshot.cn/v1", listOf("kimi-k2-0711-preview", "moonshot-v1-8k-vision-preview")),
    ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", listOf("anthropic/claude-3.7-sonnet", "google/gemini-2.5-flash"), supportsVisionByDefault = true),
    ProviderPreset("Ollama 本地", "http://127.0.0.1:11434/v1", listOf("qwen2.5:7b", "llama3.2"), allowHttpByDefault = true),
)

@Composable
internal fun HairlineVerticalDivider(modifier: Modifier = Modifier) {
    val colors = LocalCleosColors.current
    Box(modifier.fillMaxHeight().width(1.dp).background(colors.border))
}

@Composable
internal fun HairlineHorizontalDivider(modifier: Modifier = Modifier) {
    val colors = LocalCleosColors.current
    Box(modifier.fillMaxWidth().height(1.dp).background(colors.border))
}

@Composable
internal fun VerticalPaneSplitter(
    onDragDp: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCleosColors.current
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val resizeCursor = remember { PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)) }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(5.dp)
            .hoverable(interaction)
            .pointerHoverIcon(resizeCursor)
            .pointerInput(density) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, dragAmount ->
                    change.consume()
                    onDragDp(dragAmount / density.density)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxHeight()
                .width(if (hovered || dragging) 2.dp else 1.dp)
                .background(if (hovered || dragging) colors.accent else colors.border),
        )
    }
}

@Composable
private fun cleosScrollbarStyle(): ScrollbarStyle {
    val colors = LocalCleosColors.current
    return ScrollbarStyle(
        minimalHeight = 28.dp,
        thickness = 6.dp,
        shape = RoundedCornerShape(3.dp),
        hoverDurationMillis = 180,
        unhoverColor = colors.subtle.copy(alpha = 0.28f),
        hoverColor = colors.muted.copy(alpha = 0.58f),
    )
}

@Composable
internal fun BoxScope.ThinVerticalScrollbar(state: LazyListState) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
        style = cleosScrollbarStyle(),
    )
}

@Composable
internal fun BoxScope.ThinVerticalScrollbar(state: ScrollState) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp),
        style = cleosScrollbarStyle(),
    )
}

internal val HandCursor = PointerIcon(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR))
