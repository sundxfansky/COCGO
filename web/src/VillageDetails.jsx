import React, { useEffect, useId, useMemo, useState } from 'react';
import { Card, EmbeddedSelect, Icon, Modal } from './components.jsx';
import { apiRequest, nativeRequest } from './transport.js';
import VillageSnapshot, { formatDuration, itemName } from './VillageSnapshot.jsx';
import { exportElapsed, villageSchedule, villageWork } from './village-work.js';

const slotKey = ({ account, region, importId }) => importId ? `imports/${importId}` : `${region}/${account}`;
const regionLabels = { cn: '国服', global: '国际服' };
const regionOptions = [{ value: '', label: '未标记区服' },
  ...Object.entries(regionLabels).map(([value, label]) => ({ value, label }))];
const gameRegions = new Map([
  ['com.tencent.tmgp.supercell.clashofclans', 'cn'],
  ['com.supercell.clashofclans', 'global'],
]);

const recordKey = (slot) => slot.tag ? JSON.stringify([slot.region || '', slot.tag.toUpperCase()]) : slotKey(slot);
const captureTime = (slot) => slot.work?.timestamp ? slot.work.timestamp * 1000 : slot.updatedAt || 0;

function latestRecords(exports) {
  const regionsByTag = new Map();
  for (const { tag, region } of exports) {
    if (!tag || !region) continue;
    const key = tag.toUpperCase();
    const previous = regionsByTag.get(key);
    regionsByTag.set(key, previous === undefined || previous === region ? region : '');
  }
  const seen = new Set();
  return [...exports].sort((a, b) => captureTime(b) - captureTime(a) || (b.updatedAt || 0) - (a.updatedAt || 0))
    .flatMap((slot) => {
      // A tagged import without a region can share the known account's row when the tag is unambiguous.
      const region = slot.region || regionsByTag.get(slot.tag?.toUpperCase());
      const record = region === slot.region ? slot : { ...slot, region };
      const key = recordKey(record);
      if (seen.has(key)) return [];
      seen.add(key);
      return [record];
    });
}

function VillageImport({ local, endpoint, token, onClose, onImported }) {
  const [raw, setRaw] = useState('');
  const [userRegion, setUserRegion] = useState(null);
  const [fileRegion, setFileRegion] = useState('');
  const packageRegion = useMemo(() => {
    try { return gameRegions.get(JSON.parse(raw.trim())?.gamePackage); }
    catch { return undefined; }
  }, [raw]);
  const region = userRegion ?? packageRegion ?? fileRegion;
  const [busy, setBusy] = useState(false);
  const [reading, setReading] = useState(false);
  const [error, setError] = useState('');
  const regionId = useId();
  const maxBytes = 1_000_000;

  async function openFile(file) {
    if (!file) return;
    setError('');
    if (file.size > maxBytes) { setError('游戏 JSON 超过 1 MB'); return; }
    setReading(true);
    try {
      setRaw(await file.text());
      const source = /^game-(cn|global)-[1-9]\d*\.json$/i.exec(file.name)?.[1];
      setFileRegion(source?.toLowerCase() || '');
    } catch {
      setError('无法读取所选文件');
    } finally {
      setReading(false);
    }
  }

  async function pasteClipboard() {
    setReading(true);
    setError('');
    try {
      const value = local ? (await nativeRequest('readVillageClipboard')).text : await navigator.clipboard.readText();
      if (!value?.trim()) throw Error();
      if (new TextEncoder().encode(value).length > maxBytes) { setError('游戏 JSON 超过 1 MB'); return; }
      setRaw(value);
      setFileRegion('');
    } catch {
      setError('无法读取剪贴板，请在下方长按粘贴或使用粘贴快捷键。');
    } finally {
      setReading(false);
    }
  }

  async function submit(event) {
    event.preventDefault();
    const json = raw.trim();
    if (new TextEncoder().encode(json).length > maxBytes) { setError('游戏 JSON 超过 1 MB'); return; }
    setBusy(true);
    setError('');
    try {
      const record = local ? await nativeRequest('importVillage', { json, region })
        : await apiRequest(token)(`${endpoint}/imports?region=${encodeURIComponent(region)}`, { method: 'POST', body: json });
      onImported(record);
    } catch (failure) {
      setError(failure.message);
    } finally {
      setBusy(false);
    }
  }

  return <Modal title="导入村庄 JSON" onClose={() => { if (!busy) onClose(); }}>
    <form className="village-import-form" onSubmit={submit}>
      <p className="village-note">游戏内打开「设置 → 更多设置 → 以 JSON 格式导出数据」，复制后在这里粘贴。</p>
      <div className="village-import-options">
        <div className="village-import-region"><label htmlFor={regionId}>区服</label><EmbeddedSelect id={regionId} label="区服"
          value={region} options={regionOptions} disabled={busy || reading} onChange={setUserRegion}/></div>
        <button type="button" className="secondary" disabled={busy || reading} onClick={pasteClipboard}>
          {reading ? '读取中…' : '读取剪贴板'}
        </button>
        {!local && <label className="village-file">选择 JSON 文件<input type="file" accept=".json,application/json" disabled={busy || reading}
          onChange={(event) => openFile(event.target.files[0])}/></label>}
      </div>
      <label>游戏导出的 JSON<textarea value={raw} disabled={busy || reading} rows={5} spellCheck={false}
        placeholder="粘贴游戏内复制的 JSON" onChange={(event) => { setRaw(event.target.value); setFileRegion(''); }}/></label>
      <p className="village-note">游戏内开始新升级或使用道具后，请重新导出。</p>
      {error && <p role="alert">{error}</p>}
      <div className="actions"><button type="button" className="secondary" disabled={busy} onClick={onClose}>取消</button>
        <button type="submit" disabled={busy || reading || !raw.trim()}>{busy ? '正在导入…' : '导入'}</button></div>
    </form>
  </Modal>;
}

function VillageRecord({ local, endpoint, token, slot, expanded, toggle, label, canPublish, revision, now }) {
  const contentId = useId();
  const [snapshot, setSnapshot] = useState(null);
  const [message, setMessage] = useState(null);
  const [publishing, setPublishing] = useState(false);
  const { importId, region, account, updatedAt, tag } = slot;
  const key = slotKey(slot);
  // An old imported file may lack a capture timestamp. Its import time cannot anchor a live countdown.
  const capturedAt = slot.work?.timestamp ? slot.work.timestamp * 1000 : local && !importId ? updatedAt : 0;
  const schedule = useMemo(() => villageSchedule(slot.work), [slot.work]);
  const { builderIdle, researchIdle, nextBuilder } = villageWork(schedule, capturedAt, now);
  const firstJob = nextBuilder && schedule.builderJobs.find(({ finishesAt }) => finishesAt > exportElapsed(capturedAt, now));
  const allBusy = builderIdle === false && researchIdle === false;

  useEffect(() => {
    if (!expanded) return undefined;
    let active = true;
    const controller = new AbortController();
    const load = !local ? apiRequest(token)(`${endpoint}/${key}`, { signal: controller.signal })
      : importId ? nativeRequest('getVillageImport', { id: importId })
      : nativeRequest('getVillageExport', { region, account });
    setSnapshot(null);
    setMessage(null);
    load.then((result) => { if (active) setSnapshot(result); })
      .catch((error) => { if (active) setMessage({ text: error.message, error: true }); });
    return () => { active = false; controller.abort(); };
  }, [expanded, local, endpoint, token, key, revision, importId, region, account, updatedAt, slot.work?.timestamp]);

  async function publish() {
    setPublishing(true);
    setMessage(null);
    try {
      setSnapshot(await nativeRequest('publishVillageExport', { region, account }));
      setMessage({ text: '村庄详情已发布到远程配置页面。' });
    } catch (error) {
      setMessage({ text: error.message, error: true });
    } finally {
      setPublishing(false);
    }
  }

  return <li className="village-record">
    <button type="button" className="village-record-toggle" aria-expanded={expanded} aria-controls={contentId} onClick={toggle}
      disabled={publishing}>
      <span className="village-record-region">{regionLabels[region] || '未标记区服'}</span>
      {slot.work?.townHall > 0 && <strong className="village-record-hall">{slot.work.townHall}本</strong>}
      <span className="village-record-name" title={tag && !importId ? `${label} · ${tag}` : label}>{label}</span>
      {allBusy && <span className="village-work-state busy">忙</span>}
      {builderIdle && <span className="village-work-state idle">工人闲</span>}
      {researchIdle && <span className="village-work-state idle">研究闲</span>}
      {nextBuilder > 0 && <span className="village-work-next" title={firstJob ? itemName(firstJob.item.id) : undefined}>
        {capturedAt ? '' : '导出时'}{formatDuration(nextBuilder)}后完工
      </span>}
      <span className="village-record-meta">
        {updatedAt > 0 && <time title="最后更新" dateTime={new Date(updatedAt).toISOString()}>
          {new Date(updatedAt).toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })}
        </time>}
        <Icon name="arrow" size={14}/>
      </span>
    </button>
    <div className="village-record-body" id={contentId} hidden={!expanded}>
      {expanded && <>
        {snapshot && local && canPublish && !importId &&
          <button type="button" disabled={publishing} onClick={publish}>{publishing ? '正在发布…' : '发布到远程'}</button>}
        {!snapshot && !message && <p role="status">正在读取村庄详情…</p>}
        {message && <p role={message.error ? 'alert' : 'status'}>{message.text}</p>}
        {snapshot && <VillageSnapshot snapshot={snapshot} now={now} capturedAt={capturedAt} region={region}/>}
      </>}
    </div>
  </li>;
}

export default function VillageDetails({ config, exportLabel, canPublish, deviceId, token }) {
  const local = !deviceId;
  const endpoint = local ? null : `/devices/${encodeURIComponent(deviceId)}/villages`;
  const [records, setRecords] = useState([]);
  const [expanded, setExpanded] = useState('');
  const [revision, setRevision] = useState(0);
  const [loading, setLoading] = useState(true);
  const [importing, setImporting] = useState(false);
  const [error, setError] = useState('');
  const [now, setNow] = useState(Date.now);

  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, []);

  useEffect(() => {
    let active = true;
    let timer;
    let controller;
    async function refresh(initial = false) {
      if (initial) {
        setLoading(true);
        setError('');
      }
      controller = new AbortController();
      try {
        const { exports } = await (local ? nativeRequest('listVillageExports', {}, 90000)
          : apiRequest(token)(endpoint, { signal: controller.signal, cache: 'no-store' }));
        if (active) {
          setRecords((previous) => JSON.stringify(previous) === JSON.stringify(exports) ? previous : exports);
          setError('');
        }
      } catch (failure) {
        if (active && initial) setError(failure.status === 404 && !local ? '无法读取村庄列表，请确认远程服务已更新。' : failure.message);
      } finally {
        if (active) {
          setLoading(false);
          // Only the mounted village tab polls, and its requests never overlap.
          timer = setTimeout(refresh, 3000);
        }
      }
    }
    refresh(true);
    return () => { active = false; clearTimeout(timer); controller?.abort(); };
  }, [local, token, endpoint, revision]);

  const sorted = useMemo(() => latestRecords(records), [records]);
  return <Card title="村庄详情" icon="home" accent="amber" className="village-card">
    <div className="village-actions">
      <button type="button" onClick={() => setImporting(true)}>导入 JSON</button>
      <button type="button" className="secondary" disabled={loading}
        onClick={() => setRevision((value) => value + 1)}><Icon name="refresh" size={15}/>刷新</button>
    </div>
    {loading && <p role="status">正在读取村庄列表…</p>}
    {error && <p role="alert">{error}</p>}
    {!loading && !error && !sorted.length && <p>{local && exportLabel
      ? `还没有村庄数据。切换账号后会自动导出，也可以手动导入或在账号设置中启用「${exportLabel}」。`
      : '还没有村庄数据，可以手动导入。'}</p>}
    {sorted.length > 0 && <ul className="village-records" aria-label="村庄记录">
      {sorted.map((slot) => {
        const key = recordKey(slot);
        const name = config[`remark${slot.account}`]?.trim();
        const label = slot.importId ? slot.tag || '未标记村庄'
          : `账号 ${slot.account}${name ? ` · ${name}` : ''}`;
        return <VillageRecord key={key} slot={slot} label={label} local={local} endpoint={endpoint} token={token}
          revision={revision} canPublish={canPublish} expanded={expanded === key} now={now}
          toggle={() => setExpanded(expanded === key ? '' : key)}/>;
      })}
    </ul>}
    {importing && <VillageImport local={local} endpoint={endpoint} token={token} onClose={() => setImporting(false)}
      onImported={(record) => {
        const key = slotKey(record);
        setRecords((previous) => [...previous.filter((item) => slotKey(item) !== key), record]);
        setExpanded('');
        setImporting(false);
        setRevision((value) => value + 1);
      }}/>}
  </Card>;
}
