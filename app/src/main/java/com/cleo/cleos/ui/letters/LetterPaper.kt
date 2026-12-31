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
import com.cleo.cleos.R
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage

private val script = FontFamily(Font(R.font.great_vibes))
private val brushFont = FontFamily(Font(R.font.letter_kai))
internal fun letterFont(name:String) = when(name) {
    "花体" -> script
    "楷体" -> brushFont
    "宋体" -> FontFamily.Serif
    else -> FontFamily.Default
}
internal fun EnvelopeSnapshot.bodyStyle() = TextStyle(color=Color(ink),fontFamily=letterFont(sheet.font),
    fontSize=sheet.size.sp,lineHeight=(sheet.size+sheet.spacing).sp)

// One repeatable 128 px sample per stock, independent of letter length and animation.
private val tiles by lazy {
    Stationery.materials.dropLast(1).associateWith { stock ->
        val random=kotlin.random.Random(57)
        val bitmap=android.graphics.Bitmap.createBitmap(128,128,android.graphics.Bitmap.Config.ARGB_8888)
        val pixels=IntArray(128*128) { i ->
            val weave=when(stock) {
                "麻纹" -> if(i%6==0 || i/128%5==0) -22 else 5
                "棉纸" -> if((i/5)%7==0) 12 else 0
                else -> 0
            }
            val v=random.nextInt(-24,25)+weave
            (abs(v) shl 24) or if(v>0) 0xffffff else 0x40261a
        }
        bitmap.setPixels(pixels,0,128,0,0,128,128)
        ShaderBrush(ImageShader(bitmap.asImageBitmap(),TileMode.Repeated,TileMode.Repeated))
    }
}
internal fun Modifier.stock(material:String,amount:Int) = if(amount==0 || material=="光面") this else drawWithCache {
    val tile=tiles[material]
    onDrawWithContent { drawContent(); if(tile!=null) drawRect(tile,alpha=amount/100f) }
}
@Composable
internal fun BoxScope.ArtPhoto(file:String?, strength:Float) {
    if(file!=null && Stationery.safe(file)) AsyncImage(model=appContainer().images.file(file),
        contentDescription=null,modifier=Modifier.matchParentSize(),alpha=strength,contentScale=ContentScale.Crop)
}
internal fun DrawScope.airmail() {
    val width=12.dp.toPx()
    val h=4.dp.toPx()
    for(y in listOf(0f,size.height-h)) for(i in 0..(size.width/width).toInt()) {
        val x=i*width
        drawPath(Path().apply {
            moveTo(x,y+h);lineTo(x+h,y);lineTo(x+h+width*.52f,y);lineTo(x+width*.52f,y+h);close()
        },if(i%2==0) Color(0xff66849d) else Color(0xffba6866))
    }
}
@Composable
internal fun LetterPage(t:EnvelopeSnapshot, modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit) {
    val s=t.sheet
    val ink=Color(t.ink)
    Box(modifier.background(Color(t.paper)).stock(s.texture,s.grain)) {
        ArtPhoto(s.image,.15f)
        Canvas(Modifier.matchParentSize()) {
            if(s.edge=="航空") airmail()
            if(s.edge=="细框" || s.edge=="双线") repeat(if(s.edge=="双线") 2 else 1) {
                val d=(6+it*3).dp.toPx()
                drawRect(ink.copy(.32f),Offset(d,d),Size(size.width-2*d,size.height-2*d),style=Stroke(.6.dp.toPx()))
            }
        }
        if(s.corner!="无") Text(when(s.corner) { "花朵"->"✿";"星光"->"✦";"草木"->"❧";else->"印" },
            Modifier.align(Alignment.TopEnd).padding(14.dp),color=when(s.corner) {
                "朱印"->Color(0xffb15642);"花朵"->Color(0xffd396ad);else->ink.copy(.6f)
            },fontSize=20.sp,fontFamily=brushFont)
        Column(Modifier.fillMaxWidth().padding(horizontal=19.dp,vertical=22.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
    }
}
internal fun Modifier.rules(t:EnvelopeSnapshot) = drawBehind {
    val c=Color(t.ink).copy(.14f)
    val gap=(t.sheet.size+t.sheet.spacing).sp.toPx()
    var y=gap-.5.dp.toPx()
    while(y<=size.height && (t.paperPattern!="plain" || t.sheet.grid)) {
        if(t.paperPattern=="dots" && !t.sheet.grid) {
            var x=gap/2
            while(x<size.width) { drawCircle(c,1.dp.toPx(),Offset(x,y)); x+=gap }
        } else drawLine(c,Offset(0f,y),Offset(size.width,y),.5.dp.toPx())
        y+=gap
    }
    if(t.sheet.grid) {
        var x=gap
        while(x<size.width) { drawLine(c,Offset(x,0f),Offset(x,size.height),.5.dp.toPx()); x+=gap }
    }
}
@Composable
internal fun ColumnScope.LetterWords(t:EnvelopeSnapshot,title:String,body:String,date:String,preview:Boolean=false,first:Boolean=true,last:Boolean=true) {
    val s=t.sheet
    val ink=Color(t.ink)
    if(first && s.greeting.isNotBlank()) Text(s.greeting,Modifier.padding(end=24.dp),color=ink,fontFamily=letterFont(s.greetingFont),fontSize=23.sp)
    if(title.isNotBlank()) Text(title,Modifier.padding(end=22.dp),color=ink,fontFamily=letterFont(s.heading),fontSize=22.sp)
    // Avoid extremely tall individual text layouts and preserve the original text on copy.
    val chunks=remember(body) {
        if(body.length<=2400) listOf(body) else pageEnds(body).zipWithNext { a,b -> body.substring(a,b) }
    }
    Column(Modifier.fillMaxWidth().rules(t).heightIn(min=with(androidx.compose.ui.platform.LocalDensity.current){ ((s.size+s.spacing)*3).sp.toDp() })) {
        chunks.forEach { Text(it,style=t.bodyStyle(),maxLines=if(preview) 2 else Int.MAX_VALUE) }
    }
    if(last && s.sign.isNotBlank()) Text(s.sign,Modifier.align(Alignment.End),color=ink,fontFamily=letterFont(s.signFont),fontSize=21.sp)
    if(date.isNotBlank()) Text(date,Modifier.align(Alignment.End),color=ink.copy(.7f),fontFamily=letterFont(s.date),fontSize=13.sp)
}
