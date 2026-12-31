package com.cleo.cleos.ui.settings

import android.Manifest.permission
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.cleo.cleos.ai.PhoneMusic
import com.cleo.cleos.ai.PhoneStatusReader
import com.cleo.cleos.ui.common.DetailSheet
import com.cleo.cleos.ui.common.appContainer

@Composable
internal fun ToolPermissionGuide(coachFirst:Boolean=false) {
    var open by remember { mutableStateOf(false) }
    TextButton({open=true}) { Text(if(coachFirst) "监督权限指南  ›" else "工具权限指南  ›") }
    if(!open) return
    val context=LocalContext.current
    val coach=appContainer().coach
    val uri=Uri.parse("package:"+context.packageName)
    val details=Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,uri)
    var revision by remember { mutableIntStateOf(0) }
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    fun go(vararg routes:Intent) {
        for(route in routes) if(runCatching { context.startActivity(route) }.isSuccess) return
        Toast.makeText(context,"请打开手机设置，按指南里的关键词搜索",Toast.LENGTH_LONG).show()
    }
    fun has(name:String)=context.checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED
    DetailSheet(if(coachFirst) "监督权限指南" else "工具权限指南",onDismiss={open=false}) {
        Text("只开你要用的权限。系统授权由 Cleos 共用，TA 能用哪些工具还取决于应用内的开关。返回这里会自动刷新。",style=MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(12.dp))
        Text("陪我自律",style=MaterialTheme.typography.titleMedium)
        Text("先在「选择应用与权限」给当前 TA 勾选应用。只用 @打开应用，勾选「打开」即可，无需下方三项。监督请勾选「监督」。",style=MaterialTheme.typography.bodyMedium)
        key(revision) {
            PermissionItem("使用情况访问",PhoneStatusReader.usageAllowed(context),
                "三种监督都需要，用来判断指定应用是否在前台。查使用时长也需要。搜索「使用情况访问」或「查看使用情况」，选择 Cleos 并允许。") {
                go(PhoneStatusReader.accessIntent(context),Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),details)
            }
            PermissionItem("发送通知",coach.canNotify(),
                "三种监督都需要。打开 Cleos 的「允许通知」，若有通知类别，也请开启「自律计时」和「自律提醒」。") {
                go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName),details)
            }
            PermissionItem("悬浮窗",Settings.canDrawOverlays(context),
                "认真监督和严格陪伴用它显示提醒卡片。温柔提醒可跳过。搜索「悬浮窗」或「显示在其他应用的上层」，选择 Cleos 并允许。") {
                go(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,uri),Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),details)
            }
            Text("如果锁屏后提醒中断，可在 Cleos 应用信息里查看「耗电管理」或「电池」中的后台运行限制。",style=MaterialTheme.typography.bodySmall)
            TextButton({go(details)}) { Text("打开应用信息") }
            HorizontalDivider()
            Spacer(Modifier.height(12.dp))
            Text("其他常用工具",style=MaterialTheme.typography.titleMedium)
            Text("私聊输入 @ 或点「＋ → 工具」。记待办、写日记等只需开启对应工具。下列权限可单独申请，若系统不再询问，请进入「应用信息 → 权限」手动打开。",style=MaterialTheme.typography.bodyMedium)
            PermissionItem("位置",has(permission.ACCESS_COARSE_LOCATION)||has(permission.ACCESS_FINE_LOCATION),
                "查当前位置时使用。只需要大致位置时，可选模糊定位。", "申请") {
                ask.launch(arrayOf(permission.ACCESS_COARSE_LOCATION,permission.ACCESS_FINE_LOCATION))
            }
            PermissionItem("日历",has(permission.READ_CALENDAR)&&has(permission.WRITE_CALENDAR),
                "查看手机日程和添加安排，需要允许读取和写入日历。","申请") {
                ask.launch(arrayOf(permission.READ_CALENDAR,permission.WRITE_CALENDAR))
            }
            PermissionItem("麦克风",has(permission.RECORD_AUDIO),"录语音和语音通话时使用。","申请") {
                ask.launch(arrayOf(permission.RECORD_AUDIO))
            }
            PermissionItem("通知使用权",PhoneMusic.allowed(context),
                "仅「一起听歌」需要这项特殊访问。它允许读取通知内容，与发送提醒的权限不同。需要时搜索「通知使用权」，选择 Cleos。") {
                go(PhoneMusic.accessIntent(context),Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),details)
            }
            TextButton({go(details)}) { Text("应用信息 · 管理权限") }
        }
    }
}

@Composable
private fun PermissionItem(title:String,allowed:Boolean,why:String,action:String="去设置",onClick:()->Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical=6.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
            Text(if(allowed) "已开启" else "未开启",style=MaterialTheme.typography.labelMedium,
                color=if(allowed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if(!allowed || action=="去设置") TextButton(onClick) { Text(if(allowed) "管理" else action) }
        }
        Text(why,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
