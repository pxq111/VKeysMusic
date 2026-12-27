window.Views = (function () {
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); }
  function fmt(sec) {
    sec = Math.max(0, Math.floor(sec || 0));
    return Math.floor(sec / 60) + ':' + String(sec % 60).padStart(2, '0');
  }
  function el(tag, cls, html) {
    const d = document.createElement(tag);
    if (cls) d.className = cls;
    if (html !== undefined) d.innerHTML = html;
    return d;
  }

  /** 6 列歌曲表格（序号 / 封面 / 歌名 / 歌手 / 时长 / 操作），支持整表点击播放 */
  function songTable(songs, opts = {}) {
    const wrap = el('div', 'songList');
    if (!songs.length) { wrap.innerHTML = '<div class="emptyBox">没有找到匹配的歌曲</div>'; return wrap; }
    const queue = opts.queue || songs;
    const curSong = window.Player.state.currentSong;
    songs.forEach((s, idx) => {
      const row = el('div', 'songRow');
      const inQueueIdx = queue.indexOf(s);
      const isCur = curSong && curSong.title === s.title && curSong.artist === s.artist;
      if (isCur) row.classList.add('playing');
      const isLiked = Store.isLiked(s);
      row.innerHTML = `
        <div class="idx">${isCur ? '<span class="accent">♪</span>' : String(opts.indexOffset !== undefined ? opts.indexOffset + idx + 1 : idx + 1)}</div>
        <img class="sThumb" src="${esc(s.cover)}" alt="" />
        <div class="sTitle" title="${esc(s.title)}">${esc(s.title)}${s.pay ? `<span class="sTag">VIP</span>` : ''}${s.localPath ? '<span class="sTag">本地</span>' : ''}</div>
        <div class="sArtist">${esc(s.artist)}</div>
        <div class="sTime">${s.durationSec ? fmt(s.durationSec) : (opts.label || '▶')}</div>
        <div class="sActions">
          <button class="miniBtn likeB ${isLiked ? 'accent' : ''}" title="收藏/取消红心">${isLiked ? '♥' : '♡'}</button>
          <button class="miniBtn addB" title="加入歌单">＋</button>
          <button class="miniBtn playB" title="播放">▶</button>
        </div>`;
      const playThis = () => {
        const realIdx = queue.indexOf(s);
        if (opts.singlePlay) window.Player.playList([s], 0);
        else if (inQueueIdx >= 0) window.Player.playList(queue, inQueueIdx);
        else window.Player.playList(queue.length ? queue : [s], Math.max(0, realIdx));
      };
      row.querySelector('.sThumb').onclick = playThis;
      row.querySelector('.sTitle').onclick = playThis;
      row.querySelector('.playB').onclick = playThis;
      row.querySelector('.sArtist').onclick = () => App.openArtist(s.artist);
      row.querySelector('.likeB').onclick = (e) => {
        const now = Store.toggleLike(s);
        e.target.textContent = now ? '♥' : '♡';
        e.target.classList.toggle('accent', now);
        if (App.route.name === 'home' && App.route.params.tab === 'liked') App.refresh();
      };
      row.querySelector('.addB').onclick = () => App.addSongToPlaylistDialog(s);
      wrap.appendChild(row);
    });
    return wrap;
  }

  function playlistCard(pl, onOpen, onPlay) {
    const card = el('div', 'card');
    const n = pl.songs ? pl.songs.length : 0;
    card.innerHTML = `<img class="cardImg" src="${esc(pl.cover || 'assets/genres/genre_pop.jpg')}" alt="" />
      <div class="cardTitle" title="${esc(pl.name)}">${esc(pl.name)}</div>
      <div class="cardSub">${n ? n + ' 首曲目' : esc(pl.sub || '歌单')} · 点击打开</div>`;
    card.onclick = onOpen;
    return card;
  }

  /** 歌单详情页（含搜索框 + 歌手筛选 + 管理/分享） */
  function renderPlaylistDetail(container, info) {
    // info: {key, name, cover, songs, customPlId, sub}
    let q = '', artistFilter = '';
    const isCustom = !!info.customPlId;
    const plWrap = el('div');
    const banner = el('div', 'plBanner');
    banner.innerHTML = `
      <img class="plCover" src="${esc(info.cover || (info.songs[0] && info.songs[0].cover) || 'assets/genres/genre_pop.jpg')}" />
      <div class="plInfo">
        <div class="plName">${esc(info.name)}</div>
        <div class="plMeta">${info.songs.length} 首曲目 · ${esc(info.sub || (isCustom ? '本地歌单' : '精选歌单'))}</div>
        <div class="btnRow" id="plBtns">
          <button class="btnPri" id="plPlayAll">▶ 播放全部</button>
          <button class="btnSec" id="plManage">管理 / 重排</button>
          <button class="btnSec" id="plShare">分享口令 / 卡片</button>
        </div>
      </div>`;
    plWrap.appendChild(banner);

    const fb = el('div', 'filterBar');
    const input = el('input'); input.placeholder = `在「${info.name}」里搜索歌名或歌手…`; input.value = q;
    const chips = el('div', ''); chips.style.cssText = 'display:flex;gap:6px;flex-wrap:wrap;';
    fb.appendChild(input);
    fb.appendChild(chips);
    plWrap.appendChild(fb);

    const listHolder = el('div');
    plWrap.appendChild(listHolder);
    container.appendChild(plWrap);

    function getAll() {
      if (isCustom) { const p = Store.findPlaylist(info.customPlId); return p ? p.songs : []; }
      if (info.key === 'liked') return Store.liked();
      if (info.key === 'recent') return Store.recent();
      return info.songs || [];
    }

    function refreshList() {
      const all = getAll();
      const lq = q.trim().toLowerCase();
      const shown = all.filter(s => {
        if (artistFilter && !(s.artist || '').includes(artistFilter)) return false;
        if (lq && !((s.title + ' ' + s.artist).toLowerCase().includes(lq))) return false;
        return true;
      });
      listHolder.innerHTML = '';
      listHolder.appendChild(songTable(shown, { queue: shown }));
    }

    function drawChips() {
      chips.innerHTML = '';
      const all = getAll();
      const cnt = {};
      all.forEach(s => { const a = s.artist || '未知歌手'; cnt[a] = (cnt[a] || 0) + 1; });
      const names = Object.keys(cnt).sort((a, b) => cnt[b] - cnt[a]).slice(0, 8);
      const mk = (label, active, cb) => { const b = el('button', 'chipSm' + (active ? ' active' : ''), label); b.onclick = cb; chips.appendChild(b); };
      mk('全部 (' + all.length + ')', !artistFilter, () => { artistFilter = ''; drawChips(); refreshList(); });
      for (const n of names) mk(n, artistFilter === n, () => { artistFilter = artistFilter === n ? '' : n; drawChips(); refreshList(); });
    }

    input.oninput = () => { q = input.value; refreshList(); };
    banner.querySelector('#plPlayAll').onclick = () => {
      const all = getAll();
      window.Player.playList(all, 0);
    };
    banner.querySelector('#plManage').onclick = () => showManageDialog(info, getAll, () => { drawChips(); refreshList(); });
    banner.querySelector('#plShare').onclick = () => showShareDialog(info.name, getAll());
    drawChips(); refreshList();
  }

  /** 歌单管理：BPM 实测体检（不编假数据）+ 排序整理 + 去重 + 删除 */
  function showManageDialog(info, getAll, onDone) {
    const isCustom = !!info.customPlId;
    const m = () => {
      const all = getAll();
      let measured = 0, bpmSum = 0, slow = 0, mid = 0, fast = 0;
      all.forEach(s => { const f = Store.getFeature(s); if (f && f.bpm) { measured++; bpmSum += f.bpm; if (f.bpm < 85) slow++; else if (f.bpm < 115) mid++; else fast++; } });
      const report = `共 ${all.length} 首 · 已实测 BPM ${measured} 首` + (measured ? ` · 平均 ${(bpmSum / measured).toFixed(1)} BPM（慢 ${slow} / 中 ${mid} / 快 ${fast}）` : '。未实测歌曲不编造 BPM，可先点下方补测。');
      UI.modal(`<div class="mTitle">歌单管理 · 排序与整理</div><div class="mSub" id="mgReport">${report}</div>
        <button class="mRow" id="mgAnalyzeBpm">后台实测前 16 首未分析歌曲并按 BPM 重排</button>
        <button class="mRow" id="mgBpm">按已实测 BPM 从慢到快平滑排序</button>
        <button class="mRow" id="mgArtist">按歌手聚类排序（同歌手挨在一起）</button>
        <button class="mRow" id="mgShuffle">随机打乱顺序</button>
        <button class="mRow" id="mgDedup">清除重复曲目</button>
        ${isCustom ? '<button class="mRow" style="color:#ef6a78" id="mgDelete">删除这个本地歌单</button>' : ''}
        <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">关闭</button></div>`);

      function commit(arr, msg, tempOnly) {
        if (isCustom) {
          const p = Store.findPlaylist(info.customPlId);
          if (p) { p.songs = arr; Store.savePlaylist(p); }
          UI.toast(msg + (tempOnly ? '（临时顺序）' : '，顺序已保存'));
        } else {
          info.songs = arr; onDone && onDone();
          UI.toast(msg + '（精选/榜单临时顺序，播放全部按新顺序）');
        }
        onDone && onDone();
      }

      document.getElementById('mgBpm').onclick = () => {
        if (!measured) { UI.toast('还没有实测 BPM 数据，请先点上方后台实测'); return; }
        const sorted = all.slice().sort((a, b) => ((Store.getFeature(a) || {}).bpm || 9999) - ((Store.getFeature(b) || {}).bpm || 9999));
        commit(sorted, '已按实测 BPM 平滑排序'); UI.closeModal();
      };
      document.getElementById('mgAnalyzeBpm').onclick = async () => {
        const btn = document.getElementById('mgAnalyzeBpm');
        const pending = all.filter(s => !Store.getFeature(s)).slice(0, 16);
        for (let i = 0; i < pending.length; i++) {
          if (btn) btn.textContent = `正在后台解码实测 BPM ${i + 1}/${pending.length}…`;
          try {
            const r = await window.vk.resolve(pending[i]);
            const buf = await (await fetch(r.proxyUrl)).arrayBuffer();
            const f = await window.AudioAnalyzer.computeFromBuffer(pending[i], buf);
            Store.setFeature(pending[i], f);
          } catch (e) {}
        }
        const sorted = all.slice().sort((a, b) => ((Store.getFeature(a) || {}).bpm || 9999) - ((Store.getFeature(b) || {}).bpm || 9999));
        commit(sorted, '实测完成并已按 BPM 重排'); UI.closeModal();
      };
      document.getElementById('mgArtist').onclick = () => { commit(all.slice().sort((a, b) => (a.artist || '').localeCompare(b.artist || '', 'zh-CN')), '已按歌手聚类'); UI.closeModal(); };
      document.getElementById('mgShuffle').onclick = () => { const c = all.slice(); for (let i = c.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [c[i], c[j]] = [c[j], c[i]]; } commit(c, '已随机打乱'); UI.closeModal(); };
      document.getElementById('mgDedup').onclick = () => {
        const seen = new Set(), out = [];
        for (const s of all) { const k = (s.mid || s.title) + '|' + s.artist; if (!seen.has(k)) { seen.add(k); out.push(s); } }
        commit(out, `已清除 ${all.length - out.length} 首重复歌曲`); UI.closeModal();
      };
      const delBtn = document.getElementById('mgDelete');
      if (delBtn) delBtn.onclick = () => {
        App.confirmBox('删除歌单', '确定删除本地歌单「' + info.name + '」？此操作不可撤销（红心收藏不受影响）。', () => {
          Store.deletePlaylist(info.customPlId); UI.closeModal(); App.goHome(); UI.toast('歌单已删除');
        });
      };
    };
    m();
  }

  /** 口令分享与清单卡片（VKS1 与手机端完全互通） */
  async function showShareDialog(name, tracks) {
    if (!tracks.length) { UI.toast('空歌单没有可分享的内容'); return; }
    const tok = await window.vk.encodeToken(name, tracks);
    UI.modal(`<div class="mTitle">分享歌单 · 与手机双向互通</div>
      <div class="mSub">把口令文本复制发给好友（同样支持 VKeys 手机版！）。好友在「我的歌单 → 导入外部歌单/口令 → 粘贴 VKS1 口令」即可按原顺序还原曲名与播放信息。</div>
      <textarea class="mInput" readonly style="font-family:Consolas,monospace;font-size:11px">${tok.slice(0, 240)}${tok.length > 240 ? '\n…（完整口令共 ' + tok.length + ' 字符，点下方复制完整文本）' : ''}</textarea>
      <button class="btnPri" id="tokCopy" style="width:100%;margin-bottom:10px">复制完整口令文本（${tok.length} 字符）</button>
      <div class="btnRow">
        <button class="btnSec" id="tokCard">保存分享清单卡片 PNG</button>
        <button class="btnSec" id="tokImportHere">我也粘贴一个口令导入</button>
      </div>
      <div class="mBtnRow"><button class="btnSec" onclick="UI.closeModal()">关闭</button></div>`);
    document.getElementById('tokCopy').onclick = async () => {
      try { await navigator.clipboard.writeText(tok); UI.toast('已复制完整口令，直接粘贴发给好友吧'); }
      catch (e) { UI.toast('剪贴板写入失败，请手动全选文本复制'); }
    };
    document.getElementById('tokImportHere').onclick = () => App.importTokenDialog();
    document.getElementById('tokCard').onclick = () => {
      const c = document.createElement('canvas'); c.width = 1080; c.height = 1440;
      const ctx = c.getContext('2d');
      const g = ctx.createLinearGradient(0, 0, 1080, 1440);
      g.addColorStop(0, '#1a2238'); g.addColorStop(1, '#332447');
      ctx.fillStyle = g; ctx.fillRect(0, 0, 1080, 1440);
      ctx.fillStyle = Store.accentHex(); ctx.font = 'bold 30px sans-serif'; ctx.fillText('VKeys 音乐 · 私藏歌单分享', 70, 105);
      ctx.fillStyle = '#fff'; ctx.font = 'bold 62px sans-serif'; ctx.fillText(name.slice(0, 12), 70, 200);
      ctx.font = '26px sans-serif'; ctx.fillStyle = 'rgba(255,255,255,0.7)'; ctx.fillText('共 ' + tracks.length + ' 首曲目 · 附 VKS1 口令可一键导入', 70, 255);
      let y = 345;
      for (let i = 0; i < Math.min(12, tracks.length); i++) {
        ctx.fillStyle = Store.accentHex(); ctx.font = 'bold 26px sans-serif'; ctx.fillText(String(i + 1).padStart(2, '0'), 70, y);
        ctx.fillStyle = '#fff'; ctx.font = '31px sans-serif';
        const t = (tracks[i].title || '').slice(0, 22);
        ctx.fillText(t, 136, y);
        ctx.fillStyle = 'rgba(255,255,255,0.6)'; ctx.font = '24px sans-serif';
        ctx.fillText((tracks[i].artist || '').slice(0, 10), 800, y);
        y += 66;
      }
      ctx.fillStyle = 'rgba(255,255,255,0.55)'; ctx.font = '24px sans-serif';
      ctx.fillText('导入：VKeys 我的歌单 → 粘贴 VKS1: 分享口令', 70, 1320);
      const a = document.createElement('a'); a.href = c.toDataURL('image/png'); a.download = name + '-歌单卡片.png'; a.click();
      UI.toast('清单卡片已开始下载');
    };
  }

  return { esc, fmt, el, songTable, playlistCard, renderPlaylistDetail, showShareDialog };
})();
