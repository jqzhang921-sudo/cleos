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

@Composable
internal fun EnvelopeFace(t:EnvelopeSnapshot, signature:String="", caption:String="", progress:Float=0f, mini:Boolean=false, labelAlpha:()->Float={1f}) {
    val f=t.finish
    val base=Color(t.envelope)
    val ink=Color(t.envelopeInk)
    val fold=((progress-.14f)/.42f).coerceIn(0f,1f)
    val fade=(1-progress*5).coerceIn(0f,1f)
    val shape=RoundedCornerShape(2.dp)
    val ratio=when(f.shape) { "侧开"->2.12f;"书札"->1.53f;"航空"->1.82f;else->1.65f }
    val depth=f.depth/100f
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).shadow((9*depth).dp,shape)
        .background(base,shape).envelopeTexture(t).stock(f.texture,f.grain)
        .border(.6.dp,ink.copy(.14f),shape)) {
        ArtPhoto(f.image,.45f)
        Canvas(Modifier.matchParentSize()) {
            val w=size.width
            val h=size.height
            val pocket=Path().apply {
                moveTo(0f,h)
                if(f.side) {
                    lineTo(0f,0f);lineTo(w*.94f,0f);lineTo(w*.88f,h*.5f);lineTo(w*.94f,h)
                } else {
                    lineTo(w*.44f,h*.46f);quadraticTo(w*.5f,h*.4f,w*.56f,h*.46f);lineTo(w,h)
                }
                close()
            }
            drawRect(Brush.verticalGradient(listOf(Color.Black.copy(.05f*depth),Color.Transparent,Color.Black.copy(.065f*depth))))
            drawPath(pocket,ink.copy(.11f*depth),style=Stroke(2.dp.toPx()))
            drawPath(pocket,Brush.verticalGradient(listOf(Color.White.copy(.14f),Color.Transparent)))
            if(f.shape=="航空") airmail()
        }
        Canvas(Modifier.matchParentSize().graphicsLayer {
            transformOrigin=if(f.side) TransformOrigin(1f,.5f) else TransformOrigin(.5f,0f)
            if(f.side) rotationY=fold*120f else rotationX=fold*130f
            cameraDistance=16*density
            alpha=(1f-fold*fold)
        }) {
            val w=size.width
            val h=size.height
            val path=Path().apply {
                if(f.side) {
                    moveTo(w,0f)
                    if(f.shape=="书札") { lineTo(w*.8f,0f);lineTo(w*.72f,h*.5f);lineTo(w*.8f,h) }
                    else { lineTo(w*.72f,h*.47f);quadraticTo(w*.70f,h*.5f,w*.72f,h*.53f) }
                    lineTo(w,h)
                } else {
                    moveTo(0f,0f)
                    when(t.flap) {
                        "rounded" -> quadraticTo(w*.5f,h*1.12f,w,0f)
                        "straight" -> { lineTo(w*.22f,h*.54f);lineTo(w*.78f,h*.54f) }
                        else -> { lineTo(w*.47f,h*.54f);quadraticTo(w*.5f,h*.575f,w*.53f,h*.54f) }
                    }
                    lineTo(w,0f)
                }
                close()
            }
            translate(if(f.side) -2.dp.toPx() else 0f,if(f.side) 0f else 2.dp.toPx()) {
                drawPath(path,Color.Black.copy(.13f*depth))
            }
            drawPath(path,base.copy(if(f.image==null) .96f else .46f))
            val colors=listOf(Color.White.copy(.22f),Color.Transparent,Color.Black.copy(.13f*depth))
            drawPath(path,if(f.side) Brush.horizontalGradient(colors.reversed(),w*.7f,w) else Brush.verticalGradient(colors,0f,h*.58f))
            drawPath(path,ink.copy(.14f),style=Stroke(.6.dp.toPx()))
            if(f.shape=="航空") clipPath(path) { airmail() }
        }
        if(f.shape=="书札") Box(Modifier.align(Alignment.TopCenter).padding(top=if(mini) 6.dp else 12.dp)
            .background(Color(0xfffaf6eb)).border(.6.dp,Color(0xffbcae97)).padding(5.dp)) {
            Text("书\n札",color=Color(0xff604e40),fontFamily=letterFont("楷体"),fontSize=if(mini) 10.sp else 16.sp,lineHeight=if(mini) 11.sp else 18.sp)
        }
        Canvas(Modifier.matchParentSize().clipToBounds()) { envelopeDecoration(t,ink) }
        if(f.closure!="无" && fade>0f) Box(Modifier.matchParentSize().graphicsLayer { alpha=fade }) {
            if(f.closure=="丝带") Canvas(Modifier.matchParentSize()) {
                drawRect(Color(t.seal).copy(.78f),Offset(0f,size.height*.505f),Size(size.width,size.height*.06f))
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val d=maxHeight*.238f
                val centerX=if(f.side) maxWidth*.73f else maxWidth*.5f
                val centerY=maxHeight*(if(f.side) .5f else .55f)
                Box(Modifier.offset(centerX-d/2,centerY-d/2).size(d),contentAlignment=Alignment.Center) {
                    Canvas(Modifier.matchParentSize()) { seal(Color(t.seal),f.closure) }
                    val label=f.imprint.ifBlank { t.sealMark }
                    val fs=with(androidx.compose.ui.platform.LocalDensity.current){ (d*(if(label.length>1) .32f else .49f)).toSp() }
                    Text(label,color=Color(EnvelopeThemes.inkOn(t.seal)),fontSize=fs,lineHeight=fs,fontFamily=letterFont(f.font),maxLines=1)
                }
            }
        }
        if(!mini && f.image!=null) Canvas(Modifier.matchParentSize()) {
            drawRect(Brush.verticalGradient(listOf(Color.Transparent,base.copy(.88f)),size.height*.64f,size.height))
        }
        if(!mini) Column(Modifier.align(Alignment.BottomStart).graphicsLayer { alpha=labelAlpha() }.fillMaxWidth(if(f.side) .62f else .77f).padding(start=13.dp,bottom=9.dp)) {
            Text(f.signature.ifBlank { signature },fontFamily=letterFont(f.font),fontSize=18.sp,lineHeight=21.sp,
                color=ink,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(caption,fontSize=10.sp,lineHeight=13.sp,color=ink.copy(.78f),maxLines=1,overflow=TextOverflow.Ellipsis)
        }
    }
}

private fun DrawScope.seal(color:Color,kind:String) {
    val r=size.minDimension/2
    val light=lerp(color,Color.White,.29f)
    val dark=lerp(color,Color.Black,.3f)
    val glaze=Brush.linearGradient(listOf(light,color,dark))
    drawCircle(Color.Black.copy(.13f),r,center+Offset(0f,r*.09f))
    when(kind) {
        "印章" -> {
            drawRoundRect(glaze,cornerRadius=CornerRadius(r*.12f))
            drawRect(light,Offset(r*.1f,r*.1f),size*.9f,style=Stroke(r*.045f))
        }
        "贴纸" -> { drawCircle(Color.White);drawCircle(color,r*.9f) }
        "丝带" -> {
            for(i in listOf(-1,1)) rotate(i*22f) {
                drawOval(glaze,Offset(r*(i-.07f),r*.45f),Size(r*1.12f,r*1.1f))
            }
            drawCircle(glaze,r*.74f)
        }
        else -> {
            val wax=Path()
            repeat(96) { i ->
                val a=i*PI/48
                val radius=r*(.96+.036*sin(a*7)+.027*cos(a*11))
                val x=r+(cos(a)*radius).toFloat()
                val y=r+(sin(a)*radius).toFloat()
                if(i==0) wax.moveTo(x,y) else wax.lineTo(x,y)
            }
            wax.close()
            drawPath(wax,glaze)
            drawCircle(dark,r*.81f)
            drawCircle(Brush.linearGradient(listOf(dark,color,light)),r*.75f)
            drawCircle(light,r*.72f,style=Stroke(.65.dp.toPx()))
            drawArc(Color.White.copy(.42f),207f,65f,false,Offset(r*.11f,r*.11f),size*.89f,style=Stroke(r*.055f))
        }
    }
}
