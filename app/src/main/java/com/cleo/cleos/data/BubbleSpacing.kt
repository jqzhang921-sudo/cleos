package com.cleo.cleos.data

/** Shared by chat, previews and portable bubble presets. Decorations still reserve their own room. */
object BubbleSpacing {
    const val DEFAULT = 6
    const val MAX = 24
    fun normalized(value: Int) = value.coerceIn(0, MAX)
}
