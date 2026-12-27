window.Pages = (function () {
  const { esc, fmt, el, songTable, playlistCard } = window.Views;
  const TABS = ['推荐', '排行榜', '我的歌单', '热门歌手', '分类曲风', 'AI 推荐'];
  const SCENES = [
    { name: '华语经典精选', sub: '国语流行 · 回味金曲', kw: '华语 经典 老歌', img: 'assets/genres/genre_mandarin.jpg' },
    { name: '周杰伦精选', sub: '前奏一响青春回来', kw: '周杰伦', img: 'assets/genres/genre_pop.jpg' },
    { name: '林俊杰情歌', sub: '行走的 CD 机', kw: '林俊杰', img: 'assets/genres/genre_pop.jpg' },
    { name: '古风国风', sub: '戏腔 · 江湖 · 诗意', kw: '古风 国风', img: 'assets/genres/genre_classical.jpg' },
    { name: '粤语经典', sub: '港乐黄金时代', kw: '粤语 经典', img: 'assets/genres/genre_cantonese.jpg' },
    { name: '摇滚与乐队', sub: '热血现场与呐喊', kw: '摇滚 乐队', img: 'assets/genres/genre_rock.jpg' },
    { name: '说唱嘻哈', sub: '节奏与态度', kw: '说唱 hip hop', img: 'assets/genres/genre_rap.jpg' },
    { name: '民谣与轻音', sub: '安静听歌的夜晚', kw: '民谣', img: 'assets/genres/genre_folk.jpg' }
  ];

  function tabBar(activeIdx, onPick) {
    const bar = el('div', 'tabsRow');
    TABS.forEach((t, i) => {
      const b = el('button', 'tabChip' + (i === activeIdx ? ' active' : ''), t);
      b.onclick = () => onPick(i);
      bar.appendChild(b);
    });
    return bar;
  }

  async function renderHome(c, tabIdx) {
    c.innerHTML = '';
    c.appendChild(tabBar(tabIdx, (i) => App.go('home', { tab: i })));
    if (tabIdx === 0) renderRecommend(c);
    else if (tabIdx === 1) await renderCharts(c);
    else if (tabIdx === 2) renderMyPlaylists(c);
    else if (tabIdx === 3) renderArtists(c);
    else if (tabIdx === 4) renderGenres(c);
    else if (tabIdx === 5) await renderTasteRadio(c);
  }

  async function renderRecommend(c) {
    const rec = Store.recent();
    const hero = el('div', 'hero');
    hero.innerHTML = `<div><div class="heroTitle">把喜欢的音乐，放在 Windows 桌面上</div>
      <div class="heroSub">支持酷我原版直连、VKeys 音源与网易云回退；歌单口令与手机版双向互通；自带桌面歌词、音乐档案、听感雷达与十项听歌工具。</div></div>
      <button class="btnPri" id="heroPlayTop">▶ 立即播放今日热歌</button>`;
    c.appendChild(hero);
    hero.querySelector('#heroPlayTop').onclick = async () => {
      UI.toast('正在拉取今日热歌…');
      try { const ch = await window.vk.charts(); if (ch[0] && ch[0].songs.length) { window.Player.playList(ch[0].songs, 0); UI.toast('已播放：' + ch[0].name); } } catch (e) { UI.toast('榜单拉取失败'); }
    };

    c.appendChild(sectionHead('精选场景 · 一点即听'));
    const g = el('div', 'grid');
    SCENES.forEach(sc => {
      const card = el('div', 'card');
      card.innerHTML = `<img class="cardImg" src="${sc.img}" alt="" /><div class="cardTitle">${esc(sc.name)}</div><div class="cardSub">${esc(sc.sub)}</div>`;
      card.onclick = () => App.openScene(sc);
      g.appendChild(card);
    });
    c.appendChild(g);

    if (rec.length) {
      c.appendChild(sectionHead('最近常听', '全部 ›', () => App.go('recent')));
      c.appendChild(songTable(rec.slice(0, 12), { queue: rec, label: '常听' }));
    } else {
      c.appendChild(sectionHead('热门歌手直通车'));
      const ag = el('div', 'artistGrid');
      window.VK_ARTISTS.slice(0, 12).forEach(a => ag.appendChild(artistCard(a)));
      c.appendChild(ag);
    }
  }

  function sectionHead(title, rightText, rightCb) {
    const h = el('div', 'sectionHead');
    const t = el('div', 'sectionTitle', esc(title));
    h.appendChild(t);
    if (rightText) { const r = el('button', 'linkBtn', rightText); if (rightCb) r.onclick = rightCb; h.appendChild(r); }
    return h;
  }

  function artistCard(a) {
    const d = el('div', 'artistCard');
    d.innerHTML = `<img class="artistAvatar" src="${esc(a.local || a.cover)}" alt="" loading="lazy" onerror="this.src='${esc(a.cover)}'" />
      <div class="artistName">${esc(a.name)}</div><div class="cardSub">热门歌曲</div>`;
    d.onclick = () => App.openArtist(a.name);
    return d;
  }

  function renderArtists(c) {
    c.appendChild(sectionHead('热门歌手 · 66 位精选写真', ''));
    const ag = el('div', 'artistGrid');
    window.VK_ARTISTS.forEach(a => ag.appendChild(artistCard(a)));
    c.appendChild(ag);
    c.appendChild(sectionHead('歌曲风格 · 按曲风听歌', `${window.VK_GENRES.length} 种曲风`));
    renderGenres(c);
  }

  function renderGenres(c) {
    const gg = el('div', 'genreGrid');
    window.VK_GENRES.forEach(g => {
      const card = el('div', 'genreCard');
      card.innerHTML = `<img src="${esc(g.img)}" alt="" /><div class="gMask"></div><div class="gLabel">${esc(g.label)}</div>`;
      card.onclick = () => App.openSearchPlaylist(g.label + ' · 曲风', g.key);
      gg.appendChild(card);
    });
    c.appendChild(gg);
  }

  async function renderCharts(c) {
    c.appendChild(sectionHead('QQ 音乐实时榜单', '点击卡片查看完整歌单'));
    const loading = el('div', 'emptyBox', '正在拉取实时榜单…');
    c.appendChild(loading);
    try {
      const charts = await window.vk.charts();
      loading.remove();
      const g = el('div', 'grid');
      charts.forEach(ch => {
        if (!ch.songs.length) return;
        const card = el('div', 'card');
        const preview = ch.songs.slice(0, 3).map((s, i) => `${i + 1}. ${esc(s.title)}`).join('<br/>');
        card.innerHTML = `<img class="cardImg" src="${esc(ch.cover || (ch.songs[0] && ch.songs[0].cover))}" alt="" />
          <div class="cardTitle">${esc(ch.name || ch.label)}</div>
          <div class="cardSub" style="line-height:1.6;white-space:normal;margin-top:6px">${preview}</div>`;
        card.onclick = () => App.openPlaylistInfo({ key: 'chart_' + ch.id, name: ch.name || ch.label, cover: ch.cover, songs: ch.songs, sub: 'QQ 实时榜单' });
        g.appendChild(card);
      });
      c.appendChild(g);
    } catch (e) { loading.textContent = '榜单拉取失败，请检查网络后重试'; }
  }

  function renderMyPlaylists(c) {
    const head = el('div', 'sectionHead');
    head.innerHTML = '<div class="sectionTitle">我的歌单与收藏</div>';
    const btnRow = el('div', 'btnRow');
    const bNew = el('button', 'btnPri', '＋ 新建歌单'); bNew.style.height = '32px'; bNew.onclick = () => App.importEntryDialog('create');
    const bImp = el('button', 'btnSec', '导入链接 / 口令'); bImp.style.height = '32px'; bImp.onclick = () => App.importEntryDialog('import');
    btnRow.appendChild(bNew); btnRow.appendChild(bImp); head.appendChild(btnRow);
    c.appendChild(head);

    const fixed = [
      { name: '我喜欢的音乐', songs: Store.liked(), cover: 'assets/genres/genre_rap.jpg', sub: '红心收藏 · 实时同步', onOpen: () => App.openPlaylistInfo({ key: 'liked', name: '我喜欢的音乐', cover: '', songs: Store.liked(), sub: '红心收藏 · 实时同步' }) },
      { name: '最近播放', songs: Store.recent(), cover: 'assets/genres/genre_light.jpg', sub: '最近听过的歌', onOpen: () => App.go('recent') }
    ];
    const g = el('div', 'grid');
    fixed.forEach(f => {
      const card = playlistCard(f, f.onOpen);
      card.querySelector('.cardSub').textContent = f.songs.length + ' 首 · ' + f.sub;
      g.appendChild(card);
    });
    Store.playlists().forEach(pl => {
      g.appendChild(playlistCard(pl, () => App.openPlaylistById(pl.id)));
    });
    c.appendChild(g);
    if (!Store.playlists().length) {
      const tip = el('div', 'muted', '提示：点歌手或歌曲行尾「＋」可以把歌曲收进自建歌单；也可以导入 QQ / 网易云 / B 站公开收藏夹链接，或粘贴好友的 VKS1: 口令。');
      tip.style.cssText = 'margin-top:16px;font-size:12px;line-height:1.8';
      c.appendChild(tip);
    }
  }

  async function renderTasteRadio(c) {
    c.appendChild(sectionHead('口味精选电台', '按你最近常听的歌手自动挑歌'));
    const base = Store.recent().slice(0, 5);
    const seedArtists = base.length ? base.map(s => s.artist).filter(Boolean) : ['周杰伦', '林俊杰', '陈奕迅'];
    const box = el('div', 'emptyBox', '正在按你的口味串烧挑歌…');
    c.appendChild(box);
    try {
      const seed = seedArtists[Math.floor(Math.random() * seedArtists.length)] || '周杰伦';
      const songs = await window.vk.search(seed + ' 热门');
      box.remove();
      if (!songs.length) { c.appendChild(el('div', 'emptyBox', '暂时没抓到推荐曲目，稍后再试')); return; }
      c.appendChild(sectionHead(`以「${seed}」为核心的口味歌单 · ${songs.length} 首`, '换一批', () => App.refresh()));
      const br = el('div', 'btnRow'); br.style.marginBottom = '14px';
      const p1 = el('button', 'btnPri', '▶ 播放全部'); p1.onclick = () => window.Player.playList(songs, 0);
      const p2 = el('button', 'btnSec', '保存为我的歌单'); p2.onclick = () => { const pl = Store.createPlaylist('口味电台 · ' + seed, songs); UI.toast('已保存歌单「' + pl.name + '」'); };
      br.appendChild(p1); br.appendChild(p2); c.appendChild(br);
      c.appendChild(songTable(songs, { queue: songs }));
    } catch (e) { box.textContent = '生成失败，请检查网络'; }
  }

  function renderLocal(c) {
    c.innerHTML = '';
    const files = Store.settings().localFiles || [];
    const hero = el('div', 'hero');
    hero.innerHTML = `<div><div class="heroTitle">本地音乐</div><div class="heroSub">导入电脑硬盘里的 MP3 / FLAC / WAV / M4A 文件直接播放，离线也能听；同时软件会自动缓存你听过的网络歌曲。</div></div>
      <button class="btnPri" id="pickLocalBtn">＋ 导入电脑音频文件</button>`;
    c.appendChild(hero);
    hero.querySelector('#pickLocalBtn').onclick = async () => {
      const picked = await window.vk.pickLocalAudio();
      if (picked && picked.length) {
        const cur = Store.settings().localFiles || [];
        const paths = new Set(cur.map(x => x.localPath));
        const merged = cur.concat(picked.filter(x => !paths.has(x.localPath)));
        Store.setSetting('localFiles', merged);
        renderLocal(c);
        UI.toast('已导入 ' + picked.length + ' 个本地音频文件');
      }
    };
    if (files.length) {
      c.appendChild(sectionHead(`已导入本地文件（${files.length}）`));
      c.appendChild(songTable(files, { queue: files }));
    } else c.appendChild(el('div', 'emptyBox', '还没有导入本地文件<br/>点击右上角「导入电脑音频文件」试试，或者直接用网络曲库听歌'));
  }

  function renderRecent(c) {
    c.innerHTML = '';
    const list = Store.recent();
    const sh = sectionHead(`最近播放（${list.length}）`);
    if (list.length) {
      const clr = el('button', 'btnSec', '清空记录'); clr.style.height = '30px'; clr.style.fontSize = '12px';
      clr.onclick = () => { Store.data.recent = []; Store.saveSettings(); renderRecent(c); };
      sh.appendChild(clr);
    }
    c.appendChild(sh);
    if (!list.length) { c.appendChild(el('div', 'emptyBox', '还没有播放记录，去首页或搜索页点一首歌吧')); return; }
    c.appendChild(songTable(list, { queue: list }));
  }

  function renderMine(c) {
    c.innerHTML = '';
    const set = Store.settings();
    function group(title, rows) {
      c.appendChild(el('div', 'mineGroupTitle', esc(title)));
      const card = el('div', 'settingCard');
      rows.forEach(r => {
        const row = el('div', 'setRow');
        row.innerHTML = `<div><div>${esc(r.label)}</div>${r.sub ? `<div class="setSub">${esc(r.sub)}</div>` : ''}</div><div class="setVal">${esc(r.val || '')} ›</div>`;
        row.onclick = r.cb; card.appendChild(row);
      });
      c.appendChild(card);
    }
    group('外观与歌词', [
      { label: '外观与歌词设置', sub: '主题色 · 深浅色 · 歌词字号偏移 · 桌面悬浮歌词', val: Store.ACCENTS[set.accent].name, cb: () => App.appearanceDialog() }
    ]);
    group('播放与数据', [
      { label: '音频增强（均衡器）', sub: '5 段 EQ 调节与预设，复用桌面 WebAudio 实时生效', val: App.eqPresetName(), cb: () => App.eqDialog() },
      { label: '音质与省流 / 缓存管理', sub: '本地自动缓存策略与缓存目录说明', val: ['省流', '标准', '高品'][set.qualityMode || 1], cb: () => App.qualityDialog() },
      { label: '备份与恢复', sub: '歌单、红心、播放偏好导出 JSON 文件或从备份还原', val: '安全合并', cb: () => App.backupDialog() }
    ]);
    group('听歌报告与智能', [
      { label: '听歌报告', sub: '本周听歌概览 · 六维听感雷达 · 听歌人格海报', val: '查看报告', cb: () => App.go('report') },
      { label: '口味精选电台', sub: '按最近常听歌手自动挑 30 首串烧', val: '去收听', cb: () => App.go('home', { tab: 5 }) }
    ]);
    group('应用与支持', [
      { label: '官方网站', sub: '应用内浏览功能介绍、更新日志、FAQ 与多镜像下载', val: 'vkeys-music.pages.dev', cb: () => App.go('website') },
      { label: '歌单分享口令说明', sub: 'VKS1 口令与 VKeys 手机版双向互通', val: '导入口令', cb: () => App.importTokenDialog() },
      { label: '关于与支持 · 快捷键', sub: '版本信息、快捷键、GitHub 发布说明', val: 'v' + (window.VK_DESKTOP_VER || '1.0.0'), cb: () => App.aboutDialog() }
    ]);
  }

  return { renderHome, renderLocal, renderRecent, renderMine };
})();
