import { execFile } from 'node:child_process'
import { promisify } from 'node:util'
import { join } from 'node:path'
import { ApiError, check, current, id, json } from '../core.js'

const run = promisify(execFile)
const formats = { 'audio/wav':'wav', 'audio/ogg':'ogg', 'audio/mp4':'mov', 'audio/mpeg':'mp3', 'audio/flac':'flac' }
const bytesPerMs = 32 // mono, signed 16-bit PCM at 16 kHz

export function audioInfo(db,file) {
  if (!formats[file.mime]) return null
  const parsed = db.get("SELECT metadata FROM jobs WHERE fileId=? AND status='completed' ORDER BY rowid DESC LIMIT 1",file.id)
  const durationMs = JSON.parse(parsed?.metadata ?? 'null')?.durationMs
  if (!durationMs || durationMs>300000) return null
  return { durationMs,segments:Math.ceil(durationMs/100000) }
}

function wav(pcm) {
  const header = Buffer.alloc(44)
  header.write('RIFF')
  header.writeUInt32LE(36+pcm.length,4)
  header.write('WAVEfmt ',8)
  header.writeUInt32LE(16,16)
  header.writeUInt16LE(1,20)
  header.writeUInt16LE(1,22)
  header.writeUInt32LE(16000,24)
  header.writeUInt32LE(32000,28)
  header.writeUInt16LE(2,32)
  header.writeUInt16LE(16,34)
  header.write('data',36)
  header.writeUInt32LE(pcm.length,40)
  return Buffer.concat([header,pcm])
}

async function decode(path,mime,signal) {
  try {
    const {stdout} = await run(process.env.FFMPEG_PATH || 'ffmpeg',[
      '-nostdin','-hide_banner','-loglevel','error','-protocol_whitelist','file',
      '-f',formats[mime],'-i',path,'-map','0:a:0','-t','301','-vn','-ar','16000','-ac','1','-f','s16le','pipe:1'
    ],{ encoding:'buffer',timeout:30000,windowsHide:true,signal,maxBuffer:10*1024*1024,
      env:{ PATH:process.env.PATH,SystemRoot:process.env.SystemRoot,TEMP:process.env.TEMP,TMP:process.env.TMP } })
    return stdout
  } catch (e) {
    throw new ApiError(502,'AI_PROVIDER',e.code==='ENOENT'?'后端未找到 FFmpeg，可手动标注':'无法转换这段录音，请检查文件或手动标注')
  }
}

export function audioRequest(db,file) {
  const info = audioInfo(db,file)
  current(info,'请先完成 5 分钟内音频的本地时长校验')
  return {
    segments:info.segments,
    async run(ai,signal,progress) {
      const pcm = await decode(join(db.uploads,file.sha256),file.mime,signal)
      const ms = Math.round(pcm.length/bytesPerMs)
      check(ms>0 && ms<=300000 && Math.abs(ms-info.durationMs)<1500,
        '音频时长与文件信息不符或超过 5 分钟',502,'AI_PROVIDER')
      const parts = []
      let startMs = 0
      for (let n=1;n<=info.segments;n++) {
        signal.throwIfAborted()
        let endMs = Math.round(ms*n/info.segments)
        // Prefer a quiet 20 ms window near the split to avoid cutting words in half.
        if (n<info.segments) {
          let best = Infinity
          const target = endMs
          for (let i=target-1500;i<=target+1500;i+=20) {
            let energy = 0
            for (let j=(i-10)*bytesPerMs;j<(i+10)*bytesPerMs;j+=2) energy+=Math.abs(pcm.readInt16LE(j))
            if (energy<best) { best=energy; endMs=i }
          }
        }
        progress(n)
        const text = await ai.transcribe(wav(pcm.subarray(startMs*bytesPerMs,endMs*bytesPerMs)),signal)
        const end = Math.min(endMs,info.durationMs)
        if (text && end>startMs) parts.push({ text,locator:{startMs,endMs:end},anchorId:id() })
        startMs=endMs
      }
      check(parts.length>0,'没有识别到可用语音，可手动添加时间段',502,'AI_PROVIDER')
      return { parts }
    },
    validate:result=>result,
    save(jobId,result) {
      for (const part of result.parts) {
        db.run('INSERT INTO evidence VALUES(?,?,NULL,NULL,?,?,?)',part.anchorId,file.id,
          json({ ...part.locator,asr:jobId }),part.text,Date.now())
      }
    }
  }
}
