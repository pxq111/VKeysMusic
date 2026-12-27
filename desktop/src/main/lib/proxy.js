const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { URL } = require('url');
const { UA, DALVIK_UA } = require('./util');

/** 针对上游域名选请求头（与安卓 playbackHeaders 对齐） */
function headersFor(u) {
  try {
    const host = new URL(u).hostname.toLowerCase();
    if (host.includes('kuwo.cn')) {
      return { 'User-Agent': DALVIK_UA, 'Icy-MetaData': '1', 'Accept-Encoding': 'identity' };
    }
    if (host.includes('126.net') || host.includes('163.com') || host.includes('meting')) {
      return { 'User-Agent': UA, Referer: 'https://music.163.com/', 'Accept-Encoding': 'identity' };
    }
    if (host.includes('qq.com') || host.includes('qting.com')) {
      return { 'User-Agent': UA, Referer: 'https://y.qq.com/', Origin: 'https://y.qq.com', 'Accept-Encoding': 'identity' };
    }
    if (host.includes('bilibili') || host.includes('bilivideo')) {
      return { 'User-Agent': UA, Referer: 'https://www.bilibili.com/', 'Accept-Encoding': 'identity' };
    }
  } catch (e) {}
  return { 'User-Agent': UA, 'Accept-Encoding': 'identity' };
}

function startStreamServer(cacheDir, port = 0) {
  fs.mkdirSync(cacheDir, { recursive: true });
  // 清理上次异常退出遗留的孤儿 .part
  try {
    for (const f of fs.readdirSync(cacheDir)) if (f.endsWith('.part')) fs.unlinkSync(path.join(cacheDir, f));
  } catch (e) {}

  function pruneCache(maxMb = 1500) {
    try {
      const files = fs.readdirSync(cacheDir).filter(f => f.endsWith('.mp3') || f.endsWith('.audio'))
        .map(f => { const st = fs.statSync(path.join(cacheDir, f)); return { f, t: st.mtimeMs, size: st.size }; })
        .sort((a, b) => a.t - b.t);
      let total = files.reduce((s, x) => s + x.size, 0);
      for (const x of files) {
        if (total <= maxMb * 1024 * 1024) break;
        try { fs.unlinkSync(path.join(cacheDir, x.f)); total -= x.size; } catch (e) {}
      }
    } catch (e) {}
  }
  pruneCache();

  const server = http.createServer(async (req, res) => {
    try {
      const u = new URL(req.url, 'http://127.0.0.1');
      if (u.pathname === '/ping') { res.writeHead(200, { 'Content-Type': 'text/plain' }); res.end('ok'); return; }
      if (u.pathname !== '/stream') { res.writeHead(404); res.end(); return; }
      const target = u.searchParams.get('u');
      if (!target || !target.startsWith('http')) { res.writeHead(400); res.end('bad url'); return; }

      const key = crypto.createHash('md5').update(target).digest('hex');
      const doneFile = path.join(cacheDir, key + '.mp3');
      const partFile = path.join(cacheDir, key + '.' + process.pid + '_' + Math.random().toString(36).slice(2, 8) + '.part');
      const noCache = u.searchParams.get('nocache') === '1';

      // 1. 完整缓存命中：本地磁盘读取，原生支持 206 Range 与任意 seek
      if (!noCache && fs.existsSync(doneFile)) {
        const stat = fs.statSync(doneFile);
        const range = req.headers.range;
        res.setHeader('Accept-Ranges', 'bytes');
        res.setHeader('Content-Type', 'audio/mpeg');
        res.setHeader('Access-Control-Allow-Origin', '*');
        if (range) {
          const m = /bytes=(\d*)-(\d*)/.exec(range);
          let start = m && m[1] ? parseInt(m[1], 10) : 0;
          let end = m && m[2] ? parseInt(m[2], 10) : stat.size - 1;
          if (!m[1] && m[2]) { start = Math.max(0, stat.size - parseInt(m[2], 10)); end = stat.size - 1; }
          if (start >= stat.size || start < 0) { res.writeHead(416); res.end(); return; }
          end = Math.min(end, stat.size - 1);
          res.writeHead(206, { 'Content-Range': `bytes ${start}-${end}/${stat.size}`, 'Content-Length': end - start + 1 });
          const stream = fs.createReadStream(doneFile, { start, end });
          stream.on('error', () => res.end());
          req.on('close', () => stream.destroy());
          stream.pipe(res);
        } else {
          res.writeHead(200, { 'Content-Length': stat.size });
          fs.createReadStream(doneFile).pipe(res);
        }
        return;
      }

      // 2. 实时拉上游并边下边存（同一 key 并发请求时，仅首个写 .part，其余仅转发）
      const upHeaders = headersFor(target);
      const isByteRange = /^bytes=\d+-\d*$/.test(req.headers.range || '');
      // 流式缓冲播放若带浏览器初始 Range，原样转发；上游不支持 Range 会回 200
      if (req.headers.range) upHeaders.Range = req.headers.range;
      const up = await fetch(target, { headers: upHeaders, redirect: 'follow', signal: AbortSignal.timeout(25000) });
      if (!up.ok && up.status !== 206) {
        res.writeHead(up.status || 502); res.end('upstream error'); return;
      }

      const passThroughHeaders = {
        'Content-Type': up.headers.get('content-type') || 'audio/mpeg',
        'Accept-Ranges': 'bytes',
        'Access-Control-Allow-Origin': '*'
      };
      const cl = up.headers.get('content-length');
      const cr = up.headers.get('content-range');
      if (cl && /^\d+$/.test(cl)) passThroughHeaders['Content-Length'] = cl;
      if (cr) passThroughHeaders['Content-Range'] = cr;
      res.writeHead(up.status, passThroughHeaders);

      // 写盘条件：上游回 200 全流且本地没有人在写同一个 part 文件
      let writer = null;
      if (!noCache && up.status === 200 && !fs.existsSync(doneFile) && true) {
        writer = fs.createWriteStream(partFile, { flags: 'wx' });
        writer.on('error', () => { writer = null; });
      }

      const reader = up.body.getReader();
      let closed = false;
      req.on('close', () => {
        closed = true;
        reader.cancel().catch(() => {});
        if (writer) { try { writer.end(); } catch (e) {} }
      });

      (async () => {
        try {
          while (true) {
            const { done, value } = await reader.read();
            if (done || closed) break;
            if (writer && !writer.destroyed) writer.write(Buffer.from(value));
            if (!res.write(value)) await new Promise(r => res.once('drain', r));
          }
          if (writer) {
            const w = writer;
            w.end(() => {
              try {
                const sz = fs.statSync(partFile).size;
                // 小于 30KB 不当完整歌缓存（避免把占位片段固化）
                if (sz > 30 * 1024 && !fs.existsSync(doneFile)) fs.renameSync(partFile, doneFile);
                else if (fs.existsSync(partFile)) fs.unlinkSync(partFile);
              } catch (e) {}
            });
          }
          if (!closed) res.end();
        } catch (e) {
          try { res.end(); } catch (_) {}
        }
      })();
    } catch (e) {
      try { if (!res.headersSent) res.writeHead(502); res.end(); } catch (_) {}
    }
  });

  return new Promise(resolve => {
    server.listen(port, '127.0.0.1', () => {
      const p = server.address().port;
      resolve({ url: `http://127.0.0.1:${p}`, server });
    });
  });
}

module.exports = { startStreamServer };
