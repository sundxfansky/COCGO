import { setTimeout as sleep } from 'node:timers/promises'

const token = process.env.COCGO_TOKEN?.trim()
const endpoint = process.env.COCGO_API_URL?.trim()
export const configured = Boolean(token && endpoint)

function baseUrl() {
  const url = new URL(endpoint)
  const local = ['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)
  if (url.username || url.password || url.search || url.hash ||
      !(url.protocol === 'https:' || (local && url.protocol === 'http:'))) {
    throw new Error('COCGO_API_URL 仅支持 HTTPS 或本机回环 HTTP，不接受凭据、查询参数或片段')
  }
  const base = url.href.replace(/\/+$/, '')
  return base.endsWith('/api/v1') ? base : base + '/api/v1'
}

async function request(path, signal, body) {
  const url = baseUrl() + '/devices' + path
  const response = await fetch(url, {
    method: body ? 'POST' : 'GET', redirect: 'error', cache: 'no-store',
    signal: AbortSignal.any([signal, AbortSignal.timeout(6000)]),
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: body && JSON.stringify(body)
  })
  if (!response.ok) {
    await response.body?.cancel()
    const reason = { 401: '请检查令牌', 403: '无权限', 404: '设备或接口不存在', 409: '设备离线、忙碌、未就绪或目标账号不可切换' }
    throw new Error('HTTP ' + response.status + ' ' + (reason[response.status] || '请求失败'))
  }
  return response.json()
}

export async function listCloud(signal) {
  const { devices } = await request('', signal)
  if (!Array.isArray(devices)) throw new Error('设备列表格式异常')
  return { devices }
}

export async function cloudStatus(id, signal) {
  const [state, version] = await Promise.all([
    request('/' + id + '/control', signal), request('/' + id + '/config/version', signal)
  ])
  return { deviceId: id, online: state.online, runtime: state.runtime, command: state.command, version: version.version }
}

export async function controlCloud({ deviceId, action, account, waitMs }, signal) {
  if ((action === 'switch') !== (account !== undefined)) throw new Error('仅 switch 必须传入 account')
  const path = '/' + deviceId + '/control'
  let state
  try {
    // A lost POST reply is ambiguous. Never replay a command, especially switch or end.
    state = await request(path, signal, { action, account })
  } catch (err) {
    if (/^HTTP 4/.test(err.message)) throw err
    throw new Error('未收到提交回执，请先用 cloud_status 核实，勿直接重试。' + err.message)
  }
  const id = state.command?.id
  if (!id) throw new Error('缺少命令 ID，请用 cloud_status 核实，勿直接重试')
  const until = Date.now() + waitMs
  while (['pending', 'running'].includes(state.command.status) && Date.now() < until) {
    try {
      await sleep(Math.min(500, until - Date.now()), null, { signal })
      const next = await request(path, signal)
      if (next.command?.id !== id) throw new Error('设备回执已被替换')
      state = next
    } catch (err) {
      return { deviceId, command: state.command, warning: err.message + '，请核实原命令，勿重复提交' }
    }
  }
  return { deviceId, command: state.command, runtime: state.runtime, online: state.online,
    warning: ['pending', 'running'].includes(state.command.status) ? '命令尚未完成，请用 cloud_status 查询原命令' : undefined }
}
