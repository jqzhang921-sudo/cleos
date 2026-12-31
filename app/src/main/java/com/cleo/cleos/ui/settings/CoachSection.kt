package com.cleo.cleos.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.DialogProperties
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.AppContainer
import com.cleo.cleos.ai.PhoneStatusReader
import com.cleo.cleos.focus.*
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.*

private data class AppChoice(val app: ChosenApp, val launcher: ResolveInfo? = null)

@Composable
private fun AppChoiceIcon(choice: AppChoice, cache: LruCache<String, ImageBitmap>) {
    val context = LocalContext.current
    val size = 36.dp
    val pixels = with(LocalDensity.current) { size.roundToPx() }
    val key = "${choice.app.pkg}:$pixels"
    val icon by produceState(cache.get(key), key, cache) {
        if (value == null) value = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val bitmap = try {
                val drawable = choice.launcher?.loadIcon(pm) ?: pm.getApplicationIcon(choice.app.pkg)
                drawable.toBitmap(pixels, pixels).asImageBitmap()
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                null
            } catch (_: RuntimeException) {
                null
            }
            bitmap?.also { cache.put(key, it) }
        }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        val image = icon
        if (image != null) Image(image, contentDescription = null, modifier = Modifier.fillMaxSize())
        else Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.secondaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                Text(choice.app.name.take(1).ifBlank { "?" }, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

private fun choices(ctx:Context):List<AppChoice> {
    val pm=ctx.packageManager
    val blocked=mutableSetOf(ctx.packageName,"android","com.android.settings","com.android.systemui","com.android.phone")
    listOf(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),Intent(Settings.ACTION_SETTINGS),
        Intent(Intent.ACTION_DIAL),Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CONTACTS)).forEach { intent ->
        pm.queryIntentActivities(intent,0).forEach { blocked.add(it.activityInfo.packageName) }
    }
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
        .mapNotNull {
            val pkg=it.activityInfo.packageName
            if(pkg in blocked || Regex("launcher|permissioncontroller|packageinstaller|emergency|dialer|incallui|securitycenter").containsMatchIn(pkg.lowercase())) null
            else AppChoice(ChosenApp(pkg,it.loadLabel(pm).toString().filterNot(Char::isISOControl).take(50)), it)
        }.distinctBy { it.app.pkg }.sortedBy { it.app.name }
}

@Composable
internal fun CoachSection() {
    val c=appContainer()
    val coach=c.coach
    val current by c.companions.current.collectAsStateWithLifecycle(null)
    val ta=current ?: return
    val key=ta.permissionKey()
    val grants by coach.permissions.collectAsStateWithLifecycle()
    val ready by coach.ready.collectAsStateWithLifecycle()
    val active by coach.active.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    val ctx=LocalContext.current
    val selected=grants[key].orEmpty()
    var preferred by remember(key) { mutableStateOf(coach.preferred(key)) }
    var editingMode by remember(key) { mutableStateOf<String?>(null) }
    var choosing by remember(key) { mutableStateOf(false) }
    var minutes by remember(key) { mutableIntStateOf(25) }
    ListCard("陪我自律") {
        ToolPermissionGuide(coachFirst=true)
        Text("只对 "+ta.name.ifBlank { "TA" }+" 生效 · 每次打开应用或开始监督都需要你确认。",style=MaterialTheme.typography.bodySmall)
        TextButton(enabled=ready,onClick={choosing=true}) { Text("选择应用与权限 · 已选 "+selected.size+" 项") }
        TextButton({editingMode="default"}) { Text("默认模式 · "+preferred.title+"  ›") }
        active?.let { a ->
            var tick by remember { mutableLongStateOf(0L) }
            LaunchedEffect(a.id) { while(true) { delay(10000);tick++ } }
            Text(remember(tick,a,key) { if(a.owner==key) coach.summary(a) else "另一位 TA 正在陪你自律" })
            Row {
                if(a.owner==key && a.focusId==null) TextButton({editingMode=a.id}) { Text("切换模式") }
                TextButton(onClick={coach.stop(a.id)}) { Text("结束监督") }
            }
        } ?: run {
            if(selected.any { it.supervise }) {
                Text("直接开始监督",style=MaterialTheme.typography.titleSmall)
                Text("先选时长，再点应用。选「认真监督」或「严格陪伴」后确认，打开被监督的应用才会弹出悬浮提醒。",style=MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(5,15,25,45,60).forEach { n ->
                        FilterChip(minutes==n,{minutes=n},{ Text("$n 分钟") })
                    }
                }
                selected.filter { it.supervise }.forEach { app ->
                    TextButton(onClick={scope.launch {
                        if(!coach.propose(ta,app,AgreementTools.START,minutes,Support.Gentle,"",null,null))
                            Toast.makeText(ctx,"请先处理已有请求",Toast.LENGTH_SHORT).show()
                    }}) { Text("监督我少用「"+app.name+"」") }
                }
            }
        }
    }
    editingMode?.let { id ->
        val defaults=id=="default"
        val session=active?.takeIf { it.id==id && it.owner==key }
        var choice by remember(id) { mutableStateOf(session?.mode ?: preferred) }
        var problem by remember { mutableStateOf(false) }
        AlertDialog(onDismissRequest={editingMode=null},title={Text(if(defaults) "默认监督模式" else "切换本次模式")},
            text={ Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if(defaults) "下次开始时自动选中，仍需你确认。" else "保留剩余时间、休息状态和提醒次数。")
                Modes(choice) { choice=it; problem=false }
                if(!defaults) Access(coach,choice)
                if(problem) Text("请检查悬浮窗权限或确认监督仍在进行。",color=MaterialTheme.colorScheme.error)
            } },confirmButton={TextButton({
                if(defaults) { coach.prefer(key,choice); preferred=choice; editingMode=null }
                else if(coach.changeMode(id,key,choice)) editingMode=null
                else problem=true
            }) {Text("确定")}},dismissButton={TextButton({editingMode=null}) {Text("取消")}})
    }
    if(choosing) Dialog(onDismissRequest={choosing=false}, properties=DialogProperties(usePlatformDefaultWidth=false)) {
        var edits by remember { mutableStateOf(selected.associateBy { it.pkg }) }
        var query by remember { mutableStateOf("") }
        var saving by remember { mutableStateOf(false) }
        // Keep launcher metadata and bitmaps local to the picker, outside saved permissions.
        val icons = remember { LruCache<String, ImageBitmap>(48) }
        val apps by produceState<List<AppChoice>?>(null) {
            value=withContext(Dispatchers.IO) {
                (choices(ctx) + selected.map { AppChoice(it) }).distinctBy { it.app.pkg }
            }
        }
        val visible = remember(apps,query) {
            val term = query.trim()
            apps.orEmpty().filter { it.app.name.contains(term,true) || it.app.pkg.contains(term,true) }
        }
        Surface(modifier=Modifier.imePadding().padding(horizontal=12.dp).widthIn(max=500.dp).fillMaxWidth(),
            shape=MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().fillMaxHeight(.83f).padding(18.dp)) {
                Text("允许 "+ta.name.ifBlank { "TA" }+" 提议",style=MaterialTheme.typography.titleMedium)
                Text("打开和监督可分开选。授权名单保存在本机。私聊时 TA 可查询本次约定的应用名、剩余时间和提醒次数，这些信息会发给模型服务商。",style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(query,{query=it},modifier=Modifier.fillMaxWidth().padding(vertical=8.dp),
                    placeholder={Text("搜索应用或包名")},singleLine=true,shape=RoundedCornerShape(16.dp))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("应用",Modifier.weight(1f))
                    Text("打开",Modifier.width(48.dp),textAlign=TextAlign.Center)
                    Text("监督",Modifier.width(48.dp),textAlign=TextAlign.Center)
                }
                if(apps==null) LinearProgressIndicator()
                LazyColumn(Modifier.weight(1f)) {
                    if (apps != null && visible.isEmpty()) item {
                        Text("没有找到匹配的应用", Modifier.padding(vertical=16.dp), color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(visible,key={it.app.pkg}) { choice ->
                        val app = choice.app
                        val item=edits[app.pkg] ?: app
                        Row(Modifier.fillMaxWidth().heightIn(min=60.dp),verticalAlignment=Alignment.CenterVertically) {
                            AppChoiceIcon(choice,icons)
                            Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                                Text(app.name,style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                                Text(app.pkg,style=MaterialTheme.typography.labelSmall,maxLines=1,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant,overflow=TextOverflow.Ellipsis)
                            }
                            Checkbox(item.launch,{edits=edits+(app.pkg to item.copy(launch=it))})
                            Checkbox(item.supervise,{edits=edits+(app.pkg to item.copy(supervise=it))})
                        }
                    }
                }
                Row {
                    TextButton({choosing=false}) { Text("取消") }
                    Spacer(Modifier.weight(1f))
                    Button(enabled=!saving,onClick={
                        saving=true
                        scope.launch {
                            runCatching { coach.save(key,edits.values.toList()) }.onSuccess { choosing=false }
                                .onFailure { saving=false; Toast.makeText(ctx,"保存失败，请重试",Toast.LENGTH_SHORT).show() }
                        }
                    }) { Text("保存") }
                }
            }
        }
    }
}

@Composable
private fun Modes(mode:Support, select:(Support)->Unit) {
    Support.entries.forEach { option ->
        Row(Modifier.fillMaxWidth().clickable { select(option) },verticalAlignment=Alignment.CenterVertically) {
            RadioButton(mode==option,{select(option)})
            Text(option.title)
        }
    }
}

@Composable
internal fun Access(coach:AppCoach,mode:Support) {
    val ctx=LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    fun settings(i:Intent) {
        runCatching { ctx.startActivity(i) }.recoverCatching { ctx.startActivity(i.setData(null)) }
            .onFailure { Toast.makeText(ctx,"请在系统设置中手动授权",Toast.LENGTH_SHORT).show() }
    }
    key(revision) {
        if(!PhoneStatusReader.usageAllowed(ctx)) TextButton({settings(PhoneStatusReader.accessIntent(ctx))}) { Text("允许使用情况访问") }
        if(!coach.canNotify()) {
            if(Build.VERSION.SDK_INT>=33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                TextButton({request.launch(android.Manifest.permission.POST_NOTIFICATIONS)}) { Text("允许通知") }
            TextButton({settings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,ctx.packageName))}) { Text("检查通知设置") }
        }
        if(mode!=Support.Gentle && !Settings.canDrawOverlays(ctx))
            TextButton({settings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+ctx.packageName)))}) { Text("允许悬浮窗") }
    }
}

@Composable
internal fun CoachPrompt(container:AppContainer,activity:Activity) {
    val coach=container.coach
    val pending by coach.proposal.collectAsStateWithLifecycle()
    val p=pending ?: return
    val ta by container.companions.current.collectAsStateWithLifecycle(null)
    if(ta?.permissionKey()!=p.owner) return
    var wakeOnEnd by remember(p) { mutableStateOf(true) }
    var mode by remember(p) { mutableStateOf(p.mode) }
    var error by remember(p) { mutableStateOf<String?>(null) }
    val title=when(p.action) {
        AgreementTools.OPEN -> "打开应用"
        AgreementTools.ADJUST -> "重新计时"
        AgreementTools.END -> "结束监督"
        else -> "陪我自律"
    }
    AlertDialog(onDismissRequest=coach::dismiss,title={Text(title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(p.name+" · "+p.app.name+if(p.minutes>0) " · "+p.minutes+" 分钟" else "")
            Text(p.app.pkg,style=MaterialTheme.typography.labelSmall)
            if(p.action==AgreementTools.START) {
                if(p.text.isNotBlank()) Text("提醒语「"+p.text+"」")
                Modes(mode) { mode=it }
                Text(when(mode) {
                    Support.Gentle -> "打开时只发通知，不弹悬浮卡片。"
                    Support.Nudge -> "进入被监督的应用后，弹出可关闭的悬浮卡片。"
                    Support.Guard -> "使用被监督的应用时持续悬浮，切走即收起，可从通知栏或 Cleos 结束。"
                }+"仅在计时期间本机检查前台应用，不读取屏幕。可从通知结束。系统清理后台可能中断提醒，无法强制锁定。",style=MaterialTheme.typography.bodySmall)
                if(ta?.proactive==true) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(wakeOnEnd,{wakeOnEnd=it})
                        Text("到期让 TA 主动找我",style=MaterialTheme.typography.bodyMedium)
                    }
                    Text("自然结束时会向模型提供提醒次数，可能产生接口用量。",style=MaterialTheme.typography.bodySmall)
                } else Text("TA 的主动消息已关闭，到期不会发私聊。",style=MaterialTheme.typography.bodySmall)
                Access(coach,mode)
            }
            error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
        }
    },confirmButton={TextButton({error=coach.accept(activity,p,mode,wakeOnEnd && ta?.proactive==true)}) { Text("确认"+title) }},
        dismissButton={TextButton(coach::dismiss) { Text("取消") }})
}
