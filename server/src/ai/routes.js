import { allowed, ApiError, audit, check, current, fields, found, hour, id, int, json, project } from '../core.js'
import { propose } from '../proposals.js'
import { validateShares } from '../tasks.js'
import { audioInfo,audioRequest } from './audio.js'
import { applyAssessment,assessmentContext,assessmentRequest,assessmentView } from './assessment.js'
import { evidence, planSource, planning, reassigning, requirements, team } from './analysis.js'
import { aiUsage } from './insight-queue.js'

function context(c,fileId,write=false) {
  const file = found(c.db.get('SELECT * FROM files WHERE id=?',fileId))
  const p = project(c,file.projectId,write)
  // project() checks current membership on every request, including the queued send.
  const canAnalyze = !p.archived
  const source = evidence(c.db,file)
  const group = team(c.db,p)
  const canPlan = canAnalyze && (group.budget>0 || group.adjustable.length>0)
  return { file,p,source,group,canAnalyze,canPlan,planStamp:planSource(source.stamp,p,group) }
}

function last(db,fileId,kind) {
  return db.get("SELECT * FROM ai_jobs WHERE fileId=? AND kind=? AND status='completed' ORDER BY rowid DESC LIMIT 1",fileId,kind)
}
function viewJob(row,stamp) {
  if (!row) return null
  const { id,kind,status,model,createdAt,error,proposalId,baseVersion } = row
  return { id,kind,status,model,createdAt,error,proposalId,baseVersion,
    stale:row.source!==stamp, result:JSON.parse(row.result) }
}
function summary(c,ai) {
  const { db,p:{key} } = c
  const { file,p,source,group,planStamp,canAnalyze,canPlan } = context(c,key)
  const latest = db.get('SELECT * FROM ai_jobs WHERE fileId=? ORDER BY rowid DESC LIMIT 1',key)
  const analysis = last(db,key,'requirements')
  const plan = last(db,key,'plan')
  const audio = audioInfo(db,file)
  const transcript = audio && last(db,key,'transcribe')
  const itemId = c.query.get('itemId')
  return {
    audio:audio && { ...audio,available:!!ai?.transcribe,parts:transcript ? JSON.parse(transcript.result).parts : [] },
    assessment:itemId ? assessmentView(c,file,source,assessmentContext(c,file,source,itemId)) : null,
    configured:!!ai, manager:p.role!=='member' && !p.archived, latestVersion:source.latest,
    canAnalyze,canPlan,archived:!!p.archived,adjustable:group.adjustable,
    fileName:file.name, version:file.version, budget:group.budget, anchors:source.rows.length,
    stamp:source.stamp, planStamp,
    job:latest && { id:latest.id,kind:latest.kind,status:latest.status,error:latest.error,step:latest.step,segments:latest.segments,itemId:latest.itemId },
    analysis:viewJob(analysis,source.stamp),
    plan:plan && plan.parentId===(analysis?.id ?? null) ? viewJob(plan,planStamp) : null
  }
}

function launch(c,ai,queue) {
  const { b,db,uid,p:{key} } = c
  const { file,p,source,group,planStamp,canPlan } = context(c,key,true)
  fields(b,['kind','consent','stamp','analysisId','selected','taskIds','itemId','taskOnly'])
  check(ai,'服务端尚未配置 DeepSeek，仍可手动分工',503,'AI_DISABLED')
  check(b.consent===true,'请确认本次发送的内容')
  check(['requirements','plan','transcribe','assessment'].includes(b.kind),'分析类型无效')
  current(source.latest,'请打开最新文件版本')
  current(!db.get("SELECT 1 FROM jobs WHERE fileId=? AND status IN ('queued','running')",key),'请等待文件解析完成')
  current(!db.get("SELECT 1 FROM ai_jobs WHERE fileId=? AND status IN ('queued','running')",key),'已有分析正在进行')
  const plan = b.kind==='plan'
  const ctx = b.kind==='assessment' ? assessmentContext(c,file,source,b.itemId) : null
  const stamp = ctx ? ctx.stamp : plan ? planStamp : source.stamp
  current(b.stamp===stamp,'材料或分工信息已变化，请刷新确认')
  let request, parentId = null
  if (plan) {
    current(group.budget>0 || group.adjustable.length>0,'没有可调整的未提交任务')
    allowed(canPlan)
    const analysis = last(db,key,'requirements')
    if (b.taskOnly===true) {
      check(group.budget===0 && !b.selected && !b.analysisId,'仅重新分工可以不引用材料')
      request = reassigning(group,[],b.taskIds)
    } else {
      current(analysis && analysis.id===b.analysisId && analysis.source===source.stamp,'请先核对最新材料的要求')
      const entries = JSON.parse(analysis.result).requirements
      check(Array.isArray(b.selected) && b.selected.length>0 && new Set(b.selected).size===b.selected.length,'请勾选已核对的要求')
      const confirmed = b.selected.map(i=>entries[int(i,1,entries.length)-1])
      request = group.budget===0 ? reassigning(group,confirmed,b.taskIds) : planning(group,confirmed)
    }
    parentId = analysis?.id ?? null
  } else if (b.kind==='transcribe') {
    check(ai.transcribe,'服务未配置语音转写',503,'AI_DISABLED')
    request=audioRequest(db,file)
  } else if (ctx) request=assessmentRequest(ctx,source.rows)
  else request = requirements(source.rows)
  const used=aiUsage(db)
  check(used+(request.segments ?? 1)<=20,'服务每小时最多请求 20 次',429,'AI_LIMIT')
  const jobId = id()
  db.run("INSERT INTO ai_jobs(id,fileId,requesterId,kind,status,source,baseVersion,parentId,model,createdAt,updatedAt,itemId,segments) VALUES(?,?,?,?,'queued',?,?,?,?,?,?,?,?)",
    jobId,key,uid,b.kind,stamp,plan?p.planVersion:null,parentId,b.kind==='transcribe'?'deepseek-asr':ai.model,Date.now(),Date.now(),ctx?.item.id ?? null,request.segments ?? 0)
  audit(c,p.id,'ai.request',jobId,{ fileId:key,kind:b.kind })
  queue(jobId,request)
  return { id:jobId,status:'queued' }
}

function submit(c) {
  const { db,b } = c
  fields(b,['tasks'])
  const row = found(db.get("SELECT * FROM ai_jobs WHERE id=? AND kind='plan' AND status='completed'",c.p.key))
  const { file,p,source,planStamp,group } = context(c,row.fileId,true)
  current(!row.proposalId,'这份草稿已发起过提案')
  current(source.latest && planStamp===row.source && last(db,file.id,'plan').id===row.id &&
    (last(db,file.id,'requirements')?.id ?? null)===row.parentId,'材料或计划已变化，请重新生成')
  const result = JSON.parse(row.result)
  const original = result.tasks
  const reassign = result.mode==='reassign'
  if (!reassign) allowed(p.role!=='member')
  check(Array.isArray(b.tasks) && b.tasks.length===original.length,'请核对草稿任务数量')
  const changes = b.tasks.map((task,i)=>{
    if (reassign) {
      fields(task,['itemId','ownerId','shares'])
      const { itemId,ownerId,shares } = task
      const old = original[i]
      check(old.itemId===itemId,'只能调整本次选中的工作项')
      validateShares(shares,group.ids)
      check(group.ids.includes(ownerId) && shares[ownerId]>0,'负责人必须有分摊比例')
      const same = old.beforeOwnerId===ownerId &&
        group.ids.every(key=>old.beforeShares[key]===shares[key])
      return same ? null : { itemId,patch:{ownerId,shares} }
    }
    fields(task,['title','ownerId','shares','points','dueAt','description','criteria','after'])
    const { after,...add } = task
    return { add,after }
  }).filter(Boolean)
  check(changes.length>0,'分工与当前计划一致，请先编辑负责人或分摊')
  const action = reassign ? '调整' : '新增'
  const proposal = propose({ ...c,p:{pid:p.id},b:{ changes,baseVersion:row.baseVersion,
    fileId:file.id,reason:'根据 DeepSeek 分工草稿核对后提议'+action+' '+changes.length+' 项任务' } },'plan',!reassign)
  db.run('UPDATE ai_jobs SET proposalId=? WHERE id=?',proposal.id,row.id)
  return proposal
}

function failure(e) {
  if (e instanceof ApiError && e.code==='AI_PROVIDER') return e.message
  if (e?.name==='TimeoutError') return '分析超时，可手动重试'
  return '连接 DeepSeek 失败，请检查网络后重试'
}

// A single worker bounds concurrent usage. Never replay a potentially billed request after restart.
export function aiRoutes(route,db,ai) {
  const pending = []
  const stop = new AbortController()
  let running
  const interrupted = () => db.run("UPDATE ai_jobs SET status='failed',error='服务中断，请确认后重试',updatedAt=? WHERE status IN ('running','queued')",Date.now())
  interrupted()
  async function execute(jobId,request) {
    const row = db.get('SELECT * FROM ai_jobs WHERE id=?',jobId)
    if (!row) return // the enqueue transaction rolled back
    const fail = msg=>db.run("UPDATE ai_jobs SET status='failed',error=?,updatedAt=? WHERE id=?",msg,Date.now(),jobId)
    try {
      const ctx = context({db,uid:row.requesterId},row.fileId,true)
      const stamp=row.itemId ? assessmentContext({db,uid:row.requesterId},ctx.file,ctx.source,row.itemId).stamp :
        row.kind==='plan'?ctx.planStamp:ctx.source.stamp
      if (!ctx.source.latest || (row.kind==='plan' && !ctx.canPlan) || stamp!==row.source)
        return fail('资料已变化，请刷新重试')
    } catch { return fail('项目或权限已变化') }
    db.run("UPDATE ai_jobs SET status='running',updatedAt=? WHERE id=?",Date.now(),jobId)
    let raw, result
    try {
      raw = request.run ? await request.run(ai,stop.signal,n=>{
        context({db,uid:row.requesterId},row.fileId,true)
        db.run('UPDATE ai_jobs SET step=?,updatedAt=? WHERE id=?',n,Date.now(),jobId)
      }) : await ai.generate(request,stop.signal)
    }
    catch (e) { return fail(stop.signal.aborted ? '服务中断，请确认后重试' : failure(e)) }
    try { result = request.validate(raw) }
    catch { return fail('建议未通过原文或分工规则校验，请重试或手动处理') }
    db.tx(()=>{
      request.save?.(jobId,result)
      db.run("UPDATE ai_jobs SET status='completed',result=?,updatedAt=? WHERE id=?",json(result),Date.now(),jobId)
    })
  }
  function next() {
    if (running || !pending.length || stop.signal.aborted) return
    const { jobId,request } = pending.shift()
    running = execute(jobId,request).catch(()=>{
      db.run("UPDATE ai_jobs SET status='failed',error='处理失败，请重试',updatedAt=? WHERE id=?",Date.now(),jobId)
    }).finally(()=>{ running=null; next() })
  }
  function queue(jobId,request) {
    pending.push({jobId,request})
    setImmediate(next)
  }
  route('GET','/materials/:key/ai',c=>summary(c,ai))
  route('POST','/materials/:key/ai',c=>launch(c,ai,queue))
  route('POST','/ai/:key/propose',submit)
  route('POST','/ai/:key/apply-progress',applyAssessment)
  return async () => {
    stop.abort()
    await running
    interrupted()
  }
}
