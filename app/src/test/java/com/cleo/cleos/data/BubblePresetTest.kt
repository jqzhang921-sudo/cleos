package com.cleo.cleos.data

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BubblePresetTest {
    @Test fun fullThemeIncludesOnlyStillAndRestoresNegativeHue() {
        val source = AppSettings(wallpaper = "motion-1234.jpg", wallpaperHue = -1.2f,
            wallpaperSound = true, glassMode = GlassMode.Dark, userName = "private-name")
        val p = BubblePreset.capture(source, 1L, "海", full = true)
        val metadata = Json.encodeToString(BubblePackageManifest("cleos-bubble", 2, p))
        assertFalse(metadata.contains("private-name"))
        assertFalse(metadata.contains("wallpaperSound"))
        val entries = listOf("theme.json" to metadata.toByteArray(), "images/motion-1234.jpg" to byteArrayOf(1))
        val result = BubblePackageReader.read(ByteArrayInputStream(pack(entries))).first.apply(AppSettings(), 2L)
        assertEquals(-1.2f, result.wallpaperHue)
        assertEquals(GlassMode.Dark, result.glassMode)
        assertFalse(result.wallpaperSound)
        assertEquals("motion-1234.jpg", result.wallpaper)
        assertNull(BubblePreset.capture(source, 1L, "bubble").look)
    }
    @Test fun wallpaperCannotEscapeOrBeSilentlyImportedAsAnOldPack() {
        val p = BubblePreset(look = WallpaperLook("wallpaper.jpg"))
        assertTrue(runCatching { WallpaperLook("../x.png").safe() }.isFailure)
        assertTrue(runCatching { BubblePackageReader.read(ByteArrayInputStream(pack(
            listOf("theme.json" to manifest(p), "images/wallpaper.jpg" to byteArrayOf(1))))) }.isFailure)
    }

    private fun pack(entries: List<Pair<String, ByteArray>>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() } }
    }.toByteArray()
    private fun manifest(preset: BubblePreset = BubblePreset()) = Json.encodeToString(BubblePackageManifest("cleos-bubble", 1, preset)).toByteArray()
    @Test fun presetRestoresBothSidesForCurrentCompanionAndKeepsOtherSettings() {
        val settings = AppSettings(userName = "Cleo", wallpaper = "wallpaper.png", myBubbleTheme = "peach", taBubbleThemes = mapOf("5" to "blue", "6" to "clear"),
            bubbleDecoration = BubbleDecoration(faceEmoji = "🥹"), bubblePaddingX = 18)
        val saved = BubblePreset.capture(settings, 5L, "我的方案")
        val restored = saved.apply(settings.copy(myBubbleTheme = "glass", bubblePaddingX = 6), 7L)
        assertEquals("peach", restored.myBubbleTheme)
        assertEquals("blue", restored.taBubbleThemes["7"])
        assertEquals("clear", restored.taBubbleThemes["6"])
        assertEquals("wallpaper.png", restored.wallpaper)
        assertEquals("Cleo", restored.userName)
        assertEquals(18, restored.bubblePaddingX)
        assertEquals("🥹", restored.bubbleDecoration.faceEmoji)
    }
    @Test fun packageWithoutImagesRoundTrips() {
        val preset = BubblePreset(name = "Emoji", messageSpacing = 24, decoration = BubbleDecoration(faceEmoji = "👩🏽‍🚀"))
        val result = BubblePackageReader.read(ByteArrayInputStream(pack(listOf("theme.json" to manifest(preset)))))
        assertEquals(preset, result.first)
    }
    @Test fun rejectsTraversalMissingImagesAndUnsupportedVersion() {
        val cases = listOf(
            listOf("theme.json" to manifest(), "images/../outside.png" to byteArrayOf(1)),
            listOf("theme.json" to manifest(BubblePreset(decoration = BubbleDecoration(faceImage = "bubble-x.png")))),
            listOf("theme.json" to Json.encodeToString(BubblePackageManifest("cleos-bubble", 99, BubblePreset())).toByteArray()))
        for (entries in cases) {
            try { BubblePackageReader.read(ByteArrayInputStream(pack(entries))); fail("Invalid package was accepted") }
            catch (_: IllegalArgumentException) { }
        }
    }
    @Test fun rejectsOversizedMetadataBeforeParsing() {
        try { BubblePackageReader.read(ByteArrayInputStream(pack(listOf("theme.json" to ByteArray(256 * 1024 + 1))))); fail("Oversized package was accepted") }
        catch (_: IllegalArgumentException) { }
    }
}
