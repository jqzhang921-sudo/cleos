package com.cleo.cleos.ai

import com.cleo.cleos.focus.AgreementTools
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.db.CompanionEntity

internal object ToolMentions {
    private val aliases = mapOf(
        AgreementTools.OPEN to "打开应用", AgreementTools.START to "陪我自律",
        AgreementTools.ADJUST to "调整监督", AgreementTools.END to "结束监督",
        AgreementTools.CHECK to "监督进度", "get_weather" to "天气",
        "write_diary" to "日记", "write_instant_letter" to "写信",
        "add_todo" to "待办", "set_alarm" to "闹钟", "music_control" to "音乐"
    )

    fun label(spec:ToolSpec) = spec.action.removePrefix("提议")
    private fun names(spec:ToolSpec) = listOfNotNull(label(spec),spec.name,aliases[spec.name],spec.action,
        if(spec.name==AgreementTools.START) "开始监督" else null)

    fun groups(s:AppSettings,ta:CompanionEntity):Set<ToolGroup> {
        val on = (if (Speech.ready(s)) s.tools else s.tools - ToolGroup.Speak) -
            setOf(ToolGroup.Stickers, ToolGroup.FreeVisit, ToolGroup.GenerateImage, ToolGroup.WalletGifts)
        return (if (ta.proactive) on + ToolGroup.Later else on).let {
            if (ta.freeTopicEnabled) it + ToolGroup.FreeVisit else it
        }
    }

    fun catalog(groups:Set<ToolGroup>,incoming:Boolean,letters:Boolean,coach:List<ToolSpec>) =
        coach + ToolSpecs.offered(groups,incoming,letters).filterNot {
            it.name in setOf("send_message","plan_next_visit","note_for_later")
        } + listOf(ToolSpecs.listSavingsCards,ToolSpecs.readSavingsEntries)

    private val token=Regex("""(?:^|[\s，。！？、；：,!?;:])[@＠]([\p{L}\p{N}_]{1,64})(?=$|[\s，。！？、；：,!?;:])""")
    private val partial=Regex("""(?:^|[\s，。！？、；：,!?;:])[@＠]([\p{L}\p{N}_]{0,64})$""")
    fun query(text:String,cursor:Int):String? {
        if(cursor !in 0..text.length) return null
        return partial.find(text.substring(maxOf(0,cursor-68),cursor))?.groupValues?.get(1)
    }
    fun suggestions(specs:List<ToolSpec>,query:String) = specs.filter { spec ->
        names(spec).any { it.contains(query,true) }
    }
    fun resolve(text:String,specs:List<ToolSpec>) = token.findAll(text).mapNotNull { hit ->
        specs.singleOrNull { spec -> names(spec).any { it.equals(hit.groupValues[1],true) } }
    }.distinctBy { it.name }.take(4).toList()
}
