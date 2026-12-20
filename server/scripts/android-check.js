import assert from 'node:assert/strict'
import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import { mkdtemp, readFile, rm } from 'node:fs/promises'
import { resolve, join, dirname, basename } from 'node:path'
import { createApp } from '../src/app.js'
import { simulated } from '../test/ai-sample.js'

const base = 'com.example.mycoursepractice'
const pkg = base + '.integration'
const serial = process.argv[2] || 'emulator-5554'
if (!/^emulator-\d+$/.test(serial)) throw Error('Specify an Android emulator serial')
const root = resolve(import.meta.dirname,'..')
const sdk = process.env.ANDROID_SDK_ROOT || process.env.ANDROID_HOME
const binary = sdk ? join(sdk,'platform-tools',process.platform==='win32'?'adb.exe':'adb') : 'adb'
const execute = promisify(execFile)
async function adb(...args) {
  const { stdout } = await execute(binary,['-s',serial,...args],{ windowsHide:true, timeout:120000 })
  return stdout.trim()
}
for (const test of [false,true]) {
  const out = resolve(root,'../app/build/outputs/apk',test?'androidTest/debug':'debug')
  const manifest = JSON.parse(await readFile(join(out,'output-metadata.json'),'utf8'))
  if (manifest.applicationId !== pkg+(test?'.test':'')) throw Error('Build with -PgroupPilotIntegration=true first')
  console.log(manifest.applicationId,await adb('install','-r',join(out,manifest.elements[0].outputFile)))
}

const dir = await mkdtemp(join(root,'.test-android-'))
let app
try {
  for (const phase of ['registration','collaboration','restore','reassignment']) {
    app = createApp({ dir,ai:simulated })
    await app.listen(18080)
    const result = await adb('shell','am','instrument','-w','-e','phase',phase,pkg+'.test/'+base+'.GroupPilotTest')
    console.log(phase,result)
    if (!result.includes('GROUPPILOT_PASS')) throw Error('Integration failed during '+phase)
    if (phase === 'registration') {
      const users = app.db.all('SELECT account FROM users ORDER BY rowid')
      assert.deepEqual(users.map(row => row.account), ['组a','u'.repeat(64)])
      assert.equal(app.db.get('SELECT count(*) AS count FROM sessions').count,0)
      console.log('Registration verified: two distinct users, no duplicate or invalid rows, no active sessions after logout')
    }
    await app.close()
    app = null
    await adb('shell','am','force-stop',pkg)
  }
} finally {
  await app?.close()
  if (dirname(dir)===root && basename(dir).startsWith('.test-android-')) {
    await rm(dir,{ recursive:true,force:true,maxRetries:3 })
  }
}
