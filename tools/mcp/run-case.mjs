import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js'
import { createHash } from 'node:crypto'
import { join } from 'node:path'

const [id, option, extra] = process.argv.slice(2)
if (extra !== undefined) throw new Error('参数过多')
const client = new Client({ name: 'cocgo-single-case', version: '1.0' })
const env = { ...process.env, COCGO_ALLOW_DIAGNOSTICS: '1', COCGO_ALLOW_CONTROL: '0' }
delete env.COCGO_TOKEN
delete env.COCGO_API_URL
const transport = new StdioClientTransport({ command: process.execPath, args: [join(import.meta.dirname, 'server.mjs')], env })
async function call(name, args = {}) {
  const result = await client.callTool({ name, arguments: args })
  if (result.isError) throw new Error(result.content[0].text)
  return name === 'debug_frame' ? result.content[0].data : JSON.parse(result.content[0].text)
}

try {
  await client.connect(transport)
  const tools = (await client.listTools()).tools.map(tool => tool.name)
  if (!['debug_cases', 'debug_run', 'debug_status', 'debug_frame', 'debug_stop'].every(t => tools.includes(t))) {
    throw new Error('调试工具注册失败')
  }
  const catalog = await call('debug_cases')
  if (!id || id === 'list') {
    for (const row of catalog.cases) console.log(row.id, row.title, row.coldStart)
  } else {
    const key = id === 'settings_field' ? option : undefined
    if (!key && option && option !== '--confirm-battle') throw new Error('无效参数')
    if (!catalog.cases.some(item => item.id === id)) throw new Error('未知用例')
    const { runId } = await call('debug_run', { id, key, confirmBattle: option === '--confirm-battle' })
    console.log('run', runId, id)
    let stop = false
    process.once('SIGINT', () => { stop = true })
    let rows = 0
    let result
    do {
      result = stop ? await call('debug_stop', { runId }) : await call('debug_status', { runId, waitMs: 2000 })
      stop = false
      for (const event of result.events.slice(rows)) console.log(JSON.stringify(event))
      rows = result.events.length
    } while (['starting', 'running'].includes(result.status))
    for (const { name, sha256 } of result.frames) {
      const base64 = await call('debug_frame', { runId, name })
      if (createHash('sha256').update(Buffer.from(base64, 'base64')).digest('hex') !== sha256) {
        throw new Error('MCP 截图与回执不一致')
      }
    }
    console.log(JSON.stringify({ status: result.status, unchanged: result.unchanged, framesChecked: result.frames.length,
      error: result.error, cacheWarning: result.cacheWarning, report: join(result.directory, 'result.json') }))
    if (result.status !== 'passed') process.exitCode = 1
  }
} finally {
  await client.close()
}
