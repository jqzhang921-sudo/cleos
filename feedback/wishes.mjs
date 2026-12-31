import {randomUUID,createHash} from 'node:crypto'

const rules=[
 ['listen','一起听歌的音乐展示台','聊天',/一起听|音乐展示|听音乐/],
 ['icons','自定义应用图标','外观',/更换图标|应用图标/],
 ['wallet','转账、购物和虚拟卡包','其他',/购物|转账|卡包|亲密付/],
 ['watch','和 TA 一起看视频','世界',/一起.{0,5}(视频|电影)/],
 ['limit','连续工具调用次数可调','聊天',/工具.{0,14}(次数|上限|太多)|太多工具/],
 ['privacy','聊天锁','聊天',/聊天锁/],
 ['time','世界时差与消息时间','世界',/时差|时间小图标/],
 ['group','群成员自由接话','聊天',/群聊.{0,24}(自由|轮着)/],
 ['focus','应用监督与专注','专注与自律',/锁应用|锁软件|应用锁|shizuku/i],
 ['video','视频分享与理解','聊天',/发送视频|发视频|分享视频|可以看视频/],
 ['initiative','主动联系与连续消息','聊天',/主动.{0,9}(消息|信息|语音|电话|两轮)|发了两轮/],
 ['camera','聊天里直接拍照','聊天',/拍照|相机/],
 ['overlay','屏幕陪伴与悬浮互动','专注与自律',/悬浮|看到.{0,6}屏幕/],
 ['lore','世界书分组与人物设定','记忆',/世界书/],
 ['letters','信件按收发分类','信件',/信.{0,6}分开/],
 ['pat','拍一拍的连续回应','聊天',/拍一拍/],
 ['short','群聊回复过长','聊天',/群聊.{0,80}(好长|很长|短句|太长)/,'问题反馈'],
 ['themes','壁纸、主题与装饰','外观',/壁纸|好看主题|小装饰/],
 ['holiday','节日来信','信件',/节日.{0,12}(写信|祝福)/],
 ['notification','经授权读取通知','其他',/读消息|读弹窗|读取通知/],
 ['search','搜索返回时保留位置','聊天',/搜索.{0,16}(跳回|退出|返回)|退出.{0,10}搜索/,'问题反馈'],
 ['file','发送文件','聊天',/发文件|文件功能/],
 ['terminal','文件工作区与终端','其他',/工作区|终端/],
 ['voice','语音输入或转写失败','语音与通话',/语音.{0,18}(不进去|重试|失败|不出|不了)/,'问题反馈'],
 ['avatar','头像形状、昵称和备注','外观',/头像框|头像形状|昵称.{0,5}备注/],
 ['draw','互寄手绘涂鸦','聊天',/画画|涂鸦/],
 ['pet','和 TA 一起养宠物','世界',/宠物/],
 ['phone','TA 的虚拟手机','世界',/查他手机|查岗|虚拟手机/],
 ['friends','联系人与会话列表','聊天',/找朋友|联系人列表|定制V/],
]
export const phases=['待评估','计划中','开发中','已完成']
export function wishStore(db,options){
 db.exec(`
 PRAGMA foreign_keys=ON;
 CREATE TABLE IF NOT EXISTS wish(
 id TEXT PRIMARY KEY,title TEXT NOT NULL UNIQUE,summary TEXT NOT NULL DEFAULT '',
 area TEXT NOT NULL,kind TEXT NOT NULL,phase TEXT NOT NULL DEFAULT '待评估',
 version TEXT NOT NULL DEFAULT '',visible INTEGER NOT NULL DEFAULT 0,rev INTEGER NOT NULL DEFAULT 1);
 CREATE TABLE IF NOT EXISTS source(wid TEXT REFERENCES wish(id),mid TEXT REFERENCES inbox(id),PRIMARY KEY(wid,mid));
 CREATE TABLE IF NOT EXISTS sorted(mid TEXT PRIMARY KEY REFERENCES inbox(id));
 CREATE TABLE IF NOT EXISTS vote(wid TEXT REFERENCES wish(id),visitor TEXT,PRIMARY KEY(wid,visitor));`)
 function transaction(fn){
  db.exec('BEGIN IMMEDIATE')
  try{const value=fn();db.exec('COMMIT');return value}
  catch(e){db.exec('ROLLBACK');throw e}
 }
 const link=db.prepare('INSERT OR IGNORE INTO source VALUES(?,?)')
 function sort(){
  transaction(()=>{
   for(const m of db.prepare('SELECT id,body,kind FROM inbox WHERE id NOT IN (SELECT mid FROM sorted)').all()){
    for(const [id,title,area,match,kind] of rules){
     if(!match.test(m.body))continue
     db.prepare('INSERT OR IGNORE INTO wish(id,title,area,kind) VALUES(?,?,?,?)').run(id,title,area,kind||m.kind)
     const row=db.prepare('SELECT id FROM wish WHERE id=? OR title=? ORDER BY id=? DESC LIMIT 1').get(id,title,id)
     link.run(row.id,m.id)
    }
    db.prepare('INSERT INTO sorted VALUES(?)').run(m.id)
   }
  })
 }
 sort()
 const counts='(SELECT count(*) FROM vote WHERE wid=w.id) AS votes'
 function read(admin,visitor){
  if(admin){
   sort()
   const wishes=db.prepare('SELECT w.*,'+counts+' FROM wish w').all()
   const map=new Map(wishes.map(w=>[w.id,{...w,ids:[]}]))
   for(const r of db.prepare('SELECT * FROM source').all())map.get(r.wid).ids.push(r.mid)
   return [...map.values()].sort((a,b)=>b.ids.length-a.ids.length||b.votes-a.votes)
  }
  return db.prepare('SELECT id,title,summary,area,kind,phase,version,'+counts+', EXISTS(SELECT 1 FROM vote WHERE wid=w.id AND visitor=?) AS voted FROM wish w WHERE visible=1 ORDER BY votes DESC,w.rowid DESC').all(visitor)
 }
 function write(admin,d,visitor){
  const id=d.id
  if(typeof id!=='string')return 400
  if(!admin){
   if(typeof d.want!=='boolean')return 400
   if(!db.prepare('SELECT 1 FROM wish WHERE visible=1 AND id=?').get(id))return 404
   db.prepare(d.want?'INSERT OR IGNORE INTO vote VALUES(?,?)':'DELETE FROM vote WHERE wid=? AND visitor=?').run(id,visitor)
   return 200
  }
  if(d.attach!==undefined){
   if(typeof d.mid!=='string'||typeof d.attach!=='boolean'||!db.prepare('SELECT 1 FROM inbox WHERE id=?').get(d.mid))return 400
   if(!db.prepare('SELECT 1 FROM wish WHERE id=?').get(id))return 404
   if(d.attach)link.run(id,d.mid)
   else db.prepare('DELETE FROM source WHERE wid=? AND mid=?').run(id,d.mid)
   return 200
  }
  if(!options.categories.includes(d.kind)||!options.areas.includes(d.area)||!phases.includes(d.phase)||
     typeof d.visible!=='boolean'||typeof d.title!=='string'||!d.title.trim()||d.title.length>50||
     typeof d.summary!=='string'||d.summary.length>240||typeof d.version!=='string'||d.version.length>30||
     (d.visible&&(!d.summary.trim()||d.review!==true))||!Number.isInteger(d.rev))return 400
  if(db.prepare('SELECT 1 FROM wish WHERE title=? AND id<>?').get(d.title.trim(),id))return 409
  const fields=[d.title.trim(),d.summary.trim(),d.area,d.kind,d.phase,d.version.trim(),Number(d.visible)]
  if(!id){
   db.prepare('INSERT INTO wish(title,summary,area,kind,phase,version,visible,id) VALUES(?,?,?,?,?,?,?,?)').run(...fields,randomUUID())
   return 200
  }
  return db.prepare('UPDATE wish SET title=?,summary=?,area=?,kind=?,phase=?,version=?,visible=?,rev=rev+1 WHERE id=? AND rev=?').run(...fields,id,d.rev).changes?200:409
 }
 return {read,write,sort}
}
export function visitor(req,res,secure){
 const key=secure?'__Host-cleos':'cleosVote'
 let token=(req.headers.cookie||'').split(';').map(x=>x.trim()).find(x=>x.startsWith(key+'='))?.slice(key.length+1)
 if(!/^[a-f0-9-]{36}$/.test(token||'')){
  if(req.method!=='GET')return null
  token=randomUUID()
  res.setHeader('Set-Cookie',key+'='+token+'; Path=/; HttpOnly; SameSite=Lax; Max-Age=31536000'+(secure?'; Secure':''))
 }
 return createHash('sha256').update(token).digest('hex')
}
