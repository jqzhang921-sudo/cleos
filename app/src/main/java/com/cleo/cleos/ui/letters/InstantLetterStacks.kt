package com.cleo.cleos.ui.letters

import androidx.compose.animation.core.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.roundToInt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.InstantLetterData
import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.Dates

// Input is the active companion's already-filtered inbox, in delivery order.
internal fun instantMonths(shown:List<LetterEntity>) = shown.asSequence()
    .filter { it.sourceType==LetterEntity.INSTANT && !it.draft }
    .groupBy { Dates.yearMonth(Dates.dateOf(it.deliverAt ?: it.createdAt)) }

internal fun LazyListScope.instantStacks(
    months:Map<String,List<LetterEntity>>, expanded:String?, toggle:(String)->Unit,
    me:String, ta:String, motion:Boolean, open:(Long)->Unit, confirm:(LetterEntity)->Unit,
) {
    months.forEach { (month,letters) ->
        val spread=expanded==month
        val unread=letters.count { it.author==LetterEntity.AUTHOR_AI && it.readAt==null }
        item(key="stack-$month") {
            val palette=LocalGlassPalette.current
            Column(Modifier.fillMaxWidth().then(if(motion) Modifier.animateItem() else Modifier),
                horizontalAlignment=Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                    .clickable(enabled=letters.size>1) { toggle(month) }.padding(horizontal=8.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text(month,color=palette.content,fontSize=16.sp,fontWeight=FontWeight.Medium)
                    Spacer(Modifier.width(10.dp))
                    Text(letters.size.toString()+" 封",color=palette.contentSecondary,fontSize=13.sp)
                    if(unread>0) Text(" · "+unread+" 封未拆",color=palette.accentContent,fontSize=13.sp)
                    Spacer(Modifier.weight(1f))
                    if(letters.size>1) Text(if(spread)"收起" else "展开全部",color=palette.accentContent,fontSize=14.sp)
                }
                val progress = animateFloatAsState(
                    targetValue = if (spread) 1f else 0f,
                    animationSpec = if (motion) tween(480, easing = FastOutSlowInEasing) else snap(),
                    label = "month envelopes"
                )
                // Keep the visible stack alive in both directions. Older mail stays lazy.
                EnvelopeStack(letters.take(4), me, ta, spread, { progress.value }, open, confirm)
            }
        }
        if(spread) items(letters.drop(4),key={it.id}) { letter ->
            Box(if(motion) Modifier.animateItem() else Modifier) {
                EnvelopeStack(listOf(letter), me, ta, true, { 1f }, open, confirm)
            }
        }
    }
}

@Composable
private fun EnvelopeStack(
    letters: List<LetterEntity>, me: String, ta: String, spread: Boolean,
    progress: () -> Float, open: (Long) -> Unit, confirm: (LetterEntity) -> Unit,
) {
    val palette = LocalGlassPalette.current
    val first = letters.first()
    Layout(modifier = Modifier.fillMaxWidth(), content = {
        letters.forEachIndexed { i, letter ->
            val active = if (i == 0 && !spread) Modifier.combinedClickable(
                onClick = { open(letter.id) }, onLongClick = { confirm(letter) }
            ) else Modifier.clearAndSetSemantics {}
            Box(active) {
                EnvelopeFace(letter.style(), if(letter.author==LetterEntity.AUTHOR_ME) me else ta,
                    letter.caption(), mini = i > 0, labelAlpha = { (1f - progress()*3).coerceAtLeast(0f) })
            }
            val row = if (spread) Modifier.combinedClickable(
                onClick = { open(letter.id) }, onLongClick = { confirm(letter) }
            ) else Modifier.clearAndSetSemantics {}
            Column(row.fillMaxWidth().padding(start=132.dp,end=8.dp,top=7.dp,bottom=7.dp)
                .heightIn(min=72.dp), verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically)) {
                Text(letter.caption(),color=palette.content,fontSize=15.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text(letter.sender(ta),color=palette.accentContent,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                Text(Dates.chatStamp(letter.deliverAt ?: letter.createdAt),color=palette.contentSecondary,fontSize=12.sp)
            }
        }
        Text(first.sender(ta)+"  ·  "+Dates.chatStamp(first.deliverAt ?: first.createdAt),
            modifier=if(spread) Modifier.clearAndSetSemantics {} else Modifier,
            color=palette.contentSecondary,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
    }) { children, constraints ->
        val width = constraints.maxWidth
        val full = minOf(width, 244.dp.roundToPx())
        val small = minOf(full, 108.dp.roundToPx())
        val faces = letters.indices.map { children[2*it].measure(Constraints.fixedWidth(full)) }
        val rows = letters.indices.map { children[2*it+1].measure(Constraints.fixedWidth(width)) }
        val stamp = children.last().measure(Constraints(maxWidth=width))
        val top = (if(letters.size>1) 24.dp else 4.dp).roundToPx()
        val stampY = top + faces[0].height + 8.dp.roundToPx()
        val p = progress()
        fun mix(a:Int,b:Int,f:Float) = (a + (b-a)*f).roundToInt()
        val gap = 10.dp.roundToPx()
        val opened = rows.sumOf { it.height } + gap*rows.lastIndex
        layout(width, mix(stampY + stamp.height, opened, p)) {
            if(p < .3f) stamp.placeWithLayer((width-stamp.width)/2,stampY) { alpha=1f-p/.3f }
            var bottom = opened
            for(i in rows.indices.reversed()) {
                val row = rows[i]
                val face = faces[i]
                val y = bottom - row.height
                bottom = y - gap
                val t = (p*(1f + .055f*rows.lastIndex) - .055f*i).coerceIn(0f,1f)
                val scale = small.toFloat()/full
                val x = mix((width-full)/2,8.dp.roundToPx(),t)
                val start = top - (10*minOf(i,2)).dp.roundToPx()
                val end = y + ((row.height-face.height*scale)/2).roundToInt()
                val tilt = when(i) { 1 -> 3f; 2 -> -4f; else -> 0f }
                if(i < 3 || t > 0f) face.placeWithLayer(x,mix(start,end,t)) {
                    transformOrigin = TransformOrigin(0f,0f)
                    scaleX = 1f+(scale-1f)*t
                    scaleY = (faces[0].height.toFloat()/face.height)*(1f-t)+scale*t
                    rotationZ = tilt*(1f-t)
                    if(i >= 3) alpha = (t*4).coerceAtMost(1f)
                }
                if(t > .45f) row.placeWithLayer(0,y) {
                    alpha = ((t-.45f)/.55f).coerceIn(0f,1f)
                    translationX = 12.dp.toPx()*(1f-alpha)
                }
            }
        }
    }
}

@Composable
private fun LetterEntity.style() = remember(envelope) {
    InstantLetterData.theme(envelope) ?: InstantLetterData.defaultEnvelope
}

private fun LetterEntity.sender(ta:String) = if(author==LetterEntity.AUTHOR_ME) "你寄出的" else ta+"写来的"
private fun LetterEntity.caption() = when {
    author==LetterEntity.AUTHOR_ME -> "已寄出"
    readAt==null -> "未拆封"
    else -> "已拆封"
} + " · " + title.ifBlank { "一封信" }
