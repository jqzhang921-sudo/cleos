package com.cleo.cleos.ui.call

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.CallPhase
import com.cleo.cleos.ai.CallState
import com.cleo.cleos.ai.GroupCallState
import com.cleo.cleos.glass.*
import com.cleo.cleos.ui.common.appContainer
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal fun groupCallStatus(st: GroupCallState): String {
    val name = st.members.firstOrNull { it.companionId == st.speakerId }?.name ?: "TA"
    return when {
        st.phase == CallPhase.Ended -> "通话已结束"
        st.needsResume -> "通话声音已暂停"
        st.held -> "声音被其他应用占用，正在等候"
        st.phase == CallPhase.Ringing -> "正在接通…"
        st.phase == CallPhase.Thinking && st.speakerId == null && st.typing -> "正在准备接话…"
        st.phase == CallPhase.Thinking && st.speakerId == null -> "正在听清你说的话…"
        st.phase == CallPhase.Thinking && st.preparingVoice -> "${name}在准备声音…"
        st.phase == CallPhase.Thinking -> "${name}在想…"
        st.phase == CallPhase.Speaking -> "${name}在说"
        st.typing -> "打字模式 · 麦克风已暂停"
        st.muted -> "话筒已静音"
        st.phase == CallPhase.Hearing -> "在听你说"
        else -> "说句话，停一下大家就会接话"
    }
}

/** An overlay, never a layout slot: minimizing a call must not resize the page underneath. */
@Composable
internal fun GroupCallOngoing(st: GroupCallState, onOpen: () -> Unit) {
    val calls = appContainer().groupCalls
    CallOngoing(st.session, "群通话", groupCallStatus(st), "返回群通话", onOpen,
        if (st.needsResume) calls::resumeAudio else null, accessibilityTitle = st.title)
}

@Composable
internal fun PrivateCallOngoing(st: CallState, onOpen: () -> Unit) {
    var now by remember(st.session) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(st.answeredAt) {
        if (st.answeredAt != null) while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val talked = st.answeredAt?.let { (now - it).coerceAtLeast(0L) }
    val calls = appContainer().calls
    CallOngoing(st.session, st.name.ifBlank { "语音通话" }, callStatus(st, talked), "返回语音通话", onOpen,
        if (st.needsResume) calls::resumeAudio else null)
}

@Composable
private fun CallOngoing(session: Long, title: String, status: String, openLabel: String, onOpen: () -> Unit,
                        resume: (() -> Boolean)?, accessibilityTitle: String = title) {
    val palette = LocalGlassPalette.current
    // Fractions keep a dragged capsule on screen when the keyboard or orientation changes.
    var horizontal by rememberSaveable(session) { mutableFloatStateOf(1f) }
    var vertical by rememberSaveable(session) { mutableFloatStateOf(0.18f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize()
        .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
        .padding(12.dp)) {
        val maxX = (constraints.maxWidth - size.width).coerceAtLeast(0).toFloat()
        val maxY = (constraints.maxHeight - size.height).coerceAtLeast(0).toFloat()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .offset { IntOffset((horizontal * maxX).roundToInt(), (vertical * maxY).roundToInt()) }
                .widthIn(max = if (resume == null) 144.dp else 222.dp)
                .onSizeChanged { size = it }
                .pointerInput(session, maxX, maxY) {
                    detectDragGestures { change, delta ->
                        change.consume()
                        horizontal = if (maxX > 0) (horizontal + delta.x / maxX).coerceIn(0f, 1f) else horizontal
                        vertical = if (maxY > 0) (vertical + delta.y / maxY).coerceIn(0f, 1f) else vertical
                    }
                }
        ) {
            GlassButton(onOpen, LocalWallpaperBackdrop.current,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .semantics { contentDescription = openLabel; stateDescription = "$accessibilityTitle，$status" },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Call, null, tint = palette.content, modifier = Modifier.size(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, color = palette.content, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(status, color = palette.contentSecondary, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = palette.contentSecondary, modifier = Modifier.size(16.dp))
                }
            }
            if (resume != null) {
                val context = androidx.compose.ui.platform.LocalContext.current
                GlassButton({
                    if (!resume()) android.widget.Toast.makeText(context,
                        "暂时无法恢复，请暂停其他音频再试", android.widget.Toast.LENGTH_SHORT).show()
                }, LocalWallpaperBackdrop.current,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "恢复通话声音" },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)) {
                    Text("恢复", color = palette.accentContent, fontSize = 14.sp, maxLines = 1)
                }
            }
        }
    }
}
