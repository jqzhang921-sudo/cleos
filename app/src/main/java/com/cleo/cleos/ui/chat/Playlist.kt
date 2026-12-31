package com.cleo.cleos.ui.chat

import android.app.SearchManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.platform.LocalDensity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlin.math.roundToInt
import com.cleo.cleos.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.MusicApps
import com.cleo.cleos.data.*
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class PlaylistState {
    var open by mutableStateOf(false)
    var edit by mutableStateOf<SharedSong?>(null)
    var remove by mutableStateOf<SharedSong?>(null)
}

private val plum = Color(0xFF202034)
private val muted = Color(0xFF565469)
private val paper = Color(0xFFFFF8F2)
private val stamp = DateTimeFormatter.ofPattern("yyyy.MM.dd")

// Only ask the original, recognized player. A search request is not a guarantee of playback.
private fun findSong(context: Context, song: SharedSong) {
    val query = (song.title + " " + song.artist).trim()
    val launched = MusicApps.counts(song.player) && runCatching {
        context.startActivity(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage(song.player)
            .putExtra(SearchManager.QUERY, query)
            .putExtra(MediaStore.EXTRA_MEDIA_TITLE, song.title)
            .putExtra(MediaStore.EXTRA_MEDIA_ARTIST, song.artist))
    }.isSuccess
    if (!launched) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("歌曲", query))
        Toast.makeText(context, "无法直接点播，已复制歌名和歌手，可到音乐 App 搜索", Toast.LENGTH_LONG).show()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlaylistDialogs(state: PlaylistState, songs: List<SharedSong>, chat: ChatUiState, settings: SettingsRepository) {
    if (!state.open && state.edit == null && state.remove == null) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = chat.aiName.ifBlank { "TA" }
    var writing by remember { mutableStateOf(false) }
    fun commit(change: (AppSettings) -> AppSettings) {
        if (writing) return
        writing = true
        scope.launch {
            try {
                settings.update(change)
                state.edit = null
                state.remove = null
            } catch (_: java.io.IOException) {
                Toast.makeText(context, "未能保存，请重试", Toast.LENGTH_SHORT).show()
            } finally { writing = false }
        }
    }
    if (state.open) {
        ModalBottomSheet(onDismissRequest = { state.open = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = paper, contentColor = plum, dragHandle = null) {
            SongBook(state, songs, name, Modifier.fillMaxWidth().fillMaxHeight(.88f)
                .background(Brush.verticalGradient(listOf(Color(0xFFD0E6FE), Color(0xFFEDE9FC), Color(0xFFDCDCF9)))),
                onClose = { state.open = false })
        }
    }
    state.edit?.let { song ->
        var note by rememberSaveable(song.key) { mutableStateOf(song.mine.orEmpty()) }
        AlertDialog(onDismissRequest = { if (!writing) state.edit = null },
            title = { Text(if (song.mine == null) "收藏到我们的歌单" else "我的留言") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(song.title, fontWeight = FontWeight.SemiBold)
                    Text(song.artist)
                    OutlinedTextField(note, { if (it.length <= 160) note = it },
                        Modifier.fillMaxWidth().padding(top = 14.dp), minLines = 2, maxLines = 5,
                        placeholder = { Text("这一刻，想记住什么？（选填）") },
                        supportingText = { Text("${note.length} / 160") })
                }
            }, confirmButton = {
                TextButton({ commit { it.saveSong(chat.companionId, song, note, fromTa = false) } }, enabled = !writing) {
                    Text(if (song.mine == null) "收藏" else "保存")
                }
            }, dismissButton = { TextButton({ state.edit = null }, enabled = !writing) { Text("取消") } })
    }
    state.remove?.let { song ->
        AlertDialog(onDismissRequest = { if (!writing) state.remove = null },
            title = { Text("移出《${song.title}》？") }, text = { Text("你和$name 的留言也会一起删除。") },
            confirmButton = { TextButton({ commit { it.removeSong(chat.companionId, song.key) } }, enabled = !writing) { Text("移出") } },
            dismissButton = { TextButton({ state.remove = null }, enabled = !writing) { Text("取消") } })
    }
}


private fun discFile(context: Context, key: String): File {
    val id = java.util.UUID.nameUUIDFromBytes(key.toByteArray())
    return File(context.cacheDir, "cleos-disc-$id.jpg")
}

internal suspend fun cacheDisc(context: Context, key: String, art: Bitmap) = withContext(Dispatchers.IO) {
    val file = discFile(context, key)
    if (art.isRecycled || file.exists()) return@withContext
    try {
        val tmp = File.createTempFile("disc", ".tmp", context.cacheDir)
        try {
            val small = Bitmap.createScaledBitmap(art, 320, 320, true)
            if (tmp.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }) tmp.renameTo(file)
        } finally { tmp.delete() }
    } catch (_: java.io.IOException) {
        // Cache eviction is harmless, the generated disc remains available.
    } catch (_: IllegalStateException) { /* Media session released the bitmap. */ }
}

@Composable
internal fun SongBook(state: PlaylistState, songs: List<SharedSong>, name: String, modifier: Modifier,
                      current: ImageBitmap? = null, currentKey: String? = null,
                      shared: Modifier = Modifier, onClose: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.TopStart) {
        val side = minOf(maxWidth * .43f, 185.dp, maxHeight * .29f)
        val covers = remember(songs, currentKey) {
            listOfNotNull(currentKey) + songs.map { it.key }.filterNot { it == currentKey }
        }
        val list = rememberLazyListState()
        LaunchedEffect(songs) {
            if (songs.none { it.key == expanded }) expanded = null
        }
        val open = expanded
        val pulls = remember { mutableStateMapOf<String, Float>() }
        val arcAlpha = remember(list) {
            derivedStateOf {
                if (pulls.isEmpty()) 1f else {
                    val amount = list.layoutInfo.visibleItemsInfo.maxOfOrNull {
                        pulls[it.key] ?: 0f
                    } ?: 0f
                    (1f - amount * 1.85f).coerceIn(0f, 1f)
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(start=20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top=14.dp,bottom=14.dp,end=10.dp), verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("我们的歌单", fontWeight=FontWeight.Bold, fontSize=27.sp,color=plum)
                    Text("我和$name  ·  ${songs.size} 首",color=muted,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                IconButton(onClose) { Icon(Icons.Rounded.Close,"关闭歌单",tint=plum) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (songs.isEmpty()) {
                    Column(Modifier.fillMaxHeight().padding(end=side*.87f),verticalArrangement=Arrangement.Center) {
                        Text("第一首，留给哪一刻？",color=plum,fontWeight=FontWeight.Bold)
                        Text("点歌名旁的爱心收藏",color=muted,fontSize=14.sp)
                    }
                } else LazyColumn(Modifier.fillMaxSize(), state=list, contentPadding=PaddingValues(bottom=12.dp)) {
                    itemsIndexed(songs, key={_,song -> song.key}) { index,song ->
                        SongRow(song, index, name, state, side, currentKey, current,
                            open == song.key, pulls) { show ->
                            if (show) expanded = song.key else if (expanded == song.key) expanded = null
                        }
                        HorizontalDivider(color=plum.copy(.13f), thickness=.65.dp)
                    }
                }
                if (songs.isNotEmpty() && open == null && songs.size < 7) {
                    Text("左滑歌名，查看留言", fontSize=11.sp, color=muted.copy(.82f),
                        modifier=Modifier.align(Alignment.BottomStart).padding(bottom=8.dp)
                            .graphicsLayer { alpha = if (pulls.isNotEmpty() || list.canScrollForward || list.canScrollBackward ||
                                (list.layoutInfo.visibleItemsInfo.lastOrNull()?.let { it.offset + it.size } ?: 0) >
                                list.layoutInfo.viewportEndOffset - 34.dp.toPx()) 0f else 1f })
                }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = arcAlpha.value }) {
                    DiscArc(covers, list, currentKey, current, side, shared)
                }
            }
        }
    }
}

@Composable
private fun SongRow(song: SharedSong, index: Int, name: String, state: PlaylistState,
                    side: Dp, currentKey: String?, current: ImageBitmap?, show: Boolean,
                    pulls: MutableMap<String, Float>, reveal: (Boolean) -> Unit) {
    val context = LocalContext.current
    val distance = with(LocalDensity.current) { (side * .84f).toPx().coerceAtLeast(1f) }
    val bring = remember { BringIntoViewRequester() }
    var dragging by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(if (show) 1f else 0f) }
    fun position(value: Float) {
        progress = value.coerceIn(0f,1f)
        if (progress == 0f) pulls.remove(song.key) else pulls[song.key] = progress
    }
    DisposableEffect(song.key) {
        onDispose { pulls.remove(song.key) }
    }
    LaunchedEffect(show, dragging) {
        if (dragging) return@LaunchedEffect
        val target = if (show) 1f else 0f
        val remaining = kotlin.math.abs(target - progress)
        if (remaining > 0f) {
            animate(progress, target, animationSpec = tween((130 + 225 * remaining).roundToInt(),
                easing = FastOutSlowInEasing)) { value, _ -> if (!dragging) position(value) }
        }
        if (!dragging) {
            position(target)
            if (show) {
                withFrameNanos { }
                bring.bringIntoView()
            }
        }
    }
    val drawn by remember { derivedStateOf { progress > 0f } }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(bring)
        .draggable(rememberDraggableState { delta ->
            position(progress - delta / distance)
        }, Orientation.Horizontal, onDragStarted = { dragging = true }, onDragStopped = { velocity ->
            val projected = progress - velocity / distance * .09f
            reveal(projected >= if (show) .70f else .30f)
            dragging = false
        })) {
        Row(Modifier.fillMaxWidth().heightIn(min=58.dp)
            .combinedClickable(onClickLabel=if (show) "收起留言" else "用原播放器搜索播放",
                onLongClickLabel="查看或收起留言", onLongClick={ reveal(!show) },
                onClick={ if(show) reveal(false) else findSong(context,song) })
            .padding(end=side*.90f + 6.dp, top=4.dp, bottom=4.dp)
            .graphicsLayer { translationX = -4.dp.toPx() * progress * (1f - progress) }, verticalAlignment=Alignment.CenterVertically) {
            Text((index+1).toString().padStart(2,'0'),fontFamily=discScript,fontSize=27.sp,lineHeight=36.sp,
                color=plum,modifier=Modifier.padding(end=10.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title,fontWeight=FontWeight.SemiBold,fontSize=14.sp,lineHeight=18.sp,color=plum,maxLines=2,overflow=TextOverflow.Ellipsis)
                if(song.artist.isNotBlank()) Text(song.artist,fontSize=12.sp,lineHeight=16.sp,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
        if (drawn) {
            // Lay out once at full width. Finger travel controls the aperture, disc and paper.
            Box(Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                val child = measurable.measure(constraints)
                val rest = 1f - progress
                val aperture = 1f - rest * rest * rest * rest
                val h = (child.height * aperture).roundToInt()
                layout(child.width, h) {
                    child.placeWithLayer(0, (h - child.height) / 2) {
                        transformOrigin = TransformOrigin(1f, .5f)
                        scaleX = aperture
                        scaleY = aperture
                    }
                }
            }.padding(top=6.dp,bottom=16.dp), contentAlignment=Alignment.CenterEnd) {
                val live = song.key == currentKey
                Column(Modifier.fillMaxWidth().padding(end=side*.62f)
                    .graphicsLayer {
                        val paper = ((progress - .13f) / .87f).coerceIn(0f,1f)
                        translationX = size.width * (1f - paper) * 1.24f
                        alpha = (paper * 2.6f).coerceAtMost(1f)
                    }
                    .vellum()
                    .graphicsLayer { alpha = ((progress - .47f) / .40f).coerceIn(0f, 1f) }
                    .padding(start=15.dp,end=24.dp,top=15.dp,bottom=4.dp)) {
                    Text("我",fontSize=11.sp,color=muted)
                    Text(song.mine.orEmpty().ifBlank { "还没有留言" },color=plum,fontSize=14.sp,lineHeight=20.sp)
                    HorizontalDivider(Modifier.padding(vertical=10.dp),color=plum.copy(.12f))
                    Text(name,fontSize=11.sp,color=muted)
                    Text(song.theirs.orEmpty().ifBlank { "还没有留言" },color=plum,fontSize=14.sp,lineHeight=20.sp)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(stamp.format(Instant.ofEpochMilli(song.savedAt).atZone(ZoneId.systemDefault())),
                            Modifier.weight(1f),color=muted,fontSize=11.sp)
                        IconButton({state.edit=song}){Icon(Icons.Rounded.Edit,"写留言",Modifier.size(17.dp),tint=plum)}
                        IconButton({state.remove=song}){Icon(Icons.Rounded.DeleteOutline,"移出歌单",Modifier.size(17.dp),tint=muted)}
                    }
                }
                DiscFace(song.key, if (live) current else null, side,
                    Modifier.graphicsLayer {
                        translationX = size.width * (.28f + .72f * (1f-progress))
                        rotationZ = (1f - progress) * 32f
                    }, nowPlaying=live)
            }
        }
    }
}

// Translucent warm paper with stable grain. Cache both paths across drag frames.
private fun Modifier.vellum(): Modifier {
    val edge = RoundedCornerShape(4.dp)
    return shadow(2.dp, edge, clip=true)
        .background(Brush.linearGradient(listOf(Color(0xE5FFFEFA), Color(0xBAFFF9EE), Color(0xDDF9F3EB))))
        .border(.65.dp, Color.White.copy(.62f), edge)
        .drawWithCache {
            val random = kotlin.random.Random(37)
            fun fibres() = Path().apply {
                repeat(700) {
                    val x = random.nextFloat() * size.width
                    val y = random.nextFloat() * size.height
                    moveTo(x,y)
                    lineTo(x + random.nextFloat() * 3.dp.toPx(), y + (random.nextFloat()-.5f)*1.5.dp.toPx())
                }
            }
            val light = fibres()
            val dark = fibres()
            val thread = Stroke(.34.dp.toPx())
            onDrawBehind {
                drawPath(light, Color.White.copy(.39f),style=thread)
                drawPath(dark, Color(0x106D5741),style=thread)
            }
        }
}

private val discScript = FontFamily(Font(R.font.great_vibes))

// The arc belongs to the viewport. Only its phase follows the song list.
@Composable
private fun DiscArc(covers: List<String>, list: LazyListState, currentKey: String?,
                    current: ImageBitmap?, side: Dp, shared: Modifier) {
    if (covers.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val mask = Brush.verticalGradient(0f to Color.Transparent, .12f to Color.Black,
                .88f to Color.Black, 1f to Color.Transparent)
            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }, contentAlignment = Alignment.CenterEnd) {
        val spacing = maxOf(side * .76f, maxHeight * .19f)
        val start = minOf((covers.size - 1) / 2f, minOf(2f, maxHeight / spacing * .39f))
        val phase = remember(list, start, covers.size) {
            derivedStateOf {
                val first = list.layoutInfo.visibleItemsInfo.firstOrNull()
                val fraction = list.firstVisibleItemScrollOffset.toFloat() / (first?.size ?: 1).coerceAtLeast(1)
                start + ((list.firstVisibleItemIndex + fraction) * .55f)
                    .coerceAtMost((covers.lastIndex - 2f * start).coerceAtLeast(0f))
            }
        }
        val center by remember(phase) { derivedStateOf { phase.value.roundToInt() } }
        for (i in maxOf(0,center-4)..minOf(covers.lastIndex,center+4)) {
            val id = covers[i]
            val live = id == currentKey
            key(id) {
                val placement = Modifier.zIndex(-i.toFloat()).offset {
                    val y = (i - phase.value) * spacing.toPx()
                    val t = y / (maxHeight.toPx() * .5f).coerceAtLeast(1f)
                    IntOffset((side.toPx() * (.105f + .84f*t*t)).roundToInt(), y.roundToInt())
                }
                DiscFace(id, if (live) current else null, side,
                    placement.then(if (live) shared else Modifier), nowPlaying = live)
            }
        }
    }
}

@Composable
private fun DiscFace(id: String, live: ImageBitmap?, side: Dp, modifier: Modifier, nowPlaying: Boolean = false) {
    val context = LocalContext.current
    val image by androidx.compose.runtime.key(id, live) {
        produceState(live) {
            if (live == null) value = withContext(Dispatchers.IO) {
                BitmapFactory.decodeFile(discFile(context, id).path)?.asImageBitmap()
            }
        }
    }
    val hue = ((id.hashCode() * -1640531527) ushr 16) % 360f
    val steel = Color(0xFF595965)
    val silver = Color(0xFFD2D4DB)
    val rim = remember { Brush.sweepGradient(listOf(steel, Color.White, steel, silver,
        Color(0xFF41414B), Color.White, silver, steel)) }
    val glaze = remember { Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(.22f),
        Color.Transparent, Color.Black.copy(.13f), Color.Transparent, Color.White.copy(.24f), Color.Transparent)) }
    Box(modifier.size(side).shadow(5.dp, CircleShape).background(rim, CircleShape)
        .padding(start=1.7.dp,end=1.7.dp,top=1.dp,bottom=3.dp)
        .clip(CircleShape).background(Brush.linearGradient(listOf(
            Color.hsv(hue,.43f,.57f),Color.hsv(hue,.18f,.94f),Color.hsv((hue+58)%360,.49f,.68f))))
        .drawWithCache {
            val r = size.minDimension / 2
            val edge = Stroke(1.dp.toPx())
            val fine = Stroke(.32.dp.toPx())
            val lip = Brush.radialGradient(.0f to Color.Transparent,.935f to Color.Transparent,
                .973f to Color.Black.copy(.18f),.992f to Color.White.copy(.6f),1f to steel,radius=r)
            onDrawWithContent {
                drawContent()
                drawCircle(glaze, r)
                repeat(24) { drawCircle(Color.Black.copy(.093f),r*(.68f+it*.012f),style=fine) }
                drawCircle(lip,r)
                drawCircle(Color.White.copy(.27f),r*.264f)
                drawCircle(rim,r*.26f,style=edge)
                drawCircle(Color.Black.copy(.15f),r*.18f,style=fine)
                drawCircle(Color(0xffebeaf0),r*.092f)
                drawCircle(rim,r*.092f,style=edge)
            }
        }) {
        val cover = image
        if (cover != null) Image(cover, null, Modifier.fillMaxSize(), contentScale=ContentScale.Crop)
        else if (nowPlaying) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            listOf(Color(0xFF655F92), Color(0xFFFFB496), Color(0xFF755B7E))))) { Sunset() }
    }
}

