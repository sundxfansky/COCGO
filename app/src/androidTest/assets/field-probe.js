// Loaded by the Android test APK into the isolated local editor only.
// A caller can choose a schema key, never a selector, script, value or URL.
(key, op, argument) => {
  if (location.origin !== 'https://appassets.androidplatform.net') return { error: 'origin' }
  const pick = selector => document.querySelector(selector)
  const row = pick('[data-priority-key="' + key + '"]') || pick('[data-config-key="' + key + '"]')
  const rank = row?.dataset.priorityKey === key
  const sw = row?.querySelector('button[role=switch]')
  const list = row?.querySelector('button[aria-haspopup=dialog]')
  const input = row?.querySelector('input')
  const summary = row?.closest('details')?.querySelector('summary')
  const surface = document.querySelector('.settings-scroll')
  const actions = {
    accounts: () => pick('[role=tab][aria-label="账号设置"]'),
    tools: () => pick('[role=tab][aria-label="设备工具"]'),
    detail: () => pick('.compact-account-open'),
    builder: () => pick('.world-bar .segments button:nth-child(2)'),
    copy: () => pick('details.copy-card > summary'),
    section: () => summary,
    update: () => pick('button[aria-label="更新数量"]'),
    save: () => pick('button.settings-save'),
    toggle: () => sw,
    option: () => list,
    select: () => row?.querySelectorAll('dialog[open] .select-options button')?.[argument],
    move: () => row?.querySelector('.reorder-actions button[title="' + (argument === 1 ? '下移' : '上移') + '"]')
  }
  if (op === 'ready') return { ready: !!pick('.settings-save') && !!pick('.home-grid') }
  if (op === 'status') {
    if (!row || !(rank || input || sw || list)) return null
    const kind = rank ? 'rank' : sw ? 'toggle' : list ? 'option' : 'input'
    const value = rank ? row.querySelector('.rank').textContent : sw ? sw.getAttribute('aria-checked') :
      list ? String([...row.querySelectorAll('.select-options button')].findIndex(b => b.getAttribute('aria-pressed') === 'true')) : input.value
    const field = rank ? row.querySelector('.reorder-actions button:not([disabled])') : (sw || list || input)
    return { kind, value, disabled: !field || field.disabled,
      closed: !!summary && !summary.closest('details').open, count: list ? row.querySelectorAll('.select-options button').length : 0 }
  }
  if (op === 'write') {
    if (!input || input.disabled || input.type === 'password') return { error: 'input' }
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(input, argument)
    input.dispatchEvent(new Event('input', { bubbles: true }))
    return { ok: true }
  }
  if (op === 'center') {
    if (!row || !surface) return null
    row.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' })
    return { ok: row.getBoundingClientRect().height > 0 }
  }
  if (!Object.hasOwn(actions, op)) return { error: 'action' }
  const el = actions[op]()
  if (!el || el.disabled || !el.getClientRects().length) return null
  if (!['save', 'accounts', 'tools'].includes(op)) {
    el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' })
  }
  const rect = el.getBoundingClientRect()
  const x = rect.left + rect.width / 2
  const y = rect.top + rect.height / 2
  const top = document.elementFromPoint(x, y)
  if (!top || !el.contains(top)) return null
  return { x: x / innerWidth, y: y / innerHeight, viewport: innerWidth }
}
