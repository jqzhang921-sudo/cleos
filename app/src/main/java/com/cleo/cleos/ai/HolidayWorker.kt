package com.cleo.cleos.ai

import android.content.Context
import androidx.work.*
import com.cleo.cleos.CleosApp
import java.util.concurrent.TimeUnit

class HolidayWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as CleosApp).container.letters.holidayTick()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context)
            val key = "holiday-letters"
            if (!enabled) manager.cancelUniqueWork(key)
            else manager.enqueueUniquePeriodicWork(key, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HolidayWorker>(4, TimeUnit.HOURS)
                    .build())
        }
    }
}
