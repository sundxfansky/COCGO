import { execFile } from 'node:child_process'
import { existsSync } from 'node:fs'
import { homedir } from 'node:os'
import { join } from 'node:path'
import { promisify } from 'node:util'
import { setTimeout as sleep } from 'node:timers/promises'
import sharp from 'sharp'

const exec = promisify(execFile)
const host = 'com.coc.suncode'
const allowed = new Set([host, 'com.tencent.tmgp.supercell.clashofclans', 'com.supercell.clashofclans', 'com.atrasis.original'])
const adbName = process.platform === 'win32' ? 'adb.exe' : 'adb'
const sdkDirs = [process.env.ANDROID_HOME, process.env.ANDROID_SDK_ROOT,
  join(homedir(), 'Library/Android/sdk'), join(homedir(), 'Android/Sdk'), join(homedir(), 'AppData/Local/Android/Sdk')]
const adb = process.env.COCGO_ADB || sdkDirs.filter(Boolean).map(dir => join(dir, 'platform-tools', adbName)).find(existsSync) || adbName
const pinned = process.env.COCGO_SERIAL || process.env.ANDROID_SERIAL
const { COCGO_TOKEN, ...childEnv } = process.env

// The default display's actual focused window is authoritative. Ignore requests,
// application records and all secondary displays. An ambiguous transition fails closed.
export function inputForeground(text) {
  const rows = text.split(/\r?\n/)
  const start = rows.findIndex(row => /^\s*FocusedWindows:\s*$/.test(row))
  if (start < 0) return undefined
  const primary = []
  for (const row of rows.slice(start + 1)) {
    if (/^\s*[A-Za-z][^=]*:/.test(row)) break
    if (!/^\s*displayId=0,/.test(row)) continue
    primary.push(row.match(/^\s*displayId=0,\s*name='[0-9a-fA-F]+\s+([\w.]+)\/[\w.$]+'\s*$/)?.[1] ?? null)
  }
  return primary.length === 1 ? primary[0] : null
}

// Only fixed command templates reach the device shell. Never forward stderr or binary error output to MCP.
async function run(args, signal, timeout = 10000, onLine) {
  try {
    const request = exec(adb, args, {
      encoding: 'buffer', signal, timeout, maxBuffer: 24 * 1024 * 1024, windowsHide: true, env: childEnv
    })
    if (onLine) {
      let rest = ''
      request.child.stdout.on('data', chunk => {
        const rows = (rest + chunk.toString('utf8')).split(/\r?\n/)
        rest = rows.pop()
        rows.forEach(onLine)
      })
    }
    return (await request).stdout
  } catch (err) {
    if (err.code === 'ENOENT') throw new Error('找不到 adb，请设置 COCGO_ADB 或 ANDROID_HOME')
    if (err.killed || err.name === 'AbortError') throw new Error('ADB 操作超时或已取消')
    throw new Error('ADB 命令失败，请检查设备连接、系统版本与调试授权')
  }
}

export async function devices(signal) {
  const output = await run(['devices', '-l'], signal)
  return output.toString().split(/\r?\n/).slice(1).filter(Boolean).map(line => {
    const [serial, state] = line.trim().split(/\s+/)
    return { serial, state, model: line.match(/\bmodel:(\S+)/)?.[1] }
  }).filter(d => d.state && (!pinned || pinned === d.serial))
}

export async function select(serial, signal) {
  const online = (await devices(signal)).filter(d => d.state === 'device' && (!serial || d.serial === serial))
  if (online.length !== 1) throw new Error('请用 adb_devices 检查授权和在线状态，多台设备时需指定 serial')
  return new Device(online[0].serial, signal)
}

class Device {
  constructor(serial, signal) {
    this.serial = serial
    this.signal = signal
  }

  async shell(...args) {
    return (await run(['-s', this.serial, 'shell', ...args], this.signal)).toString().trim()
  }

  async instrument(test, id, mode, battle, onLine, settingKey) {
    if ((mode === 'settings_field') !== (settingKey !== undefined) ||
        (settingKey !== undefined && !/^[a-z0-9_]{1,64}$/.test(settingKey))) throw new Error('设置键格式错误')
    if (!/^com\.coc\.suncode\.[\w.]+Test#\w+$/.test(test) ||
        !/^[0-9a-f-]{36}$/.test(id) || !/^[a-z_]+$/.test(mode)) throw new Error('用例格式错误')
    return (await run(['-s', this.serial, 'shell', 'am', 'instrument', '-w', '-r',
      '-e', 'class', test, '-e', 'diagnosticId', id, '-e', 'diagnosticCase', mode,
      ...(settingKey ? ['-e', 'settingKey', settingKey] : []),
      '-e', 'battle', battle ? 'one' : 'no', host + '.test/androidx.test.runner.AndroidJUnitRunner'],
    this.signal, battle ? 600000 : 265000, onLine)).toString()
  }

  async diagnosticFrame(id, name) {
    if (!/^[0-9a-f-]{36}$/.test(id) || !/^\d{2}_[a-z_]{1,36}$/.test(name)) throw new Error('截图编号错误')
    const bytes = await run(['-s', this.serial, 'exec-out', 'run-as', host, 'cat',
      'cache/case-' + id + '/' + name + '.png'], this.signal)
    const info = await sharp(bytes, { limitInputPixels: 1280 * 720 }).metadata()
    if (info.format !== 'png' || !((info.width === 1280 && info.height === 720) || (info.width === 720 && info.height === 1280))) throw new Error('截图读取失败')
    return bytes
  }

  async foreground() {
    // Frequent DisplayContent dumps can crash the emulator's system_server. Read just
    // the input dispatcher focus block. Older Android versions may not have this block.
    const focus = await this.shell("dumpsys input | sed -n '/^  FocusedWindows:/,/^  [A-Za-z]/p'")
    const owner = inputForeground(focus)
    if (owner !== undefined) return owner
    const windows = await this.shell('dumpsys', 'window', 'displays')
    // screencap reads the default display, even when another display has focus.
    const displays = windows.split(/Display: mDisplayId=/)
    const primary = displays.length === 1 ? windows : displays.slice(1).find(d => /^0\b/.test(d))
    return primary?.match(/mCurrentFocus=Window\{\S+ u\d+ ([\w.]+)\//)?.[1] ?? null
  }

  async pid() {
    return Number(await this.shell('pidof -s com.coc.suncode || true')) || null
  }

  async debug(op, lines = 50) {
    const output = await this.shell('am', 'broadcast', '--user', 'current', '-a', host + '.DEBUG_MCP',
      '-n', host + '/.core.system.daemon.DebugMcpReceiver', '--es', 'op', op, '--ei', 'lines', String(lines))
    const data = output.match(/result=1, data="([a-zA-Z0-9+/=]+)"/)?.[1]
    if (!data) throw new Error('未收到调试回执，请检查是否安装了含 DebugMcpReceiver 的 Debug APK')
    const result = JSON.parse(Buffer.from(data, 'base64').toString())
    if (result.error) throw new Error(result.error)
    return result
  }

  async status() {
    const [pid, foreground] = await Promise.all([this.pid(), this.foreground()])
    const state = { serial: this.serial, pid, foreground, captureAllowed: allowed.has(foreground) }
    if (!pid) return { ...state, warning: '宿主未运行' }
    try {
      return { ...state, runtime: await this.debug('status') }
    } catch (error) {
      return { ...state, warning: error.message }
    }
  }

  async logs(lines, source) {
    if (source !== 'logcat' && await this.pid()) {
      try {
        const { logs } = await this.debug('logs', lines)
        if (logs || source === 'host') return { source: 'ShowMessage', logs }
      } catch (error) {
        if (source === 'host' || this.signal.aborted) throw error
      }
    } else if (source === 'host') throw new Error('宿主未运行')
    // Exact UID matching excludes instrumentation packages and still works after a crash.
    const packages = await this.shell('cmd', 'package', 'list', 'packages', '-U', '--user', 'current', host)
    const uid = packages.match(/^package:com\.coc\.suncode uid:(\d+)\s*$/m)?.[1]
    if (!uid) throw new Error('找不到宿主 UID，无法读取应用日志')
    const output = await run(['-s', this.serial, 'logcat', '--uid=' + uid, '-d', '-v', 'threadtime',
      'sun_debug:V', 'sun_rust:V', 'AndroidRuntime:E', '*:S'], this.signal)
    const logs = output.toString().trim().split(/\r?\n/).filter(line => !line.startsWith('---------'))
      .slice(-lines).join('\n').slice(-16000)
    return { source: 'logcat', logs }
  }

  async capture(region) {
    // Reject unrelated apps and discard frames if focus changes during capture.
    const foreground = await this.foreground()
    if (!allowed.has(foreground)) throw new Error('截图仅限太阳或支持的游戏在前台，当前焦点不符合要求')
    const png = await run(['-s', this.serial, 'exec-out', 'screencap', '-p'], this.signal)
    const capturedAt = new Date().toISOString()
    if (foreground !== await this.foreground()) throw new Error('截图期间前台已切换，已丢弃画面')
    const image = sharp(png, { limitInputPixels: 20000000 })
    const { format, width, height } = await image.metadata()
    if (format !== 'png') throw new Error('ADB 未返回有效 PNG')
    if (region) {
      if (region.left + region.width > width || region.top + region.height > height) throw new Error('裁剪区域超出截图范围')
      image.extract(region)
    }
    return { image, meta: { serial: this.serial, foreground, capturedAt, width, height, region } }
  }

  async frames({ count = 1, intervalMs = 350, maxEdge = 1280, region, waitForChangeMs = 0, format = 'jpeg' } = {}) {
    if (waitForChangeMs && count !== 1) throw new Error('等待变化时 count 必须为 1')
    const frames = []
    let total = 0
    for (let i = 0; i < count; i++) {
      if (i) await sleep(intervalMs, null, { signal: this.signal })
      let frame = await this.capture(region)
      if (waitForChangeMs) {
        const baseline = await thumbnail(frame.image)
        const until = Date.now() + waitForChangeMs
        do {
          await sleep(Math.min(intervalMs, Math.max(0, until - Date.now())), null, { signal: this.signal })
          frame = await this.capture(region)
          const pixels = await thumbnail(frame.image)
          // Ignore subtle compression noise and isolated clock ticks.
          frame.meta.changed = pixels.filter((v, index) => Math.abs(v - baseline[index]) > 16).length >= pixels.length * 0.01
        } while (!frame.meta.changed && Date.now() < until)
      }
      const resized = frame.image.resize(maxEdge, maxEdge, { fit: 'inside', withoutEnlargement: true })
      const { data, info } = await (format === 'png' ? resized.png() : resized.jpeg({ quality: 84 }))
        .toBuffer({ resolveWithObject: true })
      total += data.length
      if (total > 6 * 1024 * 1024) throw new Error('截图总量过大，请缩小 maxEdge、裁剪或改用 jpeg')
      frames.push({ ...frame.meta, outputWidth: info.width, outputHeight: info.height, data: data.toString('base64'), mimeType: 'image/' + format })
    }
    return frames
  }
}

function thumbnail(image) {
  return image.clone().resize(96, 96, { fit: 'fill' }).greyscale().raw().toBuffer()
}
