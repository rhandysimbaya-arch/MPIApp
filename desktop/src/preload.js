'use strict';
// Safe bridge between the app's screen and the main process.
const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('mpi', {
  send: (ch, data) => ipcRenderer.send(ch, data || {}),
  on: (ch, cb) => ipcRenderer.on(ch, (e, d) => cb(d)),
  user: () => ipcRenderer.sendSync('get-user'),
  remember: () => ipcRenderer.sendSync('get-remember'),
  history: () => ipcRenderer.sendSync('get-history')
});
