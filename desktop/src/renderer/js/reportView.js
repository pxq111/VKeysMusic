window.ReportView = (function () {
  const NAMES = ['中速旋律', '高能燃曲', '快歌律动', '慢歌抒情', '低频厚声', '大调明亮'];
  const ARCH = ['旋律漫步家', '高燃能量体', '节拍加速器', '深夜情绪捕手', '低音质感控', '晴天收集者'];
  const DESC = [
    '你的歌单像一条平缓的河，耐听的中板旋律最能让你沉进去。',
    '副歌和重拍就是你的充电桩，越是高能量的编曲越对胃口。',
    '走路自带 BGM，步伐总比别人快半拍，快歌是你的日常燃料。',
    '你擅长从舒缓的歌里听出故事，情绪细节一点都逃不过耳朵。',
    '鼓点与贝斯一响就移不开注意力，厚实的低频最让你上头。',
    '偏爱明亮大调里的松弛感，听歌清单里总少不了晴天感旋律。'
  ];
  let posterDataUrl = '';
  let analyzing = false;

  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }

  function computeStats() {
    const all = Store.allFeatures().filter(f => f.bpm > 0);
    const sum = [0, 0, 0, 0, 0, 0];
    let bpmSum = 0;
    for (const f of all) {
      const avgE = f.energy && f.energy.length ? f.energy.reduce((a, b) => a + b, 0) / f.energy.length : 0.5;
      if (f.bpm >= 85 && f.bpm <= 120) sum[0]++;
      sum[1] += Math.max(0, Math.min(1, avgE));
      if (f.bpm >= 115) sum[2]++;
      if (f.bpm <= 90) sum[3]++;
      if (f.timbreMain && (f.timbreMain.includes('低') || f.timbreMain.includes('厚'))) sum[4]++;
      if (f.keyName && f.keyName.length > 1 && !f.keyName.includes('小')) sum[5]++;
      bpmSum += f.bpm;
    }
    const scores = sum.map(x => all.length ? Math.min(100, Math.round(x / all.length * 100)) : 25);
    let best = 0; scores.forEach((s, i) => { if (s > scores[best]) best = i; });
    return { scores, count: all.length, avgBpm: bpmSum / Math.max(1, all.length), best };
  }

  function weekStats() {
    const now = Date.now(), wk = now - 7 * 86400000;
    // 从 store 里最近播放记录统计次数（recent 存的是去重后列表，但 song 下有 playCount 可算）
    const rec = Store.data.recent || [];
    const wkItems = rec.filter(r => r.at >= wk);
    const totalMin = wkItems.reduce((s, r) => s + ((r.song.durationSec || 240) / 60), 0);
    const byArtist = {};
    for (const r of wkItems) { const a = r.song.artist || '未知歌手'; byArtist[a] = (byArtist[a] || 0) + 1; }
    const topA = Object.entries(byArtist).sort((a, b) => b[1] - a[1]).slice(0, 5);
    return { weekSongs: wkItems.length, weekMin: Math.round(totalMin), totalPlays: rec.length, topA };
  }

  function render(container) {
    const st = computeStats();
    const ws = weekStats();
    const p = Store.data.playlists.length, favs = Store.liked().length;
    container.innerHTML = `
      <div class="hero"><div><div class="heroTitle">我的听歌报告</div><div class="heroSub">数据全部来自本机播放记录与已解码音频特征，不上传任何服务器。多听几首后，六维雷达与人格画像会更准。</div></div></div>
      <div class="reportHero"><div class="sectionTitle" style="margin-bottom:12px">本周听歌概览</div>
        <div class="statGrid" style="grid-template-columns:repeat(4,1fr)">
          <div class="statCell"><div class="statVal">${ws.weekSongs}</div><div class="statLbl">本周新听曲目</div></div>
          <div class="statCell"><div class="statVal">${ws.weekMin} 分钟</div><div class="statLbl">本周估算听歌时长</div></div>
          <div class="statCell"><div class="statVal">${p} / ${favs}</div><div class="statLbl">自建歌单 / 红心数</div></div>
          <div class="statCell"><div class="statVal">${st.count}</div><div class="statLbl">已分析音频特征曲数</div></div>
        </div>
        <div style="margin-top:12px;font-size:12px;color:var(--sub)">${ws.topA.length ? '本周常听歌手：' + ws.topA.map(x => `<span class="kvBadge">${esc(x[0])} · ${x[1]} 次</span>`).join('') : '本周还没有新的听歌记录，去首页点几首试试吧。'}</div>
      </div>
      <div class="reportHero"><div class="sectionTitle">听感风格画像 · 六维雷达</div>
        <div class="sectionHint" style="margin:6px 0">${st.count ? `基于 ${st.count} 首已本地解码曲目的 BPM、能量与调性计算` : '还没有已解码的特征数据，点击下方按钮自动分析最近播放的曲目'}</div>
        <canvas id="reportRadar" style="width:100%;height:300px;display:block"></canvas>
        <div class="btnRow"><button class="btnPri" id="radarAnalyzeBtn">${analyzing ? '正在分析中…' : '分析最近播放曲目生成画像'}</button></div>
      </div>
      <div class="reportHero"><div class="sectionTitle">我的听歌人格</div>
        <div style="font-size:28px;font-weight:700;color:var(--accent);margin:12px 0">「${ARCH[st.best]}」</div>
        <div class="heroSub">${DESC[st.best]}</div>
        <div style="font-size:12.5px;color:var(--muted);margin:12px 0">平均节奏 ${st.avgBpm ? st.avgBpm.toFixed(1) : '—'} BPM · 特征样本 ${st.count} 首</div>
        <div class="btnRow"><button class="btnPri" id="personaSaveBtn">保存听歌人格海报 PNG</button></div>
        <div id="posterBox"></div>
      </div>`;

    drawRadar(st.scores);
    renderPoster(st);
    document.getElementById('radarAnalyzeBtn').onclick = () => analyzeRecent(container);
    document.getElementById('personaSaveBtn').onclick = () => {
      if (!posterDataUrl) return;
      const a = document.createElement('a'); a.href = posterDataUrl; a.download = 'VKeys-听歌人格海报.png'; a.click();
      UI.toast('已开始下载人格海报 PNG');
    };
  }

  function drawRadar(scores) {
    const c = document.getElementById('reportRadar');
    if (!c) return;
    const dpr = window.devicePixelRatio || 1;
    const w = c.clientWidth || 700, h = 300;
    c.width = w * dpr; c.height = h * dpr;
    const ctx = c.getContext('2d'); ctx.scale(dpr, dpr);
    const cx = w / 2, cy = h / 2 + 6, R = 104;
    const ac = Store.accentHex();
    function hex(r) {
      ctx.beginPath();
      for (let i = 0; i < 6; i++) {
        const a = Math.PI / 180 * (-90 + i * 60);
        const x = cx + r * Math.cos(a), y = cy + r * Math.sin(a);
        if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
      }
      ctx.closePath();
    }
    for (let ring = 1; ring <= 4; ring++) { hex(R * ring / 4); ctx.strokeStyle = 'rgba(150,160,195,0.25)'; ctx.lineWidth = 1; ctx.stroke(); }
    ctx.font = '12px sans-serif'; ctx.textAlign = 'center';
    for (let i = 0; i < 6; i++) {
      const a = Math.PI / 180 * (-90 + i * 60);
      ctx.beginPath(); ctx.moveTo(cx, cy); ctx.lineTo(cx + R * Math.cos(a), cy + R * Math.sin(a)); ctx.strokeStyle = 'rgba(150,160,195,0.2)'; ctx.stroke();
      ctx.fillStyle = getComputedStyle(document.body).getPropertyValue('--sub').trim() || '#a5aecb';
      ctx.fillText(NAMES[i] + ' ' + scores[i], cx + (R + 42) * Math.cos(a), cy + (R + 38) * Math.sin(a) + 4);
    }
    ctx.beginPath();
    scores.forEach((s, i) => {
      const a = Math.PI / 180 * (-90 + i * 60), r = R * s / 100;
      const x = cx + r * Math.cos(a), y = cy + r * Math.sin(a);
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    });
    ctx.closePath();
    ctx.fillStyle = ac + '44'; ctx.fill();
    ctx.strokeStyle = ac; ctx.lineWidth = 2.5; ctx.stroke();
  }

  function renderPoster(st) {
    const c = document.createElement('canvas'); c.width = 1080; c.height = 1400;
    const ctx = c.getContext('2d');
    const g = ctx.createLinearGradient(0, 0, 1080, 1400);
    g.addColorStop(0, '#181d33'); g.addColorStop(1, '#332347');
    ctx.fillStyle = g; ctx.fillRect(0, 0, 1080, 1400);
    ctx.fillStyle = Store.accentHex();
    ctx.font = 'bold 32px sans-serif'; ctx.fillText('VKeys 音乐 · 听歌人格报告', 70, 115);
    ctx.fillStyle = '#fff'; ctx.font = 'bold 74px sans-serif';
    ctx.fillText('「' + ARCH[st.best] + '」', 70, 275);
    ctx.font = '28px sans-serif'; ctx.fillStyle = 'rgba(255,255,255,0.78)';
    wrapText(ctx, DESC[st.best], 70, 350, 920, 44);
    for (let i = 0; i < 6; i++) {
      const y = 560 + i * 92;
      ctx.fillStyle = '#fff'; ctx.font = '28px sans-serif'; ctx.fillText(NAMES[i], 70, y);
      ctx.fillStyle = 'rgba(255,255,255,0.12)'; ctx.fillRect(260, y - 24, 660, 32);
      ctx.fillStyle = Store.accentHex(); ctx.fillRect(260, y - 24, Math.max(10, st.scores[i] * 6.6), 32);
      ctx.fillStyle = '#fff'; ctx.font = '24px sans-serif'; ctx.fillText(String(st.scores[i]), 940, y);
    }
    ctx.fillStyle = 'rgba(255,255,255,0.6)'; ctx.font = '26px sans-serif';
    ctx.fillText(`平均节奏 ${st.avgBpm ? st.avgBpm.toFixed(0) : '—'} BPM  ·  基于本机音频分析`, 70, 1290);
    posterDataUrl = c.toDataURL('image/png');
    const box = document.getElementById('posterBox');
    if (box) box.innerHTML = `<img src="${posterDataUrl}" class="posterImg" />`;
  }

  async function analyzeRecent(container) {
    if (analyzing) return;
    const list = Store.recent().slice(0, 8);
    if (!list.length) { UI.toast('最近播放还是空的，先去听几首歌再生成画像吧'); return; }
    analyzing = true; render(container);
    const btn = document.getElementById('radarAnalyzeBtn');
    for (let i = 0; i < list.length; i++) {
      if (btn) btn.textContent = `正在后台解码分析 ${i + 1}/${list.length}…`;
      const s = list[i];
      if (Store.getFeature(s)) continue;
      try {
        const r = await window.vk.resolve(s);
        const buf = await (await fetch(r.proxyUrl)).arrayBuffer();
        const f = await window.AudioAnalyzer.computeFromBuffer(s, buf);
        Store.setFeature(s, f);
      } catch (e) {}
    }
    analyzing = false;
    render(container);
    UI.toast('画像分析完成！');
  }

  function wrapText(ctx, text, x, y, maxW, lh) {
    let line = '', cy = y;
    for (const ch of text) {
      if (ctx.measureText(line + ch).width > maxW && line) { ctx.fillText(line, x, cy); line = ''; cy += lh; }
      line += ch;
    }
    if (line) ctx.fillText(line, x, cy);
  }
  return { render };
})();
