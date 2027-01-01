import test from 'node:test'
import assert from 'node:assert/strict'
import { cases, validateRequest, fieldOf, settingFields, parseEvent, checkReceipt, caseFrame, statusOf, stopCase } from './diagnostics.mjs'

const output = 'OK (1 test)\nINSTRUMENTATION_CODE: -1\n'
const spec = id => cases.find(c => c.id === id)
const start = [{ stage: 'start', oldGame: 17, hostPid: 27 },
  { stage: 'cold_start', gamePid: 33 }, { frame: '01_ready', screen: 'MAIN' }]
const end = id => [{ frame: '99_end', screen: 'MAIN' }, { stage: 'finished', action: id, finished: 'true', runtimeJob: 'false' }]
const check = (id, events) => checkReceipt(spec(id), [...start, ...events, ...end(id)], output)
const step = (stage, action, extra) => ({ stage, action, ...extra })
const image = (frame, detail, screen = 'UNKNOWN') => ({ frame, screen, detail })

test('resource and upgrade overlays require five separate returns to Main', () => {
  const frames = ['GOLD_INFO', 'ELIXIR_INFO', 'DARK_INFO', 'EQUIPMENT', 'PETS'].flatMap((screen, i) => [
    image(i < 3 ? '02_info' : '03_extra', 'OTHER', screen), image('04_dismissed', 'OTHER', 'MAIN')
  ])
  check('village_overlays', frames)
  for (const i of frames.keys()) assert.throws(() => check('village_overlays', frames.toSpliced(i, 1)))
  assert.throws(() => check('village_tour', frames))
})

test('only known isolated cases, only double consent for real battles', () => {
  assert.equal(new Set(cases.map(e => e.id)).size, cases.length)
  assert.throws(() => validateRequest('unknown'))
  for (const s of cases) {
    if (s.battle) {
      for (const args of [[false, false], [true, false], [false, true], ['true', true]]) {
        assert.throws(() => validateRequest(s.id, ...args))
      }
      assert.equal(validateRequest(s.id, true, true), s)
    } else {
      assert.equal(validateRequest(s.id, false, false), s)
      assert.throws(() => validateRequest(s.id, true, true))
    }
  }
})

test('field pages are unique and contain no account values', async () => {
  const list = await settingFields()
  assert.equal(list.length, 560)
  assert.equal(new Set(list.map(v => v.key)).size, list.length)
  assert.equal(list.filter(v => v.test === 'editor').length, 553)
  assert.equal(list.filter(v => v.test === 'internal').length, 6)
  assert.equal((await fieldOf('settings_field', 'qq_authorization_slot')).test, 'fixed')
  assert.ok((await settingFields('自动进攻')).some(v => v.key === 'auto_attack'))
  assert.ok(list.every(v => !('value' in v) && !('defaultValue' in v)))
  for (const field of [null, undefined, 'auto_attack;touch', '../', 'not_a_key', 'a'.repeat(65)]) {
    await assert.rejects(fieldOf('settings_field', field))
  }
  await assert.rejects(fieldOf('main_home', 'auto_attack'))
  await assert.rejects(settingFields('x'.repeat(81)))
})

test('structured lines only, no arbitrary raw text or file paths', () => {
  const text = 'INSTRUMENTATION_STATUS: diag='
  assert.deepEqual(parseEvent(text + 'stage=panel action=located account=private password=hidden rows=2 available=2'),
    { stage: 'panel', action: 'located', rows: '2', available: 2 })
  assert.equal(parseEvent(text + 'gold=-2 elapsedMs=oops frame=../../file detail=INVALID name=someone'), undefined)
  assert.equal(parseEvent('text ' + text + 'frame=01_ready'), undefined)
  assert.deepEqual(parseEvent('INSTRUMENTATION_STATUS: matrix=hostPid=72 plans=150'), { hostPid: 72, plans: 150 })
  assert.deepEqual(parseEvent(text + 'stage=stop action=cancelled'), { stage: 'stop', action: 'cancelled' })
})

test('missing, skipped, same-process or out-of-order receipts never pass', async () => {
  const valid = [...start, ...end('main_home')]
  checkReceipt(spec('main_home'), valid, output)
  for (const raw of ['', output + 'INSTRUMENTATION_STATUS_CODE: -3', output + 'FAILURES!!!']) {
    assert.throws(() => checkReceipt(spec('main_home'), valid, raw))
  }
  assert.throws(() => checkReceipt(spec('main_home'), valid.toReversed(), output))
  assert.throws(() => checkReceipt(spec('main_home'), valid.map(e => e.gamePid ? { ...e, gamePid: 17 } : e), output))
  for (const fn of [caseFrame, statusOf, stopCase]) await assert.rejects(fn('unknown'))
})

test('field requires save, readback, restore, screenshots in order and player isolation', () => {
  const id = 'settings_field'
  const events = [start[0], image('01_before', 'FIELD'), image('02_changed', 'FIELD'),
    step('field', 'save'), step('field', 'save'), image('03_restored', 'FIELD'),
    step('field', 'restored', { count: 2, savedToPlayer: 'false' }),
    step('finished', id, { finished: 'true', savedToPlayer: 'false' })]
  const validate = v => checkReceipt(spec(id), v, output, { test: 'editor' })
  validate(events)
  for (const i of events.keys()) assert.throws(() => validate(events.toSpliced(i, 1)))
  assert.throws(() => validate(events.map(e => e.savedToPlayer ? { ...e, savedToPlayer: 'true' } : e)))
})

test('drawer sample must cover the six elixir units as well as squads', () => {
  const items = [image('02_army_menu', 'OTHER', 'ARMY'), image('03_roster_stable', 'EDITOR'),
    { stage: 'roster', icons: 'true' }, image('04_drawer', 'DRAWER'),
    { stage: 'drawer', count: 18, total: 18, icons: 'true' }]
  check('main_icons', items)
  for (const count of [6, 12, 17]) assert.throws(() => check('main_icons', [...items.slice(0, -1), { ...items.at(-1), count }]))
})

test('red prices are counted separately from eligible actions', () => {
  const items = [image('02_panel', 'OTHER', 'BUILDINGS'),
    { stage: 'panel', target: 'BUILDINGS', rows: '0', total: 5, available: 0, insufficient: 5, unconfirmed: 0, researchRows: 0, rowTap: 'false' },
    image('03_dismissed', 'OTHER', 'MAIN')]
  check('main_buildings', items)
  for (const invalid of [{ rows: '1' }, { total: 1 }, { rowTap: 'true' }, { researchRows: 1 }]) {
    assert.throws(() => check('main_buildings', items.with(1, { ...items[1], ...invalid })))
  }
})

test('complete battle proof uses unique exhausted slots and a verified settlement in order', () => {
  const deploy = (action, extra) => step('main_deploy', action, extra)
  const events = [
    step('main_search', 'confirm_army'), image('02_confirm_army', 'CONFIRM', 'ARMY_CONFIRM'),
    step('main_search', 'opponent', { met: 'true' }), image('03_opponent', 'SCOUT', 'BATTLE'),
    deploy('deploy_check', { count: 5 }), deploy('battle'), image('04_battle', 'FIGHT', 'BATTLE'),
    ...[59, 156, 252, 349, 446].flatMap((x, i) => {
      const name = i === 0 ? 'unit_used' : 'stack_used'
      return [deploy(name, { count: i + 1, x }), image('0' + (i + 5) + '_' + name, 'FIGHT', 'BATTLE')]
    }),
    deploy('deployed', { count: 5, total: 5 }), step('main_result', 'settlement'), image('10_settlement', 'RESULT', 'SETTLEMENT'),
    step('main_result', 'returned', { stableFrames: '6' }), image('11_returned', 'OTHER', 'MAIN')
  ]
  check('main_battle', events)
  for (const i of events.keys()) assert.throws(() => check('main_battle', events.toSpliced(i, 1)))
  assert.throws(() => check('main_battle', events.map(e => e.x === 156 ? { ...e, x: 60 } : e)))
  assert.throws(() => check('main_battle', events.map(e => e.stableFrames ? { ...e, stableFrames: '1' } : e)))
  assert.throws(() => check('main_battle', events.map(e => e.detail === 'RESULT' ? { ...e, screen: 'UNKNOWN' } : e)))
  assert.throws(() => check('main_battle', events.map(e => e.action === 'opponent' ? { ...e, met: 'false' } : e)))
})
