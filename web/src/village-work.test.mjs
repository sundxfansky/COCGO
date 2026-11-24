import assert from 'node:assert/strict';
import { test } from 'node:test';
import { villageJobs, villageSchedule, villageWork } from './village-work.js';

const capturedAt = 1_790_000_000_000;
const builders = { group: 'buildings', id: 1000015, count: 5 };
const bob = { group: 'buildings', id: 1000064, count: 1 };
const lab = { group: 'buildings', id: 1000007, level: 12, count: 1 };
const job = { group: 'heroes', id: 28000001, seconds: 220, count: 6 };
const research = { group: 'siege_machines', id: 4000080, seconds: 240, count: 1 };
const at = (schedule, seconds = 0) => villageWork(schedule, capturedAt, capturedAt + seconds * 1000);

test('builder boosts expire independently and use speeds of 10x and 4x without stacking', () => {
  const schedule = villageSchedule({ townHall: 19, items: [builders, bob, lab, job, research],
    boosts: { builder_boost: 10, builder_consumable: 30, lab_boost: 3 } });
  // 100 work during the potion, 80 during the remaining snack, and 40 at normal speed.
  assert.deepEqual(at(schedule), { builderIdle: false, researchIdle: false, nextBuilder: 70 });
  assert.deepEqual(at(schedule, 69), { builderIdle: false, researchIdle: false, nextBuilder: 1 });
  assert.deepEqual(at(schedule, 70), { builderIdle: true, researchIdle: false, nextBuilder: undefined });
  assert.equal(at(schedule, 171).researchIdle, true);
});

test('nearest completion ignores goblin jobs and counts only actual Home Village construction and research', () => {
  const schedule = villageSchedule({ townHall: 19, items: [builders, lab,
    { ...job, count: 4 }, { ...job, seconds: 1, count: 1, extra: true },
    { ...job, group: 'buildings2', seconds: 2 }, { ...research, extra: true },
    { ...research, group: 'pets' },
  ] });
  assert.deepEqual(at(schedule), { builderIdle: true, researchIdle: true, nextBuilder: 220 });
  assert.deepEqual(at(villageSchedule({ townHall: 19, items: [job] })),
    { builderIdle: undefined, researchIdle: undefined, nextBuilder: 220 });
});

test('a helper only accelerates its assigned upgrade and missing timestamps do not age imported work', () => {
  const schedule = villageSchedule({ townHall: 19, items: [builders, lab,
    { group: 'helpers', id: 93000000, level: 4 },
    { ...job, count: 4, helperSeconds: 8 }, { ...job, seconds: 205, count: 1 },
  ] });
  assert.equal(at(schedule).nextBuilder, 188);
  assert.equal(villageWork(schedule, 0, Date.now()).nextBuilder, 188);
});

test('recorded pet and clock tower boosts still affect their own queues', () => {
  const items = [
    { ...job, group: 'pets', seconds: 300 },
    { ...job, group: 'buildings2', seconds: 300 },
  ];
  // The pet potion and soup add up to 27x for the first ten seconds.
  const boosts = { pet_boost: 10, lab_consumable: 20, clocktower_boost: 5 };
  assert.deepEqual(villageJobs(items, boosts).map(({ finishesAt }) => finishesAt), [18, 255]);
});
