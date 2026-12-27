const U = require('./util');
const VKEYS = 'https://api.vkeys.cn';

function parseInterval(s) {
  const m = /(\d+)分(\d+)秒/.exec(String(s || ''));
  if (m) return Number(m[1]) * 60 + Number(m[2]);
  if (/^\d+$/.test(String(s))) return Number(s);
  return 0;
}

function songObj(mid, title, artist, album, cover, durationSec) {
  title = U.cleanHtml(title); artist = U.cleanHtml(artist); album = U.cleanHtml(album);
  return { id: mid || (title + '|' + artist), mid: mid || '', title, artist, album, cover: cover || '', durationSec: durationSec || 0 };
}

function qqCover(albumMid) {
  return albumMid ? `https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg` : '';
}

async function searchQQ(keyword) {
  const q = String(keyword || '').trim();
  if (!q) return [];
  try {
    const j = await U.reqJson(`${VKEYS}/v2/music/tencent?word=${encodeURIComponent(q)}&num=50`, { timeoutMs: 10000, retries: 1 });
    if (j.code === 200 && Array.isArray(j.data) && j.data.length) {
      return j.data.filter(x => x.mid).map(x => songObj(x.mid, x.song, x.singer || (x.singer_list || []).map(s => s.name).join('/'), x.album, x.cover, parseInterval(x.interval)));
    }
  } catch (e) {}
  const j = await U.reqJson(`https://c.y.qq.com/soso/fcgi-bin/client_search_cp?p=1&n=50&w=${encodeURIComponent(q)}&format=json&utf8=1&platform=yqq.json&needNewCode=0`,
    { headers: { Referer: 'https://y.qq.com/', Origin: 'https://y.qq.com' }, timeoutMs: 12000 });
  const list = j?.data?.song?.list || [];
  return list.filter(x => x.songmid).map(x => songObj(x.songmid, x.songname, (x.singer || []).map(s => s.name).join('/'), x.albumname, qqCover(x.albummid), x.interval || 0));
}

/** 曲风搜索（与手机版点击曲风一致：全网搜索关键词） */
async function searchByGenre(keyword) { return searchQQ(keyword); }

/** 酷我公开搜索（返回单引号伪 JSON，仅把结构分隔符旁的单引号换成双引号） */
function parseKuwoPseudo(raw) {
  const s = raw.indexOf('{'); const e = raw.lastIndexOf('}');
  if (s < 0 || e <= s) throw new Error('酷我返回非 JSON');
  let t = raw.slice(s, e + 1);
  t = t.replace(/'(\s*[,:{}\[\]])/g, '"$1').replace(/([{,:]\s*)'/g, '$1"');
  return JSON.parse(t);
}

async function searchKuwoTracks(keyword) {
  const u = `http://search.kuwo.cn/r.s?all=${encodeURIComponent(keyword)}&ft=music&itemset=web_2013&client=kt&pn=0&rn=20&rformat=json&encoding=utf8&vipver=1&_=${Date.now()}`;
  const raw = await U.reqText(u, { headers: { 'User-Agent': U.UA }, timeoutMs: 8000, retries: 1 });
  const j = parseKuwoPseudo(raw);
  return (j.abslist || []).map(x => {
    let rid = String(x.MUSICRID || '');
    if (rid.toLowerCase().startsWith('music_')) rid = rid.slice(6);
    return { rid: rid || String(x.DC_TARGETID || ''), title: U.cleanHtml(x.SONGNAME || x.NAME), artist: U.cleanHtml(x.ARTIST), album: U.cleanHtml(x.ALBUM), durationSec: Number(x.DURATION || 0) };
  }).filter(x => x.rid);
}

async function kuwoCarUrl(rid) {
  const u = `http://nmobi.kuwo.cn/mobi.s?f=web&source=kwplayer_ar_4.4.2.7_B_nuoweida_vh.apk&type=convert_url_with_sign&rid=${encodeURIComponent(rid)}&user=0&br=128kmp3&from=PC`;
  const raw = await U.reqText(u, { headers: { 'User-Agent': U.MOBILE_UA }, timeoutMs: 8000, retries: 1 });
  let j;
  try { j = JSON.parse(raw); } catch { j = parseKuwoPseudo(raw); }
  const data = j && (j.data || (Array.isArray(j) ? j[0] : null));
  const url = (data && (data.url || data.playUrl)) || '';
  if (j.code && Number(j.code) !== 200) throw new Error('kuwo code ' + j.code);
  if (!String(url).startsWith('http')) throw new Error('kuwo 无 url');
  return { url: String(url).replace(/\\u0026/g, '&').replace(/\\\//g, '/'), durationSec: Number(data.duration || 0) };
}

async function neteaseSearch(keyword, limit = 20) {
  const u = `https://music.163.com/api/search/get/web?s=${encodeURIComponent(keyword)}&type=1&offset=0&limit=${limit}`;
  const j = await U.reqJson(u, { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 9000, retries: 1 });
  return (j?.result?.songs || []).map(s => ({ neId: String(s.id), title: U.cleanHtml(s.name), artist: U.cleanHtml((s.artists || []).map(a => a.name).join('/')), album: U.cleanHtml(s.album && s.album.name), cover: (s.album && s.album.picUrl) || '', durationSec: Math.round((s.duration || 0) / 1000), fee: s.fee }));
}

async function vkeysUrlForMid(mid, quality) {
  const j = await U.reqJson(`${VKEYS}/v2/music/tencent/geturl?mid=${encodeURIComponent(mid)}&quality=${quality}`, { timeoutMs: 3500, retries: 0 });
  if (j && j.code === 200 && j.data && typeof j.data.url === 'string' && j.data.url.startsWith('http')) {
    const kbps = parseInt(String(j.data.kbps || '0'), 10);
    // RS020 前缀 / 超低码率 = 官方试听片段（28kbps 约30s），不能当正片返回
    if (j.data.url.includes('/RS020') || (kbps > 0 && kbps < 64)) return '';
    return j.data.url;
  }
  return '';
}

async function qixianUrlForMid(mid, durSec) {
  const KEY = '199c87dfb00e56ff8fd604c8adadafcece8f08d490a327ba78067bc1a3736663';
  const j = await U.reqJson(`https://cyapi.top/API/qq_music.php?apikey=${KEY}&type=json&mid=${encodeURIComponent(mid)}&quality=320k`,
    { headers: { 'User-Agent': U.UA }, timeoutMs: 6500, retries: 0 });
  const url = j && typeof j.url === 'string' ? j.url : '';
  if (!url.startsWith('http') || url.includes('/RS020')) return '';
  const d = Number(j.duration || 0);
  if (d > 0 && durSec > 60 && d < durSec - 35) return '';
  return url;
}

/**
 * 多通道音源解析：1) VKeys 精确 mid 直连（免费曲高音质） 2) 酷我车机免VIP通道（原版率高） 3) 网易云+Meting 回退。
 * excludeSources / excludeUrls 供「换源」时跳过上次失败的地址。
 */
async function resolvePlayUrl(song, opts = {}) {
  const excludeUrls = new Set(opts.excludeUrls || []);
  const excludeSources = new Set(opts.excludeSources || []);

  const routeVkeys = async () => {
    if (!song.mid || excludeSources.has('vkeys')) throw new Error('skip vkeys');
    const tries = await Promise.allSettled([vkeysUrlForMid(song.mid, 8), vkeysUrlForMid(song.mid, 1)]);
    for (const r of tries) {
      if (r.status === 'fulfilled' && r.value && !excludeUrls.has(r.value)) {
        return { url: r.value, source: 'vkeys', label: 'VKeys 直连' };
      }
    }
    throw new Error('vkeys empty');
  };

  const routeKuwo = async () => {
    if (excludeSources.has('kuwo_car')) throw new Error('skip kuwo');
    const tracks = await searchKuwoTracks(U.searchKeyword(song.title, song.artist));
    const scored = [];
    for (const t of tracks) {
      const sc = U.matchScore(song, t.title, t.artist, t.album, t.durationSec * 1000);
      if (sc >= 65) scored.push({ t, sc: sc + (!U.hasLiveOrCoverTag(t.title) ? 12 : 0) });
    }
    scored.sort((a, b) => b.sc - a.sc);
    const urls = await Promise.allSettled(scored.slice(0, 4).map(x => kuwoCarUrl(x.t.rid)));
    for (let i = 0; i < urls.length; i++) {
      const r = urls[i];
      if (r.status !== 'fulfilled' || excludeUrls.has(r.value.url)) continue;
      const cd = r.value.durationSec || scored[i] && scored[i].t.durationSec || 0;
      if ((song.durationSec || 0) > 60 && cd > 0 && cd < song.durationSec - 45) continue;
      if (cd > 0 && cd < 18) continue;
      return { url: r.value.url, source: 'kuwo_car', label: '酷我 · 原版' };
    }
    throw new Error('kuwo empty');
  };

  try {
  const routeQixian = async () => {
    if (!song.mid || song.mid.startsWith('local:') || song.mid.startsWith('bili:') || excludeSources.has('qixian')) throw new Error('skip qixian');
    const u = await qixianUrlForMid(song.mid, song.durationSec || 0);
    if (!u || excludeUrls.has(u)) throw new Error('qixian empty');
    return { url: u, source: 'qixian', label: '栖弦 · 320K' };
  };

    return await Promise.any([routeVkeys(), routeQixian(), routeKuwo()]);
  } catch (e) {}

  if (!excludeSources.has('netease_meting')) {
    try {
      const cands = await neteaseSearch(U.searchKeyword(song.title, song.artist), 20);
      const scored = [];
      for (const c of cands) {
        const sc = U.matchScore(song, c.title, c.artist, c.album, c.durationSec * 1000);
        if (sc >= 65) scored.push({ c, sc });
      }
      scored.sort((a, b) => b.sc - a.sc);
      for (const item of scored.slice(0, 4)) {
        const mu = `https://api.injahow.cn/meting/?type=url&server=netease&id=${encodeURIComponent(item.c.neId)}&br=128`;
        if (!excludeUrls.has(mu)) return { url: mu, source: 'netease_meting', label: '网易云回退' };
      }
    } catch (e) {}
  }
  throw new Error('所有音源暂时都没拿到可播放地址，可点「换源」重试');
}

/** 网易云歌词（按歌名歌手匹配） + VKeys 内嵌歌词 */
function yrcToLrc(text) {
  if (!text) return '';
  return String(text).split(/\r?\n/).map(line => {
    const m = /^\[(\d+),\d+\]/.exec(line);
    if (!m) return line;
    const clean = line.replace(/\[[^\]]*\]/g, '').replace(/<[^>]*>/g, '');
    if (!clean.trim()) return '';
    const ms = Number(m[1]);
    const mm = String(Math.floor(ms / 60000)).padStart(2, '0');
    const ss = ((ms % 60000) / 1000).toFixed(2).padStart(5, '0');
    return `[${mm}:${ss}]${clean.trim()}`;
  }).filter(Boolean).join('\n');
}

function parseLrcLines(lrc) {
  const out = [];
  for (const raw of String(lrc || '').split(/\r?\n/)) {
    const m = /\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?\]/.exec(raw);
    if (!m) continue;
    const ms = Number(m[1]) * 60000 + Number(m[2]) * 1000 + (m[3] ? Number(m[3].padEnd(3, '0').slice(0, 3)) : 0);
    const text = raw.replace(/\[\d{1,2}:\d{1,2}(?:[.:]\d{1,3})?\]/g, '').trim();
    if (text) out.push({ time: ms, text });
  }
  out.sort((a, b) => a.time - b.time);
  return out;
}

async function qqOfficialLyric(mid) {
  if (!mid) return { lines: [], raw: '' };
  const u = `https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=${encodeURIComponent(mid)}&g_tk=5381&format=json&inCharset=utf-8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0`;
  const txt = await U.reqText(u, { headers: { Referer: 'https://y.qq.com/', Origin: 'https://y.qq.com', 'User-Agent': U.UA }, timeoutMs: 10000, retries: 1 });
  const clean = txt.replace(/^\w+\(|\);?\s*$/g, '');
  const j = JSON.parse(clean);
  if (Number(j.code) !== 0) return { lines: [], raw: '' };
  const b64L = String(j.lyric || '').replace(/\s+/g, '');
  if (!b64L) return { lines: [], raw: '' };
  const raw = Buffer.from(b64L, 'base64').toString('utf8');
  const main = parseLrcLines(raw);
  if (!main.length) return { lines: [], raw };
  const b64T = String(j.trans || j.tlyric || '').replace(/\s+/g, '');
  if (b64T) {
    try {
      const tl = parseLrcLines(Buffer.from(b64T, 'base64').toString('utf8'));
      for (const line of main) {
        let best = '', bestD = 900;
        for (const t of tl) { const dd = Math.abs(t.time - line.time); if (dd < bestD) { bestD = dd; best = t.text; } }
        line.trans = best;
      }
    } catch (e) {}
  }
  return { lines: main, raw };
}

async function fetchLyric(song) {
  // 1. QQ 官方歌词接口（有 mid 直接拉）
  if (song.mid && !String(song.mid).startsWith('ne_') && !String(song.mid).startsWith('bili_')) {
    try {
      const r = await qqOfficialLyric(song.mid);
      if (r.lines.length) return r;
    } catch (e) {}
  }
  // 2. 无 mid 或上面为空：按歌名歌手搜索匹配 QQ 曲库补 mid 再拉官方歌词（覆盖导入歌）
  let extraMid = '';
  try {
    const hits = await searchQQ(song.title + ' ' + U.mainArtist(song.artist));
    const match = hits.find(h => U.matchScore(song, h.title, h.artist, h.album, h.durationSec * 1000) >= 65) || hits[0];
    if (match && match.mid) extraMid = match.mid;
  } catch (e) {}
  if (extraMid) {
    try {
      const r = await qqOfficialLyric(extraMid);
      if (r.lines.length) return r;
    } catch (e) {}
  }
  // 3. VKeys 内嵌歌词回退
  const vMid = song.mid || extraMid;
  if (vMid && !String(vMid).startsWith('ne_')) {
    try {
      const j = await U.reqJson(`${VKEYS}/v2/music/tencent?mid=${encodeURIComponent(vMid)}&quality=8`, { timeoutMs: 7000, retries: 0 });
      const d = j && j.code === 200 ? j.data : null;
      const raw = (d && (d.yrc || d.lrc || d.lyric)) || '';
      if (raw) {
        const main = parseLrcLines(yrcToLrcOrKeep(raw));
        if (main.length) return { lines: main, raw };
      }
    } catch (e) {}
  }
  // 4. 网易云歌词兜底（放宽到前几个候选中 norm 标题相等的）
  try {
    const cands = await neteaseSearch(song.title + ' ' + U.mainArtist(song.artist), 10);
    const strict = cands.filter(c => U.matchScore(song, c.title, c.artist, c.album, c.durationSec * 1000) >= 65);
    const loose = cands.filter(c => U.norm(c.title) === U.norm(song.title));
    const chosen = strict[0] || loose[0] || cands[0];
    if (chosen) {
      const j = await U.reqJson(`https://music.163.com/api/song/lyric?id=${chosen.neId}&lv=1&kv=1&tv=-1`, { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 8000, retries: 0 });
      const main = parseLrcLines(j?.lrc?.lyric || '');
      if (main.length) {
        const tl = parseLrcLines(j?.tlyric?.lyric || '');
        for (const line of main) {
          let best = '', bestD = 900;
          for (const t of tl) { const dd = Math.abs(t.time - line.time); if (dd < bestD) { bestD = dd; best = t.text; } }
          line.trans = best;
        }
        return { lines: main, raw: j.lrc.lyric };
      }
    }
  } catch (e) {}
  return { lines: [], raw: '' };
}

function yrcToLrcOrKeep(t) {
  return /^\[\d+,\d+\]/m.test(t) ? yrcToLrc(t) : t;
}

module.exports = { songObj, searchQQ, searchByGenre, resolvePlayUrl, fetchLyric, parseLrcLines, neteaseSearch };
