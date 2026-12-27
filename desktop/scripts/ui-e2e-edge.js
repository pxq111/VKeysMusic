const http = require('http');
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');

const R = path.resolve(__dirname, '../src/renderer');
const sources = require('../src/main/lib/sources');
const dossier = require('../src/main/lib/dossier');
const playlists = require('../src/main/lib/playlists');
const token = require('../src/main/lib/token');
const lyrics = require('../src/main/lib/lyrics');

const EDGE = 'C://Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe';
const mime = { '.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.png': 'image/png', '.jpg': 'image/jpeg' };

async function handleMock(action, body) {
  const b = JSON.parse(body || '{}');
  if (action === 'search') return sources.searchQQ(b.q);
  if (action === 'charts') return playlists.loadCharts();
  if (action === 'lyric') return sources.fetchLyric(b.song);
  if (action === 'dossier') return dossier.fetchDossier(b.song);
  if (action === 'translate') return lyrics.translateBatch(b.texts);
  if (action === 'encodeToken') return token.encodeToken(b.name, b.tracks);
  if (action === 'decodeToken') return token.decodeToken(b.text);
  if (action === 'resolve') { const r = await sources.resolvePlayUrl(b.song, b.opts); return { ...r, proxyUrl: 'http://127.0.0.1:1/stream' }; }
  if (action === 'importPlaylist') return playlists.importByInput(b.input);
  return {};
}

const MOCK_BRIDGE = `
window.vk = (function(){
  async function call(action, payload) {
    const r = await fetch('/__api_' + action, { method: 'POST', body: JSON.stringify(payload || {}), headers: {'Content-Type':'application/json'} });
    const j = await r.json();
    if (j && j.__error) throw new Error(j.__error);
    return j;
  }
  return {
    search: q => call('search', { q }),
    charts: () => call('charts'),
    importPlaylist: input => call('importPlaylist', { input }),
    resolve: (song, opts) => call('resolve', { song, opts }),
    lyric: song => call('lyric', { song }),
    translate: texts => call('translate', { texts }),
    dossier: song => call('dossier', { song }),
    encodeToken: (name, tracks) => call('encodeToken', { name, tracks }),
    decodeToken: text => call('decodeToken', { text }),
    saveJsonFile: async () => ({ ok: true }), openJsonFile: async () => ({ ok: false }), openTextFile: async () => ({ ok: false }),
    pickLocalAudio: async () => [], readLocalBuffer: async () => new ArrayBuffer(0), openExternal: () => {},
    overlay: {
      enable: async () => true, setStyle: async (s) => s, getState: async () => ({}), setIgnore: () => {}, sendLyric: () => {},
      onLyric: () => () => {}, onStyle: () => () => {}
    }
  };
})();
`;

const SMOKE_SCRIPT = `
window.addEventListener('load', () => {
  (async () => {
    const sleep = ms => new Promise(r => setTimeout(r, ms));
    await sleep(300);
    const errors = window.__testErrors || [];
    const out = { errors, pages: [] };
    try {
      for (const t of [0,1,2,3,4,5]) {
        App.go('home', { tab: t });
        await sleep(t === 1 ? 2800 : 900);
        const c = document.getElementById('content');
        out.pages.push({ tab: t, title: document.getElementById('pageTitle').textContent, cards: c.querySelectorAll('.card,.artistCard,.genreCard').length, rows: c.querySelectorAll('.songRow').length, textLen: c.innerText.length });
      }
      for (const n of ['local','recent','mine','report']) {
        App.go(n); await sleep(400);
        const c = document.getElementById('content');
        out.pages.push({ nav: n, textLen: c.innerText.length, setRows: c.querySelectorAll('.setRow').length });
      }
      // real search
      const s = await window.vk.search('林俊杰');
      App.go('search', { q: '林俊杰', title: '搜索 林俊杰', songs: s });
      await sleep(300);
      out.searchRows = document.querySelectorAll('.songRow').length;
      // open a real playlist detail with filter and share dialog
      const pl = Store.createPlaylist('E2E测试歌单', s.slice(0, 10));
      App.openPlaylistById(pl.id);
      await sleep(300);
      out.plRowsBefore = document.querySelectorAll('.songRow').length;
      const filterInput = document.querySelector('.filterBar input');
      filterInput.value = s[0].title.slice(0, 2);
      filterInput.dispatchEvent(new Event('input'));
      out.plRowsAfterFilter = document.querySelectorAll('.songRow').length;
      document.getElementById('plShare').click();
      await sleep(500);
      out.shareModalChars = (document.getElementById('modalCard').innerText || '').length;
      UI.closeModal();
      // side panels
      document.getElementById('lyricBtn').click(); await sleep(300);
      document.getElementById('archiveBtn').click(); await sleep(300);
      out.arcCards = document.querySelectorAll('#spBody .arcCard').length;
    } catch (e) {
      out.fatal = e.message + '\\n' + (e.stack || '');
    }
    out.errors = (window.__testErrors || []).concat(out.errors || []);
    await fetch('/__done', { method: 'POST', body: JSON.stringify(out) });
  })();
});
window.__testErrors = [];
window.addEventListener('error', e => { (window.__testErrors = window.__testErrors || []).push(String(e.message || e)); });
`;

let doneResolve = null;
const donePromise = new Promise(r => doneResolve = r);
let reportBody = null;

const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, 'http://127.0.0.1');
  if (u.pathname.startsWith('/__api_')) {
    let body = '';
    req.on('data', c => body += c);
    req.on('end', async () => {
      try {
        const r = await handleMock(u.pathname.slice('/__api_'.length), body);
        res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify(r));
      } catch (e) { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end(JSON.stringify({ __error: e.message })); }
    });
    return;
  }
  if (u.pathname === '/__done' && req.method === 'POST') {
    let body = '';
    req.on('data', c => body += c);
    req.on('end', () => { reportBody = body; res.writeHead(200); res.end('ok'); doneResolve(); });
    return;
  }
  if (u.pathname === '/test-harness.html') {
    let html = fs.readFileSync(path.join(R, 'index.html'), 'utf8');
    html = html.replace('</head>', `<script>${MOCK_BRIDGE}</script></head>`)
      .replace('src="../../build/icon.png"', 'src="assets/logo.png"')
      .replace('</body>', `<script>${SMOKE_SCRIPT}</script></body>`);
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' }); res.end(html);
    return;
  }
  const p = path.normalize(path.join(R, u.pathname));
  if (!p.startsWith(R) || !fs.existsSync(p) || fs.statSync(p).isDirectory()) { res.writeHead(404); res.end(); return; }
  res.writeHead(200, { 'Content-Type': mime[path.extname(p)] || 'application/octet-stream' });
  fs.createReadStream(p).pipe(res);
});

server.listen(0, '127.0.0.1', () => {
  const port = server.address().port;
  const userDir = fs.mkdtempSync(path.join(require('os').tmpdir(), 'vk_edge_'));
  const child = spawn(EDGE, [
    '--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
    '--disable-extensions', '--mute-audio', `--user-data-dir=${userDir}`,
    `http://127.0.0.1:${port}/test-harness.html`
  ], { stdio: 'ignore' });

  const timer = setTimeout(() => { try { child.kill('SIGKILL'); } catch (e) {} doneResolve(); }, 60000);
  donePromise.then(() => {
    clearTimeout(timer);
    try { child.kill('SIGKILL'); } catch (e) {}
    server.close();
    if (reportBody) {
      const j = JSON.parse(reportBody);
      console.log(JSON.stringify(j, null, 1));
      const pass = !j.fatal && (!j.errors || j.errors.length === 0) && j.searchRows > 0;
      process.exit(pass ? 0 : 1);
    } else { console.log('NO_REPORT_TIMEOUT'); process.exit(2); }
  });
});
