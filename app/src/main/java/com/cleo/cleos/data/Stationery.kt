package com.cleo.cleos.data

import kotlinx.serialization.Serializable

@Serializable
data class Finish(
    val shape:String="西式", val texture:String="棉纸", val grain:Int=32,
    val closure:String="火漆", val imprint:String="", val signature:String="",
    val font:String="花体", val x:Int=86, val y:Int=19, val scale:Int=80,
    val opacity:Int=50, val depth:Int=50, val image:String?=null,
) {
    val side get() = shape=="书札" || shape=="侧开"
    fun valid() = shape in Stationery.shapes && texture in Stationery.materials && closure in Stationery.closures &&
        font in Stationery.fonts && imprint.length<=3 && signature.length<=32 &&
        (signature+imprint).none { it.isISOControl() } && scale in 25..180 &&
        listOf(grain,x,y,opacity,depth).all { it in 0..100 } && Stationery.safe(image)
}

@Serializable
data class Sheet(
    val texture:String="棉纸", val grain:Int=25, val image:String?=null,
    val edge:String="无", val corner:String="无", val grid:Boolean=false,
    val font:String="宋体", val size:Int=17, val spacing:Int=12,
    val heading:String="花体", val greeting:String="", val greetingFont:String="花体",
    val sign:String="", val signFont:String="花体", val date:String="默认",
) {
    fun valid() = texture in Stationery.materials && grain in 0..100 && Stationery.safe(image) &&
        edge in Stationery.edges && corner in Stationery.corners && size in 13..26 && spacing in 4..20 &&
        listOf(font,heading,greetingFont,signFont,date).all { it in Stationery.fonts } &&
        greeting.length<=40 && sign.length<=40 && (greeting+sign).none { it.isISOControl() }
}

object Stationery {
    val shapes = listOf("西式","书札","侧开","航空")
    val closures = listOf("火漆","印章","丝带","贴纸","无")
    val materials = listOf("棉纸","麻纹","细砂","光面")
    val fonts = listOf("默认","宋体","楷体","花体")
    val edges = listOf("无","细框","双线","航空")
    val corners = listOf("无","花朵","星光","草木","朱印")
    private val asset = Regex("letter-[0-9a-f]{64}[.]jpg")
    fun safe(name:String?) = name == null || asset.matches(name)
    fun files(t:EnvelopeSnapshot) = listOfNotNull(t.finish.image,t.sheet.image).filter(::safe).distinct()
    fun assets(themes:List<EnvelopeSnapshot>, letters:List<com.cleo.cleos.data.db.LetterEntity>) =
        (themes.flatMap(::files) + letters.mapNotNull { InstantLetterData.theme(it.envelope) }.flatMap(::files)).toSet()
    fun validAsset(f:java.io.File) = safe(f.name) && f.length() in 1..2_000_000L &&
        f.name == "letter-"+WorldPictureData.digest(f)+".jpg"
    fun pair(t:EnvelopeSnapshot,p:EnvelopeSnapshot) = t.copy(version=2,paper=p.paper,ink=p.ink,paperPattern=p.paperPattern,sheet=p.sheet)
    private fun preset(name:String,color:Long,ink:Long,s:Sheet,pattern:String="lined") =
        EnvelopeSnapshot(name=name,paper=color,ink=ink,envelopeInk=0xff27232c,sheet=s,paperPattern=pattern)
    val presets = listOf(
        preset("奶油手札",0xfffff8eb,0xff544235,Sheet(greeting="A Letter",edge="细框")),
        preset("樱花信笺",0xffffedf2,0xff763c52,Sheet(greeting="Dear You",corner="花朵",edge="细框")),
        preset("东方素笺",0xfff4f0df,0xff554631,Sheet(greeting="见字如晤",greetingFont="楷体",corner="朱印",edge="双线",texture="麻纹")),
        preset("星夜来信",0xff282d47,0xffeee7ff,Sheet(greeting="Starlight",corner="星光",texture="细砂")),
        preset("复古航空",0xfffaf7ee,0xff354e65,Sheet(greeting="Air Mail",edge="航空")),
        preset("极简纯白",0xffffffff,0xff303036,Sheet(texture="光面",font="默认"),"plain")
    )
}
