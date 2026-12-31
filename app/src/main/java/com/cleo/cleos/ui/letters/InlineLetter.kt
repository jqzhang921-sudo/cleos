package com.cleo.cleos.ui.letters

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.cleo.cleos.data.*
import com.cleo.cleos.ui.common.appContainer
import kotlin.math.*
import androidx.compose.animation.core.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.layout
import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.ui.common.Dates
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class SheetMeasurements(var full:Int=0,var visible:Int=0)
private fun unfold(progress:Float) = FastOutSlowInEasing.transform(((progress-.39f)/.61f).coerceIn(0f,1f))

internal fun pageEnds(text:String):List<Int> = buildList {
    add(0)
    var lines=0
    text.forEachIndexed { i,c ->
        if(c=='\n') lines++
        if((i-last()>=1599 || lines>=65) && !c.isHighSurrogate() && i+1<text.length) {
            add(i+1)
            lines=0
        }
    }
    add(text.length)
}

@Composable
fun LetterEnvelope(letter:LetterEntity, from:String, modifier:Modifier=Modifier, onClick:()->Unit,
                   onLongClick:(()->Unit)?=null, onExpand:(Int)->Unit={}) {
    if(letter.draft || (letter.deliverAt ?: Long.MAX_VALUE)>System.currentTimeMillis()) {
        Text("尚未寄达")
        return
    }
    val t=remember(letter.envelope) { InstantLetterData.theme(letter.envelope) ?: InstantLetterData.defaultEnvelope }
    val c=appContainer()
    val motion=com.cleo.cleos.ui.common.systemMotionEnabled()
    var open by rememberSaveable(letter.id) { mutableStateOf(false) }
    var page by rememberSaveable(letter.id) { mutableIntStateOf(0) }
    val anim=remember(letter.id){ Animatable(if(open) 1f else 0f) }
    val scope=c.appScope
    fun toggle() {
        open=!open
        if(open) {
            page=0
            if(letter.author==LetterEntity.AUTHOR_AI && letter.readAt==null)
                scope.launch { runCatching { c.letters.markRead(letter.id) } }
        }
    }
    val latestExpand by rememberUpdatedState(onExpand)
    // The chat is anchored at the bottom. Reserve the next frame's growth before
    // measurement so a tall sheet never scrolls its first lines behind the toolbar.
    val measured=remember(letter.id) { SheetMeasurements() }
    LaunchedEffect(open,motion,letter.id,page) {
        val goal=if(open) 1f else 0f
        if(anim.value!=goal) {
            if(motion) anim.animateTo(goal,tween(if(t.finish.shape=="航空") 440 else 540,easing=LinearEasing)) {
                if(open && measured.full>0) latestExpand((measured.full*unfold(value)).roundToInt()-measured.visible)
            } else anim.snapTo(goal)
        }
        if(open) { withFrameNanos { }; latestExpand(0) }
    }
    val status=when {
        letter.author==LetterEntity.AUTHOR_ME -> "已寄出"
        letter.readAt==null && !open -> "未拆封"
        else -> "已拆封"
    }
    Column(
        modifier.widthIn(max=300.dp),
        horizontalAlignment=if(letter.author==LetterEntity.AUTHOR_ME) Alignment.End else Alignment.Start,
    ) {
        val progress=anim.value
        val reveal=unfold(progress)
        if(open || reveal>0f) {
            val ends by produceState(listOf(0,minOf(1600,letter.content.length)),letter.content) {
                value=if(letter.content.length>8000) withContext(Dispatchers.Default) { pageEnds(letter.content) }
                      else pageEnds(letter.content)
            }
            val index=page.coerceIn(0,ends.size-2)
            val body=remember(letter.content,index,ends){letter.content.substring(ends[index],ends[index+1])}
            Box(Modifier.fillMaxWidth().clipToBounds().layout { measurable,constraints ->
                val p=measurable.measure(constraints)
                val height=(p.height*reveal).roundToInt()
                measured.full=p.height
                measured.visible=height
                layout(p.width,height) { p.place(if(t.finish.side) ((1-reveal)*p.width).toInt() else 0,0) }
            }) {
                Column {
                    val clipboard=androidx.compose.ui.platform.LocalContext.current.getSystemService(android.content.ClipboardManager::class.java)
                    Row(Modifier.fillMaxWidth().background(Color(t.paper)),horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton(onClick=::toggle) { Text("收起",color=Color(t.ink)) }
                        TextButton(onClick={ clipboard.setPrimaryClip(android.content.ClipData.newPlainText("信件",if(letter.content.length<=80000) letter.content else body)) }) {
                            Text(if(letter.content.length<=80000)"复制" else "复制本页",color=Color(t.ink)) }
                        TextButton(onClick=onClick) { Text("全屏",color=Color(t.ink)) }
                    }
                    LetterPage(t) {
                        SelectionContainer {
                            Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                LetterWords(t,if(index==0)letter.title else "",body,
                                    if(index==ends.size-2) Dates.chatStamp(letter.deliverAt ?: letter.createdAt) else "",
                                    first=index==0,last=index==ends.size-2)
                            }
                        }
                        if(ends.size>2) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                            TextButton(onClick={page--},enabled=index>0) { Text("上页",color=Color(t.ink).copy(if(index>0) 1f else .3f)) }
                            Text((index+1).toString()+" / "+(ends.size-1),color=Color(t.ink),fontSize=12.sp)
                            TextButton(onClick={page++},enabled=index<ends.size-2) { Text("下页",color=Color(t.ink).copy(if(index<ends.size-2) 1f else .3f)) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        Box(Modifier.widthIn(max=248.dp).fillMaxWidth().combinedClickable(onClick=::toggle,onClickLabel=if(open)"收起" else "拆信",onLongClick=onLongClick)) {
            EnvelopeFace(t,from,status+" · "+letter.title.ifBlank { "一封信" },progress)
        }
    }
}
