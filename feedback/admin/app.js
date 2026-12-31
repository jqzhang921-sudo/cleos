const $=id=>document.getElementById(id)
let all=[],shown=[],options,wishes=[],selected=null
function node(tag,text){const el=document.createElement(tag);el.textContent=text;return el}
function render(){
 const q=$('query').value.trim().toLowerCase()
 shown=all.filter(r=>(!$('unassigned').checked||!wishes.some(w=>w.ids.includes(r.id)))&&['kind','area','status'].every(k=>!$(k).value||$(k).value===r[k])&&[r.body,r.device,r.id.slice(0,8)].some(s=>s.toLowerCase().includes(q)))
 const counts={}
 for(const r of shown)counts[r.area]=(counts[r.area]||0)+1
 $('stats').textContent='共 '+all.length+' 封 · 当前 '+shown.length+' 封　'+Object.entries(counts).sort((a,b)=>b[1]-a[1]).map(([k,n])=>k+' '+n).join(' · ')
 $('export').disabled=!shown.length
 $('messages').replaceChildren()
 if(!shown.length)$('messages').append(node('article',all.length?'没有符合条件的来信。':'信箱还是空的，等第一封来信吧。'))
 for(const r of shown){
  const card=node('article',''),top=node('div',''),select=node('select','')
  select.setAttribute('aria-label','处理状态')
  options.statuses.forEach(s=>select.add(new Option(s,s,false,s===r.status)))
  select.onchange=async()=>{
   select.disabled=true
   try{
    const result=await fetch('/status',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:r.id,status:select.value})})
    if(!result.ok)throw Error()
    r.status=select.value;$('error').textContent='';render()
   }catch{select.disabled=false;select.value=r.status;$('error').textContent='保存失败，请刷新后重试。'}
  }
  top.append(node('b',r.kind+' · '+r.area),select)
  card.append(top,node('p',r.body),node('small',[new Date(r.created).toLocaleString('zh-CN'),r.id.slice(0,8).toUpperCase(),r.device].filter(Boolean).join(' · ')))
  const links=node('div','')
  links.className='links'
  const picker=node('select','')
  picker.add(new Option('关联已有愿望…',''))
  for(const w of wishes){
   if(w.ids.includes(r.id)){
    const unlink=node('button',w.title+' ×')
    unlink.title='取消关联，不删除原信'
    unlink.onclick=()=>assign(r.id,w.id,false)
    links.append(unlink)
   }else picker.add(new Option(w.title,w.id))
  }
  picker.onchange=()=>{if(picker.value)assign(r.id,picker.value,true)}
  links.append(picker)
  card.append(links)
  $('messages').append(card)
 }
}
async function refresh(){
 try{
  if(!options){
   options=await (await fetch('/options')).json()
   $('progress').add(new Option('全部阶段',''))
   for(const [id,items] of [['category',options.categories],['domain',options.areas],['phase',options.phases],['progress',options.phases]]){
    items.forEach(s=>$(id).add(new Option(s,s)))
   }
   for(const [id,label,items] of [['kind','全部类型',options.categories],['area','全部功能',options.areas],['status','全部状态',options.statuses]]){
    $(id).add(new Option(label,''));items.forEach(s=>$(id).add(new Option(s,s)));$(id).onchange=render
   }
  }
  const res=await fetch('/list')
  if(!res.ok)throw Error()
  const topics=await fetch('/wishes')
  if(!topics.ok)throw Error()
  all=await res.json();wishes=await topics.json();$('error').textContent='';render();board()
 }catch{$('error').textContent='读取失败，请检查服务后刷新。'}
}
$('query').oninput=render
$('refresh').onclick=refresh
$('export').onclick=()=>{
 const cell=s=>'"'+(/^\s*[=+\-@＝＋－＠]/u.test(s)?"'":"")+s.replaceAll('"','""')+'"'
 const rows=[['编号','时间 UTC','类型','功能','内容','设备和版本','状态'],...shown.map(r=>[r.id.slice(0,8).toUpperCase(),r.created,r.kind,r.area,r.body,r.device,r.status])]
 const a=document.createElement('a')
 a.href=URL.createObjectURL(new Blob(['\ufeff'+rows.map(row=>row.map(cell).join(',')).join('\r\n')],{type:'text/csv;charset=utf-8'}))
 a.download='Cleos-来信.csv';a.click();setTimeout(()=>URL.revokeObjectURL(a.href),30000)
}
function view(id){
 for(const [tab,page] of [['topics','board'],['letters','inbox'],['log','journal']]){
  $(page).hidden=page!==id
  $(tab).setAttribute('aria-pressed',String(page===id))
 }
}
function board(){
 const q=$('find').value.trim().toLowerCase()
 const matches=wishes.filter(w=>(!$('progress').value||w.phase===$('progress').value)&&
  (!$('visibility').value||String(w.visible)===$('visibility').value)&&
  [w.title,w.summary,w.area,w.kind,w.version].join(' ').toLowerCase().includes(q))
 const linked=new Set(wishes.flatMap(w=>w.ids))
 $('overview').textContent=all.length+' 封来信 · '+(all.length-linked.size)+' 封未归类 · '+matches.length+' 项愿望 · '+wishes.filter(w=>w.visible).length+' 项公开'
 $('cards').replaceChildren()
 for(const w of matches){
  const card=node('article',''),head=node('div',''),button=node('button','编辑与审核')
  button.onclick=()=>editWish(w)
  head.append(node('b',w.title),button)
  const detail=node('details','')
  detail.append(node('summary',w.ids.length+' 封相关来信 · '+w.votes+' 票支持'))
  for(const r of all.filter(r=>w.ids.includes(r.id))){
   const detach=node('button','移出此愿望')
   detach.onclick=()=>assign(r.id,w.id,false)
   detail.append(node('p',r.body),node('small',r.id.slice(0,8)+' · '+r.kind+'　'),detach)
  }
  card.append(head,node('small',[w.area,w.kind,w.phase,w.version,w.visible?'已公开':'仅后台'].filter(Boolean).join(' · ')),node('p',w.summary),detail)
  $('cards').append(card)
 }
 if(!matches.length)$('cards').append(node('article','暂无匹配的愿望。可先新建愿望，再从原始来信中关联。'))
 const byVersion=new Map()
 for(const w of wishes.filter(w=>w.visible&&w.phase==='已完成')){
  const key=w.version||'尚未标记版本'
  if(!byVersion.has(key))byVersion.set(key,[])
  byVersion.get(key).push('• '+w.title+'　'+w.summary)
 }
 $('notes').textContent=[...byVersion].sort(([a],[b])=>b.localeCompare(a,'zh',{numeric:true})).map(([v,items])=>'Cleos '+v+'\n'+items.join('\n')).join('\n\n')||'还没有已公开的完成项。'
 $('copy').disabled=!byVersion.size
}
async function post(d){
 const r=await fetch('/wish',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(d)})
 if(!r.ok)throw Error(r.status===409?'标题已存在或内容已更新，请刷新后重试。':'保存失败，请检查字段或连接。')
}
async function assign(mid,id,attach){
 try{await post({id,mid,attach});await refresh()}catch(e){$('error').textContent=e.message;render()}
}
function editWish(w){
 selected=w
 for(const k of ['title','summary','phase','version'])$(k).value=w[k]||''
 $('category').value=w.kind;$('domain').value=w.area;$('visible').checked=!!w.visible
 $('issue').textContent='';$('editor').showModal()
}
$('topicForm').onsubmit=async e=>{
 e.preventDefault()
 const visible=$('visible').checked
 if(visible&&!$('summary').value.trim()){$('issue').textContent='请先填写匿名概述。';return}
 if(visible&&!confirm('确认公开以下内容？\n'+$('title').value+'\n'+$('summary').value+'\n'+$('version').value))return
 e.submitter.disabled=true
 try{
  await post({id:selected.id,rev:selected.rev,title:$('title').value,summary:$('summary').value,area:$('domain').value,kind:$('category').value,phase:$('phase').value,version:$('version').value,visible,review:visible})
  $('editor').close();await refresh()
 }catch(e){$('issue').textContent=e.message}finally{e.submitter.disabled=false}
}
$('cancel').onclick=()=>$('editor').close()
$('new').onclick=()=>editWish({id:'',rev:0,phase:'待评估',area:'其他',kind:'功能许愿'})
$('copy').onclick=async()=>{try{await navigator.clipboard.writeText($('notes').textContent);$('copy').textContent='已复制'}catch{$('error').textContent='请手动选中下方文字复制。'}}
$('unassigned').onchange=render
$('find').oninput=$('progress').onchange=$('visibility').onchange=board
$('sync').onclick=refresh
$('topics').onclick=()=>view('board')
$('letters').onclick=()=>view('inbox')
$('log').onclick=()=>view('journal')
view('board')
refresh()
