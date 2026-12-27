const path = require('path');
const os = require('os');
const sources = require('../src/main/lib/sources');
const dossier = require('../src/main/lib/dossier');
const playlists = require('../src/main/lib/playlists');
const token = require('../src/main/lib/token');
const { startStreamServer } = require('../src/main/lib/proxy');

async function main() {
  let pass = 0, fail = 0;
  const ok = (cond, msg) => { if (cond) { pass++; console.log('PASS', msg); } else { fail++; console.log('FAIL', msg); } };

  const srv = await startStreamServer(path.join(os.tmpdir(), 'vk_desktop_test_cache'), 0);

  // 1. search
  const r = await sources.searchQQ('周杰伦 晴天');
  ok(r.length > 0 && !!r[0].mid, `QQ 搜索返回 ${r.length} 首，首条=${r[0] && r[0].title} - ${r[0] && r[0].artist} (${r[0] && r[0].durationSec}s)`);

  // 2. charts
  const charts = await playlists.loadCharts();
  ok(charts.filter(c => c.songs.length > 0).length >= 3, `榜单拉取成功 ${charts.filter(c => c.songs.length > 0).length}/4，首个榜=${charts[0].name} ${charts[0].songs.length}首`);

  // 3. resolve & stream test on 3 songs
  const testSongs = [
    { title: '晴天', artist: '周杰伦', durationSec: 269, mid: (r[0] && r[0].title === '晴天') ? r[0].mid : '' },
    { title: '江南', artist: '林俊杰', durationSec: 266 },
    { title: '赤伶', artist: 'HITA', durationSec: 267 }
  ];
  for (const s of testSongs) {
    const t0 = Date.now();
    try {
      const p = await sources.resolvePlayUrl(s);
      const proxyUrl = srv.url + '/stream?u=' + encodeURIComponent(p.url);
      const ar = await fetch(proxyUrl, { signal: AbortSignal.timeout(20000) });
      const reader = ar.body.getReader();
      let got = 0, magic = '';
      while (got < 16384) {
        const { done, value } = await reader.read();
        if (done) break;
        got += value.length;
        if (!magic) magic = Buffer.from(value.subarray(0, 3)).toString('latin1');
      }
      await reader.cancel();
      ok(ar.status === 200 || ar.status === 206, `播放解析「${s.title}」命中[${p.label}]，耗时 ${Date.now() - t0}ms，本地代理 HTTP ${ar.status} 拉取音频 ${got}B (${ar.headers.get('content-type')}, head=${JSON.stringify(magic)})`);
    } catch (e) {
      ok(false, `播放解析「${s.title}」失败: ${e.message} (${Date.now() - t0}ms)`);
    }
  }

  // 4. lyric
  const lrc = await sources.fetchLyric({ title: '晴天', artist: '周杰伦', durationSec: 269, mid: '' });
  ok(lrc.lines.length > 20, `歌词拉取「晴天」${lrc.lines.length} 行，示例=${lrc.lines[3] && lrc.lines[3].text}`);

  // 5. dossier
  const dos = await dossier.fetchDossier({ title: '晴天', artist: '周杰伦', album: '叶惠美', mid: '' });
  ok(!!dos.albumTitle || dos.wikiText.length > 20, `档案文案：专辑「${dos.albumTitle}」曲目 ${dos.tracks.length} 首，简介 ${dos.description.length} 字，百科摘要 ${dos.wikiText.length} 字`);

  // 6. token roundtrip
  const sample = [{ id: 'a', mid: '0039MnYb0qxYhV', title: '晴天', artist: '周杰伦', album: '叶惠美', cover: '', durationSec: 269 }, { title: '江南', artist: '林俊杰', mid: '' }];
  const tok = token.encodeToken('周末循环', sample);
  const back = token.decodeToken(tok);
  ok(back.name === '周末循环' && back.songs.length === 2 && back.songs[0].mid === '0039MnYb0qxYhV', `VKS1 口令编码/解码闭环（${tok.length} 字符，标题与 mid 完整还原）`);

  // 7. netease playlist import (public)
  try {
    const pl = await playlists.importByInput('https://music.163.com/playlist?id=19723756');
    ok(pl.songs.length > 0, `网易云歌单导入「${pl.name}」${pl.songs.length} 首`);
  } catch (e) { ok(false, '网易云歌单导入（可能风控）: ' + e.message); }

  srv.server.close();
  console.log(`\nSUMMARY pass=${pass} fail=${fail}`);
  process.exit(fail > 0 ? 1 : 0);
}
main().catch(e => { console.error(e); process.exit(2); });
