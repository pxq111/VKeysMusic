const U = require('./util');

/** 批量翻译（英文/日文等外语行 -> 中文），参照 LyricsTranslator：MyMemory 优先，Google gtx 兜底。 */
async function translateBatch(texts) {
  const clean = texts.map(t => String(t || '').replace(/\s+/g, ' ').trim()).filter(Boolean);
  if (!clean.length) return texts.map(() => '');
  // MyMemory: 单条 450 字以内按 \n 拼接，行数对齐才采纳
  for (let i = 0; i < clean.length; i += 10) {
    // handled below sequentially in groups to avoid rate limit bursts
  }
  const out = new Array(texts.length).fill('');
  for (let start = 0; start < texts.length; start += 10) {
    const groupIdx = [];
    const groupText = [];
    for (let k = start; k < Math.min(texts.length, start + 10); k++) {
      const t = String(texts[k] || '').replace(/\s+/g, ' ').trim();
      // 纯中文行无需翻译
      const cnRatio = (t.match(/[\u4e00-\u9fa5]/g) || []).length / Math.max(1, t.length);
      if (!t || cnRatio > 0.45 || !/[A-Za-z\u3040-\u30ff]/.test(t)) continue;
      groupIdx.push(k); groupText.push(t);
    }
    if (!groupText.length) continue;
    const joined = groupText.join('\n');
    if (joined.length < 450) {
      let ok = false;
      try {
        const j = await U.reqJson(`https://api.mymemory.translated.net/get?q=${encodeURIComponent(joined)}&langpair=auto|zh-CN`, { timeoutMs: 12000, retries: 0 });
        const tr = j?.responseData?.translatedText || '';
        const lines = tr.split(/\n+/).map(s => U.decodeEntities(s).trim()).filter(Boolean);
        if (lines.length === groupText.length) {
          groupIdx.forEach((idx, k) => out[idx] = lines[k]);
          ok = true;
        }
      } catch (e) {}
      if (!ok) {
        // 逐行 Google gtx 并发兜底
        await Promise.all(groupIdx.map(async (idx, k) => {
          try {
            const r = await U.req(`https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=zh-CN&dt=t&q=${encodeURIComponent(groupText[k])}`, { timeoutMs: 10000, retries: 0 });
            const j = await r.json();
            out[idx] = (j[0] || []).map(seg => seg && seg[0]).filter(Boolean).join('');
          } catch (e) {}
        }));
      }
    } else {
      await Promise.all(groupIdx.map(async (idx, k) => {
        try {
          const r = await U.req(`https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=zh-CN&dt=t&q=${encodeURIComponent(groupText[k])}`, { timeoutMs: 10000, retries: 0 });
          const j = await r.json();
          out[idx] = (j[0] || []).map(seg => seg && seg[0]).filter(Boolean).join('');
        } catch (e) {}
      }));
    }
  }
  return out;
}

module.exports = { translateBatch };
