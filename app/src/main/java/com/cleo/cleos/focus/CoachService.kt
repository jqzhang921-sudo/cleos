package com.cleo.cleos.focus

import android.app.*
import android.app.usage.*
import android.content.*
import android.graphics.drawable.GradientDrawable
import android.graphics.PixelFormat
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.*
import android.widget.*
import com.cleo.cleos.CleosApp
import com.cleo.cleos.R
import com.cleo.cleos.ai.PhoneStatusReader
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

class CoachStop : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as CleosApp).container.coach.stop(intent.getStringExtra("id") ?: return)
    }
}

class CoachService : Service() {
    private val container get() = (application as CleosApp).container
    private val coach get() = container.coach
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wm by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    private val notifications by lazy { getSystemService(NOTIFICATION_SERVICE) as NotificationManager }
    private var panel: View? = null
    private var avatar: android.graphics.Bitmap?=null
    private var initials="TA"
    private var displayName=""
    private var opening:String?=null

    private suspend fun complete(a:Agreement) {
        val row=a.focusId?.let { container.db.focus().get(it) }
        if(coach.active.value?.id!=a.id) return
        if(CoachBoundary.expired(a,SystemClock.elapsedRealtime(),row)) {
            if(row?.companionId!=null) container.focusCompanion.request(row.id,end=true)
            else if(a.wakeOnEnd) CoachWake.enqueue(this,a)
            if(row==null && coach.canNotify()) notifications.notify(AppCoach.WARNING+1,
                Notification.Builder(this,AppCoach.ALERTS).setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle(a.name+" · 监督时间到")
                    .setContentText(a.mode.title+" · 已提醒 "+a.visits+" 次。休息一下吧。")
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                    .setContentIntent(coach.contentIntent(AppCoach.WARNING+1,a.conversation)).build())
        }
        coach.stop(a.id)
    }
    private var job: Job? = null
    private var session: String? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val a = coach.active.value ?: run { stopSelf(); return START_NOT_STICKY }
        job?.cancel()
        session = a.id
        job = scope.launch {
            try {
                startForeground(AppCoach.ONGOING, status(a))
                avatar=null
                opening=null
                displayName=a.name
                initials=a.name.take(1)
                coroutineScope {
                    launch {
                        container.companions.all.collect { people ->
                            val ta=people.firstOrNull { it.permissionKey()==a.owner }
                            if(ta==null) { coach.stop(a.id); return@collect }
                            displayName=ta.name.ifBlank { "TA" }
                            initials=ta.avatarEmoji?.takeIf { it.isNotBlank() } ?: displayName.take(1)
                            avatar=ta.avatar?.let { file -> withContext(Dispatchers.IO) {
                                runCatching { container.images.centreSquare(file,160) }.getOrNull()
                            } }
                        }
                    }
                    if (a.focusId != null) launch {
                        container.focus.active.collect { row ->
                            val current=coach.active.value?.takeIf { it.id==a.id } ?: return@collect
                            val next=current.followFocus(row,SystemClock.elapsedRealtime())
                            opening=row?.takeIf { it.id==a.focusId }?.startReply
                            if (next==null) complete(current)
                            else {
                                coach.active.value=next
                                if (next.pausedMs!=null) hide()
                            }
                        }
                    }
                    monitor(a.id)
                    coroutineContext.cancelChildren()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(this@CoachService,"系统未允许继续监督，约定已结束",Toast.LENGTH_SHORT).show()
            } finally {
                if (session == a.id) {
                    clear()
                    stopSelfResult(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun status(a: Agreement): Notification {
        val stop = PendingIntent.getBroadcast(this, a.id.hashCode(), Intent(this, CoachStop::class.java)
            .putExtra("id", a.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, AppCoach.STATUS).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(a.name + " · 陪我自律").setContentText(coach.summary(a))
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(coach.contentIntent(AppCoach.ONGOING,a.conversation))
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "结束监督", stop).build()).build()
    }

    private suspend fun monitor(id: String) {
        val reader = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val lock = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        val window = CoachWindow(System.currentTimeMillis())
        val homes = withContext(Dispatchers.IO) {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),0)
                .mapTo(mutableSetOf("com.android.launcher", "com.android.launcher3")) { it.activityInfo.packageName }
        }
        val tracker = CoachForeground(coach.active.value?.app?.pkg ?: return, homes)
        var reminded = false
        var last = ""
        var nextAlert = 0L
        var lastMode: Support? = null
        while (currentCoroutineContext().isActive) {
            val a = coach.active.value?.takeIf { it.id == id } ?: break
            val now = SystemClock.elapsedRealtime()
            if(a.pausedMs==null && now>=a.finish) {
                hide()
                if(a.focusId!=null) {
                    container.focus.reconcile()
                    // The Room observer handles completion or a simultaneous pause.
                    delay(250)
                    continue
                }
                complete(a)
                break
            }
            if(!coach.canNotify() || !PhoneStatusReader.usageAllowed(this)) break
            if (a.mode != lastMode) {
                hide()
                reminded = false
                nextAlert = 0L
                lastMode = a.mode
            }
            val summary = coach.summary(a)
            if (summary != last) {
                notifications.notify(AppCoach.ONGOING,status(a))
                last = summary
            }
            if (a.pausedMs!=null) {
                hide()
                reminded=false
                delay(500)
                continue
            }
            val end = System.currentTimeMillis()+1
            val begin = window.begin(end, power.isInteractive && !lock.isKeyguardLocked)
            if (window.stale) tracker.reset()
            if (begin == null) {
                tracker.reset()
            } else if (end > begin) {
                withContext(Dispatchers.IO) {
                    val events = reader.queryEvents(begin,end) ?: error("usage unavailable")
                    val event = UsageEvents.Event()
                    while (events.hasNextEvent()) {
                        events.getNextEvent(event)
                        when (event.eventType) {
                            UsageEvents.Event.ACTIVITY_RESUMED -> tracker.resume(event.packageName,event.className)
                            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> tracker.leave(event.packageName,event.className)
                            UsageEvents.Event.SCREEN_NON_INTERACTIVE -> tracker.reset()
                        }
                    }
                }
            }
            val foreground = tracker.visible && power.isInteractive && !lock.isKeyguardLocked
            if (coach.active.value !== a || SystemClock.elapsedRealtime() >= a.finish) continue
            val overlay = a.mode != Support.Gentle && Settings.canDrawOverlays(this)
            if (!overlay || !foreground || !a.watching(now)) hide()
            if ((!foreground && !tracker.inGesture) || !a.watching(now)) reminded = false
            val restore = a.mode==Support.Guard && overlay && panel?.isAttachedToWindow!=true && now>=nextAlert
            if (foreground && a.watching(now) && (restore || (!reminded && (overlay || now >= nextAlert)))) {
                val message = CoachBoundary.words(a,opening)
                if (overlay && show(a,message)) nextAlert=0L else {
                    notifications.notify(AppCoach.WARNING, Notification.Builder(this,AppCoach.ALERTS)
                        .setSmallIcon(R.drawable.ic_notify).setContentTitle(a.name+" · 陪我自律")
                        .setContentText(message).setAutoCancel(true).setTimeoutAfter(30000)
                        .setVisibility(Notification.VISIBILITY_PRIVATE)
                        .setContentIntent(coach.contentIntent(AppCoach.WARNING,a.conversation)).build())
                    nextAlert = now+30000
                }
                if (!reminded) coach.active.value = a.copy(visits=a.visits+1)
                reminded = true
            }
            delay(minOf(if (overlay) 850L else 1800L, (a.finish-SystemClock.elapsedRealtime()).coerceAtLeast(1)))
        }
    }

    private fun hide() {
        panel?.let { runCatching { wm.removeViewImmediate(it) } }
        panel = null
    }

    private fun show(a: Agreement, message: String): Boolean = runCatching {
        hide()
        val density = resources.displayMetrics.density
        fun dp(value:Int) = (value*density).toInt()
        val guard = a.mode == Support.Guard
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16),dp(12),dp(16),dp(10))
            background = GradientDrawable().apply { setColor(0xfffbfaf5.toInt());cornerRadius=dp(22).toFloat() }
            elevation = dp(6).toFloat()
        }
        fun label(title:String, size:Float, action:(()->Unit)?=null) {
            box.addView(TextView(this).apply {
                text=title
                textSize=size
                gravity=Gravity.CENTER
                setTextColor(if(action==null) 0xff30342e.toInt() else 0xff496341.toInt())
                setPadding(0,dp(6),0,dp(6))
                maxLines=if(action==null) 5 else 1
                if(action!=null) {
                    minHeight=dp(44)
                    setOnClickListener { if(!guard) hide(); if(coach.active.value?.id==a.id) action() }
                }
            },LinearLayout.LayoutParams(-1,-2))
        }
        val portrait=avatar
        val badge=if(portrait!=null) ImageView(this).apply {
            setImageBitmap(portrait)
            scaleType=ImageView.ScaleType.CENTER_CROP
            outlineProvider=object:ViewOutlineProvider() {
                override fun getOutline(view:View,outline:android.graphics.Outline) {
                    outline.setOval(0,0,view.width,view.height)
                }
            }
            clipToOutline=true
        } else TextView(this).apply {
            text=initials
            gravity=Gravity.CENTER
            textSize=21f
            setTextColor(0xff46523b.toInt())
            background=GradientDrawable().apply { shape=GradientDrawable.OVAL;setColor(0xffe6ebde.toInt()) }
        }
        box.addView(badge,LinearLayout.LayoutParams(dp(50),dp(50)).apply { gravity=Gravity.CENTER_HORIZONTAL })
        label(displayName.take(12)+" · "+a.mode.title,14f)
        label("“"+message+"”",16f)
        if(guard) {
            label("切换应用即可收起 · 可从通知栏结束监督",12f)
            label(if(a.focusId!=null) "回到专注" else "回 Cleos 商量",15f) {
                val target=coach.homeIntent(a.conversation)
                if(a.focusId!=null) target.putExtra(FocusAlerts.EXTRA_OPEN,true)
                runCatching { startActivity(target) }
            }
        } else {
            label("知道了",15f) {}
            label("结束监督",14f) { coach.stop(a.id) }
        }
        val params=WindowManager.LayoutParams(minOf(dp(316),resources.displayMetrics.widthPixels-dp(24)),-2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT)
        params.gravity=Gravity.CENTER
        wm.addView(box,params)
        panel=box
        true
    }.getOrDefault(false)

    private fun clear() {
        hide()
        notifications.cancel(AppCoach.WARNING)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if(coach.active.value?.id==session) coach.active.value=null
    }

    override fun onDestroy() {
        scope.cancel()
        clear()
        super.onDestroy()
    }
}
