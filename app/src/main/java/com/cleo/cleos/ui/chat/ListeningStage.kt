package com.cleo.cleos.ui.chat

import android.os.SystemClock
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.graphics.drawscope.translate
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.cleo.cleos.ai.*
import com.cleo.cleos.ui.common.Avatar
import com.cleo.cleos.ui.common.avatarLetter
import kotlinx.coroutines.delay
import androidx.core.view.WindowCompat
import androidx.compose.animation.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF382933)
private val Soft = Color(0xFF715961)
private val Cream = Color(0xFFFFF7ED)

// The dialog remains mounted until its surface has reached the bar in window coordinates.
@Composable
@OptIn(ExperimentalSharedTransitionApi::class)
internal fun ListeningStage(np: NowPlaying, words: List<LyricLine>?, chat: ChatUiState,
                            anchor: Rect, motion: Boolean, music: PhoneMusic,
                            playlist: PlaylistState, songs: List<com.cleo.cleos.data.SharedSong>, onClosed: () -> Unit) {
    var book by remember { mutableStateOf(false) }
    val saved = remember(np.song, songs) { songs.firstOrNull { it.key == np.song } }
    var closing by remember { mutableStateOf(false) }
    val progress = remember { Animatable(if (motion) 0f else 1f) }
    val latestClose by rememberUpdatedState(onClosed)
    val close = { closing = true }
    Dialog(onDismissRequest = { if (book) book = false else close() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.let {
                it.setDimAmount(0f)
                it.setWindowAnimations(0)
                WindowCompat.getInsetsController(it,it.decorView).isAppearanceLightStatusBars = true
            }
        }
        LaunchedEffect(closing, motion) {
            val target = if (closing) 0f else 1f
            if (motion) progress.animateTo(target, tween(if (closing) 410 else 465, easing = FastOutSlowInEasing))
            else progress.snapTo(target)
            if (closing) latestClose()
        }
        val art = remember(np.art) { np.art?.takeUnless { it.isRecycled }?.asImageBitmap() }
        val colors by produceState(defaultSky, np.art) {
            value = withContext(Dispatchers.Default) { coverSky(np.art) }
        }
        val sky = colors.map { animateColorAsState(it, tween(if (motion) 750 else 0), label="封面色").value }
        var lyrics by remember { mutableStateOf(false) }
        var hint by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(hint) { if (hint != null) { delay(2300); hint = null } }
        fun control(action: MusicAction) {
            runCatching { music.control(action) }.onFailure { hint = "暂时无法控制播放器" }
        }
        val drag = Modifier.pointerInput(motion) {
            var dy = 0f
            detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = {
                if (dy > 52.dp.toPx()) close()
            }) { change, amount -> dy += amount; change.consume() }
        }
        Box(Modifier.fillMaxSize().graphicsLayer {
            val p = progress.value
            alpha = (p * 5f).coerceIn(0f, 1f)
            if (p < 1f && !anchor.isEmpty) {
                val frame = androidx.compose.ui.geometry.lerp(anchor, Rect(Offset.Zero, size), p)
                shape = object : Shape {
                    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
                        Outline.Rounded(RoundRect(frame, CornerRadius(anchor.height * .5f * (1f-p))))
                }
                clip = true
            } else clip = false
        }.background(Brush.verticalGradient(sky.map { androidx.compose.ui.graphics.lerp(it,Color.White,.68f) }))) {
            DuskLight(motion && np.playing && !closing, sky)
            val fade = Modifier.graphicsLayer { alpha = ((progress.value - .35f) / .65f).coerceIn(0f,1f) }
            val position by produceState(np.position(SystemClock.elapsedRealtime()), np) {
                do {
                    value = np.position(SystemClock.elapsedRealtime())
                    if (np.playing) delay(350)
                } while (np.playing)
            }
            var seek by remember(np.song) { mutableStateOf<Long?>(null) }
            val at = seek ?: position
            val index = words?.let { Lrc.at(it, at) } ?: -1
            fun jump(ms: Long, resume: Boolean = false) {
                if (!runCatching { music.seek(np, ms, resume) }.getOrDefault(false)) hint = "当前播放器不支持调整进度"
            }
            CompositionLocalProvider(LocalContentColor provides Ink) {
                SharedTransitionLayout(Modifier.fillMaxSize().safeDrawingPadding()) {
                    AnimatedContent(book, modifier=Modifier.fillMaxSize(), transitionSpec={
                        if(motion) fadeIn(tween(285,90)) togetherWith fadeOut(tween(185))
                        else EnterTransition.None togetherWith ExitTransition.None
                    }, label="播放台歌单") { showing ->
                    val shared = if(motion) Modifier.sharedElement(rememberSharedContentState("disc"), this@AnimatedContent,
                        boundsTransform = BoundsTransform { _, _ -> tween(425, easing = FastOutSlowInEasing) },
                        zIndexInOverlay = 1f)
                        else Modifier
                    if(showing) {
                        SongBook(playlist,songs,chat.aiName.ifBlank { "TA" },Modifier.fillMaxSize(),
                            art,np.song,shared) { book=false }
                        return@AnimatedContent
                    }
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val compact = maxHeight < 560.dp
                    Column(Modifier.widthIn(max = 480.dp).fillMaxSize().padding(horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth().then(fade).then(drag).height(60.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            IconButton(close) { Icon(Icons.Rounded.KeyboardArrowDown,"收起播放台", Modifier.size(30.dp)) }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.Center) {
                                Box(Modifier.width(53.dp)) {
                                    Avatar(chat.userAvatar, avatarLetter(chat.userName,"我"),32.dp)
                                    Avatar(chat.aiAvatar,chat.aiAvatarEmoji ?: avatarLetter(chat.aiName,"TA"),32.dp,
                                        Modifier.align(Alignment.CenterEnd).border(1.5.dp,Cream,CircleShape))
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("和${chat.aiName.ifBlank { "TA" }}一起听",maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp)
                            }
                            IconButton({ book = true }) {
                                Icon(Icons.AutoMirrored.Rounded.QueueMusic,"我们的歌单",Modifier.size(24.dp))
                            }
                        }
                        if (!lyrics && !compact) BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).then(drag),contentAlignment=Alignment.Center) {
                            val side = minOf(maxWidth * .68f,maxHeight * .88f,288.dp)
                            Box(Modifier.size(side).offset(x = -side * .17f)
                                .returnToBar(progress,anchor,true).clickable { lyrics = true }) {
                                Vinyl(Modifier.fillMaxSize().offset(x = side*.35f).graphicsLayer {
                                    translationX = -size.width * .35f * (1-progress.value)
                                    rotationZ = 28f * progress.value
                                })
                                val edge = RoundedCornerShape(7.dp)
                                Box(Modifier.fillMaxSize().then(shared).shadow(15.dp,edge).clip(edge)
                                    .background(Brush.verticalGradient(listOf(Color(0xFF655F92), Color(0xFFFFB496),Color(0xFF755B7E)))),
                                    contentAlignment = Alignment.Center) {
                                    if (art != null) Image(art,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                                    else Sunset()
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().then(drag).padding(vertical=if (compact) 2.dp else 10.dp), verticalAlignment=Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).returnToBar(progress,anchor,false)) {
                                Text(np.title,fontSize=if(compact) 18.sp else 23.sp,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Text(np.artist.ifBlank { np.album.ifBlank { "正在聆听" } },color=Soft,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                            IconButton({ playlist.edit = saved ?: np.sharedSong(System.currentTimeMillis()) }, fade) {
                                val loved = saved?.mine != null
                                Icon(if (loved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                    if (loved) "编辑收藏留言" else "收藏到我们的歌单",
                                    tint = if (loved) Color(0xFFAB4055) else Ink)
                            }
                            IconButton({ lyrics = !lyrics },fade) {
                                Icon(if (lyrics) Icons.Rounded.Album else Icons.Rounded.Subtitles,if (lyrics) "回到唱片" else "展开歌词")
                            }
                        }
                        val full = lyrics || compact
                        val lyricArea = if(full) Modifier.weight(1f) else Modifier.heightIn(max=138.dp).then(drag)
                        key(np.player, np.song, full) {
                            StageLyrics(words, index, full, motion, np.seekable && np.durationMs > 0,
                                lyricArea.then(fade), { lyrics = true }) { jump(it, resume = true) }
                        }
                        Column(Modifier.fillMaxWidth().then(fade).padding(bottom = if(compact) 4.dp else 20.dp)) {
                            val fraction = if (np.durationMs>0) (at.toFloat()/np.durationMs).coerceIn(0f,1f) else 0f
                            if (np.seekable && np.durationMs>0) Slider(fraction,{ seek=(it*np.durationMs).toLong() },
                                onValueChangeFinished={ seek?.let { jump(it) }; seek=null },
                                colors=SliderDefaults.colors(thumbColor=Ink,activeTrackColor=Ink,inactiveTrackColor=Ink.copy(alpha=.15f)))
                            else Box(Modifier.fillMaxWidth().height(30.dp),contentAlignment=Alignment.CenterStart) {
                                Box(Modifier.fillMaxWidth().height(4.dp).background(Ink.copy(alpha=.16f),CircleShape))
                                Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(Ink,CircleShape))
                            }
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                                Text(MusicText.clock(at),fontSize=12.sp,color=Soft)
                                Text(if(np.durationMs>0) MusicText.clock(np.durationMs) else "—",fontSize=12.sp,color=Soft)
                            }
                            Row(Modifier.fillMaxWidth().height(if(compact) 54.dp else 86.dp),
                                horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
                                IconButton({control(MusicAction.Previous)}) { Icon(Icons.Rounded.SkipPrevious,"上一首",Modifier.size(32.dp)) }
                                IconButton({control(if(np.playing) MusicAction.Pause else MusicAction.Play)},
                                    Modifier.size(if(compact) 50.dp else 64.dp).background(Ink,CircleShape)) {
                                    Icon(if(np.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        if(np.playing) "暂停" else "播放",Modifier.size(34.dp),tint=Cream)
                                }
                                IconButton({control(MusicAction.Next)}) { Icon(Icons.Rounded.SkipNext,"下一首",Modifier.size(32.dp)) }
                            }
                        }
                    }
                    }
                    }
                    hint?.let { Text(it,Modifier.background(Ink,RoundedCornerShape(20.dp)).padding(14.dp),color=Cream) }
                }
            }
        }
    }
}

@Composable
private fun Modifier.returnToBar(progress: Animatable<Float, AnimationVector1D>, anchor: Rect, cover: Boolean): Modifier {
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin = it.positionInWindow() }.graphicsLayer {
        val p = progress.value
        if (!anchor.isEmpty) {
            val endScale = if (cover) 40.dp.toPx()/size.width.coerceAtLeast(1f) else .59f
            scaleX = endScale + (1f-endScale)*p
            scaleY = scaleX
            transformOrigin = TransformOrigin(0f,.5f)
            translationX = (anchor.left + (if(cover) 7.dp else 57.dp).toPx() - origin.x)*(1f-p)
            // Give the sleeve room to close before the title settles beside it.
            val arc = p * (1f - p)
            if (!cover) translationX += minOf(90.dp.toPx(), anchor.width * .26f) * 4f * arc
            translationY = (anchor.center.y - origin.y - size.height/2f) *
                (1f - p - if (cover) 0f else .32f * arc)
            if (cover) {
                val rounding = (1f - p * 3f).coerceIn(0f, 1f)
                clip = rounding > 0f
                shape = RoundedCornerShape((rounding * 50).toInt())
            }
        }
    }
}

@Composable
private fun StageLyrics(words: List<LyricLine>?, index: Int, full: Boolean, motion: Boolean, seekable: Boolean,
                        modifier: Modifier, expand: () -> Unit, jump: (Long) -> Unit) {
    if (words.isNullOrEmpty()) {
        Box(modifier.fillMaxWidth().heightIn(min=48.dp),contentAlignment=Alignment.Center) {
            Text(if(words==null) "暂无同步歌词" else "纯音乐",color=Soft,fontSize=14.sp)
        }
        return
    }
    val current = index.coerceAtLeast(0)
    if (!full) {
        Column(modifier.fillMaxWidth().clickable(onClickLabel = "展开歌词", onClick = expand),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val first = (current - 1).coerceIn(0, (words.size - 3).coerceAtLeast(0))
            for (i in first until minOf(words.size, first + 3)) {
                Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                    Text(words[i].text, color = if (i == index) Ink else Soft.copy(alpha = .82f),
                        fontSize = if (i == index) 18.sp else 14.sp, maxLines = 1,
                        fontWeight = if (i == index) FontWeight.SemiBold else FontWeight.Normal,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
        return
    }

    val scroll = rememberLazyListState()
    val dragged by scroll.interactionSource.collectIsDraggedAsState()
    var browsing by remember(words) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val center by remember(scroll) {
        derivedStateOf {
            val info = scroll.layoutInfo
            val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - mid) }?.index
        }
    }
    LaunchedEffect(dragged) { if (dragged) browsing = true }
    LaunchedEffect(browsing, dragged, scroll.isScrollInProgress) {
        if (browsing && !dragged && !scroll.isScrollInProgress) {
            delay(4000)
            browsing = false
        }
    }
    suspend fun focusLine(i: Int) {
        if (motion && kotlin.math.abs(scroll.firstVisibleItemIndex - i) < 8) scroll.animateScrollToItem(i)
        else scroll.scrollToItem(i)
    }
    LaunchedEffect(current, browsing, words) {
        if (!browsing) focusLine(current)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val inset = (maxHeight / 2 - 28.dp).coerceAtLeast(0.dp)
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = PaddingValues(vertical = inset)) {
            items(words.size) { i ->
                val selected = browsing && i == center
                val active = if (browsing) selected else i == index
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClickLabel = "预览这句") {
                    browsing = true
                    scope.launch { focusLine(i) }
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text(words[i].text, Modifier.weight(1f).padding(vertical = 6.dp),
                        color = if (active) Ink else Soft.copy(alpha = .82f),
                        fontSize = if (active) 20.sp else 17.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                    if (seekable) Box(Modifier.width(60.dp), contentAlignment = Alignment.CenterEnd) {
                        if (selected && words[i].atMs >= 0) {
                            val time = MusicText.clock(words[i].atMs)
                            Column(Modifier.background(Ink, RoundedCornerShape(18.dp))
                                .clickable { jump(words[i].atMs); browsing = false }
                                .width(54.dp).height(48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center) {
                                Icon(Icons.Rounded.PlayArrow, "从这里开始播放", Modifier.size(22.dp), tint = Cream)
                                Text(time, color = Cream, fontSize = 11.sp, lineHeight = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

// Translate cached radial shaders, leaving the blurred artwork and the text untouched.
@Composable
private fun DuskLight(running: Boolean, sky: List<Color>) {
    val phase = remember { Animatable(0f) }
    LaunchedEffect(running) {
        if (running) {
            while (true) {
                phase.animateTo(1f, tween(((1f - phase.value) * 24000).toInt(), easing = LinearEasing))
                phase.snapTo(0f)
                withFrameNanos { } // Yield even if the animator scale changes to zero mid-cycle.
            }
        }
    }
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val w = size.width
        val h = size.height
        val radius = minOf(w, h) * .96f
        fun light(color: Color) = Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), Offset.Zero, radius)
        val rose = light(sky[0].copy(alpha=.36f))
        val lilac = light(sky[1].copy(alpha=.36f))
        val honey = light(sky[2].copy(alpha=.36f))
        onDrawBehind {
            val angle = phase.value * 2 * Math.PI
            val x = kotlin.math.cos(angle).toFloat()
            val y = kotlin.math.sin(angle).toFloat()
            translate(w * (.48f + .49f * x), h * (.25f + .23f * y)) { drawCircle(rose, radius, Offset.Zero) }
            translate(w * (.5f - .54f * x), h * (.57f - .29f * y)) { drawCircle(lilac, radius, Offset.Zero) }
            translate(w * (.5f + .52f * y), h * (.77f + .2f * x)) { drawCircle(honey, radius, Offset.Zero) }
        }
    })
}

@Composable
private fun Vinyl(modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension/2
        drawCircle(Brush.sweepGradient(listOf(Color(0xFF17141A),Color(0xFF56515A),Color(0xFF100F15),Color(0xFF221D21),Color(0xFF59545B),Color(0xFF151217),Color(0xFF17141A))))
        repeat(34) { drawCircle(Color.White.copy(alpha=.09f),r*(.33f+it*.019f),style=Stroke(.38.dp.toPx())) }
        drawCircle(Color(0xFFAD6257),r*.31f)
        drawCircle(Cream,r*.04f)
    }
}

@Composable
internal fun Sunset() {
    Canvas(Modifier.fillMaxSize()) {
        val w=size.width
        drawCircle(Cream,w*.081f,Offset(w*.66f,w*.47f))
        drawRect(Brush.verticalGradient(listOf(Color(0xFFE18D81),Color(0xFF393954)),startY=w*.59f),
            Offset(0f,w*.59f),Size(w,w*.41f))
        val random=kotlin.random.Random(11)
        repeat(115) {
            val y=random.nextFloat()
            val x=.66f+(random.nextFloat()-.5f)*(.13f+y*.32f)
            drawLine(Cream.copy(alpha=.4f), Offset(x*w,(.59f+y*.41f)*w),Offset((x+.045f)*w,(.59f+y*.41f)*w),.6.dp.toPx())
        }
        drawPath(Path().apply { moveTo(0f,w*.48f);lineTo(.18f*w,.54f*w);lineTo(.38f*w,.59f*w);lineTo(0f,.62f*w);close() }, Color(0xFF51445D))
    }
}

private val defaultSky = listOf(Color(0xFFFF9C95),Color(0xFFB1A1EB),Color(0xFFFFF0B2))

private fun coverSky(bitmap: android.graphics.Bitmap?): List<Color> {
    if (bitmap == null || bitmap.isRecycled) return defaultSky
    return try {
        val thumb = android.graphics.Bitmap.createScaledBitmap(bitmap, 24, 24, true)
        val src = if (thumb.config == android.graphics.Bitmap.Config.HARDWARE)
            thumb.copy(android.graphics.Bitmap.Config.ARGB_8888,false) ?: return defaultSky else thumb
        val hsv = FloatArray(3)
        List(3) { band ->
            var r=0f; var g=0f; var b=0f; var weight=0f
            for(y in band*8 until band*8+8) for(x in 0..23) {
                val pixel=src.getPixel(x,y)
                android.graphics.Color.colorToHSV(pixel,hsv)
                val w=(.08f+hsv[1]*hsv[2])*android.graphics.Color.alpha(pixel)
                r+=android.graphics.Color.red(pixel)*w
                g+=android.graphics.Color.green(pixel)*w
                b+=android.graphics.Color.blue(pixel)*w
                weight+=w
            }
            if(weight==0f) defaultSky[band] else {
                android.graphics.Color.RGBToHSV((r/weight).toInt(),(g/weight).toInt(),(b/weight).toInt(),hsv)
                Color.hsv(hsv[0],hsv[1].coerceAtMost(.85f),hsv[2].coerceAtLeast(.57f))
            }
        }
    } catch (_: IllegalStateException) { defaultSky }
}

