package com.cleo.cleos.ui.settings

import com.cleo.cleos.ui.common.ExpandableHint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.ai.ChatException
import com.cleo.cleos.ai.CHATGPT_ROUTE
import com.cleo.cleos.ai.CHATGPT_USAGE_URL
import com.cleo.cleos.ai.ChatGptModel
import com.cleo.cleos.ai.ChatGptProfiles
import com.cleo.cleos.ai.ChatGptSignInStage
import com.cleo.cleos.glass.LocalGlassPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

@Composable
internal fun ChatGptSection(vm: SettingsViewModel) {
    val account = vm.chatGptAccount
    val profiles: ChatGptProfiles? by account.profiles.collectAsStateWithLifecycle(initialValue = null)
    val saved = profiles?.saved.orEmpty()
    val active = profiles?.active
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val palette = LocalGlassPalette.current
    var request by remember { mutableStateOf<Job?>(null) }
    var signInStage by remember { mutableStateOf<ChatGptSignInStage?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var showAccounts by remember { mutableStateOf(false) }
    var showUsage by remember(active?.id) { mutableStateOf(false) }
    var showPlanNotice by remember { mutableStateOf(false) }
    var available by remember(active?.id, active?.hasPlan) { mutableStateOf<List<ChatGptModel>?>(null) }
    LaunchedEffect(active?.hasPlan) {
        if (active?.hasPlan == true && !account.planNoticeSeen()) showPlanNotice = true
    }

    fun run(launchingBrowser: Boolean = false, block: suspend () -> Unit) {
        if (request?.isActive == true) return
        status = null
        signInStage = if (launchingBrowser) ChatGptSignInStage.Browser else null
        request = scope.launch {
            try { block() }
            catch (error: CancellationException) { throw error }
            catch (error: ChatException) { status = chatGptLoginError(signInStage, error.message.orEmpty()) }
            catch (_: ActivityNotFoundException) { status = "找不到可打开 ChatGPT 页面的浏览器。" }
            catch (error: IOException) { status = chatGptLoginError(signInStage, chatGptNetworkIssue(error)) }
            catch (_: Exception) { status = chatGptLoginError(signInStage, "这次操作未完成，请重试。") }
            finally {
                signInStage = null
                request = null
            }
        }
    }

    fun signIn(id: String? = null) = run(launchingBrowser = true) {
        account.signIn(id, progress = { signInStage = it }, awaitForeground = {
            lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        }) { url ->
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        }
    }

    ExpandableHint("选用后，TA 可以用你的 ChatGPT 套餐聊天、看图、生成通话回复和主动发消息。Cleos 会把请求需要的上下文发给 OpenAI。转写和朗读由你设置的语音服务提供。",
        color = palette.contentSecondary, fontSize = 13.sp, lineHeight = 19.sp)
    val connectionState = when {
        profiles == null -> "正在读取连接状态…"
        active?.hasPlan == true && vm.chat.activeUrl == CHATGPT_ROUTE -> "已连接 · 这个 TA 正使用 ChatGPT 套餐"
        active?.hasPlan == true -> "已连接，可以给 TA 选模型"
        active?.signedIn == true -> "已登录，尚未获得套餐使用权限"
        else -> "未连接 ChatGPT"
    }
    val accountLabel = active?.takeIf { it.signedIn }?.let { "\n${it.label}" }.orEmpty()
    Text("$connectionState$accountLabel", color = palette.content, fontSize = 14.sp, lineHeight = 20.sp)
    val pending = signInStage
    if (pending != null) {
        Text(
            when (pending) {
                ChatGptSignInStage.Browser -> "请在浏览器完成授权，然后返回 Cleos。"
                ChatGptSignInStage.ReturnToApp -> "已收到浏览器授权，返回 Cleos 后继续。"
                ChatGptSignInStage.Exchange -> "已收到浏览器授权，正在向 OpenAI 换取登录凭据…"
                ChatGptSignInStage.Verify -> "已取得登录凭据，正在验证 ChatGPT 账号…"
            }, color = palette.contentSecondary, fontSize = 13.sp,
        )
        Chip("取消登录", selected = false) { request?.cancel() }
    } else if (profiles != null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (active?.hasPlan == true) {
                Chip(if (request?.isActive == true) "正在处理…" else "给这个 TA 选模型", selected = true) {
                    run {
                        val list = vm.chatGptResponses.models(active.id)
                        if (list.isEmpty()) status = "这个 ChatGPT 账号当前没有可选模型。" else available = list
                    }
                }
            } else {
                Chip("Continue with ChatGPT", selected = true) { signIn(active?.id) }
            }
            if (saved.isNotEmpty()) {
                Chip("ChatGPT 账号", selected = false) { if (request?.isActive != true) showAccounts = true }
            }
            Chip("用量与额度", selected = false) {
                if (request?.isActive != true) showUsage = true
            }
        }
    }
    status?.let { Text(it, color = palette.contentSecondary, fontSize = 13.sp, lineHeight = 19.sp) }

    if (showUsage) {
        ChatGptUsageDialog(
            usage = vm.chatGptUsage,
            profile = active?.takeIf { it.signedIn },
            onClose = { showUsage = false },
            onOpenOfficial = {
                showUsage = false
                run { CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(CHATGPT_USAGE_URL)) }
            },
        )
    }

    if (showPlanNotice) {
        val dismiss = {
            showPlanNotice = false
            scope.launch { account.markPlanNoticeSeen() }
            Unit
        }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("可以使用你的 ChatGPT 套餐") },
            text = { Text("给 TA 选用 GPT 模型后，符合条件的请求会使用你的 ChatGPT 套餐用量，包括你已开启的主动唤醒。你可以在 ChatGPT 设置里查看和管理用量。") },
            confirmButton = { TextButton(onClick = dismiss) { Text("知道了") } },
        )
    }

    if (showAccounts) AlertDialog(
        onDismissRequest = { showAccounts = false },
        title = { Text("ChatGPT 账号") },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                item { Text("使用 ChatGPT 登录的 TA 共用这里选中的账号。", fontSize = 13.sp) }
                items(saved, key = { it.id }) { profile ->
                    TextButton(onClick = {
                        showAccounts = false
                        if (profile.signedIn && profile.hasPlan) run { account.select(profile.id) } else signIn(profile.id)
                    }) { Text(profile.label + if (profile.id == active?.id) " · 当前" else "") }
                }
                if (active?.signedIn == true) item {
                    TextButton(onClick = {
                        showAccounts = false
                        signIn(active.id)
                    }) { Text("重新授权") }
                    TextButton(onClick = {
                        showAccounts = false
                        run {
                            status = if (account.signOut()) "已退出 ChatGPT。"
                            else "已从 Cleos 退出。请到 ChatGPT 设置确认是否已断开授权。"
                        }
                    }) { Text("退出当前账号") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showAccounts = false; signIn() }) { Text("添加账号") } },
        dismissButton = { TextButton(onClick = { showAccounts = false }) { Text("关闭") } },
    )

    available?.let { models ->
        AlertDialog(
            onDismissRequest = { available = null },
            title = { Text("给这个 TA 选一个 GPT 模型") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(models, key = { it.slug }) { model ->
                        TextButton(onClick = {
                            active?.let { vm.chat.useChatGpt(it.id, model.slug) }
                            available = null
                        }) { Text(model.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { available = null }) { Text("取消") } },
        )
    }
}

internal fun chatGptLoginError(stage: ChatGptSignInStage?, detail: String): String = when (stage) {
    ChatGptSignInStage.Exchange -> "换取登录凭据失败。$detail"
    ChatGptSignInStage.Verify -> "验证 ChatGPT 账号失败。$detail"
    else -> detail
}

internal fun chatGptNetworkIssue(error: IOException): String = when (error) {
    is UnknownHostException -> "无法解析 OpenAI 的域名。"
    is SSLException -> "与 OpenAI 的安全连接失败。"
    is InterruptedIOException -> "请求 OpenAI 超时。"
    else -> "与 OpenAI 的网络连接中断，请重试。"
}
