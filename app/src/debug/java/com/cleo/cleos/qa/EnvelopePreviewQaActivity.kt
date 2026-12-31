package com.cleo.cleos.qa

import com.cleo.cleos.ui.letters.instantStacks
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.cleo.cleos.data.EnvelopeThemes
import com.cleo.cleos.data.InstantLetterData
import com.cleo.cleos.data.db.LetterEntity
import com.cleo.cleos.ui.letters.LetterEnvelope

/** Visual fixture only: no database writes, transport, letters or permission changes. */
class EnvelopePreviewQaActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && applicationInfo.flags and 2 != 0)
        val small = intent.getBooleanExtra("small", false)
        val compare = intent.getBooleanExtra("compare", false)
        val at = System.currentTimeMillis() - 60_000
        setContent {
            if(intent.getBooleanExtra("stack",false)) {
                var expanded by remember { mutableStateOf<String?>(null) }
                val letters = remember { List(4) { i ->
                    LetterEntity(id=i+1L,companionId=1,author=if(i==0) LetterEntity.AUTHOR_ME else LetterEntity.AUTHOR_AI,
                        content="Demo",createdAt=at-i*60000L,deliverAt=at-i*60000L,sourceType=LetterEntity.INSTANT,
                        title=listOf("写给冬天的你","第一场雪","午后的阳光","见字如晤")[i],
                        envelope=InstantLetterData.encode(EnvelopeThemes.builtIn[i]))
                } }
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFFF9F4FA),Color(0xFFE0F3EE))))
                    .statusBarsPadding().padding(14.dp)) {
                    instantStacks(mapOf("2026年12月" to letters),expanded,{expanded=if(expanded==it)null else it},
                        "Cleo","小雪",true,{},{})
                }
                return@setContent
            }
            if(intent.getBooleanExtra("editor",false)) {
                MaterialTheme { com.cleo.cleos.ui.letters.EnvelopeThemePicker(onDismiss={finish()}) }
                return@setContent
            }
            MaterialTheme {
                var action by remember { mutableStateOf("轻点信封 · 长按菜单") }
                Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFBCAACF), Color(0xFFF2E8ED))))
                    .statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Text(action)
                    val textured=EnvelopeThemes.builtIn.last()
                    val themes=if(intent.getBooleanExtra("studio",false)) com.cleo.cleos.data.Stationery.shapes.mapIndexed { index,shape ->
                            com.cleo.cleos.data.Stationery.pair(EnvelopeThemes.builtIn[listOf(1,0,2,10)[index]].copy(
                                finish=com.cleo.cleos.data.Finish(shape=shape,signature="Cleo",imprint=if(index==1)"信" else "C",closure=if(index==1)"印章" else "火漆")
                            ),com.cleo.cleos.data.Stationery.presets[index])
                        } else if(compare) listOf(textured,textured.copy(id="flat-preview",decoration="none"))
                        else if(small) listOf(textured.copy(envelope=0xFF282D48,envelopeInk=0xFFFFFCFF))
                        else listOf(textured,EnvelopeThemes.builtIn[0],textured.copy(id="custom-preview",envelope=0xFF282D48,envelopeInk=0xFFFFFCFF))
                    themes.forEachIndexed { i,theme ->
                        if(compare) Text(if(i==0) "雾光织纹 · 图片纹理 + 实时文字" else "相同底色 · 纯色对照")
                        val mine=!small && i==2
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=if(mine) Arrangement.End else Arrangement.Start,
                            verticalAlignment=Alignment.Top) {
                            if(!mine) { Text("TA",Modifier.padding(top=12.dp));Spacer(Modifier.width(12.dp)) }
                            LetterEnvelope(LetterEntity(id=i.toLong()+1,companionId=1,
                                author=if(mine) LetterEntity.AUTHOR_ME else LetterEntity.AUTHOR_AI,
                                content="Fixture body never appears on the envelope",createdAt=at,deliverAt=at,
                                readAt=if(i==0 && !small) at else null,sourceType=LetterEntity.INSTANT,
                                title=if(compare) "给你的一封信" else if(i==0 && !small) "" else "写给认真完成今天的你，一封很长标题的信",
                                envelope=InstantLetterData.encode(theme)),
                                from=if(compare) "TA" else if(mine) "我" else if(i==0 && !small) "TA" else "这是一位名字特别长的 TA",
                                modifier=Modifier.weight(1f,fill=false),onClick={action="已点按信封"},onLongClick={action="已长按信封"})
                        }
                    }
                    Text("后续聊天仍然在这里")
                }
            }
        }
    }
}
