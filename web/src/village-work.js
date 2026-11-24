const construction = new Set(['buildings', 'traps', 'heroes', 'guardians']);
const research = new Set(['units', 'spells', 'siege_machines']);
const builderBase = new Set(['buildings2', 'traps2', 'heroes2']);

export const queueLabels = {
  builder: '工人', lab: '实验室', pet: '战宠', nightBuilder: '建筑大师', nightLab: '星空实验室',
  wall: '城墙', equipment: '装备',
};

export function upgradeQueue(item) {
  if (item.id === 1000010 || item.id === 1000033) return 'wall';
  if (construction.has(item.group)) return 'builder';
  if (research.has(item.group)) return 'lab';
  if (item.group === 'pets') return 'pet';
  if (item.group === 'equipment') return 'equipment';
  if (builderBase.has(item.group)) return 'nightBuilder';
  if (item.group === 'units2') return 'nightLab';
  return undefined;
}

const boostKeys = {
  builder: ['builder_boost', 'builder_consumable'],
  lab: ['lab_boost', 'lab_consumable'],
  pet: ['pet_boost', 'lab_consumable'],
  nightBuilder: ['clocktower_boost'],
  nightLab: ['clocktower_boost'],
};

/** Work is measured at normal speed. Each effect expires on its own schedule. */
function timeForWork(seconds, work) {
  let low = 0;
  let high = seconds;
  while (low < high) {
    const mid = Math.floor((low + high) / 2);
    if (work(mid) < seconds) low = mid + 1;
    else high = mid;
  }
  return low;
}

function effectWork(elapsed, primary, secondary, priority, speed) {
  const first = Math.min(elapsed, primary);
  const second = Math.min(elapsed, secondary);
  // The stronger construction effect takes precedence. Soup adds its speed independently.
  return first * (speed - 1) + (priority ? Math.max(0, second - first) : second) * 3;
}

function projectJob(item, queue, boosts, helper) {
  const [primaryKey, secondaryKey] = boostKeys[queue] || [];
  const primary = boosts[primaryKey] || 0;
  const secondary = boosts[secondaryKey] || 0;
  const priority = queue === 'builder';
  const speed = priority || queue === 'nightBuilder' || queue === 'nightLab' ? 10 : 24;
  const helperLevel = helper?.level || 0;
  const active = helperLevel ? item.helperSeconds || 0 : 0;
  const next = helperLevel && item.helperRecurring ? (helper.cooldown || boosts.helper_cooldown || 0) : 0;
  const session = 3600;
  const cycle = 24 * session;
  const repeatAt = next ? Math.max(next, active) : 0;

  function helperWork(at) {
    const sinceRepeat = repeatAt ? Math.max(0, at - repeatAt) : 0;
    return (Math.min(at, active) + Math.floor(sinceRepeat / cycle) * session + Math.min(sinceRepeat % cycle, session)) * helperLevel;
  }

  return timeForWork(item.seconds, (seconds) =>
    seconds + effectWork(seconds, primary, secondary, priority, speed) + helperWork(seconds));
}

export function exportElapsed(capturedAt, now) {
  return capturedAt > 0 ? Math.max(0, Math.floor((now - capturedAt) / 1000)) : 0;
}

export function villageJobs(items, boosts = {}) {
  const helpers = {
    builder: items.find((item) => item.group === 'helpers' && item.id === 93000000),
    lab: items.find((item) => item.group === 'helpers' && item.id === 93000001),
  };
  return items.flatMap((item, index) => {
    if (!item.seconds) return [];
    const queue = upgradeQueue(item);
    const finishesAt = projectJob(item, queue, boosts, helpers[queue]);
    return [{ item, index, queue, finishesAt }];
  }).sort((a, b) => a.finishesAt - b.finishesAt);
}

export function villageSchedule(summary) {
  if (!summary?.townHall) return null;
  const { items, boosts } = summary;
  const builders = items.reduce((count, item) => {
    if (item.group !== 'buildings') return count;
    if (item.id === 1000015) return count + item.count;
    if (item.id === 1000064) return count + 1;
    return count;
  }, 0);
  const jobs = villageJobs(items, boosts).filter(({ item }) => !item.extra);
  const builderJobs = jobs.filter(({ queue }) => queue === 'builder');
  const labJobs = jobs.filter(({ queue }) => queue === 'lab');
  const labAvailable = labJobs.length > 0 || items.some((item) =>
    item.group === 'buildings' && item.id === 1000007 && item.level > 0);
  const researchFinishesAt = labJobs.at(-1)?.finishesAt || 0;
  return { builders, builderJobs, labAvailable, researchFinishesAt };
}

export function villageWork(schedule, capturedAt, now) {
  if (!schedule) return {};
  const elapsed = exportElapsed(capturedAt, now);
  let occupied = 0;
  let nextBuilder;
  for (const { item, finishesAt } of schedule.builderJobs) {
    if (finishesAt <= elapsed) continue;
    occupied += item.count;
    nextBuilder ??= finishesAt - elapsed;
  }
  return {
    builderIdle: schedule.builders > 0 ? occupied < schedule.builders : undefined,
    researchIdle: schedule.labAvailable ? schedule.researchFinishesAt <= elapsed : undefined,
    nextBuilder,
  };
}
