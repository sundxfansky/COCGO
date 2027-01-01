import assert from 'node:assert/strict';
import test from 'node:test';
import { helpLayout } from './helpLayout.js';

const viewport = { top: 86, bottom: 286 };

test('compact help follows the same question mark after scrolling', () => {
  const middle = helpLayout({ top: 162.5, bottom: 178.5 }, viewport, 39.6);
  assert.equal(middle.bottom, 286);
  const end = helpLayout({ top: 267.5, bottom: 283.5 }, viewport, 39.6);
  assert.equal(end.bottom, 261.5);
  assert.ok(end.bottom - end.maxHeight >= viewport.top);
});

test('long help scrolls inside the larger space without covering its toggle', () => {
  for (const bottom of [216, 286, 580]) {
    for (let top = 86; top <= bottom - 16; top++) {
      const box = helpLayout({ top, bottom: top + 16 }, { top: 86, bottom }, 1024);
      assert.ok(box.bottom <= bottom && box.bottom - box.maxHeight >= 86);
      assert.ok(box.bottom <= top - 6 || box.bottom - box.maxHeight >= top + 16 + 6);
    }
  }
});

test('the disclosure closes when the question mark leaves the scroll viewport', () => {
  assert.equal(helpLayout({ top: 62, bottom: 78 }, viewport, 40), null);
  assert.equal(helpLayout({ top: 290, bottom: 306 }, viewport, 40), null);
});
