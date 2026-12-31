package com.cleo.cleos.ui.chat

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.cleo.cleos.ai.Creation
import com.cleo.cleos.ai.CreationPage
import com.cleo.cleos.glass.LocalGlassPalette
import org.json.JSONArray

@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
private fun player(context: Context, html: String, saved: String?, failed: () -> Unit): WebView {
    val page = CreationPage.wrap(html, saved)
    return WebView(context).apply {
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
        isSaveEnabled = false
        setOnLongClickListener { true }
        setDownloadListener { _, _, _, _, _ -> }
        settings.apply {
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            blockNetworkLoads = true
            blockNetworkImage = true
            domStorageEnabled = false
            databaseEnabled = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = true
            javaScriptEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.url.scheme == "data" || request.url.toString() == "about:srcdoc") return null
                return WebResourceResponse("text/plain", "utf-8", 403, "Offline", emptyMap(), byteArrayOf().inputStream())
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                (view.parent as? ViewGroup)?.removeView(view)
                failed()
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            // Chromium can include the full data URL (the whole work) in console logs.
            override fun onConsoleMessage(message: ConsoleMessage) = true
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<android.net.Uri>>,
                params: FileChooserParams): Boolean { callback.onReceiveValue(null); return true }
        }
        // No JavaScript interface. Only bounded checkpoint data is read automatically. Sharing requires a user gesture.
        loadData(android.util.Base64.encodeToString(page.toByteArray(), android.util.Base64.NO_WRAP), "text/html", "base64")
    }
}

@Composable
private fun Frame(view: WebView, modifier: Modifier) {
    AndroidView(modifier = modifier, factory = { context ->
        FrameLayout(context).apply {
            (view.parent as? ViewGroup)?.removeView(view)
            addView(view, ViewGroup.LayoutParams(-1, -1))
        }
    }, onRelease = { it.removeAllViews() })
}

@Composable
internal fun CreationPlayer(creation: Creation, title: String, messageId: Long, send: ((String) -> Boolean)? = null, onFavorite: (() -> Unit)? = null) {
    val p = LocalGlassPalette.current
    val context = LocalContext.current
    val slot = remember(messageId, creation.html) { CreationPage.slot(messageId, creation.html) }
    val prefs = remember { context.getSharedPreferences("creation_progress", Context.MODE_PRIVATE) }
    var hasSave by remember(slot) { mutableStateOf(prefs.contains(slot)) }
    var reset by remember(slot) { mutableStateOf(false) }
    val inlineHeight = if (LocalPlainReplies.current)
        (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * .43f).dp.coerceIn(330.dp, 510.dp)
    else 330.dp
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun releaseFocus() { focus.clearFocus(force = true); keyboard?.hide() }
    var active by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf<String?>(null) }
    fun close() { active = false; full = false; preview = null }
    if (!active) {
        Text(error ?: "TA 创作的互动网页 · 请勿输入隐私信息", color = p.contentSecondary, fontSize = 13.sp)
        if (hasSave) {
            TextButton(onClick = { reset = true }) { Text("本机已存档 · 重新开始", color = p.accentContent) }
            if (reset) AlertDialog(onDismissRequest = { reset = false },
                title = { Text("重新开始「$title」？") },
                text = { Text("聊天和收藏共用这份进度。清除后无法恢复，作品会保留。") },
                confirmButton = { TextButton(onClick = {
                    prefs.edit().remove(slot).apply()
                    hasSave = false
                    reset = false
                }) { Text("清除进度") } },
                dismissButton = { TextButton(onClick = { reset = false }) { Text("取消") } })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { releaseFocus(); error = null; active = true }, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = p.accent)) { Text(if (hasSave) "继续玩" else "打开作品") }
            if (onFavorite != null) TextButton(onClick = onFavorite) { Text("收藏作品", color = p.accentContent) }
        }
        return
    }
    val view = remember(creation) {
        try {
            player(context, creation.html, prefs.getString(slot, null)) { close(); error = "作品意外停止，可以重新打开。" }
        } catch (_: Exception) { null }
    }
    if (view == null) {
        Text("系统网页组件不可用，请检查 Android System WebView。", color = p.content)
        TextButton(onClick = { close() }) { Text("返回") }
        return
    }
    // Read only the outer page's pending checkpoint. No file access, DOM storage
    // or callable native bridge is granted to generated scripts.
    fun checkpoint(finish: Boolean = false) {
        view.evaluateJavascript("(()=>{const s=window.cleosCheckpoint;window.cleosCheckpoint=null;return s})()") { raw ->
            if (raw != null && raw.startsWith('"') && raw.length <= CreationPage.limit * 6 + 2) {
                val data = runCatching { JSONArray("[$raw]").getString(0) }.getOrNull()
                if (data != null && data.length <= CreationPage.limit && data.startsWith('{')) {
                    prefs.edit().putString(slot, data).apply()
                    hasSave = true
                }
            }
            if (finish) view.destroy()
        }
    }
    LaunchedEffect(view) {
        while (true) {
            kotlinx.coroutines.delay(600)
            checkpoint()
        }
    }
    DisposableEffect(view) {
        onDispose {
            (view.parent as? ViewGroup)?.removeView(view)
            checkpoint(finish = true)
        }
    }
    LifecycleResumeEffect(view) {
        view.onResume()
        onPauseOrDispose { if (view.parent != null) { checkpoint(); view.onPause() } }
    }
    fun share() {
        view.clearFocus()
        releaseFocus()
        view.evaluateJavascript("[cleosValue,cleosFailed]") { raw ->
            if (!active) return@evaluateJavascript
            val data = runCatching { JSONArray(raw) }.getOrNull()
            val text = data?.optString(0).orEmpty().take(600)
                .filterNot { it.isISOControl() && it != '\n' || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }.trim()
            error = when {
                text == sent -> "这份结果已经发过啦"
                text.isNotBlank() -> { preview = text; null }
                data == null || data.optBoolean(1) -> "作品运行出错，试试让 TA 重新制作。"
                else -> "还没有可分享的结果"
            }
        }
    }
    if (full) {
        Dialog(onDismissRequest = { full = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.safeDrawingPadding()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (onFavorite != null) TextButton(onClick = onFavorite) { Text("收藏") }
                        TextButton(onClick = { full = false }) { Text("缩小") }
                        TextButton(onClick = { close() }) { Text("关闭") }
                    }
                    Frame(view, Modifier.fillMaxWidth().weight(1f))
                    error?.let { Text(it, Modifier.padding(horizontal = 12.dp)) }
                    if (send != null) TextButton(onClick = { share() }, modifier = Modifier.fillMaxWidth()) { Text("分享结果给 TA") }
                }
            }
        }
        Spacer(Modifier.height(inlineHeight + 55.dp))
    } else {
        Frame(view, Modifier.fillMaxWidth().height(inlineHeight)
            .then(if (LocalPlainReplies.current) Modifier.clip(RoundedCornerShape(14.dp)) else Modifier))
        error?.let { Text(it, color = p.contentSecondary, fontSize = 13.sp) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (onFavorite != null) TextButton(onClick = onFavorite) { Text("收藏", color = p.accentContent) }
            TextButton(onClick = { view.clearFocus(); releaseFocus(); full = true }) { Text("放大", color = p.accentContent) }
            if (send != null) TextButton(onClick = { share() }) { Text("分享", color = p.accentContent) }
            TextButton(onClick = { close() }) { Text("关闭", color = p.accentContent) }
        }
    }
    preview?.let { body ->
        AlertDialog(onDismissRequest = { preview = null }, title = { Text("分享作品结果？") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("以下文字由作品生成。确认后会引用「$title」发给 TA。", fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Text(body)
            } },
            confirmButton = { TextButton(onClick = {
                if (preview == body && sent != body && send?.invoke(body) == true) {
                    sent = body
                    close()
                }
            }) { Text("发送回复") } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("继续玩") } })
    }
}
