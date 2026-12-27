const U = require('./util');
const { songObj, searchQQ } = require('./sources');

function qqCover(albumMid) {
  return albumMid ? `https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg` : '';
}

async function importQqPlaylist(input) {
  const m = String(input || '').match(/(\d{5,})/);
  if (!m) throw new Error('请粘贴 QQ 歌单链接（含歌单数字 ID）');
  const disstid = m[1];
  const u = `https://c.y.qq.com/qzone/fcg-bin/fcg_ucc_getcdinfo_byids_cp.fcg?type=1&json=1&utf8=1&onlysonglist=0&disstid=${disstid}&g_tk=5381&loginUin=0&hostUin=0&format=json`;
  const j = await U.reqJson(u, { headers: { Referer: 'https://y.qq.com/', Origin: 'https://y.qq.com' }, timeoutMs: 15000 });
  const cd = (j.cdlist && j.cdlist[0]) || null;
  if (!cd) throw new Error('QQ 歌单不存在或需要登录访问（公开歌单可直接解析）');
  const list = (cd.songlist || []).map(s => songObj(s.songmid, s.songname || s.title, (s.singer || []).map(x => x.name).join('/'), s.albumname, s.coverurl || qqCover(s.albummid), s.interval || 0)).filter(s => s.mid || s.title);
  return { name: cd.dissname || ('QQ歌单 ' + disstid), cover: cd.logo || (list[0] && list[0].cover) || '', songs: list };
}

async function importNeteasePlaylist(input) {
  const m = String(input || '').match(/[?&]id=(\d+)/) || String(input || '').match(/(\d{6,})/);
  if (!m) throw new Error('请粘贴网易云歌单链接（形如 https://music.163.com/playlist?id=xxx）');
  const id = m[1];
  const j = await U.reqJson(`https://music.163.com/api/playlist/detail?id=${id}&n=100000&limit=100000`,
    { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 15000 });
  const pl = j.result;
  if (!pl || !Array.isArray(pl.tracks)) throw new Error('网易云歌单读取失败或为空');
  const songs = pl.tracks.map(s => songObj('ne_' + s.id, s.name, (s.artists || []).map(a => a.name).join('/'), (s.album && s.album.name) || '', (s.album && s.album.picUrl) || '', Math.round((s.duration || 0) / 1000)));
  return { name: pl.name || ('网易歌单 ' + id), cover: pl.coverImgUrl || (songs[0] && songs[0].cover) || '', songs };
}

async function importBiliFolder(input) {
  const m = String(input || '').match(/(?:media_id=|fid=)(\d+)/) || String(input || '').match(/(\d{5,})/);
  if (!m) throw new Error('请粘贴 B 站公开收藏夹链接（含 media_id 或 fid 数字）');
  const id = m[1];
  const r = await U.req(`https://api.bilibili.com/x/v3/fav/resource/list?media_id=${id}&pn=1&ps=50&platform=web`,
    { headers: { Referer: 'https://www.bilibili.com/' }, timeoutMs: 12000 });
  const j = await r.json();
  if (j.code !== 0 || !j.data) throw new Error('B 站收藏夹读取失败（仅支持公开收藏夹）');
  const medias = j.data.medias || [];
  const songs = medias.filter(x => x && x.title).map(x => songObj('bili_' + (x.bvid || x.id), x.title, (x.upper && x.upper.name) || '', x.desc || '', (x.cover && x.cover.startsWith('//')) ? 'https:' + x.cover : (x.cover || ''), Math.round(x.duration || 0)));
  // 再按歌名尝试补 QQ 曲库 mid 以便更精准播放（前 12 首并发补全，其余保留标题供播放时自动匹配）
  const enriched = songs.map(s => ({ ...s }));
  await Promise.all(enriched.slice(0, 12).map(async s => {
    try {
      const hits = await searchQQ(s.title);
      const exact = hits.find(h => U.norm(h.title) === U.norm(s.title));
      if (exact) { s.mid = exact.mid; if (!s.cover) s.cover = exact.cover; }
    } catch (e) {}
  }));
  return { name: j.data.title || ('B站收藏夹 ' + id), cover: songs[0] && songs[0].cover || '', songs: enriched };
}

async function importByInput(input) {
  const s = String(input || '').trim();
  if (/bilibili\.com|b23\.tv|media_id=|fid=/i.test(s)) return importBiliFolder(s);
  if (/163\.com|music\.163/i.test(s)) return importNeteasePlaylist(s);
  if (/qq\.com|disstid|\d{6,}/i.test(s)) return importQqPlaylist(s);
  throw new Error('无法识别链接类型，支持 QQ 歌单、网易云歌单或 B 站公开收藏夹链接');
}

async function getQqChart(topid) {
  const u = `https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg?g_tk=5381&uin=0&format=json&inCharset=utf-8&outCharset=utf-8&notice=0&platform=h5&needNewCode=1&tpl=3&page=detail&type=top&topid=${topid}&song_begin=0&song_num=40`;
  const j = await U.reqJson(u, { headers: { Referer: 'https://y.qq.com/' }, timeoutMs: 12000 });
  const list = (j.songlist || []).map(item => {
    const s = item.data || item;
    return songObj(s.songmid, s.songname || s.name, (s.singer || []).map(a => a.name).join('/'), s.albumname, qqCover(s.albummid), s.interval || 0);
  }).filter(s => s.title);
  const name = (j.topinfo && j.topinfo.ListName) || '排行榜';
  return { id: String(topid), name, cover: (j.topinfo && j.topinfo.headPicUrl) || (list[0] && list[0].cover) || '', songs: list };
}

const CHARTS = [
  { id: 26, label: '巅峰热歌' },
  { id: 27, label: '流行指数' },
  { id: 62, label: '飙升潮流' },
  { id: 4, label: '粤语精选' }
];

async function loadCharts() {
  const res = await Promise.allSettled(CHARTS.map(c => getQqChart(c.id)));
  return CHARTS.map((c, i) => res[i].status === 'fulfilled'
    ? { ...res[i].value, label: c.label }
    : { id: String(c.id), name: c.label, label: c.label, cover: '', songs: [] });
}

module.exports = { importByInput, loadCharts };
