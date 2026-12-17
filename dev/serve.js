'use strict';
// Tiny static server for developing the WebView UI in a desktop browser:
//   node dev/serve.js [port]   →  http://localhost:5173
// Serves android/web/* and injects dev/mock.js before app.js.
const http = require('http');
const fs = require('fs');
const path = require('path');

const webDir = path.join(__dirname, '..', 'android', 'web');
const types = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.svg': 'image/svg+xml' };
const port = Number(process.argv[2]) || 5173;

http.createServer((req, res) => {
  const url = new URL(req.url, 'http://localhost');
  let file = url.pathname === '/' ? 'index.html' : decodeURIComponent(url.pathname.slice(1));
  if (file === '__mock__.js') {
    res.writeHead(200, { 'Content-Type': types['.js'] });
    return res.end(fs.readFileSync(path.join(__dirname, 'mock.js')));
  }
  const full = path.join(webDir, file);
  if (!full.startsWith(webDir) || !fs.existsSync(full) || !fs.statSync(full).isFile()) {
    res.writeHead(404); return res.end('Not found');
  }
  let body = fs.readFileSync(full);
  if (file === 'index.html') {
    body = body.toString('utf8').replace('<script src="app.js"></script>', '<script src="__mock__.js"></script>\n<script src="app.js"></script>');
  }
  res.writeHead(200, { 'Content-Type': types[path.extname(full)] || 'application/octet-stream', 'Cache-Control': 'no-store' });
  res.end(body);
}).listen(port, () => console.log('http://localhost:' + port));
