import test from 'node:test'
import assert from 'node:assert/strict'
import { DatabaseSync } from 'node:sqlite'
import {wishStore} from './wishes.mjs'

test('Private classification, review, votes, archive and manual corrections',()=>{
 const db=new DatabaseSync(':memory:')
 db.exec('CREATE TABLE inbox(id TEXT PRIMARY KEY, body TEXT,kind TEXT)')
 const add=db.prepare("INSERT INTO inbox VALUES(?,?,'功能许愿')")
 add.run('a','私人原信：锁应用，互相画画')
 add.run('b','锁应用')
 const service=wishStore(db,{areas:['专注与自律'],categories:['功能许愿']})
 const admin=()=>service.read(true,'')
 const wall=()=>service.read(false,'browser')
 const save=d=>service.write(true,d,'')
 assert.equal(admin().length,2)
 assert.deepEqual(wall(),[])
 const w=admin()[0]
 assert.equal(w.ids.length,2)
 const edit={...w,visible:true,summary:'公开概述'}
 assert.equal(save(edit),400)
 assert.equal(save({...edit,review:true}),200)
 assert.equal(save({...edit,review:true}),409)
 assert.deepEqual(Object.keys(wall()[0]).sort(),['area','id','kind','phase','summary','title','version','voted','votes'])
 assert.ok(!JSON.stringify(wall()).includes('私人'))
 const vote=want=>service.write(false,{id:w.id,want},'browser')
 vote(true);vote(true)
 assert.equal(wall()[0].votes,1)
 assert.equal(service.read(false,'another')[0].voted,0)
 vote(false)
 assert.equal(wall()[0].votes,0)
 save({mid:'a',id:w.id,attach:false})
 add.run('c','锁应用')
 assert.deepEqual(admin().find(t=>t.id===w.id).ids.sort(),['b','c'])
 assert.equal(save({...edit,visible:false,rev:2}),200)
 assert.equal(vote(true),404)
 assert.equal(wall().length,0)
 assert.equal(db.prepare('SELECT count(*) n FROM inbox').get().n,3)
 db.close()
})
