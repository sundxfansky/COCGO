// A fixed bubble and a scrolling trigger live in different coordinate systems.
// Use the larger free space unless the text already fits in its ordinary footer position.
export function helpLayout(trigger, viewport, contentHeight) {
  const gap = 6;
  if (trigger.bottom <= viewport.top || trigger.top >= viewport.bottom) return null;
  const above = Math.max(0, trigger.top - gap - viewport.top);
  const below = Math.max(0, viewport.bottom - trigger.bottom - gap);
  if (Math.max(above, below) < 20) return null;
  return below >= contentHeight || below >= above
    ? { bottom: viewport.bottom, maxHeight: below }
    : { bottom: trigger.top - gap, maxHeight: above };
}
