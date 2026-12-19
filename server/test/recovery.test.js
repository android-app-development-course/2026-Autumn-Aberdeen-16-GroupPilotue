import test from 'node:test'
import assert from 'node:assert/strict'
import { fixture } from './support.js'

test('启动恢复中断的解析任务、迁移可重复，原件和人工证据保留',async t => {
  const f = await fixture(t)
  const { a,b,p } = await f.group()
  const file = await a.upload(p.id,'notes.txt','Hi\n你好')
  const path = '/materials/'+file.id
  assert.equal((await b.job(file.jobId)).status,'completed')
  await a.post(path+'/evidence',{ paragraph:2,text:'人工核对' })
  const retry = await b.post(path+'/reparse')
  f.db.run("UPDATE jobs SET status='running',progress=10 WHERE id=?",retry.jobId)
  await f.restart()
  const done = await b.job(retry.jobId)
  assert.equal(done.status,'completed')
  const anchors = (await b.get(path+'/evidence')).anchors
  assert.equal(anchors.length,3)
  assert.equal(anchors.filter(e => e.authorId===a.id).length,1)
  assert.equal(anchors.filter(e => e.jobId===retry.jobId).length,2)
  assert.deepEqual(f.db.all('PRAGMA foreign_key_check'),[])
  assert.equal(f.db.get('PRAGMA integrity_check').integrity_check,'ok')
})

test('过期计划不能替换新版本，未确认的变更可撤回',async t => {
  const f = await fixture(t)
  const { a,b,url,draft } = await f.group()
  const item = await a.post(url+'/items',draft)
  const proposal = await b.post(url+'/plan-proposals',{
    reason:'调整份额',changes:[{ itemId:item.id,patch:{ shares:{ [b.id]:100 } } }]
  })
  const confirm = '/plan-proposals/'+proposal.id+'/confirm'
  await b.post(confirm,{ approve:true })
  await a.post(url+'/items',draft)
  await a.post(confirm,{ approve:true },409)
  assert.equal((await b.post(confirm,{ cancel:true })).status,'cancelled')
  assert.deepEqual((await a.get('/items/'+item.id)).shares,draft.shares)
  assert.equal((await a.get(url+'/plans')).length,2)
})
