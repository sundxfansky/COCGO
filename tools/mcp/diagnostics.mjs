import { randomUUID, createHash } from 'node:crypto'
import { mkdir, writeFile, readFile, mkdtemp } from 'node:fs/promises'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { setTimeout as sleep } from 'node:timers/promises'
import { select } from './adb.mjs'
import { villageEvents } from './village.mjs'

const host = 'com.coc.suncode'
const liveClass = host + '.jar.code.universal.SingleFeatureTest#debugOne'
const editorClass = host + '.core.ui.web.SettingFieldTest#singleField'
const matrix = host + '.jar.ui.schema.RuntimeSettingsMatrixTest#'
const live = {
  village_tour: '同一会话核验两村计数、建筑和研究、设置、失焦保护与回村',
  village_overlays: '逐个核验主村三种资源详情、装备、战宠及自动收起',
  main_home: '主世界冷启动和主村识别',
  main_counters: '主村资源、工人和研究状态',
  main_buildings: '主村建筑面板，读取后关闭',
  main_research: '主村研究面板，排除误判为建筑列表',
  main_settings: '游戏设置和导出按钮定位，不复制',
  focus_guard: '模拟期望包名切换，验证失焦停止',
  switch_village: '主村、夜村往返',
  builder_counters: '夜村资源、工人和研究状态',
  builder_buildings: '夜村建筑面板，读取后关闭',
  builder_research: '夜村研究面板，排除误判为建筑列表',
  main_menu: '普通战按钮定位，不进入搜敌',
  main_icons: '核对军队、法术、攻城机器及抽屉 12 个小队和 6 个圣水兵种，核对容量不变',
  main_confirm: '检查军队确认页，关闭后返回主村',
  main_train: '运行配兵插件，回读容量并拦截进攻',
  main_search_exit: '付费搜敌一次并退出，消耗金币，存在倒计时开战风险',
  main_battle_fixed: '常规战一次，仅内存停用动态调整，按原固定门槛只搜一人，会消耗金币并改变战绩',
  main_battle: '按当前策略真实常规战一场，最多搜八人，会消耗金币和部队并改变战绩'
}
const logic = {
  settings_field: ['单独打开一个设置键，在隔离草稿内修改、保存和恢复', null],
  settings_storage: ['全部配置双账号读写', 'roundTripEveryKeyWithOppositeProfiles'],
  settings_dispatch: ['配置开关、账号与功能调度', 'profileGatesDispatchOnlyTheExpectedSteps'],
  settings_sync: ['模块同步的世界隔离', 'syncWorldIsolationAndAllModuleTypes'],
  settings_migrate: ['旧配置迁移幂等性', 'migrationUsesOneSourceAndDoesNotRepeat'],
  settings_catalog: ['项目开关、排序与优先级', 'eachCatalogSwitchAndPriorityAffectsSelection'],
  settings_battle: ['进攻中切号、开关变化与失焦拦截', 'battleActionsRejectChangedProfilesSettingsAndForeground'],
  settings_spend: ['消费保护判断，不实际消费', 'spendingNeverUsesAnotherProfilesLimitOrAChangedPrice'],
  settings_selectors: ['联赛阵型、捐兵与装备选项，仅验证选择逻辑', 'secondarySelectorsRespectLeagueLayoutTroopSlotsAndHeroMode']
}

export const cases = [...Object.keys(live), ...Object.keys(logic)].map(id => ({
  id, title: live[id] ?? logic[id][0],
  coldStart: Object.hasOwn(live, id) ? 'host+game' : 'host',
  battle: ['main_search_exit', 'main_battle_fixed', 'main_battle'].includes(id)
}))
const hidden = new Set(['config_count', 'email', 'password', 'account_profiles_version', 'account_config', 'no_builder_base'])
let catalog
export async function settingFields(filter = '') {
  if (typeof filter !== 'string' || filter.length > 80) throw new Error('筛选条件无效')
  if (!catalog) {
    const path = new URL('../../web/src/schema.json', import.meta.url)
    const { modules } = JSON.parse(await readFile(path, 'utf8'))
    const values = modules.flatMap(m => m.settings.map(({ key, displayName, kind }) => ({
      key, displayName, kind, module: m.name, scope: m.scope,
      test: hidden.has(key) ? 'internal' : key === 'qq_authorization_slot' ? 'fixed' : 'editor'
    })))
    if (!values.length || values.some(v => !/^[a-z0-9_]{1,64}$/.test(v.key)) ||
        new Set(values.map(v => v.key)).size !== values.length) throw new Error('设置清单校验失败')
    catalog = values
  }
  const q = filter.trim().toLowerCase()
  return catalog.filter(v => [v.key, v.displayName, v.module].some(s => s.toLowerCase().includes(q)))
}

export async function fieldOf(id, key) {
  if (id !== 'settings_field') {
    if (key !== undefined) throw new Error('仅 settings_field 接受设置键')
    return
  }
  if (typeof key !== 'string' || !/^[a-z0-9_]{1,64}$/.test(key)) throw new Error('缺少有效设置键')
  const field = (await settingFields(key)).find(v => v.key === key)
  if (!field) throw new Error('未知设置键')
  return field
}

const descriptions = new Map(cases.map(entry => [entry.id, entry]))

export function validateRequest(id, confirmBattle, allowBattle = process.env.COCGO_ALLOW_BATTLE === '1') {
  const spec = descriptions.get(id)
  if (!spec) throw new Error('未知单项用例')
  if (spec.battle && (!allowBattle || confirmBattle !== true)) {
    throw new Error('实战需要 COCGO_ALLOW_BATTLE=1 和 confirmBattle=true')
  }
  if (!spec.battle && confirmBattle) throw new Error('非实战用例不能开启实战')
  return spec
}

// Limit the wire format to structured data. Never forward raw logcat, OCR content, stack traces or profiles.
export function parseEvent(line) {
  const status = line.match(/^INSTRUMENTATION_STATUS: (diag|matrix)=(.*)$/)
  if (!status) return
  const [, tag, data] = status
  const event = tag === 'diag' ? villageEvents('VillageQA ' + data)[0] ?? {} : {}
  delete event.source
  for (const part of data.split(/\s+/)) {
    const [key, value, rest] = part.split('=')
    if (!value || rest != null) continue
    if (/^(hostPid|gamePid|oldGame|slots|profiles|roundtrip|changed|plans|routing|available|insufficient|unconfirmed|researchRows|knownLevels|count|catalogSwitches|priorities|total|gemGates|battleGates|denied|leagueLayouts|invalidCounts|stable|attempts|deployed|gold|elixir|dark|targetGold|targetElixir|targetDark|x|y)$/.test(key) && /^\d{1,8}$/.test(value)) event[key] = Number(value)
    if (/^(troops|spells|siege)$/.test(key) && /^\d{1,3}\/\d{1,3}$/.test(value)) event[key] = value
    if (key === 'detail' && /^(CONFIRM|EDITOR|DRAWER|SCOUT|FIGHT|RESULT|FIELD|OTHER)$/.test(value)) event.detail = value
    if (key === 'frame' && /^\d{2}_[a-z_]{1,36}$/.test(value)) event.frame = value
    if (/^(goldPct|elixirPct)$/.test(key) && /^(?:100|[1-9]?\d|below_visible)$/.test(value)) event[key] = value
    if (/^(sourceUnchanged|savedToPlayer|migration|includeBuilder|met|dynamic|icons|oneHot|allOff)$/.test(key) && /^(?:true|false|pass)$/.test(value)) event[key] = value
  }
  return Object.keys(event).length ? event : undefined
}

async function hashes(device) {
  const values = await device.shell('sha256sum /sdcard/sunFiles/sun_config.json /sdcard/sunFiles/memory.json')
  const hashes = [...values.matchAll(/^([0-9a-f]{64})\s+/gm)].map(m => m[1])
  if (hashes.length !== 2) throw new Error('无法核对配置和进度文件')
  return { config: hashes[0], progress: hashes[1] }
}

const matrixProof = {
  settings_battle: e => e.battleGates > 0 && e.denied > 0,
  settings_catalog: e => e.catalogSwitches > 0 && e.priorities > 0,
  settings_storage: e => e.roundtrip > 0 && e.slots > 0,
  settings_dispatch: e => e.plans > 0 && e.routing > 0,
  settings_migrate: e => e.migration === 'pass',
  settings_sync: e => e.changed > 0 && e.sourceUnchanged === 'true',
  settings_spend: e => e.gemGates > 0,
  settings_selectors: e => e.leagueLayouts > 0
}

export function checkReceipt(spec, events, output, field) {
  const point = output.match(/\b(SingleFeatureTest|SettingFieldTest|RuntimeSettingsMatrixTest|ArmyPanel|TrainTroops|SearchOpponents|MainBaseAttack)\.kt:(\d+)\)/)
  const where = point ? ' ' + point[1] + '.kt#' + point[2] : ''
  if (!/^OK \(1 test\)\s*$/m.test(output) || !/^INSTRUMENTATION_CODE: -1\s*$/m.test(output) ||
      /INSTRUMENTATION_FAILED|FAILURES!!!|INSTRUMENTATION_STATUS_CODE: -[1234]/.test(output)) {
    throw new Error('设备端断言未通过或用例被跳过' + where)
  }
  if (!events.length) throw new Error('用例缺少回执')
  if (!events.some(e => e.hostPid > 0)) throw new Error('缺少调试进程号')
  if (spec.id === 'settings_field') {
    const action = field?.test === 'editor' ? 'restored' : field?.test
    const frames = field?.test === 'internal' ? [] : field?.test === 'fixed' ? ['before'] : ['before', 'changed', 'restored']
    const saved = events.filter(e => e.stage === 'field' && e.action === 'save')
    const proof = events.findIndex(e => e.stage === 'field' && e.action === action && e.savedToPlayer === 'false')
    const done = events.findIndex(e => e.stage === 'finished' && e.action === spec.id && e.finished === 'true' &&
      e.savedToPlayer === 'false')
    let prior = -1
    if (!field || proof < 0 || done <= proof ||
        (field.test === 'editor' ? saved.length !== 2 || events[proof].count !== 2 : saved.length > 0) ||
        !frames.every(name => {
          const index = events.findIndex(e => e.frame?.slice(3) === name && e.detail === 'FIELD')
          if (index <= prior || index >= proof) return false
          prior = index
          return true
        })) {
      throw new Error('未确认设置页、回读或恢复结果')
    }
    return
  }
  if (spec.coldStart === 'host') {
    if (!matrixProof[spec.id] || !events.some(matrixProof[spec.id])) throw new Error('缺少配置矩阵回执')
    return
  }
  let cursor = -1
  const requireNext = (verify, reason) => {
    cursor = events.findIndex((e, i) => i > cursor && verify(e))
    if (cursor < 0) throw new Error(reason)
    return events[cursor]
  }
  const image = (name, screen, detail) => requireNext(
    e => e.frame?.slice(3) === name && (!screen || e.screen === screen) && (!detail || e.detail === detail),
    '缺少阶段截图 ' + name)
  const action = (stage, name) => requireNext(e => e.stage === stage && e.action === name, '缺少步骤 ' + name)
  const full = e => e.icons === 'true' && ['troops', 'spells', 'siege'].every(k => {
    const m = /^(\d{1,3})\/([1-9]\d{0,2})$/.exec(e[k])
    return m && +m[1] === +m[2]
  })
  const first = requireNext(e => e.stage === 'start' && e.hostPid > 0 && Number.isInteger(e.oldGame), '缺少启动进程')
  requireNext(e => e.stage === 'cold_start' && e.gamePid > 0 && first.oldGame !== e.gamePid, '游戏未冷启动')
  image('ready', 'MAIN')
  if (spec.id.startsWith('builder_') || spec.id === 'switch_village') image('builder', 'BUILDER')
  function verifyCounters(id) {
    requireNext(e => e.stage === 'counters' && e.workers && e.goldPct != null && e.elixirPct != null, '缺少资源或工人')
    image('counters', id.startsWith('builder_') ? 'BUILDER' : 'MAIN')
  }
  function verifyPanel(id) {
    const target = id.endsWith('_buildings') ? 'BUILDINGS' : 'RESEARCH'
    image('panel', target)
    requireNext(e => e.stage === 'panel' && e.target === target && e.rowTap === 'false' &&
      e.total === e.available + e.insufficient + e.unconfirmed && Number(e.rows) <= e.available &&
      (target === 'RESEARCH' ? Number(e.rows) === 0 && e.total === e.researchRows && e.knownLevels <= e.available
        : e.researchRows === 0), '面板归类、价格或只读检查失败')
    image('dismissed', id.startsWith('builder_') ? 'BUILDER' : 'MAIN')
  }
  if (spec.id.endsWith('_counters')) verifyCounters(spec.id)
  if (spec.id.endsWith('_buildings') || spec.id.endsWith('_research')) verifyPanel(spec.id)
  if (spec.id === 'village_overlays') {
    for (const screen of ['GOLD_INFO', 'ELIXIR_INFO', 'DARK_INFO', 'EQUIPMENT', 'PETS']) {
      image(screen.endsWith('_INFO') ? 'info' : 'extra', screen)
      image('dismissed', 'MAIN')
    }
  }
  if (spec.id === 'village_tour') {
    for (const id of ['main_counters', 'main_buildings', 'main_research', 'main_settings',
      'focus_guard', 'builder_counters', 'builder_buildings', 'builder_research']) {
      action('tour', id)
      const builder = id.startsWith('builder_')
      if (builder) image('builder', 'BUILDER')
      if (id.endsWith('_counters')) verifyCounters(id)
      else if (id === 'main_settings') {
        image('settings', 'MORE_SETTINGS')
        if (action('settings', 'located').tapped !== 'false') throw new Error('导出未拦截')
      } else if (id === 'focus_guard') {
        if (action('guard', 'stop_background').touches !== '0') throw new Error('失焦后有触摸')
      } else verifyPanel(id)
      image('checkpoint', builder ? 'BUILDER' : 'MAIN')
    }
  }
  if (spec.id === 'main_settings') {
    image('settings', 'MORE_SETTINGS')
    action('settings', 'located')
  }
  if (spec.id === 'focus_guard') action('guard', 'stop_background')
  if (['main_icons', 'main_confirm', 'main_menu'].includes(spec.id)) image('army_menu', 'ARMY')
  if (spec.id === 'main_icons') {
    image('roster_stable', null, 'EDITOR')
    requireNext(e => e.stage === 'roster' && e.icons === 'true', '军队、法术或攻城机器缺图')
    image('drawer', null, 'DRAWER')
    requireNext(e => e.stage === 'drawer' && e.count === 18 && e.total === 18 && e.icons === 'true', '抽屉缺图')
  }
  if (spec.id === 'main_confirm') {
    image('confirmation', null, 'CONFIRM')
    requireNext(e => e.stage === 'confirm' && e.icons === 'true' && e.troops && e.spells && e.siege &&
      e.tapped === 'false', '进攻确认页容量或图标未核实')
  }
  if (spec.id === 'main_train') {
    requireNext(e => e.stage === 'main_train' && e.action === 'keep_full' && full(e), '未证明已满编且图标正常')
    action('guard', 'intercepted')
  }
  if (spec.id === 'main_search_exit') {
    action('main_search', 'opponent')
    action('main_search', 'budget')
    action('main_search', 'leave_scout')
    action('main_search', 'search_return')
    if (events.some(e => ['next', 'battle', 'unit_used'].includes(e.action))) throw new Error('安全退出时发生多余操作')
  } else if (spec.battle) {
    action('main_search', 'confirm_army')
    image('confirm_army', 'ARMY_CONFIRM', 'CONFIRM')
    requireNext(e => e.stage === 'main_search' && e.action === 'opponent' && e.met === 'true', '没有合格对手')
    image('opponent', 'BATTLE', 'SCOUT')
    const { count } = action('main_deploy', 'deploy_check')
    if (!Number.isInteger(count) || count < 1 || count > 13) throw new Error('未识别兵种数')
    action('main_deploy', 'battle')
    image('battle', 'BATTLE', 'FIGHT')
    const used = new Set()
    for (let i = 1; i <= count; i++) {
      const card = action('main_deploy', i === 1 ? 'unit_used' : 'stack_used')
      if (card.count !== i || !Number.isInteger(card.x) || card.x < 46 || card.x > 1233 ||
          [...used].some(x => Math.abs(x - card.x) < 90)) throw new Error('下兵回执重复或不完整')
      used.add(card.x)
      image(card.action, 'BATTLE', 'FIGHT')
    }
    const deployed = action('main_deploy', 'deployed')
    if (deployed.count !== count || deployed.total !== count) throw new Error('未确认所有兵种耗尽')
    action('main_result', 'settlement')
    image('settlement', 'SETTLEMENT', 'RESULT')
    if (!(Number(action('main_result', 'returned').stableFrames) >= 2)) throw new Error('缺少连续回村帧')
    image('returned', 'MAIN')
  }
  image('end', 'MAIN')
  requireNext(e => e.stage === 'finished' && e.action === spec.id && e.finished === 'true' &&
    e.runtimeJob === 'false', '缺少结束回执')
}

const runs = new Map()
let busy
export const diagnosing = () => Boolean(busy)
const digest = bytes => createHash('sha256').update(bytes).digest('hex')

export async function startCase({ serial, id, confirmBattle, key }) {
  const spec = validateRequest(id, confirmBattle)
  const field = await fieldOf(id, key)
  if (busy) throw new Error('已有用例运行中，请先查询 ' + busy)
  const runId = randomUUID()
  busy = runId
  try {
    const device = await select(serial, new AbortController().signal)
    const target = process.env.COCGO_DIAGNOSTICS_DIR
    const root = target ? resolve(target) : await mkdtemp(join(tmpdir(), 'cocgo-'))
    const dir = join(root, runId)
    await mkdir(root, { recursive: true, mode: 0o700 })
    await mkdir(dir, { mode: 0o700 })
    const summary = { runId, id, field, serial: device.serial, status: 'starting', started: new Date().toISOString(),
      events: [], frames: [], directory: dir }
    const run = { summary, device, spec, stop: false }
    runs.set(runId, run)
    if (runs.size > 50) runs.delete(runs.keys().next().value)
    run.task = runTest(run).finally(() => { busy = undefined })
    return summary
  } catch (error) {
    busy = undefined
    throw error
  }
}

async function runTest(run) {
  const { summary: s, device, spec } = run
  const dir = s.directory
  const cache = 'cache/case-' + s.runId
  const lock = 'cache/cocgo-single-case'
  const gameCase = spec.coldStart === 'host+game'
  const hasCache = gameCase || spec.id === 'settings_field'
  let locked = false
  let copy = Promise.resolve()
  let frameError = false
  const receive = line => {
    const event = parseEvent(line)
    if (!event || s.events.length >= 500) return
    s.events.push(event)
    if (!event.frame) return
    const name = event.frame
    copy = copy.then(async () => {
      const bytes = await device.diagnosticFrame(s.runId, name)
      await writeFile(join(dir, name + '.png'), bytes, { flag: 'wx', mode: 0o600 })
      s.frames.push({ name, sha256: digest(bytes) })
      await device.shell('run-as', host, 'rm', cache + '/' + name + '.png')
    }).catch(() => { frameError = true })
  }
  let passed = false
  try {
    if (!(await device.shell('pm list instrumentation')).includes(host + '.test/androidx.test.runner.AndroidJUnitRunner (target=' + host + ')')) {
      throw new Error('未安装匹配的 Debug 测试 APK')
    }
    // An atomic lock on the emulator also excludes a second MCP server using another ADB alias.
    await device.shell('run-as', host, 'mkdir', lock).catch(() => { throw new Error('设备正被调试或宿主不可调试') })
    locked = true
    s.before = await hashes(device)
    const prior = await device.pid()
    s.previousHost = prior
    if (prior) {
      const { runtime } = await device.status()
      if (!runtime || runtime.jobActive !== false || runtime.switching !== false ||
          runtime.running || runtime.autoRun || runtime.playing || runtime.mode === 'Run' ||
          prior !== await device.pid()) throw new Error('宿主运行中或状态不明确，拒绝打断')
      await device.shell('am', 'force-stop', host)
      if (await device.pid()) throw new Error('宿主未停止')
    }
    if (run.stop) { run.cancelled = true; return }
    const test = gameCase ? liveClass : s.field ? editorClass : matrix + logic[spec.id][1]
    s.status = 'running'
    const output = await device.instrument(test, s.runId, spec.id, spec.battle, receive, s.field?.key)
    await copy
    checkReceipt(spec, s.events, output, s.field)
    if (prior && s.events.find(e => e.hostPid)?.hostPid === prior) throw new Error('宿主没有重新启动')
    if (frameError || s.frames.length !== s.events.filter(e => e.frame).length) throw new Error('截图回传不完整')
    passed = true
  } catch (error) {
    s.error = error.message
  } finally {
    await copy
    if (locked) {
      const pid = s.events.find(e => e.hostPid)?.hostPid
      if (Number.isInteger(pid) && pid > 0) {
        try {
          const log = await device.shell('logcat', '--pid=' + pid, '-d', '-t', '320', '-v', 'brief', 'sun_debug:V', "'*:S'")
          s.runtime = villageEvents(log).filter(e => e.source !== 'VillageQA').slice(-160)
        } catch {
          s.runtimeWarning = true
        }
      }
      try {
        s.after = await hashes(device)
        s.unchanged = s.before?.config === s.after.config && s.before?.progress === s.after.progress
        if (!s.unchanged) { passed = false; s.error ??= '配置或进度文件发生变化' }
      } catch {
        passed = false
        s.error ??= '未能完成配置复核'
      }
      if (hasCache) {
        await device.shell('run-as', host, 'rm', '-f', cache + '/stop').catch(() => {})
        await device.shell('run-as', host, 'rmdir', cache).catch(() => { s.cacheWarning = true })
      }
      await device.shell('run-as', host, 'rmdir', lock).catch(() => { passed = false; s.lockWarning = true })
    }
    const confirmed = run.cancelled || s.events.some(e => e.stage === 'stop' && e.action === 'cancelled')
    const status = confirmed && s.unchanged && !s.lockWarning ? 'stopped' : passed ? 'passed' : 'failed'
    if (status === 'stopped') delete s.error
    s.ended = new Date().toISOString()
    try {
      await writeFile(join(dir, 'result.json'), JSON.stringify({ ...s, status }, null, 2), { flag: 'wx', mode: 0o600 })
      s.status = status
    } catch {
      s.status = 'failed'
      s.error ??= '无法保存报告'
    }
  }
}

function lookup(id) {
  const run = runs.get(id)
  if (!run) throw new Error('本服务会话没有此用例')
  return run
}

export async function statusOf(id, waitMs = 0) {
  const run = lookup(id)
  if (waitMs && busy === id) {
    const timer = new AbortController()
    try { await Promise.race([run.task, sleep(waitMs, null, { signal: timer.signal })]) }
    finally { timer.abort() }
  }
  return run.summary
}

export async function caseFrame(id, name) {
  const { summary } = lookup(id)
  const frame = summary.frames.find(f => f.name === name)
  if (!frame) throw new Error('没有此截图')
  const bytes = await readFile(join(summary.directory, name + '.png'))
  if (digest(bytes) !== frame.sha256) throw new Error('截图校验失败')
  return bytes.toString('base64')
}

export async function stopCase(id) {
  const run = lookup(id)
  if (busy !== id) return run.summary
  if (run.summary.status === 'running' && run.spec.coldStart === 'host' && !run.summary.field) {
    throw new Error('无触摸的本地矩阵正在退出，请查询最终回执')
  }
  run.stop = true
  if (run.summary.status === 'running') {
    let sent = false
    const marker = 'cache/case-' + id + '/stop'
    for (let attempt = 0; attempt < 15 && busy === id; attempt++) {
      try {
        await run.device.shell('run-as', host, 'touch', marker)
        sent = true
        break
      } catch {
        await sleep(200)
      }
    }
    if (!sent && busy === id) throw new Error('停止请求未送达，请查询状态')
  }
  return statusOf(id, 3000)
}
