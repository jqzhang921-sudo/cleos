package com.cleo.cleos.focus

import android.app.*
import android.content.*
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import com.cleo.cleos.MainActivity
import com.cleo.cleos.R
import com.cleo.cleos.ai.PhoneStatusReader
import com.cleo.cleos.data.db.CompanionEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class AppCoach(private val context:Context,private val scope:CoroutineScope,private val visible:()->Boolean) {
    private val file=AtomicFile(File(context.noBackupFilesDir,"app-companions.json"))
    internal val permissions=MutableStateFlow<Map<String,List<ChosenApp>>>(emptyMap())
    internal val ready=MutableStateFlow(false)
    internal val active=MutableStateFlow<Agreement?>(null)
    internal val proposal=MutableStateFlow<AppProposal?>(null)
    private val nm=context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    init {
        scope.launch(Dispatchers.IO) {
            permissions.value=runCatching { Json.decodeFromString<Map<String,List<ChosenApp>>>(file.readFully().decodeToString()) }.getOrDefault(emptyMap())
            ready.value=true
        }
    }
    private val modes = context.getSharedPreferences("coach_modes", Context.MODE_PRIVATE)
    internal fun preferred(key:String) = Support.entries.firstOrNull { it.name == modes.getString(key,null) } ?: Support.Gentle
    internal fun prefer(key:String, mode:Support) { modes.edit().putString(key,mode.name).apply() }

    internal fun changeMode(id:String, owner:String, mode:Support):Boolean {
        val a=active.value ?: return false
        if(a.id!=id || a.owner!=owner || a.focusId!=null || a.finish<=SystemClock.elapsedRealtime()) return false
        if(mode!=Support.Gentle && !Settings.canDrawOverlays(context)) return false
        active.value=a.copy(mode=mode)
        nm.cancel(WARNING)
        return true
    }

    private val writes = Mutex()

    internal suspend fun forget(id:Long) {
        modes.edit().apply { modes.all.keys.filter { it.startsWith("$id-") }.forEach { remove(it) } }.apply()
        ready.first { it }
        permissions.value.keys.filter { it.startsWith("$id-") }.forEach { save(it,emptyList()) }
    }

    internal suspend fun save(key:String,list:List<ChosenApp>) = writes.withLock {
        check(ready.value)
        val items=list.filter { it.launch || it.supervise }.distinctBy { it.pkg }
        val map=if(items.isEmpty()) permissions.value-key else permissions.value+(key to items)
        withContext(Dispatchers.IO+NonCancellable) {
            val bytes=Json.encodeToString(map).toByteArray()
            val out=file.startWrite()
            try { out.write(bytes);file.finishWrite(out) }
            catch(e:Exception) { file.failWrite(out);throw e }
            permissions.value=map
            withContext(Dispatchers.Main) {
                if(proposal.value?.owner==key) dismiss()
                active.value?.takeIf { it.owner==key && items.none { a-> a.pkg==it.app.pkg && a.supervise } }?.let { stop(it.id) }
            }
        }
    }
    internal fun guardProblem():String? = when {
        active.value!=null -> "请先结束已有监督"
        !canNotify() || !PhoneStatusReader.usageAllowed(context) -> "请允许通知和使用情况访问"
        !Settings.canDrawOverlays(context) -> "请允许悬浮窗"
        else -> null
    }

    internal suspend fun guardFocus(ta:CompanionEntity,app:ChosenApp,row:FocusSession,wakeOnEnd:Boolean) =
        withContext(Dispatchers.Main.immediate) {
            val key=ta.permissionKey()
            guardProblem()?.let { return@withContext it }
            if (!app.supervise || app !in permissions.value[key].orEmpty()) return@withContext "应用授权已变化"
            val a=Agreement(key,ta.name.ifBlank { "TA" },app,Support.Guard,0,focusId=row.id,wakeOnEnd=wakeOnEnd)
                .followFocus(row,SystemClock.elapsedRealtime()) ?: return@withContext "专注已结束"
            channels()
            launchCoach(a)
        }

    private fun launchCoach(a:Agreement):String? {
        active.value=a
        return try {
            checkNotNull(context.startForegroundService(Intent(context,CoachService::class.java)))
            null
        } catch(_:Exception) { active.value=null;"系统未允许启动监督，请保持 Cleos 在前台再试" }
    }

    internal fun summary(a:Agreement) = (if(a.focusId!=null) "专注 · " else "")+a.app.name+" · "+a.mode.title+" · 还剩 "+a.left(SystemClock.elapsedRealtime())+
        " 分钟 · 已提醒 "+a.visits+" 次"+if(a.pausedMs!=null) " · 已暂停" else if(a.breaksUntil>SystemClock.elapsedRealtime()) " · 休息中" else ""
    internal fun dismiss() {
        proposal.value=null
        nm.cancel(PROPOSAL)
    }
    internal fun stop(id:String) {
        if(active.value?.id!=id) return
        active.value=null
        context.stopService(Intent(context,CoachService::class.java))
    }
    internal fun channels() {
        nm.createNotificationChannel(NotificationChannel(STATUS,"自律计时",NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(ALERTS,"自律提醒",NotificationManager.IMPORTANCE_HIGH))
    }
    internal fun canNotify():Boolean = nm.areNotificationsEnabled() && listOf(STATUS,ALERTS).all {
        nm.getNotificationChannel(it)?.importance!=NotificationManager.IMPORTANCE_NONE
    }
    internal fun homeIntent(conversation:Long?=null)=Intent(context,MainActivity::class.java).apply {
        flags=Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        if(conversation!=null) putExtra(com.cleo.cleos.Notifier.EXTRA_CONVERSATION,conversation)
    }
    internal fun contentIntent(code:Int,conversation:Long?)=PendingIntent.getActivity(context,code,homeIntent(conversation),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    internal suspend fun propose(ta:CompanionEntity,app:ChosenApp,action:String,minutes:Int,mode:Support,
                                 text:String,conversation:Long?,previous:String?)=withContext(Dispatchers.Main.immediate) {
        val key=ta.permissionKey()
        if(proposal.value!=null || app !in permissions.value[key].orEmpty()) return@withContext false
        if(active.value!=null && action==AgreementTools.START) return@withContext false
        if(action==AgreementTools.START && (!app.supervise || minutes !in 1..180)) return@withContext false
        if(action==AgreementTools.OPEN && !app.launch) return@withContext false
        val p=AppProposal(key,ta.name.ifBlank { "TA" },action,app,minutes,if(action==AgreementTools.START) preferred(key) else mode,text,conversation,SystemClock.elapsedRealtime()+120000,previous)
        if(!visible()) {
            channels()
            if(!canNotify()) return@withContext false
            nm.notify(PROPOSAL,Notification.Builder(context,ALERTS).setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("陪我自律").setContentText("有一项请求等你确认").setTimeoutAfter(120000)
                .setContentIntent(contentIntent(PROPOSAL,conversation)).setAutoCancel(true).build())
        }
        proposal.value=p
        scope.launch(Dispatchers.Main) {
            delay(120000)
            if(proposal.value===p) dismiss()
        }
        true
    }
    internal fun accept(activity:Activity,p:AppProposal,mode:Support,wakeOnEnd:Boolean):String? {
        val now=SystemClock.elapsedRealtime()
        val current=active.value
        if(proposal.value!==p || now>=p.expires || p.app !in permissions.value[p.owner].orEmpty()) return "请求已失效"
        if(p.action==AgreementTools.OPEN) {
            if(!p.app.launch || current?.app?.pkg==p.app.pkg && current.watching(now)) return "这个应用正在监督中或未授权"
            val intent=context.packageManager.getLaunchIntentForPackage(p.app.pkg) ?: return "找不到应用"
            return try { activity.startActivity(intent);dismiss();null } catch(_:Exception) { "系统没有打开这个应用" }
        }
        if(p.action!=AgreementTools.START) {
            if(current==null || current.id!=p.previous || current.owner!=p.owner || (current.pausedMs==null && now>=current.finish)) return "约定已经变化"
            if(p.action==AgreementTools.END) stop(current.id)
            else if(p.action==AgreementTools.ADJUST && current.focusId==null && p.minutes in 1..180) active.value=current.copy(finish=now+p.minutes*60000L,breaksUntil=0)
            else return "未知操作"
            dismiss()
            return null
        }
        if(current!=null || !p.app.supervise || p.minutes !in 1..180) return "请先结束已有约定，或重新选择应用"
        channels()
        if(!canNotify() || !PhoneStatusReader.usageAllowed(context)) return "请先允许通知和使用情况访问"
        if(mode!=Support.Gentle && !Settings.canDrawOverlays(context)) return "需要允许悬浮窗，也可以选温柔提醒"
        return launchCoach(Agreement(p.owner,p.name,p.app,mode,now+p.minutes*60000L,p.text,p.conversation,wakeOnEnd=wakeOnEnd))
            .also { if(it==null) dismiss() }
    }
    internal companion object {
        const val STATUS="coach-status"
        const val ALERTS="coach-alerts"
        const val PROPOSAL=50128
        const val ONGOING=50129
        const val WARNING=50130
    }
}
