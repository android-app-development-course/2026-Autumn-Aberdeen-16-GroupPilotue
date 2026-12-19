import { readFile } from 'node:fs/promises'
import { extract } from './parse.js'
import { ApiError } from './core.js'

process.once('message',async ({ path,name }) => {
  try {
    const bytes = await readFile(path)
    const result = await extract(name,bytes,progress => process.send({ progress }))
    process.send(result)
  } catch (error) {
    process.send({ error:error instanceof ApiError ? error.message : '无法解析，请检查原文件、重试或手动标注' })
  }
})
