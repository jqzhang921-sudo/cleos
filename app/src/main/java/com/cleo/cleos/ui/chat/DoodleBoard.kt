package com.cleo.cleos.ui.chat

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.room.withTransaction
import com.cleo.cleos.AppContainer
import com.cleo.cleos.ai.ApiMessage
import com.cleo.cleos.ai.ChatEvent
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.data.MessageImages
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.*

private val pens = intArrayOf(0xff302e41.toInt(),0xffe65d79.toInt(),0xffed893b.toInt(),0xffffc943.toInt(),
    0xff38a281.toInt(),0xff4587dc.toInt(),0xff9565cf.toInt(),-1)

private fun paintInk(canvas: android.graphics.Canvas, edge: Float, strokes: List<DoodleStroke>) {
    canvas.save()
    canvas.scale(edge / 100, edge / 100)
    canvas.clipRect(0f,0f,100f,100f)
    canvas.drawColor(-1)
    val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    for (stroke in strokes) {
        brush.color = pens[stroke.color]
        brush.strokeWidth = stroke.width
        val p = stroke.points
        if (p.size == 2) canvas.drawPoint(p[0],p[1],brush)
        else canvas.drawPath(Path().apply {
            moveTo(p[0],p[1])
            for (i in 2 until p.size step 2) lineTo(p[i],p[i+1])
        },brush)
    }
    canvas.restore()
}

private suspend fun sketch(c: AppContainer, id: Long, subject: String): List<DoodleStroke> {
    val ta = checkNotNull(c.db.companions().get(id))
    val endpoint = checkNotNull(c.chatClient.endpoint(ta.apiBaseUrl,ta.apiModel,c.secrets))
    val prompt = """你是${ta.name}，和对方玩简笔画。用 8 到 24 笔画一个居中、可辨认、有细节的彩色物体，不写字。
        白纸坐标左上0 0，右下100 100，留5的边距。每行一笔，数字空格分隔。只允许折线 L 色号 x1 y1 x2 y2 ... 和圆 C 色号 圆心x 圆心y 半径。
        色号0黑1红2橙3黄4绿5蓝6紫。示例一笔：L 0 20 50 50 20 80 50
        只输出笔画，不要解释。""".trimIndent()
    val text = StringBuilder()
    c.chatClient.stream(endpoint,listOf(ApiMessage("system",prompt),ApiMessage("user","画：$subject")),
        thinking = ta.deepThinking).collect {
        if (it is ChatEvent.Delta) {
            text.append(it.text)
            check(text.length <= 12000)
        }
    }
    return DoodleInk.parse(text.toString()).also { check(it.size >= 2) }
}

@Composable
internal fun DoodleBoard(chat: Long, ta: Long, name: String, close: () -> Unit,
                         attach: (MessageImage, Boolean) -> Boolean) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) }
    val mine = remember { mutableStateListOf<DoodleStroke>() }
    val undo = remember { mutableStateListOf<DoodleStroke>() }
    var color by remember { mutableIntStateOf(0) }
    var width by remember { mutableFloatStateOf(1.3f) }
    var theirs by remember { mutableStateOf(emptyList<DoodleStroke>()) }
    var subject by remember { mutableStateOf("") }
    var isPuzzle by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }
    var guess by remember { mutableStateOf("") }
    var revealed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val drawing = if (mode == 0) mine else theirs
    fun leave() {
        if (!saving) {
            if (mine.isNotEmpty() || theirs.isNotEmpty()) confirm = true else close()
        }
    }
    fun request() {
        val word = if (mode == 2) DoodleInk.words.filterNot { it == secret }.random() else subject.trim()
        busy = true
        notice = ""
        scope.launch {
            try {
                theirs = withTimeout(90000) { sketch(c, ta, word.substringBefore('|')) }
                isPuzzle = mode == 2
                secret = word
                guess = ""
                revealed = false
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                notice = "这次没画成，请检查模型配置或再试一次"
            } finally { busy = false }
        }
    }
    fun keep(ask: Boolean) {
        val strokes = drawing.toList()
        val fromTa = mode != 0
        saving = true
        scope.launch {
            try {
                withContext(NonCancellable) {
                    val bitmap = withContext(Dispatchers.Default) {
                        Bitmap.createBitmap(1024,1024,Bitmap.Config.ARGB_8888).also {
                            paintInk(android.graphics.Canvas(it),1024f,strokes)
                        }
                    }
                    val file = try { c.images.save(bitmap,"chat-") } finally { bitmap.recycle() }
                    val image = MessageImage(file,1024,1024)
                    try {
                        if (fromTa) c.db.withTransaction {
                            check(c.db.conversations().get(chat)?.companionId == ta)
                            val now = System.currentTimeMillis()
                            c.db.messages().insert(MessageEntity(conversationId=chat,role="assistant",
                                content="手绘 · " + secret.substringBefore('|'),createdAt=now,
                                images=MessageImages.encode(listOf(image))))
                            c.db.conversations().touch(chat,now)
                        } else check(attach(image,ask))
                    } catch (e: Exception) {
                        c.images.delete(listOf(file))
                        throw e
                    }
                }
                if (fromTa && mine.isNotEmpty()) {
                    theirs = emptyList()
                    mode = 0
                    notice = "已存入聊天，你的画也还在"
                } else close()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                notice = "没有保存成功，请检查附件数量和存储空间"
            } finally { saving = false }
        }
    }
    Dialog(onDismissRequest = ::leave, properties = DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.imePadding().padding(12.dp).widthIn(max=460.dp).fillMaxWidth(),
            shape=RoundedCornerShape(28.dp), tonalElevation=4.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("和" + name.ifBlank { "TA" } + "画画",Modifier.weight(1f),maxLines=1,style=MaterialTheme.typography.titleLarge)
                    TextButton(onClick=::leave) { Text("关闭") }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("我来画","请 TA 画","TA 画我猜").forEachIndexed { i, title ->
                        FilterChip(mode==i, {
                            mode=i
                            notice=""
                            if (i!=0 && theirs.isNotEmpty() && (i==2)!=isPuzzle) theirs=emptyList()
                        }, { Text(title) }, enabled=!busy && !saving)
                    }
                }
                Canvas(Modifier.fillMaxWidth().aspectRatio(1f).border(1.dp,Color(0xffddd8ec))
                    .pointerInput(mode,color,width,saving) {
                        if (mode!=0 || saving) return@pointerInput
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            if (mine.size >= 400) { notice="画纸满啦，可以撤销几笔"; return@awaitEachGesture }
                            undo.clear()
                            val scale = 100f / size.width
                            mine.add(DoodleStroke(color,if(color==7) 6f else width,listOf(down.position.x*scale,down.position.y*scale)))
                            while (true) {
                                val event = awaitPointerEvent()
                                val p = event.changes.firstOrNull { it.id==down.id } ?: break
                                p.consume()
                                val last = mine.lastOrNull() ?: break
                                val x = p.position.x*scale
                                val y = p.position.y*scale
                                if (last.points.size >= 4096) break
                                if (x!=last.points[last.points.size-2] || y!=last.points.last())
                                    mine[mine.lastIndex] = last.copy(points=last.points+listOf(x,y))
                                if (!p.pressed) break
                            }
                        }
                    }) {
                    paintInk(drawContext.canvas.nativeCanvas,size.width,drawing)
                }
                if (mode==0) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        pens.forEachIndexed { i, p ->
                            Box(Modifier.size(34.dp).clickable { color=i }.padding(2.dp)
                                .border(if(color==i) 3.dp else 1.dp,if(color==i) MaterialTheme.colorScheme.primary else Color.LightGray,CircleShape)
                                .padding(4.dp).background(Color(p),CircleShape),contentAlignment=Alignment.Center) {
                                if(i==7) Text("擦",color=Color.DarkGray,style=MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Row {
                        TextButton({ width=if(width<2f) 3f else 1.3f }) { Text(if(width<2f) "细笔" else "粗笔") }
                        TextButton({ undo.add(mine.removeAt(mine.lastIndex)) },enabled=mine.isNotEmpty()) { Text("撤销") }
                        TextButton({ mine.add(undo.removeAt(undo.lastIndex)) },enabled=undo.isNotEmpty()) { Text("重做") }
                        TextButton({ undo.clear(); undo.addAll(mine.reversed()); mine.clear() }) { Text("清空") }
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ keep(false) },enabled=mine.isNotEmpty()&&!saving) { Text("放入聊天") }
                        Button({ keep(true) },enabled=mine.isNotEmpty()&&!saving) { Text("我画 TA 猜") }
                    }
                    Text("回到输入框确认发送，猜画需要支持识图的模型。",style=MaterialTheme.typography.bodySmall)
                } else if (busy) {
                    LinearProgressIndicator()
                    Text("TA 正在一笔一笔地画…")
                } else {
                    if (mode==1) OutlinedTextField(subject,{subject=it.take(40)},label={Text("想让 TA 画什么？")},singleLine=true)
                    if (mode==2 && theirs.isNotEmpty()) {
                        if (!revealed) {
                            OutlinedTextField(guess,{ guess=it.take(24);notice="" },label={Text("猜猜这是什么")},singleLine=true)
                            Row {
                                TextButton({ revealed=true;notice="" }) { Text("揭晓") }
                                Button({
                                    if (DoodleInk.matches(secret,guess)) { revealed=true;notice="猜对啦！" }
                                    else notice="再猜一次？答案有 "+secret.substringBefore('|').length+" 个字"
                                },enabled=guess.isNotBlank()) { Text("猜一下") }
                            }
                        } else Text("谜底 · "+secret.substringBefore('|'))
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        Button({ request() },enabled=!saving && (mode==2 || subject.isNotBlank())) {
                            Text(if(mode==1) "请 TA 画" else if(theirs.isEmpty()) "开始猜画" else "下一题")
                        }
                        if (theirs.isNotEmpty() && (mode==1 || revealed))
                            OutlinedButton({ keep(false) },enabled=!saving) { Text("留在聊天") }
                    }
                    Text("每次请 TA 画画会调用一次当前模型",style=MaterialTheme.typography.bodySmall)
                }
                if (notice.isNotBlank()) Text(notice,color=MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("放下画笔？")},
        text={Text("关闭后，没保存的画会消失。")},
        confirmButton={TextButton(onClick=close){Text("关闭")}},
        dismissButton={TextButton({confirm=false}){Text("继续画")}})
}
