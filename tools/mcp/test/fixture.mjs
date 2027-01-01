// Run the real stdio server against deterministic device and network responses.
import childProcess from 'node:child_process'
import { syncBuiltinESMExports } from 'node:module'
import { promisify } from 'node:util'
import assert from 'node:assert/strict'
import sharp from 'sharp'

let frames = 0
let playing = false
const host = 'com.coc.suncode'
const ids = ['phone', 'legacy', 'changed', 'private', 'moving', 'broken']
const png = color => sharp({ create: { width: 256, height: 192, channels: 3, background: color } }).png().toBuffer()
const black = await png('#000')
const white = await png('#fff')

function adb(args) {
  if (args.join(' ') === 'devices -l') return 'List of devices attached\n' + ids.map(id => id + ' device model:pixel\n').join('')
  const [, serial, ...rest] = args
  const cmd = rest.join(' ')
  if (cmd === 'shell pidof -s com.coc.suncode || true') return '435'
  if (cmd.startsWith('shell dumpsys input | sed ')) {
    if (serial === 'private') return ''
    const pkg = serial === 'moving' && frames ? 'other.app' : host
    return "  FocusedWindows:\n    displayId=1, name='512 com.coc.suncode/.Other'\n    displayId=0, name='abc " + pkg + "/.MainActivity'\n  FocusRequests:"
  }
  if (cmd === 'shell dumpsys window displays') {
    const pkg = serial === 'private' || (serial === 'moving' && frames) ? 'other.app' : host
    return 'Display: mDisplayId=1\nmCurrentFocus=Window{123 u0 com.coc.suncode/.Other}\nDisplay: mDisplayId=0\nmCurrentFocus=Window{123 u0 ' + pkg + '/.MainActivity}'
  }
  if (cmd === 'exec-out screencap -p') {
    frames++
    if (serial === 'broken') return 'invalid'
    return serial === 'changed' && frames % 2 ? white : black
  }
  if (cmd.startsWith('shell am broadcast ')) {
    if (serial === 'legacy') return 'Broadcast completed: result=0'
    const op = rest[rest.indexOf('op') + 1]
    if (op === 'start' || op === 'pause') playing = op === 'start'
    const result = op === 'logs' ? { logs: 'Bearer sensitive\n密码=abc123\ntoken=test-session\n{\"password\":\"hidden\"}\nend' } : { deviceId: 'abc', playing, jobActive: op === 'status' && playing }
    return 'Broadcast completed: result=1, data="' + Buffer.from(JSON.stringify(result)).toString('base64') + '"'
  }
  if (cmd.startsWith('shell cmd package list')) return 'package:com.coc.suncode.test uid:999\npackage:com.coc.suncode uid:55'
  if (cmd.startsWith('logcat --uid=55 ')) return 'one\ntwo'
  throw new Error('Unexpected adb call')
}
childProcess.execFile = () => { throw new Error("Use async execFile") }
childProcess.execFile[promisify.custom] = async (_, args, options) => {
  assert.equal(options.env.COCGO_TOKEN, undefined)
  return { stdout: Buffer.from(adb(args)) }
}
syncBuiltinESMExports()

let command
let submissions = 0
globalThis.fetch = async (url, options) => {
  assert.equal(options.headers.Authorization, 'Bearer test-session')
  assert.equal(options.redirect, 'error')
  const path = url.split('https://mock.test/api/v1/devices')[1]
  if (path === '') return Response.json({ devices: [{ id: 'abc' }], submissions })
  if (path === '/abc/config/version') return Response.json({ version: 9 })
  assert.equal(path, '/abc/control')
  if (options.method === 'POST') {
    submissions++
    command = { id: 'id' + submissions, ...JSON.parse(options.body), status: 'pending' }
    if (command.action === 'end') throw new Error('dropped')
    if (command.account === 4) return new Response('test-session', { status: 409 })
  } else if (command) {
    command.status = command.account === 3 ? 'failed' : 'completed'
    if (command.account === 5) command.id = 'different'
  }
  return Response.json({ online: true, command, runtime: { ready: true } })
}
