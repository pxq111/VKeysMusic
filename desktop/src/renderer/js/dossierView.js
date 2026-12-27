window.DossierView = (function () {
  let expanded = false;
  let lastKey = '';
  let analyzing = false;

  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }

  function render(bodyEl, mode) {
    const s = window.Player.state.currentSong;
    const p = window.Player;
    if (mode === 'lyric') {
      const lines = p.state.lyrics;
      const styleSize = Store.settings().lyricFont || 15;
      bodyEl.innerHTML = `
        <div class="lyricToolbar">
          <button class="chipSm" id="lyTuneMinus">偏移 -0.1s</button>
          <button class="chipSm" id="lyTunePlus">偏移 +0.1s</button>
          <button class="chipSm" id="lyTuneReset">${((Store.settings().lyricOffsetMs || 0) / 1000).toFixed(1)}s</button>
          <button class="chipSm" id="lyFontBtn">字号 ${styleSize}</button>
          <button class="chipSm accent" id="lyTransBtn">${p.state.transLoading ? '翻译中…' : '翻译歌词'}</button>
          <button class="chipSm" id="lyPosterBtn">歌词海报</button>
        </div>
        <div class="muted" style="font-size:11px;text-align:center;margin-bottom:8px">${s ? esc(s.title + ' - ' + s.artist) : '播放歌曲后显示同步歌词（点击任意一句歌词可直接跳转播放）'}</div>
        <div class="lyricBox" id="lyricBox"></div>`;
      const box = document.getElementById('lyricBox');
      if (!s) box.innerHTML = '<div class="emptyBox">还没有正在播放的歌曲<br/>去首页、排行榜或歌单点一首歌吧</div>';
      else if (!lines.length) box.innerHTML = (p.state.lyricLoading || p.state.resolving) ? '<div class="emptyBox">正在获取歌词…</div>' : '<div class="emptyBox">这首歌暂时没有匹配到滚动歌词<br/>点上方「歌词」旁的更多按钮换源重播，或点底部播放页试试其它版本</div>';
      else {
        lines.forEach((l, i) => {
          const d = document.createElement('div');
          d.className = 'lyricLine' + (i === p.state.activeIdx ? ' active' : '');
          d.style.fontSize = (i === p.state.activeIdx ? styleSize + 3 : styleSize) + 'px';
          d.innerHTML = esc(l.text) + (Store.settings().lyricTrans !== false && l.trans ? `<div class="lyricTrans">${esc(l.trans)}</div>` : '');
          d.onclick = () => p.seekTo(Math.max(0, l.time - (Store.settings().lyricOffsetMs || 0)) / 1000);
          box.appendChild(d);
        });
        scrollActive(true);
      }
      document.getElementById('lyTuneMinus').onclick = () => { Store.setSetting('lyricOffsetMs', (Store.settings().lyricOffsetMs || 0) - 100); render(bodyEl, 'lyric'); };
      document.getElementById('lyTunePlus').onclick = () => { Store.setSetting('lyricOffsetMs', (Store.settings().lyricOffsetMs || 0) + 100); render(bodyEl, 'lyric'); };
      document.getElementById('lyTuneReset').onclick = () => { Store.setSetting('lyricOffsetMs', 0); render(bodyEl, 'lyric'); };
      document.getElementById('lyFontBtn').onclick = () => { Store.setSetting('lyricFont', (Store.settings().lyricFont || 15) >= 22 ? 14 : (Store.settings().lyricFont || 15) + 2); render(bodyEl, 'lyric'); };
      document.getElementById('lyTransBtn').onclick = () => p.translateLyrics();
      document.getElementById('lyPosterBtn').onclick = () => makeLyricPoster();
      return;
    }

    // music archive mode
    if (!s) {
      bodyEl.innerHTML = '<div class="emptyBox">播放一首歌后，这里会展示专辑文案、创作背景、本地解码音轨参数与相似音色推荐。</div>';
      return;
    }
    const key = (s.title || '') + '|' + (s.artist || '');
    if (key !== lastKey) { expanded = false; lastKey = key; }
    bodyEl.innerHTML = `
      <div class="arcCard"><div class="arcTitle">专辑与曲目 Album</div>
        <div style="display:flex;gap:10px;align-items:center;margin-bottom:8px">
          <img src="${esc(s.cover)}" style="width:64px;height:64px;border-radius:10px;object-fit:cover;background:#222" />
          <div style="min-width:0"><div style="font-weight:600;color:var(--text)">${esc(s.album || s.title)}</div><div class="arcBody" id="arcAlbumMeta">正在检索公开专辑资料…</div></div>
        </div>
        <div id="arcTracks" class="arcBody"></div>
      </div>
      <div class="arcCard"><div class="arcTitle">创作背景与官方文案 Background</div>
        <div class="arcBody" id="arcBg" style="max-height:${expanded ? 'none' : '4.8em'};overflow:hidden">正在加载官方文案与百科创作背景…</div>
        <button class="linkBtn hidden" id="arcBgToggle" style="margin-top:6px">展开全文 ▾</button>
      </div>
      <div class="arcCard"><div class="arcTitle">本地音轨参数 Audio DNA</div>
        <div id="arcStats" class="arcBody">正在准备本地音频解码分析（首次约 5–15 秒，算过后永久秒开）…</div>
        <canvas id="energyCanvas" class="arcCanvas"></canvas>
        <div class="arcBody" style="font-size:11px;color:var(--muted);margin-top:4px">点击能量曲线可直接跳转到对应时间段播放</div>
        <div class="arcTitle" style="margin-top:14px">听起来像这首歌 · 音色相近</div>
        <div id="simBox" class="arcBody"></div>
        <div class="btnRow" style="margin-top:10px">
          <button class="btnSec" id="simPlayAll" style="height:30px;font-size:11.5px">▶ 一键连播相似曲</button>
          <button class="btnSec" id="simWarm" style="height:30px;font-size:11.5px">↻ 扩充曲池</button>
        </div>
      </div>
      <div class="arcCard"><div class="arcTitle">旋律音高轨迹 Pitch Line</div>
        <canvas id="pitchCanvas" class="arcCanvas"></canvas>
        <div class="arcBody" style="font-size:11px;color:var(--muted);margin-top:4px">横轴时间、纵轴音名音高，竖线为当前播放位置；空白代表伴奏或弱基频段</div>
      </div>
      <div class="arcCard"><div class="arcTitle">歌词韵脚与意象 Rhyme & Imagery</div>
        <div id="rhymeBox" class="arcBody">歌词加载后自动统计</div>
      </div>`;

    const bgToggle = document.getElementById('arcBgToggle');
    bgToggle.onclick = () => {
      expanded = !expanded;
      const el = document.getElementById('arcBg');
      if (el) el.style.maxHeight = expanded ? 'none' : '4.8em';
      bgToggle.textContent = expanded ? '收起背景文案 ▴' : '展开全文 ▾';
    };
    document.getElementById('simPlayAll').onclick = () => playSimilar(s, 0);
    document.getElementById('simWarm').onclick = () => warmPool(s, bodyEl);

    // dossier network fetch
    window.vk.dossier(s).then(d => {
      if (key !== lastKey) return;
      const metaEl = document.getElementById('arcAlbumMeta');
      const trEl = document.getElementById('arcTracks');
      if (!metaEl || !trEl) return;
      const parts = [];
      if (d.publishTime) parts.push('发行 ' + d.publishTime);
      if (d.company) parts.push(d.company);
      if (d.albumArtist) parts.push('歌手 ' + d.albumArtist);
      metaEl.textContent = parts.length ? parts.join(' · ') : '已加载曲目信息';
      if (d.tracks && d.tracks.length) {
        trEl.innerHTML = '';
        d.tracks.slice(0, 18).forEach((t, i) => {
          const row = document.createElement('div');
          row.className = 'simRow';
          row.innerHTML = `<span style="color:var(--text)">${i + 1}. ${esc(t.title)}</span><span class="muted">▶</span>`;
          row.onclick = () => {
            const arr = d.tracks.map(x => ({ mid: '', title: x.title, artist: x.artist || s.artist, album: d.albumTitle, cover: s.cover, durationSec: x.durationSec }));
            window.Player.playList(arr, i);
          };
          trEl.appendChild(row);
        });
      } else trEl.textContent = '未匹配到公开曲目表';
      const bg = document.getElementById('arcBg');
      const official = d.description ? ('【官方专辑文案】\n' + d.description) : '';
      const wiki = d.wikiText ? ('【创作背景摘要 · 百度百科】\n' + d.wikiText) : '';
      bg.textContent = (official && wiki) ? (official + '\n\n' + wiki) : (official || wiki || '该专辑暂未收录公开介绍文案，可换个歌手版本试试。');
      bg.style.whiteSpace = 'pre-line';
      bg.style.maxHeight = expanded ? 'none' : '4.8em';
      const totalLen = bg.textContent.length;
      bgToggle.classList.toggle('hidden', totalLen <= 95);
    });

    // feature analysis
    const f = Store.getFeature(s);
    if (f) { renderFeature(s, f); }
    else if (!analyzing) { analyzing = true; runAnalyze(s, bodyEl); }
    renderRhyme();
    renderSimilar(s);
  }

  function scrollActive(smooth) {
    const parent = document.getElementById('spBody');
    if (!parent) return;
    const box = document.getElementById('lyricBox');
    const act = box ? box.querySelector('.lyricLine.active') : null;
    if (!act) return;
    const pRect = parent.getBoundingClientRect();
    const aRect = act.getBoundingClientRect();
    const target = parent.scrollTop + (aRect.top - pRect.top) - (pRect.height / 2) + (aRect.height / 2);
    parent.scrollTo({ top: Math.max(0, target), behavior: smooth ? 'smooth' : 'auto' });
  }

  async function runAnalyze(s, bodyEl) {
    const key = (s.title || '') + '|' + (s.artist || '');
    try {
      const r = await window.vk.resolve(s);
      const resp = await fetch(r.proxyUrl, { signal: AbortSignal.timeout(45000) });
      const buf = await resp.arrayBuffer();
      const f = await window.AudioAnalyzer.computeFromBuffer(s, buf);
      Store.setFeature(s, f);
      analyzing = false;
      if (key === lastKey) renderFeature(s, f);
    } catch (e) {
      analyzing = false;
      const el = document.getElementById('arcStats');
      if (el && key === lastKey) el.innerHTML = '<span>音轨解码失败（可能正在缓冲流），稍等几秒点下方按钮重试</span><br/><button class="btnSec" id="arcRetry" style="height:28px;margin-top:8px;font-size:11px">重新分析音轨</button>';
      const rb = document.getElementById('arcRetry');
      if (rb) rb.onclick = () => { if (document.getElementById('arcStats')) { analyzing = true; runAnalyze(s, bodyEl); } };
    }
  }

  function renderFeature(s, f) {
    const box = document.getElementById('arcStats');
    if (!box) return;
    box.innerHTML = `<div class="statGrid">
      <div class="statCell"><div class="statVal">${f.bpm ? Math.round(f.bpm) + ' BPM' : '—'}</div><div class="statLbl">节拍速度</div></div>
      <div class="statCell"><div class="statVal">${esc(f.keyName)}</div><div class="statLbl">调性匹配 ${f.keyConf}%</div></div>
      <div class="statCell"><div class="statVal">${esc(f.timbreMain)}</div><div class="statLbl">${esc(f.timbreSub)}</div></div>
      <div class="statCell"><div class="statVal">${esc(f.loudnessDb)}</div><div class="statLbl">动态 ${esc(f.dynamicText)}</div></div>
    </div>`;
    drawEnergy(f);
    drawPitch(f);
    renderSimilar(s);
  }

  function drawEnergy(f) {
    const c = document.getElementById('energyCanvas');
    if (!c || !f) return;
    const dpr = window.devicePixelRatio || 1;
    const w = c.clientWidth || 380, h = 110;
    c.width = w * dpr; c.height = h * dpr;
    const ctx = c.getContext('2d'); ctx.scale(dpr, dpr);
    const bars = f.energy || [];
    const bw = w / Math.max(1, bars.length);
    ctx.fillStyle = Store.accentHex();
    bars.forEach((v, i) => { const bh = Math.max(2, v * (h - 14)); ctx.globalAlpha = 0.75; ctx.fillRect(i * bw, h - bh, Math.max(1, bw - 1), bh); });
    // playhead
    const s = window.Player.state.currentSong;
    const posSec = window.Player.position() - (f.startSec || 0);
    if (posSec >= 0 && posSec <= f.windowSec) {
      const x = posSec / f.windowSec * w;
      ctx.globalAlpha = 1; ctx.fillStyle = '#ffffff'; ctx.fillRect(x, 0, 2, h);
    }
    c.onclick = (ev) => {
      const rect = c.getBoundingClientRect();
      const ratio = Math.max(0, Math.min(1, (ev.clientX - rect.left) / rect.width));
      window.Player.seekTo((f.startSec || 0) + ratio * (f.windowSec || 60));
    };
  }

  function drawPitch(f) {
    const c = document.getElementById('pitchCanvas');
    if (!c || !f) return;
    const dpr = window.devicePixelRatio || 1;
    const w = c.clientWidth || 380, h = 110;
    c.width = w * dpr; c.height = h * dpr;
    const ctx = c.getContext('2d'); ctx.scale(dpr, dpr);
    const arr = f.pitchMidi || [];
    const vals = arr.filter(x => x > 0);
    const minV = vals.length ? Math.min(...vals) - 2 : 40, maxV = vals.length ? Math.max(...vals) + 2 : 85;
    ctx.strokeStyle = Store.accentHex(); ctx.lineWidth = 1.8; ctx.beginPath();
    let started = false;
    arr.forEach((v, i) => {
      const x = i / Math.max(1, arr.length - 1) * w;
      if (!v) { started = false; return; }
      const y = h - 8 - (v - minV) / Math.max(1, maxV - minV) * (h - 16);
      if (!started) { ctx.moveTo(x, y); started = true; } else ctx.lineTo(x, y);
    });
    ctx.stroke();
  }

  function renderRhyme() {
    const box = document.getElementById('rhymeBox');
    if (!box) return;
    const lines = window.Player.state.lyrics || [];
    if (!lines.length) { box.textContent = '歌词加载后自动分析韵脚与意象'; return; }
    const r = window.LyricRhyme.analyze(lines);
    box.innerHTML = `<div style="color:var(--accent);font-weight:600">${esc(r.mainRhyme)}（押韵占比 ${r.rhymeRate}%）</div>
      <div style="margin-top:6px">韵脚字：${esc(r.endCharsText)}</div>
      <div style="margin-top:6px">高频意象：${esc(r.imageryText)}</div>`;
  }

  function computeSimilar(s) {
    const f = Store.getFeature(s);
    if (!f || !f.bpm) return [];
    const all = Store.allFeatures();
    const out = [];
    for (const x of all) {
      if (x.bpm <= 0) continue;
      const diff = Math.abs(x.bpm - f.bpm);
      if (diff > 30) continue;
      if (x.keyName === f.keyName || true) {
        out.push({ title: x.songTitle || '', artist: x.songArtist || '', bpm: x.bpm, keyName: x.keyName, score: diff });
      }
    }
    // Features JSON 在 Store 里未存 songTitle，下面兼容：用 title 字段或过滤
    const valid = out.filter(x => x.title);
    valid.sort((a, b) => a.score - b.score);
    return valid.slice(0, 6);
  }

  function renderSimilar(s) {
    const box = document.getElementById('simBox');
    if (!box) return;
    // 直接从缓存键重建候选（保留歌名歌手）
    const f = Store.getFeature(s);
    box.innerHTML = '';
    if (!f || !f.bpm) { box.innerHTML = '<div style="color:var(--muted)">当前曲节奏参数就绪后自动推荐相近 BPM 与调性的歌。</div>'; return; }
    const items = computeSimilarWithNames(s, f);
    if (!items.length) {
      box.innerHTML = '<div style="color:var(--muted)">本地曲池还在积累中（点「扩充曲池」分析最近听过的歌后这里就会出现推荐）。也可以点「一键连播」用相近 BPM 搜索歌单。</div>';
      return;
    }
    items.forEach((it, i) => {
      const row = document.createElement('div');
      row.className = 'simRow';
      row.innerHTML = `<span style="color:var(--text)">${esc(it.title)} · ${esc(it.artist)}</span><span class="accent">${Math.round(it.bpm)} BPM</span>`;
      row.onclick = () => {
        const arr = items.map(x => ({ mid: x.mid || '', title: x.title, artist: x.artist, cover: s.cover, durationSec: 0 }));
        window.Player.playList(arr, i);
      };
      box.appendChild(row);
    });
  }

  function computeSimilarWithNames(s, f) {
    const out = [];
    for (const ff of Store.allFeatures()) {
      if (!ff.songTitle || !ff.bpm) continue;
      const diff = Math.abs(ff.bpm - f.bpm);
      if (diff > 28) continue;
      if (ff.songTitle === s.title && ff.songArtist === s.artist) continue;
      out.push({ title: ff.songTitle, artist: ff.songArtist || '', bpm: ff.bpm, score: diff + (ff.keyName === f.keyName ? -3 : 0) });
    }
    out.sort((a, b) => a.score - b.score);
    return out.slice(0, 6);
  }

  function playSimilar(s, idx) {
    const f = Store.getFeature(s);
    const items = (f && f.bpm) ? computeSimilarWithNames(s, f) : [];
    if (items.length) {
      const arr = items.map(x => ({ mid: '', title: x.title, artist: x.artist, cover: s.cover, durationSec: 0 }));
      window.Player.playList(arr, idx);
      return;
    }
    // 曲池为空时按歌名关键词搜索相近律动歌曲兜底
    window.UI.toast('曲池还在积累，先为你搜索当前歌手的相近作品…');
    window.vk.search(s.artist).then(list => { if (list.length) window.Player.playList(list, 1); });
  }

  async function warmPool(s, bodyEl) {
    const list = Store.recent().slice(0, 8);
    if (!list.length) { UI.toast('最近还没有播放记录，先多听几首歌再扩充曲池'); return; }
    UI.toast('正在后台分析最近 ' + list.length + ' 首的节奏音色参数…');
    for (const item of list) {
      try {
        if (Store.getFeature(item)) continue;
        const r = await window.vk.resolve(item);
        const buf = await (await fetch(r.proxyUrl)).arrayBuffer();
        const f = await window.AudioAnalyzer.computeFromBuffer(item, buf);
        Store.setFeature(item, f);
      } catch (e) {}
    }
    renderSimilar(s);
    UI.toast('曲池分析完成，已刷新相似推荐');
  }

  function makeLyricPoster() {
    const s = window.Player.state.currentSong;
    const lines = window.Player.state.lyrics || [];
    const act = lines[window.Player.state.activeIdx];
    const lyric = act ? act.text : '把喜欢的句子留在这里';
    const c = document.createElement('canvas'); c.width = 1080; c.height = 1440;
    const ctx = c.getContext('2d');
    const g = ctx.createLinearGradient(0, 0, 1080, 1440);
    g.addColorStop(0, '#1b2238'); g.addColorStop(1, '#2c1f3f');
    ctx.fillStyle = g; ctx.fillRect(0, 0, 1080, 1440);
    ctx.fillStyle = Store.accentHex();
    ctx.font = 'bold 30px sans-serif'; ctx.fillText('VKeys 音乐 · 歌词海报', 80, 130);
    ctx.fillStyle = '#ffffff';
    ctx.font = 'bold 64px sans-serif';
    wrapText(ctx, '「' + lyric + '」', 80, 460, 920, 88);
    ctx.font = '32px sans-serif'; ctx.fillStyle = 'rgba(255,255,255,0.8)';
    ctx.fillText('—— ' + (s ? s.title : '') + ' / ' + (s ? s.artist : ''), 80, 1060);
    ctx.font = '24px sans-serif'; ctx.fillStyle = 'rgba(255,255,255,0.45)';
    ctx.fillText('Generated by VKeys Music Desktop', 80, 1330);
    UI.modal(`<div class="mTitle">歌词海报已生成</div><img src="${c.toDataURL('image/png')}" class="posterImg" /><div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">关闭</button><button class="btnPri" id="savePosterPng">保存 PNG 到本地</button></div>`);
    document.getElementById('savePosterPng').onclick = () => { c.toBlob(b => { const a = document.createElement('a'); a.href = URL.createObjectURL(b); a.download = '歌词海报.png'; a.click(); }, 'image/png'); };
  }

  function wrapText(ctx, text, x, y, maxW, lh) {
    let line = '', cy = y;
    for (const ch of text) {
      if (ctx.measureText(line + ch).width > maxW && line) { ctx.fillText(line, x, cy); line = ''; cy += lh; }
      line += ch;
    }
    if (line) ctx.fillText(line, x, cy);
  }

  return { render, scrollActive, renderRhyme };
})();
