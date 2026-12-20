import { createApp } from './app.js'
import { int } from './core.js'
import { fromConfig } from './ai/deepseek.js'

const port = int(Number(process.env.PORT ?? 8080),1,65535)
const app = createApp({ ai:fromConfig() })
try {
  const address = await app.listen(port,process.env.HOST || '127.0.0.1')
  console.log('GroupPilot listening on',address.address,address.port)
} catch (error) {
  await app.close()
  throw error
}
for (const signal of ['SIGINT','SIGTERM']) process.once(signal,() => app.close())
