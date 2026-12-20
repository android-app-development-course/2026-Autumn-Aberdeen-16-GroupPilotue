import test from 'node:test'
import assert from 'node:assert/strict'
import { setTimeout as delay } from 'node:timers/promises'
import { spawnSync } from 'node:child_process'
import { fixture } from './support.js'
import { simulated } from './ai-sample.js'
import { deepSeek } from '../src/ai/deepseek.js'

async function wait(client,path,id,status='completed') {
  for(let i=0;i<300;i++) {
    const s=await client.get(path)
    if (s.job.id===id && !['queued','running'].includes(s.job.status)) {
      assert.equal(s.job.status,status,s.job.error)
      return s
    }
    await delay(30)
  }
  throw Error('Job timed out')
}

async function setup(t,ai=simulated) {
  const f=await fixture(t,ai)
  const g=await f.group()
  const {a,b,p,url,draft}=g
  const first=await a.post(url+'/items',{...draft,title:'登录',points:60,ownerId:a.id,shares:{[a.id]:100}})
  const item=await a.post(url+'/items',{...draft,title:'选择房间',points:40,dependencies:[first.id]})
  const file=await a.upload(p.id,'result.txt','已完成两个界面，还缺一个。')
  await a.job(file.jobId)
  const path='/materials/'+file.id+'/ai'
  const task='/items/'+item.id
  const query=path+'?itemId='+item.id
  async function assess(client=b,status='completed') {
    const state=await client.get(query)
    const {id}=await client.post(path,{kind:'assessment',consent:true,itemId:item.id,stamp:state.assessment.stamp})
    const result=await wait(client,query,id,status)
    return result.assessment.latest
  }
  return {f,...g,first,item,file,path,task,query,assess}
}

test('成员解读其他人材料并重新分工。原任务保留分数与依赖，重复及越权修改无效',async t=>{
  const {a,b,first,item,url,path,task}=await setup(t)
  const state=await b.get(path)
  assert.ok(!state.manager && state.canAnalyze && state.canPlan)
  assert.equal(state.budget,0)
  const request=await b.post(path,{kind:'requirements',consent:true,stamp:state.stamp})
  const analysis=(await wait(b,path,request.id)).analysis
  const body={kind:'plan',consent:true,stamp:state.planStamp,analysisId:analysis.id,selected:[1]}
  await b.post(path,{...body,taskIds:[item.id,item.id]},400)
  await b.post(path,{...body,taskIds:['outside']},409)
  const job=await b.post(path,{...body,taskIds:[first.id,item.id]})
  const {plan}=await wait(b,path,job.id)
  const submit='/ai/'+plan.id+'/propose'
  const original=plan.result.tasks.map(t=>({itemId:t.itemId,ownerId:t.beforeOwnerId,shares:t.beforeShares}))
  await b.post(submit,{tasks:original},400)
  const tasks=plan.result.tasks.map(({itemId,ownerId,shares})=>({itemId,ownerId,shares}))
  await b.post(submit,{tasks:[{...tasks[0],points:80},tasks[1]]},400)
  await b.post(submit,{tasks:[tasks[1],tasks[1]]},400)
  const prop=await b.post(submit,{tasks})
  assert.deepEqual(Object.keys(prop.changes[0].patch),['ownerId','shares'])
  const vote='/plan-proposals/'+prop.id+'/confirm'
  await b.post(vote,{approve:true})
  assert.equal((await b.get('/items/'+first.id)).ownerId,a.id)
  await a.post(vote,{approve:true})
  assert.equal((await b.get('/items/'+first.id)).ownerId,b.id)
  assert.deepEqual((await b.get(task)).dependencies,[first.id])
  assert.deepEqual((await b.get(url+'/items')).map(t=>t.points),[60,40])
  await b.post(submit,{tasks},409)
  const s=await b.post('/items/'+first.id+'/submissions',{text:'已提交'})
  assert.deepEqual((await b.get(path)).adjustable.map(t=>t.id),[item.id])
  await a.post('/submissions/'+s.id+'/confirm',{accepted:100})
  assert.deepEqual((await b.get(path)).adjustable.map(t=>t.id),[item.id])
  await a.patch(url,{archived:true})
  await b.post(path,{kind:'requirements',consent:true,stamp:state.stamp},409)
})

test('没有可用作业要求时也能按任务分工，不把材料或引文传给模型',async t=>{
  const inputs=[]
  const {b,path,item}=await setup(t,{...simulated,async generate(req){
    inputs.push(req.input)
    if (req.input.sources) return {requirements:[],missing:['截止时间']}
    return simulated.generate(req)
  }})
  const state=await b.get(path)
  const body={kind:'plan',taskOnly:true,consent:true,stamp:state.planStamp,taskIds:[item.id]}
  await b.post(path,{...body,selected:[1]},400)
  const first=await b.post(path,body)
  const before=await wait(b,path,first.id)
  assert.equal(before.plan.result.taskOnly,true)
  const analysis=await b.post(path,{kind:'requirements',stamp:state.stamp,consent:true})
  assert.equal((await wait(b,path,analysis.id)).analysis.result.requirements.length,0)
  const job=await b.post(path,body)
  const {plan}=await wait(b,path,job.id)
  assert.equal(plan.result.tasks[0].requirement,0)
  for (const input of [inputs[0],inputs[2]]) {
    assert.deepEqual(Object.keys(input),['people','tasks'])
    assert.equal(input.tasks.length,1)
    assert.equal(input.tasks[0].title,item.title)
    assert.ok(!JSON.stringify(input).includes('还缺一个'))
  }
  const tasks=plan.result.tasks.map(({itemId,ownerId,shares})=>({itemId,ownerId,shares}))
  assert.equal((await b.post('/ai/'+plan.id+'/propose',{tasks})).status,'pending')
})

test('成果检查只建议本人进度，确认前不落地，按版本原子应用，不触发验收或结算',async t=>{
  const {a,b,f,task,assess,url,file,query}=await setup(t)
  const other=await a.post(task+'/checkpoints',{title:'其他人',target:4,unit:'个'})
  const mine=await b.post(task+'/checkpoints',{title:'我的界面',target:3,unit:'个'})
  await b.post(task+'/checkpoints',{title:'我的说明',target:1,unit:'份'})
  const r=await assess()
  assert.equal(r.result.percent,67)
  assert.equal(r.result.updates.length,1)
  assert.equal(r.result.updates[0].checkpointId,mine.id)
  assert.equal(r.result.updates[0].title,undefined)
  assert.equal((await b.get(task)).stage,'todo')
  const endpoint='/ai/'+r.id+'/apply-progress'
  const own={checkpointId:mine.id,achieved:2}
  const apply={note:'两个已完成',updates:[own]}
  await a.post(endpoint,apply,403)
  await b.post(endpoint,{...apply,updates:[own,{checkpointId:other.id,achieved:3}]},403)
  await b.post(endpoint,{...apply,updates:[{...own,achieved:4}]},400)
  assert.equal((await b.get(task+'/progress')).length,0)
  await f.restart()
  const next=await b.post(endpoint,apply)
  assert.equal(next.stage,'doing')
  assert.equal(next.accepted,null)
  assert.equal(next.checkpoints.find(row=>row.id===mine.id).achieved,2)
  await b.post(endpoint,apply,409)
  assert.equal((await b.get(task+'/progress'))[0].fileId,file.id)
  assert.ok((await b.get(query)).assessment.latest.appliedAt)
  assert.equal((await a.get(url+'/settlement')).total,0)
})

test('无细则时需成员确认才建立自评，材料改变后拒绝应用，项目外不可读取或绑定',async t=>{
  const {a,b,f,p,file,assess,query,path}=await setup(t)
  const outside=await f.account('testoutsider')
  await outside.get(query,403)
  const other=await a.post('/projects',{courseId:p.courseId,name:'another'})
  const second=await a.post('/projects/'+other.id+'/items',{title:'test',ownerId:a.id,shares:{[a.id]:100},criteria:'ok',points:1})
  await a.get(path+'?itemId='+second.id,403)
  const old=await assess()
  await a.post('/materials/'+file.id+'/evidence',{paragraph:1,text:'补充内容'})
  const payload={note:'人工核实',percent:60}
  await b.post('/ai/'+old.id+'/apply-progress',payload,409)
  const ready=await assess()
  const result=await b.post('/ai/'+ready.id+'/apply-progress',payload)
  assert.equal(result.checkpoints.length,1)
  assert.equal(result.checkpoints[0].achieved,60)
  assert.equal(result.checkpoints[0].target,100)
})

test('成果检查不接受伪造引文、超限的个人细则数量',async t=>{
  let invalid=true
  const {b,task,assess}=await setup(t,{ ...simulated,async generate(req){
    const result=await simulated.generate(req)
    if(invalid) result.findings[0].quote='这句话不存在'
    else result.updates[0].achieved=12
    return result
  }})
  await b.post(task+'/checkpoints',{title:'页面',target:3,unit:'个'})
  assert.ok(!(await assess(b,'failed')))
  invalid=false
  assert.ok(!(await assess(b,'failed')))
  assert.equal((await b.get(task+'/progress')).length,0)
})

function silence(seconds) {
  const buf=Buffer.alloc(44+16000*seconds)
  buf.write('RIFF')
  buf.writeUInt32LE(buf.length-8,4)
  buf.write('WAVEfmt ',8)
  buf.writeUInt32LE(16,16)
  buf.writeUInt16LE(1,20)
  buf.writeUInt16LE(1,22)
  buf.writeUInt32LE(8000,24)
  buf.writeUInt32LE(16000,28)
  buf.writeUInt16LE(2,32)
  buf.writeUInt16LE(16,34)
  buf.write('data',36)
  buf.writeUInt32LE(buf.length-44,40)
  return buf
}

test('五分钟音频在本地切三段，转写带时间且可核对，失败保留旧证据，重新转写不重复',async t=>{
  if (spawnSync(process.env.FFMPEG_PATH||'ffmpeg',['-version']).error) return t.skip('需安装 FFmpeg')
  let calls=0,fail=false
  const lengths=[]
  const service=deepSeek('test-only','deepseek-flash',async (url,opts)=>{
    assert.equal(url,'https://api.deepseek.com/v1/tools/asr')
    assert.equal(opts.redirect,'error')
    const bytes=Buffer.from(await opts.body.get('file').arrayBuffer())
    lengths.push(bytes.length)
    calls++
    if(fail)return Response.json({},{status:503})
    return Response.json({text:'中英文片段 '+calls})
  })
  const {a,b,p}=await (await fixture(t,service)).group()
  const file=await a.upload(p.id,'sample.wav',silence(300))
  await a.job(file.jobId)
  const path='/materials/'+file.id
  const state=await b.get(path+'/ai')
  assert.equal(state.audio.segments,3)
  assert.equal(calls,0)
  await b.post(path+'/evidence',{startMs:0,endMs:500,text:'手动标注'})
  async function transcribe(status='completed') {
    const {stamp}=await b.get(path+'/ai')
    const {id}=await b.post(path+'/ai',{stamp,kind:'transcribe',consent:true})
    return (await wait(b,path+'/ai',id,status)).audio.parts
  }
  const parts=await transcribe()
  assert.equal(calls,3)
  assert.ok(lengths.every(n=>n>44 && n<=120*32000+44))
  assert.equal(parts[0].locator.startMs,0)
  assert.equal(parts[2].locator.endMs,300000)
  assert.equal(parts[0].locator.endMs,parts[1].locator.startMs)
  fail=true
  assert.deepEqual(await transcribe('failed'),parts)
  fail=false
  await transcribe()
  const anchors=(await b.get(path+'/evidence')).anchors
  assert.equal(anchors.length,4)
  assert.equal(anchors[0].text,'手动标注')
})
