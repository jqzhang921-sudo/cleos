package com.cleo.cleos.ui.chat

import kotlin.math.*

internal data class DoodleStroke(val color: Int, val width: Float, val points: List<Float>)

internal object DoodleInk {
    // Coordinates are percentages of a square. Only two bounded primitives are accepted.
    fun parse(raw: String): List<DoodleStroke> = raw.take(12000).lineSequence().take(100).mapNotNull { line ->
        val parts = line.trim().split(Regex("[ ,，\\t]+"))
        if (parts.size !in 5..82 || parts[0] !in listOf("L","C")) return@mapNotNull null
        val color = parts[1].toIntOrNull()?.takeIf { it in 0..6 } ?: return@mapNotNull null
        val pts = parts.drop(2).map { it.toFloatOrNull()?.takeIf { x -> x in 0f..100f } ?: return@mapNotNull null }
        if (parts[0] == "L") {
            if (pts.size < 4 || pts.size % 2 != 0) return@mapNotNull null
            DoodleStroke(color, 1.3f, pts)
        } else {
            if (pts.size != 3 || pts[2] !in 0.5f..50f) return@mapNotNull null
            DoodleStroke(color, 1.3f, (0..48).flatMap {
                val angle = PI * it / 24
                listOf(pts[0]+pts[2]*cos(angle).toFloat(), pts[1]+pts[2]*sin(angle).toFloat())
            })
        }
    }.take(64).toList()

    val words = listOf("小猫|猫|猫咪","小狗|狗|狗狗","太阳|日头","雪人","雨伞|伞","彩虹","小鱼|鱼",
        "苹果","西瓜","冰淇淋|冰激凌|甜筒","房子|小屋|房屋","帆船|小船|船","兔子|小兔|兔",
        "自行车|单车","气球","蝴蝶","火箭","咖啡|咖啡杯","草莓","生日蛋糕|蛋糕","向日葵|太阳花","熊猫|大熊猫")
    fun matches(word: String, guess: String) = guess.trim() in word.split('|')
}
