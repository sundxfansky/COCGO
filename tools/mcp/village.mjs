// Keep the diagnostic view independent of user text, account metadata and raw log lines.
const fields = {
  stage: /^[a-z][a-z_]{0,31}$/,
  action: /^[A-Za-z][A-Za-z_]{0,39}$/,
  reason: /^[a-z][a-z_]{0,31}$/,
  step: /^[a-z_]{2,24}\.[a-z_]{2,36}$/,
  screen: /^[A-Z_]{2,24}$/,
  scene: /^(?:INVALID|LOADING|DIALOG|WELCOME|SKIN_PROMO|CARD_PROMO|STAR_BONUS|BUILDINGS|RESEARCH|EQUIPMENT|PETS|PANEL|PROFILE|SETTINGS|MORE_SETTINGS|ARMY|ARMY_CONFIRM|ARMY_EDITOR|TROOP_DRAWER|REWARD|SETTLEMENT|GOLD_INFO|ELIXIR_INFO|DARK_INFO|BATTLE|FIND_MATCH|UNKNOWN|HOME|MAIN|BUILDER)$/,
  home: /^(?:true|false)$/,
  search: /^(?:true|false)$/,
  editor: /^(?:true|false)$/,
  initial: /^[A-Z_]{2,24}$/,
  target: /^(?:Main|Builder|RESEARCH|BUILDINGS)$/,
  base: /^(?:Main|Builder)$/,
  world: /^(?:Main|Builder)$/,
  result: /^(?:[A-Z_]{2,24}|success|failed|unknown|null)$/,
  prompt: /^[A-Z_]{2,24}$/,
  tapped: /^(?:true|false)$/,
  lab: /^(?:[01]\/1|unknown)$/,
  count: /^(?:\d{1,3}|unknown)$/,
  workers: /^\d{1,2}\/\d{1,2}$/,
  rows: /^\d{1,3}$/,
  elapsedMs: /^\d{1,8}$/,
  sailX: /^\d{1,4}$/,
  sailY: /^\d{1,4}$/,
  enabled: /^\d{1,3}$/,
  case: /^(?:disabled|attack_off|manual|train_failed|on|plugin_off|interrupted)$/,
  training: /^(?:true|false)$/,
  attack: /^(?:true|false)$/,
  intercepted: /^\d{1,3}$/,
  touches: /^\d{1,3}$/,
  workerGate: /^(?:true|false)$/,
  labFree: /^(?:true|false)$/,
  expected: /^(?:CN|GLOBAL)$/,
  actual: /^(?:CN|GLOBAL)$/,
  before: /^[A-Z_]{2,24}$/,
  after: /^[A-Z_]{2,24}$/,
  recovery: /^[A-Z_]{2,24}$/,
  stableFrames: /^\d{1,3}$/,
  runtimeJob: /^(?:true|false)$/,
  rowTap: /^(?:true|false)$/,
  confirm: /^(?:true|false)$/,
  finished: /^(?:true|false)$/,
}
export function villageEvents(logs) {
  const events = []
  for (const line of String(logs || '').split(/\r?\n/)) {
    const match = line.match(/\b(VillageCheck|WorldPlan|PlannerQA|AccountCheck|VillageQA)\s+(.+)$/)
    if (!match) continue
    const event = { source: match[1] }
    for (const word of match[2].split(/\s+/)) {
      const [key, value, extra] = word.split('=')
      if (value && !extra && Object.hasOwn(fields, key) && fields[key].test(value)) event[key] = value
    }
    if (event.source === 'VillageCheck' && event.stage === 'bars') {
      // Never publish OCR amounts, only a bounded percentage or a non-numeric outcome.
      for (const [, name, value] of match[2].matchAll(/(?:^|\s)(gold|elixir)=(100|[1-9]?\d|below_visible|null)(?=\s|$)/g)) {
        event[name + 'Percent'] = value
      }
    }
    if (Object.keys(event).length > 1) events.push(event)
  }
  return events
}
