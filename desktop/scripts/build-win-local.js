/**
 * 一键本地打包 Windows EXE（自动规避 Windows 非管理员解压 winCodeSign 内 macOS 软链接失败的问题）。
 * 用法：先 `npm install`，然后在工程目录执行 `node scripts/build-win-local.js`
 * 若 Documents 目录被本机安全软件拦截子进程，请将整个工程复制到 AppData\Local\Temp 下再运行本脚本。
 */
const http = require('http');
const fs = require('fs');
const path = require('path');
const { spawnSync, spawn } = require('child_process');

const ROOT = path.resolve(__dirname, '..');
const cacheDir = process.env.LOCALAPPDATA
  ? path.join(process.env.LOCALAPPDATA, 'electron-builder', 'Cache', 'winCodeSign')
  : null;

let orig7z = null;
if (fs.existsSync(path.join(ROOT, 'node_modules', '7zip-bin', 'win', 'x64', '7za.exe'))) {
  const sevenZa = path.join(ROOT, 'node_modules', '7zip-bin', 'win', 'x64', '7za.exe');
  const tmpDir = path.join(ROOT, '.pack-tmp');
  fs.rmSync(tmpDir, { recursive: true, force: true });
  fs.mkdirSync(tmpDir, { recursive: true });

  // 优先直接下载一份官方包到临时目录；若本地缓存已有官方 7z 直接复用
  let src7z = null;
  if (cacheDir && fs.existsSync(cacheDir)) {
    const cands = fs.readdirSync(cacheDir).filter(f => f.endsWith('.7z')).map(f => path.join(cacheDir, f));
    if (cands.length) src7z = cands[0];
  }
  if (!src7z) {
    const dlTarget = path.join(tmpDir, 'orig_dl.7z');
    console.log('正在下载官方 winCodeSign 包...');
    spawnSync(process.execPath, ['-e', `fetch('https://npmmirror.com/mirrors/electron-builder-binaries/winCodeSign-2.6.0/winCodeSign-2.6.0.7z').then(r=>r.arrayBuffer()).then(b=>require('fs').writeFileSync('${dlTarget.replace(/\\/g, '/')} ',Buffer.from(b))).then(()=>console.log('downloaded')).catch(e=>{console.error(e);process.exit(1)})`], { stdio: 'inherit' });
    if (fs.existsSync(dlTarget)) src7z = dlTarget;
  }
  if (src7z) {
    orig7z = path.join(tmpDir, 'winCodeSign-2.6.0.7z');
    fs.copyFileSync(src7z, orig7z);
    const del = spawnSync(sevenZa, ['d', orig7z, 'darwin'], { stdio: 'pipe' });
    if (del.status !== 0) console.warn('7za delete darwin warn:', String(del.stderr || del.stdout).slice(0, 200));
    else console.log('已移除 7z 内的 darwin 软链接目录，重新封包成功。');
  }
}

if (!orig7z) { console.error('未能准备 winCodeSign 包'); process.exit(2); }

const mirrorBase = 'https://npmmirror.com/mirrors/electron-builder-binaries';
const server = http.createServer((req, res) => {
  if (req.url && req.url.includes('winCodeSign-2.6.0')) {
    const st = fs.statSync(orig7z);
    res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Content-Length': st.size, 'Accept-Ranges': 'bytes' });
    fs.createReadStream(orig7z).pipe(res);
  } else {
    // 其他工具包（NSIS 等）302 转回国内 npmmirror 镜像
    const sub = req.url && req.url.startsWith('/') ? req.url.slice(1) : req.url;
    res.writeHead(302, { Location: mirrorBase + '/' + sub });
    res.end();
  }
});

server.listen(0, '127.0.0.1', () => {
  const port = server.address().port;
  console.log('本地打包临时源已启动，端口', port);
  const env = Object.assign({}, process.env, {
    ELECTRON_BUILDER_BINARIES_DOWNLOAD_OVERRIDE_URL: `http://127.0.0.1:${port}`,
    ELECTRON_MIRROR: 'https://npmmirror.com/mirrors/electron/',
    ELECTRON_BUILDER_BINARIES_MIRROR: mirrorBase + '/'
  });
  delete env.ELECTRON_RUN_AS_NODE;
  const child = spawn(path.join(ROOT, 'node_modules', '.bin', 'electron-builder.cmd'), ['--win', 'nsis', 'portable'], {
    cwd: ROOT, env, shell: true, stdio: 'inherit'
  });
  child.on('exit', code => {
    server.close();
    try { fs.rmSync(path.join(ROOT, '.pack-tmp'), { recursive: true, force: true }); } catch (e) {}
    process.exit(code || 0);
  });
});
