window.RingtoneView = (function () {
  let previewHandler = null;

  function fmt(sec) { sec = Math.max(0, Math.floor(sec || 0)); return Math.floor(sec / 60) + ':' + String(sec % 60).padStart(2, '0'); }

  function encodeSliceWav(decoded, startSec, lenSec) {
    const sr = decoded.sampleRate;
    const chCount = Math.max(1, Math.min(2, decoded.numberOfChannels));
    const chs = [];
    for (let c = 0; c < chCount; c++) chs.push(decoded.getChannelData(c));
    const from = Math.max(0, Math.floor(startSec * sr));
    const to = Math.min(chs[0].length, Math.floor((startSec + lenSec) * sr));
    const frames = Math.max(1, to - from);
    const fadeIn = Math.floor(0.6 * sr), fadeOut = Math.floor(1.2 * sr);
    const out = new Float32Array(frames * chCount);
    for (let i = 0; i < frames; i++) {
      let g = 1;
      if (i < fadeIn) g = Math.min(g, i / Math.max(1, fadeIn));
      const rem = frames - 1 - i;
      if (rem < fadeOut) g = Math.min(g, rem / Math.max(1, fadeOut));
      for (let c = 0; c < chCount; c++) out[i * chCount + c] = chs[c][from + i] * g;
    }
    const buf = new ArrayBuffer(44 + out.length * 2);
    const dv = new DataView(buf);
    const ws = (off, s) => { for (let i = 0; i < s.length; i++) dv.setUint8(off + i, s.charCodeAt(i)); };
    ws(0, 'RIFF'); dv.setUint32(4, 36 + out.length * 2, true); ws(8, 'WAVE');
    ws(12, 'fmt '); dv.setUint32(16, 16, true); dv.setUint16(20, 1, true); dv.setUint16(22, chCount, true);
    dv.setUint32(24, sr, true); dv.setUint32(28, sr * chCount * 2, true);
    dv.setUint16(32, chCount * 2, true); dv.setUint16(34, 16, true);
    ws(36, 'data'); dv.setUint32(40, out.length * 2, true);
    let off = 44;
    for (let i = 0; i < out.length; i++) {
      const v = Math.max(-1, Math.min(1, out[i]));
      dv.setInt16(off, v < 0 ? v * 32768 : v * 32767, true);
      off += 2;
    }
    const u8 = new Uint8Array(buf);
    let bin = ''; const CH = 0x8000;
    for (let i = 0; i < u8.length; i += CH) bin += String.fromCharCode.apply(null, u8.subarray(i, Math.min(u8.length, i + CH)));
    return btoa(bin);
  }

  function stopPreviewAudio() {
    if (previewHandler) {
      try { window.Player.audio.removeEventListener('timeupdate', previewHandler); } catch (e) {}
      previewHandler = null;
    }
    try { window.Player.audio.pause(); } catch (e) {}
  }

  async function open() {
    stopPreviewAudio();
    const song = window.Player.state.currentSong;
    if (!song) { window.UI.toast('先播放一首歌再打开铃声工坊'); return; }
    let startSec = Math.min(60, (song.durationSec || 210) * 0.33);
    let lenSec = 30;
    let marks = window.SectionMarks.getCached(song);

    window.UI.modal(`<div class="mTitle">高潮铃声工坊</div>
      <div class="mSub">${window.UI.esc(song.title)} · ${window.UI.esc(song.artist)}</div>
      <div class="mBtnRow" style="justify-content:flex-start">
        <button class="btnSec" id="rtSegChorus">副歌片段</button>
        <button class="btnPri" id="rtSegClimax">高潮片段</button>
      </div>
      <div id="rtStartLabel" style="font-size:12.5px;margin:8px 0 4px"></div>
      <input id="rtStart" type="range" min="0" max="200" value="${Math.round(startSec)}" style="width:100%" />
      <div style="display:flex;gap:8px;margin:10px 0">
        <span style="font-size:12px;color:var(--sub)">片段长度：</span>
        <button class="btnSec" id="rt15" style="padding:4px 12px;font-size:12px">15 秒</button>
        <button class="btnPri" id="rt30" style="padding:4px 12px;font-size:12px">30 秒</button>
      </div>
      <div id="rtStatus" style="font-size:12px;color:var(--sub);line-height:1.6;min-height:32px">正在分析全曲能量以定位副歌与高潮…</div>
      <div class="mBtnRow">
        <button class="btnSec" id="rtPreviewBtn">试听片段</button>
        <button class="btnPri" id="rtExportBtn">导出铃声 (.wav)</button>
        <button class="btnSec" onclick="UI.closeModal()">关闭</button>
      </div>`);

    const slider = document.getElementById('rtStart');
    const lbl = document.getElementById('rtStartLabel');
    const durMax = () => Math.max(1, Math.round(song.durationSec || 210) - lenSec - 2);
    const refresh = () => {
      slider.max = durMax(); slider.value = Math.round(startSec);
      lbl.textContent = `开始时间 ${fmt(startSec)}（拖动可微调秒数）`;
      document.getElementById('rt15').className = lenSec === 15 ? 'btnPri' : 'btnSec';
      document.getElementById('rt30').className = lenSec === 30 ? 'btnPri' : 'btnSec';
      document.getElementById('rtSegChorus').className = marks && Math.abs(startSec - marks.chorusSec) < 1 ? 'btnPri' : 'btnSec';
      document.getElementById('rtSegClimax').className = marks && Math.abs(startSec - marks.climaxSec) < 1 ? 'btnPri' : 'btnSec';
    };
    refresh();
    slider.oninput = () => { startSec = Number(slider.value); refresh(); };
    document.getElementById('rt15').onclick = () => { lenSec = 15; startSec = Math.min(startSec, durMax()); refresh(); };
    document.getElementById('rt30').onclick = () => { lenSec = 30; startSec = Math.min(startSec, durMax()); refresh(); };
    document.getElementById('rtSegChorus').onclick = () => { startSec = marks ? marks.chorusSec : Math.round((song.durationSec || 210) * 0.28); refresh(); };
    document.getElementById('rtSegClimax').onclick = () => { startSec = marks ? marks.climaxSec : Math.round((song.durationSec || 210) * 0.65); refresh(); };

    try {
      const r = await window.SectionMarks.ensureDecoded(song);
      marks = r.marks || marks;
      const st = document.getElementById('rtStatus');
      if (!st) return;
      startSec = marks ? marks.chorusSec : startSec; // 默认放副歌起点方便先听旋律；可点高潮一键切
      document.getElementById('rtSegChorus').className = 'btnPri';
      document.getElementById('rtSegClimax').className = 'btnSec';
      refresh();
      if (marks) st.textContent = `本地能量分析：副歌约 ${fmt(marks.chorusSec)} 开始 · 高潮约 ${fmt(marks.climaxSec)} 开始。导出为无损 16-bit WAV（首尾带淡入淡出，手机可再设铃声）。`;
      else st.textContent = '已加载音频，可直接拖动选择起点裁剪导出（带淡入淡出）。';
    } catch (e) {
      const st = document.getElementById('rtStatus');
      if (st) st.textContent = '音频预分析未完成（可重试）：' + (e.message || '源获取失败');
    }

    document.getElementById('rtPreviewBtn').onclick = () => {
      stopPreviewAudio();
      const a = window.Player.audio;
      a.currentTime = startSec;
      a.play().catch(() => {});
      previewHandler = () => {
        if (!document.getElementById('rtPreviewBtn')) { stopPreviewAudio(); return; }
        if (a.currentTime >= startSec + lenSec) { stopPreviewAudio(); window.UI.toast('试听片段结束'); }
      };
      a.addEventListener('timeupdate', previewHandler);
      window.UI.toast(`正在试听 ${fmt(startSec)} 起的 ${lenSec} 秒`);
    };

    document.getElementById('rtExportBtn').onclick = async () => {
      const btn = document.getElementById('rtExportBtn');
      btn.disabled = true; btn.textContent = '正在导出…';
      try {
        const r = await window.SectionMarks.ensureDecoded(song);
        const b64 = encodeSliceWav(r.decoded, startSec, lenSec);
        const name = (song.title + '_' + Math.round(startSec) + 's.wav').replace(/[\\/:*?"<>|]/g, '_');
        const res = await window.vk.saveBuffer(name, b64);
        if (res && res.ok) window.UI.toast('已导出铃声：' + res.path);
        else window.UI.toast('已取消保存');
      } catch (e) {
        window.UI.toast('导出失败：' + (e.message || '音频尚未加载'));
      } finally {
        const b2 = document.getElementById('rtExportBtn');
        if (b2) { b2.disabled = false; b2.textContent = '导出铃声 (.wav)'; }
      }
    };
  }

  return { open };
})();
