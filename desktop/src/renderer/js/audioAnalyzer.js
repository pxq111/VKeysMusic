window.AudioAnalyzer = (function () {
  const NOTE = ['C', 'C#', 'D', 'D#', 'E', 'F', 'F#', 'G', 'G#', 'A', 'A#', 'B'];
  const MAJ = [6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88];
  const MIN = [6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17];

  function fft(re, im) {
    const n = re.length;
    for (let i = 1, j = 0; i < n; i++) {
      let bit = n >> 1;
      for (; j & bit; bit >>= 1) j ^= bit;
      j ^= bit;
      if (i < j) { [re[i], re[j]] = [re[j], re[i]]; [im[i], im[j]] = [im[j], im[i]]; }
    }
    for (let len = 2; len <= n; len <<= 1) {
      const ang = -2 * Math.PI / len;
      const wr = Math.cos(ang), wi = Math.sin(ang);
      const half = len >> 1;
      for (let i = 0; i < n; i += len) {
        let cwr = 1, cwi = 0;
        for (let j = 0; j < half; j++) {
          const a = i + j, b = a + half;
          const tr = re[b] * cwr - im[b] * cwi, ti = re[b] * cwi + im[b] * cwr;
          re[b] = re[a] - tr; im[b] = im[a] - ti;
          re[a] += tr; im[a] += ti;
          const nwr = cwr * wr - cwi * wi; cwi = cwr * wi + cwi * wr; cwr = nwr;
        }
      }
    }
  }
  function pearson(a, b) {
    const ma = a.reduce((s, x) => s + x, 0) / a.length, mb = b.reduce((s, x) => s + x, 0) / b.length;
    let num = 0, da = 0, db = 0;
    for (let i = 0; i < a.length; i++) { const x = a[i] - ma, y = b[i] - mb; num += x * y; da += x * x; db += y * y; }
    return (da && db) ? num / Math.sqrt(da * db) : 0;
  }

  async function computeFromBuffer(songKeyMeta, buf) {
    const tmpCtx = new (window.AudioContext || window.webkitAudioContext)();
    const decoded = await tmpCtx.decodeAudioData(buf.slice(0));
    const origSr = decoded.sampleRate;
    const totalSec = decoded.duration;
    const startSec = Math.max(0, Math.min(Math.floor(totalSec * 0.3), Math.floor(totalSec - 62)));
    const winSec = Math.max(15, Math.min(60, Math.floor(totalSec - startSec)));
    const ch = decoded.getChannelData(0);
    const off = Math.floor(startSec * origSr);
    const len = Math.min(ch.length - off, winSec * origSr);
    const targetSr = 16000;
    const n = Math.floor(len * targetSr / origSr);
    const pcm = new Float32Array(n);
    for (let i = 0; i < n; i++) pcm[i] = ch[off + Math.floor(i * origSr / targetSr)];
    try { tmpCtx.close(); } catch (e) {}

    const frameN = Math.floor(targetSr * 0.5);
    const frames = Math.floor(n / frameN);
    const rms = new Float32Array(frames);
    let maxR = 0.0001, sumSq = 0;
    for (let f = 0; f < frames; f++) {
      let s = 0;
      for (let i = f * frameN; i < (f + 1) * frameN; i++) s += pcm[i] * pcm[i];
      const r = Math.sqrt(s / frameN);
      rms[f] = r; if (r > maxR) maxR = r;
      sumSq += r * r;
    }
    const energy = Array.from(rms, r => +(r / maxR).toFixed(3));
    const avgE = Math.sqrt(sumSq / Math.max(1, frames));
    let dynSum = 0; for (const r of energy) dynSum += (r - avgE / maxR) * (r - avgE / maxR);
    const dyn = Math.sqrt(dynSum / Math.max(1, energy.length));
    const dbEst = (20 * Math.log10(Math.max(0.001, maxR * 0.5))).toFixed(1);

    const envHop = 256;
    const envLen = Math.floor(n / envHop);
    const env = new Float32Array(envLen);
    for (let i = 0; i < envLen; i++) {
      let s = 0;
      for (let j = 0; j < envHop; j += 8) s += Math.abs(pcm[i * envHop + j]);
      env[i] = s;
    }
    const onset = new Float32Array(envLen);
    for (let i = 1; i < envLen; i++) { const d = env[i] - env[i - 1]; onset[i] = d > 0 ? d : 0; }
    const envSr = targetSr / envHop;
    let bestBpm = 100, bestCorr = -1;
    for (let lag = Math.round(envSr * 60 / 170); lag <= Math.round(envSr * 60 / 50); lag++) {
      let c = 0;
      for (let i = 0; i + lag < envLen; i += 2) c += onset[i] * onset[i + lag];
      if (c > bestCorr) { bestCorr = c; bestBpm = 60 / (lag / envSr); }
    }
    if (bestBpm < 72) bestBpm *= 2;
    const bpm = Math.round(bestBpm * 10) / 10;

    const chroma = new Float64Array(12);
    const N = 4096;
    let centroidNum = 0, magTotal = 0;
    for (let f = 0; f < 70; f++) {
      const st = Math.floor(f * (n / 75));
      if (st + N > n) break;
      const re = new Float64Array(N), im = new Float64Array(N);
      for (let i = 0; i < N; i++) re[i] = pcm[st + i] * (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
      fft(re, im);
      for (let k = Math.max(1, Math.floor(65 * N / targetSr)); k < Math.floor(1000 * N / targetSr); k++) {
        const mag = Math.hypot(re[k], im[k]);
        const freq = k * targetSr / N;
        centroidNum += freq * mag; magTotal += mag;
        const midi = Math.round(69 + 12 * Math.log2(freq / 440));
        chroma[((midi % 12) + 12) % 12] += mag;
      }
    }
    let bestConf = -2, keyName = '—';
    for (let r = 0; r < 12; r++) {
      const rot = arr => arr.map((_, i) => arr[(i - r + 12) % 12]);
      const cj = pearson(chroma, rot(MAJ));
      if (cj > bestConf) { bestConf = cj; keyName = NOTE[r] + ' 大调'; }
      const cm = pearson(chroma, rot(MIN));
      if (cm > bestConf) { bestConf = cm; keyName = NOTE[r] + ' 小调'; }
    }
    const centroid = magTotal ? centroidNum / magTotal : 400;

    const pitchMidi = new Array(frames).fill(0);
    const win = Math.min(4096, frameN * 2);
    for (let f = 0; f < frames; f++) {
      if (rms[f] / maxR < 0.12) continue;
      const st = Math.floor(f * frameN + (frameN - win) / 2);
      const a = Math.max(0, Math.min(n - win, st));
      const minLag = Math.floor(targetSr / 900), maxLag = Math.ceil(targetSr / 80);
      let bestL = 0, bestC = 0;
      for (let l = minLag; l <= maxLag; l++) {
        let c = 0;
        for (let i = 0; i < win - l; i += 3) c += pcm[a + i] * pcm[a + i + l];
        if (c > bestC) { bestC = c; bestL = l; }
      }
      if (bestL > 0) {
        let energyW = 0; for (let i = 0; i < win; i += 3) energyW += pcm[a + i] * pcm[a + i];
        if (bestC / Math.max(1, energyW) > 0.35) {
          const f0 = targetSr / bestL;
          pitchMidi[f] = +(69 + 12 * Math.log2(f0 / 440)).toFixed(1);
        }
      }
    }
    const validP = pitchMidi.filter(x => x > 0);
    const lo = validP.length ? Math.min(...validP) : 0, hi = validP.length ? Math.max(...validP) : 0;
    const timbreMain = centroid > 900 ? '高频清亮' : (centroid < 420 ? '低频浑厚' : (avgE > 0.14 ? '厚实有力' : '均衡耐听'));
    return {
      bpm: bpm > 35 && bpm < 220 ? bpm : 0,
      keyName, keyConf: Math.max(0, Math.round((bestConf + 1) * 50)),
      rangeText: validP.length ? ('MIDI ' + Math.round(lo) + '–' + Math.round(hi)) : '音高较少',
      octaveSpanText: validP.length ? ('跨度约 ' + ((hi - lo) / 12).toFixed(1) + ' 个八度') : '伴奏为主',
      loudnessDb: dbEst + ' dB', dynamicText: (dyn * 100).toFixed(1),
      timbreMain, timbreSub: '谱质心约 ' + Math.round(centroid) + ' Hz',
      startSec, windowSec: winSec, energy, pitchMidi
    };
  }
  return { computeFromBuffer };
})();
