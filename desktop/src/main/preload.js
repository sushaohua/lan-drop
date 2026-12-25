'use strict';

const { contextBridge, ipcRenderer, webUtils } = require('electron');

contextBridge.exposeInMainWorld('lanDropApi', {
  getBootstrap: () => ipcRenderer.invoke('app:bootstrap'),
  refreshQr: () => ipcRenderer.invoke('server:refresh-qr'),
  updateConfig: (partial) => ipcRenderer.invoke('config:update', partial),
  chooseSaveDir: () => ipcRenderer.invoke('dialog:choose-save-dir'),
  openSaveDir: () => ipcRenderer.invoke('shell:open-save-dir'),
  openFile: (filePath) => ipcRenderer.invoke('shell:open-file', filePath),
  openFileLocation: (filePath) => ipcRenderer.invoke('shell:show-item', filePath),
  pickFiles: () => ipcRenderer.invoke('dialog:pick-files'),
  sendFiles: (deviceId, filePaths) => ipcRenderer.invoke('transfer:send-files', { deviceId, filePaths }),
  respondOffer: (transferId, accepted, reason) =>
    ipcRenderer.invoke('transfer:respond-offer', { transferId, accepted, reason }),
  sendClipboard: (text, targetDeviceId) =>
    ipcRenderer.invoke('clipboard:send', { text, targetDeviceId }),
  readSystemClipboard: () => ipcRenderer.invoke('clipboard:read-system'),
  readSystemClipboardImage: () => ipcRenderer.invoke('clipboard:read-image'),
  writeSystemClipboard: (text) => ipcRenderer.invoke('clipboard:write-system', text),
  revokeDevice: (deviceId) => ipcRenderer.invoke('device:revoke', deviceId),
  clearHistory: () => ipcRenderer.invoke('history:clear'),
  clearMessages: () => ipcRenderer.invoke('messages:clear'),
  getPathForFile: (file) => {
    try {
      if (webUtils && typeof webUtils.getPathForFile === 'function') {
        return webUtils.getPathForFile(file);
      }
    } catch (_) {
      // fallback for older Electron
    }
    return file.path || '';
  },
  onEvent: (callback) => {
    const handler = (_event, payload) => callback(payload);
    ipcRenderer.on('landrop:event', handler);
    return () => ipcRenderer.removeListener('landrop:event', handler);
  },
});
