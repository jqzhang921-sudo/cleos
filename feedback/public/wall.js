const $=id=>document.getElementById(id)
function el(tag,text){const e=document.createElement(tag);e.textContent=text;return e}
let items=[],phase='全部'
async function vote(w,button){
 button.disabled=true
 $('wallError').textContent=''
 try{
  const r=await fetch('/vote',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id:w.id,want:!w.voted})})
  if(!r.ok)throw Error(r.status===429?'点得有点快，稍后再试。':r.status===403?'请允许 Cookie 后刷新页面。':'投票未保存，请刷新后再试。')
  await load()
 }catch(e){$('wallError').textContent=e.message;button.disabled=false}
}
function show(){
 const q=$('search').value.trim().toLowerCase()
 $('wall').replaceChildren()
 for(const tab of $('tabs').children)tab.setAttribute('aria-pressed',String(tab.textContent===phase))
 for(const w of items){
  if(phase!=='全部'&&w.phase!==phase||$('order').value==='mine'&&!w.voted||![w.title,w.summary,w.area,w.version].join(' ').toLowerCase().includes(q))continue
  const card=el('article',''),top=el('div',''),foot=el('div','')
  const done=w.phase==='已完成'
  const badge=el('span',done?'心愿达成':w.phase)
  badge.className=done?'stamp':'badge'
  top.append(el('small',w.area+'　/　'+w.kind),badge)
  const button=el('button',w.voted?'♥ 已支持 · 撤回':'♡ 我也想要')
  button.setAttribute('aria-pressed',String(!!w.voted))
  button.onclick=()=>vote(w,button)
  foot.append(el('small',w.votes+' 票支持'+(w.version?'　·　'+w.version:'')),button)
  card.append(top,el('h2',w.title),el('p',w.summary),foot)
  $('wall').append(card)
 }
 if(!$('wall').childElementCount){
  const empty=el('article',items.length?'这里还没有匹配的心愿。':'第一批心愿正在整理中。')
  const a=el('a','去写信 →');a.href='/feedback';empty.append(a);$('wall').append(empty)
 }
}
async function load(){
 const res=await fetch('/wishes')
 if(!res.ok)throw Error('读取失败，请刷新重试。')
 items=await res.json();show()
}
for(const name of ['全部','待评估','计划中','开发中','已完成']){
 const tab=el('button',name)
 tab.onclick=()=>{phase=name;show()}
 $('tabs').append(tab)
}
$('search').oninput=$('order').onchange=show
let loaded=false
function selectPage(){
 const browsing=location.pathname==='/wall'
 $('browse').hidden=!browsing
 $('write').hidden=browsing
 document.title=browsing?'Cleos · 许愿墙':'Cleos · 回音信箱'
 for(const link of document.querySelectorAll('.switcher a')){
  if(link.pathname===location.pathname)link.setAttribute('aria-current','page')
  else link.removeAttribute('aria-current')
 }
 if(browsing&&!loaded){
  loaded=true
  load().catch(()=>{loaded=false;$('wall').textContent='暂时没能读取心愿，请稍后刷新。'})
 }
}
document.querySelector('.mailbox').addEventListener('click',e=>{
 const link=e.target.closest('a[href="/wall"],a[href="/feedback"]')
 if(!link||e.button!==0||e.metaKey||e.ctrlKey||e.shiftKey||e.altKey)return
 e.preventDefault()
 if(location.pathname!==link.pathname)history.pushState(null,'',link.pathname)
 selectPage()
 window.scrollTo(0,0)
})
window.addEventListener('popstate',selectPage)
selectPage()
