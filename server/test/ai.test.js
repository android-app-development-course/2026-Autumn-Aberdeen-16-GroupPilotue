import test from 'node:test'
import assert from 'node:assert/strict'
import { setTimeout as delay } from 'node:timers/promises'
import { fixture, secret } from './support.js'
import { simulated } from './ai-sample.js'
import { deepSeek } from '../src/ai/deepseek.js'
import { planning, requirements } from '../src/ai/analysis.js'

async function setup(t,ai=simulated) {
  const f=await fixture(t,ai)
  const g=await f.group()
  const {a,p}=g
  const file=await a.upload(p.id,'test.txt','Submit a prototype and a report.\nGroup assignment.')
  assert.equal((await a.job(file.jobId)).status,'completed')
  const path='/materials/'+file.id+'/ai'
  async function start(kind='requirements') {
    const s=await a.get(path)
    return a.post(path,kind==='plan'?
      {kind,consent:true,stamp:s.planStamp,analysisId:s.analysis.id,selected:[1]}:
      {kind,consent:true,stamp:s.stamp})
  }
  async function run(kind,expected='completed') {
    const {id}=await start(kind)
    for (let i=0;i<150;i++) {
      const state=await a.get(path)
      assert.equal(state.job.id,id)
      if (['failed','completed'].includes(state.job.status)) {
        assert.equal(state.job.status,expected,state.job.error)
        return state
      }
      await delay(20)
    }
    throw Error('job timeout')
  }
  async function draftPlan() {
    await run('requirements')
    const { plan }=await run('plan')
    const tasks=plan.result.tasks.map(({reason,confidence,requirement,...task})=>task)
    return { proposal:'/ai/'+plan.id+'/propose',tasks }
  }
  return { f,...g,file,path,start,run,draftPlan }
}

test('AI 仅按授权分析，原文可定位，分工不发送账号、联系人或内部 ID，版本重启可读',async t=>{
  const sends=[]
  const {a,b,f,file,path,run}=await setup(t,{...simulated,generate(request){
    sends.push(request.input)
    return simulated.generate(request)
  }})
  f.db.run("UPDATE users SET phone='13312345678',skills='设计 someone@example.com',availability='6 小时' WHERE id=?",a.id)
  const other=await f.account('outsider')
  await other.get(path,403)
  await other.post(path,{},403)
  assert.equal((await b.get(path)).canAnalyze,true)
  await b.post(path,{},400)
  await a.post(path,{ kind:'requirements' },400)
  await a.post(path,{ kind:'requirements',consent:true,stamp:'old' },409)
  assert.equal(sends.length,0)
  const state=await run('requirements')
  const result=state.analysis.result
  const row=(await a.get('/materials/'+file.id+'/evidence')).anchors[0]
  assert.equal(result.requirements[0].anchorId,row.id)
  assert.ok(row.text.includes(result.requirements[0].quote))
  assert.equal(result.requirements[0].locator.paragraph,1)
  await a.post(path,{ kind:'plan',stamp:state.planStamp,analysisId:state.analysis.id,selected:[1,1],consent:true },400)
  await run('plan')
  assert.equal(sends.length,2)
  assert.deepEqual(Object.keys(sends[0]),['sources','missingFields'])
  for (const sensitive of [a.id,b.id,'alice','bob','13312345678','someone@example.com',file.id])
    assert.ok(!JSON.stringify(sends).includes(sensitive))
  assert.ok(sends[1].people[0].skills.includes('设计'))
  // Exercise the table rebuild with existing self-referencing plan/analysis rows.
  f.db.run("DELETE FROM migrations WHERE name='004_assessment.sql'")
  await f.restart()
  assert.deepEqual((await b.get(path)).analysis.result,result)
  assert.equal(f.db.get("SELECT parentId FROM ai_jobs WHERE kind='plan'").parentId,state.analysis.id)
  assert.equal((await b.get(path)).plan.result.tasks.length,2)
  assert.equal(sends.length,2)
})

test('AI 草稿可修订，越权、超额与非法依赖均拒绝，双人同意后一次建项和关联',async t=>{
  const {a,b,url,draftPlan,path}=await setup(t)
  const {proposal,tasks}=await draftPlan()
  const revised=structuredClone(tasks)
  revised[0].title='修订后的标题'
  await b.post(proposal,{tasks},403)
  for (const patch of [{points:110},{after:[1]},{shares:{[a.id]:99}},{ownerId:b.id},{accepted:100}]) {
    await a.post(proposal,{tasks:[{...tasks[0],...patch},tasks[1]]},400)
  }
  await b.post(url+'/plan-proposals',{reason:'不应绕过草稿',changes:[{add:tasks[0],after:[]}]},400)
  const prop=await a.post(proposal,{tasks:revised})
  await a.post(proposal,{tasks:revised},409)
  assert.equal(prop.votes.length,2)
  const vote='/plan-proposals/'+prop.id+'/confirm'
  await a.post(vote,{approve:true})
  assert.deepEqual(await a.get(url+'/items'),[])
  assert.equal((await b.post(vote,{approve:true})).status,'approved')
  await b.post(vote,{approve:true},409)
  const rows=await a.get(url+'/items')
  assert.equal(rows.length,2)
  assert.equal(rows[0].title,revised[0].title)
  assert.deepEqual(rows[1].dependencies,[rows[0].id])
  assert.deepEqual(rows[1].shares,{[a.id]:25,[b.id]:75})
  assert.equal((await a.get(url+'/settlement')).total,0)
  assert.equal((await a.get(path)).plan.stale,true)
  assert.equal((await b.get(url+'/plans')).length,1)
})

test('AI 计划新旧版本隔离，证据变化阻止最后一票，拒绝后不落任务',async t=>{
  const {a,b,url,path,draftPlan,file,p}=await setup(t)
  const {proposal,tasks}=await draftPlan()
  const prop=await a.post(proposal,{tasks})
  const vote='/plan-proposals/'+prop.id+'/confirm'
  await a.post(vote,{approve:true})
  await a.post('/materials/'+file.id+'/evidence',{paragraph:2,text:'Additional requirement'})
  assert.equal((await b.get(path)).analysis.stale,true)
  await b.post(vote,{approve:true},409)
  await b.post(vote,{approve:false})
  assert.deepEqual(await a.get(url+'/items'),[])
  const prev=await draftPlan()
  const updated=await a.upload(p.id,'test.txt','new text',file.id)
  assert.equal((await a.job(updated.jobId)).status,'completed')
  await a.post(prev.proposal,{tasks:prev.tasks},409)
  assert.equal((await b.get(path)).latestVersion,false)
})

test('AI 并发防重、引用造假失败、调用错误不泄漏、重试不覆盖已有成果',async t=>{
  let release,mode='delay'
  const provider={...simulated,async generate(req){
    if (mode==='delay') await new Promise(resolve=>{release=resolve})
    if (mode==='throw') throw Error('provider private context')
    const output=await simulated.generate(req)
    if (mode==='fake') output.requirements[0].quote='imaginary quote'
    return output
  }}
  const {a,path,start,run}=await setup(t,provider)
  await start()
  const s=await a.get(path)
  await a.post(path,{kind:'requirements',consent:true,stamp:s.stamp},409)
  release()
  for (let i=0;i<100 && !(await a.get(path)).analysis;i++) await delay(15)
  const initial=(await a.get(path)).analysis
  assert.ok(initial)
  mode='fake'
  assert.match((await run('requirements','failed')).job.error,/校验/)
  mode='throw'
  const state=await run('requirements','failed')
  assert.equal(state.analysis.id,initial.id)
  assert.ok(!JSON.stringify(state).includes('provider private context'))
})

test('AI 服务中断后不重复请求，重启可手动重试，满预算时必须选已有任务',async t=>{
  let calls=0
  const provider={...simulated,async generate(req,signal){
    calls++
    if (calls===1) await new Promise((_,reject)=>signal.addEventListener('abort',()=>reject(signal.reason),{once:true}))
    return simulated.generate(req)
  }}
  const {f,a,path,start,run,draft,url}=await setup(t,provider)
  await start()
  for (let i=0;i<100 && calls===0;i++) await delay(10)
  assert.equal(calls,1)
  await f.restart()
  assert.equal((await a.get(path)).job.status,'failed')
  assert.equal(calls,1)
  await run('requirements')
  await a.post(url+'/items',{...draft,points:100})
  const state=await a.get(path)
  assert.equal(state.budget,0)
  await a.post(path,{kind:'plan',consent:true,selected:[1],analysisId:state.analysis.id,stamp:state.planStamp},400)
  assert.equal(calls,2)
})

test('未配置 AI 时手动流程不受影响',async t=>{
  const {a,path,url,draft}=await setup(t,null)
  assert.equal((await a.get(path)).configured,false)
  await a.post(path,{kind:'requirements',consent:true},503)
  assert.ok((await a.post(url+'/items',draft)).id)
})

test('DeepSeek 只请求官方地址，空结果、截断、错误响应和非法计划不落地',async ()=>{
  let n=0
  for (const [status,choice] of [[401,null],[402,null],[429,null],[200,{finish_reason:'stop',message:{content:' '}}],
    [200,{finish_reason:'length',message:{content:'{}'}}],[200,{finish_reason:'stop',message:{content:'x'}}]]) {
    const call=deepSeek(secret(),simulated.model,async (url,opts)=>{
      assert.equal(url,'https://api.deepseek.com/chat/completions')
      assert.equal(JSON.parse(opts.body).response_format.type,'json_object')
      assert.equal(opts.redirect,'error')
      n++
      return Response.json({choices:[choice]},{status})
    })
    await assert.rejects(call.generate({system:'json',input:{}},new AbortController().signal),{code:'AI_PROVIDER'})
  }
  assert.equal(n,6)
  const req=planning({ids:['a','b'],people:[{code:'M1'},{code:'M2'}],budget:100},[{zh:'测试',quote:'test'}])
  const output=await simulated.generate(req)
  for (const patch of [{owner:'ghost'},{points:200},{after:[1]},{shares:{M1:50}},{due:'2099-02-31'},{requirement:2}])
    assert.throws(()=>req.validate({tasks:[{...output.tasks[0],...patch}]}))
  assert.throws(()=>requirements([]))
  assert.throws(()=>requirements([{text:'x'.repeat(32001)}]))
})
