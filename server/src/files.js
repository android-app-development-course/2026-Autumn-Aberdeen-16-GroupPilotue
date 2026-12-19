import { fork } from 'node:child_process'
import { existsSync, readFileSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { allowed, ApiError, audit, check, current, digest, found, id, int, json, notify, project, str } from './core.js'
import { inspect } from './parse.js'
import { authenticate } from './auth.js'

function enqueue(db,fileId) {
  const key = id()
  db.run("INSERT INTO jobs VALUES(?,?,'queued',0,NULL,NULL,?,?)",key,fileId,Date.now(),Date.now())
  return key
}
function finish(db,job,result) {
  db.tx(() => {
    if (!result.error) {
      // Keep manual anchors and historical parse results. Only the latest successful job is displayed by default.
      for (const a of result.anchors) db.run('INSERT INTO evidence VALUES(?,?,?,NULL,?,?,?)',
        id(),job.fileId,job.id,json(a.locator),a.text,Date.now())
    }
    const status = result.error ? 'failed' : 'completed'
    db.run('UPDATE jobs SET status=?,progress=100,error=?,metadata=?,updatedAt=? WHERE id=?',
      status,result.error ?? null,json(result.metadata ?? null),Date.now(),job.id)
    notify(db,job.projectId,[job.userId],'parse',job.fileId,result.error ?? '文件解析完成 '+job.name)
  })
}
export function startQueue(db) {
  db.run("UPDATE jobs SET status='queued',progress=0 WHERE status='running'")
  let worker, timer, stopped = false
  function tick() {
    if (stopped || worker) return
    const job = db.get(`SELECT j.id,j.fileId,f.name,f.userId,f.projectId,f.sha256 FROM jobs j
      JOIN files f ON f.id=j.fileId WHERE j.status='queued' ORDER BY j.rowid LIMIT 1`)
    if (!job) return
    db.run("UPDATE jobs SET status='running',progress=10,updatedAt=? WHERE id=?",Date.now(),job.id)
    // Native PDF/image decoders must not share the HTTP server process.
    const w = fork(new URL('./parser-worker.js',import.meta.url),[],{
      execArgv:['--max-old-space-size=384'],windowsHide:true,
      env:{
        DATA_DIR:join(db.uploads,'..'),SystemRoot:process.env.SystemRoot,
        TEMP:process.env.TEMP,TMP:process.env.TMP,PATH:process.env.PATH
      }
    })
    worker = w
    function done(result) {
      if (worker !== w || stopped) return
      clearTimeout(timer)
      worker = undefined
      if (w.exitCode===null && !w.killed) w.kill()
      finish(db,job,result)
    }
    timer = setTimeout(() => done({ error:'解析超时，请重试或手动标注' }),90000)
    w.on('message',r => {
      if (worker !== w || stopped) return
      if (r.progress) db.run('UPDATE jobs SET progress=?,updatedAt=? WHERE id=?',r.progress,Date.now(),job.id)
      else done(r)
    })
    w.on('error',() => done({ error:'解析失败，请手动标注或更换文件' }))
    w.on('exit',() => done({ error:'解析中断，请重试' }))
    w.send({ path:join(db.uploads,job.sha256),name:job.name })
  }
  const interval = setInterval(tick,200)
  return async () => {
    stopped = true
    clearInterval(interval)
    clearTimeout(timer)
    if (worker && worker.exitCode===null) {
      await new Promise(resolve => {
        worker.once('exit',resolve)
        if (!worker.kill()) resolve()
      })
    }
  }
}
function file(c,write=false) {
  const f = found(c.db.get('SELECT * FROM files WHERE id=?',c.p.key))
  project(c,f.projectId,write)
  return f
}
function latest(db,key) {
  const r = db.get('SELECT * FROM jobs WHERE fileId=? ORDER BY rowid DESC LIMIT 1',key)
  return { ...r, metadata:JSON.parse(r.metadata) }
}
async function upload(c) {
  const { db,b,uid,p:{ pid } } = c
  project(c,pid,true)
  check(b.file instanceof File,'请使用 multipart 的 file 字段')
  const name = str(b.file.name,180)
  check(!/[\\/\x00-\x1f]/.test(name),'文件名不合法')
  const bytes = Buffer.from(await b.file.arrayBuffer())
  let metadata
  try { metadata = await inspect(name,bytes) }
  catch (e) {
    if (e instanceof ApiError) throw e
    throw new ApiError(415,'UNSUPPORTED_TYPE','无法读取该格式或文件已损坏')
  }
  const sha = digest(bytes)
  return db.tx(() => {
    authenticate(db,c.req)
    const p = project(c,pid,true)
    const key = id()
    let seriesId = key, version = 1
    if (b.previousId) {
      const prev = found(db.get('SELECT * FROM files WHERE id=?',str(b.previousId)))
      allowed(prev.projectId === pid && (prev.userId === uid || p.role !== 'member'))
      seriesId = prev.seriesId
      const last = db.get('SELECT * FROM files WHERE seriesId=? ORDER BY version DESC LIMIT 1',seriesId)
      current(last.id===prev.id || last.sha256===sha,'请基于最新文件上传')
      version = last.version+1
    }
    const duplicate = b.previousId
      ? db.get('SELECT * FROM files WHERE seriesId=? AND sha256=?',seriesId,sha)
      : db.get('SELECT * FROM files WHERE projectId=? AND userId=? AND sha256=? AND name=?',pid,uid,sha,name)
    if (duplicate) return { ...duplicate, jobId:latest(db,duplicate.id).id,duplicate:true }
    const path = join(db.uploads,sha)
    if (!existsSync(path)) writeFileSync(path,bytes,{ flag:'wx',mode:0o600 })
    else check(digest(readFileSync(path))===sha,'原文件完整性校验失败',500,'CORRUPT_FILE')
    db.run('INSERT INTO files VALUES(?,?,?,?,?,?,?,?,?,?)',key,pid,uid,seriesId,version,name,metadata.mime,bytes.length,sha,Date.now())
    const jobId = enqueue(db,key)
    audit(c,pid,'file.upload',key,{ seriesId,version,sha })
    return { ...db.get('SELECT * FROM files WHERE id=?',key),jobId }
  })
}
export function fileRoutes(route) {
  route('POST','/projects/:pid/materials',upload,'multipart')
  route('GET','/projects/:pid/materials',c => {
    project(c,c.p.pid)
    return c.db.all('SELECT * FROM files WHERE projectId=? ORDER BY rowid DESC',c.p.pid)
      .map(f => ({ ...f,job:latest(c.db,f.id) }))
  })
  route('GET','/materials/:key/versions',c => {
    const f = file(c)
    return c.db.all('SELECT * FROM files WHERE seriesId=? ORDER BY version DESC',f.seriesId)
  })
  route('GET','/materials/:key/download',c => {
    const f = file(c)
    const path = join(c.db.uploads,f.sha256)
    check(existsSync(path),'存储中缺失原文件',410,'MISSING_FILE')
    const bytes = readFileSync(path)
    check(digest(bytes)===f.sha256,'原文件完整性校验失败',500,'CORRUPT_FILE')
    c.res.setHeader('Content-Type',f.mime)
    c.res.setHeader('Content-Disposition',"attachment; filename*=UTF-8''"+encodeURIComponent(f.name).replaceAll("'","%27"))
    return bytes
  })
  route('POST','/materials/:key/reparse',c => {
    const f = file(c,true)
    current(!['queued','running'].includes(latest(c.db,f.id).status),'文件正在解析')
    const jobId = enqueue(c.db,f.id)
    audit(c,f.projectId,'file.reparse',f.id,{ jobId })
    return { jobId }
  })
  route('GET','/jobs/:key',c => {
    const job = found(c.db.get('SELECT * FROM jobs WHERE id=?',c.p.key))
    project(c,found(c.db.get('SELECT projectId FROM files WHERE id=?',job.fileId)).projectId)
    return { ...job,metadata:JSON.parse(job.metadata) }
  })
  route('GET','/materials/:key/evidence',c => {
    const f = file(c)
    const job = c.db.get("SELECT * FROM jobs WHERE fileId=? AND status='completed' ORDER BY rowid DESC LIMIT 1",f.id)
    const anchors = c.db.all('SELECT * FROM evidence WHERE fileId=? AND (jobId IS NULL OR jobId=?) ORDER BY rowid',
      f.id,job?.id ?? null).map(a => ({ ...a,locator:JSON.parse(a.locator) }))
    return { file:f, job:latest(c.db,f.id),anchors }
  })
  route('POST','/materials/:key/evidence',c => {
    const f = file(c,true)
    const { db,b,uid } = c
    const meta = JSON.parse(db.get("SELECT metadata FROM jobs WHERE fileId=? AND status='completed' ORDER BY rowid DESC LIMIT 1",f.id)?.metadata ?? 'null')
    const locator = {}
    if (f.mime.startsWith('audio/')) {
      current(meta?.durationMs,'请等待音频时长校验')
      locator.startMs = int(b.startMs,0,meta.durationMs-1)
      locator.endMs = int(b.endMs,locator.startMs+1,meta.durationMs)
    } else if (f.mime.includes('presentationml')) locator.slide = int(b.slide,1,meta?.slides ?? 500)
    else if (f.mime==='text/plain' || f.mime.includes('wordprocessingml')) locator.paragraph = int(b.paragraph,1,meta?.paragraphs ?? 100000)
    else locator.page = int(b.page,1,f.mime.startsWith('image/') ? 1 : meta?.pages ?? 500)
    const key = id()
    db.run('INSERT INTO evidence VALUES(?,?,NULL,?,?,?,?)',key,f.id,uid,json(locator),str(b.text,10000),Date.now())
    audit(c,f.projectId,'evidence.add',key,{ fileId:f.id })
    return { id:key,locator,authorId:uid }
  })
}
