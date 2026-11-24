import React, { useMemo, useState } from 'react';
import catalog from './coc-catalog.json';
import upgrades from './coc-upgrades.json';
import { EmbeddedSelect, Icon } from './components.jsx';
import { exportElapsed, queueLabels, villageJobs } from './village-work.js';
import { itemWorld, upgradeEstimate, villageEntries, villageProgress } from './village-upgrades.js';

const groups = {
  buildings: '建筑', units: '兵种', heroes: '英雄', spells: '法术', traps: '陷阱',
  siege_machines: '攻城机器', pets: '战宠', equipment: '英雄装备', helpers: '助手', guardians: '守护者',
  buildings2: '建筑', units2: '兵种', heroes2: '英雄', traps2: '陷阱',
};

const boostItems = {
  builder_boost: ['建筑工人药水', '10×'],
  lab_boost: ['研究药水', '24×'],
  pet_boost: ['战宠药水', '24×'],
  builder_consumable: ['建筑师零食', '4×'],
  lab_consumable: ['研究汤', '4×'],
  clocktower_boost: ['时光钟楼加速', '10×'],
};

const resources = {
  Gold: '金币', Elixir: '圣水', 'Dark Elixir': '暗黑重油', 'Builder Gold': '大师金币',
  'Builder Elixir': '大师圣水', Gems: '宝石', shiny_ore: '闪亮矿石', glowy_ore: '璀璨矿石', starry_ore: '星光矿石',
};

const modes = [['overview', '全景'], ['details', '详情'], ['plan', '规划']];
const number = new Intl.NumberFormat('zh-CN');
const discounts = [0, 10, 15, 20].map((value) => ({ value: String(value), label: value ? `黄金令牌 ${value}%` : '无黄金令牌折扣' }));
const statusOptions = [
  { value: '', label: '全部进度' }, { value: 'active', label: '进行中' },
  { value: 'pending', label: '待升级' }, { value: 'max', label: '当前本满级' },
];

export function formatDuration(seconds) {
  const units = [[86400, '天'], [3600, '小时'], [60, '分钟'], [1, '秒']];
  return units.map(([size, unit], index) => {
    const count = Math.floor(seconds / size) % (index ? units[index - 1][0] / size : Infinity);
    return count ? `${count}${unit}` : '';
  }).filter(Boolean).slice(0, 2).join(' ') || '0秒';
}

export function itemName(id) {
  return catalog.items[id]?.zh || catalog.items[id]?.name || `未知项目 #${id}`;
}

function Artwork({ item }) {
  const entry = catalog.items[item.id];
  const level = item.level ?? 1;
  let tile = entry?.levels?.[level] ?? entry?.icon;
  if (tile === undefined && entry?.levels) {
    const levels = Object.keys(entry.levels).map(Number);
    const closest = levels.reduce((best, next) => Math.abs(next - level) < Math.abs(best - level) ? next : best, Infinity);
    tile = entry.levels[closest];
  }
  if (tile === undefined) return <span className="village-art village-art-missing"><Icon name="home" size={19}/></span>;
  const grid = catalog.grid;
  const cell = tile % (grid * grid);
  const path = `${import.meta.env.BASE_URL}coc-village/${catalog.edition}/${Math.floor(tile / (grid * grid))}.webp`;
  return <span className="village-art" aria-hidden="true" style={{
    backgroundImage: `url("${path}")`, backgroundSize: `${grid * 100}%`,
    backgroundPosition: `${(cell % grid) * 100 / (grid - 1)}% ${Math.floor(cell / grid) * 100 / (grid - 1)}%`,
  }}/>;
}

function Switch({ label, value, options, onChange }) {
  return <div className="village-switch" role="group" aria-label={label}>
    {options.map(([key, name]) => <button type="button" key={key} aria-pressed={value === key}
      onClick={() => onChange(key)}>{name}</button>)}
  </div>;
}

function ItemTile({ item, upgrading, children }) {
  const info = [
    item.level !== undefined && (upgrading ? `${item.level} → ${item.level + 1} 级` : `${item.level} 级`),
    item.count > 1 && `×${item.count}`, upgrading && item.extra && '额外队列',
    item.weapon && `武器 ${item.weapon} 级`, item.gearUp && '已改装',
    item.parent && itemName(item.parent),
  ].filter(Boolean).join(' · ');
  return <li className="village-item">
    <Artwork item={item}/>
    <div><strong>{itemName(item.id)}</strong>{info && <small>{info}</small>}{children}</div>
  </li>;
}

function groupBy(entries, group) {
  const groups = new Map();
  for (const entry of entries) {
    const key = group(entry);
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(entry);
  }
  return groups;
}

const ItemGrid = React.memo(function ItemGrid({ entries }) {
  const grouped = groupBy(entries, ({ item }) => item.group);
  return [...grouped].map(([group, values]) => <section className="village-group" key={group}>
    <h3>{groups[group]}</h3>
    <ul className="village-items">{values.map(({ item, index }) => <ItemTile key={index} item={item}/>)}</ul>
  </section>);
});

function Progress({ entries }) {
  const progress = villageProgress(entries);
  const values = Object.entries(progress);
  const total = values.reduce((sum, [, value]) => ({ current: sum.current + value.current, max: sum.max + value.max }), { current: 0, max: 0 });
  if (!total.max) return null;
  return <div className="village-progress">
    {[['all', total], ...values].map(([queue, value]) => {
      const percent = Math.floor(value.current * 100 / value.max);
      const label = queue === 'all' ? '当前本进度' : queueLabels[queue];
      return <div key={queue}><span>{label}</span><progress value={percent} max="100" aria-label={label}/><strong>{percent}%</strong></div>;
    })}
  </div>;
}

function Finish({ seconds, now, live }) {
  if (!seconds) return <span>预计已完成</span>;
  return <span className="village-finish">
    {live ? '' : '导出时 '}{formatDuration(seconds)}
    {live && <> · {new Date(now + seconds * 1000).toLocaleString('zh-CN', {
      month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
    })}</>}
  </span>;
}

function Overview({ entries, jobs, boosts = {}, now, elapsed, live, world }) {
  const active = groupBy(jobs.filter(({ finishesAt }) => finishesAt > elapsed), ({ queue }) => queue);
  // The export stores seconds remaining at capture time.
  const displayedBoosts = Object.entries(boostItems).filter(([key]) =>
    (world === 'night') === (key === 'clocktower_boost') && boosts[key] > elapsed);
  return <>
    <section className="village-active-boosts" aria-label={live ? '生效中的加速' : '导出时的加速'}>
      <h3>{live ? '生效中的加速' : '导出时的加速'}</h3>
      {displayedBoosts.length > 0
        ? <ul>{displayedBoosts.map(([key, [name, speed]]) => {
          const remaining = boosts[key] - elapsed;
          const icon = `${import.meta.env.BASE_URL}coc-village/boosts/${key}.webp`;
          return <li key={key} title={name}>
            <img src={icon} alt={name} width="26" height="26"/>
            <strong>{speed}</strong>
            <time dateTime={`PT${remaining}S`}>{formatDuration(remaining)}</time>
          </li>;
        })}</ul>
        : <span>{live ? '该快照暂无生效中的加速' : '未记录加速'}</span>}
    </section>
    <h3 className="village-section-heading">升级中</h3>
    {active.size === 0 && <p className="village-note">导出记录中没有仍在进行的升级。</p>}
    <div className="village-active">{[...active].map(([queue, rows]) => <section className="village-group" key={queue || 'other'}>
      <h3>{queueLabels[queue] || '其他项目'}</h3>
      <ul className="village-items">{rows.map(({ item, index, finishesAt }) =>
        <ItemTile key={index} item={item} upgrading>
          <small><Finish seconds={finishesAt - elapsed} now={now} live={live}/></small>
        </ItemTile>)}</ul>
    </section>)}</div>
    <h3 className="village-section-heading">村庄进度</h3>
    <Progress entries={entries}/>
    <p className="village-note">进度按已导入且有图鉴等级的项目计算。</p>
    <ItemGrid entries={entries}/>
  </>;
}

function Estimate({ result }) {
  if (!result) return null;
  const text = Object.entries(result.costs).filter(([, amount]) => amount > 0)
    .map(([name, amount]) => `${resources[name] || name} ${number.format(amount)}`);
  if (result.seconds > 0) text.unshift(formatDuration(result.seconds));
  return <span>{text.length ? text.join(' · ') : '即时完成'}</span>;
}

function CatalogDetails({ entries, jobs, now, live, discount }) {
  const [category, setCategory] = useState('');
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState('');
  const [sort, setSort] = useState(false);
  const groupOptions = [{ value: '', label: '全部分类' }, ...[...new Set(entries.map(({ item }) => item.group))]
    .map((value) => ({ value, label: groups[value] }))];
  const visible = entries.filter(({ item, index, max }) => {
    if (category && category !== item.group) return false;
    if (status === 'active' && !jobs.get(index)) return false;
    if (status === 'max' && item.level !== max) return false;
    if (status === 'max' && max === undefined) return false;
    if (status === 'pending' && !(item.level < max)) return false;
    const needle = search.trim().toLowerCase();
    return !needle || `${item.id} ${itemName(item.id)} ${catalog.items[item.id]?.name || ''}`.toLowerCase().includes(needle);
  }).map((entry) => ({ ...entry, next: upgradeEstimate(entry, entry.item.level + 1, discount),
    total: upgradeEstimate(entry, entry.max, discount) }));
  if (sort) visible.sort((a, b) => (a.total?.seconds ?? Infinity) - (b.total?.seconds ?? Infinity));

  return <>
    <div className="village-controls">
      <EmbeddedSelect label="村庄分类" value={category} options={groupOptions} onChange={setCategory}/>
      <EmbeddedSelect label="升级进度筛选" value={status} options={statusOptions} onChange={setStatus}/>
      <input type="search" aria-label="搜索村庄项目" value={search} placeholder="名称或游戏 ID" onChange={(event) => setSearch(event.target.value)}/>
      <button type="button" className="secondary" aria-pressed={sort} onClick={() => setSort(!sort)}>{sort ? '按耗时 ↑' : '按分类'}</button>
    </div>
    <ul className="village-items">{visible.map(({ item, index, max, next, total }) =>
      <ItemTile key={index} item={item}>
        {item.seconds > 0 && <small><Finish seconds={jobs.get(index)} now={now} live={live}/></small>}
        {next && <small>{item.level} → {item.level + 1} 级 · <Estimate result={next}/></small>}
        {total && max > item.level + 1 && <small>至 {max} 级 · <Estimate result={total}/></small>}
        {max !== undefined && item.level === max && <small>当前本满级</small>}
      </ItemTile>)}</ul>
    {visible.length === 0 && <p className="village-note">没有匹配的项目。</p>}
  </>;
}

function Planner({ entries, selected, setSelected, discount }) {
  const candidates = entries.filter(({ item, max, queue }) => item.level < max && !item.seconds && queue);
  const queueOptions = [...new Set(candidates.map(({ queue }) => queue))].map((value) => ({ value, label: queueLabels[value] }));
  const [requestedQueue, setQueue] = useState('');
  const queue = queueOptions.some(({ value }) => value === requestedQueue) ? requestedQueue : queueOptions[0]?.value;
  const totals = { seconds: 0, costs: {} };
  const choices = candidates.filter((entry) => entry.queue === queue);
  const count = candidates.filter(({ index }) => selected[index]).length;
  const ordered = [...choices].sort((a, b) => Number(Boolean(selected[b.index])) - Number(Boolean(selected[a.index])));

  for (const entry of candidates) {
    const result = selected[entry.index] && upgradeEstimate(entry, selected[entry.index], discount);
    if (!result) continue;
    totals.seconds += result.seconds;
    for (const [name, value] of Object.entries(result.costs)) totals.costs[name] = (totals.costs[name] || 0) + value;
  }

  return <>
    {queue && <div className="village-controls">
      <EmbeddedSelect label="规划队列" value={queue} options={queueOptions} onChange={setQueue}/>
      <button type="button" className="secondary" disabled={!count} onClick={() => setSelected({})}>清空规划</button>
    </div>}
    {count > 0 && <p className="village-plan-total">已选 {count} 项 · <Estimate result={totals}/></p>}
    <p className="village-note">每项目标按 1 个实例计算，耗时按串行合计。</p>
    <ul className="village-items">{ordered.map((entry) => {
      const { item, index, max } = entry;
      const target = selected[index];
      return <ItemTile key={index} item={item}>
        <small>{target ? `至 ${target} 级` : '下一级'} · <Estimate result={upgradeEstimate(entry, target || item.level + 1, discount)}/></small>
        <div className="village-plan-actions">
          {target ? <>
            <EmbeddedSelect label={`${itemName(item.id)}目标等级`} value={String(target)}
              options={Array.from({ length: max - item.level }, (_, offset) => {
                const level = item.level + offset + 1;
                return { value: String(level), label: `目标 ${level} 级` };
              })} onChange={(value) => setSelected({ ...selected, [index]: Number(value) })}/>
            <button type="button" className="secondary" onClick={() => setSelected({ ...selected, [index]: 0 })}>移除</button>
          </> : <button type="button" className="secondary" onClick={() => setSelected({ ...selected, [index]: item.level + 1 })}>加入规划</button>}
        </div>
      </ItemTile>;
    })}</ul>
    {!candidates.length && <p className="village-note">当前记录没有可规划的已知项目。</p>}
  </>;
}

export default function VillageSnapshot({ snapshot, now, capturedAt, region }) {
  const [mode, setMode] = useState('overview');
  const [world, setWorld] = useState(snapshot.townHall ? 'home' : 'night');
  const [targets, setTargets] = useState({});
  const [pass, setPass] = useState('0');
  const time = snapshot.timestamp ? snapshot.timestamp * 1000 : capturedAt;
  const elapsed = exportElapsed(time, now);
  const live = time > 0;
  const entries = useMemo(() => villageEntries(snapshot, world, upgrades).filter(({ item }) => Object.hasOwn(groups, item.group)),
    [snapshot, world]);
  const allJobs = useMemo(() => villageJobs(snapshot.items, snapshot.boosts), [snapshot]);
  const active = useMemo(() => new Map(allJobs.map(({ index, finishesAt }) => [index, Math.max(0, finishesAt - elapsed)])),
    [allJobs, elapsed]);
  const worldJobs = allJobs.filter(({ item }) => itemWorld(item) === world && Object.hasOwn(groups, item.group));
  const worldOptions = [['home', '家乡'], ['night', '夜世界']].filter(([key]) =>
    key === 'home' ? snapshot.townHall : snapshot.builderHall);
  const discount = world === 'home' ? Number(pass) : 0;

  return <div className="village-snapshot">
    <dl className="village-summary">
      {snapshot.tag && <div><dt>玩家标签</dt><dd>{snapshot.tag}</dd></div>}
      {snapshot.townHall > 0 && <div><dt>大本营</dt><dd>{snapshot.townHall} 级</dd></div>}
      {snapshot.builderHall > 0 && <div><dt>建筑大师大本营</dt><dd>{snapshot.builderHall} 级</dd></div>}
      {snapshot.timestamp > 0 && <div><dt>导出时间</dt><dd>{new Date(snapshot.timestamp * 1000).toLocaleString('zh-CN', { hour12: false })}</dd></div>}
    </dl>
    <div className="village-view-controls">
      <Switch label="村庄视图" value={mode} options={modes} onChange={setMode}/>
      {worldOptions.length > 1 && <Switch label="村庄世界" value={world} options={worldOptions} onChange={setWorld}/>}
    </div>
    {mode === 'overview' && <Overview entries={entries} jobs={worldJobs} boosts={snapshot.boosts}
      now={now} elapsed={elapsed} live={live} world={world}/>}
    {mode !== 'overview' && <div className="village-catalog-note">
      <span>{region === 'global' ? '耗时和资源按国际服图鉴估算。' : '耗时和资源参考国际服图鉴。'}</span>
      {world === 'home' && <EmbeddedSelect label="黄金令牌折扣" value={pass} options={discounts} onChange={setPass}/>}
    </div>}
    {mode === 'details' && <CatalogDetails key={world} entries={entries} jobs={active} now={now} live={live} discount={discount}/>}
    {mode === 'plan' && <Planner key={world} entries={entries} selected={targets[world] || {}}
      setSelected={(selection) => setTargets({ ...targets, [world]: selection })} discount={discount}/>}
  </div>;
}
