import React, { useCallback, useEffect, useImperativeHandle, useLayoutEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import schema from './schema.json';
import SettingsEditor, { acceptRuntimeSchema } from './SettingsEditor.jsx';
import DeviceTools, { ServerDeviceTools } from './DeviceTools.jsx';
import VillageDetails from './VillageDetails.jsx';
import RemoteRuntimeControls from './RuntimeControls.jsx';
import Releases from './Releases.jsx';
import { Help, Icon, Modal, Toggle } from './components.jsx';
import { canApplySnapshot, fetchChangedConfig, normalizeConfig, validateConfig } from './model.js';
import { apiRequest, isLocal, nativeRequest } from './transport.js';
import './style.css';
import './compact.css';

const LOCAL = isLocal();
const LOCAL_SAVE_NOTICE = '设置已保存到此设备';
const SURFACE = location.origin === 'https://appassets.androidplatform.net'
  ? new URLSearchParams(location.search).get('surface')
  : '';
const readToken = () => { try { return localStorage.getItem('token') || ''; } catch { return ''; } };

function Brand() {
  return <div className="brand"><span className="brand-mark"><Icon name="sun" size={17}/></span><strong>太阳控制台</strong></div>;
}

function Auth({ onLogin }) {
  const [status, setStatus] = useState(null);
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [setupToken, setSetupToken] = useState('');
  const request = apiRequest('');
  async function load() { try { setStatus(await request('/setup')); setMessage(''); } catch (error) { setMessage(error.message); } }
  useEffect(() => { load(); }, []);
  const setup = status && !status.initialized;
  return <main className="auth-layout compact-settings">
    <section className="card auth-panel">
      <Brand/>
      <h1>{setup ? '创建管理账号' : '登录'}</h1>
    {!status ? <div className="loading-state" role="status"><span className="spinner"/>{message || '正在连接服务…'}{message && <button type="button" onClick={load}>重试</button>}</div> : <form onSubmit={async (event) => { event.preventDefault(); setBusy(true); setMessage(''); try { const body = await request(setup ? '/setup' : '/auth/login', { method: 'POST', body: JSON.stringify({ email, password, ...(setup ? { setupToken } : {}) }) }); onLogin(body.token); } catch (error) { setMessage(error.message); } finally { setBusy(false); } }}>
      {setup && <label><span className="inline-label">一次性安装码<Help>在服务端启动日志中查看一次性安装码。升级已有部署时，可填写原账号邮箱和密码，保留原有配置。</Help></span><input type="password" value={setupToken} onChange={(event) => setSetupToken(event.target.value)} required autoComplete="off"/></label>}
      <label>邮箱<input type="email" placeholder="name@example.com" value={email} onChange={(event) => setEmail(event.target.value)} required autoComplete="username"/></label>
      <label>密码<input type="password" placeholder="输入管理账号密码" minLength={8} maxLength={72} value={password} onChange={(event) => setPassword(event.target.value)} required autoComplete={setup ? 'new-password' : 'current-password'}/></label>
      <button className="auth-submit" disabled={busy}>{busy ? '正在连接…' : setup ? '创建并进入工作台' : '进入工作台'}<Icon name="arrow" size={18}/></button>
    </form>}{message && status && <p className="notice error" role="alert">{message}</p>}</section></main>;
}

function ConnectionCard({ connection, busy, dirty, onSave }) {
  const [endpoint, setEndpoint] = useState(connection?.endpoint || '');
  const [deviceName, setDeviceName] = useState(connection?.deviceName || '');
  const [token, setToken] = useState('');
  const [enabled, setEnabled] = useState(Boolean(connection?.enabled));
  const [confirming, setConfirming] = useState(false);
  const [editing, setEditing] = useState(false);
  useEffect(() => { if (!editing) { setEndpoint(connection?.endpoint || ''); setDeviceName(connection?.deviceName || ''); setEnabled(Boolean(connection?.enabled)); } }, [connection?.endpoint, connection?.deviceName, connection?.enabled, editing]);
  async function submit() { if (await onSave({ endpoint, token, enabled, deviceName })) { setToken(''); setEditing(false); setConfirming(false); } }
  return <details className="card connection-card accent-blue"><summary><span className="card-icon"><Icon name="cloud"/></span><h3>远端同步</h3><span className={`status-pill ${connection?.enabled ? 'teal' : ''}`}>{connection?.enabled ? '已启用' : '未启用'}</span><Icon name="arrow" size={16}/></summary><div className="module-body"><form onSubmit={(event) => { event.preventDefault(); if (dirty) setConfirming(true); else submit(); }}>
    <div className="field-grid"><label>服务端地址<input type="url" placeholder="https://config.example.com" value={endpoint} disabled={busy} onChange={(event) => { setEditing(true); setEndpoint(event.target.value); }} required={enabled}/></label><label>设备名称<input maxLength={80} value={deviceName} disabled={busy} onChange={(event) => { setEditing(true); setDeviceName(event.target.value); }} placeholder="例如：客厅手机"/></label><label><span className="inline-label">访问 Token<Help>在服务端工作台的“接入设备”中复制访问 Token。同一服务端留空可保留现有 Token；换服务端时请重新填写。</Help></span><input type="password" value={token} disabled={busy} placeholder={connection?.tokenSet ? '已设置，留空保持不变' : '粘贴服务端访问 Token'} autoComplete="off" onChange={(event) => { setEditing(true); setToken(event.target.value); }}/></label></div>
    <div className="connection-actions"><span className="inline-label">启用远端配置<Help>启用后本地设置只读，客户端定时检查服务端版本并应用新配置。请在服务端对应设备下编辑和保存。</Help></span><Toggle label="启用远端配置" checked={enabled} disabled={busy} onChange={(value) => { setEditing(true); setEnabled(value); }}/><button disabled={busy}>保存连接</button></div>
    {connection?.deviceId && <div className="device-code"><span>设备标识</span><code>{connection.deviceId}</code></div>}
  </form></div>{confirming && <Modal title="切换配置来源" onClose={() => setConfirming(false)}><p>当前有未保存的本地草稿。保存连接将重新加载配置，并丢弃这份草稿。</p><div className="actions"><button type="button" className="secondary" onClick={() => setConfirming(false)}>取消</button><button type="button" disabled={busy} onClick={submit}>保存连接并重新加载</button></div></Modal>}</details>;
}

function DeviceWorkspace({ device, token, active, localActions }) {
  const [page, setPage] = useState(0);
  const [catalog, setCatalog] = useState(schema);
  const [config, setConfig] = useState(null);
  const [version, setVersion] = useState(null);
  const [metadata, setMetadata] = useState({});
  const [dirty, setDirty] = useState(false);
  const [conflict, setConflict] = useState(null);
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const [reloadConfirm, setReloadConfirm] = useState(false);
  const revision = useRef(0);
  const fetchedVersion = useRef(null);
  const current = useRef({ config, version, dirty, metadata, busy, catalog });
  current.current = { config, version, dirty, metadata, busy, catalog };
  const baseRequest = apiRequest(token);
  const request = (path, options) => baseRequest(path.replace(/^\/config/, `/devices/${encodeURIComponent(device.id)}/config`), options);
  function apply(body) {
    const nextCatalog = body.schema ? acceptRuntimeSchema(body.schema) : current.current.catalog;
    setCatalog(nextCatalog);
    setConfig(normalizeConfig(body.config, nextCatalog));
    setVersion(body.version); setMetadata(body); setDirty(false); setConflict(null); revision.current++;
    fetchedVersion.current = body.version;
  }
  async function load(force = false) {
    if (LOCAL) {
      const summary = force || current.current.config === null ? null : await nativeRequest('getVersion');
      if (summary) {
        if (String(summary.version) === String(fetchedVersion.current ?? current.current.version) && summary.readOnly === current.current.metadata.readOnly) return { ...summary, unchanged: true };
      }
      return nativeRequest('getState');
    }
    return fetchChangedConfig(request, fetchedVersion.current ?? current.current.version, force || current.current.config === null);
  }
  useEffect(() => {
    if (!active) return undefined;
    let cancelled = false;
    let timer;
    async function poll() {
      const started = revision.current;
      try {
        if (current.current.busy) return;
        const body = await load();
        if (cancelled || started !== revision.current) return;
        if (!body) return;
        if (body.unchanged) { setMetadata((prior) => ({ ...prior, ...body })); return; }
        fetchedVersion.current = body.version;
        // Remote mode is authoritative even if another native control changed the source mid-draft.
        if ((LOCAL && body.readOnly) || canApplySnapshot(current.current.dirty, started, revision.current)) apply(body);
        else if (String(body.version) !== String(current.current.version) || body.readOnly) setConflict(body);
        if (LOCAL) setMetadata(body);
      } catch (error) { if (!cancelled) setMessage(error.message); }
      finally { if (!cancelled) timer = setTimeout(poll, LOCAL ? 5000 : 30000); }
    }
    poll();
    return () => { cancelled = true; clearTimeout(timer); };
  }, [active, token, device.id]);
  useEffect(() => { if (!dirty) return undefined; const warn = (event) => { event.preventDefault(); event.returnValue = ''; }; window.addEventListener('beforeunload', warn); return () => window.removeEventListener('beforeunload', warn); }, [dirty]);
  function edit(next) {
    if (current.current.metadata.readOnly || current.current.busy) return;
    if (message === LOCAL_SAVE_NOTICE) setMessage('');
    setConfig(next); setDirty(true); revision.current++;
  }
  async function perform(action) { setBusy(true); setMessage(''); try { await action(); return true; } catch (error) { setMessage(error.message); return false; } finally { setBusy(false); } }
  async function save() {
    return perform(async () => {
      const submitted = normalizeConfig(validateConfig(current.current.config), current.current.catalog);
      const started = revision.current;
      try {
        const body = LOCAL ? await nativeRequest('saveConfig', { config: submitted, version: current.current.version }) : await request('/config', { method: 'PUT', headers: { 'If-Match': String(current.current.version) }, body: JSON.stringify({ config: submitted }) });
        const nextCatalog = body.schema ? acceptRuntimeSchema(body.schema) : current.current.catalog;
        setCatalog(nextCatalog);
        if (started === revision.current) { setConfig(body.config ? normalizeConfig(body.config, nextCatalog) : submitted); setDirty(false); }
        setVersion(body.version); setConflict(null); revision.current++;
        fetchedVersion.current = body.version;
        if (LOCAL) setMetadata(body);
        setMessage(LOCAL ? LOCAL_SAVE_NOTICE : '配置已发布，设备将在下次检查时应用');
      } catch (error) {
        if (error.status === 409) { const latest = await load(true); fetchedVersion.current = latest.version; setConflict(latest); }
        throw error;
      }
    });
  }
  async function reload() { await perform(async () => { const body = await load(true); if (body) apply(body); setReloadConfirm(false); }); }
  const readOnly = Boolean(metadata.readOnly);
  const deviceName = metadata.connection?.deviceName || device.name;
  const saveDisabled = readOnly || busy || (!dirty && (LOCAL || Number(version) !== 0)) || Boolean(conflict);
  // The activity footer lives outside the editor. Use the same version-checked save path
  // as the toolbar and never close a draft after a failed or conflicting write.
  useImperativeHandle(localActions?.editor, () => ({
    async prepareRun() {
      if (!config || busy) throw Error('请等设置加载或保存完成后再开始');
      if (conflict) throw Error('配置已更新，请先处理冲突');
      if (dirty && (readOnly || !(await save()))) throw Error('未能保存当前设置，辅助尚未启动');
    },
  }));
  const onDraftChange = localActions?.onDraftChange;
  useLayoutEffect(() => { onDraftChange?.(dirty); }, [dirty, onDraftChange]);
  const refresh = () => dirty ? setReloadConfirm(true) : reload();
  const tools = active && page === 2 && (LOCAL ? <DeviceTools catalog={catalog} config={config} onChange={edit} readOnly={readOnly}
    busy={busy} activity={SURFACE === 'activity'} version={version} onVersion={(nextVersion) => {
      // A local authorization updates only its saved reference. Keep the rest of the draft.
      revision.current++;
      fetchedVersion.current = nextVersion;
      setVersion(nextVersion);
      setConflict(null);
    }}/> : <ServerDeviceTools catalog={catalog} config={config} onChange={edit} busy={busy}
      deviceId={device.id} token={token}/>);
  return <section className="workspace" id={`device-panel-${device.id}`} role={LOCAL ? undefined : 'tabpanel'} aria-labelledby={LOCAL ? undefined : `device-tab-${device.id}`} hidden={!active}>
    <div className="settings-device-bar">
      {LOCAL && <span className="brand-mark" aria-hidden="true"><Icon name="sun" size={16}/></span>}
      <h1 title={deviceName}>{deviceName}</h1>
      {localActions?.countdown != null && <span className="local-countdown" title="触摸停止倒计时">{localActions.countdown} 秒后开始</span>}
      {/* Keep feedback visible even when the full notice is above the scrolled area. */}
      {config && <span className={`settings-state${dirty ? ' is-dirty' : ''}`} role="status">
        {readOnly ? '远端只读' : dirty ? '未保存' : LOCAL ? (message === LOCAL_SAVE_NOTICE ? '已保存' : '本地') : Number(version) === 0 ? '待发布' : `v${version}`}
      </span>}
      <button type="button" className="icon-button" disabled={busy} aria-label="刷新当前设备配置" title="刷新配置" onClick={refresh}><Icon name="refresh" size={16}/></button>
      {!readOnly && config && <button type="button" className="settings-save" disabled={saveDisabled} onClick={save}>{busy ? (LOCAL ? '保存中' : '发布中') : LOCAL ? '保存' : '发布'}</button>}
      {localActions && <button type="button" className="icon-button local-close" aria-label="关闭设置" disabled={localActions.busy}
        onClick={localActions.close}><Icon name="close" size={18}/></button>}
    </div>
    {!config ? <div className="loading-state" role="status"><span className="spinner"/>{message || '正在读取设备设置…'}{message && <button type="button" onClick={reload}>重试</button>}</div> : <>
      {readOnly && (!LOCAL || metadata.sync?.message) && <div className="readonly-banner"><Icon name="cloud" size={19}/><span>配置由服务端管理</span><Help>请在服务端选择这台设备进行修改。本地页面不再保存设置，服务端有新版本时会自动更新。关闭远端同步后可恢复本地编辑。</Help>{metadata.sync?.message && <small>{metadata.sync.message}</small>}</div>}
      {message && <div className="notice" role="status"><Icon name="check" size={17}/><span>{message}</span><button type="button" className="icon-button" aria-label="关闭提示" onClick={() => setMessage('')}><Icon name="close" size={15}/></button></div>}
      {conflict && <div className="conflict-banner" role="alert"><div><strong>已有更新，草稿已保留</strong><p>先查看服务端的新版本，再决定如何继续。</p></div><button type="button" className="secondary" onClick={() => setReloadConfirm(true)}>查看并处理</button></div>}
      <SettingsEditor catalog={catalog} config={config} onChange={edit} readOnly={readOnly} busy={busy}
        beforePanel={!LOCAL && active && <RemoteRuntimeControls device={device} token={token}/>}
        page={page} onPageChange={setPage} toolsContent={tools} onMessage={setMessage}
        villageContent={active && page === 3 && <VillageDetails config={config} canPublish={readOnly}
          deviceId={LOCAL ? undefined : device.id} token={token} exportLabel={catalog.modules.flatMap((module) => module.settings)
            .find((setting) => setting.key === 'export_game_json')?.displayName}/>}
        homeContent={LOCAL ? <ConnectionCard connection={metadata.connection} busy={busy} dirty={dirty}
          onSave={async (params) => perform(async () => {
            const result = await nativeRequest('setConnection', params);
            apply(result);
            setMessage('连接设置已保存');
          })}/> : null}/>
    </>}
    {reloadConfirm && <Modal title={conflict ? '配置版本已更新' : '重新加载配置'} onClose={() => setReloadConfirm(false)}>{conflict ? <><p>当前草稿不会自动被覆盖。可以载入最新配置，或对照最新内容手动修改草稿。</p><details className="json-details"><summary>查看最新配置</summary><pre>{JSON.stringify(conflict.config, null, 2)}</pre></details></> : <p>重新加载会放弃当前未保存的修改。</p>}<div className="actions"><button type="button" className="secondary" onClick={() => setReloadConfirm(false)}>继续编辑</button>{conflict && !readOnly && <button type="button" className="secondary" onClick={() => { setVersion(conflict.version); setConflict(null); revision.current++; setReloadConfirm(false); setMessage('已采用新版本号，请核对草稿后重新保存'); }}>已手动合并</button>}<button type="button" disabled={busy} onClick={() => conflict ? (apply(conflict), setReloadConfirm(false)) : reload()}>载入最新配置</button></div></Modal>}
  </section>;
}

const localDevice = { id: 'local', name: '我的设备' };

function ServerApp() {
  const [token, setToken] = useState(readToken);
  const [devices, setDevices] = useState([]);
  const [activeDevice, setActiveDevice] = useState(null);
  const [visited, setVisited] = useState([]);
  const [loaded, setLoaded] = useState(false);
  const [message, setMessage] = useState('');
  const [connect, setConnect] = useState(false);
  const [showToken, setShowToken] = useState(false);
  const [deviceToken, setDeviceToken] = useState('');
  const [tokenBusy, setTokenBusy] = useState(false);
  const [connectMessage, setConnectMessage] = useState('');
  const [rename, setRename] = useState(null);
  const [renameValue, setRenameValue] = useState('');
  const [busy, setBusy] = useState(false);
  const [needsLogin, setNeedsLogin] = useState(false);
  const [admin, setAdmin] = useState(false);
  const [releases, setReleases] = useState(false);
  const [logoutConfirm, setLogoutConfirm] = useState(false);
  useEffect(() => {
    setAdmin(false); setReleases(false); setNeedsLogin(false);
    if (!token || LOCAL) return undefined;
    let active = true;
    apiRequest(token)('/auth/me').then((me) => {
      if (active) { setAdmin(me.isAdmin); setNeedsLogin(me.needsLogin); }
    }).catch(() => { if (active) setNeedsLogin(true); });
    return () => { active = false; };
  }, [token]);
  const currentToken = useRef(token);
  currentToken.current = token;
  const request = apiRequest(token);
  const loadDevices = useCallback(async () => {
    try { const body = await apiRequest(token)('/devices'); if (currentToken.current !== token) return; setDevices(body.devices); setLoaded(true); setMessage(''); setActiveDevice((value) => body.devices.some((device) => device.id === value) ? value : body.devices[0]?.id || null); }
    catch (error) { if (currentToken.current !== token) return; setLoaded(true); setMessage(error.message); }
  }, [token]);
  useEffect(() => { if (!token) return undefined; loadDevices(); const timer = setInterval(loadDevices, 30000); return () => clearInterval(timer); }, [token, loadDevices]);
  useEffect(() => { if (activeDevice) setVisited((list) => list.includes(activeDevice) ? list : [...list, activeDevice]); }, [activeDevice]);
  function login(value) { try { localStorage.setItem('token', value); } catch { /* Private browser sessions may disallow persistence. */ } setToken(value); setLoaded(false); setDevices([]); setVisited([]); setActiveDevice(null); setDeviceToken(''); setShowToken(false); setConnect(false); }
  async function logout() { setBusy(true); try { await request('/auth/logout', { method: 'POST' }); } catch (error) { if (error.status !== 401) { setMessage(error.message); setBusy(false); return; } } try { localStorage.removeItem('token'); } catch { /* The in-memory session is still cleared. */ } setToken(''); setDevices([]); setVisited([]); setActiveDevice(null); setDeviceToken(''); setShowToken(false); setConnect(false); setLogoutConfirm(false); setBusy(false); }
  async function generateDeviceToken() { setTokenBusy(true); setConnectMessage(''); try { const result = await request('/auth/device-token', { method: 'POST' }); setDeviceToken(result.token); setConnectMessage('设备访问 Token 已生成'); } catch (error) { setConnectMessage(error.message); } finally { setTokenBusy(false); } }
  async function copyToken() { try { await navigator.clipboard.writeText(deviceToken); setConnectMessage('访问 Token 已复制'); } catch { setShowToken(true); setConnectMessage('请选中文本并手动复制'); } }
  function openConnect() { setConnect(true); setShowToken(false); setConnectMessage(''); }
  if (!token) return <Auth onLogin={login}/>;
  return <div className="server-shell compact-settings">
    <header className="server-header">
      <Brand/>
      {admin && <button type="button" className="text-button" onClick={() => setReleases(true)}>版本管理</button>}
      <button type="button" className="secondary" onClick={openConnect}>接入设备</button>
      <button type="button" className="text-button" onClick={() => setLogoutConfirm(true)}>退出登录</button>
    </header>
    <div className="settings-scroll">
      <main className="dashboard">
        {needsLogin && <p className="notice">请退出并重新登录，以使用版本管理和新的设备 Token。</p>}
        {devices.length > 0 && <nav className="device-tabs" role="tablist" aria-label="选择设备">
          {devices.map((device, index) => {
            const selected = activeDevice === device.id;
            return <div key={device.id} role="presentation" className={`device-tab${selected ? ' selected' : ''}`}>
              <button type="button" id={`device-tab-${device.id}`} role="tab" title={device.name}
                aria-selected={selected} aria-controls={`device-panel-${device.id}`} tabIndex={selected ? 0 : -1}
                onClick={() => setActiveDevice(device.id)}
                onKeyDown={(event) => {
                  if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return;
                  event.preventDefault();
                  const next = event.key === 'Home' ? 0 : event.key === 'End' ? devices.length - 1
                    : (index + (event.key === 'ArrowRight' ? 1 : -1) + devices.length) % devices.length;
                  setActiveDevice(devices[next].id);
                  document.getElementById(`device-tab-${devices[next].id}`)?.focus();
                }}><Icon name="settings" size={14}/><span>{device.name}</span></button>
              {selected && <button type="button" className="rename-button" aria-label={`重命名${device.name}`} title="重命名设备"
                onClick={() => { setRename(device); setRenameValue(device.name); }}>···</button>}
            </div>;
          })}
        </nav>}
        {message && <div className="notice" role="status">{message}<button type="button" className="text-button" onClick={loadDevices}>刷新设备</button></div>}
        {!loaded && <div className="loading-state"><span className="spinner"/>正在读取设备…</div>}
        {loaded && devices.length === 0 && !message && <p className="empty-state">还没有设备。请在客户端启用远端同步。</p>}
        {visited.map((id) => {
          const device = devices.find((item) => item.id === id);
          return device && <DeviceWorkspace key={`${token}-${id}`} device={device} token={token} active={id === activeDevice}/>;
        })}
      </main>
    </div>
    {admin && releases && <Releases token={token} onClose={() => setReleases(false)}/>}
    {connect && <Modal title="接入你的设备" onClose={() => setConnect(false)}><p>在客户端“主页设置 → 远端同步”中填写以下信息。保存并启用后，设备会自动加入工作台。</p><div className="connect-step"><span>1</span><label>服务端地址<input readOnly value={`${location.origin}/api/v1`} onFocus={(event) => event.target.select()}/></label></div><div className="connect-step"><span>2</span><div><div className="inline-label"><label>访问 Token</label><Help>设备 Token 有效期 30 天。它独立于网页登录，退出浏览器账号不会断开设备。到期后生成新 Token 并在客户端更新。</Help></div><div className="actions">{!deviceToken ? <button type="button" disabled={tokenBusy} onClick={generateDeviceToken}>{tokenBusy ? '正在生成…' : '生成设备 Token'}</button> : <><button type="button" onClick={copyToken}><Icon name="copy" size={16}/>复制访问 Token</button><button type="button" className="text-button" onClick={() => setShowToken(!showToken)}>{showToken ? '隐藏' : '手动查看'}</button><button type="button" className="text-button" disabled={tokenBusy} onClick={generateDeviceToken}>生成新的</button></>}</div>{showToken && <textarea className="token-value" aria-label="访问 Token" readOnly value={deviceToken} onFocus={(event) => event.target.select()}/>}</div></div><div className="connect-step"><span>3</span><div><strong>设置设备名称，启用远端配置</strong><p>客户端将自动接收此设备的新配置。</p></div></div>{connectMessage && <p className="notice" role="status">{connectMessage}</p>}<div className="actions"><button type="button" className="secondary" onClick={() => setConnect(false)}>完成</button><button type="button" onClick={loadDevices}><Icon name="refresh" size={16}/>刷新设备</button></div></Modal>}
    {rename && <Modal title="重命名设备" onClose={() => setRename(null)}><form onSubmit={async (event) => { event.preventDefault(); setBusy(true); try { await request(`/devices/${encodeURIComponent(rename.id)}`, { method: 'PATCH', body: JSON.stringify({ name: renameValue.trim() }) }); setDevices((list) => list.map((item) => item.id === rename.id ? { ...item, name: renameValue.trim() } : item)); setRename(null); } catch (error) { setMessage(error.message); } finally { setBusy(false); } }}><label>设备名称<input maxLength={80} required value={renameValue} onChange={(event) => setRenameValue(event.target.value)}/></label><div className="actions"><button type="button" className="secondary" onClick={() => setRename(null)}>取消</button><button disabled={busy || !renameValue.trim()}>保存名称</button></div></form></Modal>}
    {logoutConfirm && <Modal title="退出管理账号" onClose={() => setLogoutConfirm(false)}><p>未保存的草稿将丢失。已使用独立设备 Token 接入的设备会继续同步。</p><div className="actions"><button type="button" className="secondary" onClick={() => setLogoutConfirm(false)}>取消</button><button disabled={busy} onClick={logout}>退出登录</button></div></Modal>}
  </div>;
}

function useNativeStatus(method, interval, options = {}) {
  const [state, setState] = useState(null);
  const { enabled = true, stopWhenReady = false } = options;
  useEffect(() => {
    if (!enabled) return;
    let active = true;
    let timer;
    async function poll() {
      let result;
      try {
        result = await nativeRequest(method);
        if (active) setState(result);
      } catch (error) {
        if (active) setState({ message: error.message });
      } finally {
        if (active && !(stopWhenReady && result?.ready)) timer = setTimeout(poll, interval);
      }
    }
    poll();
    return () => { active = false; clearTimeout(timer); };
  }, [method, interval, enabled, stopWhenReady]);
  return state;
}

function LocalSettingsApp() {
  const startup = useNativeStatus('getStartupState', 300, { enabled: SURFACE !== 'settings', stopWhenReady: true });
  const ready = SURFACE === 'settings' || Boolean(startup?.ready);
  const controls = useNativeStatus('getSettingsControls', 1000, { enabled: ready });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  const editor = useRef(null);
  const [dirty, setDirty] = useState(false);
  async function action(method) {
    setBusy(true);
    setError('');
    try {
      if (method === 'runSettings') {
        if (!editor.current) throw Error('设置尚未加载完成');
        await editor.current.prepareRun();
      }
      await nativeRequest(method);
    } catch (failure) {
      setError(failure.message);
    } finally {
      setBusy(false);
    }
  }

  const startupMessages = {
    ROOT_DENIED: '请在 Root 管理器中允许「太阳」，然后重新检测。',
    PERMISSION_DENIED: '自动授权未完成，请重试。',
    LOCAL_ERROR: '本地设置初始化失败。',
    INITIALIZING_LOCAL: '正在读取本地设置…',
  };
  const canRetry = ['ROOT_DENIED', 'PERMISSION_DENIED', 'LOCAL_ERROR'].includes(startup?.status);
  return <div className={`local-window${SURFACE === 'overlay' ? ' local-overlay' : ''}`}>
    {ready && (controls?.updateRequired || controls?.readyApk > 0) && <div className="notice" role="status">
      {controls.updateRequired && <span>必需更新尚未完成，自动化已暂停。点击“暂停”离开设置后可更新核心。</span>}
      {controls.readyApk > 0 && <button type="button" disabled={busy} onClick={() => action('installReadyApk')}>安装新版 APK · {controls.readyApk}</button>}
    </div>}
    <div className="local-window-body settings-scroll">
      {ready ? <main className="dashboard compact-settings"><DeviceWorkspace device={localDevice} active localActions={{
        busy, editor, onDraftChange: setDirty, close: () => action('closeSettings'), countdown: controls?.autoRun ? controls.seconds : null,
      }}/></main> : <main className="local-status">
        <Brand/>
        <p role="status">{startup?.message || startupMessages[startup?.status] || '正在启动…'}</p>
        {canRetry && <button type="button" disabled={busy} onClick={() => action('retryStartup')}>重新检测</button>}
      </main>}
    </div>
    {(error || controls?.startIssue) && <div className="local-window-error" role="alert">{error || controls.startIssue}</div>}
    {ready && <footer className="local-window-actions">
      <button type="button" disabled={busy} onClick={() => action('runSettings')}><Icon name="play" size={15}/>{dirty ? '保存并开始' : '开始'}</button>
      <button type="button" className="secondary" disabled={busy} onClick={() => action('pauseSettings')}><Icon name="pause" size={15}/>暂停</button>
      <button type="button" className="text-button local-end" disabled={busy} onClick={() => action('exitSettings')}><Icon name="exit" size={15}/>退出</button>
    </footer>}
  </div>;
}

function AuthorizationActivity() {
  const status = useNativeStatus('getAuthorizationActivityStatus', 500);
  return <main className="local-status">
    <h1>QQ 授权</h1>
    <p role="status">{status?.message || '正在准备授权…'}</p>
    <button type="button" onClick={() => nativeRequest('closeAuthorizationActivity').catch(() => {})}>取消并返回</button>
  </main>;
}

function FloatingLogs() {
  const [entries, setEntries] = useState([]);
  const [interactive, setInteractive] = useState(false);
  const [follow, setFollow] = useState(true);
  const scroll = useRef(null);
  useEffect(() => {
    let active = true;
    let timer;
    let after = 0;
    async function poll() {
      try {
        const result = await nativeRequest('getLogState', { after });
        if (!active) return;
        setInteractive(result.interactive);
        if (!result.interactive) setFollow(true);
        if (result.entries.length) after = result.entries[result.entries.length - 1].id;
        setEntries((previous) => {
          if (!result.first) return previous.length ? [] : previous;
          if (!result.entries.length && previous[0]?.id === result.first) return previous;
          return [...previous.filter((entry) => entry.id >= result.first), ...result.entries];
        });
      } catch {
        // The floating surface can be detached while a poll is in flight.
      } finally {
        if (active) timer = setTimeout(poll, 250);
      }
    }
    // Keep the tail current without retransmitting old log entries each time.
    poll();
    return () => { active = false; clearTimeout(timer); };
  }, []);
  useLayoutEffect(() => {
    if (follow && scroll.current) scroll.current.scrollTop = scroll.current.scrollHeight;
  }, [follow, entries]);

  return <main className="floating-logs">
    <header><h1>运行日志</h1>{interactive && <span>浏览</span>}
      <button type="button" aria-pressed={follow} aria-label="跟随最新日志" disabled={!interactive} onClick={() => setFollow(!follow)}>↓</button>
      <button type="button" aria-label="清空日志" disabled={!interactive}
        onClick={() => { nativeRequest('clearLogs').then(() => setFollow(true)).catch(() => {}); }}>清空</button>
      <button type="button" aria-label="关闭日志" disabled={!interactive}
        onClick={() => nativeRequest('closeLogs').catch(() => {})}><Icon name="close" size={15}/></button>
    </header>
    <div className="floating-log-lines" ref={scroll} onWheel={() => setFollow(false)} onTouchMove={() => setFollow(false)}>
      {entries.length ? entries.map((entry) => <div key={entry.id}>{entry.line}</div>) : <p>暂无日志</p>}
    </div>
  </main>;
}

function Advertisement() {
  const state = useNativeStatus('getAdvertisement', 1000);
  return <main className="local-status">
    <h1>广告剩余 {state?.seconds ?? 0} 秒</h1>
    {state?.items?.map((item, index) => item.hasLink
      ? <button type="button" key={index} className="text-button"
          onClick={() => nativeRequest('openAdvertisementLink', { index }).catch(() => {})}>{item.content}</button>
      : <p key={index}>{item.content}</p>)}
    <button type="button" onClick={() => nativeRequest('exitAdvertisement').catch(() => {})}>退出辅助</button>
  </main>;
}

document.documentElement.dataset.surface = SURFACE || '';
const root = createRoot(document.getElementById('root'));
if (SURFACE === 'unsupported') root.render(<main className="local-status"><p>请更新 Android System WebView 后使用设置。</p></main>);
else if (LOCAL && SURFACE === 'authorization') root.render(<AuthorizationActivity/>);
else if (LOCAL && SURFACE === 'logs') root.render(<FloatingLogs/>);
else if (LOCAL && SURFACE === 'advertisement') root.render(<Advertisement/>);
else if (LOCAL) root.render(<LocalSettingsApp/>);
else root.render(<ServerApp/>);
