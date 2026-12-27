const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36';
const MOBILE_UA = 'okhttp/5.1.0';
const DALVIK_UA = 'Dalvik/2.1.0 (Linux; U; Android 13; Pixel 6 Build/TQ3A.230901.001)';

async function req(url, opts = {}) {
  const ms = opts.timeoutMs || 12000;
  const retries = opts.retries === undefined ? 1 : opts.retries;
  let lastErr = null;
  for (let i = 0; i <= retries; i++) {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), ms);
    try {
      const r = await fetch(url, {
        method: opts.method || 'GET',
        headers: { 'User-Agent': UA, ...(opts.headers || {}) },
        body: opts.body,
        redirect: opts.redirect || 'follow',
        signal: ctrl.signal
      });
      clearTimeout(timer);
      return r;
    } catch (e) {
      clearTimeout(timer);
      lastErr = e;
      if (i < retries) await new Promise(r => setTimeout(r, 350));
    }
  }
  throw lastErr || new Error('网络请求失败');
}

async function reqJson(url, opts = {}) {
  const r = await req(url, opts);
  if (!r.ok) throw new Error('HTTP ' + r.status);
  return await r.json();
}

async function reqText(url, opts = {}) {
  const r = await req(url, opts);
  if (!r.ok) throw new Error('HTTP ' + r.status);
  return await r.text();
}

function decodeEntities(s) {
  return String(s || '')
    .replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&#(\d+);/g, (_, n) => String.fromCharCode(Number(n)));
}

function cleanHtml(s) {
  return decodeEntities(s).replace(/<[^>]*>/g, '').replace(/\s+/g, ' ').trim();
}

function mainArtist(artist) {
  return String(artist || '').split(/[/&,;，、]/)[0].trim();
}

function searchKeyword(title, artist) {
  let cleaned = String(title || '')
    .replace(/[\(（\[【][^\)）\]】]*[\)）\]】]/g, ' ')
    .replace(/\s+-\s+.*$/, ' ')
    .replace(/\s+/g, ' ').trim();
  if (!cleaned) cleaned = String(title || '').trim();
  return (cleaned + ' ' + mainArtist(artist)).trim();
}

function norm(s) {
  let t = cleanHtml(s).toLowerCase();
  t = t.replace(/[\(（\[【][^\)）\]】]*[\)）\]】]/g, '');
  t = t.replace(/[\s\-–—_·.，。！？!?、'’"“”:：]/g, '');
  return t;
}

function hasLiveOrCoverTag(s) {
  const t = cleanHtml(s);
  return /(live|现场|翻唱|cover|伴奏|纯享|dj版|降调|加速|铃声)/i.test(t);
}

/** Port of SongMatch scoring (0 means reject). */
function matchScore(target, cTitle, cArtist, cAlbum, cDurMs) {
  const tt = norm(target.title);
  const ct = norm(cTitle);
  if (!tt || !ct || tt !== ct) return 0;
  let score = 55;
  let artistHit = false;
  const parts = String(target.artist || '').split(/[/&,;，、]/).map(x => norm(x)).filter(Boolean);
  const ca = norm(cArtist);
  for (const p of parts) if (p && ca.includes(p)) { artistHit = true; break; }
  if (artistHit) score += 35;
  if (target.album && cAlbum && norm(target.album) === norm(cAlbum)) score += 10;
  const expected = (target.durationSec || 0) * 1000;
  if (expected > 0 && cDurMs > 0) {
    const d = Math.abs(expected - cDurMs);
    if (d > 30000) return 0;
    if (d > 12000) score -= 20;
    else if (d <= 2500) score += 6;
  }
  if (hasLiveOrCoverTag(cTitle) && !hasLiveOrCoverTag(target.title)) score -= 18;
  return score;
}

module.exports = { UA, MOBILE_UA, DALVIK_UA, req, reqJson, reqText, cleanHtml, decodeEntities, mainArtist, searchKeyword, norm, matchScore, hasLiveOrCoverTag };
