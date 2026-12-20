import { allowed, audit, bool, check, current, fields, found, id, int, json, members, notify, project, str } from './core.js'
import { changePlan, detail, getItem, setShares, validateShares } from './tasks.js'
import { checkFile } from './settlement.js'
import { evidence, planSource, team } from './ai/analysis.js'

function read(db,key) {
  const row = found(db.get('SELECT * FROM proposals WHERE id=?',key))
  return { ...row, before:JSON.parse(row.before), changes:JSON.parse(row.changes),
    votes:db.all('SELECT * FROM votes WHERE proposalId=?',key) }
}
export function propose(c,kind,additions=false) {
  const { db,uid,b,p:{ pid } } = c
  const p = project(c,pid,true)
  const isPlan = kind === 'plan'
  fields(b, isPlan ? ['reason','fileId','changes','baseVersion'] : ['reason','fileId','itemId','changes'])
  const reason = str(b.reason,2000)
  if (b.fileId !== undefined) checkFile(db,pid,b.fileId)
  const people = members(db,pid)
  let before, affected, baseVersion
  if (isPlan) {
    current(!db.get("SELECT 1 FROM proposals WHERE projectId=? AND status='pending' AND kind='plan'",pid),'已有待确认计划')
    if (b.baseVersion !== undefined) current(p.planVersion === b.baseVersion)
    const preview = changePlan(c,pid,b.changes,true,additions)
    before = preview.before
    affected = preview.affected
    baseVersion = p.planVersion
  } else {
    const it = detail(db,getItem(db,str(b.itemId)))
    allowed(it.projectId === pid)
    current(it.accepted !== null && it.stage !== 'pending','请选择已有验收记录的任务')
    current(!db.get("SELECT 1 FROM proposals WHERE itemId=? AND status='pending'",it.id),'已有未决修正或异议')
    fields(b.changes,kind === 'offline' ? ['shares'] : ['accepted','shares','criteria'])
    check(Object.keys(b.changes).length > 0,'请提供修正内容')
    if ('accepted' in b.changes) int(b.changes.accepted,0,100)
    if ('criteria' in b.changes) str(b.changes.criteria,4000)
    if ('shares' in b.changes) validateShares(b.changes.shares,[...people,...Object.keys(it.shares)])
    if (kind === 'offline') check(b.changes.shares?.[uid] > (it.shares[uid] ?? 0),'请在实际分摊中体现本人的线下贡献')
    const review = db.get('SELECT submitterId,reviewerId FROM submissions WHERE itemId=? ORDER BY rowid DESC LIMIT 1',it.id)
    before = it
    baseVersion = it.version
    affected = [it.ownerId, review.submitterId, review.reviewerId, ...Object.keys(it.shares), ...Object.keys(b.changes.shares ?? {})]
    for (const user of affected) {
      if (!people.includes(user)) {
        check(!('accepted' in b.changes) && (!b.changes.shares || b.changes.shares[user] === it.shares[user]),
          '不可更改离组成员的历史得分')
      }
    }
  }
  const voters = new Set([uid,p.ownerId,...affected.filter(u => people.includes(u))])
  if (voters.size === 1 && !isPlan) {
    const other = people.find(user => user !== uid)
    current(other,'修正至少需要另一名成员确认')
    voters.add(other)
  }
  const key = id()
  db.run(`INSERT INTO proposals(id,projectId,itemId,kind,authorId,reason,fileId,before,changes,baseVersion,createdAt)
    VALUES(?,?,?,?,?,?,?,?,?,?,?)`,key,pid,b.itemId ?? null,kind,uid,reason,b.fileId ?? null,json(before),json(b.changes),baseVersion,Date.now())
  for (const user of voters) db.run('INSERT INTO votes VALUES(?,?,NULL,NULL)',key,user)
  audit(c,pid,kind+'.propose',key,{ itemId:b.itemId })
  notify(db,pid,voters,'proposal',key,'有新的变更需要确认')
  return read(db,key)
}

function decide(c) {
  const { db,uid,b } = c
  const prop = read(db,c.p.key)
  const p = project(c,prop.projectId,true)
  current(prop.status === 'pending')
  const vote = prop.votes.find(v => v.userId === uid)
  allowed(vote)
  const cancel = b.cancel === true
  if (cancel) allowed(prop.authorId === uid)
  else current(!vote.decision,'已经确认过')
  const decision = cancel ? 'cancelled' : bool(b.approve) ? 'approved' : 'rejected'
  if (!cancel) db.run('UPDATE votes SET decision=?,decidedAt=? WHERE proposalId=? AND userId=?',decision,Date.now(),prop.id,uid)
  audit(c,p.id,prop.kind+'.vote',prop.id,{ decision })
  if (decision === 'approved' && prop.votes.some(v => v.userId !== uid && !v.decision)) return read(db,prop.id)
  if (decision === 'approved') {
    if (prop.kind === 'plan') {
      current(p.planVersion === prop.baseVersion,'计划版本已变化，请撤回后重新发起')
      const ai = db.get('SELECT * FROM ai_jobs WHERE proposalId=?',prop.id)
      if (ai) {
        const source = evidence(db,found(db.get('SELECT * FROM files WHERE id=?',ai.fileId)))
        current(source.latest && ai.source===planSource(source.stamp,p,team(db,p)),
          '材料、成员或工作量已变化，请撤回提案后重新生成')
      }
      changePlan(c,p.id,prop.changes,false,!!ai && JSON.parse(ai.result).mode!=='reassign')
    } else {
      const it = getItem(db,prop.itemId)
      current(it.version === prop.baseVersion)
      const v = prop.changes
      const accepted = v.accepted ?? it.accepted
      if (v.shares) setShares(db,it.id,v.shares)
      db.run('UPDATE items SET accepted=?,stage=?,criteria=?,version=version+1,updatedAt=? WHERE id=?',
        accepted,accepted===100 ? 'done':'doing',v.criteria ?? it.criteria,Date.now(),it.id)
    }
  }
  db.run('UPDATE proposals SET status=?,closedAt=? WHERE id=?',decision,Date.now(),prop.id)
  audit(c,p.id,prop.kind+'.'+decision,prop.id)
  notify(db,p.id,members(db,p.id),'decision',prop.id,decision === 'approved' ? '变更已生效' : '提案已关闭，未修改原记录')
  return read(db,prop.id)
}

export function proposalRoutes(route) {
  for (const [name,kind] of Object.entries({
    'plan-proposals':'plan', corrections:'correction', disputes:'dispute', 'contribution-claims':'offline'
  })) {
    route('POST','/projects/:pid/'+name,c => propose(c,kind))
    route('POST','/'+name+'/:key/confirm',c => {
      found(c.db.get('SELECT 1 FROM proposals WHERE id=? AND kind=?',c.p.key,kind))
      return decide(c)
    })
  }
  route('GET','/projects/:pid/proposals',c => {
    project(c,c.p.pid)
    return c.db.all('SELECT id FROM proposals WHERE projectId=? ORDER BY rowid DESC',c.p.pid).map(r => read(c.db,r.id))
  })
  route('GET','/proposals/:key',c => {
    const row = read(c.db,c.p.key)
    project(c,row.projectId)
    return row
  })
}
