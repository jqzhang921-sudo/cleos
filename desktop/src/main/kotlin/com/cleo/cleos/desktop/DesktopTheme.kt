package com.cleo.cleos.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import kotlinx.serialization.Serializable
import java.awt.Window
import java.nio.file.Files
import java.nio.file.Path

enum class DesktopThemeMode(val id: String, val label: String) {
    Light("light", "浅色"),
    Dark("dark", "深色"),
    System("system", "跟随系统");

    companion object {
        fun fromId(id: String): DesktopThemeMode = entries.find { it.id.equals(id, ignoreCase = true) } ?: Light
    }
}

@Serializable
data class DesktopUiPrefs(
    val themeMode: String = DesktopThemeMode.Light.id,
    val sidebarWidth: Int = 248,
) {
    fun normalized(): DesktopUiPrefs = copy(
        themeMode = DesktopThemeMode.fromId(themeMode).id,
        sidebarWidth = sidebarWidth.coerceIn(188, 380),
    )
}

internal fun loadUiPrefs(directory: Path): DesktopUiPrefs {
    val path = directory.resolve("ui-preferences.json")
    if (!Files.isRegularFile(path)) return DesktopUiPrefs()
    return runCatching { diskJson.decodeFromString<DesktopUiPrefs>(Files.readString(path)).normalized() }
        .getOrDefault(DesktopUiPrefs())
}

internal fun saveUiPrefs(directory: Path, prefs: DesktopUiPrefs) {
    runCatching {
        val bytes = diskJson.encodeToString(prefs.normalized()).toByteArray(Charsets.UTF_8)
        atomicWrite(directory.resolve("ui-preferences.json"), bytes)
    }
}

@Immutable
data class CleosDesktopColors(
    val isDark: Boolean,
    val railBg: Color,
    val sidebarBg: Color,
    val workspaceBg: Color,
    val inspectorBg: Color,
    val cardBg: Color,
    val inputBg: Color,
    val hoverBg: Color,
    val selectedBg: Color,
    val border: Color,
    val borderStrong: Color,
    val ink: Color,
    val muted: Color,
    val subtle: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val userBubble: Color,
    val userBubbleBorder: Color,
    val aiBubble: Color,
    val aiBubbleBorder: Color,
    val codeBg: Color,
    val noticeBg: Color,
    val noticeInk: Color,
    val noticeBorder: Color,
    val error: Color,
    val avatarTones: List<Color>,
)

internal val LightCleosColors = CleosDesktopColors(
    isDark = false,
    railBg = Color(0xFFF2F3F5),
    sidebarBg = Color(0xFFF7F8FA),
    workspaceBg = Color(0xFFFFFFFF),
    inspectorBg = Color(0xFFFAFAFC),
    cardBg = Color(0xFFF4F5F8),
    inputBg = Color(0xFFFFFFFF),
    hoverBg = Color(0xFFEBEDF2),
    selectedBg = Color(0xFFE9E7F8),
    border = Color(0xFFE5E7EB),
    borderStrong = Color(0xFFD1D5DB),
    ink = Color(0xFF18181B),
    muted = Color(0xFF646B78),
    subtle = Color(0xFF949BA7),
    accent = Color(0xFF5B50B6),
    accentSoft = Color(0xFFEFEEFA),
    onAccent = Color.White,
    userBubble = Color(0xFFF1EFFB),
    userBubbleBorder = Color(0xFFE0DCF5),
    aiBubble = Color(0xFFF7F8FA),
    aiBubbleBorder = Color(0xFFEAECF0),
    codeBg = Color(0xFFF2F4F7),
    noticeBg = Color(0xFFFFFBEB),
    noticeInk = Color(0xFF92400E),
    noticeBorder = Color(0xFFFDE68A),
    error = Color(0xFFB42318),
    avatarTones = listOf(
        Color(0xFFE4E0F5),
        Color(0xFFDCEEE9),
        Color(0xFFF7E5DA),
        Color(0xFFDCE8F6),
        Color(0xFFF3E0EA),
    ),
)

internal val DarkCleosColors = CleosDesktopColors(
    isDark = true,
    railBg = Color(0xFF131417),
    sidebarBg = Color(0xFF181A1F),
    workspaceBg = Color(0xFF1E2026),
    inspectorBg = Color(0xFF191B20),
    cardBg = Color(0xFF252830),
    inputBg = Color(0xFF23262E),
    hoverBg = Color(0xFF262932),
    selectedBg = Color(0xFF2C2944),
    border = Color(0xFF2C303A),
    borderStrong = Color(0xFF3B404E),
    ink = Color(0xFFF3F4F6),
    muted = Color(0xFF9CA3AF),
    subtle = Color(0xFF6B7280),
    accent = Color(0xFF8E84FA),
    accentSoft = Color(0xFF28263E),
    onAccent = Color(0xFF111118),
    userBubble = Color(0xFF2B2746),
    userBubbleBorder = Color(0xFF3E3866),
    aiBubble = Color(0xFF252830),
    aiBubbleBorder = Color(0xFF323642),
    codeBg = Color(0xFF16181D),
    noticeBg = Color(0xFF332714),
    noticeInk = Color(0xFFFCD34D),
    noticeBorder = Color(0xFF543F1C),
    error = Color(0xFFF97066),
    avatarTones = listOf(
        Color(0xFF322E4D),
        Color(0xFF243B37),
        Color(0xFF433228),
        Color(0xFF263649),
        Color(0xFF422C3A),
    ),
)

internal val LocalCleosColors = staticCompositionLocalOf { LightCleosColors }

internal fun CleosDesktopColors.toMaterialScheme(): ColorScheme = if (isDark) {
    darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSoft,
        onPrimaryContainer = ink,
        background = workspaceBg,
        onBackground = ink,
        surface = workspaceBg,
        onSurface = ink,
        surfaceVariant = cardBg,
        onSurfaceVariant = muted,
        outline = borderStrong,
        outlineVariant = border,
        error = error,
    )
} else {
    lightColorScheme(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = accentSoft,
        onPrimaryContainer = accent,
        background = workspaceBg,
        onBackground = ink,
        surface = workspaceBg,
        onSurface = ink,
        surfaceVariant = cardBg,
        onSurfaceVariant = muted,
        outline = borderStrong,
        outlineVariant = border,
        error = error,
    )
}

@Composable
internal fun resolveIsDarkTheme(modeId: String): Boolean = when (DesktopThemeMode.fromId(modeId)) {
    DesktopThemeMode.Light -> false
    DesktopThemeMode.Dark -> true
    DesktopThemeMode.System -> isSystemInDarkTheme()
}

@Composable
internal fun CleosDesktopTheme(
    modeId: String = DesktopThemeMode.Light.id,
    content: @Composable () -> Unit,
) {
    val dark = resolveIsDarkTheme(modeId)
    val palette = if (dark) DarkCleosColors else LightCleosColors
    CompositionLocalProvider(LocalCleosColors provides palette) {
        MaterialTheme(
            colorScheme = palette.toMaterialScheme(),
            typography = Typography(),
            content = content,
        )
    }
}

private interface DwmApi : com.sun.jna.Library {
    fun DwmSetWindowAttribute(hwnd: HWND, dwAttribute: Int, pvAttribute: IntByReference, cbAttribute: Int): Int
}

/** Tints native Windows 11 title bar to match the workspace rail; safely no-ops elsewhere. */
internal fun applyWindowsTitleBarTheme(window: Window, isDark: Boolean) {
    if (!System.getProperty("os.name").orEmpty().contains("Windows", ignoreCase = true)) return
    runCatching {
        val pointer = Native.getComponentPointer(window) ?: return
        val hwnd = HWND(pointer)
        val dwm = Native.load("dwmapi", DwmApi::class.java)
        dwm.DwmSetWindowAttribute(hwnd, 20, IntByReference(if (isDark) 1 else 0), 4)
        // COLORREF uses 0x00BBGGRR
        val captionColor = if (isDark) 0x00171413 else 0x00F5F3F2
        dwm.DwmSetWindowAttribute(hwnd, 35, IntByReference(captionColor), 4)
    }
}
