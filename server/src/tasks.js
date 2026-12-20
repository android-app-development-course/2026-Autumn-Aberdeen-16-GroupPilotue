import { allowed, audit, check, current, fields, found, id, int, json, members, notify, project, str } from './core.js'

const attributes = ['title','description','ownerId','points','criteria','dueAt','delivery','location','shares','dependencies']
export const active = "stage NOT IN ('deleted','split')"
export const getItem = (db, itemId) => found(db.get('SELECT * FROM items WHERE id=? AND '+active,itemId))
export function detail(db, row) {
  const shares = Object.fromEntries(db.all('SELECT * FROM shares WHERE itemId=?',row.id).map(s => [s.userId,s.basisPoints/100]))
  const dependencies = db.all('SELECT prerequisiteId FROM dependencies WHERE itemId=?',row.id).map(d => d.prerequisiteId)
  const blockedBy = dependencies.filter(k => db.get('SELECT accepted FROM items WHERE id=?',k).accepted !== 100 ||
    db.get("SELECT 1 FROM proposals WHERE itemId=? AND kind='dispute' AND status='pending'",k))
  const checkpoints = db.all('SELECT * FROM checkpoints WHERE itemId=? ORDER BY rowid',row.id)
  return { ...row, shares, dependencies, blockedBy, checkpoints }
}
export function items(db,pid) {
  return db.all('SELECT * FROM items WHERE projectId=? AND '+active+' ORDER BY no',pid).map(row => detail(db,row))
}
export function validateShares(shares, people) {
  check(shares && typeof shares === 'object' && !Array.isArray(shares),'请填写实际分摊')
  let total = 0
  for (const [user,value] of Object.entries(shares)) {
    check(people.includes(user),'分摊对象必须属于项目')
    check(typeof value === 'number' && value > 0 && value <= 100 && Math.abs(Math.round(value*100)-value*100)<1e-8,
      '分摊以百分数填写，最多两位小数')
    total += int(Math.round(value*100),1,10000)
  }
  check(total === 10000,'分摊合计必须为 100%')
}
export function setShares(db,key,shares) {
  db.run('DELETE FROM shares WHERE itemId=?',key)
  for (const [user,value] of Object.entries(shares))
    db.run('INSERT INTO shares VALUES(?,?,?)',key,user,Math.round(value*100))
}
function spec(db,pid,b) {
  const people = members(db,pid)
  check(people.includes(b.ownerId),'负责人必须在项目内')
  validateShares(b.shares,people)
  const deps = b.dependencies ?? []
  check(Array.isArray(deps) && deps.length <= 100 && new Set(deps).size === deps.length,'依赖列表无效')
  for (const dep of deps) check(getItem(db,str(dep)).projectId === pid,'依赖必须在同一项目')
  return {
    title:str(b.title), description:str(b.description ?? '',4000,0), ownerId:b.ownerId,
    points:int(b.points,1,1000000), criteria:str(b.criteria,4000),
    dueAt:b.dueAt == null ? null : int(b.dueAt,1,8640000000000000),
    delivery:str(b.delivery ?? '',200,0), location:str(b.location ?? '',500,0),
    shares:b.shares, dependencies:deps
  }
}
function bind(db,key,v) {
  setShares(db,key,v.shares)
  db.run('DELETE FROM dependencies WHERE itemId=?',key)
  for (const dep of v.dependencies) {
    check(key !== dep,'不允许自依赖')
    db.run('INSERT INTO dependencies VALUES(?,?)',key,dep)
  }
}
function insert(db,pid,b,parent=null) {
  fields(b,attributes)
  const v = spec(db,pid,b), key = id()
  const no = db.get('SELECT coalesce(max(no),0)+1 AS n FROM items WHERE projectId=?',pid).n
  db.run(`INSERT INTO items(id,projectId,no,title,description,ownerId,points,criteria,dueAt,delivery,location,stage,parentId,updatedAt)
    VALUES(?,?,?,?,?,?,?,?,?,?,?,'todo',?,?)`,key,pid,no,v.title,v.description,v.ownerId,v.points,v.criteria,
    v.dueAt,v.delivery,v.location,parent,Date.now())
  bind(db,key,v)
  return key
}
function validatePlan(db,pid) {
  const project = db.get('SELECT totalPoints FROM projects WHERE id=?',pid)
  const rows = items(db,pid)
  check(rows.reduce((sum,it) => sum + it.points,0) <= project.totalPoints,'超过项目基础分预算')
  const pending = new Set(), visited = new Set()
  const graph = new Map(rows.map(row => [row.id,row.dependencies]))
  function visit(key) {
    if (visited.has(key)) return
    check(!pending.has(key) && graph.has(key),'任务依赖存在环路或失效')
    pending.add(key)
    for (const dep of graph.get(key)) visit(dep)
    pending.delete(key)
    visited.add(key)
  }
  for (const key of graph.keys()) visit(key)
  return rows
}
function snapshot(c,pid,action,key) {
  const rows = validatePlan(c.db,pid)
  const version = c.db.get('UPDATE projects SET planVersion=planVersion+1 WHERE id=? RETURNING planVersion',pid).planVersion
  c.db.run('INSERT INTO plans VALUES(?,?,?,?,?)',pid,version,c.uid,json(rows),Date.now())
  audit(c,pid,action,key,{ version })
}
function editable(db,it) {
  current(!db.get('SELECT 1 FROM submissions WHERE itemId=?',it.id),'已有提交，请使用修正流程')
}

// Preview with a savepoint so creation and approval validate exactly the same graph and budget.
export function changePlan(c,pid,changes,preview,additions=false) {
  const { db } = c
  check(Array.isArray(changes) && changes.length > 0 && changes.length <= 50,'提案需要 1 到 50 项变更')
  const seen = new Set(), affected = new Set(), before = []
  const inserted = []
  if (preview) db.run('SAVEPOINT preview')
  for (const change of changes) {
    if (additions) {
      fields(change,['add','after'])
      const { add,after } = change
      fields(add,attributes.filter(k=>k!=='dependencies'))
      check(Array.isArray(after) && after.length<=inserted.length,'请检查前置任务编号')
      const dependencies = after.map(n=>inserted[int(n,1,inserted.length)-1])
      const key = insert(db,pid,{ ...add,dependencies })
      check(add.shares[add.ownerId]>0,'负责人必须有分摊比例')
      for (const member of Object.keys(add.shares)) affected.add(member)
      inserted.push(key)
      continue
    }
    fields(change,['itemId','patch','split','remove'])
    const it = detail(db,getItem(db,str(change.itemId)))
    check(it.projectId === pid && !seen.has(it.id),'项目不匹配或重复变更')
    seen.add(it.id)
    // A partially reviewed task can be handed over. Past reviews keep their original snapshots.
    if (it.accepted !== null && it.accepted < 100 && change.patch) {
      fields(change.patch,['ownerId','shares','dueAt','delivery','location'])
      current(!db.get("SELECT 1 FROM proposals WHERE itemId=? AND status='pending'",it.id),'请先处理未决修正')
    } else editable(db,it)
    before.push(it)
    const collect = row => [row.ownerId,...Object.keys(row.shares)].forEach(user => affected.add(user))
    collect(it)
    check(Object.keys(change).length === 2,'每个变更只能指定一种操作')
    if ('patch' in change) {
      fields(change.patch,attributes)
      const v = spec(db,pid,{ ...it,...change.patch })
      collect(v)
      if (it.accepted > 0) {
        // Keep earned credit fixed. Reallocating it requires a separate correction with the reviewer.
        check(!change.patch.shares,'已部分验收的分摊请走修正提案')
      }
      db.run(`UPDATE items SET title=?,description=?,ownerId=?,points=?,criteria=?,dueAt=?,delivery=?,location=?,
        version=version+1,updatedAt=? WHERE id=?`,v.title,v.description,v.ownerId,v.points,v.criteria,v.dueAt,
        v.delivery,v.location,Date.now(),it.id)
      bind(db,it.id,v)
    } else {
      const children = change.split
      check(change.remove === true || (Array.isArray(children) && children.length >= 2 && children.length <= 30),'拆分需要 2 到 30 个子项')
      const next = db.all('SELECT itemId FROM dependencies WHERE prerequisiteId=?',it.id)
      current(!next.length || !!children,'请先移除下游依赖')
      db.run('UPDATE items SET stage=?,version=version+1,updatedAt=? WHERE id=?',children ? 'split':'deleted',Date.now(),it.id)
      db.run('DELETE FROM dependencies WHERE itemId=?',it.id)
      if (!children) continue
      const keys = children.map(child => {
        fields(child,attributes)
        const key = insert(db,pid,{ ...child, dependencies:child.dependencies ?? it.dependencies },it.id)
        collect(child)
        return key
      })
      check(children.reduce((sum,ch) => sum+ch.points,0) === it.points,'子任务基础分合计必须等于原任务')
      for (const d of next) {
        const dependent = detail(db,getItem(db,d.itemId))
        editable(db,dependent)
        collect(dependent)
        db.run('DELETE FROM dependencies WHERE itemId=? AND prerequisiteId=?',d.itemId,it.id)
        for (const key of keys) db.run('INSERT INTO dependencies VALUES(?,?)',d.itemId,key)
        db.run('UPDATE items SET version=version+1,updatedAt=? WHERE id=?',Date.now(),d.itemId)
      }
    }
  }
  if (preview) {
    validatePlan(db,pid)
    db.run('ROLLBACK TO preview')
    db.run('RELEASE preview')
  } else {
    snapshot(c,pid,'plan.apply',inserted[0] ?? changes[0].itemId)
    inserted.forEach((key,i)=>{
      const { shares,title } = changes[i].add
      notify(db,pid,Object.keys(shares),'assignment',key,'收到新任务 '+title)
    })
  }
  return { before, affected:[...affected] }
}

export function taskRoutes(route) {
  route('GET','/tasks',({ db,uid }) => db.all(`SELECT i.* FROM items i JOIN members m ON m.projectId=i.projectId
    JOIN projects p ON p.id=i.projectId WHERE m.userId=? AND m.leftAt IS NULL AND p.archived=0 AND `+active,uid)
    .map(row => detail(db,row)).filter(row => row.ownerId===uid || row.shares[uid]))
  route('GET','/projects/:pid/items',c => {
    project(c,c.p.pid)
    return items(c.db,c.p.pid)
  })
  route('GET','/items/:key',c => {
    const it = getItem(c.db,c.p.key)
    project(c,it.projectId)
    return detail(c.db,it)
  })
  route('POST','/projects/:pid/items',c => {
    const { db,b,p:{ pid } } = c
    project(c,pid,true,true)
    const key = insert(db,pid,b)
    snapshot(c,pid,'item.create',key)
    notify(db,pid,[b.ownerId,...Object.keys(b.shares)],'assignment',key,'收到新任务 '+b.title)
    return detail(db,getItem(db,key))
  })
  route('PATCH','/items/:key',c => {
    const { db,b,uid } = c
    const it = detail(db,getItem(db,c.p.key))
    const p = project(c,it.projectId,true)
    allowed(p.role !== 'member' || it.ownerId === uid || it.shares[uid])
    fields(b,['stage','version'])
    current(it.version === b.version)
    editable(db,it)
    check(['todo','doing'].includes(b.stage),'分工调整请走计划提案')
    db.run('UPDATE items SET stage=?,version=version+1,updatedAt=? WHERE id=?',b.stage,Date.now(),it.id)
    audit(c,p.id,'item.stage',it.id,b)
    return detail(db,getItem(db,it.id))
  })
  route('GET','/projects/:pid/plans',c => {
    project(c,c.p.pid)
    return c.db.all('SELECT * FROM plans WHERE projectId=? ORDER BY version DESC',c.p.pid)
      .map(r => ({ ...r,snapshot:JSON.parse(r.snapshot) }))
  })
}
