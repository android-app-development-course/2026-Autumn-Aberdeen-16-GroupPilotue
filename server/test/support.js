import assert from 'node:assert/strict'
import { mkdtempSync, rmSync } from 'node:fs'
import { dirname, join, basename } from 'node:path'
import { randomBytes } from 'node:crypto'
import { setTimeout as delay } from 'node:timers/promises'
import { createApp } from '../src/app.js'

export const secret = () => randomBytes(14).toString('hex')
export async function fixture(t,ai=null) {
  const root = dirname(import.meta.dirname)
  const dir = mkdtempSync(join(root,'.test-api-'))
  let app, base
  async function start() {
    app = createApp({ dir,ai })
    const { port } = await app.listen()
    base = 'http://127.0.0.1:'+port
  }
  await start()
  t.after(async () => {
    await app.close()
    if (dirname(dir)===root && basename(dir).startsWith('.test-api-'))
      rmSync(dir,{ recursive:true,force:true,maxRetries:3 })
  })
  function client(token) {
    async function request(method,path,body,status=200) {
      const headers = token ? { authorization:'Bearer '+token } : {}
      if (body && !(body instanceof FormData)) {
        headers['content-type']='application/json'
        body=JSON.stringify(body)
      }
      const r = await fetch(base+(path==='/health' ? '' : '/api')+path,{ method,body,headers })
      if (r.headers.get('content-disposition') && path.endsWith('/download')) {
        assert.equal(r.status,status)
        return Buffer.from(await r.arrayBuffer())
      }
      const value = await r.json()
      assert.equal(r.status,status,method+' '+path+' '+(value.message ?? ''))
      if (status>=400) assert.ok(value.code)
      return value
    }
    return {
      get:(path,status) => request('GET',path,null,status),
      post:(path,b={},status) => request('POST',path,b,status),
      patch:(path,b,status) => request('PATCH',path,b,status),
      delete:(path,status) => request('DELETE',path,null,status),
      upload(pid,name,bytes,previousId,status=200) {
        const body = new FormData()
        body.set('file',new Blob([bytes]),name)
        if (previousId) body.set('previousId',previousId)
        return request('POST','/projects/'+pid+'/materials',body,status)
      },
      async job(id) {
        for (let n=0; n<600; n++) {
          const r = await request('GET','/jobs/'+id)
          if (['failed','completed'].includes(r.status)) return r
          await delay(100)
        }
        throw Error('Parsing timeout')
      }
    }
  }
  async function account(name) {
    const password = secret()
    const { user,token } = await client().post('/auth/register',{ account:name,password })
    return { ...client(token),id:user.id,password,token }
  }
  async function group(approval=false) {
    const a = await account('alice'), b = await account('bob')
    const course = await a.post('/courses',{ code:'HCI',term:'2026',name:'交互' })
    const p = await a.post('/projects',{ name:'实验组',courseId:course.id,requireApproval:approval })
    const url = '/projects/'+p.id
    const invite = await a.post(url+'/invitations',{ account:'bob' })
    const j = await b.post(url+'/join',{ code:invite.code })
    if (approval) {
      await b.get(url,403)
      await a.post('/joins/'+j.id+'/decision',{ approve:true })
    }
    const draft = { title:'测试',ownerId:b.id,points:10,criteria:'交付测试结果',shares:{ [a.id]:75,[b.id]:25 } }
    return { a,b,p,url,invite,draft }
  }
  return { client,account,group, get db() { return app.db },async restart() { await app.close(); await start() } }
}
