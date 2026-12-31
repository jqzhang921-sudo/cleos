const buttons=document.querySelectorAll('.tabs button')
const pages=document.querySelectorAll('.story')
buttons.forEach((b,i)=>b.onclick=()=>buttons.forEach((tab,j)=>{
 tab.setAttribute('aria-pressed',String(i===j))
 pages[j].hidden=i!==j
}))
