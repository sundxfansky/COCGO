import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Icon, Modal, Toggle } from './components.jsx';
import { apiRequest } from './transport.js';
import './releases.css';

const identity = ({ owner, device }) => `${owner}:${device}`;
const scopeText = p => `${p.scope === 'all' ? '全部账号的设备' : `指定 ${p.targets.length} 台设备`} · ${p.percent}% · ${p.force ? '强制更新' : '跟随设备设置'}`;
const timestamp = seen => seen ? new Date(seen * 1000).toLocaleString() : '从未上报';

function Versions({ devices }) {
  const online = devices.filter(d => d.online);
  const versions = new Map();
  for (const d of online) {
    const key = `APK ${d.apk} / ${d.jar ? 'JAR ' + d.jar : '内置核心'}`;
    versions.set(key, (versions.get(key) || 0) + 1);
  }
  return <>
    <p>最近 90 秒内有心跳的设备视为在线。每 15 秒刷新一次。</p>
    <div className="version-chips">{[...versions].map(([key, count]) => <span key={key}>{key} · {count} 台</span>)}</div>
    <div className="release-table"><table><thead><tr><th>设备 / 账号编号</th><th>APK</th><th>JAR</th><th>更新状态</th><th>最近上报</th></tr></thead>
      <tbody>{devices.map(d => <tr key={identity(d)}><td><strong>{d.name}</strong><small>{identity(d)}</small></td><td>{d.apk || '—'}</td><td>{d.jar || (d.seen ? '内置' : '—')}</td>
        <td><span className={d.online ? 'online' : ''}>{d.online ? '在线' : '离线'}</span><small>{d.status}</small></td><td>{timestamp(d.seen)}</td></tr>)}</tbody></table></div>
    {!devices.length && <p>还没有接入的设备。</p>}
  </>;
}

function PolicyForm({ item, devices, busy, onSave, onCancel }) {
  const [file, setFile] = useState(null);
  const [p, setPolicy] = useState(item.policy || { scope: 'devices', percent: 100, force: false, paused: false, targets: [] });
  const [query, setQuery] = useState('');
  const [review, setReview] = useState(false);
  const change = patch => { setPolicy(prev => ({ ...prev, ...patch })); setReview(false); };
  const selected = new Set((p.targets || []).map(identity));
  const empty = p.scope === 'devices' && !selected.size;
  function submit(e) {
    e.preventDefault();
    if (empty || busy) return;
    if (!review) { setReview(true); return; }
    onSave(item, file, p);
  }
  return <form className="release-form" onSubmit={submit}>
    <fieldset disabled={busy}>
      {item.kind ? <h3>编辑发布范围 · {item.fileName}</h3> : <label>签名更新包（JAR 或 APK）
        <input required type="file" accept=".zip" onChange={e => { setFile(e.target.files[0]); setReview(false); }}/>
        <span className="muted">请选择 build_updates.py 生成的 ZIP。不要上传私钥或 Android 密钥库。</span></label>}
      <div className="release-columns">
        <label>发布范围<select value={p.scope} onChange={e => change({ scope: e.target.value, targets: [] })}>
          <option value="devices">指定设备</option><option value="all">全部账号的设备（包括未来接入的设备）</option>
        </select></label>
        <label>灰度比例 (%)<input type="number" required min="1" max="100" step="1" value={p.percent} onChange={e => change({ percent: e.target.value === '' ? '' : Number(e.target.value) })}/></label>
      </div>
      {p.scope === 'devices' && <div><input type="search" placeholder={`按名称或标识查找 · 已选 ${selected.size} 台`} aria-label="搜索设备" value={query} onChange={e => setQuery(e.target.value)}/>
        <div className="release-targets">{devices.filter(d => `${d.name} ${identity(d)}`.toLowerCase().includes(query.trim().toLowerCase())).map(({ owner, device, name }) => {
          const target = { owner, device };
          const key = identity(target);
          return <label key={key}><input type="checkbox" checked={selected.has(key)} onChange={e => change({ targets: e.target.checked ? [...p.targets, target] : p.targets.filter(t => identity(t) !== key) })}/>
            <strong>{name}</strong><small>{key}</small></label>;
        })}{!devices.length && <p>暂无设备，请先接入设备。</p>}</div></div>}
      <p>比例按设备标识稳定分配，小样本可能没有命中。若要精确指定设备，请选择设备并设为 100%。</p>
      <div className="release-row"><div><h3>强制更新</h3><p>低于最低版本时暂停自动化，即使关闭了自动更新。安装 APK 仍需系统确认。</p></div>
        <Toggle label="强制更新" checked={p.force} onChange={force => change({ force })}/></div>
      <div className="release-row"><div><h3>暂停分发</h3><p>停止下发本版本，不回退已安装版本。其他生效的版本仍可下发。</p></div>
        <Toggle label="暂停分发" checked={p.paused} onChange={paused => change({ paused })}/></div>
      {review && <div role="status" className="notice">{p.paused ? '暂停' : '发布'} {item.fileName || file?.name} · {scopeText(p)}</div>}
      <div className="actions"><button type="button" className="secondary" onClick={onCancel}>取消</button>
        <button disabled={empty || (!item.kind && !file)}>{busy ? '正在保存…' : review ? '确认提交' : '核对发布信息'}</button></div>
    </fieldset>
  </form>;
}

export default function Releases({ token, onClose }) {
  const [data, setData] = useState(null);
  const [message, setMessage] = useState('');
  const [editing, setEditing] = useState(null);
  const [busy, setBusy] = useState(false);
  const [tab, setTab] = useState('history');
  const sequence = useRef(0);
  const reload = useCallback(async () => {
    const id = ++sequence.current;
    try {
      const response = await apiRequest(token)('/releases');
      if (id === sequence.current) setData(response);
    } catch (error) { if (id === sequence.current) setMessage(error.message); }
  }, [token]);
  useEffect(() => { reload(); const timer = setInterval(reload, 15000); return () => clearInterval(timer); }, [reload]);
  async function save(item, file, policy) {
    setBusy(true); setMessage('');
    try {
      const request = apiRequest(token);
      if (item.kind) {
        await request(`/releases/${item.kind}/${item.version}`, { method: 'PUT', body: JSON.stringify(policy) });
      } else {
        const body = new FormData();
        body.append('bundle', file); body.append('policy', JSON.stringify(policy));
        await request('/releases', { method: 'POST', body });
      }
      setEditing(null); setTab('history'); setMessage('已保存，在线设备将收到更新通知。'); await reload();
    } catch (error) { setMessage(error.message); } finally { setBusy(false); }
  }
  return <Modal title="版本管理" onClose={() => !busy && onClose()}>
    <div className="release-hub">
      {data && !editing && <div className="release-row"><div className="actions">
        <button className={tab === 'history' ? '' : 'secondary'} onClick={() => setTab('history')}>发布记录</button>
        <button className={tab === 'devices' ? '' : 'secondary'} onClick={() => setTab('devices')}>在线设备 {data.devices.filter(d => d.online).length}/{data.devices.length}</button>
      </div><button disabled={!data.keyConfigured} onClick={() => { setMessage(''); setEditing({}); }}>＋ 上传更新包</button></div>}
      {data && !data.keyConfigured && <p role="alert">服务器未配置有效的 PLUGIN_PUBLIC_KEY，暂时无法上传。</p>}
      {!data && !message && <p>正在读取版本…</p>}
      {message && <div role="status" className="notice">{message}<button className="text-button" disabled={busy} onClick={reload}><Icon name="refresh" size={15}/>刷新</button></div>}
      {editing ? <PolicyForm item={editing} devices={data.devices} busy={busy} onSave={save} onCancel={() => { setEditing(null); setMessage(''); }}/>
        : data && (tab === 'devices' ? <Versions devices={data.devices}/> : <>
          {!data.releases.length && <p>尚未发布。请先在本地生成签名 ZIP，然后上传更新包。</p>}
          {data.releases.map(item => <div className="release-row release-entry" key={`${item.kind}-${item.version}`}><div>
            <h3>{item.kind.toUpperCase()} · {item.version}　<span className={item.policy.paused ? '' : 'online'}>{item.policy.paused ? '已暂停' : '分发中'}</span></h3>
            <p>{scopeText(item.policy)}</p><small>{timestamp(item.createdAt)} · {(item.size / 1048576).toFixed(1)} MiB · SHA256 {item.sha256.slice(0, 12)}…</small>
          </div><button className="secondary" onClick={() => { setEditing(item); setMessage(''); }}>调整策略</button></div>)}
        </>)}
    </div>
  </Modal>;
}
