'use strict';

const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const EventEmitter = require('events');
const { Transform, pipeline } = require('stream');
const { URL } = require('url');
const { WebSocketServer } = require('ws');
const QRCode = require('qrcode');
const { getLanInterfaces, getPrimaryLanIp } = require('./network');

const MAX_JSON_BODY = 2 * 1024 * 1024; // 2 MB
const STREAM_HIGH_WATER_MARK = 1024 * 1024; // 1 MB I/O buffer for LAN throughput

function sanitizeFileName(rawName) {
  let name = String(rawName || '').trim();
  // Take only basename for both POSIX and Windows separators
  name = name.replace(/\\/g, '/');
  name = path.posix.basename(name);
  // Remove control chars and Windows-forbidden characters
  name = name.replace(/[\x00-\x1f<>:"/\\|?*]/g, '_');
  // Prevent hidden dotfile traversal or empty names
  name = name.replace(/^\.+/, '').replace(/[. ]+$/, '').trim();
  if (!name || name === '.' || name === '..') {
    name = `file_${Date.now()}`;
  }
  return name.slice(0, 220);
}

function resolveUniquePath(dir, fileName) {
  fs.mkdirSync(dir, { recursive: true });
  const parsed = path.parse(fileName);
  let candidate = path.join(dir, fileName);
  let counter = 1;
  while (fs.existsSync(candidate)) {
    const nextName = `${parsed.name} (${counter})${parsed.ext}`;
    candidate = path.join(dir, nextName);
    counter += 1;
  }
  return candidate;
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > MAX_JSON_BODY) {
        reject(new Error('Request body too large'));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (chunks.length === 0) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
      } catch (err) {
        reject(new Error('Invalid JSON body'));
      }
    });
    req.on('error', reject);
  });
}

function sendJson(res, statusCode, payload) {
  if (res.writableEnded) return;
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Content-Length': Buffer.byteLength(body),
    'Cache-Control': 'no-store',
  });
  res.end(body);
}

function computeFileSha256(filePath) {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash('sha256');
    const stream = fs.createReadStream(filePath);
    stream.on('data', (chunk) => hash.update(chunk));
    stream.on('end', () => resolve(hash.digest('hex')));
    stream.on('error', reject);
  });
}

class LanDropServer extends EventEmitter {
  constructor(store) {
    super();
    this.store = store;
    this.pairToken = crypto.randomBytes(16).toString('hex');
    this.httpServer = null;
    this.wss = null;
    this.port = null;
    this.clients = new Map(); // deviceId -> Set<ws>
    this.incomingTransfers = new Map(); // transferId -> { transferId, deviceId, deviceName, status, files: Map<fileId, info>, createdAt }
    this.outgoingTransfers = new Map(); // transferId -> { transferId, deviceId, deviceName, status, files: Map<fileId, info>, createdAt }
  }

  async start(preferredPort) {
    if (this.httpServer) {
      return this.getServerInfo();
    }

    const basePort = preferredPort !== undefined ? Number(preferredPort) : this.store.getConfig().port;

    this.httpServer = http.createServer((req, res) => {
      this._handleHttp(req, res).catch((err) => {
        if (!res.writableEnded) {
          sendJson(res, 500, { error: err.message || 'Internal server error' });
        }
      });
    });

    // Disable Node's default 5-minute requestTimeout so large video transfers never get cut off
    this.httpServer.requestTimeout = 0;
    this.httpServer.timeout = 0;
    this.httpServer.keepAliveTimeout = 65000;
    this.httpServer.headersTimeout = 66000;
    this.httpServer.on('connection', (socket) => {
      socket.setNoDelay(true);
    });

    this.wss = new WebSocketServer({ noServer: true });

    this.httpServer.on('upgrade', (req, socket, head) => {
      this._handleUpgrade(req, socket, head);
    });

    const listenOnPort = (portToTry) =>
      new Promise((resolve, reject) => {
        const onError = (err) => {
          this.httpServer.removeListener('listening', onListening);
          reject(err);
        };
        const onListening = () => {
          this.httpServer.removeListener('error', onError);
          resolve(this.httpServer.address().port);
        };
        this.httpServer.once('error', onError);
        this.httpServer.once('listening', onListening);
        this.httpServer.listen(portToTry, '0.0.0.0');
      });

    if (basePort === 0) {
      this.port = await listenOnPort(0);
    } else {
      let bound = null;
      for (let offset = 0; offset <= 20; offset += 1) {
        try {
          bound = await listenOnPort(basePort + offset);
          break;
        } catch (err) {
          if (err.code !== 'EADDRINUSE' || offset === 20) {
            bound = await listenOnPort(0);
            break;
          }
        }
      }
      this.port = bound;
    }

    return this.getServerInfo();
  }

  async stop() {
    for (const sockets of this.clients.values()) {
      for (const ws of sockets) {
        try {
          ws.close(1001, 'Server shutting down');
        } catch (_) {
          // ignore
        }
      }
    }
    this.clients.clear();

    if (this.wss) {
      await new Promise((resolve) => this.wss.close(() => resolve()));
      this.wss = null;
    }
    if (this.httpServer) {
      await new Promise((resolve) => this.httpServer.close(() => resolve()));
      this.httpServer = null;
    }
    this.port = null;
  }

  rotatePairToken() {
    this.pairToken = crypto.randomBytes(16).toString('hex');
    this.emit('state-changed');
    return this.getPairingPayload();
  }

  getOnlineDeviceIds() {
    const online = [];
    for (const [deviceId, sockets] of this.clients.entries()) {
      for (const ws of sockets) {
        if (ws.readyState === 1) {
          online.push(deviceId);
          break;
        }
      }
    }
    return online;
  }

  getDevicesWithStatus() {
    const onlineSet = new Set(this.getOnlineDeviceIds());
    return this.store.getPairedDevices().map((d) => ({
      ...d,
      online: onlineSet.has(d.deviceId),
    }));
  }

  getServerInfo() {
    const cfg = this.store.getConfig();
    const interfaces = getLanInterfaces();
    const primaryHost = getPrimaryLanIp(cfg.preferredHost);
    return {
      deviceId: cfg.deviceId,
      deviceName: cfg.deviceName,
      port: this.port,
      host: primaryHost,
      interfaces,
      saveDir: cfg.saveDir,
      autoAccept: cfg.autoAccept,
      preferredHost: cfg.preferredHost,
    };
  }

  getPairingPayload(overrideHost) {
    const cfg = this.store.getConfig();
    const interfaces = getLanInterfaces();
    const host = overrideHost || getPrimaryLanIp(cfg.preferredHost);
    const hosts = interfaces.map((i) => i.address);
    if (!hosts.includes(host)) {
      hosts.unshift(host);
    }
    return {
      app: 'LanDrop',
      v: 1,
      host,
      hosts,
      port: this.port,
      pairToken: this.pairToken,
      deviceId: cfg.deviceId,
      deviceName: cfg.deviceName,
    };
  }

  getPairingUrl(payload) {
    const p = payload || this.getPairingPayload();
    const params = new URLSearchParams({
      app: p.app,
      v: String(p.v),
      host: p.host,
      hosts: (p.hosts || [p.host]).join(','),
      port: String(p.port),
      pairToken: p.pairToken,
      deviceId: p.deviceId,
      deviceName: p.deviceName,
    });
    return `http://${p.host}:${p.port}/m?${params.toString()}`;
  }

  async getPairingQrDataUrl(overrideHost) {
    const payload = this.getPairingPayload(overrideHost);
    const json = JSON.stringify(payload);
    const qrUrl = this.getPairingUrl(payload);
    const dataUrl = await QRCode.toDataURL(qrUrl, {
      errorCorrectionLevel: 'M',
      margin: 2,
      width: 280,
      color: {
        dark: '#0f172a',
        light: '#ffffff',
      },
    });
    return { payload, raw: qrUrl, rawJson: json, url: qrUrl, dataUrl };
  }

  _extractAuthToken(req, parsedUrl) {
    const authHeader = req.headers.authorization || '';
    if (authHeader.startsWith('Bearer ')) {
      return authHeader.slice(7).trim();
    }
    if (parsedUrl) {
      return parsedUrl.searchParams.get('token') || '';
    }
    return '';
  }

  _authenticate(req, parsedUrl) {
    const token = this._extractAuthToken(req, parsedUrl);
    if (!token) return null;
    const device = this.store.findDeviceByToken(token);
    if (device) {
      this.store.touchDevice(device.deviceId);
    }
    return device;
  }

  _sendToDevice(deviceId, messageObj) {
    const sockets = this.clients.get(deviceId);
    if (!sockets || sockets.size === 0) return false;
    const raw = JSON.stringify(messageObj);
    let sent = false;
    for (const ws of sockets) {
      if (ws.readyState === 1) {
        ws.send(raw);
        sent = true;
      }
    }
    return sent;
  }

  _broadcast(messageObj, excludeDeviceId = null) {
    const raw = JSON.stringify(messageObj);
    let count = 0;
    for (const [deviceId, sockets] of this.clients.entries()) {
      if (excludeDeviceId && deviceId === excludeDeviceId) continue;
      for (const ws of sockets) {
        if (ws.readyState === 1) {
          ws.send(raw);
          count += 1;
        }
      }
    }
    return count;
  }

  _handleUpgrade(req, socket, head) {
    let parsedUrl;
    try {
      parsedUrl = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    } catch (_) {
      socket.write('HTTP/1.1 400 Bad Request\r\n\r\n');
      socket.destroy();
      return;
    }

    if (parsedUrl.pathname !== '/ws') {
      socket.write('HTTP/1.1 404 Not Found\r\n\r\n');
      socket.destroy();
      return;
    }

    const device = this._authenticate(req, parsedUrl);
    if (!device) {
      socket.write('HTTP/1.1 401 Unauthorized\r\n\r\n');
      socket.destroy();
      return;
    }

    this.wss.handleUpgrade(req, socket, head, (ws) => {
      this._onWsConnected(ws, device);
    });
  }

  _onWsConnected(ws, device) {
    let set = this.clients.get(device.deviceId);
    if (!set) {
      set = new Set();
      this.clients.set(device.deviceId, set);
    }
    set.add(ws);

    const cfg = this.store.getConfig();
    ws.send(
      JSON.stringify({
        type: 'connected',
        serverDeviceId: cfg.deviceId,
        serverDeviceName: cfg.deviceName,
        autoAccept: cfg.autoAccept,
        protocolVersion: 1,
        messages: this.store.getMessages().slice(0, 30),
      })
    );

    this.emit('device-status', {
      deviceId: device.deviceId,
      deviceName: device.deviceName,
      online: true,
    });

    ws.on('message', (data) => {
      let msg;
      try {
        msg = JSON.parse(data.toString('utf8'));
      } catch (_) {
        return;
      }
      this._handleWsMessage(device, msg);
    });

    ws.on('close', () => {
      const sockets = this.clients.get(device.deviceId);
      if (sockets) {
        sockets.delete(ws);
        if (sockets.size === 0) {
          this.clients.delete(device.deviceId);
          this.emit('device-status', {
            deviceId: device.deviceId,
            deviceName: device.deviceName,
            online: false,
          });
        }
      }
    });

    ws.on('error', () => {
      // handled by close
    });
  }

  _handleWsMessage(device, msg) {
    if (!msg || typeof msg.type !== 'string') return;

    switch (msg.type) {
      case 'offer_request': {
        const transferId = msg.transferId || crypto.randomUUID();
        const filesList = Array.isArray(msg.files) ? msg.files : [];
        const fileMap = new Map();
        const normalizedFiles = [];

        for (const f of filesList) {
          const fileId = f.fileId || crypto.randomUUID();
          const safeName = sanitizeFileName(f.name || 'file');
          const size = Math.max(0, Number(f.size) || 0);
          const item = {
            fileId,
            name: safeName,
            size,
            mimeType: f.mimeType || 'application/octet-stream',
            status: 'pending',
            partPath: '',
            serverSha256: '',
            bytesReceived: 0,
            savedPath: '',
          };
          fileMap.set(fileId, item);
          normalizedFiles.push({
            fileId,
            name: safeName,
            size,
            mimeType: item.mimeType,
          });
        }

        const autoAccept = this.store.getConfig().autoAccept;
        const transfer = {
          transferId,
          deviceId: device.deviceId,
          deviceName: device.deviceName,
          direction: 'phone_to_pc',
          status: autoAccept ? 'accepted' : 'pending',
          files: fileMap,
          createdAt: Date.now(),
        };
        this.incomingTransfers.set(transferId, transfer);

        if (autoAccept) {
          this._sendToDevice(device.deviceId, {
            type: 'offer_response',
            transferId,
            accepted: true,
            autoAccepted: true,
          });
          this.emit('transfer-accepted', {
            transferId,
            direction: 'phone_to_pc',
            deviceId: device.deviceId,
            deviceName: device.deviceName,
            files: normalizedFiles,
          });
        } else {
          this.emit('incoming-offer', {
            transferId,
            direction: 'phone_to_pc',
            deviceId: device.deviceId,
            deviceName: device.deviceName,
            files: normalizedFiles,
            totalSize: normalizedFiles.reduce((acc, f) => acc + f.size, 0),
          });
        }
        break;
      }

      case 'offer_response': {
        const transfer = this.outgoingTransfers.get(msg.transferId);
        if (!transfer || transfer.deviceId !== device.deviceId) return;
        transfer.status = msg.accepted ? 'accepted' : 'declined';
        this.emit('outgoing-offer-response', {
          transferId: transfer.transferId,
          deviceId: device.deviceId,
          deviceName: device.deviceName,
          accepted: Boolean(msg.accepted),
          reason: msg.reason || '',
        });
        if (!msg.accepted) {
          for (const f of transfer.files.values()) {
            const entry = this.store.addHistory({
              transferId: transfer.transferId,
              fileId: f.fileId,
              fileName: f.name,
              size: f.size,
              direction: 'pc_to_phone',
              peerDeviceId: device.deviceId,
              peerDeviceName: device.deviceName,
              status: 'declined',
              verified: false,
              error: msg.reason || '对方拒绝接收',
            });
            this.emit('history-updated', entry);
          }
        }
        break;
      }

      case 'transfer_progress': {
        this.emit('transfer-progress', {
          transferId: msg.transferId,
          fileId: msg.fileId,
          fileName: msg.fileName || '',
          direction: msg.direction || 'pc_to_phone',
          bytesTransferred: Number(msg.bytesTransferred) || 0,
          totalBytes: Number(msg.totalBytes) || 0,
          speedBps: Number(msg.speedBps) || 0,
          percent: Number(msg.totalBytes) > 0
            ? Math.min(100, Math.round((Number(msg.bytesTransferred) / Number(msg.totalBytes)) * 100))
            : 0,
          peerDeviceId: device.deviceId,
          peerDeviceName: device.deviceName,
        });
        break;
      }

      case 'file_complete': {
        const transfer = this.outgoingTransfers.get(msg.transferId);
        if (!transfer || transfer.deviceId !== device.deviceId) return;
        const f = transfer.files.get(msg.fileId);
        if (!f) return;
        f.status = msg.status || (msg.verified ? 'completed' : 'failed');
        const historyEntry = this.store.addHistory({
          transferId: transfer.transferId,
          fileId: f.fileId,
          fileName: f.name,
          size: f.size,
          direction: 'pc_to_phone',
          peerDeviceId: device.deviceId,
          peerDeviceName: device.deviceName,
          status: f.status,
          sha256: msg.sha256 || f.sha256 || '',
          verified: Boolean(msg.verified),
          savedPath: f.localPath || '',
          error: msg.error || '',
        });
        this.emit('file-complete', historyEntry);
        this.emit('history-updated', historyEntry);
        break;
      }

      case 'clipboard_message': {
        const text = String(msg.text || '');
        if (!text) return;
        const saved = this.store.addMessage({
          id: msg.id || crypto.randomUUID(),
          text,
          senderName: msg.senderName || device.deviceName,
          senderPlatform: msg.senderPlatform || device.platform || 'android',
          direction: 'incoming',
          timestamp: msg.timestamp || Date.now(),
        });
        this.emit('clipboard-message', saved);
        break;
      }

      case 'ping': {
        this._sendToDevice(device.deviceId, { type: 'pong', ts: Date.now() });
        break;
      }

      default:
        break;
    }
  }

  respondToOffer(transferId, accepted, reason = '') {
    const transfer = this.incomingTransfers.get(transferId);
    if (!transfer) {
      throw new Error('Transfer offer not found');
    }
    transfer.status = accepted ? 'accepted' : 'declined';
    this._sendToDevice(transfer.deviceId, {
      type: 'offer_response',
      transferId,
      accepted: Boolean(accepted),
      reason,
    });
    if (!accepted) {
      for (const f of transfer.files.values()) {
        const entry = this.store.addHistory({
          transferId,
          fileId: f.fileId,
          fileName: f.name,
          size: f.size,
          direction: 'phone_to_pc',
          peerDeviceId: transfer.deviceId,
          peerDeviceName: transfer.deviceName,
          status: 'declined',
          verified: false,
          error: reason || '已拒绝接收',
        });
        this.emit('history-updated', entry);
      }
      this.incomingTransfers.delete(transferId);
    } else {
      this.emit('transfer-accepted', {
        transferId,
        direction: 'phone_to_pc',
        deviceId: transfer.deviceId,
        deviceName: transfer.deviceName,
        files: Array.from(transfer.files.values()).map((f) => ({
          fileId: f.fileId,
          name: f.name,
          size: f.size,
          mimeType: f.mimeType,
        })),
      });
    }
    return { transferId, accepted: Boolean(accepted) };
  }

  sendFilesToDevice(deviceId, filePaths) {
    if (!Array.isArray(filePaths) || filePaths.length === 0) {
      throw new Error('No files selected');
    }
    const online = this.getOnlineDeviceIds();
    const targetId = deviceId || online[0];
    if (!targetId || !this.clients.has(targetId)) {
      throw new Error('目标手机当前未在线，请先扫码连接');
    }
    const deviceRecord = this.store.getPairedDevices().find((d) => d.deviceId === targetId);
    const transferId = crypto.randomUUID();
    const fileMap = new Map();
    const filesMeta = [];

    for (const rawPath of filePaths) {
      const absPath = path.resolve(rawPath);
      const stat = fs.statSync(absPath);
      if (!stat.isFile()) {
        continue;
      }
      const fileId = crypto.randomUUID();
      const name = path.basename(absPath);
      const info = {
        fileId,
        name,
        size: stat.size,
        mimeType: 'application/octet-stream',
        localPath: absPath,
        sha256: '',
        status: 'pending',
      };
      fileMap.set(fileId, info);
      filesMeta.push({
        fileId,
        name,
        size: stat.size,
        mimeType: info.mimeType,
      });
    }

    if (filesMeta.length === 0) {
      throw new Error('未找到可发送的有效文件');
    }

    const transfer = {
      transferId,
      deviceId: targetId,
      deviceName: deviceRecord ? deviceRecord.deviceName : 'Android 设备',
      direction: 'pc_to_phone',
      status: 'pending',
      files: fileMap,
      createdAt: Date.now(),
    };
    this.outgoingTransfers.set(transferId, transfer);

    const cfg = this.store.getConfig();
    this._sendToDevice(targetId, {
      type: 'offer_request',
      transferId,
      direction: 'pc_to_phone',
      senderName: cfg.deviceName,
      files: filesMeta,
    });

    this.emit('outgoing-offer-sent', {
      transferId,
      deviceId: targetId,
      deviceName: transfer.deviceName,
      files: filesMeta,
    });

    return { transferId, deviceId: targetId, files: filesMeta };
  }

  sendClipboardText(text, targetDeviceId = null) {
    const content = String(text || '');
    if (!content.trim()) {
      throw new Error('消息内容不能为空');
    }
    const cfg = this.store.getConfig();
    const msg = this.store.addMessage({
      id: crypto.randomUUID(),
      text: content,
      senderName: cfg.deviceName,
      senderPlatform: 'desktop',
      direction: 'outgoing',
      timestamp: Date.now(),
    });
    const wire = {
      type: 'clipboard_message',
      id: msg.id,
      text: msg.text,
      senderName: msg.senderName,
      senderPlatform: 'desktop',
      timestamp: msg.timestamp,
    };
    let delivered = 0;
    if (targetDeviceId) {
      delivered = this._sendToDevice(targetDeviceId, wire) ? 1 : 0;
    } else {
      delivered = this._broadcast(wire);
    }
    this.emit('clipboard-message', msg);
    return { message: msg, delivered };
  }

  revokeDevice(deviceId) {
    this._sendToDevice(deviceId, { type: 'device_revoked', reason: 'Removed by desktop' });
    const sockets = this.clients.get(deviceId);
    if (sockets) {
      for (const ws of sockets) {
        try {
          ws.close(4001, 'Device revoked');
        } catch (_) {
          // ignore
        }
      }
      this.clients.delete(deviceId);
    }
    const removed = this.store.removePairedDevice(deviceId);
    this.emit('device-status', { deviceId, online: false, revoked: true });
    return removed;
  }

  _serveMobileWebAsset(res, fileName, contentType) {
    const assetPath = path.join(__dirname, '..', 'mobile-web', fileName);
    if (!fs.existsSync(assetPath)) {
      res.writeHead(404);
      res.end('Not found');
      return;
    }
    const content = fs.readFileSync(assetPath);
    res.writeHead(200, {
      'Content-Type': contentType,
      'Content-Length': content.length,
      'Cache-Control': 'no-store',
    });
    res.end(content);
  }

  async _handleHttp(req, res) {
    const parsedUrl = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
    const pathname = parsedUrl.pathname;
    const method = req.method.toUpperCase();

    // Built-in mobile / iOS Safari PWA routes
    if (method === 'GET' && (pathname === '/' || pathname === '/m' || pathname === '/m/')) {
      return this._serveMobileWebAsset(res, 'index.html', 'text/html; charset=utf-8');
    }
    if (method === 'GET' && pathname === '/m/styles.css') {
      return this._serveMobileWebAsset(res, 'styles.css', 'text/css; charset=utf-8');
    }
    if (method === 'GET' && pathname === '/m/app.js') {
      return this._serveMobileWebAsset(res, 'app.js', 'application/javascript; charset=utf-8');
    }
    if (method === 'GET' && pathname === '/m/manifest.json') {
      return this._serveMobileWebAsset(res, 'manifest.json', 'application/manifest+json; charset=utf-8');
    }
    if (method === 'GET' && pathname === '/m/icon.svg') {
      return this._serveMobileWebAsset(res, 'icon.svg', 'image/svg+xml');
    }

    // Unauthenticated health probe for QR host fallback testing
    if (method === 'GET' && pathname === '/api/health') {
      const cfg = this.store.getConfig();
      return sendJson(res, 200, {
        ok: true,
        app: 'LanDrop',
        v: 1,
        deviceId: cfg.deviceId,
        deviceName: cfg.deviceName,
      });
    }

    // Pairing endpoint
    if (method === 'POST' && pathname === '/api/pair') {
      let body;
      try {
        body = await readJsonBody(req);
      } catch (err) {
        return sendJson(res, 400, { error: err.message });
      }
      const { pairToken, deviceId, deviceName, platform } = body || {};
      if (!pairToken || pairToken !== this.pairToken) {
        return sendJson(res, 403, { error: '配对码无效或已过期，请刷新电脑端二维码后重试' });
      }
      const cleanDeviceId = String(deviceId || crypto.randomUUID()).slice(0, 120);
      const cleanName = String(deviceName || 'Android 手机').slice(0, 120);
      const authToken = crypto.randomBytes(32).toString('hex');

      const record = this.store.upsertPairedDevice({
        deviceId: cleanDeviceId,
        deviceName: cleanName,
        platform: platform || 'android',
        authToken,
      });

      const cfg = this.store.getConfig();
      this.emit('device-paired', {
        deviceId: record.deviceId,
        deviceName: record.deviceName,
        platform: record.platform,
        pairedAt: record.pairedAt,
      });

      return sendJson(res, 200, {
        authToken: record.authToken,
        serverDeviceId: cfg.deviceId,
        serverDeviceName: cfg.deviceName,
        serverPlatform: 'desktop',
        autoAccept: cfg.autoAccept,
        protocolVersion: 1,
      });
    }

    // All remaining endpoints require device authToken
    const device = this._authenticate(req, parsedUrl);
    if (!device) {
      return sendJson(res, 401, { error: '未授权或设备配对已失效' });
    }

    if (method === 'GET' && pathname === '/api/ping') {
      const cfg = this.store.getConfig();
      return sendJson(res, 200, {
        ok: true,
        serverDeviceId: cfg.deviceId,
        serverDeviceName: cfg.deviceName,
        autoAccept: cfg.autoAccept,
        protocolVersion: 1,
      });
    }

    if (method === 'GET' && pathname === '/api/messages') {
      return sendJson(res, 200, { messages: this.store.getMessages() });
    }

    if (method === 'POST' && pathname === '/api/messages') {
      let body;
      try {
        body = await readJsonBody(req);
      } catch (err) {
        return sendJson(res, 400, { error: err.message });
      }
      const text = String(body.text || '');
      if (!text.trim()) {
        return sendJson(res, 400, { error: '消息内容不能为空' });
      }
      const saved = this.store.addMessage({
        id: body.id || crypto.randomUUID(),
        text,
        senderName: body.senderName || device.deviceName,
        senderPlatform: body.senderPlatform || device.platform || 'android',
        direction: 'incoming',
        timestamp: body.timestamp || Date.now(),
      });
      this.emit('clipboard-message', saved);
      return sendJson(res, 200, { message: saved });
    }

    // Upload file: PUT /api/upload/:transferId/:fileId
    const uploadMatch = pathname.match(/^\/api\/upload\/([^/]+)\/([^/]+)$/);
    if (method === 'PUT' && uploadMatch) {
      const transferId = decodeURIComponent(uploadMatch[1]);
      const fileId = decodeURIComponent(uploadMatch[2]);
      return this._handleFileUpload(req, res, device, transferId, fileId);
    }

    // Commit & verify uploaded file: POST /api/upload/:transferId/:fileId/commit
    const commitMatch = pathname.match(/^\/api\/upload\/([^/]+)\/([^/]+)\/commit$/);
    if (method === 'POST' && commitMatch) {
      const transferId = decodeURIComponent(commitMatch[1]);
      const fileId = decodeURIComponent(commitMatch[2]);
      return this._handleUploadCommit(req, res, device, transferId, fileId);
    }

    // Download file hash: GET /api/download/:transferId/:fileId/hash
    const dlHashMatch = pathname.match(/^\/api\/download\/([^/]+)\/([^/]+)\/hash$/);
    if (method === 'GET' && dlHashMatch) {
      const transferId = decodeURIComponent(dlHashMatch[1]);
      const fileId = decodeURIComponent(dlHashMatch[2]);
      return this._handleDownloadHash(res, device, transferId, fileId);
    }

    // Download file stream: GET /api/download/:transferId/:fileId
    const dlMatch = pathname.match(/^\/api\/download\/([^/]+)\/([^/]+)$/);
    if (method === 'GET' && dlMatch) {
      const transferId = decodeURIComponent(dlMatch[1]);
      const fileId = decodeURIComponent(dlMatch[2]);
      return this._handleFileDownload(req, res, device, transferId, fileId);
    }

    return sendJson(res, 404, { error: 'Not found' });
  }

  async _handleFileUpload(req, res, device, transferId, fileId) {
    let transfer = this.incomingTransfers.get(transferId);

    // If autoAccept is on and client skipped WS offer, allow direct upload registration
    if (!transfer && this.store.getConfig().autoAccept) {
      transfer = {
        transferId,
        deviceId: device.deviceId,
        deviceName: device.deviceName,
        direction: 'phone_to_pc',
        status: 'accepted',
        files: new Map(),
        createdAt: Date.now(),
      };
      this.incomingTransfers.set(transferId, transfer);
    }

    if (!transfer || transfer.deviceId !== device.deviceId) {
      return sendJson(res, 404, { error: '传输会话不存在' });
    }
    if (transfer.status !== 'accepted') {
      return sendJson(res, 403, { error: '该传输尚未被电脑端同意接收' });
    }

    const headerName = req.headers['x-file-name']
      ? decodeURIComponent(String(req.headers['x-file-name']))
      : '';
    const headerSize = Number(req.headers['x-file-size'] || req.headers['content-length'] || 0);
    const headerSha256 = String(req.headers['x-file-sha256'] || '').trim().toLowerCase();

    let fileInfo = transfer.files.get(fileId);
    if (!fileInfo) {
      fileInfo = {
        fileId,
        name: sanitizeFileName(headerName || `file_${fileId}`),
        size: Math.max(0, headerSize),
        mimeType: String(req.headers['content-type'] || 'application/octet-stream'),
        status: 'transferring',
        partPath: '',
        serverSha256: '',
        bytesReceived: 0,
        savedPath: '',
      };
      transfer.files.set(fileId, fileInfo);
    } else if (headerName) {
      fileInfo.name = sanitizeFileName(headerName);
    }

    const totalBytes = fileInfo.size || headerSize;
    const saveDir = this.store.getConfig().saveDir;
    fs.mkdirSync(saveDir, { recursive: true });
    const partPath = path.join(saveDir, `.landrop-${fileId.replace(/[^a-zA-Z0-9_-]/g, '')}.part`);
    fileInfo.partPath = partPath;
    fileInfo.status = 'transferring';

    const hash = crypto.createHash('sha256');
    const writeStream = fs.createWriteStream(partPath, { highWaterMark: STREAM_HIGH_WATER_MARK });

    let bytesReceived = 0;
    let lastEmitAt = Date.now();
    let lastEmitBytes = 0;
    let smoothedSpeed = 0;
    const startedAt = Date.now();

    const cleanupPart = () => {
      try {
        if (fs.existsSync(partPath)) fs.unlinkSync(partPath);
      } catch (_) {
        // ignore
      }
    };

    const emitProgress = (force = false) => {
      const now = Date.now();
      const deltaMs = now - lastEmitAt;
      if (!force && deltaMs < 250) return;
      const deltaBytes = bytesReceived - lastEmitBytes;
      const instSpeed = deltaMs > 0 ? (deltaBytes * 1000) / deltaMs : 0;
      smoothedSpeed = smoothedSpeed === 0 ? instSpeed : smoothedSpeed * 0.4 + instSpeed * 0.6;
      const speedBps = force
        ? Math.round(bytesReceived / Math.max(0.05, (now - startedAt) / 1000))
        : Math.round(smoothedSpeed);
      lastEmitAt = now;
      lastEmitBytes = bytesReceived;

      const percent = totalBytes > 0 ? Math.min(100, Math.round((bytesReceived / totalBytes) * 100)) : 100;
      this.emit('transfer-progress', {
        transferId,
        fileId,
        fileName: fileInfo.name,
        direction: 'phone_to_pc',
        bytesTransferred: bytesReceived,
        totalBytes: totalBytes || bytesReceived,
        speedBps,
        percent,
        peerDeviceId: device.deviceId,
        peerDeviceName: device.deviceName,
      });
    };

    const hashTap = new Transform({
      highWaterMark: STREAM_HIGH_WATER_MARK,
      transform(chunk, _encoding, callback) {
        bytesReceived += chunk.length;
        hash.update(chunk);
        emitProgress(false);
        callback(null, chunk);
      },
    });

    pipeline(req, hashTap, writeStream, (err) => {
      if (err) {
        cleanupPart();
        fileInfo.status = 'failed';
        const isAborted = err.code === 'ERR_STREAM_PREMATURE_CLOSE' || req.aborted;
        const entry = this.store.addHistory({
          transferId,
          fileId,
          fileName: fileInfo.name,
          size: totalBytes || bytesReceived,
          direction: 'phone_to_pc',
          peerDeviceId: device.deviceId,
          peerDeviceName: device.deviceName,
          status: 'failed',
          verified: false,
          error: isAborted ? '传输中断' : `写入文件失败: ${err.message}`,
        });
        this.emit('file-complete', entry);
        this.emit('history-updated', entry);
        if (!res.writableEnded) {
          sendJson(res, isAborted ? 499 : 500, { error: entry.error });
        }
        return;
      }

      const serverSha256 = hash.digest('hex');
      fileInfo.bytesReceived = bytesReceived;
      fileInfo.size = bytesReceived;
      fileInfo.serverSha256 = serverSha256;
      emitProgress(true);

      // Single-step commit if client provided X-File-SHA256 upfront
      if (headerSha256) {
        if (headerSha256 !== serverSha256) {
          cleanupPart();
          fileInfo.status = 'failed';
          const entry = this.store.addHistory({
            transferId,
            fileId,
            fileName: fileInfo.name,
            size: bytesReceived,
            direction: 'phone_to_pc',
            peerDeviceId: device.deviceId,
            peerDeviceName: device.deviceName,
            status: 'failed',
            sha256: serverSha256,
            verified: false,
            error: 'SHA-256 校验失败，文件已丢弃',
          });
          this.emit('file-complete', entry);
          this.emit('history-updated', entry);
          return sendJson(res, 409, {
            error: 'SHA-256 校验不匹配',
            expectedSha256: headerSha256,
            actualSha256: serverSha256,
            verified: false,
          });
        }

        const finalPath = resolveUniquePath(saveDir, fileInfo.name);
        fs.renameSync(partPath, finalPath);
        fileInfo.savedPath = finalPath;
        fileInfo.status = 'completed';

        const entry = this.store.addHistory({
          transferId,
          fileId,
          fileName: path.basename(finalPath),
          size: bytesReceived,
          direction: 'phone_to_pc',
          peerDeviceId: device.deviceId,
          peerDeviceName: device.deviceName,
          status: 'completed',
          sha256: serverSha256,
          verified: true,
          savedPath: finalPath,
        });
        this.emit('file-complete', entry);
        this.emit('history-updated', entry);
        return sendJson(res, 200, {
          fileId,
          bytesReceived,
          sha256: serverSha256,
          verified: true,
          committed: true,
          savedName: path.basename(finalPath),
          savedPath: finalPath,
        });
      }

      // Two-phase verification: wait for /commit with client's streaming SHA-256
      fileInfo.status = 'awaiting_commit';
      return sendJson(res, 200, {
        fileId,
        bytesReceived,
        sha256: serverSha256,
        verified: false,
        committed: false,
      });
    });
  }

  async _handleUploadCommit(req, res, device, transferId, fileId) {
    const transfer = this.incomingTransfers.get(transferId);
    if (!transfer || transfer.deviceId !== device.deviceId) {
      return sendJson(res, 404, { error: '传输会话不存在' });
    }
    const fileInfo = transfer.files.get(fileId);
    if (!fileInfo || fileInfo.status !== 'awaiting_commit') {
      return sendJson(res, 400, { error: '文件尚未上传完成或已提交' });
    }

    let body;
    try {
      body = await readJsonBody(req);
    } catch (err) {
      return sendJson(res, 400, { error: err.message });
    }

    const clientSha256 = String(body.sha256 || '').trim().toLowerCase();
    const serverSha256 = fileInfo.serverSha256;

    if (!clientSha256 || clientSha256 !== serverSha256) {
      try {
        if (fileInfo.partPath && fs.existsSync(fileInfo.partPath)) {
          fs.unlinkSync(fileInfo.partPath);
        }
      } catch (_) {
        // ignore
      }
      fileInfo.status = 'failed';
      const entry = this.store.addHistory({
        transferId,
        fileId,
        fileName: fileInfo.name,
        size: fileInfo.bytesReceived,
        direction: 'phone_to_pc',
        peerDeviceId: device.deviceId,
        peerDeviceName: device.deviceName,
        status: 'failed',
        sha256: serverSha256,
        verified: false,
        error: 'SHA-256 校验失败，文件已丢弃',
      });
      this.emit('file-complete', entry);
      this.emit('history-updated', entry);
      return sendJson(res, 409, {
        error: 'SHA-256 校验不匹配',
        clientSha256,
        serverSha256,
        verified: false,
      });
    }

    const saveDir = this.store.getConfig().saveDir;
    const finalPath = resolveUniquePath(saveDir, fileInfo.name);
    fs.renameSync(fileInfo.partPath, finalPath);
    fileInfo.savedPath = finalPath;
    fileInfo.status = 'completed';

    const entry = this.store.addHistory({
      transferId,
      fileId,
      fileName: path.basename(finalPath),
      size: fileInfo.bytesReceived,
      direction: 'phone_to_pc',
      peerDeviceId: device.deviceId,
      peerDeviceName: device.deviceName,
      status: 'completed',
      sha256: serverSha256,
      verified: true,
      savedPath: finalPath,
    });

    this.emit('file-complete', entry);
    this.emit('history-updated', entry);

    return sendJson(res, 200, {
      fileId,
      verified: true,
      sha256: serverSha256,
      savedName: path.basename(finalPath),
      savedPath: finalPath,
    });
  }

  async _handleFileDownload(req, res, device, transferId, fileId) {
    const transfer = this.outgoingTransfers.get(transferId);
    if (!transfer || transfer.deviceId !== device.deviceId) {
      return sendJson(res, 404, { error: '下载任务不存在' });
    }
    const fileInfo = transfer.files.get(fileId);
    if (!fileInfo || !fs.existsSync(fileInfo.localPath)) {
      return sendJson(res, 404, { error: '本地源文件不存在' });
    }

    const stat = fs.statSync(fileInfo.localPath);
    fileInfo.size = stat.size;
    fileInfo.status = 'transferring';

    res.writeHead(200, {
      'Content-Type': fileInfo.mimeType || 'application/octet-stream',
      'Content-Length': stat.size,
      'Content-Disposition': `attachment; filename*=UTF-8''${encodeURIComponent(fileInfo.name)}`,
      'X-File-Name': encodeURIComponent(fileInfo.name),
      'X-File-Size': String(stat.size),
      'Cache-Control': 'no-store',
    });

    const hash = crypto.createHash('sha256');
    const readStream = fs.createReadStream(fileInfo.localPath, { highWaterMark: STREAM_HIGH_WATER_MARK });
    let bytesSent = 0;
    let lastEmitAt = Date.now();
    let lastEmitBytes = 0;
    let smoothedSpeed = 0;
    const startedAt = Date.now();

    const emitProgress = (force = false) => {
      const now = Date.now();
      const deltaMs = now - lastEmitAt;
      if (!force && deltaMs < 250) return;
      const deltaBytes = bytesSent - lastEmitBytes;
      const instSpeed = deltaMs > 0 ? (deltaBytes * 1000) / deltaMs : 0;
      smoothedSpeed = smoothedSpeed === 0 ? instSpeed : smoothedSpeed * 0.4 + instSpeed * 0.6;
      const speedBps = force
        ? Math.round(bytesSent / Math.max(0.05, (now - startedAt) / 1000))
        : Math.round(smoothedSpeed);
      lastEmitAt = now;
      lastEmitBytes = bytesSent;

      const percent = stat.size > 0 ? Math.min(100, Math.round((bytesSent / stat.size) * 100)) : 100;
      this.emit('transfer-progress', {
        transferId,
        fileId,
        fileName: fileInfo.name,
        direction: 'pc_to_phone',
        bytesTransferred: bytesSent,
        totalBytes: stat.size,
        speedBps,
        percent,
        peerDeviceId: device.deviceId,
        peerDeviceName: device.deviceName,
      });
    };

    const hashTap = new Transform({
      highWaterMark: STREAM_HIGH_WATER_MARK,
      transform(chunk, _encoding, callback) {
        bytesSent += chunk.length;
        hash.update(chunk);
        emitProgress(false);
        callback(null, chunk);
      },
      flush(callback) {
        fileInfo.sha256 = hash.digest('hex');
        emitProgress(true);
        callback();
      },
    });

    res.on('close', () => {
      if (!res.writableFinished) {
        readStream.destroy();
      }
    });

    pipeline(readStream, hashTap, res, () => {
      // errors (such as client abort) are cleaned up automatically by pipeline
    });
  }

  async _handleDownloadHash(res, device, transferId, fileId) {
    const transfer = this.outgoingTransfers.get(transferId);
    if (!transfer || transfer.deviceId !== device.deviceId) {
      return sendJson(res, 404, { error: '下载任务不存在' });
    }
    const fileInfo = transfer.files.get(fileId);
    if (!fileInfo || !fs.existsSync(fileInfo.localPath)) {
      return sendJson(res, 404, { error: '本地源文件不存在' });
    }
    if (!fileInfo.sha256) {
      fileInfo.sha256 = await computeFileSha256(fileInfo.localPath);
    }
    return sendJson(res, 200, {
      fileId,
      sha256: fileInfo.sha256,
      size: fileInfo.size,
    });
  }
}

module.exports = {
  LanDropServer,
  sanitizeFileName,
  resolveUniquePath,
  computeFileSha256,
};
