package com.cleo.cleos.ai

import com.cleo.cleos.data.db.MessageEntity
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A short index lets the model ask for more tools without a second intent classifier. */
internal object ChatToolPlan {
    const val LOAD = "load_tools"
    const val POST = "consider_moment"
    fun isQuiet(name: String) = name == POST || name == ToolSpecs.writeDiary.name

    fun claimPost(state: com.cleo.cleos.data.db.FeedVisitStateEntity, day: Long) = when {
        state.attemptDay != day -> state.copy(attemptDay = day, attempts = 0, posts = 1)
        state.posts >= 1 -> null
        else -> state.copy(posts = 1)
    }

    private data class Pack(val label: String, val groups: Set<ToolGroup>, val cues: Regex)
    private val packs = mapOf(
        "schedule" to Pack("待办、日程、闹钟", setOf(ToolGroup.Todos, ToolGroup.Alarm, ToolGroup.Calendar),
            Regex("待办|清单|任务|安排|日程|日历|行程|提醒|闹钟|计时|叫醒|倒计时|点钟|点半|周[一二三四五六日天]|todo|calendar|alarm")),
        "nearby" to Pack("天气、位置", setOf(ToolGroup.Weather, ToolGroup.Location),
            Regex("天气|下雨|下雪|带伞|气温|温度|冷不冷|热不热|预报|定位|位置|在哪|附近|weather|location")),
        "social" to Pack("朋友圈、动态和话题", setOf(ToolGroup.Feed, ToolGroup.FeedActions),
            Regex("朋友[圈圏]|小圈|动态|发圈|发帖|帖子|点赞|评论|话题|feed|moments")),
        "photo" to Pack("找照片、换头像", setOf(ToolGroup.Photos, ToolGroup.Avatar),
            Regex("头像|照片|图[片库]|张图|换头|壁纸|找图|photo|avatar")),
        "device" to Pack("设备状态和音乐", setOf(ToolGroup.PhoneUsage, ToolGroup.PhoneAppUsage, ToolGroup.PhoneBattery, ToolGroup.Music),
            Regex("手机|电量|用电|充电|屏幕|时长|应用|听|歌|音乐|暂停|播放|切歌|下一首|music|battery")),
        "journal" to Pack("对方日记、小秘密", setOf(ToolGroup.Diary, ToolGroup.Secrets),
            Regex("日记|秘密|日誌|日志|解锁|diary")),
        "world" to Pack("书架、阅读和作品", setOf(ToolGroup.WorldRecall),
            Regex("书|读|章节|随笔|随手本|文章|作品|小说|故事|笔记|书签|book")),
    )
    private val optional = packs.values.flatMap { it.groups }.toSet()

    fun initial(enabled: Set<ToolGroup>, history: List<MessageEntity>): Set<ToolGroup> {
        val recent = history.asReversed().asSequence().filter { it.role == "user" && it.error == null }.take(3).toList()
        val context = recent.joinToString(" ") { it.content.take(400) + " " + it.content.takeLast(160) }.lowercase()
        val active = packs.values.filter { it.cues.containsMatchIn(context) }.flatMap { it.groups }.toMutableSet()
        recent.firstOrNull()?.let {
            if (it.feedShare != null) active += packs.getValue("social").groups
            if (it.diaryRequestId != null) active += packs.getValue("journal").groups
            if (it.images != null) active += ToolGroup.Avatar
        }
        return enabled - (optional - active)
    }

    fun load(remaining: Set<ToolGroup>, value: String) =
        value.split(',', '，', ' ').flatMap { packs[it.trim()]?.groups.orEmpty() }.toSet().intersect(remaining)

    fun directory(remaining: Set<ToolGroup>, external: List<McpTool> = emptyList()): ToolSpec? {
        val choices = packs.filterValues { p -> p.groups.any { it in remaining } }
        if (choices.isEmpty() && external.isEmpty()) return null
        val extra = if (external.isEmpty()) "" else "；mcp=外部工具：" +
            external.map { it.serverName.take(24) }.distinct().take(8).joinToString("、")
        val index = choices.entries.joinToString("；") { (key, p) -> "$key=" + p.groups.intersect(remaining)
            .flatMap { group -> ToolSpecs.offered(setOf(group)).map { it.action } }.distinct().joinToString("、").ifEmpty { p.label } }
        return ToolSpec(LOAD, emptySet(), "查找工具",
            "需要下列能力而本轮未列出时，先按组加载，再调用返回的工具。加载本身不执行操作。$index$extra",
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") { putJsonObject("groups") {
                    put("type", "string")
                    put("description", "组名，多个用逗号分隔：" + (choices.keys + if (external.isEmpty()) emptySet() else setOf("mcp")).joinToString(","))
                } }
                put("required", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("groups")) })
            })
    }

    val moment = ToolSpec(POST, emptySet(), "考虑发朋友圈",
        "想在 Cleos 朋友圈写一条自己的公开日常时单独调用。无需正文，将另行构思，不转发私聊。本次不发消息。",
        buildJsonObject { put("type", "object"); putJsonObject("properties") {} })

    fun diaryHint(days: Long?, wake: Boolean, userId: Long?): String {
        if (days != null && days < 1) return ""
        if (!wake && (userId == null || userId % 13L != 0L || (days != null && days < 3))) return ""
        val gap = if (days == null) "你还没有写过自己的日记。" else "上次写日记是 $days 天前。"
        return gap + "若最近有真正想留下的瞬间，可以用 write_diary 写自己的感受；不必凑篇数，也不要汇报这条提示。"
    }
}
