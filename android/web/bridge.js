'use strict';
(() => {
  // Native host hands the page one WebMessagePort scoped to its HTTPS origin.
  let port;
  const queue = [], listeners = new Set();
  window.chrome = window.chrome || {};
  window.chrome.webview = {
    android: true,
    postMessage(message) {
      const text = JSON.stringify(message);
      if (port) port.postMessage(text); else queue.push(text);
    },
    addEventListener(type, fn) { if (type === 'message') listeners.add(fn); },
    removeEventListener(type, fn) { if (type === 'message') listeners.delete(fn); }
  };
  window.addEventListener('message', event => {
    if (port || event.data !== 'GridTray' || event.ports.length !== 1) return;
    port = event.ports[0];
    port.onmessage = event => {
      const data = JSON.parse(event.data);
      for (const listener of listeners) listener({ data });
    };
    for (const message of queue) port.postMessage(message);
    queue.length = 0;
  });

  // Older system WebViews (API 26–30).
  if (!Element.prototype.replaceChildren) Element.prototype.replaceChildren = function (...nodes) {
    this.textContent = ''; this.append(...nodes);
  };
  if (!Array.prototype.at) Object.defineProperty(Array.prototype, 'at', {
    value: function (index) { return this[index < 0 ? this.length + index : index]; }
  });

  // Promise bridge: api.call(action, params) → response data; api.on(event, fn) → unsubscribe.
  const pending = new Map();
  const events = new Map();
  let seq = 0;
  window.chrome.webview.addEventListener('message', e => {
    const data = e.data;
    if (data.rid) {
      const p = pending.get(data.rid);
      if (!p) return;
      pending.delete(data.rid);
      if (data.ok) p.resolve(data.data); else p.reject(new Error(data.error || '操作失败'));
      return;
    }
    if (data.event) {
      const set = events.get(data.event);
      if (set) for (const fn of set) fn(data);
    }
  });
  window.api = {
    call(action, params) {
      return new Promise((resolve, reject) => {
        const rid = String(++seq);
        pending.set(rid, { resolve, reject });
        window.chrome.webview.postMessage(Object.assign({}, params || {}, { rid, action }));
      });
    },
    on(event, fn) {
      if (!events.has(event)) events.set(event, new Set());
      events.get(event).add(fn);
      return () => events.get(event).delete(fn);
    },
    rawUrl(serverId, path, dir) {
      const segs = String(path || '').split('/').filter(Boolean).map(encodeURIComponent).join('/');
      return 'https://gridtray.invalid/raw/' + encodeURIComponent(serverId) + '/' + segs + (dir ? '/' : '');
    }
  };
  window.gridTrayBack = () => false;
})();
