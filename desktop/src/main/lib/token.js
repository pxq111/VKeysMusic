const zlib = require('zlib');

const PREFIX = 'VKS1:';

function toPhoneJson(s) {
  return {
    id: s.id || '', mid: s.mid || '', title: s.title || '', artist: s.artist || '',
    album: s.album || '', albummid: s.albummid || '', cover: s.cover || '',
    pay: s.pay || '', durationSec: Number(s.durationSec || 0)
  };
}

function fromPhoneJson(o) {
  if (!o || typeof o !== 'object') return null;
  const title = String(o.title || '');
  if (!title) return null;
  return {
    id: String(o.id || o.mid || (title + '|' + (o.artist || ''))),
    mid: String(o.mid || ''), title, artist: String(o.artist || ''),
    album: String(o.album || ''), cover: String(o.cover || ''),
    durationSec: Number(o.durationSec || 0)
  };
}

function encodeToken(name, tracks) {
  const arr = (tracks || []).slice(0, 200).map(toPhoneJson);
  const root = JSON.stringify({ n: name || '分享歌单', t: arr });
  const zipped = zlib.gzipSync(Buffer.from(root, 'utf8'));
  return PREFIX + zipped.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function decodeToken(input) {
  if (!input || typeof input !== 'string') throw new Error('口令为空');
  const p = input.indexOf(PREFIX);
  if (p < 0) throw new Error('没有找到 VKS1: 开头的口令，请确认完整复制');
  let tail = input.slice(p + PREFIX.length).replace(/\s+/g, '');
  let end = 0;
  while (end < tail.length && /[A-Za-z0-9\-_=]/.test(tail[end])) end++;
  let b64 = tail.slice(0, end).replace(/-/g, '+').replace(/_/g, '/');
  while (b64.length % 4) b64 += '=';
  const zipped = Buffer.from(b64, 'base64');
  const raw = zlib.gunzipSync(zipped).toString('utf8');
  const root = JSON.parse(raw);
  const songs = (root.t || []).map(fromPhoneJson).filter(Boolean);
  if (!songs.length) throw new Error('口令里的曲目列表为空或已损坏');
  return { name: root.n || '好友分享歌单', songs };
}

module.exports = { encodeToken, decodeToken, PREFIX };
