package com.cleo.cleos.data

import android.icu.util.Calendar
import android.icu.util.ChineseCalendar
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import kotlinx.serialization.Serializable

@Serializable
data class HolidayPlan(
    val enabled: Boolean = false,
    val events: Set<String> = setOf("元旦", "春节", "中秋节", "圣诞节", "相识纪念日"),
    val birthday: String = "",
    val extra: Map<String, String> = emptyMap(),
    val festive: Boolean = true,
    val lastDay: Long? = null,
) {
    fun reasons(day: LocalDate, since: LocalDate?, lunar: (LocalDate) -> Pair<Int,Int>? = ::lunarDate): List<String> {
        if (!enabled) return emptyList()
        val md = MonthDay.from(day)
        val moon = if (traditional.keys.any { it in events }) lunar(day) else null
        return buildList {
            fixed.forEach { (name, date) -> if (name in events && md == date) add(name) }
            traditional.forEach { (name, date) -> if (name in events && moon == date) add(name) }
            if ("相识纪念日" in events && since != null && day.year > since.year && since.withYear(day.year) == day)
                add("相识${day.year - since.year}周年")
            if (parse(birthday) == md) add("收信人的生日")
            extra.entries.take(12).forEach { (date, label) ->
                if (parse(date) == md && label.isNotBlank()) add(label.take(16).replace('\n',' '))
            }
        }.distinct()
    }

    companion object {
        val fixed = mapOf("元旦" to MonthDay.of(1,1), "情人节" to MonthDay.of(2,14),
            "儿童节" to MonthDay.of(6,1), "平安夜" to MonthDay.of(12,24), "圣诞节" to MonthDay.of(12,25))
        val traditional = mapOf("春节" to (1 to 1), "元宵节" to (1 to 15), "端午节" to (5 to 5),
            "七夕" to (7 to 7), "中秋节" to (8 to 15), "重阳节" to (9 to 9))
        fun parse(value: String) = runCatching { MonthDay.parse("--" + value.trim()) }.getOrNull()
        private fun lunarDate(day: LocalDate): Pair<Int,Int>? {
            val cal = ChineseCalendar()
            cal.timeInMillis = day.atTime(12,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (cal.get(Calendar.IS_LEAP_MONTH) != 0) return null
            return cal.get(Calendar.MONTH) + 1 to cal.get(Calendar.DAY_OF_MONTH)
        }
    }
}

object HolidayPost {
    fun theme(settings: AppSettings, festive: Boolean, reasons: List<String>): EnvelopeSnapshot {
        if (!festive) return EnvelopeThemes.default(settings)
        fun base(id: String) = EnvelopeThemes.builtIn.first { it.id == id }
        return when {
            reasons.any { it == "圣诞节" || it == "平安夜" } -> base("winter").copy(
                name = "冬青与初雪", envelope = 0xFF204941, envelopeInk = 0xFFFFF6DE, seal = 0xFFAE3D40,
                sheet = Sheet(edge = "细框", corner = "草木"), finish = Finish(imprint = "✦"))
            reasons.any { it in HolidayPlan.traditional || it == "元旦" } -> base("moonflower").copy(
                name = "朱砂金笺", envelope = 0xFF932F33, envelopeInk = 0xFFFFF4D9, seal = 0xFFCEA052,
                paper = 0xFFFFF6E2, sheet = Sheet(edge = "双线", corner = "朱印"),
                finish = Finish(shape = "书札", closure = "印章", imprint = "福"))
            else -> base("sakura").copy(name = "花期有约", sheet = Sheet(edge = "细框", corner = "花朵"),
                finish = Finish(closure = "丝带", imprint = "心"))
        }
    }
}
