package com.cleo.cleos.ai

import kotlin.math.*

internal fun Double.display() = if (!isFinite()) "无法计算" else
    java.math.BigDecimal.valueOf(this).setScale(4, java.math.RoundingMode.HALF_UP)
        .stripTrailingZeros().let { if (it.precision() - it.scale() > 12 || it.signum() == 0 && this != 0.0)
            "%.4g".format(java.util.Locale.ROOT, this) else it.toPlainString() }

internal typealias Formula = (IntArray, Double) -> Double

// Parse once into bounded arithmetic operations. Inputs have fixed slots, x is local to a plot.
private class Expression(raw: String, val slots: Map<String, Int>) {
    private val text = raw.trim()
    private var pos = 0
    private var tokens = 0

    private fun take(s: String): Boolean {
        while (text.getOrNull(pos)?.isWhitespace() == true) pos++
        if (!text.startsWith(s, pos)) return false
        pos += s.length
        return true
    }

    private fun atom(): Formula {
        require(++tokens <= 40)
        if (take("-")) {
            val part = atom()
            return { v, x -> -part(v, x) }
        }
        if (take("(")) return sum().also { require(take(")")) }
        val start = pos
        while (text.getOrNull(pos)?.let { it.isDigit() || it == '.' } == true) pos++
        if (start != pos) {
            val n = text.substring(start, pos).toDoubleOrNull() ?: throw IllegalArgumentException()
            require(n.isFinite())
            return { _, _ -> n }
        }
        while (text.getOrNull(pos)?.isLetter() == true) pos++
        val id = text.substring(start, pos)
        if (take("(")) {
            val arg = sum()
            require(take(")"))
            val fn: (Double) -> Double = when (id) {
                "sin" -> ::sin
                "cos" -> ::cos
                "sqrt" -> ::sqrt
                "abs" -> ::abs
                "round" -> ::round
                "ceil" -> ::ceil
                else -> throw IllegalArgumentException()
            }
            return { v, x -> fn(arg(v, x)) }
        }
        if (id == "x" && plot) return { _, x -> x }
        val index = requireNotNull(slots[id])
        return { v, _ -> v[index].toDouble() }
    }

    private fun product(): Formula {
        var result = atom()
        while (true) {
            val multiply = when {
                take("*") -> true
                take("/") -> false
                else -> return result
            }
            val left = result
            val right = atom()
            result = { v, x -> if (multiply) left(v, x) * right(v, x)
                else right(v, x).let { if (it == 0.0) Double.NaN else left(v, x) / it } }
        }
    }

    private fun sum(): Formula {
        var result = product()
        while (true) {
            val sign = when {
                take("+") -> 1
                take("-") -> -1
                else -> return result
            }
            val left = result
            val right = product()
            result = { v, x -> left(v, x) + sign * right(v, x) }
        }
    }

    private var plot = false
    fun parse(curve: Boolean = false): Formula {
        plot = curve
        val left = sum()
        val op = listOf(">=", "<=", "==", "!=", ">", "<").firstOrNull { take(it) }
        if (op == null) return left.also { require(pos == text.length) }
        val right = sum()
        require(pos == text.length)
        return { v, x ->
            val a = left(v, x)
            val b = right(v, x)
            if (!a.isFinite() || !b.isFinite()) Double.NaN
            else if (when (op) {
                ">" -> a > b
                "<" -> a < b
                ">=" -> a >= b
                "<=" -> a <= b
                "==" -> a == b
                else -> a != b
            }) 1.0 else 0.0
        }
    }
}

internal class FreeCard(val items: List<Item>, val initial: IntArray, val accent: Int?,
                        val columns: Int, val submit: String) : Inspiration {
    data class Sprite(val icon: String, val horizontal: Formula, val vertical: Formula)
    data class Stage(val sprites: List<Sprite>) : Item

    fun result(values: IntArray): String = items.mapNotNull { item ->
        when (item) {
            is Input -> item.describe(values)
            is Value -> item.label + " · " + item.formatted(item.calc(values, 0.0), item.limit?.invoke(values, 0.0))
            else -> null
        }
    }.joinToString("\n")

    private fun Input.describe(values: IntArray): String {
        val input = this
        val n = values[input.index]
        val answer = when (input.kind) {
            "翻牌" -> if (n == 0) "未翻开" else input.options.single()
            "勾选" -> if (n == 1) "已勾选" else "未勾选"
            "抽签", "选择" -> input.options.getOrNull(n) ?: "还没抽"
            else -> n.toString()
        }
        return input.label + " · " + answer
    }

    sealed interface Item
    data class Input(val kind: String, val label: String, val index: Int,
                     val options: List<String>, val low: Int = 0, val high: Int = 1) : Item
    data class Note(val text: String, val heading: Boolean = false, val condition: Formula? = null) : Item
    data class Value(val label: String, val calc: Formula, val unit: String, val limit: Formula?) : Item {
        fun formatted(number: Double, max: Double?): String =
            if (!number.isFinite() || max != null && (!max.isFinite() || max <= 0)) "无法计算"
            else number.display() + unit + (max?.let { " / " + it.display() } ?: "")
    }
    data class Plot(val left: Double, val right: Double, val bottom: Double, val top: Double, val calc: Formula) : Item

    companion object {
        fun read(lines: List<String>): FreeCard? = try {
            val slots = mutableMapOf<String, Int>()
            val initial = mutableListOf<Int>()
            var curves = 0
            require(lines.size in 1..20)
            var accent: Int? = null
            var columns = 1
            var submit: String? = null
            val items = mutableListOf<Item>()
            for (line in lines) {
                val a = line.split('|', '｜').map { it.trim() }
                require(a.all { it.length in 1..120 })
                fun calc(i: Int) = Expression(a[i], slots).parse()
                val item = when (val kind = a.first()) {
                    "设计" -> {
                        require(accent == null && a.size == 3 && a[1].matches(Regex("#[a-fA-F0-9]{6}")))
                        require(a[2] in listOf("单列", "双列"))
                        accent = a[1].drop(1).toInt(16)
                        columns = if (a[2] == "双列") 2 else 1
                        continue
                    }
                    "提交" -> {
                        require(submit == null && a.size == 2 && a[1].length <= 20)
                        submit = a[1]
                        continue
                    }
                    "舞台" -> {
                        require(a.size == 4 && a[1].length <= 12)
                        val previous = items.lastOrNull() as? Stage
                        val sprites = previous?.sprites.orEmpty()
                        require(sprites.size < 8)
                        if (previous != null) items.removeAt(items.lastIndex)
                        Stage(sprites + Sprite(a[1], calc(2), calc(3)))
                    }
                    "滑杆", "选择", "勾选", "抽签", "翻牌", "计数" -> {
                        require(a.size >= 3 && a[2].length <= 28 && slots.size < 10)
                        require(a[1].matches(Regex("[a-zA-Z]{1,12}")) && a[1] != "x" && a[1] !in slots)
                        val index = slots.size
                        slots[a[1]] = index
                        if (kind == "计数" || kind == "翻牌") {
                            require(a.size == 4)
                            initial.add(0)
                            if (kind == "计数") {
                                val max = a[3].toInt()
                                require(max in 1..999)
                                Input(kind, a[2], index, emptyList(), high = max)
                            } else Input(kind, a[2], index, listOf(a[3]))
                        } else if (kind == "滑杆") {
                            require(a.size == 6)
                            val (lo, hi, n) = a.drop(3).map { it.toInt() }
                            require(lo >= -1000000 && hi <= 1000000 && lo < hi && n in lo..hi)
                            initial.add(n)
                            Input(kind, a[2], index, emptyList(), lo, hi)
                        } else {
                            require(if (kind == "勾选") a.size == 3 else a.size in 5..8)
                            initial.add(if (kind == "抽签") -1 else 0)
                            Input(kind, a[2], index, a.drop(3))
                        }
                    }
                    "文字", "小标题" -> {
                        require(a.size == 2)
                        Note(a[1], kind == "小标题")
                    }
                    "当" -> {
                        require(a.size == 3)
                        Note(a[2], condition = calc(1))
                    }
                    "进度", "数值" -> {
                        val bar = kind == "进度"
                        require(a.size == 4 || !bar && a.size == 3)
                        Value(a[1], calc(2), if (bar) "" else a.getOrNull(3).orEmpty(), if (bar) calc(3) else null)
                    }
                    "曲线" -> {
                        require(a.size == 6 && ++curves <= 2)
                        val (l, r, b, t) = a.subList(1, 5).map { it.toDouble().also { n -> require(abs(n) <= 1e6) } }
                        require(r-l >= 1e-6 && t-b >= 1e-6)
                        Plot(l, r, b, t, Expression(a[5], slots).parse(true))
                    }
                    else -> throw IllegalArgumentException()
                }
                items.add(item)
            }
            require(slots.isNotEmpty())
            FreeCard(items, initial.toIntArray(), accent, columns, submit ?: "把结果告诉 TA")
        } catch (_: IllegalArgumentException) { null }
    }
}
