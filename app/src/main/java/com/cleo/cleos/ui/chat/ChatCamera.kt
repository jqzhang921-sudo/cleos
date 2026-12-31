package com.cleo.cleos.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

/** Keep the full-size capture private until the normal attachment importer has copied it. */
@Composable
internal fun rememberChatCamera(
    target: String?,
    onProblem: (String) -> Unit,
    onPhoto: (Uri, () -> Unit) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val dir = remember(context) { File(context.cacheDir, "chat-camera") }
    var owner by rememberSaveable { mutableStateOf<String?>(null) }
    var filename by rememberSaveable { mutableStateOf<String?>(null) }
    var ready by rememberSaveable { mutableStateOf(false) }
    fun uri(file: File) = FileProvider.getUriForFile(context, context.packageName + ".chatcamera", file)
    fun discard() {
        filename?.let { File(dir, it).delete() }
        filename = null
        owner = null
        ready = false
    }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) ready = true else discard()
    }
    fun open() {
        try {
            dir.mkdirs()
            dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86_400_000L }?.forEach { it.delete() }
            val file = File.createTempFile("photo-", ".jpg", dir)
            filename = file.name
            take.launch(uri(file))
        } catch (_: Exception) {
            discard()
            onProblem("无法打开相机，请检查手机相机和存储空间")
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && owner == target) open()
        else {
            discard()
            onProblem(if (granted) "对话已切换，请重新拍照" else "拍照需要相机权限，可在系统设置中允许 Cleos 使用相机")
        }
    }
    // After activity recreation the conversation may not have finished loading yet.
    LaunchedEffect(ready, target) {
        if (!ready || target == null) return@LaunchedEffect
        val file = filename?.let { File(dir, it) }
        if (owner != target || file == null || file.length() == 0L) {
            onProblem(if (owner != target) "对话已切换，照片没有添加" else "没有读到照片，请重新拍摄")
            discard()
            return@LaunchedEffect
        }
        ready = false
        filename = null
        owner = null
        onPhoto(uri(file)) { file.delete() }
    }
    return {
        if (target != null && owner == null) {
            owner = target
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) open()
            else permission.launch(Manifest.permission.CAMERA)
        }
    }
}
