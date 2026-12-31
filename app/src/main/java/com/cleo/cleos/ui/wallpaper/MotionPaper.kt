package com.cleo.cleos.ui.wallpaper

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.ImageStore
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File

/** The glass samples the static poster. Video frames never invalidate the chat backdrop. */
@Composable
internal fun MotionPaper(poster: String, images: ImageStore, sound: Boolean) {
    val c = appContainer()
    val calling by remember(c) { c.calls.state.map { it != null }.distinctUntilChanged() }.collectAsStateWithLifecycle(true)
    val group by remember(c) { c.groupCalls.state.map { it != null }.distinctUntilChanged() }.collectAsStateWithLifecycle(true)
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    if (resumed && !calling && !group) key(poster) {
        val file = remember(poster) { runCatching { images.motionFile(poster) }.getOrNull() }
        if (file != null) AndroidView(
            factory = { MovieLayer(it, file) },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.dispose() },
            update = { it.audio(sound) }
        )
    }
}

private class MovieLayer(context: Context, val file: File) : TextureView(context), TextureView.SurfaceTextureListener {
    private var player: MediaPlayer? = null
    private var volume = 0f
    private var videoWidth = 0
    private var videoHeight = 0
    init {
        isOpaque = false
        surfaceTextureListener = this
    }
    fun audio(on: Boolean) {
        volume = if (on) 1f else 0f
        if (videoWidth > 0) player?.setVolume(volume,volume)
    }
    private fun fit() {
        if (width<=0 || height<=0 || videoWidth<=0 || videoHeight<=0) return
        val ratio = videoWidth.toFloat()/videoHeight * height/width
        setTransform(Matrix().apply { setScale(maxOf(1f,ratio),maxOf(1f,1f/ratio),width/2f,height/2f) })
    }
    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
        try {
            val mp = MediaPlayer()
            player = mp
            val surface = Surface(texture)
            try { mp.setSurface(surface) } finally { surface.release() }
            mp.setDataSource(file.path)
            mp.setOnErrorListener { source, _, _ ->
                if (source === player) dispose()
                true
            }
            mp.setOnPreparedListener { source ->
                if (source === player) {
                    videoWidth = source.videoWidth
                    videoHeight = source.videoHeight
                    fit()
                    source.isLooping = true
                    source.setVolume(volume,volume)
                    source.start()
                }
            }
            mp.prepareAsync()
        } catch (_: Exception) { dispose() }
    }
    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) = fit()
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean { dispose(); return true }
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    fun dispose() {
        val old = player
        player = null
        videoWidth = 0
        old?.release()
    }
}
