import { createRequire } from 'node:module'
import { mkdirSync, readFileSync, readdirSync } from 'node:fs'
import { resolve, join } from 'node:path'
import { randomUUID, createHash } from 'node:crypto'

export const dataDir = resolve(process.env.DATA_DIR || join(import.meta.dirname, '../data'))
export const id = randomUUID
export const digest = input => createHash('sha256').update(input).digest('hex')
export const hour = 3600000
export const json = JSON.stringify

export function openStore(dir = dataDir) {
  const uploads = join(dir, 'uploads')
  mkdirSync(uploads, { recursive: true })
  const { DatabaseSync } = createRequire(import.meta.url)('node:sqlite')
  const db = new DatabaseSync(join(dir, 'group.sqlite'))
  db.exec('PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000; PRAGMA journal_mode=WAL')
  const store = {
    uploads,
    get: (sql, ...args) => db.prepare(sql).get(...args),
    all: (sql, ...args) => db.prepare(sql).all(...args),
    run: (sql, ...args) => db.prepare(sql).run(...args),
    close: () => db.close(),
    // No awaits inside a transaction. Password hashing, upload inspection and parsing run separately.
    tx(fn) {
      db.exec('BEGIN IMMEDIATE')
      try {
        const value = fn()
        if (value?.then) throw Error('Asynchronous database transaction')
        db.exec('COMMIT')
        return value
      } catch (error) {
        db.exec('ROLLBACK')
        throw error
      }
    }
  }
  const migrations = join(import.meta.dirname, '../migrations')
  store.tx(() => {
    db.exec('CREATE TABLE IF NOT EXISTS migrations (name TEXT PRIMARY KEY, appliedAt INTEGER NOT NULL)')
    for (const name of readdirSync(migrations).filter(n => n.endsWith('.sql')).sort()) {
      if (store.get('SELECT 1 FROM migrations WHERE name=?', name)) continue
      db.exec(readFileSync(join(migrations, name), 'utf8'))
      store.run('INSERT INTO migrations VALUES (?,?)', name, Date.now())
    }
  })
  return store
}

export class ApiError extends Error {
  constructor(status, code, message, details = null) {
    super(message)
    Object.assign(this, { status, code, details })
  }
}
export function check(condition, message, status = 400, code = 'INVALID_INPUT') {
  if (!condition) throw new ApiError(status, code, message)
}
export function allowed(condition) {
  check(condition, '没有操作权限', 403, 'FORBIDDEN')
}
export function current(condition, message = '状态已变化，请刷新后重试') {
  check(condition, message, 409, 'CONFLICT')
}
export function found(value) {
  check(value, '记录不存在', 404, 'NOT_FOUND')
  return value
}
export function str(value, max = 120, min = 1) {
  check(typeof value === 'string' && value.trim().length >= min && value.trim().length <= max &&
    !value.includes('\0'), `文本长度应为 ${min} 到 ${max}`)
  return value.trim()
}
export function int(value, min, max) {
  check(Number.isSafeInteger(value) && value >= min && value <= max, `请输入 ${min} 到 ${max} 的整数`)
  return value
}
export function bool(value) {
  check(typeof value === 'boolean', '请输入布尔值')
  return Number(value)
}
export function fields(obj, names) {
  check(obj && typeof obj === 'object' && !Array.isArray(obj), '需要 JSON 对象')
  for (const k of Object.keys(obj)) check(names.includes(k), '不支持的字段 ' + k)
}
export function members(db, pid) {
  return db.all('SELECT userId FROM members WHERE projectId=? AND leftAt IS NULL', pid).map(m => m.userId)
}
export function project({ db, uid }, pid, write = false, manage = false) {
  const p = found(db.get('SELECT * FROM projects WHERE id=?', pid))
  const m = db.get('SELECT role FROM members WHERE projectId=? AND userId=? AND leftAt IS NULL', pid, uid)
  allowed(m && (!manage || m.role !== 'member'))
  if (write) current(!p.archived, '项目已归档')
  return { ...p, role: m.role }
}
export function audit({ db, uid }, pid, action, subjectId, details = {}) {
  db.run('INSERT INTO audit(projectId,actorId,action,subjectId,details,createdAt) VALUES(?,?,?,?,?,?)',
    pid, uid, action, subjectId, json(details), Date.now())
}
export function notify(db, pid, recipients, kind, subjectId, message, key = null) {
  for (const user of new Set(recipients)) {
    db.run(`INSERT INTO notifications(id,userId,projectId,kind,subjectId,message,createdAt,dedupKey)
      VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(dedupKey) DO NOTHING`,
      id(), user, pid, kind, subjectId, message, Date.now(), key && key + ':' + user)
  }
}
