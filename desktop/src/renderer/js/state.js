window.Store = (function () {
  const KEY = 'vk_desktop_store_v1';
  const FKEY = 'vk_desktop_features_v1';
  const DEFAULTS = {
    playlists: [],
    liked: [],
    recent: [],
    settings: {
      themeMode: 'dark', accent: 0, vol: 80, speed: 1,
      lyricFont: 15, lyricOffsetMs: 0, lyricTrans: true,
      crossfadeMs: 400, qualityMode: 1,
      sleep: null, eqPreset: 0, eqCustom: [0, 0, 0, 0, 0]
    }
  };
  let data = JSON.parse(JSON.stringify(DEFAULTS));
  try {
    const raw = localStorage.getItem(KEY);
    if (raw) {
      const j = JSON.parse(raw);
      data = { ...data, ...j, settings: { ...data.settings, ...(j.settings || {}) } };
    }
  } catch (e) {}
  let feats = {};
  try { feats = JSON.parse(localStorage.getItem(FKEY) || '{}'); } catch (e) { feats = {}; }

  function save() {
    try { localStorage.setItem(KEY, JSON.stringify(data)); } catch (e) {}
  }
  function saveFeats() {
    try {
      const keys = Object.keys(feats);
      if (keys.length > 400) keys.slice(0, keys.length - 400).forEach(k => delete feats[k]);
      localStorage.setItem(FKEY, JSON.stringify(feats));
    } catch (e) {}
  }

  const ACCENTS = [
    { name: '薄荷青', c: '#43cfa8' }, { name: '星海蓝', c: '#5b8cff' }, { name: '薰衣紫', c: '#b277ff' },
    { name: '落日橙', c: '#f29d4b' }, { name: '蔷薇粉', c: '#f06292' }, { name: '麦浪金', c: '#e5c158' }
  ];

  function uid() { return 'pl_' + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); }
  function songKey(s) { return (s.mid || '') + '|' + (s.title || '') + '|' + (s.artist || ''); }

  return {
    get data() { return data; },
    settings: () => data.settings,
    saveSettings() { save(); },
    setSetting(k, v) { data.settings[k] = v; save(); },
    ACCENTS,
    accentHex() { return ACCENTS[data.settings.accent % ACCENTS.length].c; },
    applyAccent() {
      const hex = this.accentHex();
      document.documentElement.style.setProperty('--accent', hex);
      const n = parseInt(hex.slice(1), 16);
      const r = (n >> 16) & 255, g = (n >> 8) & 255, b = n & 255;
      document.documentElement.style.setProperty('--accent-soft', `rgba(${r},${g},${b},0.16)`);
      document.body.classList.toggle('light', data.settings.themeMode === 'light');
    },

    playlists() { return data.playlists; },
    findPlaylist(id) { return data.playlists.find(p => p.id === id); },
    createPlaylist(name, songs = []) {
      const pl = { id: uid(), name: name.trim() || '未命名歌单', cover: (songs[0] && songs[0].cover) || '', songs: songs.slice(), createdAt: Date.now() };
      data.playlists.unshift(pl); save(); return pl;
    },
    savePlaylist(pl) {
      const i = data.playlists.findIndex(p => p.id === pl.id);
      if (i >= 0) data.playlists[i] = pl; save();
    },
    deletePlaylist(id) { data.playlists = data.playlists.filter(p => p.id !== id); save(); },
    addToPlaylist(id, song) {
      const p = this.findPlaylist(id);
      if (!p) return false;
      if (!p.songs.some(x => songKey(x) === songKey(song))) p.songs.push(song);
      if (!p.cover && song.cover) p.cover = song.cover;
      save(); return true;
    },
    removeFromPlaylist(id, song) {
      const p = this.findPlaylist(id);
      if (!p) return;
      p.songs = p.songs.filter(x => songKey(x) !== songKey(song));
      save();
    },

    liked() { return data.liked; },
    isLiked(s) { return data.liked.some(x => songKey(x) === songKey(s)); },
    toggleLike(s) {
      if (this.isLiked(s)) data.liked = data.liked.filter(x => songKey(x) !== songKey(s));
      else data.liked.unshift(s);
      save(); return this.isLiked(s);
    },

    recent() { return data.recent.map(x => x.song); },
    pushRecent(s) {
      data.recent = data.recent.filter(x => songKey(x.song) !== songKey(s));
      data.recent.unshift({ song: s, at: Date.now() });
      if (data.recent.length > 200) data.recent.length = 200;
      save();
    },

    getFeature(s) { return feats[s.title + '|' + s.artist] || null; },
    allFeatures() { return Object.values(feats); },
    setFeature(s, f) { feats[s.title + '|' + s.artist] = Object.assign({}, f, { songTitle: s.title, songArtist: s.artist }); saveFeats(); },

    exportJson() { return JSON.stringify({ app: 'VKeysMusic-Desktop', version: 1, exportedAt: Date.now(), playlists: data.playlists, liked: data.liked, settings: data.settings }, null, 2); },
    importJson(text) {
      const j = JSON.parse(text);
      if (!Array.isArray(j.playlists) && !Array.isArray(j.liked)) throw new Error('备份文件格式不正确');
      if (Array.isArray(j.playlists)) {
        for (const pl of j.playlists) if (pl && pl.name && Array.isArray(pl.songs)) this.createPlaylist(pl.name + '（备份导入）', pl.songs);
      }
      if (Array.isArray(j.liked)) for (const s of j.liked) if (s && s.title && !this.isLiked(s)) data.liked.push(s);
      save();
      return { playlists: data.playlists.length, liked: data.liked.length };
    },
    clearAll() { localStorage.removeItem(KEY); localStorage.removeItem(FKEY); location.reload(); }
  };
})();
