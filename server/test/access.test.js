import test from 'node:test'
import assert from 'node:assert/strict'
import { fixture } from './support.js'

test('角色授权、归档锁、邀请审批、过期和撤销、成员离组',async t => {
  const f = await fixture(t)
  const { a,b,url,p,draft } = await f.group(true)
  const third = await f.account('third')
  const members = url+'/members/'
  await b.patch(members+a.id,{ role:'member' },403)
  await a.patch(members+b.id,{ role:'admin' })
  const first = await b.post(url+'/invitations',{ account:'third' })
  assert.equal((await third.get('/invitations'))[0].id,first.id)
  assert.equal((await a.get(url+'/invitations')).find(row=>row.id===first.id).account,'third')
  await third.delete('/invitations/'+first.id)
  await third.post(url+'/join',{ code:first.code },409)
  const inv = await b.post(url+'/invitations',{ hours:1 })
  const req = await third.post(url+'/join',{ code:inv.code })
  const pending = (await third.get('/me/joins'))[0]
  assert.equal(pending.name,p.name)
  assert.equal(pending.status,'pending')
  await third.get(url,403)
  f.db.run('UPDATE invitations SET expiresAt=0 WHERE id=?',inv.id)
  assert.equal((await third.get('/me/joins'))[0].status,'expired')
  assert.equal((await a.get(url+'/joins')).find(row=>row.id===req.id).status,'expired')
  await b.post('/joins/'+req.id+'/decision',{ approve:true },409)
  const next = await b.post(url+'/invitations',{ maxUses:1 })
  assert.equal((await third.post('/invitations/resolve',{ code:next.code })).projectId,p.id)
  const r = await third.post(url+'/join',{ code:next.code })
  await a.post('/joins/'+r.id+'/decision',{ approve:true })
  assert.equal((await third.get('/me/joins'))[0].status,'approved')
  await third.post('/invitations/resolve',{ code:next.code },409)
  await b.delete(members+a.id,403)
  await a.patch(url,{ archived:true })
  await b.post(url+'/items',draft,409)
  await b.patch(url,{ archived:false },403)
  await a.patch(url,{ archived:false })
  await third.post(url+'/leave')
  await third.get(url,403)
  await a.post(url+'/leave',{},403)
})

test('并发确认只有一个生效，重复文件换名、跨工作项和跨项目均不能多计分',async t => {
  const f = await fixture(t)
  const { a,b,url,p,draft } = await f.group()
  const first = await a.post(url+'/items',draft)
  const second = await a.post(url+'/items',draft)
  const file = await b.upload(p.id,'file.txt','result')
  const s = await b.post('/items/'+first.id+'/submissions',{ fileId:file.id })
  const path = '/submissions/'+s.id+'/confirm'
  const review = () => a.post(path,{ accepted:100 })
  const outcomes = await Promise.allSettled([review(),review()])
  assert.equal(outcomes.filter(o => o.status==='fulfilled').length,1)
  assert.match(outcomes.find(o=>o.status==='rejected').reason.message,/已验收/)
  const copy = await a.upload(p.id,'copy.txt','result')
  const submit = '/items/'+second.id+'/submissions'
  await b.post(submit,{ fileId:copy.id },409)
  const other = await a.post('/projects',{ courseId:p.courseId,name:'另一个项目' })
  const privateFile = await a.upload(other.id,'private.txt','private')
  await b.post(submit,{ fileId:privateFile.id },403)
  await b.get('/materials/'+privateFile.id+'/evidence',403)
  await b.upload(p.id,'new.txt','cross-project',privateFile.id,403)
  assert.equal((await a.get(url+'/settlement')).total,10)
})

test('任务细则与实际进度独立于验收分，正式调整需所有相关人确认',async t => {
  const f = await fixture(t)
  const { a,b,url,draft } = await f.group()
  const task = await a.post(url+'/items',draft)
  const path = '/items/'+task.id
  const ch = await b.post(path+'/checkpoints',{ title:'报告',target:4,unit:'页' })
  const progress = { checkpointId:ch.id,version:ch.version,achieved:2,note:'草稿' }
  await a.post(path+'/progress',progress,403)
  const changed = await b.post(path+'/progress',progress)
  assert.equal(changed.checkpoints[0].achieved,2)
  await b.post(path+'/progress',progress,409)
  await b.patch(path,{ version:task.version,stage:'todo' },409)
  await b.patch(path,{ version:changed.version,ownerId:a.id },400)
  assert.equal((await a.get(path+'/progress'))[0].note,'草稿')
  assert.equal((await a.get(url+'/settlement')).total,0)
  const plan = await b.post(url+'/plan-proposals',{
    reason:'交接',changes:[{ itemId:task.id,patch:{ ownerId:a.id,shares:{ [a.id]:100 } } }]
  })
  const vote = '/plan-proposals/'+plan.id+'/confirm'
  await b.post(vote,{ approve:true })
  assert.equal((await a.get(path)).ownerId,b.id)
  await a.post(vote,{ approve:true })
  assert.equal((await a.get(path)).ownerId,a.id)
  await b.post(path+'/submissions',{ text:'late' },403)
})
