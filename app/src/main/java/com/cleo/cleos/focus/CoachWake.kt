package com.cleo.cleos.focus

import android.content.Context
import androidx.work.*
import com.cleo.cleos.CleosApp
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.ai.FreeTopicRules
import com.cleo.cleos.ai.LaterRules
import com.cleo.cleos.data.db.WakeEntity
import kotlinx.coroutines.flow.first
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

internal object CoachBoundary {
    fun expired(a:Agreement,now:Long,row:FocusSession?):Boolean =
        if(a.focusId==null) a.pausedMs==null && now>=a.finish
        else row!=null && row.id==a.focusId && row.phase=="focus" && row.status=="completed"

    fun words(a:Agreement,opening:String?) = a.reminder.trim().ifBlank {
        opening?.trim()?.take(60).orEmpty()
    }.ifBlank { "先把「"+a.app.name+"」放一放吧，我陪你把这段时间留给自己。" }
}

class CoachWake(context:Context, params:WorkerParameters): CoroutineWorker(context,params) {
    companion object {
        internal fun enqueue(context:Context,a:Agreement) {
            val work=OneTimeWorkRequestBuilder<CoachWake>().setInputData(workDataOf(
                "owner" to a.owner, "conversation" to (a.conversation ?: 0L),
                "app" to a.app.pkg, "visits" to a.visits, "at" to System.currentTimeMillis()
            )).setBackoffCriteria(BackoffPolicy.LINEAR,20,TimeUnit.SECONDS).build()
            WorkManager.getInstance(context).enqueueUniqueWork("coach-end-"+a.id,ExistingWorkPolicy.KEEP,work)
        }
    }

    override suspend fun doWork():Result {
        val c=(applicationContext as CleosApp).container
        val db=c.db
        val owner=inputData.getString("owner") ?: return Result.success()
        val id=owner.substringBefore('-').toLongOrNull() ?: return Result.success()
        val at=inputData.getLong("at",0)
        val ta=db.companions().get(id) ?: return Result.success()
        val original=inputData.getLong("conversation",0)
        val chat=if(original>0) db.conversations().get(original) else db.conversations().latestEverydayFor(id)
        if(chat==null || chat.roleplay || chat.companionId!=id) return Result.success()
        c.coach.ready.first { it }
        suspend fun eligible():Boolean {
            val current=db.companions().get(id) ?: return false
            if(current.permissionKey()!=owner || !current.proactive ||
                System.currentTimeMillis()-at !in 0L..300000L ||
                c.coach.permissions.value[owner].orEmpty().none { it.supervise && it.pkg==inputData.getString("app") } ||
                db.conversations().get(chat.id)?.companionId!=id ||
                FreeTopicRules.quiet(ZonedDateTime.now(),current.freeTopicQuietOn,current.freeTopicQuietStart,current.freeTopicQuietEnd)) return false
            val last=db.messages().lastUserFor(id) ?: 0L
            return last<=at && !LaterRules.unansweredLimitReached(db.wakes().sentSince(id,last),current.proactiveWithoutReply)
        }
        if(!eligible()) return Result.success()
        if(c.chat.busy(chat.id) || c.chat.isTyping(chat.id))
            return if(runAttemptCount<3) Result.retry() else Result.success()
        val visits=inputData.getInt("visits",0)
        val result=c.chat.wake(chat.id,
            "你和对方约好的应用监督时间刚刚自然结束，共触发了 "+visits+" 次提醒。用你自己的口吻简短关心一下，问问现在感觉如何。提醒次数不能证明对方是否完成任务，不要声称知道屏幕内容，不再设置计时或发起新监督。",
            source="coach_end",allowed={ eligible() && !c.chat.isTyping(chat.id) })
        if(result is ChatRepository.WakeResult.Sent && db.companions().get(id)?.permissionKey()==owner) {
            db.wakes().insert(WakeEntity(companionId=id,at=System.currentTimeMillis(),outcome=WakeEntity.SENT,detail="陪我自律 · 监督到期"))
            db.wakes().prune(id,50)
            if(!c.visible || c.chatOnScreen!=chat.id) c.notifier.messages(ta,chat.id,result.messages)
        }
        return Result.success()
    }
}
