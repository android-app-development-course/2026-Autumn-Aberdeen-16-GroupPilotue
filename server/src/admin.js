import { openStore, check, id, digest } from './core.js'
import { register } from './auth.js'

const db = openStore()
try {
  const command = process.argv[2]
  check(['migrate','seed'].includes(command),'请指定 migrate 或 seed')
  console.log('Applied migrations', db.all('SELECT name FROM migrations').map(row => row.name))
  if (command === 'seed') {
    const account = process.env.SEED_ACCOUNT?.trim().toLowerCase()
    check(account && process.env.SEED_PASSWORD,'仅在本地通过 SEED_ACCOUNT、SEED_PASSWORD 指定首个测试账号')
    if (!db.get('SELECT id FROM users WHERE account=?',account)) {
      const { user,token } = await register(db,{ account,password:process.env.SEED_PASSWORD })
      db.tx(() => {
        db.run('DELETE FROM sessions WHERE digest=?',digest(token))
        db.run('INSERT INTO courses VALUES(?,?,?,?,?)',id(),user.id,'CS4001','人机交互','2026 秋')
      })
      console.log('Created test account and course')
    } else console.log('Account already exists, skipped')
  }
} finally { db.close() }
