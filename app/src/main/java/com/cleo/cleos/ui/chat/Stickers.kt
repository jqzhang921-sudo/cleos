package com.cleo.cleos.ui.chat

import com.cleo.cleos.ui.common.ExpandableHint
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.cleo.cleos.ui.common.Avatar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import androidx.compose.material3.Slider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import com.cleo.cleos.data.MessageReaction
import com.cleo.cleos.data.MessageReactions
import com.cleo.cleos.data.StickerBook
import com.cleo.cleos.data.Stickers
import com.cleo.cleos.data.db.StickerEntity
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The collection the chat draws stickers from, by the names messages carry (StickerText). */
val LocalStickers = compositionLocalOf { StickerBook.EMPTY }

/** A sticker in the chat, on its longer side: about what chat apps show. */
internal val LocalStickerSize = compositionLocalOf { 120 }

/** A cell of the drawer, and the picture in it. */
private val CellPicture = 56.dp

/** The drawer's height: three rows and a bit of the fourth, so it reads as something to scroll. */
private val DrawerHeight = 250.dp

/** Times a moving sticker plays through before it rests; a tap plays it again. */
private const val PLAYS = 3

private fun sizeOf(s: StickerEntity, edge: Dp): Pair<Dp, Dp> {
    val ratio = (s.width.toFloat() / s.height.coerceAtLeast(1)).coerceIn(0.5f, 2f)
    return if (ratio >= 1f) edge to edge / ratio else edge * ratio to edge
}

/**
 * A sticker in a message: the picture on its own, no bubble around it, as chat apps show them.
 * A long press is the message's menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StickerView(sticker: StickerEntity, onLongClick: () -> Unit) {
    val c = appContainer()
    val (w, h) = sizeOf(sticker, LocalStickerSize.current.dp)
    val file = c.images.file(sticker.file)
    var failed by remember(file) { mutableStateOf(false) }
    if (failed || !file.isFile) {
        UnavailableSticker(sticker.name, onLongClick)
    } else if (sticker.animated) {
        MovingSticker(file, sticker.name, w, h, onLongClick)
    } else {
        AsyncImage(
            model = file,
            contentDescription = "表情包：${sticker.name}",
            contentScale = ContentScale.Fit,
            onError = { failed = true },
            modifier = Modifier
                .size(w, h)
                .clip(RoundedCornerShape(12.dp))
                .combinedClickable(interactionSource = null, indication = null, onClick = {}, onLongClick = onLongClick),
        )
    }
}

/** A failed/missing picture is a notice, not a chat bubble claiming a sticker was sent. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UnavailableSticker(name: String, onLongClick: () -> Unit) {
    val palette = LocalGlassPalette.current
    GlassSurface(Modifier.combinedClickable(onClick = {}, onLongClick = onLongClick), style = palette.notice,
        shape = GlassShape.Rounded(12.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
        Text("表情包不可用：$name", color = palette.contentSecondary, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MovingSticker(file: File, name: String, w: Dp, h: Dp, onLongClick: () -> Unit) {
    val edge = with(LocalDensity.current) { maxOf(w, h).roundToPx() }
    val painter = movingPainter(file, edge)
    if (painter == null) {
        AsyncImage(file, name, Modifier.size(w, h).combinedClickable(onClick = {}, onLongClick = onLongClick))
        return
    }
    Image(
        painter = painter,
        contentDescription = "表情包：$name",
        contentScale = ContentScale.Fit,
        modifier = Modifier.size(w, h).clip(RoundedCornerShape(12.dp))
            .combinedClickable(interactionSource = null, indication = null, onClick = painter::play, onLongClick = onLongClick),
    )
}

@Composable
internal fun ChatPicture(model: File, contentDescription: String?, modifier: Modifier, contentScale: ContentScale,
                         edge: Dp = 240.dp, plays: Int = PLAYS) {
    val painter = if (model.extension in setOf("gif", "webp"))
        movingPainter(model, with(LocalDensity.current) { edge.roundToPx() }, plays) else null
    if (painter == null) AsyncImage(model, contentDescription, modifier, contentScale = contentScale)
    else Image(painter, contentDescription, modifier, contentScale = contentScale)
}

@Composable
private fun movingPainter(file: File, edge: Int, plays: Int = PLAYS): MovingPainter? = androidx.compose.runtime.key(file, edge) {
    val decoded by produceState<Result<AnimatedImageDrawable>?>(null, file, edge) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val scale = min(1f, edge / max(info.size.width, info.size.height).toFloat())
                    if (scale < 1f) {
                        decoder.setTargetSize(
                            (info.size.width * scale).roundToInt().coerceAtLeast(1),
                            (info.size.height * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                } as? AnimatedImageDrawable ?: error("Not an animated sticker")
            }
        }
    }
    decoded?.getOrNull()?.let { remember(it, plays) { MovingPainter(it, plays) } }
}

/**
 * A sticker that moves, as a painter. It plays a few times and then rests on its last frame:
 * anything that keeps moving under the glass has the whole screen drawn again every frame, the
 * way the record on the listening bar did until it stopped turning between lines.
 */
private class MovingPainter(private val drawable: AnimatedImageDrawable, private val plays: Int) : Painter(), RememberObserver {
    private var frame by mutableIntStateOf(0)
    private val main = Handler(Looper.getMainLooper())
    private val callback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            frame++
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            main.postAtTime(what, `when`)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            main.removeCallbacks(what)
        }
    }

    override val intrinsicSize: Size get() = Size(drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())

    override fun DrawScope.onDraw() {
        // Read so that a new frame draws again.
        frame
        drawIntoCanvas { canvas ->
            drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
            drawable.draw(canvas.nativeCanvas)
        }
    }

    fun play() {
        drawable.stop()
        drawable.repeatCount = plays - 1
        drawable.start()
    }

    override fun onRemembered() {
        drawable.callback = callback
        play()
    }

    override fun onForgotten() {
        drawable.stop()
        drawable.callback = null
    }

    override fun onAbandoned() = onForgotten()
}

/** The emoji on a TA's message, under it; a tap opens the menu they are changed in. */
@Composable
fun ReactionChips(reactions: List<MessageReaction>, avatar: String?, letter: String, onClick: () -> Unit) {
    val palette = LocalGlassPalette.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    reactions.forEach { reaction -> GlassSurface(
        modifier = Modifier.clickable(interactionSource = null, indication = null, onClick = onClick),
        style = palette.notice,
        shape = GlassShape.Capsule,
        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(reaction.emoji, fontSize = 18.sp)
            Avatar(avatar, letter, 20.dp)
        }
    }
    }
    }
}

/** The row at the top of a TA message's menu: tap one to put it on, tap one that is on to take it off. */
@Composable
fun ReactionPicker(on: Set<String>, onPick: (String) -> Unit) {
    val palette = LocalGlassPalette.current
    Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        MessageReactions.OFFERED.forEach { e ->
            Box(
                Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (e in on) palette.accent.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable { onPick(e) },
                contentAlignment = Alignment.Center,
            ) {
                Text(e, fontSize = 21.sp)
            }
        }
    }
}

/**
 * The person's stickers, inside the input's glass above the text. A tap sends one, a long press
 * renames or deletes it, ＋ adds one from the gallery. The names show under the pictures: they
 * are all the TA gets of them.
 */
@Composable
fun StickerDrawer(
    stickers: List<StickerEntity>,
    onSend: (StickerEntity) -> Unit,
    onAdd: () -> Unit,
    onRename: (StickerEntity) -> Unit,
    onDelete: (StickerEntity) -> Unit,
    enabled: Boolean = true,
) {
    val palette = LocalGlassPalette.current
    val c = appContainer()
    val settings by c.settings.settings.collectAsStateWithLifecycle(com.cleo.cleos.data.AppSettings())
    var size by remember(settings.stickerSizeDp) { mutableIntStateOf(settings.stickerSizeDp) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(CellPicture + 12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(DrawerHeight)
            .padding(horizontal = 10.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "size", span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("聊天表情大小", color = palette.content, fontSize = 13.sp)
                Slider(value = size.toFloat(), valueRange = 48f..160f, steps = 27,
                    onValueChange = { size = it.roundToInt() },
                    onValueChangeFinished = {
                        val selected = size
                        c.appScope.launch { c.settings.update { it.copy(stickerSizeDp = selected) } }
                    }, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                Text("${size}dp", color = palette.contentSecondary, fontSize = 12.sp)
            }
        }
        item(key = "add") {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(CellPicture)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.content.copy(alpha = 0.08f))
                        .clickable(enabled = enabled, onClick = onAdd),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "加表情包", tint = palette.contentSecondary, modifier = Modifier.size(26.dp))
                }
                Text("加一张", color = palette.contentSecondary, fontSize = 11.sp, maxLines = 1)
            }
        }
        items(stickers, key = { it.id }) { s -> StickerCell(s, onSend, onRename, onDelete, enabled) }
        if (stickers.isEmpty()) {
            item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
                ExpandableHint(
                    "从相册加几张表情包，起个名字。TA 看不到图，是按名字认的，也会从这里挑着发给你（设置里「发表情包」开着的话）。",
                    color = palette.contentSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StickerCell(
    sticker: StickerEntity,
    onSend: (StickerEntity) -> Unit,
    onRename: (StickerEntity) -> Unit,
    onDelete: (StickerEntity) -> Unit,
    enabled: Boolean,
) {
    val palette = LocalGlassPalette.current
    val c = appContainer()
    var menu by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            // One cycle per visible cell keeps a drawer of animations from running indefinitely.
            ChatPicture(edge = CellPicture, plays = 1,
                model = c.images.file(sticker.file),
                contentDescription = sticker.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(CellPicture)
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(enabled = enabled, onClick = { onSend(sticker) }, onLongClick = { menu = true }),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("改名字和说明") }, onClick = {
                    menu = false
                    onRename(sticker)
                })
                DropdownMenuItem(text = { Text("删除") }, onClick = {
                    menu = false
                    onDelete(sticker)
                })
            }
        }
        Text(
            sticker.name,
            color = palette.contentSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(CellPicture + 8.dp),
        )
    }
}

/** Naming a sticker just picked, or renaming one: its picture, its name, a line about it. */
@Composable
fun StickerDialog(draft: StickerDraft, problem: String?, onSave: (String, String) -> Unit, onDismiss: () -> Unit) {
    val c = appContainer()
    val file: File
    val start: Pair<String, String>
    when (draft) {
        is StickerDraft.New -> {
            file = draft.picked.file
            start = "" to ""
        }
        is StickerDraft.Edit -> {
            file = c.images.file(draft.sticker.file)
            start = draft.sticker.name to draft.sticker.description
        }
    }
    var name by remember(draft) { mutableStateOf(start.first) }
    var about by remember(draft) { mutableStateOf(start.second) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (draft is StickerDraft.New) "新表情包" else "改表情包") },
        text = {
            // Short enough to stay above the keyboard, whose done key saves: the dialog's own
            // buttons end up under the keyboard on a phone.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChatPicture(edge = 64.dp,
                        model = file,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(64.dp),
                    )
                    ExpandableHint(
                        "TA 看不到图，是按名字和说明认的：名字起得像在说这张图，比如「兔子晕倒」。",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.replace("\n", "").take(Stickers.MAX_NAME) },
                    label = { Text("名字") },
                    singleLine = true,
                    isError = problem != null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = about,
                    onValueChange = { about = it.replace("\n", " ").take(Stickers.MAX_DESCRIPTION) },
                    label = { Text("说明（可以不写）") },
                    placeholder = { Text("图里是什么，比如：转着圈倒下") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onSave(name, about) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (problem != null) Text(problem, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name, about) }) { Text("存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Before a sticker goes: what becomes of the messages that sent it. */
@Composable
fun DeleteStickerDialog(sticker: StickerEntity, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删掉「${sticker.name}」？") },
        text = { Text("聊天里发过的这张会保留记录，并显示「表情包不可用」。", fontSize = 14.sp, lineHeight = 20.sp) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("删除") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
