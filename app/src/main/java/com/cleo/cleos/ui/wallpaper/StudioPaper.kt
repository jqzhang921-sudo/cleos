package com.cleo.cleos.ui.wallpaper

import android.graphics.*
import com.cleo.cleos.data.ImageStore
import java.io.File
import java.io.InputStream
import android.media.MediaMetadataRetriever
import kotlin.random.Random

import com.cleo.cleos.data.BubbleBackground
import com.cleo.cleos.data.BubbleDecoration
import com.cleo.cleos.data.BubblePreset
import kotlinx.serialization.json.*

internal data class StudioPaper(
    val title: String, val sky: Int, val mist: Int, val hill: Int, val light: Int,
    val mine: Int, val theirs: Int, val scene: String,
) {
    val mark get() = when (scene) {
        "sea" -> "🐚"
        "stars" -> "🌙"
        "petals" -> "🌸"
        else -> "🍃"
    }

    fun preset() = BubblePreset(name = title,
        myBackground = BubbleBackground(material = "soft", softness = 0, gradient = false, startColor = mine, endColor = mine, opacity = 88),
        taBackground = BubbleBackground(material = "soft", softness = 0, gradient = false, startColor = theirs, endColor = theirs, opacity = 88),
        decoration = BubbleDecoration(faceEmoji = mark, starEmoji = "✦"))

    companion object {
        fun parse(raw: String): StudioPaper {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            require(start >= 0 && end > start)
            val obj = Json.parseToJsonElement(raw.substring(start, end + 1)).jsonObject
            fun field(key: String) = obj.getValue(key).jsonPrimitive.also { require(it.isString) }.content.trim()
            fun color(key: String): Int {
                val hex = field(key)
                require(hex.matches(Regex("#[0-9a-fA-F]{6}")))
                return hex.drop(1).toInt(16) or 0xff000000.toInt()
            }
            val title = field("title")
            require(title.length in 1..16 && title.none { it.isISOControl() })
            val scene = field("scene")
            require(scene in setOf("sea","stars","petals","hills"))
            return StudioPaper(title,color("sky"),color("mist"),color("hill"),color("light"),
                color("mine"),color("theirs"),scene)
        }
    }

    fun render(width: Int = 1080): Bitmap {
        val b = Bitmap.createBitmap(width,width*2340/1080,Bitmap.Config.ARGB_8888)
        b.setHasAlpha(false)
        val canvas = Canvas(b).apply { scale(width/1080f,width/1080f) }
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f,0f,240f,1750f,sky,mist,Shader.TileMode.CLAMP)
        canvas.drawPaint(p)
        val rand = Random(hashCode())
        val cx = if (rand.nextBoolean()) 795f else 285f
        val cy = 390f + rand.nextFloat()*280f
        p.shader = RadialGradient(cx,cy,480f,light,light and 0xffffff,Shader.TileMode.CLAMP)
        p.alpha = 95
        canvas.drawCircle(cx,cy,480f,p)
        p.shader = null
        p.color = light
        canvas.drawCircle(cx,cy,115f,p)

        repeat(if(scene == "stars") 104 else 24) {
            p.alpha = rand.nextInt(70,200)
            val x = rand.nextFloat()*1080
            val y = rand.nextFloat()*1430
            val r = rand.nextFloat()*4+1
            if (scene == "petals") {
                canvas.save()
                canvas.rotate(rand.nextFloat()*180f,x,y)
                canvas.drawOval(x-r*2,y-r*5,x+r*2,y+r*5,p)
                canvas.restore()
            } else canvas.drawCircle(x,y,r,p)
            if (it%7==0) {
                canvas.drawOval(x-r/3,y-r*4,x+r/3,y+r*4,p)
                canvas.drawOval(x-r*3,y-r/3,x+r*3,y+r/3,p)
            }
        }
        p.color = hill
        repeat(5) { i ->
            val y = 1510f + 155*i
            val wave = (if (i%2==0) 1 else -1) * (if(scene == "sea") 110f else 295f)
            p.alpha = 48 + i*42
            canvas.drawPath(Path().apply {
                moveTo(0f,y)
                cubicTo(350f,y-wave,710f,y+wave,1080f,y-wave*.4f)
                lineTo(1080f,2340f); lineTo(0f,2340f); close()
            },p)
        }
        return b
    }
}

internal fun ImageStore.motionFile(poster: String): File {
    require(poster.matches(Regex("motion-[a-fA-F0-9-]+[.](jpg|png)")))
    return File(dir.parentFile, "motion/$poster.mp4")
}

internal suspend fun ImageStore.importMotion(photo: Boolean, open: () -> InputStream?): String {
    val folder = File(dir.parentFile,"motion").apply { mkdirs() }
    val temp = File.createTempFile("clip", ".tmp",folder)
    try {
        checkNotNull(open()) { "无法读取视频" }.use { source ->
            temp.outputStream().buffered().use { out ->
                val buffer = ByteArray(65536)
                var size = 0L
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    size += n
                    require(size <= 64L*1024*1024) { "请选择 64 MB 以内的视频" }
                    out.write(buffer,0,n)
                }
            }
        }
        if (photo) MotionPhoto.extract(temp)
        val reader = MediaMetadataRetriever()
        val frame = try {
            reader.setDataSource(temp.path)
            val w = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            require(w>0 && h>0 && maxOf(w,h)<=3840 && minOf(w,h)<=2160) { "请选择 4K 以内的动态片段" }
            checkNotNull(reader.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,1920,1920)) { "读不到封面" }
        } finally { reader.release() }
        val poster = try { frame.setHasAlpha(false); save(frame,"motion-") } finally { frame.recycle() }
        if (!temp.renameTo(motionFile(poster))) {
            delete(listOf(poster))
            error("保存视频失败")
        }
        return poster
    } finally { temp.delete() }
}
