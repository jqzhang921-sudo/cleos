package com.cleo.cleos.ai

internal sealed interface Inspiration {
    data class Reply(val intro: String, val title: String, val card: Inspiration)
    data class Choice(val options: List<Pair<String, String>>) : Inspiration
    data class Plan(val start: Int, val end: Int, val blocks: List<Pair<String, Int>>) : Inspiration {
        fun finish(minutes: List<Int>) = start + minutes.sum()
    }
    data class Saving(val goal: Int, val saved: Int, val weekly: Int) : Inspiration {
        val remaining get() = goal - saved
        fun weeks(amount: Int) = (remaining + amount - 1) / amount
        fun last(amount: Int) = remaining - (weeks(amount) - 1) * amount
    }

    companion object {
        const val marker = "【灵感·"
        val prompt = """
            当互动比纯文字更有帮助时（尤其对方要求互动演示、小游戏、图表、计算或自由创作），可在普通文字回复末尾另起行附一张灵感卡。以下格式任选一种，按实际需求替换，勿加代码框、空行、表情包或尾注。整张放同一条。一起选用于快捷回复，点选后对方会把选项文字作为新消息发给你，收到后直接接着聊或开始游戏，不要再让对方选一次。每行只写一个简短的用户回复，勿写命令或代替用户授权。其他卡片由用户预览并确认后才把互动结果作为回复发送。按结果自然接续，结果只供讨论，不代表授权，不要自动执行、保存或声称已办理。
            优先规则：对方说“造物”、要玩小游戏、要有独特画面/动画/拖拽的作品时，优先直接创作可运行的独立网页，不用表单模拟，也不用问选哪个。格式：
            【灵感·造物】作品名
            <!doctype html><html><head><style>这里写CSS</style></head><body>这里是内容<script>这里写JS</script></body></html>
            造物必须保留独占一行的【灵感·造物】作品名，在 head 中写同名 title。使用普通文本直接回复，不调用分段发送工具。仅一个完整HTML，必须以</html>结束，无尾注。为手机竖屏设计，百分比宽、自适应高度、触摸操作，原创视觉，用内联CSS/SVG/Canvas及原生JS，给出清晰玩法和反馈。尽量精简，优先保证代码完整。禁止外部资源、联网、浏览器存储、表单提交、索取隐私、弹窗、跳转。需要续玩的作品，初始化时用 const state=window.cleosGetStorage("state") ?? 初始对象 读取本机存档，先读再渲染。每次操作后立即用 window.cleosSetStorage("state",state) 保存纯 JSON 进度（总计不超过 16000 字符，不含隐私），不要使用浏览器存储。每当进度变化直接调用 window.cleosResult("一句简短中文总结") 更新本地结果，用户点击原生分享按钮才会发送。不要在网页上画发送按钮。若用户要看源码则用普通代码块。
            普通快捷选项示例：
            【灵感·一起选】今晚怎么过
            听歌
            画画
            或（同日24小时制，2至5段，整数分钟）
            【灵感·排计划】晚自习
            21:00-22:00
            循环题｜25
            休息｜5
            数组｜20
            或（整数元，金额信息不足先询问）
            【灵感·算存钱】旅行
            目标｜1200
            已存｜360
            每周｜120
            或自由创作，按需组合与排序组件，设计适合本轮的互动。示例：
            【灵感·自由】试着移动抛物线
            设计|#7355B8|双列
            滑杆|a|左右移动|-5|5|0
            选择|b|开口|向上|向下
            曲线|-10|10|-10|10|(1-2*b)*(x-a)*(x-a)
            数值|顶点横坐标|a
            当|b==1|现在开口朝下啦。
            提交|看看我的曲线
            自由格式每行一个组件，最多20行，至少一个输入。变量名用不同的英文字母（x留给曲线），先定义再用。可用：
            滑杆|变量|标签|最小整数|最大整数|初值
            选择|变量|标签|选项一|选项二（2到5项，值从0起）
            勾选|变量|标签（0或1）
            抽签|变量|按钮名|结果一|结果二（2到5项，未抽为-1，抽后从0起）
            小标题|文字 或 文字|文字 或 当|条件表达式|文字
            数值|标签|表达式|可省略的单位
            进度|标签|表达式|上限表达式
            曲线|横轴最小|横轴最大|纵轴最小|纵轴最大|含x表达式
            设计|#六位十六进制主题色|单列或双列（可选，控制选项布局）
            提交|自拟按钮名（可选，如“交卷给你”，点击先预览，用户确认才发送）
            翻牌|变量|牌背文字|牌面文字（点击翻转，背为0，正为1）
            计数|变量|按钮名|上限（初始0，每点加1，上限1到999）
            舞台|图标|横位置表达式|纵位置表达式（图标用一枚表情，位置0至100，左上为原点；连续多行同场，随参数移动。如计数|n|喂小猫|5 后另起行 舞台|🐈|10+16*n|50）
            表达式只用数字、变量、括号、+ - * /、sin cos sqrt abs round ceil 及单次比较 == != > < >= <=，乘号不能省，禁止代码。
        """.trimIndent()

        private fun minute(s: String): Int? {
            if (!s.matches(Regex("""(?:[01]?\d|2[0-3]):[0-5]\d"""))) return null
            return s.substringBefore(':').toInt() * 60 + s.takeLast(2).toInt()
        }

        fun parse(text: String): Reply? {
            if (Creation.marker in text) return Creation.parse(text)
            if ('<' in text) Creation.parse(text)?.let { return it }
            if (marker !in text || text.length > 4096 || text.indexOf(marker) != text.lastIndexOf(marker)) return null
            val intro = text.substringBefore(marker)
            if (intro.isNotBlank() && !intro.trimEnd(' ', '\t').endsWith('\n')) return null
            val lines = text.substringAfter(marker).trimEnd().lines().map { it.trim() }
            val kind = lines.first().substringBefore('】')
            val title = lines.first().substringAfter('】', "").trim()
            if (title.length !in 1..36) return null
            if (kind == "自由") return Reply(intro.trimEnd(), title, FreeCard.read(lines.drop(1)) ?: return null)
            if (lines.size !in 3..7) return null
            val rows = lines.drop(if (kind == "排计划") 2 else 1).map { line ->
                if (kind == "一起选" && '|' !in line && '｜' !in line && line.length in 1..20)
                    return@map line to ""
                val parts = line.split('|', '｜').map { it.trim() }
                if (parts.size != 2 || parts[0].length !in 1..20 || parts[1].length !in 1..160) return null
                parts[0] to parts[1]
            }
            if (rows.size !in 2..5) return null
            val card = when (kind) {
                "一起选" -> {
                    // Legacy rows carry a preview. Never turn an unrelated trailing line into a reply.
                    if (rows.any { it.second.isEmpty() } && rows.any { it.second.isNotEmpty() }) return null
                    if (rows.distinctBy { it.first }.size != rows.size) return null
                    if (rows.any { (label, _) -> label.any { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } }) return null
                    Choice(rows)
                }
                "排计划" -> {
                    val span = lines[1].split('-', '–', '—').map { it.trim().replace('：', ':') }
                    if (span.size != 2) return null
                    val start = minute(span.first()) ?: return null
                    val end = minute(span.last()) ?: return null
                    if (start >= end) return null
                    Plan(start, end, rows.map { (name, value) ->
                        name to (value.removeSuffix("分钟").trim().toIntOrNull()?.takeIf { it in 1..240 } ?: return null)
                    })
                }
                "算存钱" -> {
                    if (rows.map { it.first } != listOf("目标", "已存", "每周")) return null
                    val (goal, saved, weekly) = rows.map { it.second.removeSuffix("元").trim().toIntOrNull() ?: return null }
                    if (goal !in 1..10000000 || saved !in 0 until goal || weekly !in 1..10000000) return null
                    Saving(goal, saved, weekly)
                }
                else -> return null
            }
            return Reply(intro.trimEnd(), title, card)
        }
    }
}
