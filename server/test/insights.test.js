import test from 'node:test'
import assert from 'node:assert/strict'
import { setTimeout as delay } from 'node:timers/promises'
import { fixture } from './support.js'
import { simulated } from './ai-sample.js'
import { forecast } from '../src/risks.js'
import { hour } from '../src/core.js'

async function finished(client, path, read, expected='completed') {
  for (let i=0;i<200;i++) {
    const state=await client.get(path)
    const job=read(state)
    if (job && ['completed','failed'].includes(job.status)) {
      assert.equal(job.status,expected,job.error)
      return state
    }
    await delay(25)
  }
  throw Error('insight timeout')
}

// Real providers may echo harmless extra metadata. Validators must keep only verified fields.
function withNoise(request, raw) {
  const add = value => value && typeof value === 'object' && !Array.isArray(value)
    ? { ...value, providerMeta: 'ignored' } : value
  const system = request.system
  if (system.includes('成果版本审阅助手')) {
    return { ...add(raw), changes: raw.changes.map(change => ({
      ...add(change), before: add(change.before), after: add(change.after)
    })) }
  }
  if (system.includes('贡献分析助手')) {
    return { ...add(raw), members: raw.members.map(add), tasks: raw.tasks.map(add) }
  }
  if (system.includes('风险解释助手')) {
    return { ...add(raw), items: raw.items.map(add) }
  }
  if (system.includes('动态分工助手')) {
    return { ...add(raw), tasks: raw.tasks.map(add) }
  }
  return raw
}

test('延期预测、风险预警去重与 AI 解释、动态调整提案双人确认',async t=>{
  const tasks=[]
  const provider={...simulated,async generate(request){tasks.push(request.input);return withNoise(request,await simulated.generate(request))}}
  const f=await fixture(t,provider)
  const {a,b,p,url,draft}=await f.group()
  const now=Date.now()
  const first=await a.post(url+'/items',{...draft,dueAt:now-2*24*hour})
  const second=await a.post(url+'/items',{...draft,dueAt:now+5*24*hour,dependencies:[first.id]})
  const state=await a.get(url+'/risks')
  assert.equal(state.risks.length,2)
  const critical=state.risks.find(r=>r.itemId===first.id)
  const downstream=state.risks.find(r=>r.itemId===second.id)
  assert.equal(critical.severity,'high')
  assert.ok(critical.basis.some(line=>line.includes('已超过截止时间')))
  assert.equal(downstream.severity,'medium')
  assert.ok(downstream.basis.some(line=>line.includes('存在延期风险')))
  assert.ok(downstream.paths.some(path=>path.includes(first.id)))
  assert.ok(state.risks.every(r=>r.riskId && r.fingerprint))
  assert.equal(state.configured,true)
  const notices=(await b.get('/notifications')).filter(n=>n.kind==='risk')
  assert.equal(notices.length,2)
  await a.get(url+'/risks')
  assert.equal((await b.get('/notifications')).filter(n=>n.kind==='risk').length,2)
  const explain='/projects/'+p.id+'/risks/explain'
  await a.post(explain,{consent:true,stamp:'old'},409)
  await a.post(explain,{stamp:state.stamp},400)
  const started=await a.post(explain,{consent:true,stamp:state.stamp})
  assert.equal(started.status,'queued')
  const analyzed=await finished(a,url+'/risks',s=>s.explanationJob)
  assert.equal(analyzed.explanation.stale,false)
  assert.equal(analyzed.explanation.result.items.length,2)
  assert.ok(analyzed.explanation.result.items.some(item=>item.itemId===first.id))
  assert.equal(tasks[0].risks.length,2)
  const adjust='/projects/'+p.id+'/adjustment-drafts'
  const draftStart=await a.post(adjust,{consent:true,stamp:analyzed.stamp})
  assert.equal(draftStart.status,'queued')
  const adjusted=await finished(a,url+'/risks',s=>s.adjustmentJob)
  const draftBody=adjusted.adjustment.result
  assert.equal(adjusted.adjustment.stale,false)
  assert.equal(draftBody.tasks[0].itemId,first.id)
  assert.equal(draftBody.changes[0].patch.ownerId,a.id)
  assert.ok(tasks[1].people.every(person=>!JSON.stringify(person).includes(a.id)))
  const proposal=await a.post('/adjustment-drafts/'+adjusted.adjustment.id+'/propose')
  await a.post('/adjustment-drafts/'+adjusted.adjustment.id+'/propose',{},409)
  assert.equal(proposal.kind,'plan')
  assert.equal(proposal.status,'pending')
  await b.post('/adjustment-drafts/'+adjusted.adjustment.id+'/propose',{},403)
  await a.post('/plan-proposals/'+proposal.id+'/confirm',{approve:true})
  const approved=await b.post('/plan-proposals/'+proposal.id+'/confirm',{approve:true})
  assert.equal(approved.status,'approved')
  const rows=await a.get(url+'/items')
  const moved=rows.find(row=>row.id===first.id)
  assert.equal(moved.ownerId,a.id)
  assert.deepEqual(moved.shares,{[a.id]:50,[b.id]:50})
  await a.post(adjust,{consent:true,stamp:adjusted.stamp},409)
  const after=await a.get(url+'/risks')
  assert.equal(after.explanation.stale,true)
  assert.equal(after.adjustment.stale,true)
  assert.equal(forecast(f.db,p.id,now).risks.length,2)
  // 归档后仍可读预测，但不再生成新提示
  await a.patch(url,{archived:true})
  const archived=await a.get(url+'/risks')
  assert.equal(archived.archived,true)
  assert.equal(archived.risks.length,2)
  await a.post(adjust,{consent:true,stamp:archived.stamp},409)
})

test('多版本成果对比、逐字引文定位、不可比状态与证据变化陈旧',async t=>{
  const sends=[]
  const provider={...simulated,async generate(request){sends.push(request.input);return withNoise(request,await simulated.generate(request))}}
  const f=await fixture(t,provider)
  const {a,b,p,url}=await f.group()
  const outsider=await f.account('outsider')
  const v1=await a.upload(p.id,'report.txt','第一版原型与报告，缺少测试总结。\n')
  assert.equal((await a.job(v1.jobId)).status,'completed')
  const v2=await a.upload(p.id,'report.txt','第二版原型与报告，新增测试结果与总结。\n',v1.id)
  assert.equal((await a.job(v2.jobId)).status,'completed')
  const path='/materials/'+v2.id+'/compare'
  assert.equal((await a.get(path)).canCompare,true)
  await outsider.get(path,403)
  const initial=await a.get(path)
  assert.equal(initial.previous.id,v1.id)
  assert.equal(initial.current.id,v2.id)
  assert.equal(initial.versions.length,2)
  assert.equal(initial.result,null)
  assert.equal((await a.get('/materials/'+v1.id+'/compare')).canCompare,false)
  await a.post(path,{previousId:v2.id,consent:true,stamp:initial.stamp},400)
  const other=await a.upload(p.id,'other.txt','另一份材料。')
  await a.job(other.jobId)
  await a.get(path+'?previousId='+other.id,400)
  await a.post(path,{consent:true,stamp:'old'},409)
  await a.post(path,{stamp:initial.stamp},400)
  const started=await a.post(path,{previousId:v1.id,consent:true,stamp:initial.stamp})
  assert.equal(started.status,'queued')
  const state=await finished(a,path,s=>s.job)
  assert.equal(state.result.stale,false)
  assert.deepEqual(state.result.result.counts,{added:1,resolved:1,still_missing:1})
  const [added,resolved,missing]=state.result.result.changes
  assert.equal(added.status,'added')
  assert.equal(added.after.fileId,v2.id)
  assert.equal(added.after.version,2)
  const anchors=(await a.get('/materials/'+v2.id+'/evidence')).anchors
  assert.ok(anchors.some(anchor=>anchor.id===added.after.anchorId && anchor.text.includes(added.after.quote)))
  assert.equal(resolved.before.fileId,v1.id)
  assert.equal(resolved.after.fileId,v2.id)
  assert.equal(missing.before,null)
  assert.equal(missing.after,null)
  assert.equal(sends[0].previous.version,1)
  assert.equal(sends[0].current.version,2)
  await a.post('/materials/'+v2.id+'/evidence',{paragraph:2,text:'新增人工补充说明'})
  const stale=await a.get(path)
  assert.equal(stale.result.stale,true)
  assert.equal((await b.get('/materials/'+v2.id+'/evidence')).anchors.some(x=>x.text==='新增人工补充说明'),true)
})

test('AI 贡献分析只用代号、报告快照不可变且支持完整性与权限校验',async t=>{
  const sends=[]
  const provider={...simulated,async generate(request){sends.push(request.input);return withNoise(request,await simulated.generate(request))}}
  const f=await fixture(t,provider)
  const {a,b,p,url,draft}=await f.group()
  const outsider=await f.account('outsider')
  const contribution='/projects/'+p.id+'/contribution'
  const empty=await a.get(contribution)
  assert.equal(empty.report.total,0)
  assert.ok(empty.report.members.every(member=>member.percent===null))
  assert.equal(empty.report.verification.ok,true)
  assert.equal(empty.explanation,null)
  const item=await a.post(url+'/items',{...draft,title:'确定分工'})
  const file=await b.upload(p.id,'交付.txt','确定分工的交付记录')
  assert.equal((await a.job(file.jobId)).status,'completed')
  const submission=await b.post('/items/'+item.id+'/submissions',{fileId:file.id})
  const pending=await a.get(contribution)
  assert.equal(pending.report.total,0)
  assert.ok(pending.report.members.every(member=>member.percent===null))
  await a.post('/submissions/'+submission.id+'/confirm',{accepted:100})
  const partial=await a.get(contribution)
  assert.equal(partial.report.total,10)
  assert.equal(partial.report.members.find(member=>member.userId===a.id).score,7.5)
  assert.equal(partial.report.members.find(member=>member.userId===b.id).percent,25)
  const extra=await a.post(url+'/items',{...draft,title:'待验收项',points:5})
  const pendingExtra=await b.post('/items/'+extra.id+'/submissions',{text:'待验收成果'})
  const withPending=await a.get(contribution)
  assert.equal(withPending.report.total,10)
  assert.equal(withPending.report.verification.ok,true)
  assert.equal(withPending.explainable,true)
  const explain='/projects/'+p.id+'/contribution/explain'
  await a.post(explain,{consent:true,stamp:'old'},409)
  await a.post(explain,{stamp:withPending.stamp},400)
  await a.post(explain,{consent:true,stamp:withPending.stamp})
  const explained=await finished(a,contribution,state=>state.explanationJob)
  assert.equal(explained.explanation.stale,false)
  assert.equal(explained.explanation.result.summary,'贡献分析基于当前已确认记录')
  assert.equal(explained.explanation.result.members.length,2)
  assert.ok(explained.explanation.result.members.every(member=>member.memberId && ['M1','M2'].includes(member.member)))
  assert.deepEqual([...new Set(explained.explanation.result.members.map(member=>member.memberId))].sort(),[a.id,b.id].sort())
  const packed=JSON.stringify(sends[0])
  for (const secret of [a.id,b.id,'alice','bob',item.id,file.id,item.title,'待验收项']) assert.ok(!packed.includes(secret))
  assert.deepEqual(sends[0].members.map(member=>member.member).sort(),['M1','M2'])
  assert.ok(sends[0].tasks.every(task=> /^T\d+$/.test(task.task) && !('title' in task)))
  await outsider.post(explain,{consent:true,stamp:explained.stamp},403)
  const reports='/projects/'+p.id+'/reports'
  const first=await a.post(reports,{})
  assert.equal(first.data.total,10)
  assert.ok(first.data.aiExplanation)
  assert.equal(first.data.aiExplanation.insightId,explained.explanation.id)
  assert.deepEqual(first.data.members,explained.report.members)
  const manual=await a.post(reports,{includeExplanation:false})
  assert.equal(manual.data.aiExplanation,null)
  assert.ok((await a.get(reports)).some(row=>row.id===first.id))
  await outsider.get(reports,403)
  await outsider.get('/reports/'+first.id,403)
  await a.post('/submissions/'+pendingExtra.id+'/confirm',{accepted:100})
  const changed=await a.get(contribution)
  assert.equal(changed.report.total,15)
  assert.equal(changed.explanation.stale,true)
  await a.post(reports,{includeExplanation:true},409)
  const staleReport=await a.post(reports,{})
  assert.equal(staleReport.data.total,15)
  assert.equal(staleReport.data.aiExplanation,null)
  const refreshedStamp=changed.stamp
  await a.post(explain,{consent:true,stamp:refreshedStamp})
  const refreshed=await finished(a,contribution,state=>state.explanationJob)
  assert.equal(refreshed.explanation.stale,false)
  const withNew=await a.post(reports,{includeExplanation:true})
  assert.equal(withNew.data.total,15)
  assert.equal(withNew.data.aiExplanation.insightId,refreshed.explanation.id)
  assert.notEqual(withNew.data.aiExplanation.insightId,explained.explanation.id)
  await f.restart()
  const stored=await b.get('/reports/'+first.id)
  assert.equal(stored.integrity,true)
  assert.equal(stored.data.total,10)
  assert.deepEqual(stored.data,first.data)
  const tampered=JSON.parse(f.db.get('SELECT data FROM reports WHERE id=?',first.id).data)
  tampered.total=999
  f.db.run('UPDATE reports SET data=? WHERE id=?',JSON.stringify(tampered),first.id)
  const broken=await b.get('/reports/'+first.id)
  assert.equal(broken.integrity,false)
  assert.equal(broken.data.total,999)
})

test('未配置 AI 时对比、贡献解读和调整草稿停用，手工核算与快照仍可完成',async t=>{
  const f=await fixture(t,null)
  const {a,b,p,url,draft}=await f.group()
  const item=await a.post(url+'/items',draft)
  const v1=await a.upload(p.id,'plan.txt','第一版内容')
  await a.job(v1.jobId)
  const v2=await a.upload(p.id,'plan.txt','第二版内容',v1.id)
  await a.job(v2.jobId)
  const compare='/materials/'+v2.id+'/compare'
  const state=await a.get(compare)
  assert.equal(state.configured,false)
  assert.equal(state.canCompare,true)
  assert.equal(state.previous.id,v1.id)
  await a.post(compare,{consent:true,stamp:state.stamp},503)
  await a.post('/projects/'+p.id+'/contribution/explain',{consent:true,stamp:(await a.get('/projects/'+p.id+'/contribution')).stamp},503)
  const risks=await a.get(url+'/risks')
  assert.equal(risks.configured,false)
  await a.post('/projects/'+p.id+'/risks/explain',{consent:true,stamp:risks.stamp},503)
  await a.post('/projects/'+p.id+'/adjustment-drafts',{consent:true,stamp:risks.stamp},503)
  const submission=await b.post('/items/'+item.id+'/submissions',{fileId:v2.id})
  await a.post('/submissions/'+submission.id+'/confirm',{accepted:100})
  const report=await b.post('/projects/'+p.id+'/reports',{})
  assert.equal(report.data.total,10)
  assert.equal(report.data.aiExplanation,null)
  assert.equal(report.data.verification.ok,true)
  const read=await a.get('/reports/'+report.id)
  assert.equal(read.integrity,true)
})
