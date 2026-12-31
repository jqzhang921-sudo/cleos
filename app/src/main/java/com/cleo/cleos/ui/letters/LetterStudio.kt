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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch

@Composable
private fun Options(label:String,values:List<String>,value:String,set:(String)->Unit) {
    Choice(label,values.map { it to it },value,set)
}
@Composable
private fun Level(label:String,value:Int,range:IntRange=0..100,set:(Int)->Unit) {
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.width(82.dp),fontSize=13.sp)
        Slider(value.toFloat(),{set(it.roundToInt())},Modifier.weight(1f),valueRange=range.first.toFloat()..range.last.toFloat())
        Text(value.toString(),fontSize=12.sp)
    }
}
@Composable
private fun Field(label:String,value:String,max:Int,set:(String)->Unit) {
    OutlinedTextField(value,{set(it.take(max))},Modifier.fillMaxWidth(),label={Text(label)},singleLine=true)
}
@Composable
private fun Pigment(label:String,color:Long,valid:(Boolean)->Unit,set:(Long)->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        listOf(0xfff5e0e6,0xfff5eddd,0xffdae7f0,0xffdce5d4,0xffe4dff0,0xffffffff,0xff97443b,0xff5a8198,0xff282d47).forEach { c ->
            Box(Modifier.size(26.dp).background(Color(c),RoundedCornerShape(50)).border(if(c==color) 2.dp else .5.dp,
                MaterialTheme.colorScheme.outline,RoundedCornerShape(50)).clickable { valid(true);set(c) })
        }
    }
    ColorField(label,color,valid,set)
}

@Composable
internal fun Studio(t:EnvelopeSnapshot,papers:List<EnvelopeSnapshot>,assets:LetterAssets,
                    change:(EnvelopeSnapshot)->Unit,onValidity:(Boolean)->Unit,modifier:Modifier) {
    val f=t.finish
    val s=t.sheet
    fun finish(v:Finish)=change(t.copy(finish=v))
    fun paper(v:Sheet)=change(t.copy(sheet=v))
    var tab by remember { mutableStateOf("信封") }
    val sheet=tab=="信纸" || tab=="排版"
    var problem by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val latest by rememberUpdatedState(t)
    var targetSheet by remember { mutableStateOf(false) }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri!=null) scope.launch {
            loading=true
            problem=false
            try {
                val name=assets.pick(uri)
                val current=latest
                change(if(targetSheet) current.copy(sheet=current.sheet.copy(image=name)) else current.copy(finish=current.finish.copy(image=name)))
            } catch(e:Exception) {problem=true} finally { loading=false }
        }
    }
    var invalid by remember(tab) { mutableStateOf(emptySet<String>()) }
    fun check(key:String,good:Boolean) { invalid=if(good) invalid-key else invalid+key }
    LaunchedEffect(invalid,loading) { onValidity(invalid.isEmpty() && !loading) }
    BoxWithConstraints(modifier) {
        val short=maxHeight<340.dp
        Column(horizontalAlignment=Alignment.CenterHorizontally) {
            if(!short) Box(Modifier.widthIn(max=if(sheet) 320.dp else 224.dp).heightIn(max=this@BoxWithConstraints.maxHeight*.42f).padding(vertical=4.dp)) {
                if(sheet) Column(Modifier.verticalScroll(rememberScrollState())) {
                    LetterPage(t) { LetterWords(t,"Cleo","风把今天的故事，送到你手里。","12.12",true) }
                } else EnvelopeFace(t,"Cleo","一封信 · 已寄出")
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("信封","封印","信纸","排版").forEachIndexed { i,label ->
                    SegmentedButton(tab==label,{tab=label},SegmentedButtonDefaults.itemShape(i,4),icon={}) {Text(label,fontSize=13.sp)}
                }
            }
            key(tab) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    when(tab) {
                        "信封" -> {
                            Field("样式名称",t.name,40){change(t.copy(name=it))}
                            Options("信封结构",Stationery.shapes,f.shape){finish(f.copy(shape=it))}
                            if(!f.side) Choice("翻盖",listOf("v" to "三角","straight" to "平口","rounded" to "弧形"),t.flap){change(t.copy(flap=it))}
                            Pigment("信封底色",t.envelope,{check("底色",it)}){change(t.copy(envelope=it,envelopeInk=EnvelopeThemes.inkOn(it)))}
                            Level("立体阴影",f.depth){finish(f.copy(depth=it))}
                            Field("署名 · 留空跟随寄信人",f.signature,32){finish(f.copy(signature=it))}
                            Options("署名与封印字体",Stationery.fonts,f.font){finish(f.copy(font=it))}
                        }
                        "封印" -> {
                            Options("封口",Stationery.closures,f.closure){finish(f.copy(closure=it))}
                            Pigment("封印颜色",t.seal,{check("封印",it)}){change(t.copy(seal=it))}
                            Field("印文 · 留空用图案",f.imprint,3){finish(f.copy(imprint=it))}
                            Options("图案",EnvelopeThemes.SEALS.toList(),t.sealMark){change(t.copy(sealMark=it,finish=f.copy(imprint="")))}
                            Choice("装饰",EnvelopeThemes.DECORATIONS.zip(listOf("无","樱花","云","星光","月","草木","太阳","贝壳","雪","枫叶","邮戳","蕾丝","极光","樱桃","雾光织纹")),t.decoration){change(t.copy(decoration=it))}
                            Level("横向",f.x){finish(f.copy(x=it))}
                            Level("纵向",f.y){finish(f.copy(y=it))}
                            Level("大小",f.scale,25..180){finish(f.copy(scale=it))}
                            Level("不透明度",f.opacity){finish(f.copy(opacity=it))}
                        }
                        "信纸" -> {
                            Text("换信纸 · 保留信封")
                            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                papers.forEach { p -> AssistChip(onClick={change(Stationery.pair(t,p));check("纸",true);check("墨",true)},label={Text(p.name)}) }
                            }
                            Pigment("信纸底色",t.paper,{check("纸",it)}){change(t.copy(paper=it,ink=EnvelopeThemes.inkOn(it)))}
                            Choice("底纹",listOf("plain" to "无","lined" to "横线","grid" to "方格","dots" to "点阵"),if(s.grid)"grid" else t.paperPattern) {
                                change(t.copy(paperPattern=if(it=="grid") "lined" else it,sheet=s.copy(grid=it=="grid")))
                            }
                            Options("边框",Stationery.edges,s.edge){paper(s.copy(edge=it))}
                            Options("角饰",Stationery.corners,s.corner){paper(s.copy(corner=it))}
                        }
                        else -> {
                            Pigment("墨色",t.ink,{check("墨",it)}){change(t.copy(ink=it))}
                            Options("正文",Stationery.fonts,s.font){paper(s.copy(font=it))}
                            Level("字号",s.size,13..26){paper(s.copy(size=it))}
                            Level("行间留白",s.spacing,4..20){paper(s.copy(spacing=it))}
                            Options("标题",Stationery.fonts,s.heading){paper(s.copy(heading=it))}
                            Field("称呼",s.greeting,40){paper(s.copy(greeting=it))}
                            Options("称呼字体",Stationery.fonts,s.greetingFont){paper(s.copy(greetingFont=it))}
                            Field("落款",s.sign,40){paper(s.copy(sign=it))}
                            Options("落款字体",Stationery.fonts,s.signFont){paper(s.copy(signFont=it))}
                            Options("日期",Stationery.fonts,s.date){paper(s.copy(date=it))}
                        }
                    }
                    if(tab=="信封" || tab=="信纸") {
                        Options("纸张材质",Stationery.materials,if(sheet)s.texture else f.texture){
                            if(sheet) paper(s.copy(texture=it)) else finish(f.copy(texture=it))
                        }
                        Level("纹理强度",if(sheet)s.grain else f.grain){
                            if(sheet) paper(s.copy(grain=it)) else finish(f.copy(grain=it))
                        }
                        Row {
                            TextButton(onClick={targetSheet=sheet;picker.launch("image/*")},enabled=!loading){ Text("选择背景图片") }
                            TextButton(onClick={if(sheet) paper(s.copy(image=null)) else finish(f.copy(image=null))}){ Text("移除图片") }
                        }
                        if(problem) Text("图片没能读取，请换一张")
                    }
                }
            }
            if(EnvelopeThemes.contrast(t.paper,t.ink)<4.5) Text("墨色和纸色太接近，请调深或调浅",fontSize=12.sp)
        }
    }
}
