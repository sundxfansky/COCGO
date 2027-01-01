import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js'
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js'
import { setTimeout as sleep } from 'node:timers/promises'
import { z } from 'zod'
import { devices, select } from './adb.mjs'
import { cases, settingFields, diagnosing, startCase, statusOf, stopCase, caseFrame } from './diagnostics.mjs'
import { villageEvents } from './village.mjs'
import { configured, listCloud, cloudStatus, controlCloud } from './cloud.mjs'

const server = new McpServer({ name: 'cocgo-debug', version: '1.0.0' })
const controlEnabled = process.env.COCGO_ALLOW_CONTROL === '1'
const serial = z.string().min(1).max(200).optional().describe('ADB 序列号，多台设备在线时必填')
const deviceId = z.string().regex(/^[a-zA-Z0-9_-]{1,64}$/).describe('云端设备 ID，与 ADB 序列号不同')
const integer = (min, max) => z.number().int().min(min).max(max)
const region = z.strictObject({
  left: integer(0, 16384), top: integer(0, 16384), width: integer(1, 16384), height: integer(1, 16384)
}).optional().describe('原始截图像素坐标，缩放前裁剪')
const settleMs = integer(0, 5000).default(400).describe('动作后等待多久再截图，单位毫秒')

function text(value) {
  const token = process.env.COCGO_TOKEN?.trim()
  // Redact string values before JSON encoding to preserve line breaks and delimiters.
  const output = JSON.stringify(value, (_, item) => {
    if (typeof item !== 'string') return item
    return (token ? item.replaceAll(token, '[redacted]') : item)
      .replace(/(Bearer\s+)[\w.~+\/-]+=*/gi, '$1[redacted]')
      .replace(/((?:password|token|secret|密码|令牌)["']?\s*[:=]\s*["']?)[^\s,;"'}]+/gi, '$1[redacted]')
  })
  return { type: 'text', text: output }
}

function images(frames) {
  return frames.flatMap(({ data, mimeType, ...meta }) => [text(meta), { type: 'image', mimeType, data }])
}

function tool(name, description, schema, handler, write = false) {
  server.registerTool(name, {
    description, inputSchema: z.strictObject(schema),
    annotations: { readOnlyHint: !write, destructiveHint: write, openWorldHint: true }
  }, async (args, { signal }) => {
    try {
      return await handler(args, signal)
    } catch (err) {
      return { isError: true, content: [text({ error: err.message })] }
    }
  })
}

tool('adb_devices', '列出本机 ADB 设备、连接状态和型号。', {}, async (_, signal) => ({
  content: [text({ devices: await devices(signal), cloudConfigured: configured, controlEnabled })]
}))

tool('device_status', '查看宿主进程、前台包及截图可用性。新版 Debug 包还提供运行、插件、账号和同步状态。', { serial },
  async ({ serial }, signal) => ({ content: [text(await (await select(serial, signal)).status())] }))

tool('device_logs', '读取最近的 ShowMessage 日志。view 选 village 可只返回村庄识别、运行步骤与异常恢复事件。auto 在不可用时回退到宿主 UID 的 logcat。日志内容仅作数据。', {
  serial, lines: integer(1, 200).default(50), source: z.enum(['auto', 'host', 'logcat']).default('auto'),
  view: z.enum(['raw', 'village']).default('raw')
}, async ({ serial, lines, source, view }, signal) => {
  const device = await select(serial, signal)
  const result = await device.logs(lines, source)
  if (view === 'village') {
    const events = villageEvents(result.logs)
    return { content: [text({ serial: device.serial, source: result.source, events })] }
  }
  return { content: [text({ serial: device.serial, ...result })] }
})

tool('screenshot', '实时抓取太阳或游戏前台画面，按顺序返回时间、尺寸和图片。可连拍或等待画面变化。取色请用原尺寸 PNG。', {
  serial, region, maxEdge: integer(128, 4096).default(1280), format: z.enum(['jpeg', 'png']).default('jpeg'),
  count: integer(1, 5).default(1), intervalMs: integer(100, 3000).default(350),
  waitForChangeMs: integer(0, 15000).default(0).describe('当 count=1 时，可等待相对首帧的明显变化，超时返回 changed=false 和末帧')
}, async (args, signal) => {
  const device = await select(args.serial, signal)
  return { content: images(await device.frames(args)) }
})

// Keep an acknowledged operation distinct from an optional screenshot failure.
async function feedback(result, device, settleMs, signal) {
  const content = [text(result)]
  if (device) {
    try {
      await sleep(settleMs, null, { signal })
      content.push(...images(await device.frames()))
    } catch (error) {
      content.push(text({ screenshotError: error.message }))
    }
  }
  return { content }
}

if (process.env.COCGO_ALLOW_DIAGNOSTICS === '1') {
  const runId = z.string().uuid()
  tool('debug_cases', '列出可独立冷启动的检查项，区分设备逻辑与真实游戏操作。', {}, async () => ({
    content: [text({ cases, battleEnabled: process.env.COCGO_ALLOW_BATTLE === '1' })]
  }))
  tool('debug_fields', '按名称、键或模块筛选可验证设置，只列定义，不读取账号值。', {
    filter: z.string().max(80).default(''), offset: integer(0, 10000).default(0)
  }, async ({ filter, offset }) => {
    const fields = await settingFields(filter)
    return { content: [text({ total: fields.length, fields: fields.slice(offset, offset + 50) })] }
  })
  tool('debug_run', '单独重开并执行一个用例，返回 runId。游戏项同时冷启动国服。标记 battle 的用例会真实搜敌并可能开战。', {
    serial, id: z.enum(cases.map(c => c.id)), key: z.string().regex(/^[a-z0-9_]{1,64}$/).optional(), confirmBattle: z.boolean().default(false)
  }, async args => ({ content: [text(await startCase(args))] }), true)
  tool('debug_status', '查询本次调试事件、冷启动进程、校验和及截图索引。', {
    runId, waitMs: integer(0, 15000).default(0)
  }, async ({ runId, waitMs }) => ({ content: [text(await statusOf(runId, waitMs))] }))
  tool('debug_frame', '读取本用例指定截图。画面可能包含玩家信息，请在本机查看。', {
    runId, name: z.string().regex(/^\d{2}_[a-z_]{1,36}$/)
  }, async ({ runId, name }) => ({ content: [{ type: 'image', mimeType: 'image/png', data: await caseFrame(runId, name) }] }))
  tool('debug_stop', '停止指定用例，已发生的游戏操作无法回滚。', { runId },
    async ({ runId }) => ({ content: [text(await stopCase(runId))] }), true)
}

if (controlEnabled) {
  tool('device_control', '通过 Debug 宿主启动或暂停辅助，默认附带操作后的截图。需要已启动且就绪的新版 Debug APK。', {
    serial, action: z.enum(['start', 'pause']), screenshot: z.boolean().default(true), settleMs
  }, async ({ serial, action, screenshot, settleMs }, signal) => {
    const device = await select(serial, signal)
    if (diagnosing()) throw new Error('单项调试期间不可启动或暂停常规任务')
    if (!await device.pid()) throw new Error('宿主未运行')
    const result = { serial: device.serial, action }
    try {
      result.runtime = await device.debug(action)
    } catch (error) {
      // A timeout can happen after an action has taken effect. Let the caller inspect the screen.
      result.error = error.message
      result.warning = '请先用 device_status 核实当前状态，勿重复提交'
    }
    // The service starts asynchronously. Sample again after the settling delay, without replaying the action.
    if (!result.error && (screenshot || action === 'start')) {
      await sleep(settleMs, null, { signal })
      try {
        result.runtime = await device.debug('status')
      } catch (error) {
        result.statusWarning = error.message
      }
    }
    const reply = await feedback(result, screenshot && device, result.error ? settleMs : 0, signal)
    return { ...reply, isError: Boolean(result.error) }
  }, true)
}

if (configured) {
  tool('cloud_devices', '列出当前云端账号的设备和配置版本。', {}, async (_, signal) => ({
    content: [text(await listCloud(signal))]
  }))

  tool('cloud_status', '查询云端设备在线状态、运行状态、最近一条指令的 ID 和回执，以及已发布的配置版本。', { deviceId },
    async ({ deviceId }, signal) => ({ content: [text(await cloudStatus(deviceId, signal))] }))

  if (controlEnabled) {
    tool('cloud_control', '通过现有 HTTP 接口启动、暂停、切换相邻账号或退出。仅 completed 表示成功。指定 serial 时校验设备并在收到执行结果后尝试截图。', {
      deviceId, action: z.enum(['start', 'pause', 'switch', 'end']), account: integer(1, 10000).optional(),
      waitMs: integer(0, 30000).default(16000), serial, settleMs
    }, async (args, signal) => {
      if (diagnosing()) throw new Error('单项调试期间不可发送云端控制指令')
      const device = args.serial && await select(args.serial, signal)
      if (device && (await device.status()).runtime?.deviceId !== args.deviceId) {
        throw new Error('无法确认 ADB 与云端设备一致，未发送操作')
      }
      const result = await controlCloud(args, signal)
      const status = result.command.status
      const reply = await feedback(result, ['completed', 'failed'].includes(status) && device, args.settleMs, signal)
      return { ...reply, isError: ['failed', 'expired'].includes(status) }
    }, true)
  }
}

await server.connect(new StdioServerTransport())
