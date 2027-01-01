import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runtimeBadge, runtimeHelp, storedOnlyKeys } from './runtimeSupport.js';

const catalog = JSON.parse(readFileSync(new URL('./schema.json', import.meta.url), 'utf8')).modules;
const keys = new Set(catalog.flatMap(m => m.settings.map(s => s.key)));

test('every stored-only key exists and has a clear explanation', () => {
  assert.equal(storedOnlyKeys.size, 46);
  for (const key of storedOnlyKeys) {
    assert.ok(keys.has(key), key);
    assert.equal(runtimeBadge(key), '仅保存');
    assert.ok(runtimeHelp({ key }).length > 12);
  }
});
test('distinguish legacy settings, research limitations and actual runtime controls', () => {
  for (const key of ['play_tournament', 'record_progress', 'runtime_screenshot', 'auto_attack']) {
    assert.equal(runtimeBadge(key), '');
  }
  assert.equal(runtimeBadge('play_ladder'), '仅保存');
  assert.equal(runtimeBadge('minion_prince'), '暂跳过');
  for (const key of ['research_setting','builder_base_research']) {
    assert.equal(runtimeBadge(key), '侧栏需确认');
    assert.match(runtimeHelp({key}), /手动确认/);
  }
  assert.equal(runtimeHelp({key: 'auto_attack', help: '示例'}), '示例');
});
