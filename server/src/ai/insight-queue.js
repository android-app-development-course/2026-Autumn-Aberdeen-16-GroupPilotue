import { ApiError, hour } from '../core.js'

export function aiUsage(db, now = Date.now()) {
  const old = db.get('SELECT COALESCE(sum(max(1,segments)),0) AS n FROM ai_jobs WHERE createdAt>?', now - hour).n
  const added = db.get('SELECT count(*) AS n FROM ai_insights WHERE createdAt>?', now - hour).n
  return old + added
}

function failure(e) {
  if (e instanceof ApiError && e.code === 'AI_PROVIDER') return e.message
  if (e?.name === 'TimeoutError') return '分析超时，可手动重试'
  return '连接 AI 服务失败，请检查网络后重试'
}

/**
 * One worker for project-level model calls. Requests are queued only by an explicit,
 * consented route. Restart marks unfinished work failed and never replays a billed call.
 */
export function createInsightQueue(db, ai) {
  const pending = []
  const stop = new AbortController()
  let running
  const interrupted = () => db.run("UPDATE ai_insights SET status='failed',error='服务中断，请确认后重试',updatedAt=? WHERE status IN ('running','queued')", Date.now())
  interrupted()

  async function execute(jobId, spec) {
    const row = db.get('SELECT * FROM ai_insights WHERE id=?', jobId)
    if (!row) return
    const fail = message => db.run("UPDATE ai_insights SET status='failed',error=?,updatedAt=? WHERE id=?", message, Date.now(), jobId)
    try {
      spec.check?.()
    } catch (e) {
      return fail(e instanceof ApiError ? e.message : '项目、权限或资料已变化，请刷新后重试')
    }
    if (stop.signal.aborted) return fail('服务中断，请确认后重试')
    db.run("UPDATE ai_insights SET status='running',updatedAt=? WHERE id=?", Date.now(), jobId)
    let raw, result
    try {
      raw = await ai.generate(spec.request, stop.signal)
    } catch (e) {
      return fail(stop.signal.aborted ? '服务中断，请确认后重试' : failure(e))
    }
    try {
      result = spec.request.validate(raw)
    } catch {
      return fail('建议未通过原文或规则校验，请重试或手动处理')
    }
    db.tx(() => {
      spec.save?.(jobId, result)
      db.run("UPDATE ai_insights SET status='completed',result=?,updatedAt=? WHERE id=?", JSON.stringify(result), Date.now(), jobId)
    })
  }

  function next() {
    if (running || !pending.length || stop.signal.aborted) return
    const { jobId, spec } = pending.shift()
    running = execute(jobId, spec).catch(() => {
      db.run("UPDATE ai_insights SET status='failed',error='处理失败，请重试',updatedAt=? WHERE id=?", Date.now(), jobId)
    }).finally(() => { running = null; next() })
  }

  function queue(jobId, spec) {
    pending.push({ jobId, spec })
    setImmediate(next)
  }

  async function close() {
    stop.abort()
    await running
    interrupted()
  }

  return { queue, close }
}
