import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { crc32 } from 'node:zlib'
import { fixture } from './support.js'

function wav(seconds) {
  const data = Buffer.alloc(44+8000*seconds)
  data.write('RIFF')
  data.writeUInt32LE(data.length-8,4)
  data.write('WAVEfmt ',8)
  data.writeUInt32LE(16,16)
  data.writeUInt16LE(1,20)
  data.writeUInt16LE(1,22)
  data.writeUInt32LE(8000,24)
  data.writeUInt32LE(8000,28)
  data.writeUInt16LE(1,32)
  data.writeUInt16LE(8,34)
  data.write('data',36)
  data.writeUInt32LE(data.length-44,40)
  return data
}

// Single uncompressed ZIP member with a WordprocessingML document for a deterministic DOCX fixture.
function docx() {
  const name = Buffer.from('word/document.xml')
  const xml = Buffer.from(`<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
    <w:body><w:p><w:r><w:t>第一页</w:t></w:r></w:p><w:p><w:r><w:t>Test &amp; 交付</w:t></w:r></w:p></w:body></w:document>`)
  const local = Buffer.alloc(30)
  local.writeUInt32LE(0x04034b50)
  local.writeUInt16LE(20,4)
  local.writeUInt32LE(crc32(xml),14)
  local.writeUInt32LE(xml.length,18)
  local.writeUInt32LE(xml.length,22)
  local.writeUInt16LE(name.length,26)
  const directory = Buffer.alloc(46)
  directory.writeUInt32LE(0x02014b50)
  directory.writeUInt16LE(20,4)
  local.copy(directory,6,4)
  const end = Buffer.alloc(22)
  end.writeUInt32LE(0x06054b50)
  end.writeUInt16LE(1,8)
  end.writeUInt16LE(1,10)
  end.writeUInt32LE(directory.length+name.length,12)
  end.writeUInt32LE(local.length+name.length+xml.length,16)
  return Buffer.concat([local,name,xml,directory,name,end])
}

test('PDF、PPTX、DOCX、截图的真实上传、异步处理、定位、下载',async t => {
  const f = await fixture(t)
  const { a,b,p } = await f.group()
  for (const [source,kind,expected,pattern] of [
    ['GroupPilot_Business_Plan_and_Market_ZH.pdf','page',6,/商业计划/],
    ['Demo/GroupPilot_Group16_Phase1.pptx','slide',13,/GroupPilot/],
    ['docs/ui-map/00-app-navigation.png','page',1,/Fragment/],
    ['段落.docx','paragraph',2,/Test & 交付/]
  ]) {
    const bytes = source.endsWith('.docx') ? docx() : readFileSync(join(import.meta.dirname,'../..',source))
    const file = await a.upload(p.id,source.split('/').at(-1),bytes)
    const job = await b.job(file.jobId)
    assert.equal(job.status,'completed',job.error)
    const { anchors } = await b.get('/materials/'+file.id+'/evidence')
    assert.equal(anchors.length,expected)
    assert.equal(anchors.at(-1).locator[kind],expected)
    assert.match(anchors.map(a=>a.text).join(' '),pattern)
    assert.deepEqual(await b.get('/materials/'+file.id+'/download'),bytes)
  }
})

test('音频限制与时间码、无效文件、版本、失败重试、人工补证',async t => {
  const f = await fixture(t)
  const { a,b,p } = await f.group()
  await a.upload(p.id,'x.exe','Hello',null,415)
  await a.upload(p.id,'x.pdf','not a PDF',null,400)
  await a.upload(p.id,'x.wav',wav(301),null,400)
  const audio = await a.upload(p.id,'短音频.wav',wav(2))
  const job = await a.job(audio.jobId)
  assert.equal(job.metadata.durationMs,2000)
  const time = '/materials/'+audio.id+'/evidence'
  await b.post(time,{ startMs:500,endMs:2300,text:'超出时长' },400)
  await b.post(time,{ startMs:500,endMs:1200,text:'交付说明' })
  assert.equal((await a.get(time)).anchors[0].locator.endMs,1200)
  const bad = await b.upload(p.id,'bad.pdf','%PDF-1.4\nbroken')
  assert.equal((await b.job(bad.jobId)).status,'failed')
  const base = '/materials/'+bad.id
  await b.post(base+'/evidence',{ page:1,text:'人工补充' })
  const retry = await b.post(base+'/reparse')
  assert.equal((await b.job(retry.jobId)).status,'failed')
  assert.equal((await b.get(base+'/evidence')).anchors[0].text,'人工补充')
  const v2 = await b.upload(p.id,'补交.txt','第二版',bad.id)
  assert.equal(v2.version,2)
  assert.equal((await a.get(base+'/versions')).length,2)
  await b.upload(p.id,'v3.txt','过期的版本',bad.id,409)
  assert.equal((await a.job(v2.jobId)).status,'completed')
})
