import test from 'node:test'
import assert from 'node:assert/strict'
import { Client } from '@modelcontextprotocol/sdk/client/index.js'
import { StdioClientTransport } from '@modelcontextprotocol/sdk/client/stdio.js'
import sharp from 'sharp'
import { inputForeground } from './adb.mjs'

test('input focus accepts only a unique default-display window and ignores stale requests', () => {
  const header = "  FocusedApplications:\n    displayId=0, name='a123 fake.app/.Other'\n  FocusedWindows:\n"
  const next = "\n  FocusRequests:\n    displayId=0, name='bcd com.coc.suncode/.MainActivity' result='OK'"
  const main = "    displayId=0, name='bfa327 com.coc.suncode/androidx.activity.ComponentActivity'"
  const second = "    displayId=2, name='bfa327 com.coc.suncode/.Other'"
  assert.equal(inputForeground(header + main + next), 'com.coc.suncode')
  assert.equal(inputForeground(header + second + next), null)
  assert.equal(inputForeground(header + main + '\n' + main + next), null)
  assert.equal(inputForeground(header + "    displayId=0, name='d4a51 AlertWindow'" + next), null)
  assert.equal(inputForeground(header + "    displayId=0, name='ab5 other.app/.SomeActivity'" + next), 'other.app')
  assert.equal(inputForeground('no dispatcher on this Android version'), undefined)
})

const cloud = { COCGO_API_URL: 'https://mock.test/api/v1/', COCGO_TOKEN: 'test-session', COCGO_ALLOW_CONTROL: '1' }

async function connect(t, env = {}) {
  const client = new Client({ name: 'cocgo-test', version: '1' })
  t.after(() => client.close())
  await client.connect(new StdioClientTransport({
    command: process.execPath, args: ['--import', './test/fixture.mjs', 'server.mjs'], cwd: import.meta.dirname, env
  }))
  return {
    names: (await client.listTools()).tools.map(tool => tool.name),
    call: (name, args = {}) => client.callTool({ name, arguments: args })
  }
}

function result(response) {
  assert.ok(!response.isError, response.content[0].text)
  return JSON.parse(response.content[0].text)
}

test('default tools are read-only, enforce exact serial and reject extra arguments', async t => {
  const { names, call } = await connect(t)
  assert.deepEqual(names.sort(), ['adb_devices', 'device_logs', 'device_status', 'screenshot'])
  assert.equal(result(await call('adb_devices')).devices.length, 6)
  for (const args of [{}, { serial: 'missing' }, { serial: 'phone', shell: 'id' }]) {
    assert.ok((await call('device_status', args)).isError)
  }
  assert.equal(result(await call('device_status', { serial: 'phone' })).runtime.deviceId, 'abc')
  assert.ok(result(await call('device_status', { serial: 'legacy' })).warning)
})

test('serial pinning, bounded logcat fallback and redaction', async t => {
  const { call } = await connect(t, { ...cloud, COCGO_SERIAL: 'phone' })
  assert.equal(result(await call('device_status')).serial, 'phone')
  assert.ok((await call('device_status', { serial: 'legacy' })).isError)
  const { logs } = result(await call('device_logs'))
  assert.doesNotMatch(logs, /sensitive|abc123|test-session|hidden/)
  assert.ok(logs.endsWith('\nend'))
  const legacy = await connect(t, { COCGO_SERIAL: 'legacy' })
  assert.deepEqual(result(await legacy.call('device_logs', { lines: 1 })), { serial: 'legacy', source: 'logcat', logs: 'two' })
  assert.ok((await legacy.call('device_logs', { source: 'host' })).isError)
})

test('village diagnostics have no raw fallback and reject unsupported views', async t => {
  const { call } = await connect(t, { COCGO_SERIAL: 'phone' })
  const filtered = result(await call('device_logs', { view: 'village', lines: 200 }))
  assert.ok(Array.isArray(filtered.events))
  assert.ok(!('logs' in filtered))
  assert.ok((await call('device_logs', { view: 'unknown' })).isError)
})

test('MCP images decode, retain source coordinates and report changes and timeout', async t => {
  const { call } = await connect(t)
  const region = { left: 20, top: 10, width: 160, height: 80 }
  const burst = await call('screenshot', { serial: 'phone', count: 2, intervalMs: 100, format: 'png', maxEdge: 128, region })
  assert.deepEqual(result(burst).region, region)
  assert.equal(burst.content.length, 4)
  for (const i of [1, 3]) {
    const data = burst.content[i]
    assert.equal(data.mimeType, 'image/png')
    const image = await sharp(Buffer.from(data.data, 'base64')).metadata()
    assert.deepEqual([image.width, image.height], [128, 64])
  }
  for (const serial of ['phone', 'changed']) {
    assert.equal(result(await call('screenshot', { serial, waitForChangeMs: 100 })).changed, serial === 'changed')
  }
  for (const args of [{ count: 6 }, { count: 2, waitForChangeMs: 100 }, { region: { ...region, left: 200 } },
    { serial: 'private' }, { serial: 'moving' }, { serial: 'broken' }]) {
    assert.ok((await call('screenshot', { serial: 'phone', ...args })).isError)
  }
})

test('local controls attach feedback and keep successful actions when capture fails', async t => {
  const { call } = await connect(t, { COCGO_ALLOW_CONTROL: '1' })
  const started = await call('device_control', { serial: 'phone', action: 'start', settleMs: 0 })
  assert.equal(result(started).runtime.playing, true)
  assert.equal(result(started).runtime.jobActive, true)
  assert.equal(started.content[2].mimeType, 'image/jpeg')
  const paused = await call('device_control', { serial: 'private', action: 'pause', settleMs: 0 })
  assert.equal(result(paused).runtime.playing, false)
  assert.ok(JSON.parse(paused.content[1].text).screenshotError)
  const failed = await call('device_control', { serial: 'legacy', action: 'start', settleMs: 0 })
  assert.ok(failed.isError)
  assert.equal(failed.content[2].type, 'image')
  assert.ok((await call('device_control', { serial: 'phone', action: 'switch' })).isError)
})

test('HTTP status, device pairing, command tracking, invalid switches, failures and no replay', async t => {
  const { call } = await connect(t, cloud)
  const control = (action, options = {}) => call('cloud_control', { deviceId: 'abc', action, ...options })
  assert.equal(result(await call('cloud_devices')).devices[0].id, 'abc')
  assert.equal(result(await call('cloud_status', { deviceId: 'abc' })).version, 9)
  assert.ok((await call('cloud_status', { deviceId: '../other' })).isError)
  assert.ok((await control('start', { serial: 'phone', deviceId: 'wrong' })).isError)
  assert.ok((await control('switch')).isError)
  assert.ok((await control('start', { account: 2 })).isError)
  const started = await control('start', { serial: 'phone', settleMs: 0 })
  assert.equal(result(started).command.id, 'id1')
  assert.equal(started.content[2].type, 'image')
  assert.equal(result(await control('pause', { waitMs: 0 })).command.status, 'pending')
  assert.equal(result(await control('switch', { account: 2 })).command.status, 'completed')
  assert.ok((await control('switch', { account: 3 })).isError)
  assert.match((await control('switch', { account: 4 })).content[0].text, /409/)
  assert.match(result(await control('switch', { account: 5 })).warning, /替换/)
  assert.match((await control('end')).content[0].text, /重试/)
  assert.equal(result(await call('cloud_status', { deviceId: 'abc' })).command.id, 'id7')
})

test('remote plaintext HTTP is refused before sending credentials', async t => {
  const { call, names } = await connect(t, { ...cloud, COCGO_ALLOW_CONTROL: '0', COCGO_API_URL: 'http://mock.test' })
  assert.ok(!names.includes('cloud_control'))
  assert.match((await call('cloud_devices')).content[0].text, /HTTPS/)
})

test('MCP exposes opted-in field tools, rejects invalid keys, shell arguments and paid runs by default', async t => {
  const { call, names } = await connect(t, { COCGO_ALLOW_DIAGNOSTICS: '1' })
  for (const name of ['debug_cases', 'debug_run', 'debug_fields', 'debug_stop', 'debug_status', 'debug_frame']) {
    assert.ok(names.includes(name))
  }
  assert.equal(result(await call('debug_cases')).battleEnabled, false)
  const page = result(await call('debug_fields', { offset: 550 }))
  assert.equal(page.total, 560)
  assert.equal(page.fields.length, 10)
  for (const args of [{ id: 'main_home', shell: 'id' }, { id: 'main_battle', confirmBattle: true },
    { id: 'settings_field', key: 'unknown' }, { id: 'main_home', key: 'auto_attack' }]) {
    assert.ok((await call('debug_run', args)).isError)
  }
  assert.ok((await call('debug_frame', { runId: 'fake', name: '../secret' })).isError)
})
