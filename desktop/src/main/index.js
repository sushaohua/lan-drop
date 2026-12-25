'use strict';

const path = require('path');
const fs = require('fs');
const os = require('os');
const { app, BrowserWindow, ipcMain, dialog, shell, clipboard } = require('electron');
const { DataStore } = require('./store');
const { LanDropServer } = require('./server');

let mainWindow = null;
let store = null;
let server = null;

function pushEvent(type, data) {
  if (mainWindow && !mainWindow.isDestroyed()) {
    mainWindow.webContents.send('landrop:event', { type, data });
  }
}

async function createWindow() {
  mainWindow = new BrowserWindow({
    width: 980,
    height: 700,
    minWidth: 760,
    minHeight: 580,
    title: 'LanDrop 局域网快传',
    backgroundColor: '#f6f7f9',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
    },
  });

  mainWindow.setMenuBarVisibility(false);
  await mainWindow.loadFile(path.join(__dirname, '../renderer/index.html'));

  mainWindow.on('closed', () => {
    mainWindow = null;
  });
}

function wireServerEvents() {
  server.on('device-paired', (dev) => {
    pushEvent('device-paired', {
      device: dev,
      devices: server.getDevicesWithStatus(),
    });
  });

  server.on('device-status', (status) => {
    pushEvent('device-status', {
      ...status,
      devices: server.getDevicesWithStatus(),
    });
  });

  server.on('incoming-offer', (offer) => {
    pushEvent('incoming-offer', offer);
    if (mainWindow && !mainWindow.isDestroyed() && mainWindow.isMinimized()) {
      mainWindow.flashFrame(true);
    }
  });

  server.on('transfer-accepted', (info) => {
    pushEvent('transfer-accepted', info);
  });

  server.on('outgoing-offer-sent', (info) => {
    pushEvent('outgoing-offer-sent', info);
  });

  server.on('outgoing-offer-response', (info) => {
    pushEvent('outgoing-offer-response', info);
  });

  server.on('transfer-progress', (progress) => {
    pushEvent('transfer-progress', progress);
  });

  server.on('file-complete', (entry) => {
    pushEvent('file-complete', entry);
  });

  server.on('history-updated', (entry) => {
    pushEvent('history-updated', {
      entry,
      history: store.getHistory(),
    });
  });

  server.on('clipboard-message', (msg) => {
    pushEvent('clipboard-message', {
      message: msg,
      messages: store.getMessages(),
    });
  });
}

function registerIpcHandlers() {
  ipcMain.handle('app:bootstrap', async () => {
    const serverInfo = server.getServerInfo();
    const qr = await server.getPairingQrDataUrl();
    return {
      serverInfo,
      qr,
      devices: server.getDevicesWithStatus(),
      history: store.getHistory(),
      messages: store.getMessages(),
    };
  });

  ipcMain.handle('server:refresh-qr', async () => {
    server.rotatePairToken();
    const qr = await server.getPairingQrDataUrl();
    return { serverInfo: server.getServerInfo(), qr };
  });

  ipcMain.handle('config:update', async (_event, partial) => {
    const updated = store.updateConfig(partial || {});
    if (updated.saveDir) {
      fs.mkdirSync(updated.saveDir, { recursive: true });
    }
    const qr = await server.getPairingQrDataUrl();
    return {
      config: updated,
      serverInfo: server.getServerInfo(),
      qr,
    };
  });

  ipcMain.handle('dialog:choose-save-dir', async () => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: '选择文件保存目录',
      defaultPath: store.getConfig().saveDir,
      properties: ['openDirectory', 'createDirectory'],
    });
    if (result.canceled || !result.filePaths.length) {
      return null;
    }
    const saveDir = result.filePaths[0];
    store.updateConfig({ saveDir });
    return { saveDir, serverInfo: server.getServerInfo() };
  });

  ipcMain.handle('shell:open-save-dir', async () => {
    const saveDir = store.getConfig().saveDir;
    fs.mkdirSync(saveDir, { recursive: true });
    await shell.openPath(saveDir);
    return true;
  });

  ipcMain.handle('shell:open-file', async (_event, filePath) => {
    if (filePath && fs.existsSync(filePath)) {
      const err = await shell.openPath(filePath);
      return !err;
    }
    return false;
  });

  ipcMain.handle('shell:show-item', async (_event, filePath) => {
    if (filePath && fs.existsSync(filePath)) {
      shell.showItemInFolder(filePath);
      return true;
    }
    return false;
  });

  ipcMain.handle('dialog:pick-files', async () => {
    const result = await dialog.showOpenDialog(mainWindow, {
      title: '选择要发送到手机的文件',
      properties: ['openFile', 'multiSelections'],
    });
    if (result.canceled) return [];
    return result.filePaths;
  });

  ipcMain.handle('transfer:send-files', async (_event, { deviceId, filePaths }) => {
    return server.sendFilesToDevice(deviceId, filePaths);
  });

  ipcMain.handle('transfer:respond-offer', async (_event, { transferId, accepted, reason }) => {
    return server.respondToOffer(transferId, accepted, reason);
  });

  ipcMain.handle('clipboard:send', async (_event, { text, targetDeviceId }) => {
    return server.sendClipboardText(text, targetDeviceId || null);
  });

  ipcMain.handle('clipboard:read-system', async () => {
    return clipboard.readText();
  });

  ipcMain.handle('clipboard:read-image', async () => {
    const img = clipboard.readImage();
    if (!img || img.isEmpty()) return null;
    const pngBuf = img.toPNG();
    if (!pngBuf || pngBuf.length === 0) return null;
    const tempDir = path.join(os.tmpdir(), 'landrop-clipboard');
    fs.mkdirSync(tempDir, { recursive: true });
    const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19);
    const filePath = path.join(tempDir, `screenshot-${stamp}.png`);
    fs.writeFileSync(filePath, pngBuf);
    return filePath;
  });

  ipcMain.handle('clipboard:write-system', async (_event, text) => {
    clipboard.writeText(String(text || ''));
    return true;
  });

  ipcMain.handle('device:revoke', async (_event, deviceId) => {
    server.revokeDevice(deviceId);
    return { devices: server.getDevicesWithStatus() };
  });

  ipcMain.handle('history:clear', async () => {
    store.clearHistory();
    return [];
  });

  ipcMain.handle('messages:clear', async () => {
    store.clearMessages();
    return [];
  });
}

app.whenReady().then(async () => {
  const dataPath = path.join(app.getPath('userData'), 'landrop-data.json');
  store = new DataStore(dataPath);
  fs.mkdirSync(store.getConfig().saveDir, { recursive: true });

  server = new LanDropServer(store);
  await server.start();

  wireServerEvents();
  registerIpcHandlers();
  await createWindow();

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      createWindow();
    }
  });
});

app.on('window-all-closed', async () => {
  if (process.platform !== 'darwin') {
    if (server) await server.stop();
    app.quit();
  }
});

app.on('before-quit', async () => {
  if (server) {
    await server.stop();
  }
});
