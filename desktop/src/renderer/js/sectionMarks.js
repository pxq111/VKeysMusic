window.SectionMarks = (function () {
  const LS_KEY = 'vk_sec_marks_v1';
  const inflight = {};
  let cacheMap = null;
  let lastDecoded = { key: '', decoded: null };
  let decodeCtx = null;

  function keyOf(s) { return ((s.mid || s.id || s.title) || '') + '|' + (s.title || '') + '|' + (s.artist || ''); }
  function store() {
    if (cacheMap) return cacheMap;
    try { cacheMap = JSON.parse(localStorage.getItem(LS_KEY) || '{}') || {}; } catch (e) { cacheMap = {}; }
    return cacheMap;
  }
  function saveCache(key, m) {
    const o = store();
    o[key] = { chorusSec: m.chorusSec, climaxSec: m.climaxSec, durationSec: m.durationSec };
    const ks = Object.keys(o);
    if (ks.length > 160) delete o[ks[0]];
    try { localStorage.setItem(LS_KEY, JSON.stringify(o)); } catch (e) {}
  }
  function getCached(song) {
    if (!song) return null;
    return store()[keyOf(song)] || null;
  }

  function avg(a, from, to) {
    if (to <= from) return 0;
    let s = 0;
    for (let i = from; i < to; i++) s += a[i];
    return s / (to - from);
  }

  // 与安卓 SectionMarks.computeFromRms 完全一致
  function computeFromRms(rms, durSec) {
    const n = Math.min(rms.length, durSec);
    if (n < 24) return null;
    const sm = new Float32Array(n);
    for (let i = 0; i < n; i++) {
      const a = Math.max(0, i - 1), b = Math.min(n - 1, i + 1);
      let s = 0;
      for (let j = a; j <= b; j++) s += rms[j];
      sm[i] = s / (b - a + 1);
    }
    let mean = 0;
    for (let i = 0; i < n; i++) mean += rms[i];
    mean /= n;

    const lo = Math.max(12, Math.floor(durSec * 0.20));
    const hi = Math.min(n - 2, Math.floor(durSec * 0.92));
    let peakIdx = lo;
    for (let i = lo; i <= hi; i++) if (sm[i] > sm[peakIdx]) peakIdx = i;
    const peak = sm[peakIdx];
    let climax = peakIdx;
    while (climax > lo && sm[climax - 1] >= peak * 0.84 && sm[climax - 1] >= mean * 1.08) climax--;
    if (peakIdx - climax > 40) climax = Math.max(lo, peakIdx - 20);

    const cLo = Math.max(16, Math.floor(durSec * 0.14));
    const cHi = Math.min(Math.floor(durSec * 0.62), climax - 15, n - 12);
    let chorus = -1, bestRatio = 0;
    for (let t = cLo; t <= cHi; t += 2) {
      const prev = avg(rms, Math.max(0, t - 12), t);
      const next = avg(rms, t, Math.min(n, t + 10));
      if (prev > 1e-3 && next >= prev * 1.18 && next >= mean * 1.06) {
        const ratio = next / prev;
        if (chorus < 0) { chorus = t; bestRatio = ratio; }
        else if (t - chorus <= 16 && ratio > bestRatio) { chorus = t; bestRatio = ratio; }
      }
    }
    if (chorus < 0) chorus = Math.max(12, climax - 50);
    if (chorus >= climax - 6) {
      climax = Math.min(n - 3, chorus + Math.max(10, Math.floor(durSec * 0.16)));
      if (chorus >= climax - 5) chorus = Math.max(5, climax - 15);
    }
    const cl = (v, a, b) => Math.max(a, Math.min(b, v));
    return { chorusSec: cl(chorus, 0, durSec - 10), climaxSec: cl(climax, 5, durSec - 5), durationSec: durSec };
  }

  function computeMarks(decoded) {
    const durSec = Math.floor(decoded.duration);
    const sr = decoded.sampleRate;
    const ch0 = decoded.getChannelData(0);
    const ch1 = decoded.numberOfChannels > 1 ? decoded.getChannelData(1) : null;
    const rms = new Float32Array(durSec);
    const step = Math.max(1, Math.floor(sr / 4000));
    for (let s = 0; s < durSec; s++) {
      const from = s * sr, to = Math.min(ch0.length, from + sr);
      let sum = 0, cnt = 0;
      for (let i = from; i < to; i += step) {
        const v = ch1 ? (ch0[i] + ch1[i]) * 0.5 : ch0[i];
        sum += v * v; cnt++;
      }
      rms[s] = cnt ? Math.sqrt(sum / cnt) : 0;
    }
    return computeFromRms(rms, durSec);
  }

  async function ensureDecoded(song) {
    if (!song) throw new Error('当前没有播放歌曲');
    const key = keyOf(song);
    if (lastDecoded.decoded && lastDecoded.key === key) {
      return { decoded: lastDecoded.decoded, marks: getCached(song) || computeMarks(lastDecoded.decoded) };
    }
    if (inflight[key]) return inflight[key];
    inflight[key] = (async () => {
      try {
        const r = await window.vk.resolve(song);
        const resp = await fetch(r.proxyUrl, { signal: AbortSignal.timeout(35000) });
        const buf = await resp.arrayBuffer();
        if (!decodeCtx) decodeCtx = new (window.AudioContext || window.webkitAudioContext)();
        const decoded = await decodeCtx.decodeAudioData(buf);
        const marks = computeMarks(decoded);
        if (marks) saveCache(key, marks);
        lastDecoded = { key, decoded };
        return { decoded, marks };
      } finally { delete inflight[key]; }
    })();
    return inflight[key];
  }

  function getMarks(song) {
    const c = getCached(song);
    if (c) return Promise.resolve(c);
    return ensureDecoded(song).then(r => r.marks);
  }

  return { getCached, getMarks, ensureDecoded };
})();
