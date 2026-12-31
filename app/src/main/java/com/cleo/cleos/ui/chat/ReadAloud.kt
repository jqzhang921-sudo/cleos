package com.cleo.cleos.ui.chat

import android.media.MediaPlayer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What 朗读 puts in the chat's "playing" mark for a message, beside the file names a voice message plays under. */
internal fun readingMark(messageId: Long) = "read:$messageId"

/**
 * Plays [file] to its end. Cancelling releases the player. Throws when the file can't be played.
 */
internal suspend fun playToEnd(file: File) = suspendCancellableCoroutine<Unit> { cont ->
    val p = MediaPlayer()
    cont.invokeOnCancellation {
        runCatching { p.stop() }
        p.release()
    }
    p.setOnCompletionListener {
        p.release()
        if (cont.isActive) cont.resume(Unit)
    }
    p.setOnErrorListener { _, _, _ ->
        p.release()
        if (cont.isActive) cont.resumeWithException(IllegalStateException("can't play ${file.name}"))
        true
    }
    try {
        p.setDataSource(file.path)
        p.prepare()
        p.start()
    } catch (e: Exception) {
        p.release()
        if (cont.isActive) cont.resumeWithException(e)
    }
}
