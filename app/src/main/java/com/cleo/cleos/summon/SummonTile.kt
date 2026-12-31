package com.cleo.cleos.summon

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.Toast
import com.cleo.cleos.R

class SummonTile : TileService() {
    override fun onClick() {
        super.onClick()
        val at = System.currentTimeMillis()
        val open = Runnable {
            val intent = summonIntent(this, true).putExtra("tap", at)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 41, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            } else {
                // The PendingIntent overload only exists from API 34.
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun(open) else open.run()
    }
}

internal fun summonIntent(context: Context, quick: Boolean) =
    Intent(context, SummonActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra("quick", quick)

internal fun addSummonTile(context: Context) {
    fun hint() = Toast.makeText(context, "下拉控制中心 → 编辑快捷按钮 → 添加「叫 TA」", Toast.LENGTH_LONG).show()
    if (Build.VERSION.SDK_INT < 33) return hint()
    runCatching {
        context.getSystemService(StatusBarManager::class.java)!!.requestAddTileService(
            ComponentName(context, SummonTile::class.java), "叫 TA",
            Icon.createWithResource(context, R.drawable.ic_summon), context.mainExecutor
        ) { result ->
            when (result) {
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
                StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                    Toast.makeText(context, "「叫 TA」已在控制中心", Toast.LENGTH_SHORT).show()
                else -> hint()
            }
        }
    }.onFailure { hint() }
}
