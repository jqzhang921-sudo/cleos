package com.cleo.cleos.data

import kotlinx.serialization.Serializable

@Serializable
data class SharedSong(
    val title: String, val artist: String, val durationMs: Long, val player: String,
    val savedAt: Long, val mine: String? = null, val theirs: String? = null,
) {
    // null means this person hasn't saved it. An empty string is a heart without a note.
    val key: String get() = "$title|$artist|${durationMs / 1000}"
}

fun AppSettings.saveSong(id: Long, song: SharedSong, note: String, fromTa: Boolean): AppSettings {
    require(id > 0 && song.title.isNotBlank())
    val songs = playlists[id.toString()].orEmpty()
    val old = songs.firstOrNull { it.key == song.key }
    val base = old ?: song.copy(mine = null, theirs = null)
    val text = note.trim().take(160)
    val item = if (fromTa) base.copy(theirs = text.ifEmpty { base.theirs.orEmpty() })
        else base.copy(mine = text)
    val next = if (old == null) listOf(item) + songs else songs.map { if (it.key == item.key) item else it }
    return copy(playlists = playlists + (id.toString() to next))
}

fun AppSettings.removeSong(id: Long, key: String): AppSettings {
    val rest = playlists[id.toString()].orEmpty().filterNot { it.key == key }
    return copy(playlists = if (rest.isEmpty()) playlists - id.toString() else playlists + (id.toString() to rest))
}
