package com.cleo.cleos.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.Notifier
import com.cleo.cleos.ai.LaterRules
import com.cleo.cleos.ai.RoutineRules
import com.cleo.cleos.data.db.WakeEntity
import com.cleo.cleos.glass.LocalGlassPalette
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Under the "reach out" switch: whether notifications can get through at all, what the TA has
 * waiting (how many and when, never what: that is for later), what the day's greetings go by
 * (when the person's days usually start and end), and what came of the last wake.
 * That last line is the one to read when "it never says anything on its own" comes up: it tells
 * whether the phone woke it, whether it decided not to, or whether the request failed.
 */
@Composable
internal fun ReachOutStatus(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val wake by vm.lastWake.collectAsStateWithLifecycle()
    val waiting by vm.waiting.collectAsStateWithLifecycle()
    val nextFreeTopic by vm.nextFreeTopic.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(vm.messageNotificationsAllowed()) }
    // Back from the system settings, or from the permission dialog.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = vm.messageNotificationsAllowed() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = vm.messageNotificationsAllowed() }
    val now = ZonedDateTime.now()
    fun at(ms: Long) = LaterRules.at(ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()), now)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!allowed) {
            Text("「TA 的消息」通知已关闭。主动消息仍可在聊天里查看。", color = palette.error, fontSize = 12.sp, lineHeight = 17.sp)
            Chip("去开通知", selected = false) {
                // Asked in the app once; after that only the system settings can change it.
                if (!vm.notificationsAllowed() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !vm.settings.value.notificationsAsked) {
                    vm.markNotificationsAsked()
                    ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    val intent = if (vm.notificationsAllowed()) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, Notifier.CHANNEL_MESSAGES)
                    else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    context.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
        waiting.firstOrNull()?.let { first ->
            Text(
                "现在记着 ${waiting.size} 件事，最早的一件大约${at(first.dueAt)} 到时候。",
                color = palette.contentSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
        nextFreeTopic?.takeIf { vm.freeTopicEnabled }?.let {
            Text(
                if (it > now.toInstant().toEpochMilli()) "下次考虑找你聊天，大约在${at(it)}。"
                else "这次主动聊天已到计划时间，正在等待后台执行。",
                color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp,
            )
        }
        vm.habits?.let { h ->
            Text(RoutineRules.describe(h), color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
        wake?.let { w ->
            Text("上次：${at(w.at)}，${describe(w)}", color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Text(
            "省电或锁屏可能推迟后台任务。早晚问候还会等到手机亮屏并解锁。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }
}

private fun describe(w: WakeEntity): String {
    val why = w.detail.trim()
    return when (w.outcome) {
        WakeEntity.SENT -> "说了：$why"
        WakeEntity.SKIPPED -> "想了想没说" + (if (why.isNotEmpty()) "（$why）" else "")
        WakeEntity.EXPIRED -> "没说：$why"
        WakeEntity.HELD -> "先没说：$why"
        else -> "没成：$why"
    }
}
