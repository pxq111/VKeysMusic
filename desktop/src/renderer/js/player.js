window.Player = (function () {
  const audio = new Audio();
  audio.crossOrigin = 'anonymous';
  audio.preload = 'auto';
  const PRESETS = [
    { name: '原声 / 关闭', g: [0, 0, 0, 0, 0] },
    { name: '流行', g: [-1, 3, 4, 3, -1] },
    { name: '摇滚', g: [5, 3, -1, 3, 5] },
    { name: '古典', g: [4, 2, 0, 3, 4] },
    { name: '电子', g: [5, 3, 0, 2, 4] },
    { name: '人声突出', g: [-2, -2, 4, 5, 2] },
    { name: '自定义', g: [0, 0, 0, 0, 0] }
  ];

  let ctx = null, srcNode = null, filters = [], gainNode = null;
  let fadeFactor = 1, sleepFactor = 1;
  const state = {
    queue: [], index: -1, currentSong: null, playing: false,
    mode: 'order', // order 顺序 / loop 列表循环 / single 单曲 / random 随机
    resolving: false, label: '', playError: '',
    lyrics: [], lyricRaw: '', activeIdx: -1, transLoading: false, lyricVer: 0, lyricLoading: false
  };
  let playToken = 0;
  let failUrls = [];
  const listeners = { ui: [], lyric: [], change: [] };

  function on(ev, fn) { listeners[ev].push(fn); }
  function emit(ev, arg) { listeners[ev].forEach(fn => { try { fn(arg); } catch (e) {} }); }
  function baseVol() { return Math.max(0, Math.min(1, Store.settings().vol / 100)); }
  function updateGain() {
    const v = baseVol() * sleepFactor * fadeFactor;
    if (gainNode && ctx) gainNode.gain.setTargetAtTime(Math.max(0.0005, v), ctx.currentTime, 0.04);
    audio.volume = gainNode ? 1 : baseVol();
  }

  function ensureAudioGraph() {
    if (ctx) { if (ctx.state === 'suspended') ctx.resume(); return; }
    try {
      const AC = window.AudioContext || window.webkitAudioContext;
      ctx = new AC();
      srcNode = ctx.createMediaElementSource(audio);
      const freqs = [60, 230, 910, 3600, 14000];
      filters = freqs.map(f => {
        const b = ctx.createBiquadFilter();
        b.type = 'peaking'; b.frequency.value = f; b.Q.value = 1.0; b.gain.value = 0;
        return b;
      });
      gainNode = ctx.createGain();
      let prev = srcNode;
      for (const b of filters) { prev.connect(b); prev = b; }
      prev.connect(gainNode);
      gainNode.connect(ctx.destination);
      applyEq();
      audio.volume = 1;
    } catch (e) {
      ctx = null;
      audio.volume = baseVol();
    }
  }

  function applyEq() {
    const s = Store.settings();
    const g = s.eqPreset === 6 ? (s.eqCustom || [0, 0, 0, 0, 0]) : (PRESETS[s.eqPreset] || PRESETS[0]).g;
    if (filters.length === 5) filters.forEach((f, i) => f.gain.value = g[i] || 0);
  }
  function eqPresets() { return PRESETS; }
  function setEqPreset(idx, customArr) {
    Store.setSetting('eqPreset', idx);
    if (customArr) Store.setSetting('eqCustom', customArr);
    applyEq(); emit('ui');
  }

  async function doFadeOut() {
    const ms = Number(Store.settings().crossfadeMs || 0);
    if (!state.playing || ms <= 0) { fadeFactor = 1; return; }
    const dur = Math.min(450, ms);
    const start = performance.now();
    await new Promise(res => {
      function step(now) {
        const t = Math.min(1, (now - start) / dur);
        fadeFactor = Math.max(0.02, 1 - t);
        updateGain();
        if (t < 1) requestAnimationFrame(step); else res();
      }
      requestAnimationFrame(step);
    });
  }
  function fadeIn() {
    fadeFactor = 0.05;
    const start = performance.now();
    const dur = Math.min(450, Number(Store.settings().crossfadeMs || 0) || 180);
    function step(now) {
      const t = Math.min(1, (now - start) / dur);
      fadeFactor = t;
      updateGain();
      if (t < 1) requestAnimationFrame(step); else { fadeFactor = 1; updateGain(); }
    }
    requestAnimationFrame(step);
  }

  async function playAt(idx) {
    if (idx < 0 || idx >= state.queue.length) return;
    const token = ++playToken;
    ensureAudioGraph();
    await doFadeOut();
    if (token !== playToken) return;

    state.index = idx;
    const song = state.queue[idx];
    state.currentSong = song;
    state.playError = '';
    state.resolving = true;
    state.lyrics = []; state.activeIdx = -1; state.lyricVer++;
    emit('ui'); emit('change', song); emit('lyric');

    if (song.localPath) {
      audio.src = 'file:///' + String(song.localPath).replace(/\\/g, '/');
      audio.playbackRate = Store.settings().speed || 1;
      try {
        await audio.play();
        if (token !== playToken) return;
        state.playing = true; state.resolving = false; state.label = '本地文件';
        sleepFactor = 1; updateGain(); fadeIn();
        Store.pushRecent(song);
        emit('ui'); emit('change', song);
      } catch (e) { state.playing = false; state.resolving = false; emit('ui'); UI.toast('本地文件读取失败'); }
      return;
    }

    let lastErr = null;
    const tried = new Set(failUrls);
    for (let attempt = 0; attempt < 4; attempt++) {
      if (token !== playToken) return;
      try {
        const r = await window.vk.resolve(song, { excludeUrls: Array.from(tried) });
        if (token !== playToken) return;
        if (tried.has(r.url)) { continue; }
        tried.add(r.url); failUrls.push(r.url);
        state.label = r.label || '桌面直连';
        emit('ui');
        audio.src = r.proxyUrl;
        audio.playbackRate = Store.settings().speed || 1;
        await audio.play();
        state.playing = true;
        state.resolving = false;
        sleepFactor = 1; updateGain(); fadeIn();
        Store.pushRecent(song);
        emit('ui'); emit('change', song);
        // 拉歌词
        state.lyricLoading = true; emit('lyric');
        window.vk.lyric(song).then(l => {
          state.lyricLoading = false;
          if (token !== playToken) return;
          state.lyricRaw = l.raw || '';
          state.lyrics = l.lines || [];
          state.lyricVer++;
          emit('lyric'); pushOverlay(); emit('ui');
        }).catch(() => { state.lyricLoading = false; state.lyricVer++; emit('lyric'); });
        // 播放稳定 4 秒后在后台预热音轨参数特征（音乐档案与雷达共用缓存）
        setTimeout(() => {
          if (state.currentSong === song && state.playing) backgroundAnalyze(song);
        }, 4000);
        return;
      } catch (e) {
        lastErr = e;
        // resolve 返回失败时记录（这里 r 作用域内已加 tried 排除换源重试）
      }
    }
    // 若 4 次循环都因 url 重复 continue，则尝试不带排除的酷我通道重试一次
    if (token === playToken) {
      try {
        const r = await window.vk.resolve(song, { excludeSources: ['vkeys'], excludeUrls: Array.from(tried) });
        audio.src = r.proxyUrl;
        await audio.play();
        state.playing = true; state.resolving = false; state.label = r.label; fadeIn();
        Store.pushRecent(song);
        emit('ui'); emit('change', song);
        return;
      } catch (e2) { lastErr = e2; }
    }
    state.resolving = false; state.playing = false;
    state.playError = (lastErr && lastErr.message) || '音源解析失败';
    emit('ui');
    if (window.UI && window.UI.toast) window.UI.toast('播放失败：' + state.playError + '（可点「换源」再试）');
  }

  function playList(songs, startIdx = 0) {
    if (!songs || !songs.length) { if (window.UI) UI.toast('这个歌单还没有歌曲'); return; }
    state.queue = songs.slice();
    failUrls = [];
    playAt(Math.max(0, Math.min(startIdx, state.queue.length - 1)));
  }
  function addToQueue(song) {
    state.queue.push(song); emit('ui');
  }
  function toggle() {
    ensureAudioGraph();
    if (!state.currentSong) return;
    if (audio.paused) {
      audio.play().then(() => { state.playing = true; updateGain(); emit('ui'); }).catch(() => {});
    } else {
      audio.pause(); state.playing = false; emit('ui');
    }
  }
  function next(auto = false) {
    if (!state.queue.length) return;
    let ni = state.index + 1;
    if (state.mode === 'random') ni = Math.floor(Math.random() * state.queue.length);
    else if (state.mode === 'single' && auto) ni = state.index;
    if (ni >= state.queue.length) {
      if (state.mode === 'loop' || state.mode === 'single') ni = 0;
      else { state.playing = false; audio.pause(); emit('ui'); return; }
    }
    playAt(ni);
  }
  function prev() {
    if (!state.queue.length) return;
    if (audio.currentTime > 3) { audio.currentTime = 0; return; }
    playAt((state.index - 1 + state.queue.length) % state.queue.length);
  }

  // audio events
  audio.addEventListener('ended', () => {
    const sm = Store.settings().sleep;
    if (sm && sm.type === 'track') { clearSleep(); state.playing = false; emit('ui'); return; }
    if (sm && sm.type === 'queue' && state.index >= state.queue.length - 1) { clearSleep(); state.playing = false; emit('ui'); return; }
    next(true);
  });
  audio.addEventListener('error', () => {
    if (state.currentSong && state.playing) {
      failUrls.push(audio.src);
      // 代理地址失败时重新 resolve 排除旧 url 换源
      const s = state.currentSong;
      if (state.playing && !state.resolving) {
        window.vk.resolve(s, { excludeUrls: failUrls }).then(r => {
          audio.src = r.proxyUrl; state.label = r.label; audio.play().catch(() => {}); emit('ui');
        }).catch(() => {});
      }
    }
  });
  audio.addEventListener('timeupdate', () => {
    emit('ui');
    updateLyricPos(); pushOverlay();
  });

  function posMs() { return (audio.currentTime || 0) * 1000 + (Store.settings().lyricOffsetMs || 0); }
  function updateLyricPos() {
    const p = posMs();
    let idx = -1;
    for (let i = 0; i < state.lyrics.length; i++) {
      if (state.lyrics[i].time <= p) idx = i; else break;
    }
    if (idx !== state.activeIdx) { state.activeIdx = idx; emit('lyric'); }
  }

  // sleep timer tick
  setInterval(() => {
    const s = Store.settings().sleep;
    if (!s || s.type !== 'min') { if (sleepFactor !== 1) { sleepFactor = 1; updateGain(); } return; }
    const remain = s.deadline - Date.now();
    if (remain <= 0) {
      clearSleep();
      fadeOutAndPause();
      return;
    }
    if (s.fade5 !== false && remain <= 300000) {
      sleepFactor = Math.max(0.08, remain / 300000);
    } else sleepFactor = 1;
    updateGain();
    emit('ui');
  }, 1000);

  function fadeOutAndPause() {
    const start = performance.now();
    function step(now) {
      const t = Math.min(1, (now - start) / 2000);
      fadeFactor = Math.max(0.01, 1 - t);
      updateGain();
      if (t < 1) requestAnimationFrame(step);
      else {
        audio.pause(); state.playing = false;
        fadeFactor = 1; updateGain(); emit('ui');
      }
    }
    requestAnimationFrame(step);
  }
  function setSleep(type, minutes, fade5 = true) {
    if (!type) { clearSleep(); emit('ui'); return; }
    const obj = type === 'min' ? { type, label: minutes + ' 分钟后停止', deadline: Date.now() + minutes * 60000, fade5 } : { type, label: type === 'track' ? '播完当前曲后停止' : '播完这批歌后停止', fade5 };
    Store.setSetting('sleep', obj);
    emit('ui');
    if (window.UI) UI.toast('睡眠定时已设为：' + obj.label);
  }
  function clearSleep() { Store.setSetting('sleep', null); sleepFactor = 1; fadeFactor = 1; updateGain(); }

  // EQ / speed / volume / translate
  function setSpeed(v) { Store.setSetting('speed', v); audio.playbackRate = v; emit('ui'); }
  function setVol(v) { Store.setSetting('vol', Math.max(0, Math.min(100, v))); updateGain(); emit('ui'); }
  function seekTo(sec) { if (audio.duration) { audio.currentTime = Math.max(0, Math.min(audio.duration, sec)); } emit('ui'); }
  async function translateLyrics() {
    if (state.transLoading || !state.lyrics.length) return;
    state.transLoading = true; emit('lyric');
    try {
      const trs = await window.vk.translate(state.lyrics.map(l => l.text));
      state.lyrics.forEach((l, i) => l.trans = trs[i] || l.trans || '');
      Store.setSetting('lyricTrans', true);
    } catch (e) { if (window.UI) UI.toast('翻译请求失败，可稍后再试'); }
    state.transLoading = false; emit('lyric');
  }

  // desktop overlay push
  let overlayEnabled = false;
  function pushOverlay() {
    const s = Store.settings();
    const cur = state.lyrics[state.activeIdx];
    const nxt = state.lyrics[state.activeIdx + 1];
    const style = s.overlayStyle || { fontSize: 28, color: Store.accentHex(), nextLine: true, opacity: 0.94 };
    if (!style.color || style.followAccent !== false) style.color = Store.accentHex();
    window.vk.overlay.sendLyric({
      playing: state.playing && overlayEnabled,
      title: state.currentSong && state.currentSong.title,
      text: cur ? cur.text : '',
      trans: (s.lyricTrans !== false && cur && cur.trans) ? cur.trans : '',
      nextText: nxt ? nxt.text : '',
      style
    });
  }
  async function setOverlayEnabled(on) {
    overlayEnabled = !!on;
    await window.vk.overlay.enable(overlayEnabled);
    pushOverlay(); emit('ui');
  }
  function isOverlayEnabled() { return overlayEnabled; }
  function setOverlayStyle(style) {
    const s = Store.settings();
    s.overlayStyle = { ...(s.overlayStyle || {}), ...style };
    Store.setSetting('overlayStyle', s.overlayStyle);
    window.vk.overlay.setStyle(s.overlayStyle);
    pushOverlay(); emit('ui');
  }

  // background feature analysis for Music DNA & report
  let bgBusy = false;
  async function backgroundAnalyze(song) {
    if (bgBusy || !song || Store.getFeature(song)) return;
    bgBusy = true;
    try {
      const r = await window.vk.resolve(song);
      const resp = await fetch(r.proxyUrl, { signal: AbortSignal.timeout(30000) });
      const buf = await resp.arrayBuffer();
      const f = await window.AudioAnalyzer.computeFromBuffer(song, buf);
      Store.setFeature(song, f);
      emit('change', state.currentSong);
    } catch (e) {} finally { bgBusy = false; }
  }

  return {
    audio, state, on, playAt, playList, addToQueue, toggle, next, prev,
    seekTo, setSpeed, setVol, setSleep, clearSleep, translateLyrics,
    eqPresets, applyEq, setEqPreset, setOverlayEnabled, isOverlayEnabled, setOverlayStyle, pushOverlay,
    duration() { return audio.duration || (state.currentSong && state.currentSong.durationSec) || 0; },
    position() { return audio.currentTime || 0; },
    removeFromQueue(i) { if (i === state.index) return; state.queue.splice(i, 1); if (i < state.index) state.index--; emit('ui'); },
    clearQueue() { state.queue = state.currentSong ? [state.currentSong] : []; state.index = state.currentSong ? 0 : -1; emit('ui'); },
    cycleMode() { const order = ['order', 'loop', 'single', 'random']; state.mode = order[(order.indexOf(state.mode) + 1) % order.length]; emit('ui'); return state.mode; }
  };
})();
