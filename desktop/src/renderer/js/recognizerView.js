window.RecognizerView = (function () {
  let active = null; // { stream, ctx, timer, stop }

  function cleanup() {
    if (!active) return;
    try { active.stop && active.stop(); } catch (e) {}
    try { if (active.stream) active.stream.getTracks().forEach(t => t.stop()); } catch (e) {}
    try { if (active.ctx) active.ctx.close(); } catch (e) {}
    if (active.timer) clearInterval(active.timer);
    active = null;
  }

  function encodeWav16(mono, sr) {
    const n = mono.length;
    const buf = new ArrayBuffer(44 + n * 2);
    const dv = new DataView(buf);
    const ws = (off, s) => { for (let i = 0; i < s.length; i++) dv.setUint8(off + i, s.charCodeAt(i)); };
    ws(0, 'RIFF'); dv.setUint32(4, 36 + n * 2, true); ws(8, 'WAVE');
    ws(12, 'fmt '); dv.setUint32(16, 16, true); dv.setUint16(20, 1, true); dv.setUint16(22, 1, true);
    dv.setUint32(24, sr, true); dv.setUint32(28, sr * 2, true); dv.setUint16(32, 2, true); dv.setUint16(34, 16, true);
    ws(36, 'data'); dv.setUint32(40, n * 2, true);
    let off = 44;
    for (let i = 0; i < n; i++) {
      const v = Math.max(-1, Math.min(1, mono[i]));
      dv.setInt16(off, v < 0 ? v * 32768 : v * 32767, true);
      off += 2;
    }
    return new Uint8Array(buf);
  }

  function resampleLinear(input, inSr, outSr) {
    const ratio = inSr / outSr;
    const len = Math.floor(input.length / ratio);
    const out = new Float32Array(len);
    for (let i = 0; i < len; i++) {
      const pos = i * ratio, a = Math.floor(pos), b = Math.min(input.length - 1, a + 1), f = pos - a;
      out[i] = input[a] * (1 - f) + input[b] * f;
    }
    return out;
  }

  function toB64(u8) {
    let bin = '';
    const CH = 0x8000;
    for (let i = 0; i < u8.length; i += CH) {
      bin += String.fromCharCode.apply(null, u8.subarray(i, Math.min(u8.length, i + CH)));
    }
    return btoa(bin);
  }

  function open() {
    cleanup();
    const token = localStorage.getItem('vk_audd_token') || '';
    window.UI.modal(`<div class="mTitle">听歌识曲</div>
      <div class="mSub">内录模式识别电脑里其他软件（网页/B站/游戏）正在播放的声音；麦克风模式录周围外放。默认走免 Key 公共通道。</div>
      <div class="mBtnRow" style="justify-content:flex-start;margin-bottom:8px">
        <button class="btnPri" id="recLoopBtn">内录电脑声音</button>
        <button class="btnSec" id="recMicBtn">用麦克风听外放</button>
      </div>
      <div style="display:flex;align-items:center;gap:8px;font-size:11px;color:var(--sub);margin-bottom:8px">
        <span>AudD Key（选填）：</span><input id="recToken" class="mInput" style="flex:1;height:28px;font-size:12px" placeholder="免费通道拥挤时填入自己的 Token" value="${window.UI.esc(token)}" />
      </div>
      <div id="recStatus" style="font-size:13px;font-weight:600;padding:8px 0">请选择一种方式开始聆听</div>
      <div id="recResult" class="hidden" style="background:var(--card);border-radius:10px;padding:10px 12px;margin:6px 0;font-size:13px"></div>
      <div id="recList" style="max-height:210px;overflow-y:auto;margin-top:6px"></div>
      <div class="mBtnRow"><button class="btnSec" id="recCancel">关闭</button></div>`);

    document.getElementById('recToken').onchange = (e) => localStorage.setItem('vk_audd_token', e.target.value.trim());
    document.getElementById('recCancel').onclick = () => { cleanup(); window.UI.closeModal(); };
    document.getElementById('recLoopBtn').onclick = () => start('loop');
    document.getElementById('recMicBtn').onclick = () => start('mic');
  }

  async function start(kind) {
    if (active && active.stopEarly) { active.stopEarly(); return; }
    cleanup();
    const st = document.getElementById('recStatus');
    const resBox = document.getElementById('recResult');
    const listBox = document.getElementById('recList');
    if (!st) return;
    resBox.classList.add('hidden'); listBox.innerHTML = '';
    try {
      st.textContent = kind === 'loop' ? '正在请求系统声音内录（Windows 扬声器需正常开启输出）…' : '正在请求麦克风权限…';
      const stream = kind === 'loop'
        ? await navigator.mediaDevices.getDisplayMedia({ video: true, audio: { echoCancellation: false, noiseSuppression: false } })
        : await navigator.mediaDevices.getUserMedia({ audio: true });
      if (kind === 'loop' && stream.getAudioTracks().length === 0) {
        stream.getTracks().forEach(t => t.stop());
        st.textContent = '未捕获到系统声音轨道（当前输出设备可能不支持内录），请改用「用麦克风听外放」';
        return;
      }
      const ctx = new (window.AudioContext || window.webkitAudioContext)();
      await ctx.resume();
      const src = ctx.createMediaStreamSource(stream);
      const ch = Math.min(2, src.channelCount || 2);
      const script = ctx.createScriptProcessor(4096, ch, ch);
      const mute = ctx.createGain(); mute.gain.value = 0;
      src.connect(script); script.connect(mute); mute.connect(ctx.destination);
      const chunks = [];
      script.onaudioprocess = (ev) => {
        const d0 = ev.inputBuffer.getChannelData(0);
        const d1 = ch > 1 ? ev.inputBuffer.getChannelData(1) : d0;
        const mono = new Float32Array(d0.length);
        for (let i = 0; i < d0.length; i++) mono[i] = (d0[i] + d1[i]) * 0.5;
        chunks.push(mono);
      };
      const targetSec = kind === 'loop' ? 10 : 8;
      const t0 = Date.now();
      st.textContent = `正在聆听旋律… 0.0 / ${targetSec} 秒（录满 4 秒可再点上方按钮提前识别）`;

      const finishCapture = () => {
        if (!active || active.finishing) return;
        active.finishing = true;
        const sec = (Date.now() - t0) / 1000;
        try { src.disconnect(); script.disconnect(); mute.disconnect(); } catch (e) {}
        clearInterval(active.timer);
        active.stream.getTracks().forEach(t => t.stop());
        const curCtx = ctx;
        try { curCtx.close(); } catch (e) {}
        if (sec < 3) { active = null; st.textContent = '录音太短（不足 3 秒），请重试'; return; }
        st.textContent = '正在云端比对旋律指纹…';
        let total = 0; chunks.forEach(c => total += c.length);
        const merged = new Float32Array(total);
        let off = 0; chunks.forEach(c => { merged.set(c, off); off += c.length; });
        const wav = encodeWav16(resampleLinear(merged, curCtx.sampleRate, 16000), 16000);
        upload(toB64(wav));
      };

      active = { stream, ctx, timer: null, finishing: false, stopEarly: finishCapture, stop: () => { clearInterval(active && active.timer); } };
      active.timer = setInterval(() => {
        const el = (Date.now() - t0) / 1000;
        const s = document.getElementById('recStatus');
        if (s) s.textContent = `正在聆听旋律… ${Math.min(el, targetSec).toFixed(1)} / ${targetSec} 秒（点上方按钮可提前识别）`;
        if (el >= targetSec) finishCapture();
      }, 200);
    } catch (e) {
      st.textContent = kind === 'loop'
        ? '内录启动失败：' + (e.message || e.name) + '（可改用「用麦克风听外放」）'
        : '麦克风启动失败：' + (e.message || e.name) + '（请检查系统麦克风权限）';
    }
  }

  async function upload(b64) {
    const st = document.getElementById('recStatus');
    try {
      const token = (document.getElementById('recToken') || {}).value || localStorage.getItem('vk_audd_token') || '';
      const r = await window.vk.recognizeAudio(b64, 'clip.wav', 'audio/wav', token);
      if (!st || !document.getElementById('recResult')) return;
      if (!r || !r.ok) { st.textContent = (r && r.error) || '未识别到旋律，请重试'; return; }
      st.textContent = `识别到《${r.title}》— ${r.artist}，正在曲库搜索原版…`;
      const box = document.getElementById('recResult');
      box.innerHTML = `<b>${window.UI.esc(r.title)}</b> · ${window.UI.esc(r.artist)}${r.album ? '<div class="muted" style="font-size:11px;margin-top:2px">' + window.UI.esc(r.album) + '</div>' : ''}`;
      box.classList.remove('hidden');
      const list = await window.vk.search((r.artist + ' ' + r.title).trim());
      if (!list || !list.length) { st.textContent = `识别到「${r.artist} - ${r.title}」，曲库暂未搜到同名版本`; return; }
      st.textContent = '点下面任意一首立即播放（也可换源挑版本）';
      const lb = document.getElementById('recList');
      lb.innerHTML = '';
      list.slice(0, 8).forEach((s, i) => {
        const row = document.createElement('div');
        row.className = 'mRow';
        row.style.display = 'flex'; row.style.alignItems = 'center'; row.style.justifyContent = 'space-between';
        row.innerHTML = `<span style="font-size:12.5px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;max-width:75%">${i === 0 ? '★ ' : ''}${window.UI.esc(s.title)} · ${window.UI.esc(s.artist)}</span><button class="btnPri" style="padding:4px 12px;font-size:12px;flex-shrink:0">播放</button>`;
        row.querySelector('button').onclick = (ev) => { ev.stopPropagation(); window.Player.playList(list.slice(0, 8), i); window.UI.closeModal(); };
        lb.appendChild(row);
      });
    } catch (e) {
      if (st) st.textContent = '识曲失败：' + (e.message || '网络异常');
    }
  }

  return { open };
})();
