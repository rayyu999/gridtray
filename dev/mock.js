'use strict';
// Browser mock of the native bridge for developing the Web UI without a device.
// Injected by dev/serve.js right before app.js; overrides window.api.
(() => {
  const now = Date.now();
  const wait = (ms, value) => new Promise((res, rej) => setTimeout(() => (value instanceof Error ? rej(value) : res(value)), ms));
  const listeners = new Map();
  const emit = (event, data) => {
    const set = listeners.get(event);
    if (set) for (const fn of set) fn(Object.assign({ event }, data));
  };

  let servers = [
    { id: 's1', label: '家庭 NAS', baseUrl: 'https://nas.example.com/dav', username: 'me', hasPassword: true, type: 'webdav' },
    { id: 's2', label: '共享', baseUrl: 'smb://192.168.1.10/share', username: 'me', hasPassword: true, type: 'smb' },
  ];
  let tree = {
    '': [
      { name: '照片', folder: true, mtime: now - 86400000 * 3 },
      { name: '文档', folder: true, mtime: now - 86400000 * 8 },
      { name: '下载', folder: true, mtime: now - 3600000 },
      { name: 'README.md', folder: false, size: 1842, mtime: now - 7200000 },
      { name: '周末徒步.mp4', folder: false, size: 834_000_000, mtime: now - 86400000 },
      { name: '语音备忘.m4a', folder: false, size: 2_340_000, mtime: now - 86400000 * 2 },
      { name: '备份.tar.gz', folder: false, size: 1_234_000_000, mtime: now - 86400000 * 5 },
      { name: 'notes.txt', folder: false, size: 512, mtime: now - 100000 },
    ],
    '照片': [
      { name: '2024-东京', folder: true, mtime: now - 86400000 * 10 },
      ...['IMG_2041.HEIC', 'IMG_2042.JPG', 'IMG_2050.jpg', 'IMG_2051.png', 'IMG_2060.webp', 'IMG_2061.jpg', 'IMG_2070.jpg', 'IMG_2071.jpg', 'IMG_2080.jpg', 'IMG_2081.jpg', 'IMG_2090.jpg', 'IMG_2091.jpg'].map((name, i) => ({
        name, folder: false, size: 3_200_000 + i * 180_000, mtime: now - 86400000 * (i + 1),
      })),
    ],
    '照片/2024-东京': [
      { name: 'DSC_0001.jpg', folder: false, size: 5_100_000, mtime: now - 86400000 * 30 },
      { name: 'DSC_0002.jpg', folder: false, size: 4_800_000, mtime: now - 86400000 * 30 },
    ],
    '文档': [
      { name: '合同.pdf', folder: false, size: 420_000, mtime: now - 86400000 * 12 },
      { name: '笔记.md', folder: false, size: 9_200, mtime: now - 86400000 * 4 },
      { name: 'config.json', folder: false, size: 3_100, mtime: now - 86400000 * 4 },
    ],
    '下载': [],
  };
  let newId = 3;

  const entriesAt = path => {
    const p = String(path || '').replace(/^\/+|\/+$/g, '');
    if (!tree[p]) throw new Error('WebDAV 目录或文件不存在');
    return tree[p].map(e => Object.assign({ path: p ? p + '/' + e.name : e.name, etag: 'etag-' + e.name, size: e.folder ? 0 : e.size }, e));
  };
  const parentOf = p => { const i = p.lastIndexOf('/'); return i < 0 ? '' : p.slice(0, i); };
  const nameOf = p => p.slice(p.lastIndexOf('/') + 1);

  const hue = name => { let h = 0; for (const c of name) h = (h * 31 + c.charCodeAt(0)) % 360; return h; };
  const svg = (name, w, h) => 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}">` +
    `<defs><linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="hsl(${hue(name)},62%,72%)"/><stop offset="1" stop-color="hsl(${(hue(name) + 60) % 360},55%,42%)"/></linearGradient></defs>` +
    `<rect width="${w}" height="${h}" fill="url(#g)"/><text x="50%" y="53%" font-family="sans-serif" font-size="${Math.round(Math.min(w, h) / 9)}" fill="rgba(255,255,255,.9)" text-anchor="middle">${name}</text></svg>`);
  const textBody = path => {
    if (nameOf(path) === 'README.md') return '# GridTray\n\n这是浏览器 mock 数据。\n\n- 支持列表 / 网格视图\n- 长按多选\n- 点击文件预览\n';
    if (nameOf(path) === 'notes.txt') return '购物清单\n1. 牛奶\n2. 面包\n3. 咖啡豆\n';
    return '{\n  "name": "gridtray",\n  "mock": true,\n  "items": [1, 2, 3]\n}\n';
  };

  window.api = {
    async call(action, params = {}) {
      await wait(120 + Math.random() * 120);
      switch (action) {
        case 'serversList': return servers.slice();
        case 'localInfo': return { granted: true, root: '/storage/emulated/0', total: 137438953472, free: 50163884032 };
        case 'localRequestAccess': return { granted: true, root: '/storage/emulated/0', total: 137438953472, free: 50163884032 };
        case 'lanScan': return [
          { host: '192.168.1.10', name: 'NAS', shares: [{ name: 'media', remark: '家庭影音' }, { name: 'backup', remark: '' }] },
          { host: '192.168.1.20', name: 'DESKTOP-PC', shares: [] },
        ];
        case 'serverTest':
          if (/fail|bad/i.test(params.baseUrl || '')) throw new Error(params.type === 'smb' ? '无法连接局域网共享：连接被拒绝' : '无法连接 WebDAV 服务器：连接被拒绝');
          if (params.username === 'bad' || params.password === 'wrong') throw new Error((params.type === 'smb' ? 'SMB ' : 'WebDAV ') + '账号或密码错误，请检查凭据');
          if (params.type === 'smb' && !/^(smb:\/\/|\\\\)/i.test(params.baseUrl || '')) throw new Error('SMB 地址格式不正确，应类似 smb://主机/共享名');
          return { ok: true };
        case 'serverSave': {
          const id = params.id || ('s' + newId++);
          const type = params.type || 'webdav';
          const label = (params.label || '').trim() || (type === 'smb' ? (String(params.baseUrl || '').replace(/^smb:\/\/[^/]+\//i, '').split('/')[0] || 'SMB') : new URL(/^https?:/.test(params.baseUrl) ? params.baseUrl : 'https://' + params.baseUrl).host);
          const row = { id, label, baseUrl: params.baseUrl, username: params.username || '', type, hasPassword: params.password !== undefined ? !!params.password : !!(servers.find(s => s.id === id) || {}).hasPassword };
          const i = servers.findIndex(s => s.id === id);
          if (i >= 0) servers[i] = row; else servers.push(row);
          return row;
        }
        case 'serverDelete': servers = servers.filter(s => s.id !== params.id); return {};
        case 'checkUpdate': {
          const latest = params.includePrerelease
            ? { version: 'v0.1.0-alpha.9', name: '预发布示例', url: 'https://github.com/rayyu999/gridtray/releases', prerelease: true, publishedAt: '' }
            : { version: 'v0.1.0', name: '正式版示例', url: 'https://github.com/rayyu999/gridtray/releases', prerelease: false, publishedAt: '' };
          return { current: '0.1.0-alpha.8', updateAvailable: true, latest };
        }
        case 'downloadUpdate': {
          const total = 2350000;
          for (let done = 0; done <= total; done += Math.round(total / 8)) {
            emit('updateProgress', { done: Math.min(done, total), total });
            await wait(140);
          }
          return { version: params.version };
        }
        case 'openUrl': return {};
        case 'list': return entriesAt(params.path);
        case 'mkdir': {
          const list = tree[String(params.path).replace(/^\/+|\/+$/g, '').split('/').slice(0, -1).join('/')] || tree[''];
          const p = String(params.path);
          if (!tree[p]) tree[p] = [];
          list.push({ name: nameOf(p), folder: true, mtime: Date.now() });
          return {};
        }
        case 'move': {
          const from = params.from, to = params.to;
          const p = parentOf(from), tp = parentOf(to);
          if (!tree[p] || !tree[tp]) throw new Error('目标位置冲突或父目录不存在');
          if (tree[tp].some(e => e.name === nameOf(to))) throw new Error('目标位置已有同名文件，未覆盖');
          const i = tree[p].findIndex(e => e.name === nameOf(from));
          if (i < 0) throw new Error('WebDAV 目录或文件不存在');
          const [e] = tree[p].splice(i, 1);
          e.name = nameOf(to);
          tree[tp].push(e);
          if (tree[from]) { tree[to] = tree[from]; delete tree[from]; }
          return {};
        }
        case 'copy': {
          const p = parentOf(params.from), tp = parentOf(params.to);
          if (!tree[p] || !tree[tp]) throw new Error('目标位置冲突或父目录不存在');
          if (tree[tp].some(e => e.name === nameOf(params.to))) throw new Error('目标位置已有同名文件，未覆盖');
          const src = tree[p].find(e => e.name === nameOf(params.from));
          if (!src) throw new Error('WebDAV 目录或文件不存在');
          tree[tp].push(Object.assign({}, src, { name: nameOf(params.to), mtime: Date.now() }));
          if (tree[params.from]) tree[params.to] = JSON.parse(JSON.stringify(tree[params.from]));
          return {};
        }
        case 'delete': {
          const failed = [];
          for (const path of params.paths) {
            const p = parentOf(path), list = tree[p];
            if (!list) { failed.push({ path, error: 'WebDAV 目录或文件不存在' }); continue; }
            const i = list.findIndex(e => e.name === nameOf(path));
            if (i < 0) { failed.push({ path, error: 'WebDAV 目录或文件不存在' }); continue; }
            list.splice(i, 1);
            delete tree[path];
          }
          return { failed };
        }
        case 'pickUpload': {
          const names = ['设计稿.png', '报告 终版.pdf', '音频.MP3', 'a-very-long-file-name-for-testing-wrapping-behaviour.zip'];
          let sent = 0, total = names.length;
          const dir = params.dir || '';
          const upload = async () => {
            for (const name of names) {
              const size = 1_500_000 + Math.random() * 4_000_000;
              for (let done = 0; done < size; done += size / 6) {
                await wait(90);
                emit('uploadProgress', { name, sent: Math.min(size, done + size / 6), total: size });
              }
              const list = tree[dir] || (tree[dir] = []);
              list.push({ name, folder: false, size, mtime: Date.now() });
              sent++;
            }
            emit('uploadDone', { uploaded: sent, failed: [], dir, serverId: params.serverId });
          };
          upload();
          return { picking: true };
        }
        case 'pickDownloadDir': {
          const paths = params.paths || [];
          const download = async () => {
            let saved = 0;
            for (const path of paths) {
              const name = nameOf(path);
              const size = 2_000_000 + Math.random() * 3_000_000;
              for (let done = 0; done < size; done += size / 5) {
                await wait(100);
                emit('downloadProgress', { name, done: Math.min(size, done + size / 5), total: size });
              }
              saved++;
            }
            emit('downloadDone', { saved, failed: [] });
          };
          download();
          return { picking: true };
        }
        default: throw new Error('未知操作：' + action);
      }
    },
    on(event, fn) {
      if (!listeners.has(event)) listeners.set(event, new Set());
      listeners.get(event).add(fn);
      return () => listeners.get(event).delete(fn);
    },
    rawUrl(serverId, path, dir) {
      const name = nameOf(String(path || '').replace(/\/+$/, ''));
      if (dir) return 'about:blank';
      if (/\.(jpe?g|png|webp|gif|bmp|heic)$/i.test(name)) return svg(name, 1200, 900);
      if (/\.(txt|md|json|log|csv|xml|js|css|html|srt)$/i.test(name)) return 'data:text/plain;charset=utf-8,' + encodeURIComponent(textBody(path));
      return 'about:blank';
    }
  };
})();
