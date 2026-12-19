import { randomBytes, scrypt, timingSafeEqual } from 'node:crypto'
import { promisify } from 'node:util'
import { check, current, digest, fields, hour, id, str } from './core.js'

const derive = promisify(scrypt)
const random = () => randomBytes(32).toString('hex')
const profile = 'id,account,displayName,phone,email,avatar,skills,availability,reminderHours,createdAt'
const credentials = () => check(false, '账号或密码不正确', 401, 'INVALID_CREDENTIALS')
const me = ({ db, uid }) => db.get('SELECT ' + profile + ' FROM users WHERE id=?', uid)

function password(value) {
  check(typeof value === 'string' && value.length >= 8 && value.length <= 128, '密码长度为 8 到 128 位')
  return value
}
async function hash(pass, salt = random()) {
  const key = await derive(password(pass), salt, 64, { N: 32768, r: 8, p: 3, maxmem: 64 * 1024 ** 2 })
  return salt + ':' + key.toString('hex')
}
async function verify(pass, encoded) {
  const actual = await hash(pass, encoded?.split(':')[0])
  if (!encoded || !timingSafeEqual(Buffer.from(actual), Buffer.from(encoded))) credentials()
}
function session(db, uid) {
  const token = random()
  const expiresAt = Date.now() + 7 * 24 * hour
  db.run('DELETE FROM sessions WHERE expiresAt<=?', Date.now())
  db.run('INSERT INTO sessions VALUES(?,?,?)', digest(token), uid, expiresAt)
  return { token, expiresAt, user: me({ db, uid }) }
}
export function authenticate(db, req) {
  const token = /^Bearer ([a-f0-9]{64})$/i.exec(req.headers.authorization ?? '')?.[1]
  const login = token && db.get('SELECT * FROM sessions WHERE digest=? AND expiresAt>?', digest(token), Date.now())
  check(login, '请重新登录', 401, 'UNAUTHENTICATED')
  return login
}
export async function register(db, b) {
  fields(b, ['account','password','displayName'])
  const account = str(b.account, 64, 2).toLowerCase()
  check(/^[\p{L}\p{N}_.@+-]+$/u.test(account), '账号格式无效')
  const name = str(b.displayName ?? account, 80)
  const encoded = await hash(b.password)
  return db.tx(() => {
    const uid = id()
    current(!db.get('SELECT 1 FROM users WHERE account=?', account), '账号已存在')
    db.run('INSERT INTO users(id,account,passwordHash,displayName,createdAt) VALUES(?,?,?,?,?)',
      uid, account, encoded, name, Date.now())
    return session(db, uid)
  })
}
export function authRoutes(route) {
  route('POST', '/auth/register', ({ db, b }) => register(db, b), 'public')
  route('POST', '/auth/login', async ({ db, b }) => {
    const account = str(b.account, 64, 2).toLowerCase()
    const user = db.get('SELECT id,passwordHash FROM users WHERE account=?', account)
    await verify(b.password, user?.passwordHash)
    return db.tx(() => {
      if (db.get('SELECT passwordHash FROM users WHERE id=?', user.id).passwordHash !== user.passwordHash) credentials()
      return session(db, user.id)
    })
  }, 'public')
  route('POST', '/auth/logout', ({ db, login }) => {
    db.run('DELETE FROM sessions WHERE digest=?', login.digest)
    return { loggedOut: true }
  })
  route('GET', '/me', me)
  route('PATCH', '/me', c => {
    const { db, b, uid } = c
    fields(b, ['displayName','phone','email','avatar','skills','availability'])
    const u = { ...me(c), ...b }
    if (u.avatar !== null) {
      check(typeof u.avatar === 'string' && u.avatar.length <= 350000 &&
        /^data:image\/(png|jpeg);base64,[a-zA-Z0-9+/]+=*$/.test(u.avatar), '请提供小于 256 KB 的 PNG/JPEG 头像')
    }
    db.run('UPDATE users SET displayName=?,phone=?,email=?,avatar=?,skills=?,availability=? WHERE id=?',
      str(u.displayName,80), str(u.phone,32,0), str(u.email,254,0), u.avatar,
      str(u.skills,2000,0), str(u.availability,2000,0), uid)
    return me(c)
  })
  route('POST', '/me/password', async ({ db, b, uid, req }) => {
    const old = db.get('SELECT passwordHash FROM users WHERE id=?', uid).passwordHash
    await verify(b.oldPassword, old)
    check(b.newPassword !== b.oldPassword, '新旧密码必须不同')
    const encoded = await hash(b.newPassword)
    return db.tx(() => {
      authenticate(db, req)
      db.run('UPDATE users SET passwordHash=? WHERE id=?', encoded, uid)
      db.run('DELETE FROM sessions WHERE userId=?', uid)
      return session(db, uid)
    })
  }, 'async')
}
