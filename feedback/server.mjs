import {wishStore,visitor,phases} from './wishes.mjs'
import http from 'node:http'
import {DatabaseSync} from 'node:sqlite'
import {randomUUID} from 'node:crypto'
import {readFileSync,mkdirSync} from 'node:fs'
import {join} from 'node:path'
import {homedir} from 'node:os'

const port=Number(process.env.PORT||43861), adminPort=Number(process.env.ADMIN_PORT||43862)
const dir=process.env.CLEOS_DATA||join(homedir(),'.cleos-feedback')
mkdirSync(dir,{recursive:true,mode:0o700})
const db=new DatabaseSync(join(dir,'inbox.sqlite'))
db.exec("CREATE TABLE IF NOT EXISTS inbox(id TEXT PRIMARY KEY, created TEXT, kind TEXT, area TEXT, body TEXT, device TEXT, status TEXT DEFAULT '待看', nonce TEXT UNIQUE)")
const rates=new Map()
setInterval(()=>rates.clear(),60000).unref()
const categories=['功能许愿','问题反馈','其他建议']
const areas=['聊天','记忆','语音与通话','外观','朋友圈','信件','世界','专注与自律','其他']
const statuses=['待看','已读','计划中','已解决']
const text=(v,n)=>typeof v==='string'&&v.trim().length<=n?v.trim():''
const wishes=wishStore(db,{categories,areas})
function serve(admin){
 const folder=admin?'admin':'public'
 const assets={'/':['text/html',folder+'/index.html'],'/style.css':['text/css','public/style.css'],'/app.js':['text/javascript',folder+'/app.js'],'/mail.svg':['image/svg+xml','public/mail.svg']}
 if(!admin){
  assets['/wall']=assets['/']
  assets['/wall.js']=['text/javascript','public/wall.js']
  assets['/feedback']=assets['/']
  assets['/']=['text/html','site/index.html']
  assets['/home.css']=['text/css','site/home.css']
  assets['/home.js']=['text/javascript','site/home.js']
  assets['/hills.svg']=['image/svg+xml','site/hills.svg']
 }
 return http.createServer({maxHeaderSize:8192,requestTimeout:15000},async(req,res)=>{
  res.setHeader('Content-Security-Policy',"default-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
  res.setHeader('Cache-Control','no-store')
  res.setHeader('X-Content-Type-Options','nosniff')
  res.setHeader('Cross-Origin-Resource-Policy','same-origin')
  const send=(code,data,type='application/json')=>{res.writeHead(code,{'Content-Type':type+'; charset=utf-8'});res.end(typeof data==='string'?data:JSON.stringify(data))}
  try{
   const path=req.url.split('?')[0]
   if(admin&&!['127.0.0.1:'+adminPort,'localhost:'+adminPort].includes(req.headers.host))return send(403,{})
   if(req.method==='GET'){
    if(Object.hasOwn(assets,path)){
     const [type,file]=assets[path]
     return send(200,readFileSync(new URL(file,import.meta.url),'utf8'),type)
    }
    if(path==='/options')return send(200,{categories,areas,statuses,phases})
    if(path==='/wishes')return send(200,wishes.read(admin,admin?'':visitor(req,res,process.env.TRUST_LOCAL_PROXY==='1')))
    if(admin&&path==='/list')return send(200,db.prepare('SELECT id,created,kind,area,body,device,status FROM inbox ORDER BY created DESC').all())
    return send(404,{})
   }
   if(req.method!=='POST'||!(admin?['/status','/wish']:['/submit','/vote']).includes(path))return send(404,{})
   if(req.headers['content-type']!=='application/json'||req.headers['sec-fetch-site']==='cross-site')return send(403,{})
   if(admin&&req.headers.origin!=='http://'+req.headers.host)return send(403,{})
   if(!admin){
    const k=process.env.TRUST_LOCAL_PROXY==='1' && req.socket.remoteAddress==='127.0.0.1' ? req.headers['x-real-ip'] : req.socket.remoteAddress
    const count=(rates.get(k)||0)+1
    rates.set(k,count)
    if(count>30)return send(429,{})
   }
   let raw=''
   req.setEncoding('utf8')
   for await(const chunk of req){raw+=chunk;if(raw.length>8192)return send(413,{})}
   let d
   try{d=JSON.parse(raw)}catch{return send(400,{})}
   if(!d||typeof d!=='object')return send(400,{})
   if(path==='/wish'||path==='/vote'){
    const uid=admin?'':visitor(req,res,process.env.TRUST_LOCAL_PROXY==='1')
    if(uid===null)return send(403,{})
    return send(wishes.write(admin,d,uid),{})
   }
   if(admin){
    if(!statuses.includes(d.status)||!text(d.id,36))return send(400,{})
    return send(db.prepare('UPDATE inbox SET status=? WHERE id=?').run(d.status,d.id).changes?200:404,{})
   }
   const body=text(d.body,1500), device=text(d.device,100)
   if(!categories.includes(d.kind)||!areas.includes(d.area)||!body||!text(d.nonce,64)||d.website||d.device&&!device)return send(400,{})
   const id=randomUUID()
   db.prepare('INSERT INTO inbox(id,created,kind,area,body,device,nonce) VALUES(?,?,?,?,?,?,?) ON CONFLICT(nonce) DO NOTHING').run(id,new Date().toISOString(),d.kind,d.area,body,device,d.nonce)
   const saved=db.prepare('SELECT id FROM inbox WHERE nonce=? AND kind=? AND area=? AND body=? AND device=?').get(d.nonce,d.kind,d.area,body,device)
   if(saved)wishes.sort()
   return saved?send(200,{receipt:saved.id.slice(0,8).toUpperCase()}):send(409,{})
  }catch{send(500,{})}
 })
}
serve(false).listen(port,process.env.HOST||'127.0.0.1')
serve(true).listen(adminPort,'127.0.0.1')



