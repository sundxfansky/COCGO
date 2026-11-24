import { upgradeQueue } from './village-work.js';

const nightGroups = new Set(['buildings2', 'traps2', 'heroes2', 'units2']);
const halls = new Set([1000001, 1000034]);

export const itemWorld = (item) => nightGroups.has(item.group) ? 'night' : 'home';

export function villageEntries(snapshot, world, upgrades) {
  const hall = world === 'night' ? snapshot.builderHall : snapshot.townHall;
  return snapshot.items.flatMap((item, index) => {
    if (itemWorld(item) !== world) return [];
    const { levels = {}, resource } = upgrades[item.id] || {};
    const eligible = Object.keys(levels).map(Number).filter((level) => levels[level][0] <= hall);
    const candidate = eligible.length && !halls.has(item.id) ? Math.max(...eligible) : undefined;
    // Only use levels with a complete catalog path, including the imported level.
    const max = candidate !== undefined && item.level <= candidate && levels[item.level] ? candidate : undefined;
    const queue = upgradeQueue(item);
    return [{ item, index, levels, resource, max, queue }];
  });
}

export function upgradeEstimate(entry, target, discount = 0) {
  const { item, levels, resource, max } = entry;
  if (max === undefined || target > max || target <= item.level) return null;
  let seconds = 0;
  const costs = {};
  for (let level = item.level + 1; level <= target; level++) {
    if (!levels[level]) return null;
    const [, duration, cost] = levels[level];
    seconds += Math.floor((duration ?? 0) * (100 - discount) / 100);
    if (typeof cost === 'number' && resource) {
      costs[resource] = (costs[resource] || 0) + Math.floor(cost * (resource === 'Gems' ? 100 : 100 - discount) / 100);
    } else if (cost && typeof cost === 'object') {
      for (const [ore, value] of Object.entries(cost)) costs[ore] = (costs[ore] || 0) + value;
    }
  }
  return { seconds, costs };
}

export function villageProgress(entries) {
  const progress = {};
  for (const { queue, item, max } of entries) {
    if (!queue || !max) continue;
    const group = progress[queue] ??= { current: 0, max: 0 };
    group.current += item.level * item.count;
    group.max += max * item.count;
  }
  return progress;
}
