import { found, hour, int, notify, project } from './core.js'

export function reminders(db,now = Date.now()) {
  const rows = db.all(`SELECT DISTINCT i.id,i.title,i.dueAt,i.projectId,m.userId,u.reminderHours,
    EXISTS(SELECT 1 FROM dependencies d JOIN items x ON d.prerequisiteId=x.id WHERE d.itemId=i.id
      AND (x.accepted IS NOT 100 OR EXISTS(SELECT 1 FROM proposals q WHERE q.itemId=x.id
        AND q.status='pending' AND q.kind='dispute'))) AS blocked
    FROM items i JOIN projects p ON i.projectId=p.id JOIN members m ON m.projectId=p.id
    JOIN users u ON u.id=m.userId WHERE m.leftAt IS NULL AND p.archived=0 AND u.reminderHours>0
    AND i.stage IN ('todo','doing') AND (m.userId=i.ownerId OR EXISTS(
      SELECT 1 FROM shares s WHERE s.itemId=i.id AND s.userId=m.userId))`)
  for (const r of rows) {
    const due = r.dueAt !== null && r.dueAt-now<=24*hour
    if (!due && !r.blocked) continue
    const prev = db.get(`SELECT max(createdAt) AS t FROM notifications WHERE userId=? AND subjectId=?
      AND kind IN ('blocked','due')`,r.userId,r.id)
    if (prev.t && now-prev.t < r.reminderHours*hour) continue
    const kind = r.blocked ? 'blocked':'due'
    const prefix = r.blocked ? '前置任务阻塞' : r.dueAt<now ? '已逾期':'即将到期'
    notify(db,r.projectId,[r.userId],kind,r.id,prefix+' '+r.title,r.id+':'+Math.floor(now/hour))
  }
}
export function notificationRoutes(route) {
  route('GET','/notifications',c => c.db.all(`SELECT * FROM notifications WHERE userId=?
    ORDER BY rowid DESC LIMIT 500`,c.uid))
  route('POST','/notifications/:key/read',c => {
    found(c.db.run('UPDATE notifications SET readAt=coalesce(readAt,?) WHERE id=? AND userId=?',
      Date.now(),c.p.key,c.uid).changes)
    return { read:true }
  })
  route('GET','/me/reminders',c => c.db.get('SELECT reminderHours FROM users WHERE id=?',c.uid))
  route('PATCH','/me/reminders',c => {
    const h = int(c.b.reminderHours,0,168)
    c.db.run('UPDATE users SET reminderHours=? WHERE id=?',h,c.uid)
    return { reminderHours:h }
  })
  route('GET','/projects/:pid/audit',c => {
    project(c,c.p.pid)
    const after = int(Number(c.query.get('after') ?? 0),0,Number.MAX_SAFE_INTEGER)
    return c.db.all('SELECT * FROM audit WHERE projectId=? AND sequence>? ORDER BY sequence LIMIT 500',c.p.pid,after)
      .map(r => ({ ...r,details:JSON.parse(r.details) }))
  })
}
