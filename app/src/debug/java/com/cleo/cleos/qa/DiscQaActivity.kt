package com.cleo.cleos.qa

import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import com.cleo.cleos.CleosApp
import com.cleo.cleos.ai.NowPlaying
import com.cleo.cleos.data.SharedSong
import com.cleo.cleos.ui.chat.*

class DiscQaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.HARDWARE !in setOf("ranchu","goldfish")) { finish(); return }
        val titles = listOf("晚点到家","写信的人","雾里的蓝","四点钟的风","慢慢靠近","影子和我","纸飞机","七月末","今夜的月亮","从前的故事")
        val songs = List(intent.getIntExtra("count",10).coerceIn(1,100)) { i ->
            val title = titles[i%titles.size] + if(i>=10) " $i" else ""
            SharedSong(title,listOf("小满","七月","清和")[i%3],220000,"demo",System.currentTimeMillis(),"今天的晚霞好像这首歌。","那就把这片晚霞也收藏起来。")
        }
        val picture = if (intent.getBooleanExtra("blue",false))
            android.graphics.Bitmap.createBitmap(128,128,android.graphics.Bitmap.Config.ARGB_8888).apply {
                eraseColor(0xff127dbc.toInt())
            } else null
        val song = NowPlaying("demo",songs.first().title,"小满","",220000,93000,SystemClock.elapsedRealtime(),false,art=picture)
        setContent {
            MaterialTheme {
                ListeningStage(song, emptyList(), ChatUiState(aiName="小满",userName="我"),Rect.Zero,true,
                    (application as CleosApp).container.music, remember { PlaylistState() },songs) { finish() }
            }
        }
    }
}

