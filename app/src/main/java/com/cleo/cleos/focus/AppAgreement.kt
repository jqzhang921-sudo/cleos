package com.cleo.cleos.focus

import com.cleo.cleos.ai.*
import com.cleo.cleos.data.db.CompanionEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class ChosenApp(val pkg:String,val name:String,val launch:Boolean=false,val supervise:Boolean=false)

enum class Support(val title:String) { Gentle("温柔提醒"), Nudge("认真监督"), Guard("严格陪伴") }

data class Agreement(
    val owner:String,val name:String,val app:ChosenApp,val mode:Support,val finish:Long,
    val reminder:String="",val conversation:Long?=null,val breaksUntil:Long=0,val visits:Int=0,
    val id:String=java.util.UUID.randomUUID().toString(),
    val focusId:String?=null, val pausedMs:Long?=null, val wakeOnEnd:Boolean=true
) {
    fun left(now:Long)=(((pausedMs ?: (finish-now))+59999)/60000).coerceAtLeast(0)
    fun watching(now:Long)=pausedMs==null && now<finish && now>=breaksUntil

    fun followFocus(row:FocusSession?,now:Long):Agreement? {
        if (focusId==null) return this
        if (row==null || row.id!=focusId || !row.active || row.phase!="focus") return null
        val left=FocusTimer.remaining(row,now)
        if(left==0L) return null
        return copy(finish=now+left, pausedMs=left.takeIf { row.status=="paused" })
    }
}

internal fun CompanionEntity.permissionKey() = id.toString()+"-"+createdAt

internal data class AppProposal(val owner:String,val name:String,val action:String,val app:ChosenApp,
    val minutes:Int,val mode:Support,val text:String,val conversation:Long?,val expires:Long,val previous:String?)

internal object AgreementTools {
    const val OPEN="open_app"
    const val START="start_supervision"
    const val CHECK="check_supervision"
    const val ADJUST="adjust_supervision"
    const val END="end_supervision"
    private fun spec(id:String,title:String,desc:String,vararg fields:Pair<String,String>) =
        ToolSpec(id, emptySet(),title,desc,buildJsonObject {
            put("type","object")
            putJsonObject("properties") {
                fields.forEach { (key,hint)-> putJsonObject(key) {
                    put("type",if(key=="minutes") "integer" else "string")
                    put("description",hint)
                } }
            }
            putJsonArray("required"){fields.filter { it.first!="reminder" }.forEach { add(it.first) }}
            put("additionalProperties",false)
        })
    private val supervisionCue = Regex(
        """[@＠](?:陪我自律|开始监督|监督进度|调整监督|结束监督|(?:start|check|adjust|end)_supervision)|陪我自律|监督我|监督模式|严格陪伴|认真监督|(?:监督|限制|锁住|别让我|不让我|防止我).{0,14}(?:应用|软件|刷|打开|玩|使用)""",
        RegexOption.IGNORE_CASE
    )
    private val explicitClock = Regex("""[@＠](?:开计时器|定闹钟|set_timer|set_alarm)|(?:另|再|同时|顺便).{0,6}(?:定|设|开).{0,6}(?:闹钟|倒计时|计时器)""",RegexOption.IGNORE_CASE)
    fun avoidClock(text:String, mentions:List<ToolSpec>):Boolean {
        val supervision = mentions.any { it.name in setOf(START,CHECK,END,ADJUST) } ||
            supervisionCue.containsMatchIn(text)
        return supervision && !explicitClock.containsMatchIn(text)
    }
    fun isClock(name:String) = name==ToolSpecs.setTimer.name || name==ToolSpecs.setAlarm.name

    private val app="app" to "用户说出的应用名称，不能传链接或包名"
    private val duration="minutes" to "从现在起的分钟数，1 到 180"
    private val open=spec(OPEN,"提议打开应用","仅应用户明确请求提议打开已授权的应用，仍需本人点确认。",app)
    private val start=spec(START,"提议陪我自律","用户希望限时不使用某应用时提议监督。包含计时，无需闹钟或倒计时。须本人确认，强度由用户选。",app,duration,
        "reminder" to "可选，约定期间打开应用时给对方的一句友善短提醒，最多60字，不含隐私")
    private val check=spec(CHECK,"查看监督进度","查询你们这次监督的剩余时间和提醒次数，不推测使用内容。")
    private val adjust=spec(ADJUST,"提议调整监督","应用户要求提议重设剩余时长，需用户确认。",duration)
    private val end=spec(END,"提议结束监督","应用户要求提议结束监督，需用户确认。")
    fun offered(choices:List<ChosenApp>,running:Boolean)=buildList {
        if(choices.any { it.launch }) add(open)
        if(running) { add(check);add(adjust);add(end) }
        else if(choices.any { it.supervise }) add(start)
    }
    fun match(apps:List<ChosenApp>,name:String,action:String) = apps.singleOrNull {
        it.name.equals(name.trim(),true) && when(action) { OPEN->it.launch;START->it.supervise;else->false }
    }
    fun minutes(value:String?)=value?.toIntOrNull()?.takeIf { it in 1..180 }
}

/** One proposal per ordinary chat reply, even if the provider retries a tool batch. */
internal class AgreementTurn(private val manager:AppCoach,private val ta:CompanionEntity,private val conversation:Long) {
    private val key=ta.permissionKey()
    val specs=AgreementTools.offered(manager.permissions.value[key].orEmpty(),manager.active.value?.owner==key)
    private var proposed=false
    suspend fun run(call:ToolCall):ToolOutcome {
        fun result(text:String)=ToolOutcome(text,"")
        val args=runCatching { Json.parseToJsonElement(call.arguments).jsonObject }.getOrNull()
            ?:return result("参数无效，未执行。")
        fun field(name:String)=(args[name] as? JsonPrimitive)?.contentOrNull
        val current=manager.active.value?.takeIf { it.owner==key }
        val options=manager.permissions.value[key].orEmpty()
        if(AgreementTools.offered(options,current!=null).none { it.name==call.name }) return result("权限或任务已变化，未执行。")
        if(call.name==AgreementTools.ADJUST && current?.focusId!=null)
            return result("本次监督跟随专注计时，请在专注页操作。")
        if(call.name==AgreementTools.CHECK && current!=null) return result(manager.summary(current))
        if(proposed) return result("本轮已有请求，请等用户操作。")
        val target=when(call.name) {
            AgreementTools.START, AgreementTools.OPEN -> AgreementTools.match(options,field("app").orEmpty(),call.name)
            else -> current?.app
        } ?:return result("没有唯一匹配的授权应用，请用户在「陪我自律」选择应用或确认全名。")
        val minutes=if(call.name==AgreementTools.START || call.name==AgreementTools.ADJUST)
            AgreementTools.minutes(field("minutes")) ?: return result("请使用1到180分钟。") else 0
        proposed=true
        val accepted=manager.propose(ta,target,call.name,minutes,current?.mode ?: Support.Gentle,
            field("reminder").orEmpty().filterNot { it.isISOControl() }.take(60),conversation,current?.id)
        return if(accepted) ToolOutcome("已提交给用户确认，尚未执行。不要宣称已打开或已更改监督。","等待你确认")
            else result("未提交，有其他请求、权限已变化或当前无法提醒。")
    }
}
