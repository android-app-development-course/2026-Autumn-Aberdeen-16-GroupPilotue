import { randomBytes } from 'node:crypto'
import { allowed, audit, bool, check, current, fields, found, hour, id, int, members, notify, project, str } from './core.js'

function managers(db, pid) {
  return db.all("SELECT userId FROM members WHERE projectId=? AND leftAt IS NULL AND role<>'member'", pid).map(m => m.userId)
}
function invitation({ db, uid }, code) {
  const inv = found(db.get(`SELECT i.*,p.name,p.groupName,p.requireApproval,p.archived FROM invitations i
    JOIN projects p ON p.id=i.projectId WHERE code=?`, str(code,64)))
  allowed(!inv.targetId || inv.targetId === uid)
  current(!inv.archived && !inv.revoked && inv.uses < inv.maxUses && inv.expiresAt > Date.now(), '邀请已失效')
  return inv
}
// Show the effective state even before the next join attempt closes an expired request.
function requests(db, filter, key) {
  return db.all(`SELECT j.*,p.name,u.account,u.displayName,i.revoked,i.expiresAt,i.uses,i.maxUses
    FROM joins j JOIN projects p ON p.id=j.projectId JOIN users u ON u.id=j.userId
    JOIN invitations i ON i.id=j.inviteId WHERE ${filter}=? ORDER BY j.rowid DESC`,key)
    .map(({ revoked,expiresAt,uses,maxUses,...request }) => {
      if (request.status==='pending' && (revoked || expiresAt<=Date.now() || uses>=maxUses)) request.status='expired'
      return request
    })
}
function join(c, request) {
  const { db } = c
  const { projectId: pid, userId, inviteId } = request
  const inv = db.get('SELECT * FROM invitations WHERE id=?', inviteId)
  invitation({ db, uid: userId }, inv.code)
  current(!members(db,pid).includes(userId), '已在项目中')
  db.run(`INSERT INTO members VALUES(?,?,'member',?,NULL)
    ON CONFLICT(projectId,userId) DO UPDATE SET role='member',joinedAt=excluded.joinedAt,leftAt=NULL`, pid,userId,Date.now())
  db.run('UPDATE invitations SET uses=uses+1 WHERE id=?', inviteId)
  db.run("UPDATE joins SET status='approved' WHERE id=?", request.id)
  audit(c,pid,'member.join',userId,{ inviteId })
  notify(db,pid,[userId,...managers(db,pid)],'member',userId,'成员已加入项目')
}
function remove(c, userId) {
  const { db, uid, p: { pid } } = c
  const p = project(c,pid,true)
  const member = found(db.get('SELECT role FROM members WHERE projectId=? AND userId=? AND leftAt IS NULL',pid,userId))
  allowed(member.role !== 'owner' && (uid === userId || p.role === 'owner' || (p.role === 'admin' && member.role === 'member')))
  current(!db.get(`SELECT 1 FROM items i WHERE projectId=? AND stage IN ('todo','doing','pending')
    AND (ownerId=? OR EXISTS(SELECT 1 FROM shares WHERE itemId=i.id AND userId=?))`,pid,userId,userId),
    '请先转交未完成任务和分摊')
  current(!db.get(`SELECT 1 FROM proposals p JOIN votes v ON v.proposalId=p.id
    WHERE p.projectId=? AND p.status='pending' AND v.userId=?`,pid,userId),'该成员仍有未决提案')
  db.run('UPDATE members SET leftAt=? WHERE projectId=? AND userId=?',Date.now(),pid,userId)
  db.run('UPDATE invitations SET revoked=1 WHERE projectId=? AND (targetId=? OR inviterId=?)',pid,userId,userId)
  audit(c,pid,uid === userId ? 'member.leave' : 'member.remove',userId)
  return { removed: userId }
}

export function projectRoutes(route) {
  route('POST','/courses',({ db, uid, b }) => {
    const courseId = id()
    const code = str(b.code,40), term = str(b.term,40)
    current(!db.get('SELECT 1 FROM courses WHERE ownerId=? AND code=? AND term=?',uid,code,term),'课程已存在')
    db.run('INSERT INTO courses VALUES(?,?,?,?,?)',courseId,uid,code,str(b.name),term)
    return db.get('SELECT * FROM courses WHERE id=?',courseId)
  })
  route('GET','/courses',({ db, uid }) => db.all(`SELECT * FROM courses c WHERE ownerId=? OR EXISTS(
    SELECT 1 FROM projects p JOIN members m ON m.projectId=p.id
    WHERE p.courseId=c.id AND m.userId=? AND m.leftAt IS NULL)`,uid,uid))
  route('POST','/projects',c => {
    const { db, uid, b } = c
    allowed(db.get('SELECT 1 FROM courses WHERE id=? AND ownerId=?',str(b.courseId),uid))
    const pid = id()
    db.run(`INSERT INTO projects(id,courseId,ownerId,name,groupName,totalPoints,requireApproval,createdAt)
      VALUES(?,?,?,?,?,?,?,?)`,pid,b.courseId,uid,str(b.name),str(b.groupName ?? '',80,0),
      int(b.totalPoints ?? 100,1,1000000),bool(b.requireApproval ?? false),Date.now())
    db.run("INSERT INTO members VALUES(?,?,'owner',?,NULL)",pid,uid,Date.now())
    audit(c,pid,'project.create',pid)
    return project(c,pid)
  })
  route('GET','/projects',({ db, uid }) => db.all(`SELECT p.*,m.role,
    (SELECT count(*) FROM items i WHERE i.projectId=p.id AND i.stage='pending') AS pendingCount
    FROM projects p JOIN members m ON p.id=m.projectId WHERE m.userId=? AND m.leftAt IS NULL`,uid))
  route('GET','/projects/:pid',c => project(c,c.p.pid))
  route('PATCH','/projects/:pid',c => {
    const { db, b, p:{ pid } } = c
    const p = project(c,pid,false,true)
    fields(b,['name','groupName','requireApproval','archived'])
    if ('archived' in b) allowed(p.role === 'owner')
    if (p.archived) current(b.archived === false,'请先取消归档')
    db.run('UPDATE projects SET name=?,groupName=?,requireApproval=?,archived=? WHERE id=?',
      str(b.name ?? p.name),str(b.groupName ?? p.groupName,80,0),
      bool(b.requireApproval ?? !!p.requireApproval),bool(b.archived ?? !!p.archived),pid)
    audit(c,pid,'project.update',pid,b)
    return project(c,pid)
  })
  route('GET','/projects/:pid/members',c => {
    project(c,c.p.pid)
    return c.db.all(`SELECT m.*,u.displayName,u.account,u.avatar,u.skills,u.availability FROM members m
      JOIN users u ON m.userId=u.id WHERE m.projectId=? AND m.leftAt IS NULL`,c.p.pid)
  })
  route('PATCH','/projects/:pid/members/:user',c => {
    const { db, b, p:{ pid,user } } = c
    allowed(project(c,pid,true,true).role === 'owner' && user !== c.uid)
    check(['admin','member'].includes(b.role),'角色无效')
    found(db.run('UPDATE members SET role=? WHERE userId=? AND projectId=? AND leftAt IS NULL',b.role,user,pid).changes)
    if (b.role === 'member') db.run('UPDATE invitations SET revoked=1 WHERE inviterId=? AND projectId=?',user,pid)
    audit(c,pid,'member.role',user,{ role:b.role })
    notify(db,pid,[user],'role',user,'项目角色已变更')
    return { role:b.role }
  })
  route('DELETE','/projects/:pid/members/:user',c => remove(c,c.p.user))
  route('POST','/projects/:pid/leave',c => remove(c,c.uid))

  route('POST','/projects/:pid/invitations',c => {
    const { db, b, uid, p:{ pid } } = c
    const p = project(c,pid,true,true)
    const target = b.account === undefined ? null :
      found(db.get('SELECT id FROM users WHERE account=?',str(b.account,64,2).toLowerCase())).id
    if (target) {
      current(!members(db,pid).includes(target),'该用户已加入')
      current(!db.get(`SELECT 1 FROM invitations WHERE projectId=? AND targetId=? AND revoked=0
        AND expiresAt>? AND uses<maxUses`,pid,target,Date.now()),'已发出邀请')
    }
    const key = id(), code = randomBytes(12).toString('base64url')
    db.run('INSERT INTO invitations VALUES(?,?,?,?,?,?,?,0,0)',key,pid,uid,target,code,
      Date.now()+int(b.hours ?? 72,1,720)*hour, target ? 1 : int(b.maxUses ?? 1,1,100))
    audit(c,pid,'invite.create',key,{ target })
    if (target) notify(db,pid,[target],'invitation',key,'邀请加入 '+p.name)
    return db.get('SELECT * FROM invitations WHERE id=?',key)
  })
  route('GET','/invitations',({ db,uid }) => db.all(`SELECT i.*,p.name FROM invitations i JOIN projects p
    ON p.id=i.projectId WHERE targetId=? AND revoked=0 AND uses<maxUses AND expiresAt>? AND archived=0`,uid,Date.now()))
  route('GET','/projects/:pid/invitations',c => {
    project(c,c.p.pid,false,true)
    return c.db.all(`SELECT i.*,u.account FROM invitations i LEFT JOIN users u ON u.id=i.targetId WHERE i.projectId=?`,c.p.pid)
  })
  route('DELETE','/invitations/:key',c => {
    const i = found(c.db.get('SELECT * FROM invitations WHERE id=?',c.p.key))
    if (c.uid !== i.targetId) project(c,i.projectId,true,true)
    else current(!found(c.db.get('SELECT archived FROM projects WHERE id=?',i.projectId)).archived,'项目已归档')
    c.db.run('UPDATE invitations SET revoked=1 WHERE id=?',i.id)
    audit(c,i.projectId,'invite.revoke',i.id)
    return { revoked:true }
  })
  route('POST','/invitations/resolve',c => invitation(c,c.b.code))
  route('POST','/projects/:pid/join',c => {
    const { db,uid,p:{ pid } } = c
    const i = invitation(c,c.b.code)
    allowed(i.projectId === pid)
    current(!members(db,pid).includes(uid),'已经加入项目')
    db.run(`UPDATE joins SET status='expired' WHERE userId=? AND projectId=? AND status='pending'
      AND inviteId IN (SELECT id FROM invitations WHERE revoked=1 OR uses>=maxUses OR expiresAt<=?)`,uid,pid,Date.now())
    current(!db.get("SELECT 1 FROM joins WHERE userId=? AND projectId=? AND status='pending'",uid,pid),'已申请加入')
    const key = id()
    db.run("INSERT INTO joins VALUES(?,?,?,?,'pending',?)",key,pid,uid,i.id,Date.now())
    if (i.requireApproval) {
      audit(c,pid,'join.request',key)
      notify(db,pid,managers(db,pid),'join',key,'收到新的加入申请')
    } else join(c,{ id:key, projectId:pid, userId:uid, inviteId:i.id })
    return db.get('SELECT * FROM joins WHERE id=?',key)
  })
  route('GET','/me/joins',({ db,uid }) => requests(db,'j.userId',uid))
  route('GET','/projects/:pid/joins',c => {
    project(c,c.p.pid,false,true)
    return requests(c.db,'j.projectId',c.p.pid)
  })
  route('POST','/joins/:key/decision',c => {
    const { db,b } = c
    const r = found(db.get('SELECT * FROM joins WHERE id=?',c.p.key))
    project(c,r.projectId,true,true)
    current(r.status === 'pending')
    if (bool(b.approve)) join(c,r)
    else {
      db.run("UPDATE joins SET status='rejected' WHERE id=?",r.id)
      notify(db,r.projectId,[r.userId],'join',r.id,'加入申请未通过')
    }
    audit(c,r.projectId,'join.decision',r.id,{ approve:b.approve })
    return db.get('SELECT * FROM joins WHERE id=?',r.id)
  })
}
