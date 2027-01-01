import test from 'node:test'
import assert from 'node:assert/strict'
import { villageEvents } from './village.mjs'

test('village view keeps only typed decisions and preserves their order', () => {
  const data = [
    '[12:01] VillageCheck stage=navigation screen=DIALOG target=Main action=RECONNECT',
    'VillageCheck stage=connection prompt=IDLE tapped=true password=ignored',
    'PlannerQA world=Main step=main_attack.attack action=skip_setting',
    'VillageQA after=MAIN finished=true runtimeJob=false',
  ].join('\r\n')
  assert.deepEqual(villageEvents(data), [
    { source: 'VillageCheck', stage: 'navigation', screen: 'DIALOG', target: 'Main', action: 'RECONNECT' },
    { source: 'VillageCheck', stage: 'connection', prompt: 'IDLE', tapped: 'true' },
    { source: 'PlannerQA', world: 'Main', step: 'main_attack.attack', action: 'skip_setting' },
    { source: 'VillageQA', after: 'MAIN', finished: 'true', runtimeJob: 'false' },
  ])
})
test('village diagnostics omit account fields, arbitrary text and unrelated lines', () => {
  assert.deepEqual(villageEvents('nickname=hello\nVillageQA token=foo __proto__=1\nVillageCheck action=abc?xyz'), [])
  assert.deepEqual(villageEvents('VillageCheck stage=research_list target=骷髅气球 count=1 user_id=10086'), [
    { source: 'VillageCheck', stage: 'research_list', count: '1' },
  ])
  assert.deepEqual(villageEvents(null), [])
})
test('only tagged resource bars include percentages and probes omit coordinates', () => {
  assert.deepEqual(villageEvents([
    'VillageCheck stage=bars base=Main gold=below_visible elixir=16',
    'VillageCheck stage=bars base=Builder gold=17 elixir=100',
    'VillageCheck stage=bars gold=101 elixir=1234567',
    'VillageQA id=private scene=MAIN home=true search=true army=83,631 editor=false gold=5',
  ].join('\n')), [
    { source: 'VillageCheck', stage: 'bars', base: 'Main', goldPercent: 'below_visible', elixirPercent: '16' },
    { source: 'VillageCheck', stage: 'bars', base: 'Builder', goldPercent: '17', elixirPercent: '100' },
    { source: 'VillageCheck', stage: 'bars' },
    { source: 'VillageQA', scene: 'MAIN', home: 'true', search: 'true', editor: 'false' },
  ])
})
