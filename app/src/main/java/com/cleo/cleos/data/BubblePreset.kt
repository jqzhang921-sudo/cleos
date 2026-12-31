package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class WallpaperLook(
    val file: String? = null,
    val mode: String = "Auto",
    val dark: Boolean? = null,
    val hue: Float? = null,
    val chroma: Float? = null,
    val trough: Float? = null,
    val peak: Float? = null,
) {
    fun safe(): WallpaperLook {
        require(file == null || file.matches(Regex("[A-Za-z0-9_-]{1,120}[.](png|jpg|jpeg)"))) { "壁纸文件名无效" }
        return copy(hue = hue?.coerceIn(-3.142f,3.142f), chroma = chroma?.coerceIn(0f,1f),
            trough = trough?.coerceIn(0f,1f), peak = peak?.coerceIn(0f,1f))
    }
    fun apply(s: AppSettings) = s.copy(wallpaper = file, wallpaperDark = dark, wallpaperHue = hue,
        wallpaperChroma = chroma, wallpaperTrough = trough, wallpaperPeak = peak,
        glassMode = GlassMode.entries.firstOrNull { it.name == mode } ?: GlassMode.Auto, wallpaperSound = false)

    companion object {
        fun capture(s: AppSettings) = WallpaperLook(s.wallpaper, s.glassMode.name, s.wallpaperDark,
            s.wallpaperHue, s.wallpaperChroma, s.wallpaperTrough, s.wallpaperPeak)
    }
}

@Serializable
data class BubblePreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "我的气泡",
    val myTheme: String = "glass",
    val taTheme: String = "glass",
    val myBackground: BubbleBackground? = null,
    val taBackground: BubbleBackground? = null,
    val paddingX: Int = 10,
    val paddingY: Int = 6,
    val messageSpacing: Int = BubbleSpacing.DEFAULT,
    val decoration: BubbleDecoration = BubbleDecoration(),
    val myBubbleColor: Int? = null,
    val look: WallpaperLook? = null,
) {
    fun normalized() = copy(look = look?.safe(), name = name.trim().take(64).ifBlank { "我的气泡" },
        myTheme = theme(myTheme), taTheme = theme(taTheme), myBackground = myBackground?.normalized(),
        taBackground = taBackground?.normalized(), paddingX = paddingX.coerceIn(6, 24), paddingY = paddingY.coerceIn(4, 16),
        messageSpacing = BubbleSpacing.normalized(messageSpacing), decoration = decoration.normalized())
    fun apply(settings: AppSettings, companionId: Long): AppSettings {
        val p = normalized()
        val me = BubbleBackground.key(true, companionId, p.myTheme)
        val ta = BubbleBackground.key(false, companionId, p.taTheme)
        var backgrounds = settings.bubbleBackgrounds - me - ta
        p.myBackground?.let { backgrounds = backgrounds + (me to it) }
        p.taBackground?.let { backgrounds = backgrounds + (ta to it) }
        return (p.look?.apply(settings) ?: settings).copy(myBubbleTheme = p.myTheme, taBubbleThemes = settings.taBubbleThemes + (companionId.toString() to p.taTheme),
            bubbleBackgrounds = backgrounds, bubblePaddingX = p.paddingX, bubblePaddingY = p.paddingY,
            messageSpacing = p.messageSpacing,
            bubbleDecoration = p.decoration, myBubble = p.myBubbleColor)
    }
    companion object {
        private fun theme(name: String) = name.takeIf { it in listOf("glass", "blue", "peach", "clear") } ?: "glass"
        fun capture(settings: AppSettings, companionId: Long, name: String, full: Boolean = false): BubblePreset {
            val mine = theme(settings.myBubbleTheme)
            val ta = theme(settings.taBubbleThemes[companionId.toString()] ?: "glass")
            return BubblePreset(name = name, look = if (full) WallpaperLook.capture(settings) else null, myTheme = mine, taTheme = ta,
                myBackground = settings.bubbleBackgrounds[BubbleBackground.key(true, companionId, mine)],
                taBackground = settings.bubbleBackgrounds[BubbleBackground.key(false, companionId, ta)],
                paddingX = settings.bubblePaddingX, paddingY = settings.bubblePaddingY,
                messageSpacing = settings.messageSpacing,
                decoration = settings.bubbleDecoration, myBubbleColor = settings.myBubble).normalized()
        }
    }
}

fun BubbleDecoration.imageFiles() = (components.mapNotNull { it.image } + listOfNotNull(faceImage, starImage)).distinct()
fun BubbleDecoration.mapImages(transform: (String) -> String?) = copy(faceImage = faceImage?.let(transform),
    starImage = starImage?.let(transform), components = components.map { it.copy(image = it.image?.let(transform)) })
