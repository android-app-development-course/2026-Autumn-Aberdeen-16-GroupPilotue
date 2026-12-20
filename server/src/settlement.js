import { allowed, audit, check, current, digest, fields, found, id, int, json, members, notify, project, str } from './core.js'
import { detail, getItem, items } from './tasks.js'

export function checkFile(db,pid,key) {
  const file = found(db.get('SELECT * FROM files WHERE id=?',str(key)))
  allowed(file.projectId === pid)
  return file
}
export function settlement(db,pid) {
  const people = db.all(`SELECT m.userId,u.displayName,m.leftAt FROM members m
    JOIN users u ON u.id=m.userId WHERE projectId=? ORDER BY m.joinedAt`,pid)
  const rows = items(db,pid)
  const disputes = new Set(db.all("SELECT itemId FROM proposals WHERE projectId=? AND kind='dispute' AND status='pending'",pid)
    .map(r => r.itemId))
  // Fixed point: accepted in percent and shares in basis points, 1 point = 1,000,000 units.
  let total = 0
  const lines = rows.map(it => {
    const status = disputes.has(it.id) ? 'disputed' : it.stage === 'pending' ? 'pending' :
      it.accepted === null ? 'unreviewed' : 'confirmed'
    const accepted = status === 'confirmed' ? it.accepted : 0
    const units = it.points * accepted * 10000
    total += units
    const last = db.get(`SELECT id,submitterId,fileId,reviewerId,reviewedAt,reason FROM submissions
      WHERE itemId=? ORDER BY rowid DESC LIMIT 1`,it.id) ?? null
    return { itemId:it.id, title:it.title, basePoints:it.points, accepted:it.accepted, status,
      shares:it.shares, credited:units/1e6, submission:last }
  })
  const scores = people.map(person => {
    let sum = 0
    const breakdown = []
    for (const line of lines) {
      const share = line.shares[person.userId]
      if (!share) continue
      const units = line.status === 'confirmed' ? line.basePoints*line.accepted*Math.round(share*100) : 0
      sum += units
      breakdown.push({ itemId:line.itemId, basePoints:line.basePoints, accepted:line.accepted, share,
        status:line.status, score:units/1e6 })
    }
    return { ...person, score:sum/1e6, percent:total ? sum*100/total : null, breakdown }
  })
  return { projectId:pid, total:total/1e6, members:scores, items:lines }
}
function normalizedShares(shares) {
  const out = {}
  for (const [user, value] of Object.entries(shares ?? {})) {
    const basis = Math.round(Number(value) * 100)
    if (basis > 0) out[user] = basis
  }
  return out
}
function equalShares(left, right) {
  const a = normalizedShares(left), b = normalizedShares(right)
  const users = new Set([...Object.keys(a), ...Object.keys(b)])
  return [...users].every(user => (a[user] ?? 0) === (b[user] ?? 0))
}
function shareSum(shares) {
  return Object.values(shares ?? {}).reduce((sum, value) => sum + Math.round(Number(value) * 100), 0)
}

/**
 * Traceable settlement report. Every displayed number is recomputed from the
 * official line records; approved corrections and submissions are kept as evidence.
 */
export function contributionReport(db, pid, now = Date.now()) {
  const p = found(db.get('SELECT * FROM projects WHERE id=?', pid))
  const base = settlement(db, pid)
  const rows = new Map(items(db, pid).map(it => [it.id, it]))
  const issues = []
  const lines = base.items.map(line => {
    const it = rows.get(line.itemId)
    const submissions = db.all(`SELECT id,submitterId,fileId,link,text,note,accepted,reviewerId,reviewedAt,
      reason,createdAt,shareSnapshot FROM submissions WHERE itemId=? ORDER BY rowid`, line.itemId)
      .map(row => ({ ...row, shareSnapshot: row.shareSnapshot ? JSON.parse(row.shareSnapshot) : null }))
    const cases = db.all(`SELECT id,kind,authorId,status,reason,changes,before,baseVersion,createdAt,closedAt
      FROM proposals WHERE projectId=? AND itemId=? AND kind<>'plan' ORDER BY rowid`, pid, line.itemId)
      .map(row => ({ ...row, changes: JSON.parse(row.changes), before: JSON.parse(row.before),
        votes: db.all('SELECT userId,decision,decidedAt FROM votes WHERE proposalId=?', row.id) }))
    const reviewed = submissions.filter(s => s.accepted !== null)
    const latestReview = reviewed.at(-1)
    const approved = cases.filter(caseRow => caseRow.status === 'approved')
    const last = kind => approved.filter(caseRow => kind(caseRow)).sort((a, b) => (a.closedAt ?? 0) - (b.closedAt ?? 0)).at(-1)
    const acceptedCase = last(caseRow => caseRow.kind === 'correction' && caseRow.changes.accepted !== undefined)
    const sharesCase = last(caseRow => caseRow.changes.shares !== undefined)
    let acceptedBasis = null, sharesBasis = null
    if (shareSum(line.shares) !== 10000) issues.push(`${line.title}：正式分摊合计不是 100%`)
    if (line.status === 'confirmed') {
      if (acceptedCase && (!latestReview || acceptedCase.closedAt >= latestReview.reviewedAt)) {
        acceptedBasis = { source: 'correction', id: acceptedCase.id, value: acceptedCase.changes.accepted }
        if (line.accepted !== acceptedCase.changes.accepted) issues.push(`${line.title}：验收比例与已批准修正不一致`)
      } else if (latestReview) {
        acceptedBasis = { source: 'submission', id: latestReview.id, value: latestReview.accepted }
        if (line.accepted !== latestReview.accepted) issues.push(`${line.title}：验收比例与验收记录不一致`)
      } else issues.push(`${line.title}：已确认但缺少验收或修正记录`)
    }
    if (sharesCase && (!latestReview || sharesCase.closedAt >= (latestReview.reviewedAt ?? 0))) {
      sharesBasis = { source: sharesCase.kind, id: sharesCase.id, value: sharesCase.changes.shares }
      if (!equalShares(line.shares, sharesCase.changes.shares)) issues.push(`${line.title}：分摊与已批准提案不一致`)
    } else if (latestReview?.shareSnapshot) {
      sharesBasis = { source: 'reviewSnapshot', id: latestReview.id, value: latestReview.shareSnapshot }
      if (!equalShares(line.shares, latestReview.shareSnapshot)) issues.push(`${line.title}：分摊与验收快照不一致`)
    }
    return { ...line, formula: line.status === 'confirmed'
        ? `${line.basePoints} × ${line.accepted}% × 100% = ${line.credited}`
        : line.status === 'disputed' ? '争议未决，暂不计分' : '尚未确认，暂不计分',
      submissions, cases, acceptedBasis, sharesBasis }
  })
  const totalUnits = lines.reduce((sum, line) => sum + (line.status === 'confirmed'
    ? line.basePoints * line.accepted * 10000 : 0), 0)
  const recomputedTotal = totalUnits / 1e6
  if (Math.abs(recomputedTotal - base.total) > 1e-9) issues.push('全组确认积分合计与原始任务记录不一致')
  const members = base.members.map(member => {
    const breakdown = member.breakdown.map(part => ({
      ...part,
      formula: part.status === 'confirmed'
        ? `${part.basePoints} × ${part.accepted}% × ${part.share}% = ${part.score}`
        : part.status === 'disputed' ? '争议未决，暂不计分' : '尚未确认，暂不计分'
    }))
    const units = lines.reduce((sum, line) => {
      if (line.status !== 'confirmed') return sum
      const share = Math.round((line.shares[member.userId] ?? 0) * 100)
      return sum + line.basePoints * line.accepted * share
    }, 0)
    const score = units / 1e6
    const percent = totalUnits ? units * 100 / totalUnits : null
    if (Math.abs(score - member.score) > 1e-9) issues.push(`${member.displayName}：个人积分复算不一致`)
    if ((percent === null) !== (member.percent === null) ||
      (percent !== null && Math.abs(percent - member.percent) > 1e-9))
      issues.push(`${member.displayName}：贡献占比复算不一致`)
    return { ...member, score, percent, breakdown, recomputed: { units, score, percent } }
  })
  return {
    name: p.name, group: p.groupName, version: p.planVersion,
    projectId: pid, project: { id: p.id, name: p.name, groupName: p.groupName, planVersion: p.planVersion, archived: !!p.archived },
    planVersion: p.planVersion, generatedAt: now, rule: '基础分 × 已验收比例 × 实际分摊比例，待验收和争议不计入。占比不等同于课程成绩。',
    total: base.total, members, items: lines,
    verification: {
      ok: issues.length === 0, checkedAt: now, recomputedTotal, issues,
      basis: '按正式任务记录逐项复算：基础分 × 验收比例 × 分摊比例；并核对最近验收记录、验收快照及已批准修正/线下贡献。'
    }
  }
}
function submit(c) {
  const { db,b,uid } = c
  fields(b,['fileId','link','text','note','version'])
  const it = detail(db,getItem(db,c.p.key))
  const pid = it.projectId
  project(c,pid,true)
  allowed(it.ownerId === uid || it.shares[uid])
  check(['fileId','link','text'].filter(k => b[k] != null).length === 1,'请提交一份文件、链接或文字')
  const file = b.fileId == null ? null : checkFile(db,pid,b.fileId)
  const link = b.link == null ? null : str(b.link,2048)
  if (link) check(URL.canParse(link) && ['https:','http:'].includes(new URL(link).protocol),'无效链接')
  const text = b.text == null ? null : str(b.text,50000)
  const fingerprint = digest(json([file?.sha256,link,text]))
  const previous = db.get('SELECT * FROM submissions WHERE itemId=? AND fingerprint=?',it.id,fingerprint)
  if (previous) return previous
  if (file) {
    // Content identity survives renaming, separate uploads and new file versions.
    current(!db.get(`SELECT 1 FROM submissions s JOIN items i ON i.id=s.itemId
      WHERE i.projectId=? AND s.fingerprint=?`,pid,fingerprint),
      '同一文件已在本项目提交，不能重复计分')
  }
  if (b.version !== undefined) current(it.version === b.version)
  current(['todo','doing'].includes(it.stage),'已提交或已完成')
  current(!db.get("SELECT 1 FROM proposals WHERE itemId=? AND status='pending'",it.id),'请先处理未决提案')
  current(it.blockedBy.length === 0,'前置任务尚未全部验收')
  const key = id()
  db.run(`INSERT INTO submissions(id,itemId,submitterId,fileId,link,text,note,fingerprint,createdAt)
    VALUES(?,?,?,?,?,?,?,?,?)`,key,it.id,uid,file?.id ?? null,link,text,str(b.note ?? '',2000,0),fingerprint,Date.now())
  db.run("UPDATE items SET stage='pending',accepted=NULL,version=version+1,updatedAt=? WHERE id=?",Date.now(),it.id)
  audit(c,pid,'submission.create',key,{ itemId:it.id, fileId:file?.id })
  notify(db,pid,members(db,pid).filter(user => user !== uid),'review',key,'等待验收 '+it.title)
  return db.get('SELECT * FROM submissions WHERE id=?',key)
}
function confirm(c) {
  const { db,b,uid } = c
  fields(b,['accepted','reason'])
  const s = found(db.get('SELECT * FROM submissions WHERE id=?',c.p.key))
  const it = detail(db,getItem(db,s.itemId))
  const pid = it.projectId
  project(c,pid,true)
  allowed(uid !== s.submitterId)
  current(s.accepted === null && it.stage === 'pending','已验收，不能重复确认')
  current(it.blockedBy.length === 0,'请先解决依赖阻塞')
  const accepted = int(b.accepted,0,100)
  check([0,50,100].includes(accepted),'验收档位为 0、50 或 100')
  const reason = str(b.reason ?? '',2000,0)
  db.run(`UPDATE submissions SET accepted=?,reviewerId=?,reviewedAt=?,reason=?,shareSnapshot=? WHERE id=?`,
    accepted,uid,Date.now(),reason,json(it.shares),s.id)
  db.run(`UPDATE items SET stage=?,accepted=?,version=version+1,updatedAt=? WHERE id=?`,
    accepted === 100 ? 'done':'doing',accepted,Date.now(),it.id)
  audit(c,pid,'submission.review',s.id,{ accepted,reason,itemId:it.id,shares:it.shares })
  notify(db,pid,[s.submitterId,it.ownerId,...Object.keys(it.shares)],'reviewed',s.id,it.title+' 验收 '+accepted+'%')
  return settlement(db,pid)
}
export function settlementRoutes(route) {
  route('POST','/items/:key/submissions',submit)
  route('GET','/items/:key/submissions',c => {
    const it = getItem(c.db,c.p.key)
    project(c,it.projectId)
    return c.db.all('SELECT * FROM submissions WHERE itemId=? ORDER BY rowid DESC',it.id)
      .map(s => ({ ...s,shareSnapshot:JSON.parse(s.shareSnapshot) }))
  })
  route('POST','/submissions/:key/confirm',confirm)
  route('GET','/projects/:pid/settlement',c => {
    project(c,c.p.pid)
    return settlement(c.db,c.p.pid)
  })
  route('GET','/projects/:pid/settlement/:user',c => {
    project(c,c.p.pid)
    return found(settlement(c.db,c.p.pid).members.find(m => m.userId === c.p.user))
  })
  route('GET','/projects/:pid/report',c => {
    const p = project(c,c.p.pid)
    c.res.setHeader('Content-Disposition','attachment; filename="GroupPilot-'+p.id+'.json"')
    const history = c.db.all(`SELECT id,kind,itemId,authorId,reason,fileId,status,changes,closedAt
      FROM proposals WHERE projectId=? ORDER BY createdAt`,p.id).map(r => ({ ...r,changes:JSON.parse(r.changes) }))
    return { ...contributionReport(c.db,p.id), history }
  })
}
