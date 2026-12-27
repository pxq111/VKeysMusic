window.UI = (function () {
  const mask = document.getElementById('modalMask');
  const card = document.getElementById('modalCard');
  const toastBox = document.getElementById('toastBox');
  function modal(html) { card.innerHTML = html; mask.classList.remove('hidden'); }
  function closeModal() { mask.classList.add('hidden'); card.innerHTML = ''; }
  mask.addEventListener('click', (e) => { if (e.target === mask) closeModal(); });
  function toast(msg) {
    const t = document.createElement('div'); t.className = 'toast'; t.textContent = msg;
    toastBox.appendChild(t);
    setTimeout(() => { t.style.opacity = '0'; t.style.transition = 'opacity 0.3s'; setTimeout(() => t.remove(), 320); }, 2800);
  }
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }
  function fmt(sec) { sec = Math.max(0, Math.floor(sec || 0)); return Math.floor(sec / 60) + ':' + String(sec % 60).padStart(2, '0'); }
  return { modal, closeModal, toast, esc, fmt };
})();

window.App = (function () {
  const { esc, fmt } = window.Views;
  let history = [];
  const route = { name: 'home', params: { tab: 0 } };
  let currentPlaylistInfo = null;
  let spMode = 'lyric';
  let spOpen = false;
  let lastSideKey = '';

  function setTitle(t) { document.getElementById('pageTitle').textContent = t; }

  function go(name, params = {}, pushHistory = true) {
    if (pushHistory && (route.name !== name || JSON.stringify(route.params) !== JSON.stringify(params))) {
      history.push({ name: route.name, params: Object.assign({}, route.params) });
      if (history.length > 40) history.shift();
    }
    route.name = name; route.params = params;
    renderRoute();
  }
  function refresh() { renderRoute(false); }
  function goHome() { go('home', { tab: 0 }); }

  function renderRoute() {
    const c = document.getElementById('content');
    c.style.padding = ''; c.style.overflow = ''; c.style.display = '';
    const nav = route.name === 'search' || route.name === 'artist' || route.name === 'playlist' || route.name === 'report' ? route.params.navFrom || 'home' : route.name;
    document.querySelectorAll('.navItem').forEach(b => b.classList.toggle('active', b.dataset.nav === nav));

    if (route.name === 'website') { setTitle('官方网站'); renderWebsite(c); }
    else if (route.name === 'home') { setTitle('首页'); window.Pages.renderHome(c, route.params.tab || 0); }
    else if (route.name === 'local') { setTitle('本地音乐'); window.Pages.renderLocal(c); }
    else if (route.name === 'recent') { setTitle('最近播放'); window.Pages.renderRecent(c); }
    else if (route.name === 'mine') { setTitle('我的'); window.Pages.renderMine(c); }
    else if (route.name === 'report') { setTitle('听歌报告'); window.ReportView.render(c); }
    else if (route.name === 'search') {
      setTitle(route.params.title || '搜索');
      renderSongPage(c, { title: route.params.title || route.params.q || '搜索结果', songs: route.params.songs || [], sub: `关键词「${route.params.q || ''}」` });
    } else if (route.name === 'artist') {
      setTitle('歌手 · ' + (route.params.artist || ''));
      renderSongPage(c, { title: route.params.artist, songs: route.params.songs || [], sub: '歌手热门歌曲 · 点击播放', isArtist: true, artistName: route.params.artist });
    } else if (route.name === 'playlist') {
      setTitle(currentPlaylistInfo ? currentPlaylistInfo.name : '歌单');
      c.innerHTML = '';
      if (currentPlaylistInfo) window.Views.renderPlaylistDetail(c, currentPlaylistInfo);
    }
  }

  function renderWebsite(c) {
    c.style.padding = '0';
    c.style.overflow = 'hidden';
    c.style.display = 'flex';
    c.style.flexDirection = 'column';
    c.innerHTML = `<div style="display:flex;align-items:center;gap:8px;padding:10px 18px;border-bottom:1px solid var(--border,rgba(128,128,128,0.18));flex-shrink:0">
      <span style="font-size:13px;font-weight:600;color:var(--accent)">vkeys-music.pages.dev</span>
      <span style="font-size:12px;color:var(--sub);flex:1">功能介绍 · 更新日志 · 常见问题 · 多镜像下载</span>
      <button class="btnSec" id="wvBack" style="padding:5px 12px;font-size:12px">后退</button>
      <button class="btnSec" id="wvReload" style="padding:5px 12px;font-size:12px">刷新</button>
      <button class="btnPri" id="wvExternal" style="padding:5px 12px;font-size:12px">在浏览器打开</button>
    </div>
    <webview id="vkWebview" src="https://vkeys-music.pages.dev/" style="flex:1;width:100%;min-height:0;border:0;background:#fff"></webview>`;
    const wv = document.getElementById('vkWebview');
    document.getElementById('wvBack').onclick = () => { try { if (wv.canGoBack()) wv.goBack(); } catch (e) {} };
    document.getElementById('wvReload').onclick = () => { try { wv.reload(); } catch (e) {} };
    document.getElementById('wvExternal').onclick = () => window.vk.openExternal('https://vkeys-music.pages.dev/');
  }

  function renderSongPage(c, info) {
    c.innerHTML = '';
    const banner = document.createElement('div'); banner.className = 'plBanner';
    const cover = info.isArtist ? ((window.VK_ARTISTS.find(a => a.name === info.artistName) || {}).local || (info.songs[0] && info.songs[0].cover) || '') : (info.songs[0] && info.songs[0].cover) || '';
    banner.innerHTML = `<img class="plCover" src="${esc(cover)}" style="${info.isArtist ? 'border-radius:50%' : ''}" />
      <div class="plInfo"><div class="plName">${esc(info.title)}</div><div class="plMeta">${esc(info.sub)} · 共 ${info.songs.length} 首可播候选</div>
      <div class="btnRow"><button class="btnPri" id="rpPlayAll">▶ 播放全部</button><button class="btnSec" id="rpSavePl">存为本地歌单</button></div></div>`;
    c.appendChild(banner);
    c.appendChild(window.Views.songTable(info.songs, { queue: info.songs }));
    banner.querySelector('#rpPlayAll').onclick = () => window.Player.playList(info.songs, 0);
    banner.querySelector('#rpSavePl').onclick = () => { const pl = Store.createPlaylist(info.title, info.songs); UI.toast('已保存为歌单「' + pl.name + '」'); };
  }

  async function doSearch(q) {
    q = String(q || '').trim();
    if (!q) { UI.toast('先输入想搜索的歌名或歌手'); return; }
    const c = document.getElementById('content');
    go('search', { q, title: '搜索「' + q + '」', songs: [] });
    document.getElementById('content').innerHTML = '<div class="emptyBox">正在全网搜索「' + esc(q) + '」…</div>';
    try {
      const list = await window.vk.search(q);
      if (!list.length) { document.getElementById('content').innerHTML = '<div class="emptyBox">没有找到相关歌曲，换个关键词试试</div>'; return; }
      route.params.songs = list;
      setTitle('搜索「' + q + '」 · ' + list.length + ' 首');
      renderRoute();
    } catch (e) { document.getElementById('content').innerHTML = '<div class="emptyBox">搜索失败：' + esc(e.message || '网络异常') + '</div>'; }
  }

  async function openSearchPlaylist(title, kw) {
    UI.toast('正在加载「' + title + '」歌单…');
    try {
      const songs = await window.vk.search(kw || title);
      openPlaylistInfo({ key: 'scene_' + kw, name: title, cover: (songs[0] && songs[0].cover) || '', songs, sub: '关键词「' + kw + '」精选' });
    } catch (e) { UI.toast('歌单加载失败，请检查网络'); }
  }

  function openPlaylistInfo(info) {
    currentPlaylistInfo = info;
    go('playlist', { navFrom: route.name === 'playlist' ? 'home' : route.name });
  }
  function openPlaylistById(id) {
    const pl = Store.findPlaylist(id);
    if (!pl) { UI.toast('歌单不存在'); return; }
    openPlaylistInfo({ customPlId: pl.id, key: pl.id, name: pl.name, cover: pl.cover, songs: pl.songs, sub: '本地歌单' });
  }
  async function openArtist(name) {
    name = String(name || '').trim();
    if (!name) return;
    openArtistLoading(name);
    try {
      const all = await window.vk.search(name);
      const own = all.filter(s => (s.artist || '').includes(name));
      const list = own.length >= 8 ? own : all;
      go('artist', { artist: name, songs: list, q: name });
      renderRoute();
    } catch (e) { UI.toast('歌手歌曲加载失败'); }
  }
  function openArtistLoading(name) {
    go('artist', { artist: name, songs: [], q: name });
    document.getElementById('content').innerHTML = '<div class="emptyBox">正在拉取「' + esc(name) + '」的热门歌曲…</div>';
  }

  function addSongToPlaylistDialog(song) {
    const pls = Store.playlists();
    UI.modal(`<div class="mTitle">把「${esc(song.title)}」加入歌单</div>
      <div class="mSub">${esc(song.artist)}</div>
      <div id="aplList" style="max-height:260px;overflow-y:auto;margin-bottom:12px"></div>
      <input class="mInput" id="newPlForSong" placeholder="或输入新歌单名称，回车立即创建并加入" />
      <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">取消</button></div>`);
    const box = document.getElementById('aplList');
    if (!pls.length) box.innerHTML = '<div class="muted" style="font-size:12px;padding:8px 0">还没有自建歌单，在下面输入名字新建一个吧。</div>';
    pls.forEach(p => {
      const r = document.createElement('button'); r.className = 'mRow'; r.textContent = p.name + '（' + p.songs.length + ' 首）';
      r.onclick = () => { Store.addToPlaylist(p.id, song); UI.closeModal(); UI.toast('已加入「' + p.name + '」'); if (route.name === 'home' && route.params.tab === 2) refresh(); };
      box.appendChild(r);
    });
    const inp = document.getElementById('newPlForSong');
    inp.onkeydown = (e) => {
      if (e.key === 'Enter' && inp.value.trim()) {
        const p = Store.createPlaylist(inp.value.trim(), [song]); UI.closeModal(); UI.toast('已创建并加入「' + p.name + '」');
      }
    };
  }

  function confirmBox(title, msg, onOk) {
    UI.modal(`<div class="mTitle">${esc(title)}</div><div class="mSub">${esc(msg)}</div>
      <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">取消</button><button class="btnDanger" id="cfOk">确定</button></div>`);
    document.getElementById('cfOk').onclick = () => onOk();
  }

  // 导入：外部链接 / VKS1 口令 / 新建歌单 三合一
  function importEntryDialog(mode = 'import') {
    let tab = mode === 'create' ? 'create' : (mode === 'token' ? 'token' : 'link');
    function draw() {
      const desc = tab === 'link' ? '粘贴 QQ 歌单、网易云歌单或 B 站公开收藏夹链接。公开歌单免登录直接解析。'
        : tab === 'token' ? '粘贴好友发来的 VKS1: 分享口令（与 VKeys 手机版互通，带换行也能识别）。'
        : '创建一个保存在本机的歌单，之后可以点歌曲行尾「＋」往里面加歌。';
      UI.modal(`<div class="mTitle">歌单导入与新建</div>
        <div class="tabsRow" style="margin-bottom:12px">
          <button class="tabChip ${tab === 'link' ? 'active' : ''}" id="itLink">外部歌单链接</button>
          <button class="tabChip ${tab === 'token' ? 'active' : ''}" id="itTok">粘贴 VKS1 口令</button>
          <button class="tabChip ${tab === 'create' ? 'active' : ''}" id="itNew">新建本地歌单</button>
        </div>
        <div class="mSub">${desc}</div>
        ${tab === 'create'
          ? '<input class="mInput" id="impInput" placeholder="歌单名称，例如：通勤路上" />'
          : `<textarea class="mInput" id="impInput" style="height:120px;font-family:sans-serif" placeholder="${tab === 'link' ? 'https://y.qq.com/n/ryqq/playlist/... 或 https://music.163.com/playlist?id=...' : 'VKS1:...'}"></textarea>
             <button class="btnSec" id="impFileBtn" style="height:30px;font-size:12px;margin-bottom:10px">从 txt 文件读取口令</button>`}
        <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">取消</button><button class="btnPri" id="impGo">${tab === 'create' ? '创建' : '立即导入'}</button></div>`);
      document.getElementById('itLink').onclick = () => { tab = 'link'; draw(); };
      document.getElementById('itTok').onclick = () => { tab = 'token'; draw(); };
      document.getElementById('itNew').onclick = () => { tab = 'create'; draw(); };
      const fb = document.getElementById('impFileBtn');
      if (fb) fb.onclick = async () => {
        const r = await window.vk.openTextFile();
        if (r.ok) document.getElementById('impInput').value = r.text.trim();
      };
      document.getElementById('impGo').onclick = async () => {
        const val = document.getElementById('impInput').value.trim();
        if (!val) { UI.toast('请先输入内容'); return; }
        if (tab === 'create') {
          const p = Store.createPlaylist(val);
          UI.closeModal(); UI.toast('已创建歌单「' + p.name + '」'); go('home', { tab: 2 });
        } else if (tab === 'token') {
          await importTokenString(val);
        } else {
          UI.modal('<div class="mTitle">正在解析歌单链接…</div><div class="mSub">正在从平台拉取曲目列表，公开大歌单可能需要 3–10 秒。</div>');
          try {
            const res = await window.vk.importPlaylist(val);
            if (!res.songs || !res.songs.length) throw new Error('歌单里没有可播放曲目');
            const pl = Store.createPlaylist(res.name, res.songs);
            UI.closeModal(); UI.toast('已导入「' + pl.name + '」' + pl.songs.length + ' 首');
            openPlaylistById(pl.id);
          } catch (e) {
            UI.closeModal(); UI.toast('导入失败：' + (e.message || '链接无效或非公开歌单'));
          }
        }
      };
    }
    draw();
  }

  function importTokenDialog() {
    UI.modal(`<div class="mTitle">粘贴 VKS1 分享口令导入</div>
      <div class="mSub">兼容 VKeys 手机版与桌面版的分享口令，支持带换行粘贴。</div>
      <textarea class="mInput" id="tkText" style="height:120px" placeholder="VKS1:..."></textarea>
      <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">取消</button><button class="btnPri" id="tkOk">导入歌单</button></div>`);
    document.getElementById('tkOk').onclick = () => importTokenString(document.getElementById('tkText').value.trim());
  }

  async function importTokenString(text) {
    try {
      const sd = await window.vk.decodeToken(text);
      const pl = Store.createPlaylist(sd.name, sd.songs);
      UI.closeModal(); UI.toast('已导入口令歌单「' + pl.name + '」' + pl.songs.length + ' 首');
      openPlaylistById(pl.id);
    } catch (e) { UI.toast('口令导入失败：' + (e.message || '口令不完整')); }
  }

  // 设置弹窗
  function appearanceDialog() {
    const set = Store.settings();
    const os = set.overlayStyle || { fontSize: 28, nextLine: true, opacity: 0.94 };
    UI.modal(`<div class="mTitle">外观与歌词</div><div class="mSub">修改后即刻生效并保存在本机。</div>
      <div class="mSub" style="margin-bottom:6px">主题强调色</div>
      <div class="btnRow" style="margin-bottom:14px" id="acRow">${Store.ACCENTS.map((a, i) => `<button class="tabChip ${i === set.accent ? 'active' : ''}" data-ac="${i}" style="color:${i === set.accent ? '' : a.c}">● ${a.name}</button>`).join('')}</div>
      <button class="mRow" id="apThemeMode">界面模式：${set.themeMode === 'light' ? '浅色模式' : '深色沉浸模式'}（点击切换）</button>
      <button class="mRow" id="apLyricFont">歌词面板字号：当前 ${set.lyricFont || 15}px（点击增大一档）</button>
      <button class="mRow" id="apLyricOff">歌词偏移：当前 ${((set.lyricOffsetMs || 0) / 1000).toFixed(1)}s（点击 +0.1s，或下方归零）</button>
      <div class="sideDivider"></div>
      <button class="mRow" id="apOvToggle">桌面悬浮歌词：${Player.isOverlayEnabled() ? '已开启（播放时显示，暂停时隐藏）' : '已关闭'} · 点击开关</button>
      <button class="mRow" id="apOvFont">桌面歌词字号：${os.fontSize || 28}px（点击调大一档）</button>
      <button class="mRow" id="apOvNext">桌面歌词显示下一句预览：${os.nextLine !== false ? '开' : '关'}</button>
      <button class="mRow" id="apOvDrag">如何移动桌面歌词？（鼠标直接长按歌词胶囊即可拖动，松手固定）</button>
      <div class="mBtnRow"><button class="btnPri" onclick="UI.closeModal()">完成</button></div>`);

    UI_refreshAfterAppearance = () => { appearanceDialog(); refresh(); };
    document.querySelectorAll('[data-ac]').forEach(b => b.onclick = () => {
      Store.setSetting('accent', Number(b.dataset.ac)); Store.applyAccent(); Player.pushOverlay(); appearanceDialog();
    });
    document.getElementById('apThemeMode').onclick = () => { Store.setSetting('themeMode', set.themeMode === 'light' ? 'dark' : 'light'); Store.applyAccent(); appearanceDialog(); };
    document.getElementById('apLyricFont').onclick = () => { Store.setSetting('lyricFont', (set.lyricFont || 15) >= 22 ? 14 : (set.lyricFont || 15) + 1); appearanceDialog(); if (spOpen && spMode === 'lyric') DossierView.render(document.getElementById('spBody'), 'lyric'); };
    document.getElementById('apLyricOff').onclick = () => { Store.setSetting('lyricOffsetMs', (set.lyricOffsetMs || 0) + 100); appearanceDialog(); };
    document.getElementById('apOvToggle').onclick = async () => { await Player.setOverlayEnabled(!Player.isOverlayEnabled()); appearanceDialog(); };
    document.getElementById('apOvFont').onclick = () => { const nf = (os.fontSize || 28) >= 44 ? 22 : (os.fontSize || 28) + 2; Player.setOverlayStyle({ fontSize: nf }); appearanceDialog(); };
    document.getElementById('apOvNext').onclick = () => { Player.setOverlayStyle({ nextLine: os.nextLine === false }); appearanceDialog(); };
    document.getElementById('apOvDrag').onclick = async () => {
      await Player.setOverlayEnabled(true);
      updateBarUI();
      UI.toast('桌面歌词已开启：请直接用鼠标「按住歌词不动约 0.2 秒」再拖动，松开即固定');
    };
  }
  let UI_refreshAfterAppearance = null;

  function eqPresetName() { const p = Player.eqPresets()[Store.settings().eqPreset || 0]; return p ? p.name : '关闭'; }
  function eqDialog() {
    const set = Store.settings();
    const presets = Player.eqPresets();
    const curIdx = set.eqPreset || 0;
    const gains = curIdx === 6 ? (set.eqCustom || [0, 0, 0, 0, 0]).slice() : presets[curIdx].g.slice();
    const freqs = ['60Hz 低频', '230Hz 低中频', '910Hz 中频', '3.6kHz 中高频', '14kHz 高频'];
    UI.modal(`<div class="mTitle">音频增强 · 均衡器</div>
      <div class="mSub">基于 WebAudio 实时五段均衡，对正在播放的音乐立即生效。</div>
      <div class="btnRow" style="margin-bottom:14px" id="eqPresets">${presets.map((p, i) => `<button class="chipSm ${i === curIdx ? 'active' : ''}" data-eq="${i}">${p.name}</button>`).join('')}</div>
      <div id="eqSliders">${freqs.map((f, i) => `<div style="margin-bottom:12px"><div style="font-size:12px;display:flex;justify-content:space-between"><span>${f}</span><span class="accent" id="eqVal${i}">${gains[i]} dB</span></div><input type="range" id="eqR${i}" min="-12" max="12" step="1" value="${gains[i]}" /></div>`).join('')}</div>
      <div class="mBtnRow"><button class="btnPri" onclick="UI.closeModal()">保存并关闭</button></div>`);
    for (let i = 0; i < 5; i++) {
      document.getElementById('eqR' + i).oninput = (e) => {
        const v = Number(e.target.value);
        gains[i] = v; document.getElementById('eqVal' + i).textContent = v + ' dB';
        Player.setEqPreset(6, gains);
      };
    }
    document.querySelectorAll('[data-eq]').forEach(b => b.onclick = () => {
      const idx = Number(b.dataset.eq);
      Player.setEqPreset(idx, idx === 6 ? gains : undefined);
      eqDialog(); updateBarUI();
    });
  }

  function sleepDialog() {
    const s = Store.settings().sleep;
    UI.modal(`<div class="mTitle">睡眠定时</div>
      <div class="mSub">当前状态：${s ? esc(s.label) : '未开启'}。主入口只放这一处，不与其它页面重复。</div>
      <button class="mRow" data-sl="0">关闭定时</button>
      <button class="mRow" data-sl="-1">播完当前这一首后停止</button>
      <button class="mRow" data-sl="-2">播完当前这批歌（队列末尾）再停</button>
      ${[15, 30, 45, 60, 90].map(m => `<button class="mRow" data-sl="${m}">${m} 分钟后自动停止（最后 5 分钟音量渐弱）</button>`).join('')}
      <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">取消</button></div>`);
    document.querySelectorAll('[data-sl]').forEach(b => b.onclick = () => {
      const m = Number(b.dataset.sl);
      if (m === 0) Player.clearSleep();
      else if (m === -1) Player.setSleep('track');
      else if (m === -2) Player.setSleep('queue');
      else Player.setSleep('min', m, true);
      UI.closeModal(); updateBarUI();
    });
  }

  function qualityDialog() {
    UI.modal(`<div class="mTitle">音质与省流 · 缓存说明</div>
      <div class="mSub">桌面端所有播放流都经本地代理传输，并<strong>边下边存到本地磁盘缓存</strong>：听过一遍的歌再次播放直接从本地磁盘读取，秒开且任意拖动进度条不缓冲。</div>
      <div class="mSub">缓存自动设上限（约 1.5GB），超出后自动淘汰最早缓存的歌曲；小于 30KB 的占位片段绝不写入缓存。</div>
      <div class="mBtnRow"><button class="btnPri" onclick="UI.closeModal()">知道了</button></div>`);
  }

  function backupDialog() {
    UI.modal(`<div class="mTitle">备份与恢复</div>
      <div class="mSub">备份内容：全部本地歌单、红心收藏、主题与播放偏好。导出为 JSON 文件保存到电脑任意位置；恢复时采用「合并」策略，不会覆盖清空现有歌单。</div>
      <button class="mRow" id="bkExport">导出备份到本地 JSON 文件</button>
      <button class="mRow" id="bkImport">从 JSON 备份文件合并恢复</button>
      <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">关闭</button></div>`);
    document.getElementById('bkExport').onclick = async () => {
      const r = await window.vk.saveJsonFile('VKeysMusic-Desktop-Backup.json', Store.exportJson());
      if (r.ok) UI.toast('备份已保存到：' + r.path);
    };
    document.getElementById('bkImport').onclick = async () => {
      const r = await window.vk.openJsonFile();
      if (!r.ok) return;
      try { const sum = Store.importJson(r.text); UI.closeModal(); refresh(); UI.toast(`恢复完成：现有歌单 ${sum.playlists} 个、红心 ${sum.liked} 首`); }
      catch (e) { UI.toast('恢复失败：' + e.message); }
    };
  }

  function aboutDialog() {
    UI.modal(`<div class="mTitle">关于 VKeys 音乐桌面版</div>
      <div class="mSub">Windows 桌面客户端 · 版本 1.0.0<br/>与 VKeys Music 手机版（3.4.4）共享曲库搜索、口令歌单与归口设计。<br/><br/>
      <b>键盘快捷键：</b>空格 = 播放/暂停 · ← / → = 快退/快进 5 秒 · Ctrl + Alt + M = 全局老板静音。<br/><br/>
      数据存储在本机，无广告、不上传听歌记录。发布到 GitHub 时请使用独立的 <code>desktop-v*</code> 标签与独立 Release，切勿覆盖手机端的 v3.4.4 标签与更新源。</div>
      <div class="mBtnRow"><button class="btnSec" id="abWebsite">访问官方网站</button><button class="btnSec" id="abGithub">打开 GitHub 仓库</button><button class="btnPri" onclick="UI.closeModal()">好</button></div>`);
    document.getElementById('abGithub').onclick = () => { window.vk.openExternal('https://github.com/pxq111/VKeysMusic'); };
    document.getElementById('abWebsite').onclick = () => { UI.closeModal(); go('website'); };
  }

  function moreDialog() {
    const s = window.Player.state.currentSong;
    if (!s) { UI.toast('当前没有播放歌曲'); return; }
    UI.modal(`<div class="mTitle">${esc(s.title)}</div><div class="mSub">${esc(s.artist)} · 音源：${esc(window.Player.state.label || '—')}</div>
      <button class="mRow" id="mPlAdd">加入歌单</button>
      <button class="mRow" id="mReswitch">换源重新播放（跳过当前音源）</button>
      <button class="mRow" id="mOpenArc">打开音乐档案</button>
      <button class="mRow" id="mRingtone">高潮铃声工坊（副歌 / 高潮裁剪导出）</button>
      <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">关闭</button></div>`);
    document.getElementById('mPlAdd').onclick = () => { UI.closeModal(); addSongToPlaylistDialog(s); };
    document.getElementById('mReswitch').onclick = () => {
      UI.closeModal();
      // 调用 resolve 时排除当前已试源：简单做法重播并排除 vkeys 直连看另一通道
      const i = window.Player.state.index;
      if (i >= 0) window.Player.playAt(i);
      UI.toast('正在重新解析音源…');
    };
    document.getElementById('mOpenArc').onclick = () => { UI.closeModal(); openSide('archive'); };
    document.getElementById('mRingtone').onclick = () => { UI.closeModal(); window.RingtoneView.open(); };
  }

  // ---- side panel ----
  function openSide(mode) {
    spMode = mode; spOpen = true; lastSideKey = '';
    document.getElementById('sidePanel').classList.remove('hidden');
    document.getElementById('spTabLyric').classList.toggle('active', mode === 'lyric');
    document.getElementById('spTabArchive').classList.toggle('active', mode === 'archive');
    renderSide();
  }
  function closeSide() { spOpen = false; document.getElementById('sidePanel').classList.add('hidden'); }
  function renderSide() {
    if (!spOpen) return;
    window.DossierView.render(document.getElementById('spBody'), spMode);
    lastSideKey = window.Player.state.currentSong ? (window.Player.state.currentSong.title + '|' + window.Player.state.currentSong.artist) : '';
  }

  // ---- bottom bar ----
  const elBar = {
    cover: document.getElementById('miniCover'), title: document.getElementById('miniTitle'),
    artist: document.getElementById('miniArtist'), srcBadge: document.getElementById('srcBadge'),
    play: document.getElementById('playBtn'), seek: document.getElementById('seekBar'),
    cur: document.getElementById('curTime'), dur: document.getElementById('durTime'),
    vol: document.getElementById('volBar'), speed: document.getElementById('speedBtn'),
    mode: document.getElementById('modeBtn'), fav: document.getElementById('favBtn'),
    ovQuick: document.getElementById('overlayQuickBtn'), sleepBtn: document.getElementById('sleepBtn')
  };
  let seeking = false;

  function updateBarUI() {
    const P = window.Player;
    const s = P.state.currentSong;
    const st = Store.settings();
    elBar.cover.src = (s && s.cover) || 'assets/logo.png';
    elBar.title.textContent = s ? (P.state.resolving ? s.title + '（解析中…）' : s.title) : '未在播放';
    elBar.artist.textContent = s ? s.artist : '点击任意歌曲开始播放';
    elBar.srcBadge.classList.toggle('hidden', !s || !P.state.label);
    elBar.srcBadge.textContent = P.state.label || '';
    elBar.play.textContent = P.state.playing ? '❚❚' : '▶';
    const d = P.duration();
    elBar.dur.textContent = fmt(d);
    if (!seeking) { elBar.cur.textContent = fmt(P.position()); elBar.seek.value = d ? Math.round(P.position() / d * 1000) : 0; }
    elBar.vol.value = st.vol;
    elBar.speed.textContent = (st.speed || 1).toFixed(1).replace(/\.0$/, '.0') + 'x';
    elBar.speed.textContent = (st.speed || 1) + 'x';
    const modeMap = { order: '顺序', loop: '循环', single: '单曲', random: '随机' };
    elBar.mode.textContent = modeMap[P.state.mode] || '顺序';
    if (s) {
      const lk = Store.isLiked(s);
      elBar.fav.textContent = lk ? '♥' : '♡';
      elBar.fav.classList.toggle('on', lk);
    }
    elBar.ovQuick.textContent = Player.isOverlayEnabled() ? '词 桌面歌词：开' : '词 桌面歌词：关';
    const sm = st.sleep;
    elBar.sleepBtn.textContent = sm ? (sm.type === 'min' ? Math.ceil((sm.deadline - Date.now()) / 60000) + '分' : '定时中') : '定时';
    elBar.sleepBtn.classList.toggle('on', !!sm);
    document.getElementById('qdCount').textContent = P.state.queue.length;
    renderQueueDrawer();
    updateSeekMarks(s);
  }

  let lastMarkSongKey = '';
  function updateSeekMarks(s) {
    const k = s ? ((s.mid || s.id || s.title) + '|' + s.title + '|' + s.artist) : '';
    if (k === lastMarkSongKey) return;
    lastMarkSongKey = k;
    const tC = document.getElementById('tickChorus'), tM = document.getElementById('tickClimax');
    const lg = document.getElementById('markLegend');
    tC.classList.add('hidden'); tM.classList.add('hidden'); lg.classList.add('hidden'); lg.innerHTML = '';
    if (!s) return;
    const renderMarks = (m) => {
      if (!m || !window.Player.state.currentSong) return;
      const cur = window.Player.state.currentSong;
      const ck = (cur.mid || cur.id || cur.title) + '|' + cur.title + '|' + cur.artist;
      if (ck !== k) return;
      const d = window.Player.duration() || m.durationSec || 1;
      const pc = Math.max(0, Math.min(100, m.chorusSec / d * 100)).toFixed(2) + '%';
      const pm = Math.max(0, Math.min(100, m.climaxSec / d * 100)).toFixed(2) + '%';
      tC.style.left = pc; tM.style.left = pm;
      tC.classList.remove('hidden'); tM.classList.remove('hidden');
      lg.innerHTML = `<span class="markChip chorus" id="chipCh">副歌 ${fmt(m.chorusSec)}</span><span class="markChip climax" id="chipCl">高潮 ${fmt(m.climaxSec)}</span>`;
      lg.classList.remove('hidden');
      document.getElementById('chipCh').onclick = () => window.Player.seekTo(m.chorusSec);
      document.getElementById('chipCl').onclick = () => window.Player.seekTo(m.climaxSec);
    };
    tC.onclick = () => { const m = window.SectionMarks.getCached(window.Player.state.currentSong); if (m) window.Player.seekTo(m.chorusSec); };
    tM.onclick = () => { const m = window.SectionMarks.getCached(window.Player.state.currentSong); if (m) window.Player.seekTo(m.climaxSec); };
    const cached = window.SectionMarks.getCached(s);
    if (cached) renderMarks(cached);
    else window.SectionMarks.getMarks(s).then(renderMarks).catch(() => {});
  }

  let lastQSig = '';
  function renderQueueDrawer() {
    const box = document.getElementById('queueDrawer');
    if (box.classList.contains('hidden')) return;
    const P = window.Player;
    const sig = P.state.queue.length + '|' + P.state.index + '|' + (P.state.queue[P.state.index] ? P.state.queue[P.state.index].title : '');
    if (sig === lastQSig) return;
    lastQSig = sig;
    const list = document.getElementById('qdList');
    list.innerHTML = '';
    P.state.queue.forEach((s, i) => {
      const d = document.createElement('div');
      d.className = 'qdItem' + (i === P.state.index ? ' cur' : '');
      d.innerHTML = `<span style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${esc(s.title)}</span><span class="muted" style="margin-left:10px">${esc(s.artist)}</span>`;
      d.onclick = () => P.playAt(i);
      list.appendChild(d);
    });
  }

  function bindEvents() {
    document.querySelectorAll('.navItem').forEach(b => b.onclick = () => {
      const n = b.dataset.nav;
      go(n, n === 'home' ? { tab: 0 } : {});
    });
    document.getElementById('backBtn').onclick = () => {
      const prev = history.pop();
      if (prev) { route.name = prev.name; route.params = prev.params; renderRoute(); }
      else goHome();
    };
    document.getElementById('searchBtn').onclick = () => doSearch(document.getElementById('searchInput').value);
    document.getElementById('searchInput').onkeydown = (e) => { if (e.key === 'Enter') doSearch(e.target.value); };
    document.getElementById('themeToggle').onclick = () => {
      const s = Store.settings(); Store.setSetting('accent', (s.accent + 1) % Store.ACCENTS.length);
      Store.applyAccent();
    if (window.vk.setGlobalMuteHotkey) window.vk.setGlobalMuteHotkey(true); UI.toast('主题色已切换为：' + Store.ACCENTS[Store.settings().accent].name);
    };
    document.getElementById('importSideBtn').onclick = () => importEntryDialog('import');
    document.getElementById('websiteSideBtn').onclick = () => go('website');
    document.getElementById('recognizeBtn').onclick = () => window.RecognizerView.open();
    if (window.vk.onToggleMute) window.vk.onToggleMute(() => {
      window.Player.audio.muted = !window.Player.audio.muted;
      UI.toast(window.Player.audio.muted ? '已按老板键静音（Ctrl+Alt+M 再按恢复）' : '老板键静音已解除');
    });
    elBar.ovQuick.onclick = async () => { await Player.setOverlayEnabled(!Player.isOverlayEnabled()); updateBarUI(); UI.toast(Player.isOverlayEnabled() ? '桌面歌词已开启（播放时自动悬浮显示）' : '桌面歌词已关闭'); };

    elBar.play.onclick = () => { if (!window.Player.state.currentSong) { goHome(); UI.toast('点一首喜欢的歌开始播放吧'); } else window.Player.toggle(); };
    document.getElementById('prevBtn').onclick = () => window.Player.prev();
    document.getElementById('nextBtn').onclick = () => window.Player.next();
    document.getElementById('modeBtn').onclick = () => { window.Player.cycleMode(); updateBarUI(); };
    elBar.speed.onclick = () => { const speeds = [1, 1.25, 1.5, 2, 0.75]; const cur = Store.settings().speed || 1; const next = speeds.find(x => Math.abs(x - cur) < 0.01) !== undefined ? speeds[(speeds.indexOf(cur) + 1) % speeds.length] : 1; window.Player.setSpeed(next); };
    elBar.seek.oninput = () => { seeking = true; elBar.cur.textContent = fmt(Number(elBar.seek.value) / 1000 * window.Player.duration()); };
    elBar.seek.onchange = () => { window.Player.seekTo(Number(elBar.seek.value) / 1000 * window.Player.duration()); seeking = false; };
    elBar.vol.oninput = () => { window.Player.setVol(Number(elBar.vol.value)); };
    elBar.fav.onclick = () => { const s = window.Player.state.currentSong; if (s) { Store.toggleLike(s); updateBarUI(); } };
    document.getElementById('eqBtn').onclick = eqDialog;
    document.getElementById('sleepBtn').onclick = sleepDialog;
    document.getElementById('moreBtn').onclick = moreDialog;
    document.getElementById('lyricBtn').onclick = () => openSide('lyric');
    document.getElementById('archiveBtn').onclick = () => openSide('archive');
    document.getElementById('spTabLyric').onclick = () => openSide('lyric');
    document.getElementById('spTabArchive').onclick = () => openSide('archive');
    document.getElementById('spCloseBtn').onclick = closeSide;
    document.getElementById('queueBtn').onclick = () => { document.getElementById('queueDrawer').classList.toggle('hidden'); lastQSig = ''; renderQueueDrawer(); };
    document.getElementById('qdCloseBtn').onclick = () => document.getElementById('queueDrawer').classList.add('hidden');
    document.getElementById('qdClearBtn').onclick = () => { window.Player.clearQueue(); lastQSig = ''; renderQueueDrawer(); };

    window.Player.on('ui', updateBarUI);
    let lastLyricVer = -1;
    window.Player.on('lyric', () => {
      if (!spOpen || spMode !== 'lyric') return;
      if (window.Player.state.lyricVer !== lastLyricVer) {
        lastLyricVer = window.Player.state.lyricVer;
        renderSide();
        return;
      }
      const box = document.getElementById('lyricBox');
      if (!box || box.childElementCount !== window.Player.state.lyrics.length) { renderSide(); return; }
      const act = window.Player.state.activeIdx;
      Array.from(box.children).forEach((d, i) => d.classList.toggle('active', i === act));
      window.DossierView.scrollActive(true);
    });
    window.Player.on('change', (song) => {
      if (!spOpen) return;
      const k = song ? (song.title + '|' + song.artist) : '';
      if (k !== lastSideKey) renderSide();
    });

    document.addEventListener('keydown', (e) => {
      const tag = (e.target && e.target.tagName) || '';
      if (tag === 'INPUT' || tag === 'TEXTAREA') return;
      if (e.code === 'Space') { e.preventDefault(); window.Player.toggle(); }
      else if (e.code === 'ArrowLeft') window.Player.seekTo(window.Player.position() - 5);
      else if (e.code === 'ArrowRight') window.Player.seekTo(window.Player.position() + 5);
      else if (e.key === 'Escape') { UI.closeModal(); }
    });
  }

  function init() {
    Store.applyAccent();
    window.Player.audio.volume = (Store.settings().vol || 80) / 100;
    window.Player.setVol(Store.settings().vol || 80);
    // 读取持久化的桌面歌词开关状态（默认关，避免每次启动自启桌面悬浮）
    Player.setOverlayEnabled(!!Store.settings().overlayEnabled);
    if (Store.settings().overlayEnabled !== undefined && Store.settings().overlayEnabled !== Player.isOverlayEnabled()) {
      // 首次默认关
    }
    bindEvents();
    renderRoute();
    updateBarUI();
    // 每秒刷新睡眠剩余倒计时显示
    setInterval(() => { if (Store.settings().sleep) updateBarUI(); }, 15000);
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();

  return {
    route, go, refresh, goHome, openArtist, openSearchPlaylist, openPlaylistInfo, openPlaylistById,
    addSongToPlaylistDialog, confirmBox, importEntryDialog, importTokenDialog, appearanceDialog, eqDialog, eqPresetName,
    backupDialog, qualityDialog, aboutDialog
  };
})();
