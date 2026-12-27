const U = require('./util');
const CACHE = new Map();

async function fetchDossier(song) {
  const ck = (song.title || '') + '|' + (song.artist || '');
  if (CACHE.has(ck)) return CACHE.get(ck);
  const info = { albumTitle: '', albumArtist: '', publishTime: '', company: '', description: '', wikiText: '', cover: song.cover || '', tracks: [], albumMid: '' };
  try {
    // 1. 网易云 cloudsearch 打分匹配专辑
    const sr = await U.reqJson(`https://music.163.com/api/cloudsearch/pc?s=${encodeURIComponent((song.album || song.title) + ' ' + U.mainArtist(song.artist))}&type=10&limit=8`, { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 9000, retries: 0 });
    const albums = (sr && sr.result && sr.result.albums) || [];
    // 若有专辑名优先专辑名匹配
    let chosen = null;
    if (song.album) chosen = albums.find(a => U.norm(a.name) === U.norm(song.album)) || null;
    if (!chosen && song.mid) {
      // type=1 按单曲找所属专辑更准
      try {
        const s1 = await U.reqJson(`https://music.163.com/api/cloudsearch/pc?s=${encodeURIComponent(song.title + ' ' + song.artist)}&type=1&limit=10`, { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 8000, retries: 0 });
        const songs = s1?.result?.songs || [];
        const m = songs.find(s => U.norm(s.name) === U.norm(song.title) && (s.album || s.al)?.id);
        const al = m && (m.album || m.al);
        if (al && al.id) {
          const aj = await U.reqJson(`https://music.163.com/api/v1/album/${al.id}?limit=100`, { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 8000, retries: 0 });
          if (aj && aj.album) {
            fillAlbum(info, aj.album, aj.songs || (aj.album.songs || []));
          }
        }
      } catch (e) {}
    }
    if (!info.albumTitle && chosen) {
      const aj = await U.reqJson(`https://music.163.com/api/v1/album/${chosen.id}?limit=100`, { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 8000, retries: 0 });
      if (aj && aj.album) fillAlbum(info, aj.album, aj.songs || []);
    } else if (!info.albumTitle && albums[0]) {
      try {
        const aj = await U.reqJson(`https://music.163.com/api/v1/album/${albums[0].id}?limit=100`, { headers: { Referer: 'https://music.163.com/' }, timeoutMs: 8000, retries: 0 });
        if (aj && aj.album) fillAlbum(info, aj.album, aj.songs || []);
      } catch (e) {}
    }
  } catch (e) {}

  // 2. 百度百科创作背景摘要（优先“歌名 歌曲”词条）
  for (const q of [song.title + ' 歌曲', song.title]) {
    try {
      const url = `https://baike.baidu.com/api/openapi/BaikeLemmaCardApi?scope=103&format=json&appid=379020&bk_length=520&bk_key=${encodeURIComponent(q)}`;
      const j = await U.reqJson(url, { headers: { Referer: 'https://baike.baidu.com/' }, timeoutMs: 7000, retries: 0 });
      const abs = (j && j.abstract || '').trim();
      if (abs && abs.length >= 25) {
        if (q.endsWith('歌曲') || !/小说|电视剧|电影(?!插曲)|游戏(?!音乐)/.test(abs.slice(0, 40)) || abs.includes('歌')) {
          info.wikiText = U.decodeEntities(abs);
          break;
        }
      }
    } catch (e) {}
  }
  if (info.albumTitle || info.wikiText) CACHE.set(ck, info);
  return info;
}

function fillAlbum(info, album, songs) {
  info.albumTitle = album.name || '';
  info.albumArtist = (album.artist && album.artist.name) || (album.artists && album.artists[0] && album.artists[0].name) || '';
  info.description = U.decodeEntities(album.description || album.briefDesc || '');
  if (album.publishTime) info.publishTime = new Date(Number(album.publishTime)).toISOString().slice(0, 10);
  info.company = album.company || '';
  if (album.picUrl || album.blurPicUrl) info.cover = album.picUrl || album.blurPicUrl;
  info.tracks = (songs || []).slice(0, 40).map(s => ({
    title: s.name || '', artist: (s.artists || (s.ar || [])).map(a => a.name).join('/'), durationSec: Math.round(((s.duration || s.dt) || 0) / 1000)
  }));
}

module.exports = { fetchDossier };
