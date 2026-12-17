'use strict';
(() => {
  const app = document.getElementById('app');
  const esc = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const svg = inner => '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + inner + '</svg>';

  const ICON = {
    logo: svg('<path fill="currentColor" stroke="none" fill-rule="evenodd" d="M3.5,3 H16.5 A1.5,1.5 0 0 1 18,4.5 V6.5 A1.5,1.5 0 0 1 16.5,8 H3.5 A1.5,1.5 0 0 1 2,6.5 V4.5 A1.5,1.5 0 0 1 3.5,3 Z M9,4.5 H11 A1,1 0 0 1 11,6.5 H9 A1,1 0 0 1 9,4.5 Z M5.5,9.5 H18.5 A1.5,1.5 0 0 1 20,11 V13 A1.5,1.5 0 0 1 18.5,14.5 H5.5 A1.5,1.5 0 0 1 4,13 V11 A1.5,1.5 0 0 1 5.5,9.5 Z M11,11 H13 A1,1 0 0 1 13,13 H11 A1,1 0 0 1 11,11 Z M7.5,16 H20.5 A1.5,1.5 0 0 1 22,17.5 V19.5 A1.5,1.5 0 0 1 20.5,21 H7.5 A1.5,1.5 0 0 1 6,19.5 V17.5 A1.5,1.5 0 0 1 7.5,16 Z M13,17.5 H15 A1,1 0 0 1 15,19.5 H13 A1,1 0 0 1 13,17.5 Z"/>'),
    back: svg('<path d="M15 5l-7 7 7 7"/>'),
    home: svg('<path d="M3.5 11.5L12 4l8.5 7.5"/><path d="M5.5 10v10h13V10"/><path d="M10 20v-5h4v5"/>'),
    settings: svg('<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h.01a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51h.01a1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v.01a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z"/>'),
    chevronRight: svg('<path d="M9 6l6 6-6 6"/>'),
    refresh: svg('<path d="M20 12a8 8 0 1 1-2.3-5.6"/><path d="M20 4v5h-5"/>'),
    sort: svg('<path d="M4 7h16M4 12h10M4 17h5"/>'),
    grid: svg('<path d="M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"/>'),
    list: svg('<path d="M9 6h11M9 12h11M9 18h11M4.5 6h.01M4.5 12h.01M4.5 18h.01"/>'),
    plus: svg('<path d="M12 5v14M5 12h14"/>'),
    upload: svg('<path d="M12 16V5M7 10l5-5 5 5M5 19h14"/>'),
    download: svg('<path d="M12 5v11M7 11l5 5 5-5M5 19h14"/>'),
    move: svg('<path d="M12 3v18M3 12h18M12 3l-3 3M12 3l3 3M12 21l-3-3M12 21l3-3M3 12l3-3M3 12l3 3M21 12l-3-3M21 12l-3 3"/>'),
    copy: svg('<path d="M9 9h11v11H9z"/><path d="M5 15V4h11"/>'),
    edit: svg('<path d="M4 20l1-4L16 5l3 3L8 19z"/><path d="M14 7l3 3"/>'),
    trash: svg('<path d="M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"/>'),
    close: svg('<path d="M6 6l12 12M18 6L6 18"/>'),
    more: svg('<circle fill="currentColor" stroke="none" cx="12" cy="5" r="1.6"/><circle fill="currentColor" stroke="none" cx="12" cy="12" r="1.6"/><circle fill="currentColor" stroke="none" cx="12" cy="19" r="1.6"/>'),
    phone: svg('<rect x="6" y="3" width="12" height="18" rx="2"/><path d="M10.5 18h3"/>'),
    server: svg('<path d="M5 4h14v6H5zM5 14h14v6H5z"/><path d="M8 7h.01M8 17h.01"/>'),
    folder: svg('<path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/>'),
    folderPlus: svg('<path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><path d="M12 11v6M9 14h6"/>'),
    check: svg('<path d="M5 12.5l4.5 4.5L19 7.5" stroke-width="2.6"/>'),
    warn: svg('<path d="M12 4l9 16H3z"/><path d="M12 10v4M12 17.2v.1"/>'),
    cloudOff: svg('<path d="M3 3l18 18"/><path d="M9 18H7a4 4 0 0 1-.6-7.96 6 6 0 0 1 3.3-3.6"/><path d="M11 6.1A6 6 0 0 1 18.1 11.5 3.3 3.3 0 0 1 18 18h-1"/>'),
    inbox: svg('<path d="M4 13l3-8h10l3 8v6H4z"/><path d="M4 13h5a3 3 0 0 0 6 0h5"/>'),
    image: svg('<path d="M4 5h16v14H4z"/><path d="M8.5 10.5a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3z"/><path d="M4 16l5-5 6 6 2-2 3 3"/>'),
    video: svg('<path d="M4 6h11v12H4z"/><path d="M15 10l5-3v10l-5-3z"/>'),
    audio: svg('<path d="M9 18V6l10-2v12"/><path d="M9 18a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z"/><path d="M19 16a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0z"/>'),
    text: svg('<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4M9 11h6M9 14h6M9 17h4"/>'),
    archive: svg('<path d="M4 4h16v5H4z"/><path d="M5 9h14v11H5z"/><path d="M10 13h4"/>'),
    doc: svg('<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4M9 12h6M9 16h6"/>'),
    file: svg('<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v4h4"/>'),
    play: svg('<path fill="currentColor" stroke="none" d="M8 5l11 7-11 7z"/>'),
    eye: svg('<path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z"/><path d="M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"/>'),
    eyeOff: svg('<path d="M3 3l18 18"/><path d="M10.6 6.1A9.8 9.8 0 0 1 12 6c6 0 10 6 10 6a16 16 0 0 1-3.3 3.9"/><path d="M6.5 8.5A16 16 0 0 0 2 12s4 6 10 6a9.7 9.7 0 0 0 4.2-.9"/>'),
    spinner: svg('<path d="M12 3a9 9 0 1 0 9 9" stroke-width="2.2"/>'),
  };
  ICON.kind = { folder: ICON.folder, image: ICON.image, video: ICON.video, audio: ICON.audio, text: ICON.text, archive: ICON.archive, doc: ICON.doc, other: ICON.file };
  const KIND_LABEL = { folder: '文件夹', image: '图片', video: '视频', audio: '音频', text: '文本', archive: '压缩包', doc: '文档', other: '文件' };
  const EXT_KIND = {
    image: ['jpg', 'jpeg', 'png', 'gif', 'webp', 'bmp', 'svg', 'heic', 'heif', 'avif', 'tif', 'tiff'],
    video: ['mp4', 'm4v', 'webm', 'mkv', 'mov', '3gp', 'avi', 'ts'],
    audio: ['mp3', 'm4a', 'aac', 'wav', 'flac', 'ogg', 'opus'],
    text: ['txt', 'md', 'log', 'json', 'xml', 'csv', 'js', 'ts', 'css', 'html', 'htm', 'java', 'py', 'sh', 'yml', 'yaml', 'ini', 'conf', 'toml', 'srt', 'm3u8'],
    archive: ['zip', 'rar', '7z', 'tar', 'gz', 'bz2', 'xz', 'tgz'],
    doc: ['pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'epub'],
  };
  const kindOf = name => {
    const i = name.lastIndexOf('.');
    const ext = i <= 0 ? '' : name.slice(i + 1).toLowerCase();
    for (const k in EXT_KIND) if (EXT_KIND[k].indexOf(ext) >= 0) return k;
    return 'other';
  };

  // ---- helpers ----
  const normRel = p => String(p || '').replace(/^\/+|\/+$/g, '');
  const joinPath = (a, b) => { a = normRel(a); b = normRel(b); return a && b ? a + '/' + b : a || b; };
  const parentPath = p => { p = normRel(p); const i = p.lastIndexOf('/'); return i < 0 ? '' : p.slice(0, i); };
  const nameOf = p => { p = normRel(p); const i = p.lastIndexOf('/'); return i < 0 ? p : p.slice(i + 1); };
  const hostOf = url => { try { return new URL(/^https?:\/\//i.test(url) ? url : 'https://' + url).host; } catch (e) { return String(url || ''); } };
  function fmtSize(n) {
    if (n == null || n < 0) return '';
    if (n < 1024) return n + ' B';
    const u = ['KB', 'MB', 'GB', 'TB'];
    let v = n, i = -1;
    do { v /= 1024; i++; } while (v >= 1024 && i < u.length - 1);
    return (v >= 100 ? v.toFixed(0) : v.toFixed(1)) + ' ' + u[i];
  }
  function fmtDate(ms) {
    if (!ms) return '';
    const d = new Date(ms), now = new Date();
    const pad = n => String(n).padStart(2, '0');
    const day = x => x.getFullYear() + '-' + x.getMonth() + '-' + x.getDate();
    if (day(d) === day(now)) return '今天 ' + pad(d.getHours()) + ':' + pad(d.getMinutes());
    if (day(d) === day(new Date(now.getTime() - 86400000))) return '昨天 ' + pad(d.getHours()) + ':' + pad(d.getMinutes());
    if (d.getFullYear() === now.getFullYear()) return (d.getMonth() + 1) + '月' + d.getDate() + '日';
    return d.getFullYear() + '-' + pad(d.getMonth() + 1) + '-' + pad(d.getDate());
  }

  // ---- state ----
  const LOCAL = { id: 'local', label: '本机存储', baseUrl: '', username: '', local: true };
  const prefs = (() => { try { return JSON.parse(localStorage.getItem('gridtray.prefs') || '{}'); } catch (e) { return {}; } })();
  const state = {
    view: 'loading',
    servers: [],
    server: null,
    localInfo: { granted: false, root: '', total: 0, free: 0 },
    pendingLocal: false,
    editor: null,
    path: '',
    entries: [],
    loadingList: false,
    listError: '',
    sortKey: prefs.sortKey || 'name',
    sortDir: prefs.sortDir === -1 ? -1 : 1,
    layout: prefs.layout === 'grid' ? 'grid' : 'list',
    prerelease: !!prefs.prerelease,
    update: null,
    selected: new Set(),
    selecting: false,
    preview: null,
    picker: null,
    sheet: null,
    dialog: null,
    scrollTop: 0,
  };
  function savePrefs() {
    try { localStorage.setItem('gridtray.prefs', JSON.stringify({ sortKey: state.sortKey, sortDir: state.sortDir, layout: state.layout, prerelease: state.prerelease })); } catch (e) { }
  }
  let previewToken = 0;

  // ---- toast & transfer strip ----
  let toastTimer = null;
  function toast(text, kind) {
    const root = document.getElementById('toast-root');
    root.innerHTML = `<div class="toast${kind === 'error' ? ' error' : ''}">${esc(text)}</div>`;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { root.innerHTML = ''; }, kind === 'error' ? 3500 : 2000);
  }
  let transfer = null;
  function transferHtml() {
    const t = transfer;
    if (!t) return '';
    const pct = t.total > 0 ? Math.min(100, Math.round(t.done / t.total * 100)) : 0;
    const label = t.kind === 'upload' ? '正在上传' : '正在下载';
    return `<div class="xfer"><span>${label} · ${esc(t.name)}${t.total > 0 ? ' · ' + pct + '%' : ' · ' + esc(fmtSize(t.done))}</span><i><b style="width:${t.total > 0 ? pct : 5}%"></b></i></div>`;
  }
  function renderTransfer() {
    const root = document.getElementById('transfer-root');
    if (root) root.innerHTML = transferHtml();
  }

  // ---- sorting ----
  function sortedEntries() {
    const dir = state.sortDir, key = state.sortKey;
    return state.entries.slice().sort((a, b) => {
      if (a.folder !== b.folder) return a.folder ? -1 : 1;
      let r = 0;
      if (key === 'name') r = a.name.localeCompare(b.name, 'zh-CN', { numeric: true, sensitivity: 'base' });
      else if (key === 'size') r = (a.size || 0) - (b.size || 0);
      else if (key === 'mtime') r = (a.mtime || 0) - (b.mtime || 0);
      else if (key === 'type') {
        const ea = a.folder ? '' : (a.name.lastIndexOf('.') > 0 ? a.name.slice(a.name.lastIndexOf('.') + 1).toLowerCase() : '');
        const eb = b.folder ? '' : (b.name.lastIndexOf('.') > 0 ? b.name.slice(b.name.lastIndexOf('.') + 1).toLowerCase() : '');
        r = ea.localeCompare(eb) || a.name.localeCompare(b.name, 'zh-CN', { numeric: true });
      }
      return r * dir;
    });
  }
  const isLocal = () => !!(state.server && state.server.local);
  const selectedEntries = () => state.entries.filter(e => state.selected.has(e.path));
  const allSelected = () => { const list = sortedEntries(); return list.length > 0 && list.every(e => state.selected.has(e.path)); };

  // ---- views ----
  function tabbarHtml(active) {
    const items = [['home', ICON.home, '首页'], ['local', ICON.folder, '本机'], ['settings', ICON.settings, '设置']];
    return '<nav class="tabbar">' + items.map(([k, ic, label]) =>
      `<button class="${active === k ? 'on' : ''}" data-action="tab-${k}" aria-label="${label}"${active === k ? ' aria-current="page"' : ''}>${ic}</button>`).join('') + '</nav>';
  }

  function renderHome() {
    const li = state.localInfo;
    const hasStats = li.total > 0;
    const used = hasStats ? Math.max(0, li.total - li.free) : 0;
    const pct = hasStats ? Math.min(100, Math.round(used / li.total * 100)) : 0;
    const storageCard = `<div class="storage-card" data-action="open-local">
        <div class="storage-top">
          <span class="server-ic">${ICON.phone}</span>
          <span class="server-main">
            <div class="server-name">本机存储</div>
            <div class="server-url">${li.granted ? (hasStats ? `已用 ${fmtSize(used)} / 共 ${fmtSize(li.total)}` : esc(li.root || '内部存储')) : '点击授权访问本机文件'}</div>
          </span>
          ${hasStats ? `<span class="storage-pct">${pct}%</span>` : ''}
        </div>
        ${hasStats ? `<div class="storage-bar${pct >= 90 ? ' hot' : ''}"><i style="width:${pct}%"></i></div>
        <div class="storage-foot"><span>剩余 ${fmtSize(li.free)}</span><span>${li.granted ? '点击浏览' : '点击授权'}</span></div>` : ''}
      </div>`;
    const serverCards = state.servers.map(s => `<div class="server-card" data-action="open-server" data-id="${esc(s.id)}">
        <span class="server-ic">${ICON.server}</span>
        <span class="server-main"><div class="server-name">${esc(s.label)}</div><div class="server-url">${esc(hostOf(s.baseUrl))}${s.username ? ' · ' + esc(s.username) : ''}</div></span>
        <button class="icon-btn" data-action="server-menu" data-id="${esc(s.id)}" aria-label="服务器操作">${ICON.more}</button>
      </div>`).join('');
    return `<div class="view tabbed">
      <header class="topbar">
        <div class="app-brand"><span class="brand-mark">${ICON.logo}</span><div><h1>GridTray</h1><p>格屉 · 文件管理</p></div></div>
        <button class="icon-btn" data-action="add-server" aria-label="添加服务器">${ICON.plus}</button>
      </header>
      <main class="scroller home">
        ${storageCard}
        <div class="home-h">WebDAV 服务器</div>
        ${serverCards || '<p class="home-empty">还没有添加 WebDAV 服务器</p>'}
        <button class="big-add" data-action="add-server">${ICON.plus}<span>添加 WebDAV 服务器</span></button>
      </main>
      ${tabbarHtml('home')}
    </div>`;
  }

  function renderSettings() {
    const sortLabel = ({ name: '名称', size: '大小', mtime: '修改时间', type: '类型' }[state.sortKey] || '名称') + (state.sortDir === 1 ? ' ↑' : ' ↓');
    return `<div class="view tabbed">
      <header class="topbar"><div class="title" style="padding-left:8px"><div class="t1">设置</div></div></header>
      <main class="scroller settings">
        <div class="home-h">浏览</div>
        <div class="set-group">
          <div class="set-row"><span>默认视图</span>
            <div class="seg seg-inline">
              <button class="${state.layout === 'list' ? 'sel' : ''}" data-action="set-layout" data-layout="list">列表</button>
              <button class="${state.layout === 'grid' ? 'sel' : ''}" data-action="set-layout" data-layout="grid">网格</button>
            </div>
          </div>
          <button class="set-row" data-action="open-sort"><span>默认排序</span><span class="set-val">${sortLabel}${ICON.chevronRight}</span></button>
        </div>
        <div class="home-h">更新</div>
        <div class="set-group">
          <button class="set-row" data-action="check-update"><span>检查更新</span><span class="set-val">${state.update && state.update.busy ? `<span class="spin">${ICON.spinner}</span>` : ICON.chevronRight}</span></button>
          <div class="set-row"><span>更新通道</span>
            <div class="seg seg-inline">
              <button class="${!state.prerelease ? 'sel' : ''}" data-action="set-prerelease" data-val="0">正式版</button>
              <button class="${state.prerelease ? 'sel' : ''}" data-action="set-prerelease" data-val="1">含预发布</button>
            </div>
          </div>
        </div>
        ${updateResultHtml()}
        <div class="home-h">关于</div>
        <div class="set-group about">
          <span class="about-mark">${ICON.logo}</span>
          <div><b>GridTray 格屉</b><small>本机存储与 WebDAV 文件管理 · 原型 v0.1</small></div>
        </div>
      </main>
      ${tabbarHtml('settings')}
    </div>`;
  }

  function updateResultHtml() {
    const u = state.update;
    if (!u || u.busy) return '';
    if (u.error) return `<div class="result bad update-res" role="status">${ICON.warn}<div><b>检查更新失败</b><span>${esc(u.error)}</span></div></div>`;
    const r = u.res || {}, cur = r.current ? 'v' + r.current : '', l = r.latest;
    if (l && r.updateAvailable) {
      let nm = l.name || '';
      if (nm.indexOf(l.version) === 0) nm = nm.slice(l.version.length).trim();
      const tag = l.prerelease ? (nm ? ' · 预发布版' : '预发布版') : '';
      return `<div class="result busy update-res" role="status">${ICON.check}<div><b>发现新版本 ${esc(l.version)}</b>${nm || tag ? `<span>${esc(nm)}${tag}</span>` : ''}</div></div>
        <button class="btn primary update-btn" data-action="open-update">${ICON.download}<span>前往下载</span></button>`;
    }
    if (!l) {
      return `<div class="result update-res" role="status">${ICON.check}<div><b>${state.prerelease ? '暂无发布版本' : '暂无正式版发布'}</b><span>当前版本 ${esc(cur)}${state.prerelease ? '' : '，可切换到「含预发布」检查预发布版本'}</span></div></div>`;
    }
    return `<div class="result ok update-res" role="status">${ICON.check}<div><b>已是最新版本</b><span>当前版本 ${esc(cur)}</span></div></div>`;
  }

  async function checkUpdate() {
    if (state.update && state.update.busy) return;
    const pre = state.prerelease;
    state.update = { busy: true };
    render();
    try {
      const res = await api.call('checkUpdate', { includePrerelease: pre });
      if (state.prerelease !== pre) return;
      state.update = { res };
    } catch (e) {
      if (state.prerelease !== pre) return;
      state.update = { error: e.message || '检查更新失败' };
    }
    if (state.view === 'settings') render();
  }

  function renderEditor() {
    const ed = state.editor;
    const isNew = !ed.id;
    return `<div class="view">
      <header class="topbar">
        <button class="icon-btn" data-action="editor-cancel" aria-label="返回">${ICON.back}</button>
        <div class="title"><div class="t1">${isNew ? '添加服务器' : '编辑服务器'}</div></div>
        <span style="width:44px"></span>
      </header>
      <main class="scroller" id="scroller">
        <form class="form" id="server-form" autocomplete="off" novalidate>
          ${isNew ? `<div class="brand"><div class="logo">${ICON.logo}</div><div><b>GridTray 格屉</b><small>连接到你的 WebDAV 服务器</small></div></div>` : ''}
          <label class="field"><span>服务器地址</span>
            <input class="input" id="f-url" type="url" inputmode="url" autocapitalize="off" autocorrect="off" spellcheck="false" placeholder="https://cloud.example.com/dav" value="${esc(ed.baseUrl)}">
            <small>填写 WebDAV 根地址</small>
          </label>
          <label class="field"><span>用户名</span>
            <input class="input" id="f-user" type="text" autocapitalize="off" autocorrect="off" spellcheck="false" value="${esc(ed.username)}">
          </label>
          <div class="field"><label for="f-pass">密码</label>
            <span class="pw"><input class="input" id="f-pass" type="password" autocomplete="new-password" placeholder="${ed.hasPassword ? '已保存，留空则不修改' : '可选'}"><button type="button" class="icon-btn" data-action="toggle-pass" aria-label="显示密码">${ICON.eye}</button></span>
          </div>
          <label class="field"><span>显示名称</span>
            <input class="input" id="f-label" type="text" value="${esc(ed.label)}" placeholder="例如 家庭 NAS">
            <small>可选，默认使用主机名</small>
          </label>
          <div class="result" id="test-feedback" role="status"></div>
          <div class="row2">
            <button type="button" class="btn ghost" data-action="test-server">测试连接</button>
            <button type="submit" class="btn primary">${isNew ? '连接并保存' : '保存'}</button>
          </div>
          ${ed.id ? `<div class="danger-zone"><button type="button" class="btn ghost-danger" data-action="server-delete-edit">${ICON.trash}<span>删除此服务器</span></button></div>` : ''}
        </form>
      </main>
    </div>`;
  }

  function crumbsHtml(path, act, rootLabel) {
    const segs = path ? path.split('/').filter(Boolean) : [];
    let acc = '';
    let html = `<button class="crumb${segs.length ? '' : ' cur'}" data-action="${act}" data-path="">${rootLabel || '根目录'}</button>`;
    segs.forEach((seg, i) => {
      acc = joinPath(acc, seg);
      html += `<span class="crumb-sep">${ICON.chevronRight}</span><button class="crumb${i === segs.length - 1 ? ' cur' : ''}" data-action="${act}" data-path="${esc(acc)}">${esc(seg)}</button>`;
    });
    return html;
  }

  function skeletonHtml() {
    let html = '';
    for (let i = 0; i < 8; i++) html += '<div class="sk"><i class="a"></i><div><i class="b"></i><i class="c"></i></div></div>';
    return html;
  }

  function rowsHtml(list) {
    return '<div class="rows">' + list.map(e => {
      const kind = e.folder ? 'folder' : kindOf(e.name);
      const sel = state.selected.has(e.path);
      const meta = e.folder ? fmtDate(e.mtime) : [fmtSize(e.size), fmtDate(e.mtime)].filter(Boolean).join(' · ');
      return `<div class="row${sel ? ' selected' : ''}" data-item data-path="${esc(e.path)}" data-folder="${e.folder ? 1 : 0}">
        <span class="row-icon t-${kind}">${ICON.kind[kind]}</span>
        <span class="row-main"><span class="row-name">${esc(e.name)}</span><span class="row-meta">${esc(meta)}</span></span>
        <span class="check">${ICON.check}</span>
      </div>`;
    }).join('') + '</div>';
  }

  function gridHtml(list) {
    return '<div class="grid">' + list.map(e => {
      const kind = e.folder ? 'folder' : kindOf(e.name);
      const sel = state.selected.has(e.path);
      const isImg = !e.folder && kind === 'image';
      const badge = kind === 'video' ? `<span class="badge">${ICON.play}</span>` : '';
      return `<div class="tile${sel ? ' selected' : ''}" data-item data-path="${esc(e.path)}" data-folder="${e.folder ? 1 : 0}">
        <div class="thumb t-${kind}">${ICON.kind[kind]}${isImg ? `<img data-thumb loading="lazy" decoding="async" alt="" src="${api.rawUrl(state.server.id, e.path)}">` : ''}${badge}</div>
        <span class="check">${ICON.check}</span>
        <div class="tile-main"><div class="tile-name">${esc(e.name)}</div><div class="tile-meta">${esc(e.folder ? fmtDate(e.mtime) : fmtSize(e.size))}</div></div>
      </div>`;
    }).join('') + '</div>';
  }

  function renderFiles() {
    const selecting = state.selecting;
    const local = isLocal();
    const tabShow = !selecting;
    const title = state.path ? nameOf(state.path) : (local ? '内部存储' : '根目录');
    const count = state.loadingList || state.listError ? '' : ' · ' + state.entries.length + ' 项';
    const subtitle = (state.server ? state.server.label : '') + count;
    const top = selecting
      ? `<header class="topbar select-bar">
          <button class="icon-btn" data-action="cancel-select" aria-label="退出多选">${ICON.close}</button>
          <div class="title"><div class="t1">已选 ${state.selected.size} 项</div></div>
          <button class="text-btn" data-action="select-all">${allSelected() ? '取消全选' : '全选'}</button>
        </header>`
      : `<header class="topbar files-bar">
          <button class="icon-btn" data-action="server-sheet" aria-label="服务器">${ICON.server}</button>
          <div class="title"><div class="t1">${esc(title)}</div><div class="t2">${esc(subtitle)}</div></div>
          <button class="icon-btn" data-action="open-sort" aria-label="排序">${ICON.sort}</button>
          <button class="icon-btn" data-action="toggle-layout" aria-label="切换视图">${state.layout === 'list' ? ICON.grid : ICON.list}</button>
        </header>`;
    let body;
    if (state.loadingList) body = skeletonHtml();
    else if (state.listError) body = `<div class="state"><div class="ill">${ICON.cloudOff}</div><h3>无法打开文件夹</h3><p>${esc(state.listError)}</p><button class="btn primary" data-action="refresh">${ICON.refresh}<span>重试</span></button></div>`;
    else if (!state.entries.length) body = `<div class="state"><div class="ill">${ICON.inbox}</div><h3>这里什么都没有</h3><p>${local ? '点击右下角的 + 新建一个文件夹。' : '点击右下角的 + 上传文件，或新建一个文件夹。'}</p><button class="btn ghost" data-action="new-folder">新建文件夹</button></div>`;
    else body = state.layout === 'grid' ? gridHtml(sortedEntries()) : rowsHtml(sortedEntries());
    const bottom = selecting
      ? `<footer class="actionbar">
          ${local ? '' : `<button class="act" data-action="batch-download">${ICON.download}<span>下载</span></button>`}
          <button class="act" data-action="batch-move">${ICON.move}<span>移动</span></button>
          <button class="act" data-action="batch-copy">${ICON.copy}<span>复制</span></button>
          <button class="act" data-action="batch-rename"${state.selected.size === 1 ? '' : ' disabled'}>${ICON.edit}<span>重命名</span></button>
          <button class="act danger" data-action="batch-delete">${ICON.trash}<span>删除</span></button>
        </footer>`
      : `<button class="fab" data-action="open-new" aria-label="新建">${ICON.plus}</button>`;
    return `<div class="view files${selecting ? ' selecting' : ''}${tabShow ? ' tabbed' : ''}">
      ${top}
      ${selecting ? '' : `<nav class="crumbs" id="crumbs">${crumbsHtml(state.path, 'crumb', local ? '内部存储' : '根目录')}</nav>`}
      <div id="transfer-root">${selecting ? '' : transferHtml()}</div>
      ${selecting ? '' : `<div class="pull" id="pull">${ICON.refresh}<span>下拉刷新</span></div>`}
      <main class="scroller" id="scroller">${body}</main>
      ${bottom}
      ${tabShow ? tabbarHtml(local ? 'local' : '') : ''}
    </div>`;
  }

  function renderPreview() {
    const pv = state.preview, e = pv.entry;
    const url = api.rawUrl(state.server.id, e.path);
    const local = isLocal();
    const dl = local ? '' : `<button class="btn primary" data-action="preview-download">${ICON.download}<span>下载到本机</span></button>`;
    const k = kindOf(e.name);
    const sub = KIND_LABEL[k] + (e.size ? ' · ' + fmtSize(e.size) : '');
    let body;
    if (pv.error) {
      body = `<div class="pv-fallback">${ICON.kind[k]}<p>${esc(pv.error)}</p>${dl}</div>`;
    } else if (pv.kind === 'image') {
      body = `<div class="pv-stage"><img id="pv-img" src="${url}" alt="${esc(e.name)}"></div>${pv.loading ? `<div class="pv-loading">${ICON.spinner}</div>` : ''}`;
    } else if (pv.kind === 'video') {
      body = `<div class="pv-stage"><video id="pv-media" controls playsinline preload="metadata" src="${url}"></video></div>`;
    } else if (pv.kind === 'audio') {
      body = `<div class="pv-stage"><div class="pv-audio"><div class="pv-cover">${ICON.audio}</div><audio id="pv-media" controls preload="metadata" src="${url}"></audio></div></div>`;
    } else if (pv.kind === 'text') {
      body = pv.loading ? `<div class="pv-loading">${ICON.spinner}</div>` : `<pre class="pv-text">${esc(pv.text != null ? pv.text : '')}</pre>`;
    } else {
      body = `<div class="pv-fallback">${ICON.kind[k]}<p>此类型暂不支持预览</p><p>${esc([fmtSize(e.size), fmtDate(e.mtime)].filter(Boolean).join(' · '))}</p>${dl}</div>`;
    }
    return `<div class="preview">
      <header class="topbar">
        <button class="icon-btn" data-action="preview-close" aria-label="返回">${ICON.back}</button>
        <div class="title"><div class="t1">${esc(e.name)}</div><div class="t2">${esc(sub)}</div></div>
        ${local ? '<span style="width:44px"></span>' : `<button class="icon-btn" data-action="preview-download" aria-label="下载">${ICON.download}</button>`}
      </header>
      <div id="transfer-root">${transferHtml()}</div>
      <div class="pv-body">${body}</div>
    </div>`;
  }

  function renderPicker() {
    const pk = state.picker;
    const title = pk.mode === 'move' ? '移动到…' : '复制到…';
    let body;
    if (pk.loading) body = skeletonHtml();
    else if (pk.error) body = `<div class="state"><div class="ill">${ICON.cloudOff}</div><h3>无法打开文件夹</h3><p>${esc(pk.error)}</p><button class="btn primary" data-action="picker-retry">${ICON.refresh}<span>重试</span></button></div>`;
    else if (!pk.list.length) body = `<div class="state"><p>没有子文件夹</p></div>`;
    else body = '<div class="rows">' + pk.list.map(e => `<div class="row" data-action="picker-folder" data-path="${esc(e.path)}"><span class="row-icon t-folder">${ICON.folder}</span><span class="row-main"><span class="row-name">${esc(e.name)}</span><span class="row-meta">${esc(fmtDate(e.mtime))}</span></span></div>`).join('') + '</div>';
    return `<div class="view picker">
      <header class="topbar">
        <button class="icon-btn" data-action="picker-back" aria-label="关闭">${ICON.close}</button>
        <div class="title"><div class="t1">${title}</div></div>
      </header>
      <nav class="crumbs" id="crumbs">${crumbsHtml(pk.path, 'picker-crumb', isLocal() ? '内部存储' : '根目录')}</nav>
      <main class="scroller" id="scroller">${body}</main>
      <div class="picker-foot"><button class="btn primary" data-action="picker-confirm"${pk.loading ? ' disabled' : ''}>${pk.mode === 'move' ? '移动到此处' : '复制到此处'}</button></div>
    </div>`;
  }

  function renderSheet() {
    const sheet = state.sheet;
    let inner = '';
    if (sheet.type === 'sort') {
      const opts = [['name', '名称'], ['size', '大小'], ['mtime', '修改时间'], ['type', '类型']];
      inner = `<div class="sheet-handle"></div>
        <div class="sheet-h">排序方式<button class="text-btn" data-action="sheet-close">完成</button></div>
        <div class="sheet-list">` + opts.map(([k, label]) => `<button class="opt${state.sortKey === k ? ' sel' : ''}" data-action="set-sort" data-key="${k}"><span>${label}</span><span class="ck">${ICON.check}</span></button>`).join('') + `</div>
        <div class="seg">
          <button class="${state.sortDir === 1 ? 'sel' : ''}" data-action="set-sort-dir" data-dir="1">升序 ↑</button>
          <button class="${state.sortDir === -1 ? 'sel' : ''}" data-action="set-sort-dir" data-dir="-1">降序 ↓</button>
        </div>`;
    } else if (sheet.type === 'new') {
      const where = state.path ? nameOf(state.path) : '根目录';
      inner = `<div class="sheet-handle"></div><div class="sheet-h">新建</div>
        <button class="opt big" data-action="upload">${ICON.upload}<span><b>上传文件</b><small>从手机中选择文件</small></span></button>
        <button class="opt big" data-action="new-folder">${ICON.folderPlus}<span><b>新建文件夹</b><small>在「${esc(where)}」中创建</small></span></button>`;
    } else if (sheet.type === 'current') {
      const s = state.server;
      if (!s) return '';
      const local = isLocal();
      const others = local ? state.servers : state.servers.filter(x => x.id !== s.id);
      const sub = local ? (state.localInfo.root || '内部存储') : (hostOf(s.baseUrl) + (s.username ? ' · ' + esc(s.username) : ''));
      inner = `<div class="sheet-handle"></div><div class="sheet-h">存储位置</div>
        <div class="acct"><span class="acct-ic">${local ? ICON.phone : ICON.server}</span><div><b>${esc(s.label)}</b><small>${esc(sub)}</small></div></div>
        ${others.length ? `<div class="sheet-list">` + others.map(o => `<button class="opt" data-action="open-server" data-id="${esc(o.id)}">${ICON.server}<span class="grow"><b>${esc(o.label)}</b><small>${esc(hostOf(o.baseUrl))}${o.username ? ' · ' + esc(o.username) : ''}</small></span></button>`).join('') + `</div>` : ''}
        <div class="sheet-list">
          ${local ? '' : `<button class="opt big" data-action="open-local">${ICON.phone}<span class="grow"><b>本机存储</b></span></button>
          <button class="opt big" data-action="edit-current-server">${ICON.edit}<span class="grow"><b>编辑此服务器</b></span></button>`}
          <button class="opt big" data-action="all-servers">${ICON.server}<span class="grow"><b>管理服务器</b></span></button>
          <button class="opt big" data-action="add-server">${ICON.plus}<span class="grow"><b>添加服务器</b></span></button>
        </div>`;
    } else if (sheet.type === 'server') {
      const s = state.servers.find(x => x.id === sheet.id);
      if (!s) return '';
      inner = `<div class="sheet-handle"></div>
        <div class="sheet-h">服务器</div>
        <div class="acct"><span class="acct-ic">${ICON.server}</span><div><b>${esc(s.label)}</b><small>${esc(s.baseUrl)}${s.username ? ' · ' + esc(s.username) : ''}</small></div></div>
        <div class="sheet-list">
          <button class="opt" data-action="open-server" data-id="${esc(s.id)}">${ICON.folder}<span class="grow">打开</span></button>
          <button class="opt" data-action="edit-server" data-id="${esc(s.id)}">${ICON.edit}<span class="grow">编辑</span></button>
          <button class="opt danger" data-action="server-delete" data-id="${esc(s.id)}">${ICON.trash}<span class="grow">删除服务器</span></button>
        </div>`;
    }
    return `<div class="overlay" data-action="overlay-close"><div class="sheet">${inner}</div></div>`;
  }

  function renderDialog() {
    const d = state.dialog;
    const busy = d.busy ? ' disabled' : '';
    let inner = '';
    if (d.type === 'newfolder' || d.type === 'rename') {
      const isRename = d.type === 'rename';
      inner = `<div class="sheet-handle"></div>
        <div class="sheet-h">${isRename ? '重命名' : '新建文件夹'}</div>
        <input class="input" id="dlg-input" type="text" autocomplete="off" spellcheck="false" maxlength="255" placeholder="文件夹名称" value="${esc(isRename ? d.entry.name : (d.value || ''))}">
        <p class="hint" id="dlg-hint"></p>
        <div class="row2">
          <button class="btn ghost" data-action="dialog-cancel"${busy}>取消</button>
          <button class="btn primary" data-action="dialog-confirm"${busy}>${isRename ? '保存' : '创建'}</button>
        </div>`;
    } else if (d.type === 'delete') {
      const its = d.entries;
      const names = its.length === 1 ? `「${esc(its[0].name)}」` : `「${esc(its[0].name)}」「${esc(its[1].name)}」等 ${its.length} 个项目`;
      inner = `<div class="sheet-handle"></div>
        <div class="confirm"><div class="ill">${ICON.trash}</div><h3>删除 ${its.length} 个项目？</h3><p>${names}将被永久删除，无法撤销。</p></div>
        <div class="row2">
          <button class="btn ghost" data-action="dialog-cancel"${busy}>取消</button>
          <button class="btn danger" data-action="dialog-confirm"${busy}>删除</button>
        </div>`;
    } else if (d.type === 'server-delete') {
      inner = `<div class="sheet-handle"></div>
        <div class="confirm"><div class="ill">${ICON.trash}</div><h3>删除服务器？</h3><p>将移除「${esc(d.label)}」和保存的密码，不会删除服务器上的文件。</p></div>
        <div class="row2">
          <button class="btn ghost" data-action="dialog-cancel"${busy}>取消</button>
          <button class="btn danger" data-action="dialog-confirm"${busy}>删除</button>
        </div>`;
    }
    return `<div class="overlay" data-action="overlay-close"><div class="sheet">${inner}</div></div>`;
  }

  function render() {
    let html = '';
    if (state.preview) html = renderPreview();
    else if (state.picker) html = renderPicker();
    else if (state.view === 'home') html = renderHome();
    else if (state.view === 'settings') html = renderSettings();
    else if (state.view === 'editor') html = renderEditor();
    else if (state.view === 'files') html = renderFiles();
    if (state.sheet) html += renderSheet();
    if (state.dialog) html += renderDialog();
    app.innerHTML = html;
    bindView();
  }

  function bindView() {
    const scroller = document.getElementById('scroller');
    if (scroller) bindScroller(scroller);
    const crumbs = document.getElementById('crumbs');
    if (crumbs) crumbs.scrollLeft = crumbs.scrollWidth;
    const dlg = document.getElementById('dlg-input');
    if (dlg) {
      dlg.focus();
      if (state.dialog && state.dialog.type === 'rename') {
        const e = state.dialog.entry;
        const dot = e.folder ? -1 : e.name.lastIndexOf('.');
        try { if (dot > 0) dlg.setSelectionRange(0, dot); else dlg.select(); } catch (err) { }
      }
    }
    bindPreview();
  }

  function bindScroller(el) {
    el.scrollTop = state.scrollTop || 0;
    el.addEventListener('scroll', () => { state.scrollTop = el.scrollTop; }, { passive: true });
    let startY = null, dist = 0, lastDy = 0, edge = null;
    const pull = document.getElementById('pull');
    const resetPull = () => { if (pull) { pull.style.height = ''; pull.classList.remove('show'); } };
    const startPull = y => {
      if (el.scrollTop <= 0 && !state.loadingList && !state.selecting) { startY = y; dist = 0; lastDy = 0; }
    };
    // Returns true while the drag is consumed by the pull indicator.
    const movePull = y => {
      if (startY == null) return false;
      const dy = y - startY;
      if (dy <= 0) { startY = null; lastDy = 0; if (dist) { dist = 0; resetPull(); } return false; }
      if (el.scrollTop > 0) { dist = 0; resetPull(); return false; }
      lastDy = dy; dist = Math.min(72, dy * 0.5);
      if (pull) {
        pull.style.height = (dy > 64 ? Math.max(dist, 36) : dist) + 'px';
        pull.classList.add('show');
        pull.querySelector('span').textContent = dy > 64 ? '松开刷新' : '下拉刷新';
      }
      return true;
    };
    const endPull = () => {
      if (startY == null) return;
      const trigger = lastDy > 64;
      startY = null; lastDy = 0; dist = 0; edge = null;
      resetPull();
      if (trigger) refreshList();
    };
    el.addEventListener('touchstart', e => {
      if (e.touches.length !== 1) return;
      const t = e.touches[0];
      startPull(t.clientY);
      edge = (state.view === 'files' && t.clientX <= 24) ? { x: t.clientX, y: t.clientY } : null;
    }, { passive: true });
    el.addEventListener('touchmove', e => {
      const t = e.touches[0];
      if (edge) {
        const dx = t.clientX - edge.x, dy = t.clientY - edge.y;
        if (dx > 72 && dx > 2 * Math.abs(dy)) {
          edge = null; startY = null; lastDy = 0; dist = 0; resetPull();
          goBack();
          return;
        }
        if (Math.abs(dy) > 24 || dx < -12) edge = null;
      }
      if (movePull(t.clientY)) e.preventDefault();
    }, { passive: false });
    el.addEventListener('touchend', endPull);
    el.addEventListener('touchcancel', endPull);
    el.addEventListener('pointerdown', e => { if (e.pointerType === 'mouse' && e.button === 0) startPull(e.clientY); });
    el.addEventListener('pointermove', e => { if (e.pointerType === 'mouse') movePull(e.clientY); });
    el.addEventListener('pointerup', e => { if (e.pointerType === 'mouse') endPull(); });
    el.addEventListener('pointercancel', e => { if (e.pointerType === 'mouse') endPull(); });
  }

  function bindPreview() {
    const pv = state.preview;
    if (!pv || pv.error) return;
    if (pv.kind === 'image') {
      const img = document.getElementById('pv-img');
      if (!img) return;
      img.onload = () => { pv.loading = false; const l = app.querySelector('.pv-loading'); if (l) l.remove(); };
      img.onerror = () => {
        if (state.preview !== pv) return;
        pv.error = '无法预览这张图片（格式不受支持或文件已变化）';
        pv.loading = false;
        render();
        // the native TIFF endpoint explains failures in a 415 body; show that reason when present
        fetch(api.rawUrl(state.server.id, pv.entry.path))
          .then(r => r.status === 415 ? r.text() : '')
          .then(t => {
            if (state.preview !== pv || !t || !t.trim()) return;
            pv.error = '无法预览：' + t.trim();
            render();
          })
          .catch(() => {});
      };
    } else if (pv.kind === 'text') {
      if (pv.text != null || pv.fetching) return;
      pv.fetching = true;
      const token = ++previewToken;
      const url = api.rawUrl(state.server.id, pv.entry.path);
      fetch(url, { headers: { Range: 'bytes=0-262143' } })
        .then(r => { if (!r.ok) throw new Error('HTTP ' + r.status); return r.text(); })
        .then(text => {
          if (token !== previewToken || !state.preview) return;
          pv.fetching = false; pv.loading = false; pv.text = text; render();
        })
        .catch(err => {
          if (token !== previewToken || !state.preview) return;
          pv.fetching = false; pv.loading = false; pv.error = '无法读取文本：' + (err.message || '网络错误'); render();
        });
    } else if (pv.kind === 'video' || pv.kind === 'audio') {
      const m = document.getElementById('pv-media');
      if (m) m.onerror = () => { pv.error = '无法播放（格式不受支持或服务器不支持分段读取）'; render(); };
    }
  }

  // ---- navigation & data ----
  let listToken = 0;
  async function loadList() {
    const token = ++listToken;
    const server = state.server, path = state.path;
    state.loadingList = true; state.listError = '';
    render();
    try {
      const entries = await api.call('list', { serverId: server.id, path });
      if (token !== listToken) return;
      state.entries = entries || [];
    } catch (err) {
      if (token !== listToken) return;
      state.listError = err.message || '加载失败';
      state.entries = [];
    }
    state.loadingList = false;
    render();
  }

  async function refreshList() {
    const token = ++listToken;
    const pull = document.getElementById('pull');
    if (pull) {
      pull.style.height = '36px';
      pull.classList.add('show');
      const span = pull.querySelector('span');
      if (span) span.textContent = '正在刷新…';
    }
    try {
      const entries = await api.call('list', { serverId: state.server.id, path: state.path });
      if (token !== listToken || !state.server) return;
      state.entries = entries || []; state.listError = ''; state.loadingList = false;
      render();
      toast('已是最新');
    } catch (err) {
      if (token !== listToken || !state.server) return;
      toast(err.message || '刷新失败', 'error');
      render();
    }
  }

  async function refreshLocalInfo() {
    try {
      const info = await api.call('localInfo') || {};
      state.localInfo = { granted: !!info.granted, root: info.root || '', total: info.total || 0, free: info.free || 0 };
    } catch (e) { state.localInfo = { granted: false, root: '', total: 0, free: 0 }; }
  }
  async function openLocal() {
    await refreshLocalInfo();
    if (!state.localInfo.granted) {
      try { await api.call('localRequestAccess'); }
      catch (e) { toast(e.message || '无法请求文件访问权限', 'error'); return; }
      state.pendingLocal = true;
      render();
      toast('请允许 GridTray 访问本机文件');
      return;
    }
    state.pendingLocal = false;
    state.sheet = null;
    connectServer(LOCAL);
  }

  function connectServer(s) {
    state.server = s; state.path = ''; state.entries = []; state.scrollTop = 0;
    state.selecting = false; state.selected.clear(); state.preview = null; state.picker = null; state.sheet = null; state.dialog = null;
    state.view = 'files';
    loadList();
  }

  function enterDir(path) {
    state.path = path; state.entries = []; state.scrollTop = 0;
    state.selecting = false; state.selected.clear();
    loadList();
  }

  function openPreview(entry) {
    const k = kindOf(entry.name);
    const kind = (k === 'image' || k === 'video' || k === 'audio' || k === 'text') ? k : 'other';
    state.preview = { entry, kind, loading: kind === 'image' || kind === 'text', error: '', text: null, fetching: false };
    render();
  }

  function enterSelect(path) {
    state.selecting = true; state.selected.clear();
    if (path) state.selected.add(path);
    render();
  }
  function exitSelect() { state.selecting = false; state.selected.clear(); render(); }
  function toggleSelect(path) {
    if (state.selected.has(path)) state.selected.delete(path); else state.selected.add(path);
    if (!state.selected.size) { state.selecting = false; render(); } else render();
  }
  function onItem(path, folder) {
    if (state.selecting) { toggleSelect(path); return; }
    if (folder) { enterDir(path); return; }
    const entry = state.entries.find(e => e.path === path);
    if (!entry) return;
    const k = kindOf(entry.name);
    if (k === 'image' || k === 'video' || k === 'audio' || k === 'text') openPreview(entry);
    else toast('此格式暂不支持预览');
  }

  function leaveEditor() {
    if (state.editor && state.editor.fromFiles && state.server) state.view = 'files';
    else state.view = 'home';
    state.editor = null;
    render();
  }

  function goHome() {
    state.view = 'home'; state.server = null; state.entries = []; state.scrollTop = 0;
    state.selecting = false; state.selected.clear(); state.preview = null; state.picker = null; state.sheet = null; state.dialog = null;
    render();
    refreshLocalInfo().then(() => { if (state.view === 'home') render(); });
  }

  function goBack() {
    if (state.preview) { state.preview = null; previewToken++; render(); return true; }
    if (state.picker) { closePicker(true); return true; }
    if (state.dialog) { if (!state.dialog.busy) { state.dialog = null; render(); } return true; }
    if (state.sheet) { state.sheet = null; render(); return true; }
    if (state.view === 'editor') { leaveEditor(); return true; }
    if (state.view === 'settings') { state.view = 'home'; state.scrollTop = 0; render(); return true; }
    if (state.view === 'files') {
      if (state.selecting) { exitSelect(); return true; }
      if (state.path) { enterDir(parentPath(state.path)); return true; }
      goHome(); return true;
    }
    return false;
  }
  window.gridTrayBack = goBack;

  // ---- picker (move / copy target) ----
  let pickerToken = 0;
  function closePicker(restoreScroll) {
    const pk = state.picker;
    if (!pk) return;
    state.picker = null;
    if (restoreScroll) state.scrollTop = pk.returnScroll || 0;
    render();
  }
  async function loadPicker(path) {
    const pk = state.picker;
    if (!pk) return;
    const token = ++pickerToken;
    pk.path = path; pk.loading = true; pk.error = ''; pk.list = [];
    state.scrollTop = 0;
    render();
    try {
      const entries = await api.call('list', { serverId: state.server.id, path });
      if (token !== pickerToken || !state.picker) return;
      pk.list = (entries || []).filter(e => e.folder).sort((a, b) => a.name.localeCompare(b.name, 'zh-CN', { numeric: true, sensitivity: 'base' }));
    } catch (err) {
      if (token !== pickerToken || !state.picker) return;
      pk.error = err.message || '加载失败';
    }
    pk.loading = false;
    render();
  }
  function openPicker(mode) {
    const entries = selectedEntries();
    if (!entries.length || !state.server) return;
    state.picker = { mode, entries, path: '', list: [], loading: true, error: '', busy: false, returnScroll: state.scrollTop };
    loadPicker('');
  }
  async function confirmPicker() {
    const pk = state.picker;
    if (!pk || pk.busy) return;
    const target = pk.path;
    const ops = [];
    for (const e of pk.entries) {
      if (parentPath(e.path) === target) continue;
      if (e.folder && (target === e.path || target.startsWith(e.path + '/'))) {
        toast(pk.mode === 'move' ? '不能移动到文件夹自身内部' : '不能复制到文件夹自身内部', 'error');
        return;
      }
      ops.push({ from: e.path, to: joinPath(target, e.name) });
    }
    if (!ops.length) { toast('所选项目已在该文件夹中'); return; }
    pk.busy = true;
    const mode = pk.mode, restore = pk.returnScroll || 0;
    let done = 0, error = '';
    for (const op of ops) {
      try { await api.call(mode, { serverId: state.server.id, from: op.from, to: op.to }); done++; }
      catch (err) { error = err.message || '操作失败'; break; }
    }
    state.picker = null; state.selecting = false; state.selected.clear();
    state.scrollTop = restore;
    if (error) toast(`已${mode === 'move' ? '移动' : '复制'} ${done} 项，失败：${error}`, 'error');
    else toast(`已${mode === 'move' ? '移动' : '复制'} ${done} 项`);
    await loadList();
  }

  // ---- server form ----
  function editorParams() {
    const ed = state.editor;
    const passwordEl = document.getElementById('f-pass');
    const params = {
      baseUrl: document.getElementById('f-url').value.trim(),
      username: document.getElementById('f-user').value.trim(),
      label: document.getElementById('f-label').value.trim(),
    };
    if (ed.id) params.id = ed.id;
    if (!ed.id || passwordEl.value !== '') params.password = passwordEl.value;
    return params;
  }
  function feedback(kind, title, desc) {
    const el = document.getElementById('test-feedback');
    if (!el) return;
    el.className = 'result' + (kind === 'ok' ? ' ok' : kind === 'error' ? ' bad' : kind === 'busy' ? ' busy' : '');
    if (!kind) { el.innerHTML = ''; return; }
    if (kind === 'busy') {
      el.innerHTML = `<span class="spin">${ICON.spinner}</span><div><b>${esc(title)}</b></div>`;
      return;
    }
    el.innerHTML = (kind === 'ok' ? ICON.check : ICON.warn) + `<div><b>${esc(title)}</b>${desc ? `<span>${esc(desc)}</span>` : ''}</div>`;
  }
  function setFormBusy(busy) {
    document.querySelectorAll('#server-form .row2 .btn').forEach(b => { b.disabled = !!busy; });
  }
  function setTestBtn(busy) {
    const b = document.querySelector('#server-form [data-action="test-server"]');
    if (b) b.innerHTML = busy ? `<span class="spin">${ICON.spinner}</span>正在测试…` : '测试连接';
  }
  function setSaveBtn(busy) {
    const b = document.querySelector('#server-form button[type="submit"]');
    const ed = state.editor;
    if (!b || !ed) return;
    const label = ed.id ? '保存' : '连接并保存';
    const busyLabel = ed.id ? '正在保存…' : '正在连接…';
    b.innerHTML = busy ? `<span class="spin">${ICON.spinner}</span>${busyLabel}` : label;
  }
  function connectionError(msg) {
    if (/证书/.test(msg)) return '证书无效';
    if (/账号|密码|401/.test(msg)) return '认证失败';
    if (/无法连接|超时|网络|timed out|Connection/i.test(msg)) return '无法连接';
    return '连接失败';
  }
  function showConnectionError(err) {
    const msg = (err && err.message) || '连接失败';
    feedback('error', connectionError(msg), msg);
    if (/账号|密码|401/.test(msg)) { const pw = document.getElementById('f-pass'); if (pw) pw.focus(); }
  }
  async function testServer() {
    const ed = state.editor;
    if (!ed || ed.busy) return;
    const params = editorParams();
    if (!params.baseUrl) { feedback('error', '请填写服务器地址', ''); return; }
    ed.busy = 'test'; setFormBusy(true); setTestBtn(true); feedback('busy', '正在测试…', '');
    try {
      await api.call('serverTest', params);
      ed.busy = null; setFormBusy(false); setTestBtn(false); feedback('ok', '连接成功', '服务器可以访问');
    } catch (err) {
      ed.busy = null; setFormBusy(false); setTestBtn(false);
      showConnectionError(err);
    }
  }
  async function saveServer() {
    const ed = state.editor;
    if (!ed || ed.busy) return;
    const params = editorParams();
    if (!params.baseUrl) { feedback('error', '请填写服务器地址', ''); return; }
    ed.busy = 'save'; setFormBusy(true); setSaveBtn(true); feedback('busy', ed.id ? '正在保存…' : '正在连接…', '');
    try {
      await api.call('serverTest', params);
    } catch (err) {
      ed.busy = null; setFormBusy(false); setSaveBtn(false);
      showConnectionError(err);
      return;
    }
    try {
      const saved = await api.call('serverSave', params);
      state.servers = await api.call('serversList');
      const fromFiles = ed.fromFiles;
      state.editor = null;
      if (fromFiles && state.server) {
        state.server = saved;
        state.view = 'files';
        render();
        toast('已保存「' + saved.label + '」');
        await loadList();
      } else {
        state.view = 'home'; state.scrollTop = 0;
        render();
        toast('已保存「' + saved.label + '」');
      }
    } catch (err) {
      ed.busy = null; setFormBusy(false); setSaveBtn(false); feedback('error', '保存失败', err.message || '保存失败');
    }
  }

  // ---- dialogs ----
  async function confirmDialog() {
    const d = state.dialog;
    if (!d || d.busy) return;
    const serverId = state.server ? state.server.id : '';
    if (d.type === 'newfolder' || d.type === 'rename') {
      const input = document.getElementById('dlg-input');
      const hint = document.getElementById('dlg-hint');
      const name = input ? input.value.trim() : '';
      let bad = '';
      if (!name) bad = '请输入名称';
      else if (name === '.' || name === '..') bad = '名称无效';
      else if (/[\\/:*?"<>|]/.test(name)) bad = '名称不能包含 \\ / : * ? " < > |';
      else if (state.entries.some(e => e.name === name && !(d.type === 'rename' && e.path === d.entry.path))) bad = '同名项目已存在';
      if (bad) { if (hint) hint.textContent = bad; return; }
      if (d.type === 'rename' && name === d.entry.name) { state.dialog = null; render(); return; }
      d.busy = true;
      document.querySelectorAll('.overlay .btn').forEach(b => { b.disabled = true; });
      try {
        if (d.type === 'newfolder') await api.call('mkdir', { serverId, path: joinPath(state.path, name) });
        else { await api.call('move', { serverId, from: d.entry.path, to: joinPath(parentPath(d.entry.path), name) }); state.selecting = false; state.selected.clear(); }
        state.dialog = null;
        toast(d.type === 'newfolder' ? '已创建「' + name + '」' : '已重命名');
        await loadList();
      } catch (e) {
        d.busy = false;
        document.querySelectorAll('.overlay .btn').forEach(b => { b.disabled = false; });
        if (hint) hint.textContent = e.message || '操作失败';
      }
    } else if (d.type === 'delete') {
      const count = d.entries.length;
      d.busy = true;
      document.querySelectorAll('.overlay .btn').forEach(b => { b.disabled = true; });
      try {
        const res = await api.call('delete', { serverId, paths: d.entries.map(e => e.path) });
        const failed = (res && res.failed) || [];
        state.dialog = null; state.selecting = false; state.selected.clear();
        if (failed.length) toast(`已删除 ${count - failed.length} 项，${failed.length} 项失败：${failed[0].error}`, 'error');
        else toast(`已删除 ${count} 个项目`);
        await loadList();
      } catch (e) {
        state.dialog = null; render(); toast(e.message || '删除失败', 'error');
      }
    } else if (d.type === 'server-delete') {
      d.busy = true;
      document.querySelectorAll('.overlay .btn').forEach(b => { b.disabled = true; });
      try {
        await api.call('serverDelete', { id: d.id });
        state.servers = await api.call('serversList');
        state.dialog = null;
        if (d.fromEditor) { state.view = 'home'; state.editor = null; state.server = null; state.entries = []; }
        render();
        toast('已删除服务器');
      } catch (e) {
        state.dialog = null; render(); toast(e.message || '删除失败', 'error');
      }
    }
  }

  // ---- upload / download ----
  async function pickUpload() {
    try { await api.call('pickUpload', { serverId: state.server.id, dir: state.path }); }
    catch (e) { toast(e.message || '无法选择文件', 'error'); }
  }
  async function startDownload(paths) {
    if (!paths || !paths.length) return;
    try { await api.call('pickDownloadDir', { serverId: state.server.id, paths }); }
    catch (e) { toast(e.message || '无法选择目录', 'error'); }
  }

  // ---- actions ----
  function handleAction(action, el, e) {
    switch (action) {
      case 'add-server': openEditor(null); break;
      case 'tab-home': goHome(); break;
      case 'tab-local': openLocal(); break;
      case 'tab-settings':
        if (state.view !== 'settings') {
          state.view = 'settings'; state.server = null; state.entries = []; state.scrollTop = 0;
          state.selecting = false; state.selected.clear(); state.preview = null; state.picker = null; state.sheet = null; state.dialog = null; state.update = null;
          render();
        }
        break;
      case 'set-prerelease':
        state.prerelease = el.dataset.val === '1';
        state.update = null;
        savePrefs(); render();
        break;
      case 'check-update': checkUpdate(); break;
      case 'open-update': {
        const l = state.update && state.update.res && state.update.res.latest;
        if (l && l.url) api.call('openUrl', { url: l.url }).catch(err => toast(err.message || '无法打开浏览器', 'error'));
        break;
      }
      case 'set-layout': state.layout = el.dataset.layout === 'grid' ? 'grid' : 'list'; savePrefs(); render(); break;
      case 'open-local': openLocal(); break;
      case 'open-server': { const s = state.servers.find(x => x.id === el.dataset.id); if (s) { state.sheet = null; state.dialog = null; connectServer(s); } break; }
      case 'server-menu': state.sheet = { type: 'server', id: el.dataset.id }; render(); break;
      case 'server-sheet': state.sheet = { type: 'current' }; render(); break;
      case 'edit-current-server': state.sheet = null; if (state.server && !isLocal()) openEditor(state.server, true); break;
      case 'all-servers': goHome(); break;
      case 'edit-server': { const s = state.servers.find(x => x.id === el.dataset.id); state.sheet = null; if (s) openEditor(s); break; }
      case 'server-delete': { const s = state.servers.find(x => x.id === el.dataset.id); state.sheet = null; if (s) { state.dialog = { type: 'server-delete', id: s.id, label: s.label }; render(); } break; }
      case 'server-delete-edit': { const ed = state.editor; state.dialog = { type: 'server-delete', id: ed.id, label: ed.label || ed.baseUrl, fromEditor: true }; render(); break; }
      case 'editor-cancel': leaveEditor(); break;
      case 'toggle-pass': {
        const input = document.getElementById('f-pass'); if (!input) break;
        const show = input.type === 'password';
        input.type = show ? 'text' : 'password';
        el.innerHTML = show ? ICON.eyeOff : ICON.eye;
        el.setAttribute('aria-label', show ? '隐藏密码' : '显示密码');
        break;
      }
      case 'test-server': testServer(); break;
      case 'nav-back': goBack(); break;
      case 'crumb': enterDir(el.dataset.path); break;
      case 'refresh': if (!state.loadingList) loadList(); break;
      case 'toggle-layout': state.layout = state.layout === 'list' ? 'grid' : 'list'; savePrefs(); render(); break;
      case 'open-sort': state.sheet = { type: 'sort' }; render(); break;
      case 'sheet-close': state.sheet = null; render(); break;
      case 'set-sort': {
        const key = el.dataset.key;
        if (state.sortKey !== key) {
          state.sortKey = key;
          state.sortDir = key === 'name' ? 1 : -1;
          savePrefs(); render();
        }
        break;
      }
      case 'set-sort-dir': state.sortDir = el.dataset.dir === '1' ? 1 : -1; savePrefs(); render(); break;
      case 'cancel-select': exitSelect(); break;
      case 'select-all': {
        if (allSelected()) state.selected.clear();
        else sortedEntries().forEach(x => state.selected.add(x.path));
        state.selecting = state.selected.size > 0;
        render();
        break;
      }
      case 'open-new':
        if (isLocal()) { state.dialog = { type: 'newfolder', value: '' }; render(); }
        else { state.sheet = { type: 'new' }; render(); }
        break;
      case 'upload': if (isLocal()) break; state.sheet = null; render(); pickUpload(); break;
      case 'new-folder': state.sheet = null; state.dialog = { type: 'newfolder', value: '' }; render(); break;
      case 'batch-download': if (!isLocal()) startDownload(selectedEntries().map(e => e.path)); break;
      case 'batch-move': openPicker('move'); break;
      case 'batch-copy': openPicker('copy'); break;
      case 'batch-rename': { const sel = selectedEntries(); if (sel.length === 1) { state.dialog = { type: 'rename', entry: sel[0] }; render(); } break; }
      case 'batch-delete': { const sel = selectedEntries(); if (sel.length) { state.dialog = { type: 'delete', entries: sel }; render(); } break; }
      case 'picker-back': closePicker(true); break;
      case 'picker-crumb': if (state.picker) loadPicker(el.dataset.path); break;
      case 'picker-folder': if (state.picker) loadPicker(el.dataset.path); break;
      case 'picker-retry': if (state.picker) loadPicker(state.picker.path); break;
      case 'picker-confirm': confirmPicker(); break;
      case 'preview-close': state.preview = null; previewToken++; render(); break;
      case 'preview-download': if (state.preview && !isLocal()) startDownload([state.preview.entry.path]); break;
      case 'dialog-cancel': if (state.dialog && !state.dialog.busy) { state.dialog = null; render(); } break;
      case 'dialog-confirm': confirmDialog(); break;
      case 'overlay-close':
        if (e && e.target !== el) break;
        state.sheet = null;
        if (state.dialog && !state.dialog.busy) state.dialog = null;
        render();
        break;
    }
  }

  function openEditor(server, fromFiles) {
    state.editor = server
      ? { id: server.id, label: server.label, baseUrl: server.baseUrl, username: server.username, hasPassword: server.hasPassword, fromFiles: !!fromFiles }
      : { id: '', label: '', baseUrl: '', username: '', hasPassword: false, fromFiles: false };
    state.view = 'editor'; state.sheet = null; state.dialog = null; state.scrollTop = 0;
    render();
  }

  // ---- events ----
  let press = null, suppressClickUntil = 0;
  function cancelPress() { if (press) { clearTimeout(press.timer); press = null; } }

  app.addEventListener('click', e => {
    const actionEl = e.target.closest('[data-action]');
    if (actionEl) { handleAction(actionEl.dataset.action, actionEl, e); return; }
    const item = e.target.closest('[data-item]');
    if (item && Date.now() >= suppressClickUntil) onItem(item.dataset.path, item.dataset.folder === '1');
  });
  app.addEventListener('pointerdown', e => {
    if (state.preview || state.picker || state.selecting || state.view !== 'files' || state.loadingList) return;
    const item = e.target.closest('[data-item]');
    if (!item) return;
    const path = item.dataset.path;
    cancelPress();
    press = {
      x: e.clientX, y: e.clientY,
      timer: setTimeout(() => {
        press = null; suppressClickUntil = Date.now() + 800;
        try { if (navigator.vibrate) navigator.vibrate(12); } catch (err) { }
        enterSelect(path);
      }, 450),
    };
  });
  app.addEventListener('pointermove', e => { if (press && (Math.abs(e.clientX - press.x) > 8 || Math.abs(e.clientY - press.y) > 8)) cancelPress(); });
  app.addEventListener('pointerup', cancelPress);
  app.addEventListener('pointercancel', cancelPress);
  app.addEventListener('submit', e => {
    if (e.target && e.target.id === 'server-form') { e.preventDefault(); saveServer(); }
  });
  app.addEventListener('keydown', e => {
    if (e.key === 'Enter' && e.target && e.target.id === 'dlg-input') { e.preventDefault(); confirmDialog(); }
  });
  app.addEventListener('contextmenu', e => { if (e.target.closest('[data-item]')) e.preventDefault(); });
  app.addEventListener('error', e => {
    const t = e.target;
    if (t && t.tagName === 'IMG' && t.dataset.thumb) t.style.display = 'none';
  }, true);

  api.on('uploadProgress', p => { transfer = { kind: 'upload', name: p.name, done: p.sent, total: p.total }; renderTransfer(); });
  api.on('uploadDone', p => {
    transfer = null; renderTransfer();
    if (p.cancelled) return;
    const failed = p.failed || [];
    if (failed.length) {
      const f = failed[0];
      toast(`上传完成 ${p.uploaded} 个，失败 ${failed.length} 个${f.name ? '：' + f.name + ' ' + f.error : '：' + f.error}`, 'error');
    } else toast(`已上传 ${p.uploaded} 个文件`);
    if (state.view === 'files' && state.server && state.server.id === p.serverId && state.path === normRel(p.dir)) loadList();
  });
  api.on('downloadProgress', p => { transfer = { kind: 'download', name: p.name, done: p.done, total: p.total }; renderTransfer(); });
  api.on('downloadDone', p => {
    transfer = null; renderTransfer();
    if (p.cancelled) return;
    const failed = p.failed || [];
    if (state.selecting) { state.selecting = false; state.selected.clear(); render(); }
    if (failed.length) {
      const f = failed[0];
      toast(`已下载 ${p.saved} 个，失败 ${failed.length} 个${f.name ? '：' + f.name + ' ' + f.error : '：' + f.error}`, 'error');
    } else toast(`已下载 ${p.saved} 个文件`);
  });

  api.on('localAccess', info => {
    if (!info) return;
    state.localInfo = { granted: !!info.granted, root: info.root || state.localInfo.root || '', total: info.total || state.localInfo.total || 0, free: info.free != null ? info.free : state.localInfo.free };
    if (state.pendingLocal) {
      state.pendingLocal = false;
      if (state.localInfo.granted) { state.sheet = null; connectServer(LOCAL); return; }
      toast('未获得本机文件访问权限', 'error');
    }
    if (state.view === 'home') render();
  });

  async function init() {
    try { state.servers = await api.call('serversList'); }
    catch (e) { toast(e.message || '无法读取服务器列表', 'error'); }
    await refreshLocalInfo();
    state.view = 'home';
    render();
  }
  init();
})();
