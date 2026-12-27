const { app, BrowserWindow, ipcMain, session, dialog, shell, screen, desktopCapturer, globalShortcut } = require('electron');
const path = require('path');
const fs = require('fs');
const sources = require('./lib/sources');
const lyricsLib = require('./lib/lyrics');
const dossierLib = require('./lib/dossier');
const playlistsLib = require('./lib/playlists');
const tokenLib = require('./lib/token');
const { startStreamServer } = require('./lib/proxy');

const HEADLESS = process.env.VK_HEADLESS === '1';
let mainWin = null;
let overlayWin = null;
let streamInfo = null;
let overlayState = { enabled: false, position: null, style: { fontSize: 28, color: '#4cd7b2', nextLine: true, opacity: 0.94 } };
let lastLyricPayload = { text: '', trans: '', nextText: '', playing: false };

function loadOverlayConfig() {
  try {
    const p = path.join(app.getPath('userData'), 'overlay.json');
    if (fs.existsSync(p)) overlayState = { ...overlayState, ...JSON.parse(fs.readFileSync(p, 'utf8')) };
  } catch (e) {}
}
function saveOverlayConfig() {
  try { fs.writeFileSync(path.join(app.getPath('userData'), 'overlay.json'), JSON.stringify(overlayState), 'utf8'); } catch (e) {}
}

function createOverlayWindow() {
  if (overlayWin && !overlayWin.isDestroyed()) return overlayWin;
  const opts = {
    width: 860, height: overlayState.style && overlayState.style.nextLine !== false ? 118 : 76,
    transparent: true, frame: false, alwaysOnTop: true, skipTaskbar: true,
    resizable: true, hasShadow: false, focusable: true, show: false,
    webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false }
  };
  if (overlayState.position && Array.isArray(overlayState.position)) {
    opts.x = overlayState.position[0]; opts.y = overlayState.position[1];
  }
  overlayWin = new BrowserWindow(opts);
  overlayWin.setAlwaysOnTop(true, 'screen-saver');
  overlayWin.loadFile(path.join(__dirname, '../renderer/overlay.html'));
  overlayWin.on('moved', () => {
    if (overlayWin && !overlayWin.isDestroyed()) {
      overlayState.position = overlayWin.getPosition();
      saveOverlayConfig();
    }
  });
  overlayWin.webContents.on('did-finish-load', () => {
    overlayWin.webContents.send('overlay:style', overlayState.style);
    overlayWin.webContents.send('overlay:lyric', lastLyricPayload);
    overlayWin.setIgnoreMouseEvents(false);
  });
  return overlayWin;
}

function updateOverlayVisibility(playing) {
  if (!overlayState.enabled || !playing) {
    if (overlayWin && !overlayWin.isDestroyed()) overlayWin.hide();
    return;
  }
  const w = createOverlayWindow();
  if (!w.isVisible()) w.showInactive();
}

function registerIpc() {
  ipcMain.handle('api:search', (_e, q) => sources.searchQQ(q));
  ipcMain.handle('api:charts', () => playlistsLib.loadCharts());
  ipcMain.handle('api:importPlaylist', (_e, input) => playlistsLib.importByInput(input));
  ipcMain.handle('api:resolve', async (_e, song, opts) => {
    const r = await sources.resolvePlayUrl(song, opts || {});
    const proxyUrl = streamInfo.url + '/stream?u=' + encodeURIComponent(r.url);
    return { ...r, proxyUrl };
  });
  ipcMain.handle('api:lyric', (_e, song) => sources.fetchLyric(song));
  ipcMain.handle('api:translate', (_e, texts) => lyricsLib.translateBatch(texts));
  ipcMain.handle('api:dossier', (_e, song) => dossierLib.fetchDossier(song));
  ipcMain.handle('token:encode', (_e, name, tracks) => tokenLib.encodeToken(name, tracks));
  ipcMain.handle('token:decode', (_e, text) => tokenLib.decodeToken(text));

  ipcMain.handle('file:saveJson', async (_e, defaultName, jsonText) => {
    const r = await dialog.showSaveDialog(mainWin, { defaultPath: defaultName, filters: [{ name: 'JSON 备份', extensions: ['json'] }] });
    if (r.canceled || !r.filePath) return { ok: false };
    fs.writeFileSync(r.filePath, jsonText, 'utf8');
    return { ok: true, path: r.filePath };
  });
  ipcMain.handle('file:openJson', async () => {
    const r = await dialog.showOpenDialog(mainWin, { properties: ['openFile'], filters: [{ name: 'JSON 文件', extensions: ['json', 'txt'] }] });
    if (r.canceled || !r.filePaths.length) return { ok: false };
    return { ok: true, text: fs.readFileSync(r.filePaths[0], 'utf8'), path: r.filePaths[0] };
  });
  ipcMain.handle('file:openText', async () => {
    const r = await dialog.showOpenDialog(mainWin, { properties: ['openFile'], filters: [{ name: '文本 / 口令文件', extensions: ['txt', 'json', '*'] }] });
    if (r.canceled || !r.filePaths.length) return { ok: false };
    return { ok: true, text: fs.readFileSync(r.filePaths[0], 'utf8') };
  });

  ipcMain.handle('app:openExternal', (_e, url) => { if (/^https?:\/\//.test(url)) shell.openExternal(url); });
  ipcMain.handle('recognize:audio', async (_e, { b64, filename, mime, token }) => {
    try {
      const fd = new FormData();
      if (token) fd.append('api_token', String(token).trim());
      fd.append('return', 'timecode');
      const bytes = Buffer.from(String(b64 || ''), 'base64');
      fd.append('file', new Blob([bytes], { type: mime || 'audio/wav' }), filename || 'clip.wav');
      const resp = await fetch('https://api.audd.io/', { method: 'POST', body: fd, signal: AbortSignal.timeout(35000) });
      const text = await resp.text();
      if (resp.status === 429) return { ok: false, error: '公共识曲通道限流中，请 30 秒后重试，或在识曲窗口填入自己的 AudD Key' };
      let j = null; try { j = JSON.parse(text); } catch (e) {}
      if (!j || j.status !== 'success') {
        const em = (j && j.error && j.error.error_message) || j && j.message || ('HTTP ' + resp.status);
        return { ok: false, error: String(em) };
      }
      if (!j.result || !j.result.title) return { ok: false, error: '没匹配到这首旋律：可能是清唱/现场改编版，或环境噪音偏大，建议录满 8–10 秒再试' };
      return { ok: true, artist: j.result.artist || '', title: j.result.title, album: j.result.album || '', timecode: j.result.timecode || '' };
    } catch (e) { return { ok: false, error: e.message || '识曲请求异常' }; }
  });
  ipcMain.handle('file:saveBuffer', async (_e, defaultName, b64) => {
    try {
      const r = await dialog.showSaveDialog(mainWin || undefined, {
        defaultPath: path.join(app.getPath('downloads'), defaultName || 'ringtone.wav'),
        filters: [{ name: 'WAV 音频', extensions: ['wav'] }]
      });
      if (r.canceled || !r.filePath) return { ok: false };
      fs.writeFileSync(r.filePath, Buffer.from(String(b64 || ''), 'base64'));
      return { ok: true, path: r.filePath };
    } catch (e) { return { ok: false, error: e.message }; }
  });
  ipcMain.handle('guard:setGlobalMute', (_e, enabled) => {
    try {
      globalShortcut.unregister('CommandOrControl+Alt+M');
      if (enabled) globalShortcut.register('CommandOrControl+Alt+M', () => {
        if (mainWin && !mainWin.isDestroyed()) mainWin.webContents.send('guard:toggleMute');
      });
      return true;
    } catch (e) { return false; }
  });
  ipcMain.handle('local:pickAudio', async () => {
    const r = await dialog.showOpenDialog(mainWin, { properties: ['openFile', 'multiSelections'], filters: [{ name: '音频文件', extensions: ['mp3', 'flac', 'wav', 'm4a', 'ogg', 'aac'] }] });
    if (r.canceled || !r.filePaths.length) return [];
    return r.filePaths.map(p => {
      const base = path.basename(p, path.extname(p));
      const parts = base.split(' - ');
      return { localPath: p, title: parts.length > 1 ? parts.slice(1).join(' - ') : base, artist: parts.length > 1 ? parts[0] : '本地音乐', album: '本地音乐', cover: '', durationSec: 0 };
    });
  });
  ipcMain.handle('local:readBuffer', async (_e, filePath) => {
    const b = fs.readFileSync(filePath);
    return b.buffer.slice(b.byteOffset, b.byteOffset + b.byteLength);
  });

  // 桌面歌词窗口控制
  ipcMain.handle('overlay:enable', (_e, enabled) => {
    overlayState.enabled = !!enabled;
    saveOverlayConfig();
    if (!overlayState.enabled && overlayWin && !overlayWin.isDestroyed()) overlayWin.hide();
    else if (overlayState.enabled) updateOverlayVisibility(lastLyricPayload.playing);
    return overlayState.enabled;
  });
  ipcMain.handle('overlay:style', (_e, style) => {
    overlayState.style = { ...overlayState.style, ...style };
    saveOverlayConfig();
    if (overlayWin && !overlayWin.isDestroyed()) {
      overlayWin.webContents.send('overlay:style', overlayState.style);
      const h = overlayState.style.nextLine === false ? 76 : 118;
      overlayWin.setSize(860, h);
    }
    return overlayState.style;
  });
  ipcMain.handle('overlay:getState', () => ({ ...overlayState, playing: lastLyricPayload.playing }));
  let moveTimer = null, moveOffset = null;
  ipcMain.handle('overlay:startMove', () => {
    if (!overlayWin || overlayWin.isDestroyed()) return false;
    overlayWin.setIgnoreMouseEvents(false);
    if (moveTimer) clearInterval(moveTimer);
    const pos = overlayWin.getPosition();
    const cur = screen.getCursorScreenPoint();
    moveOffset = { x: cur.x - pos[0], y: cur.y - pos[1] };
    moveTimer = setInterval(() => {
      if (!overlayWin || overlayWin.isDestroyed()) { clearInterval(moveTimer); moveTimer = null; return; }
      const p = screen.getCursorScreenPoint();
      overlayWin.setPosition(Math.round(p.x - moveOffset.x), Math.round(p.y - moveOffset.y));
    }, 16);
    return true;
  });
  ipcMain.handle('overlay:stopMove', () => {
    if (moveTimer) { clearInterval(moveTimer); moveTimer = null; }
    if (overlayWin && !overlayWin.isDestroyed()) {
      overlayState.position = overlayWin.getPosition();
      saveOverlayConfig();
    }
    return overlayState.position;
  });
  ipcMain.handle('overlay:setIgnore', (_e, ignore) => {
    if (overlayWin && !overlayWin.isDestroyed()) overlayWin.setIgnoreMouseEvents(ignore, { forward: true });
  });
  ipcMain.handle('overlay:lyric', (_e, payload) => {
    lastLyricPayload = payload || lastLyricPayload;
    if (overlayWin && !overlayWin.isDestroyed()) overlayWin.webContents.send('overlay:lyric', lastLyricPayload);
    updateOverlayVisibility(!!lastLyricPayload.playing);
  });
}

const singleLock = app.requestSingleInstanceLock();
if (!singleLock) { app.quit(); }
else {
  app.on('second-instance', () => {
    if (mainWin) { if (mainWin.isMinimized()) mainWin.restore(); mainWin.focus(); }
  });

  // 内嵌官网 <webview> 里的新窗口/外链一律交给系统浏览器，避免弹出不带预加载的孤立窗口
  app.on('web-contents-created', (_e, contents) => {
    if (contents.getType() === 'webview') {
      contents.setWindowOpenHandler(({ url }) => {
        if (/^https?:\/\//i.test(url)) shell.openExternal(url);
        return { action: 'deny' };
      });
    }
  });

  app.whenReady().then(async () => {
  try {
    // 识曲内录：自动把屏幕共享请求交给主屏 + 系统声音 loopback，不弹选屏框
    session.defaultSession.setDisplayMediaRequestHandler((_req, callback) => {
      desktopCapturer.getSources({ types: ['screen'] }).then(sources => {
        if (sources && sources.length) callback({ video: sources[0], audio: 'loopback' });
        else callback({});
      }).catch(() => callback({}));
    });
  } catch (e) {}
    streamInfo = await startStreamServer(path.join(app.getPath('userData'), 'audio_cache'), 0);
    loadOverlayConfig();
    registerIpc();

    // 图片/直连音频请求自动补 Referer，避免 QQ/网易图床防盗链 403
    session.defaultSession.webRequest.onBeforeSendHeaders((details, cb) => {
      const u = details.url;
      if (u.startsWith('http://127.0.0.1')) { cb({}); return; }
      const h = { ...details.requestHeaders };
      if (u.includes('y.qq.com') || u.includes('gtimg.cn')) h.Referer = 'https://y.qq.com/';
      else if (u.includes('126.net') || u.includes('163.com')) h.Referer = 'https://music.163.com/';
      cb({ requestHeaders: h });
    });

    if (process.env.VK_UI_SMOKE === '1') {
      app.commandLine.appendSwitch('disable-gpu');
      const w = new BrowserWindow({
        show: false, width: 1400, height: 880,
        webPreferences: { preload: path.join(__dirname, 'preload.js'), contextIsolation: true, nodeIntegration: false, webSecurity: false, webviewTag: true }
      });
      const logs = [];
      w.webContents.on('console-message', (_ev, level, message) => {
        if (level >= 2 && !/Autofill|AudioContext was not allowed/i.test(message)) logs.push('[L' + level + '] ' + message);
      });
      w.webContents.on('render-process-gone', (_e, d) => { console.log('RENDER_GONE', JSON.stringify(d)); app.exit(3); });
      await w.loadFile(path.join(__dirname, '../renderer/index.html'));
      await new Promise(r => setTimeout(r, 1500));
      const report = await w.webContents.executeJavaScript(`(async () => {
        const sleep = ms => new Promise(r => setTimeout(r, ms));
        const out = { apis: { vk: typeof window.vk, Store: typeof window.Store, Player: typeof window.Player, App: typeof window.App }, pages: [] };
        for (const t of [0,1,2,3,4,5]) {
          App.go('home', { tab: t });
          await sleep(t === 1 ? 2600 : 1100);
          const c = document.getElementById('content');
          out.pages.push({ tab: t, title: document.getElementById('pageTitle').textContent, chars: c.innerText.length, cards: c.querySelectorAll('.card,.artistCard,.genreCard').length, rows: c.querySelectorAll('.songRow').length });
        }
        for (const n of ['local','recent','mine','report']) {
          App.go(n);
          await sleep(600);
          const c = document.getElementById('content');
          out.pages.push({ nav: n, chars: c.innerText.length, rows: c.querySelectorAll('.setRow').length });
        }
        const list = await window.vk.search('林俊杰');
        App.go('search', { q: '林俊杰', title: '搜索林俊杰', songs: list });
        await sleep(400);
        out.searchRows = document.querySelectorAll('.songRow').length;
        // 打开右侧面板歌词与档案渲染检查
        document.getElementById('lyricBtn').click(); await sleep(300);
        out.lyricPanelChars = document.getElementById('spBody').innerText.length;
        document.getElementById('archiveBtn').click(); await sleep(400);
        out.archivePanelCards = document.querySelectorAll('#spBody .arcCard').length;
        // 静音真播放测试（不发出任何声音打扰用户）
        try {
          const songs = await window.vk.search('林俊杰');
          if (songs && songs.length) {
            Player.audio.muted = true;
            Player.playList(songs.slice(0, 3), 0);
            await sleep(7000);
            out.playTest = { playing: Player.state.playing, curTime: Player.audio.currentTime, dur: Player.audio.duration, label: Player.state.label, err: Player.state.playError, lyrics: Player.state.lyrics.length };
          }
        } catch (e) { out.playTest = { error: e.message }; }
        // 新增功能冒烟：进度条节点算法、识曲入口、铃声工坊按钮
        out.newFeatures = {
          api: { recAudio: typeof window.vk.recognizeAudio, saveBuf: typeof window.vk.saveBuffer, marks: typeof window.SectionMarks, recView: typeof window.RecognizerView, ringView: typeof window.RingtoneView },
          recBtn: !!document.getElementById('recognizeBtn')
        };
        if (out.playTest && out.playTest.curTime > 0) {
          document.getElementById('moreBtn').click(); await sleep(200);
          out.newFeatures.ringtoneRow = !!document.getElementById('mRingtone');
          try {
            out.newFeatures.liveMarks = await Promise.race([
              window.SectionMarks.getMarks(window.Player.state.currentSong),
              sleep(22000).then(() => ({ timeout: true }))
            ]);
          } catch (e) { out.newFeatures.marksErr = e.message; }
          UI.closeModal();
        }
        document.getElementById('recognizeBtn').click(); await sleep(150);
        out.newFeatures.recDialogOpened = !!document.getElementById('recLoopBtn');
        UI.closeModal();
        return out;
      })()`);
      fs.writeFileSync(path.join(app.getPath('temp'), 'vk_smoke_result.json'), JSON.stringify({ report, logs }, null, 2), 'utf8');
      app.exit(0);
      return;
    }

    if (HEADLESS) {
      // 后台自检模式：不弹任何桌面窗口，打印端口后保持运行由测试脚本触发退出
      process.stdout.write('VK_READY ' + streamInfo.url + '\n');
      return;
    }

    mainWin = new BrowserWindow({
      width: 1400, height: 880, minWidth: 1080, minHeight: 700,
      backgroundColor: '#11121d', title: 'VKeys 音乐',
      autoHideMenuBar: true,
      icon: path.join(__dirname, '../../build/icon.png'),
      webPreferences: {
        preload: path.join(__dirname, 'preload.js'),
        contextIsolation: true, nodeIntegration: false, webSecurity: false,
        webviewTag: true
      }
    });
    mainWin.loadFile(path.join(__dirname, '../renderer/index.html'));
    mainWin.on('closed', () => { mainWin = null; });

    app.on('activate', () => { if (!mainWin && !HEADLESS) app.emit('ready'); });
  });
}

app.on('will-quit', () => { try { globalShortcut.unregisterAll(); } catch (e) {} });

app.on('window-all-closed', () => {
  // 桌面歌词开着时也允许随主窗关闭退出，避免残留后台进程
  app.quit();
});
