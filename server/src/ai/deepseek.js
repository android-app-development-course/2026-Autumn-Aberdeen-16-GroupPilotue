import { readFileSync } from 'node:fs'
import { parseEnv } from 'node:util'
import { ApiError, check } from '../core.js'

// Load only provider settings. Do not inject private configuration into process.env or child workers.
export function fromConfig() {
  let local = {}
  try { local = parseEnv(readFileSync(new URL('../../.env',import.meta.url),'utf8')) }
  catch (e) { if (e.code!=='ENOENT') throw Error('无法读取 server/.env，请检查权限和格式') }
  const key = (process.env.DEEPSEEK_API_KEY || process.env.AI_API_KEY ||
    local.DEEPSEEK_API_KEY || local.AI_API_KEY || '').trim()
  if (!key) return null
  const model = process.env.AI_MODEL || local.AI_MODEL || 'deepseek-flash'
  if (!['deepseek-flash','deepseek-v4-pro'].includes(model)) throw Error('不支持的 DeepSeek 模型')
  return deepSeek(key,model)
}

export function deepSeek(key,model,send=fetch) {
  async function post(path,body,signal,jsonBody=false) {
    const headers = { Authorization:'Bearer '+key }
    if (jsonBody) headers['Content-Type']='application/json'
    const response = await send('https://api.deepseek.com/'+path,{
      method:'POST', redirect:'error',headers,body,
      signal:AbortSignal.any([signal,AbortSignal.timeout(90000)])
    })
    if (!response.ok) {
      await response.body?.cancel()
      const error = { 401:'请管理员检查 DeepSeek 密钥',402:'DeepSeek 账户余额不足',
        429:'DeepSeek 请求过于频繁，请稍后再试' }[response.status]
      throw new ApiError(502,'AI_PROVIDER',error || 'DeepSeek 暂时不可用，请稍后再试')
    }
    return response.json()
  }
  return {
    model,
    async transcribe(wav,signal) {
      const body = new FormData()
      body.set('file',new Blob([wav],{type:'audio/wav'}),'segment.wav')
      const reply = await post('v1/tools/asr',body,signal)
      check(typeof reply.text==='string' && reply.text.length<=10000,'语音识别未返回有效文本',502,'AI_PROVIDER')
      return reply.text.trim()
    },
    async generate({ system,input }, signal) {
      // No automatic retries: a timed-out request may already have been billed.
      const response = await post('chat/completions',JSON.stringify({
          model, stream:false, thinking:{ type:'disabled' }, temperature:0.1,
          response_format:{ type:'json_object' }, max_tokens:6000,
          messages:[{role:'system',content:system},{role:'user',content:JSON.stringify(input)}]
      }),signal,true)
      const choice = response.choices?.[0]
      const text = choice?.message?.content
      check(choice?.finish_reason==='stop' && typeof text==='string' && text.trim() && text.length<=60000,
        '分析结果为空或不完整，请精简材料后重试',502,'AI_PROVIDER')
      try { return JSON.parse(text) }
      catch { throw new ApiError(502,'AI_PROVIDER','模型返回格式错误，请重新分析') }
    }
  }
}
