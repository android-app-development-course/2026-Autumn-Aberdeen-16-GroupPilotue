import { allowed, audit, check, current, fields, found, id, int, project, str } from './core.js'
import { detail, getItem } from './tasks.js'
import { checkFile } from './settlement.js'

function task(c,write=false) {
  const it = detail(c.db,getItem(c.db,c.p.key))
  const p = project(c,it.projectId,write)
  if (write) {
    allowed(it.ownerId===c.uid || it.shares[c.uid] || p.role!=='member')
    current(['todo','doing'].includes(it.stage),'任务已提交或已验收')
  }
  return it
}
export function createCheckpoint(c) {
  const { db,b,uid } = c
  const it = task(c,true)
  fields(b,['title','target','unit'])
  allowed(it.ownerId===uid || it.shares[uid])
  const key = id()
  db.run(`INSERT INTO checkpoints(id,itemId,userId,title,unit,target,updatedAt)
    VALUES(?,?,?,?,?,?,?)`,key,it.id,uid,str(b.title,250),str(b.unit,20),int(b.target,1,1000000),Date.now())
  audit(c,it.projectId,'checkpoint.create',key,{ itemId:it.id })
  return db.get('SELECT * FROM checkpoints WHERE id=?',key)
}

export function recordProgress(c) {
  const { db,b,uid } = c
  const it = task(c,true)
  fields(b,['checkpointId','version','achieved','note','fileId'])
  if (b.fileId !== undefined) checkFile(db,it.projectId,b.fileId)
  let achieved = null
  if (b.checkpointId !== undefined) {
    const point = found(db.get('SELECT * FROM checkpoints WHERE id=? AND itemId=?',str(b.checkpointId),it.id))
    allowed(point.userId===uid)
    current(point.version===b.version)
    achieved = int(b.achieved,0,point.target)
    db.run('UPDATE checkpoints SET achieved=?,version=version+1,updatedAt=? WHERE id=?',achieved,Date.now(),point.id)
  } else check(b.achieved === undefined && b.version === undefined,'请指定对应的细则')
  const key = id()
  db.run('INSERT INTO progress_events VALUES(?,?,?,?,?,?,?,?)',key,it.id,uid,b.checkpointId ?? null,
    achieved,str(b.note ?? '',3000,achieved===null ? 1 : 0),b.fileId ?? null,Date.now())
  if (it.stage==='todo')
    db.run("UPDATE items SET stage='doing',version=version+1,updatedAt=? WHERE id=?",Date.now(),it.id)
  audit(c,it.projectId,'progress.update',key,{ itemId:it.id,achieved })
  return detail(db,getItem(db,it.id))
}

export function progressRoutes(route) {
  route('POST','/items/:key/checkpoints',createCheckpoint)
  route('POST','/items/:key/progress',recordProgress)
  route('GET','/items/:key/progress',c => c.db.all(
    'SELECT * FROM progress_events WHERE itemId=? ORDER BY rowid DESC',task(c).id))
}
