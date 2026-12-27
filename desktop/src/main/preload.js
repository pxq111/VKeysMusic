const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('vk', {
  search: (q) => ipcRenderer.invoke('api:search', q),
  charts: () => ipcRenderer.invoke('api:charts'),
  importPlaylist: (input) => ipcRenderer.invoke('api:importPlaylist', input),
  resolve: (song, opts) => ipcRenderer.invoke('api:resolve', song, opts),
  lyric: (song) => ipcRenderer.invoke('api:lyric', song),
  translate: (texts) => ipcRenderer.invoke('api:translate', texts),
  dossier: (song) => ipcRenderer.invoke('api:dossier', song),
  encodeToken: (name, tracks) => ipcRenderer.invoke('token:encode', name, tracks),
  decodeToken: (text) => ipcRenderer.invoke('token:decode', text),
  saveJsonFile: (name, text) => ipcRenderer.invoke('file:saveJson', name, text),
  openJsonFile: () => ipcRenderer.invoke('file:openJson'),
  openTextFile: () => ipcRenderer.invoke('file:openText'),
  openExternal: (u) => ipcRenderer.invoke('app:openExternal', u),
  recognizeAudio: (b64, filename, mime, token) => ipcRenderer.invoke('recognize:audio', { b64, filename, mime, token }),
  saveBuffer: (name, b64) => ipcRenderer.invoke('file:saveBuffer', name, b64),
  setGlobalMuteHotkey: (on) => ipcRenderer.invoke('guard:setGlobalMute', on),
  onToggleMute: (fn) => { const h = () => fn(); ipcRenderer.on('guard:toggleMute', h); return () => ipcRenderer.removeListener('guard:toggleMute', h); },
  pickLocalAudio: () => ipcRenderer.invoke('local:pickAudio'),
  readLocalBuffer: (p) => ipcRenderer.invoke('local:readBuffer', p),
  overlay: {
    enable: (on) => ipcRenderer.invoke('overlay:enable', on),
    setStyle: (style) => ipcRenderer.invoke('overlay:style', style),
    getState: () => ipcRenderer.invoke('overlay:getState'),
    setIgnore: (ignore) => ipcRenderer.invoke('overlay:setIgnore', ignore),
    startMove: () => ipcRenderer.invoke('overlay:startMove'),
    stopMove: () => ipcRenderer.invoke('overlay:stopMove'),
    sendLyric: (payload) => ipcRenderer.invoke('overlay:lyric', payload),
    onLyric: (fn) => { const h = (_e, d) => fn(d); ipcRenderer.on('overlay:lyric', h); return () => ipcRenderer.removeListener('overlay:lyric', h); },
    onStyle: (fn) => { const h = (_e, d) => fn(d); ipcRenderer.on('overlay:style', h); return () => ipcRenderer.removeListener('overlay:style', h); }
  }
});
