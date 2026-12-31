package com.cleo.cleos.ui.letters

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.EnvelopeSnapshot
import com.cleo.cleos.data.EnvelopeThemes
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.launch
import java.util.UUID
import com.cleo.cleos.data.Stationery
import com.cleo.cleos.data.LetterAssets
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext

@Composable
fun EnvelopeThemePicker(selected: EnvelopeSnapshot? = null, onPick: ((EnvelopeSnapshot) -> Unit)? = null, onDismiss: () -> Unit) {
    val c=appContainer();val s by c.settings.settings.collectAsStateWithLifecycle(AppSettings())
    val scope=rememberCoroutineScope()
    var selectedId by remember { mutableStateOf(selected?.id ?: EnvelopeThemes.default(s).id) }
    var editing by remember { mutableStateOf<EnvelopeSnapshot?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var colorsValid by remember { mutableStateOf(true) }
    var touched by remember { mutableStateOf(selected != null) }
    var editorRevision by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    val themes=EnvelopeThemes.installed(s)
    val base=themes.firstOrNull { it.id==selectedId } ?: EnvelopeThemes.default(s)
    var paper by remember { mutableStateOf(selected?.takeUnless { it==base }) }
    var paperPicked by remember { mutableStateOf(false) }
    val current=paper?.let { Stationery.pair(base,it) } ?: base
    var pickingPaper by remember { mutableStateOf(false) }
    val papers=Stationery.presets+s.customEnvelopeThemes
    val context=LocalContext.current
    val assets=remember(context){LetterAssets(c.images,context.contentResolver)}
    var sending by remember { mutableStateOf<EnvelopeSnapshot?>(null) }
    val exporting=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val item=sending
        if(uri!=null && item!=null) scope.launch {
            busy=true
            try { assets.export(uri,item);notice="已导出样式和背景图" }
            catch(e:Exception) { notice="导出失败，请检查存储空间" } finally {busy=false}
        }
    }
    val importing=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch {
            busy=true
            try { editing=assets.importTheme(uri);notice="请检查预览，保存后加入主题" }
            catch(e:Exception) { notice="无法导入，请检查主题文件和图片" } finally {busy=false}
        }
    }
    val room=s.customEnvelopeThemes.size<EnvelopeThemes.MAX_CUSTOM
    fun duplicate() {
        editing=current.copy(version=2,id="custom-"+UUID.randomUUID(),name=current.name.take(36)+" 副本")
        notice=null
    }
    LaunchedEffect(s.defaultEnvelopeTheme,s.customEnvelopeThemes) { if(!touched) selectedId=EnvelopeThemes.default(s).id }
    fun change(block: (AppSettings)->AppSettings) {
        busy=true
        scope.launch { try { c.settings.update(block);notice="已保存" } catch(e:Exception) {notice="没能保存，请重试"} finally {busy=false} }
    }
    Dialog(onDismissRequest={if(!busy)onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        BackHandler { if(!busy) { if(editing!=null)editing=null else if(pickingPaper)pickingPaper=false else onDismiss() } }
        Surface(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp),shape=RoundedCornerShape(26.dp)) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact=maxHeight<570.dp
            Column(Modifier.padding(if(compact)12.dp else 16.dp),verticalArrangement=Arrangement.spacedBy(if(compact)8.dp else 10.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(if(editing!=null) "信封工坊" else if(pickingPaper) "选择信纸" else "信封主题",fontSize=20.sp,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f))
                    TextButton(enabled=!busy,onClick={if(editing!=null)editing=null else if(pickingPaper)pickingPaper=false else onDismiss()}) { Text(if(editing!=null || pickingPaper) "返回" else "完成") }
                }
                val draft=editing
                if(draft!=null) {
                    key(draft.id,editorRevision) {Studio(draft,papers,assets,change={editing=it},onValidity={colorsValid=it},modifier=Modifier.weight(1f))}
                    notice?.let { Text(it,fontSize=12.sp) }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
                        TextButton(enabled=!busy,onClick={editing=EnvelopeThemes.builtIn.first().copy(id=draft.id,name=draft.name);editorRevision++;colorsValid=true}) { Text("重置样式") }
                        Button(enabled=!busy && colorsValid && EnvelopeThemes.valid(draft),onClick={
                            change { old -> old.copy(customEnvelopeThemes=EnvelopeThemes.custom(old.customEnvelopeThemes.filterNot{it.id==draft.id}+draft)) }
                            touched=true;selectedId=draft.id;paper=null;editing=null
                        }) { Text("保存样式") }
                    }
                } else if(pickingPaper) {
                    TextButton(onClick={paper=null;paperPicked=false;pickingPaper=false}) { Text("跟随信封原配信纸") }
                    LazyVerticalGrid(columns=GridCells.Adaptive(132.dp),modifier=Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                        items(papers) { p ->
                            Column(Modifier.clickable { paper=p;paperPicked=true;pickingPaper=false;notice="已配 "+p.name }) {
                                Box(Modifier.fillMaxWidth().height(178.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp))) {
                                    LetterPage(p,Modifier.fillMaxSize()) { LetterWords(p,"","见字如面。\n\n\n","",true) }
                                }
                                Text(p.name,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else {
                    Text(if(compact) "寄出后样式固定，换默认也不改变旧信。" else "寄出时保存这封信的完整样式；以后修改默认或删除自定义主题，旧信仍保持原样。",fontSize=12.sp,lineHeight=18.sp)
                    LazyVerticalGrid(columns=GridCells.Adaptive(if(compact)104.dp else 138.dp),modifier=Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        items(themes,key={it.id}) { t ->
                            Column(Modifier.clip(RoundedCornerShape(16.dp)).background(Color(t.envelope).copy(alpha=.16f))
                                .border(if(t.id==current.id) 2.dp else .5.dp,if(t.id==current.id) MaterialTheme.colorScheme.primary else Color(t.envelopeInk).copy(alpha=.18f),RoundedCornerShape(16.dp))
                                .clickable(enabled=!busy){touched=true;selectedId=t.id;if(!paperPicked)paper=null;notice=null}.padding(12.dp)) {
                                EnvelopeFace(t,mini=true)
                                Text(t.name,color=MaterialTheme.colorScheme.onSurface,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.padding(top=8.dp))
                                Text(if(t.id==EnvelopeThemes.default(s).id) "默认信封" else if(t.id==current.id) "已选中" else " ",color=MaterialTheme.colorScheme.onSurface.copy(alpha=.65f),fontSize=11.sp)
                            }
                        }
                    }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(if(compact) "TA 可自选信封" else "允许 TA 按内容选信封",modifier=Modifier.weight(1f),fontSize=14.sp)
                        Switch(checked=s.aiEnvelopeChoice,enabled=!busy,onCheckedChange={enabled->change{it.copy(aiEnvelopeChoice=enabled)}})
                    }
                    if(!compact) Text(if(s.aiEnvelopeChoice) "平时仍用默认，只在适合时选已安装主题。" else "TA 固定沿用默认信封，不会随机更换。",fontSize=12.sp)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        TextButton(enabled=!busy,onClick={pickingPaper=true}) { Text("信纸 · "+(paper?.name?.takeIf { paper in papers } ?: if(paper==null)"原配" else "已搭配"),maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=150.dp)) }
                        TextButton(enabled=!busy && (room || current.id.startsWith("custom-")),onClick={notice=null;if(current.id.startsWith("custom-")) editing=current else duplicate()}) { Text("信封工坊") }
                    }
                    notice?.let { Text(it,fontSize=12.sp) }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled=!busy,contentPadding=PaddingValues(horizontal=if(compact)8.dp else 12.dp),onClick={
                            if(current==base) change{it.copy(defaultEnvelopeTheme=current.id)}
                            else if(room) {
                                val pair=current.copy(id="custom-"+UUID.randomUUID(),name=current.name.take(35)+" · 配笺")
                                change{it.copy(defaultEnvelopeTheme=pair.id,customEnvelopeThemes=it.customEnvelopeThemes+pair)}
                                touched=true;selectedId=pair.id;paper=null
                            } else notice="样式已满，请先整理自定义样式"
                        }) { Text(if(compact) "默认" else "设为默认") }
                        if(onPick!=null) Button(enabled=!busy,contentPadding=PaddingValues(horizontal=if(compact)8.dp else 24.dp),onClick={onPick(current);onDismiss()}) { Text(if(compact) "使用" else "本次使用") }
                        Box {
                            TextButton(enabled=!busy,contentPadding=PaddingValues(horizontal=if(compact)8.dp else 12.dp),onClick={more=true}) {Text("更多")}
                            DropdownMenu(expanded=more,onDismissRequest={more=false}) {
                                DropdownMenuItem(enabled=room,text={Text("复制为新样式")},onClick={more=false;duplicate()})
                                DropdownMenuItem(enabled=room,text={Text("导入主题")},onClick={more=false;importing.launch(arrayOf("*/*"))})
                                DropdownMenuItem(text={Text("导出主题（含图片）")},onClick={more=false;sending=current;exporting.launch("Cleos-letter.json")})
                                if(current.id.startsWith("custom-")) {
                                    DropdownMenuItem(text={Text("编辑样式")},onClick={more=false;editing=current;notice=null})
                                    DropdownMenuItem(text={Text("删除样式")},onClick={more=false;change { old->old.copy(customEnvelopeThemes=old.customEnvelopeThemes.filterNot{it.id==current.id},defaultEnvelopeTheme=if(old.defaultEnvelopeTheme==current.id) "ink-white" else old.defaultEnvelopeTheme) };paper=null;selectedId="ink-white"})
                                }
                                DropdownMenuItem(text={Text("恢复默认")},onClick={more=false;change{it.copy(defaultEnvelopeTheme="ink-white",aiEnvelopeChoice=false)};paper=null;selectedId="ink-white"})
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
internal fun ColorField(label:String,color:Long,onValidity:(Boolean)->Unit,onChange:(Long)->Unit) {
    var hex by remember(color) {mutableStateOf("%06X".format(color and 0xFFFFFF))}
    OutlinedTextField(hex,{raw->
        hex=raw.removePrefix("#").take(6)
        onValidity(hex.length==6 && hex.toLongOrNull(16)!=null)
        if(hex.length==6) hex.toLongOrNull(16)?.let {onChange(it or 0xFF000000)}
    },label={Text("$label · HEX")},prefix={Text("#")},singleLine=true,isError=hex.length!=6 || hex.toLongOrNull(16)==null,
        leadingIcon={Box(Modifier.size(22.dp).background(Color(color),RoundedCornerShape(6.dp)).border(.5.dp,MaterialTheme.colorScheme.outline,RoundedCornerShape(6.dp)))},modifier=Modifier.fillMaxWidth())
}

@Composable
internal fun Choice(label:String,options:List<Pair<String,String>>,value:String,onChange:(String)->Unit) {
    Text(label,fontSize=13.sp)
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        options.forEach { (id,name)->FilterChip(selected=id==value,onClick={onChange(id)},label={Text(name)}) }
    }
}
