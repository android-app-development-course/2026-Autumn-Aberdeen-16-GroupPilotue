import { createServer } from 'node:http'
import { ApiError, check, fields, found, json, openStore, project } from './core.js'
import { authenticate, authRoutes } from './auth.js'
import { projectRoutes } from './projects.js'
import { taskRoutes } from './tasks.js'
import { progressRoutes } from './progress.js'
import { settlementRoutes } from './settlement.js'
import { proposalRoutes } from './proposals.js'
import { fileRoutes, startQueue } from './files.js'
import { notificationRoutes, reminders } from './notifications.js'
import { aiRoutes } from './ai/routes.js'
import { createInsightQueue } from './ai/insight-queue.js'
import { riskRoutes } from './risks.js'
import { insightRoutes } from './insights.js'

async function body(req,multipart) {
  const limit = multipart ? 21*1024**2 : 512*1024
  const within = n => check(n<=limit,'请求过大',413,'SIZE')
  within(Number(req.headers['content-length'] ?? 0))
  const chunks = []
  let size = 0
  for await (const chunk of req) {
    size += chunk.length
    within(size)
    chunks.push(chunk)
  }
  if (!size && !multipart) return {}
  const contentType = req.headers['content-type'] ?? ''
  const bytes = Buffer.concat(chunks)
  check((multipart ? /^multipart\/form-data;/i : /^application\/json(?:;|$)/i).test(contentType),'请求格式错误',415,'CONTENT_TYPE')
  try {
    if (multipart) {
      const data = await new Response(bytes,{ headers:{ 'content-type':contentType } }).formData()
      const obj = Object.fromEntries(data)
      fields(obj,['file','previousId'])
      check(data.getAll('file').length===1,'请指定一个文件')
      return obj
    }
    const obj = JSON.parse(bytes.toString('utf8'))
    check(obj && typeof obj==='object' && !Array.isArray(obj),'请求必须为 JSON 对象')
    return obj
  } catch (e) {
    if (e instanceof ApiError) throw e
    throw new ApiError(400,'MALFORMED_BODY','请求内容无法解析')
  }
}

export function createApp({ dir, ai=null } = {}) {
  const db = openStore(dir)
  const stopQueue = startQueue(db)
  const routes = []
  function route(method,path,handler,mode='sync') {
    const pattern = ('/api'+path).replace(/:(\w+)/g,'(?<$1>[A-Za-z0-9_-]+)')
    routes.push({ method,regex:new RegExp('^'+pattern+'$'),handler,mode })
  }
  for (const register of [authRoutes,projectRoutes,taskRoutes,progressRoutes,settlementRoutes,proposalRoutes,fileRoutes,notificationRoutes])
    register(route)
  const stopAi = aiRoutes(route,db,ai)
  const insights = createInsightQueue(db,ai)
  riskRoutes(route,db,ai,insights.queue)
  insightRoutes(route,db,ai,insights.queue)

  const attempts = new Map()
  const maintenance = setInterval(() => {
    attempts.clear()
    db.tx(() => reminders(db))
  },60000)
  db.tx(() => reminders(db))
  let busy = 0
  const server = createServer({ requestTimeout:60000,headersTimeout:15000 },async (req,res) => {
    res.setHeader('Content-Type','application/json; charset=utf-8')
    res.setHeader('Cache-Control','no-store')
    res.setHeader('X-Content-Type-Options','nosniff')
    let expensive = false
    try {
      const url = new URL(req.url,'http://localhost')
      if (req.method==='GET' && url.pathname==='/health') {
        res.end(json({ status:'ok',database:db.get('SELECT 1 AS ready').ready===1 }))
        return
      }
      const match = found(routes.find(r => r.method===req.method && r.regex.test(url.pathname)))
      const p = match.regex.exec(url.pathname).groups ?? {}
      const c = { db,req,res,p,query:url.searchParams }
      if (match.mode !== 'public') {
        c.login = authenticate(db,req)
        c.uid = c.login.userId
      }
      if (match.mode==='multipart') project(c,p.pid,true)
      if (match.mode !== 'sync') {
        check(busy<4,'服务器繁忙，请稍后重试',429,'BUSY')
        expensive = true
        busy++
        if (match.mode!=='multipart') {
          const ip = req.socket.remoteAddress
          const count = (attempts.get(ip) ?? 0)+1
          attempts.set(ip,count)
          check(count<=30,'请求过于频繁',429,'RATE_LIMIT')
        }
      }
      c.b = ['POST','PATCH'].includes(req.method) ? await body(req,match.mode==='multipart') : {}
      if (c.login) authenticate(db,req)
      const result = match.mode==='sync' && req.method!=='GET' ?
        db.tx(() => match.handler(c)) : await match.handler(c)
      res.end(Buffer.isBuffer(result) ? result : json(result))
    } catch (error) {
      if (res.headersSent) { res.destroy(); return }
      const known = error instanceof ApiError
      if (!known) console.error('Request failed',error.code ?? error.name,error.stack?.split('\n')[1])
      res.statusCode = known ? error.status : 500
      res.setHeader('Content-Type','application/json; charset=utf-8')
      res.end(json(known ? { code:error.code,message:error.message,details:error.details } :
        { code:'INTERNAL',message:'服务器内部错误',details:null }))
    } finally {
      if (expensive) busy--
    }
  })
  return {
    db,server,
    listen(port=0,host='127.0.0.1') {
      return new Promise((resolve,reject) => {
        server.once('error',reject)
        server.listen(port,host,() => {
          server.off('error',reject)
          resolve(server.address())
        })
      })
    },
    async close() {
      clearInterval(maintenance)
      await new Promise(resolve => server.close(resolve))
      await stopAi()
      await insights.close()
      await stopQueue()
      db.close()
    }
  }
}
