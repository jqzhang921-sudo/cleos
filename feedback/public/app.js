const $=id=>document.getElementById(id)
const prompts=[['你最希望增加什么？','比如，我希望可以同时监督几个应用，这样专注时就不用只选一个了。'],['遇到了什么问题？','在哪个页面？做了什么操作？实际发生了什么，你原本希望看到什么？'],['有什么想告诉我们？','哪里用着舒服，哪里还可以改进？随便聊聊吧。']]
const icons=['M12 3Q13 11 21 12Q13 13 12 21Q11 13 3 12Q11 11 12 3Z M19 2V7 M16.5 4.5H21.5','M12 3A9 9 0 1 0 12.01 3 M12 7V13 M12 16V17','M4 4H20V17H10L4 21Z M8 9H16 M8 13H13']
function radios(id,items){
 items.forEach((word,i)=>{
  const label=document.createElement('label'),input=document.createElement('input')
  input.type='radio';input.name=id;input.required=true;input.value=word;input.defaultChecked=id==='types'&&i===0
  label.append(input)
  if(id==='types'){
   const icon=document.createElementNS('http://www.w3.org/2000/svg','svg')
   icon.setAttribute('viewBox','0 0 24 24')
   const p=document.createElementNS(icon.namespaceURI,'path');p.setAttribute('d',icons[i]);icon.append(p);label.append(icon)
   input.onchange=()=>change(i)
  }
  label.append(word);$(id).append(label)
 })
}
function change(i){$('prompt').textContent=prompts[i][0];$('body').placeholder=prompts[i][1];$('extra').hidden=i!==1}
function reset(){ $('letter').reset();change(0);$('count').textContent='0 / 1500';$('error').textContent=''}
$('body').oninput=()=>{$('count').textContent=$('body').value.length+' / 1500';$('body').setCustomValidity('')}
fetch('/options').then(r=>r.json()).then(o=>{radios('types',o.categories);radios('areas',o.areas);change(0);$('send').disabled=false}).catch(()=>$('error').textContent='信箱暂时未连接，请刷新重试。')
let last='',nonce
$('letter').onsubmit=async e=>{
 e.preventDefault()
 if(!$('body').value.trim()){$('body').setCustomValidity('写点内容再寄出吧');$('body').reportValidity();return}
 const data=new FormData(e.target)
 const d={kind:data.get('types'),area:data.get('areas'),body:$('body').value.trim(),device:$('extra').hidden?'':$('device').value.trim(),website:$('website').value}
 if(last!==JSON.stringify(d)){last=JSON.stringify(d);nonce=Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-')}
 $('send').disabled=true;$('error').textContent='';$('letter').inert=true
 try{
  const r=await fetch('/submit',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({...d,nonce}),signal:AbortSignal.timeout(15000)})
  if(!r.ok)throw Error(r.status)
  const result=await r.json()
  if(!result.receipt)throw Error()
  $('letter').hidden=true;$('done').hidden=false;$('receipt').textContent='来信编号 · '+result.receipt
  last='';reset();if(!$('write').hidden)window.scrollTo(0,0)
 }catch(err){$('error').textContent=err.message==='429'?'来信有点多，请稍等一分钟再试。':'暂时没能确认投递，请保留本页，稍后重试。'}
 finally{$('send').disabled=false;$('letter').inert=false}
}
$('again').onclick=()=>{$('letter').hidden=false;$('done').hidden=true}


