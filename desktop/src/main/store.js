'use strict';

const fs = require('fs');
const path = require('path');
const os = require('os');
const crypto = require('crypto');

const MAX_HISTORY = 500;
const MAX_MESSAGES = 200;

class DataStore {
  constructor(filePath) {
    this.filePath = filePath;
    this.data = this._load();
  }

  _defaultData() {
    return {
      deviceId: crypto.randomUUID(),
      deviceName: os.hostname() || 'LanDrop-PC',
      saveDir: path.join(os.homedir(), 'Downloads', 'LanDrop'),
      autoAccept: false,
      port: 52525,
      preferredHost: '',
      pairedDevices: {},
      history: [],
      messages: [],
    };
  }

  _load() {
    const defaults = this._defaultData();
    try {
      if (fs.existsSync(this.filePath)) {
        const raw = fs.readFileSync(this.filePath, 'utf8');
        const parsed = JSON.parse(raw);
        return {
          ...defaults,
          ...parsed,
          pairedDevices: parsed.pairedDevices && typeof parsed.pairedDevices === 'object'
            ? parsed.pairedDevices
            : {},
          history: Array.isArray(parsed.history) ? parsed.history : [],
          messages: Array.isArray(parsed.messages) ? parsed.messages : [],
        };
      }
    } catch (err) {
      // Fallback to defaults if store file is unreadable or corrupt
    }
    this._saveData(defaults);
    return defaults;
  }

  _saveData(data) {
    const dir = path.dirname(this.filePath);
    fs.mkdirSync(dir, { recursive: true });
    const tmpPath = `${this.filePath}.${process.pid}.${Date.now()}.tmp`;
    fs.writeFileSync(tmpPath, JSON.stringify(data, null, 2), 'utf8');
    fs.renameSync(tmpPath, this.filePath);
  }

  save() {
    this._saveData(this.data);
  }

  getConfig() {
    return {
      deviceId: this.data.deviceId,
      deviceName: this.data.deviceName,
      saveDir: this.data.saveDir,
      autoAccept: Boolean(this.data.autoAccept),
      port: Number(this.data.port) || 52525,
      preferredHost: this.data.preferredHost || '',
    };
  }

  updateConfig(partial) {
    const allowed = ['deviceName', 'saveDir', 'autoAccept', 'port', 'preferredHost'];
    for (const key of allowed) {
      if (partial[key] !== undefined) {
        this.data[key] = partial[key];
      }
    }
    this.save();
    return this.getConfig();
  }

  upsertPairedDevice(device) {
    const now = Date.now();
    const existing = this.data.pairedDevices[device.deviceId] || {};
    const record = {
      deviceId: device.deviceId,
      deviceName: device.deviceName || existing.deviceName || 'Android 设备',
      platform: device.platform || existing.platform || 'android',
      authToken: device.authToken || existing.authToken,
      pairedAt: existing.pairedAt || now,
      lastSeenAt: now,
    };
    this.data.pairedDevices[device.deviceId] = record;
    this.save();
    return record;
  }

  touchDevice(deviceId) {
    const dev = this.data.pairedDevices[deviceId];
    if (dev) {
      const now = Date.now();
      const shouldPersist = !dev.lastSeenAt || now - dev.lastSeenAt > 30000;
      dev.lastSeenAt = now;
      if (shouldPersist) {
        this.save();
      }
    }
  }

  findDeviceByToken(token) {
    if (!token) return null;
    for (const dev of Object.values(this.data.pairedDevices)) {
      if (dev.authToken === token) {
        return dev;
      }
    }
    return null;
  }

  getPairedDevices() {
    return Object.values(this.data.pairedDevices)
      .map((d) => ({
        deviceId: d.deviceId,
        deviceName: d.deviceName,
        platform: d.platform,
        pairedAt: d.pairedAt,
        lastSeenAt: d.lastSeenAt,
      }))
      .sort((a, b) => (b.lastSeenAt || 0) - (a.lastSeenAt || 0));
  }

  removePairedDevice(deviceId) {
    if (this.data.pairedDevices[deviceId]) {
      delete this.data.pairedDevices[deviceId];
      this.save();
      return true;
    }
    return false;
  }

  addHistory(entry) {
    const item = {
      id: entry.id || crypto.randomUUID(),
      transferId: entry.transferId || '',
      fileId: entry.fileId || '',
      fileName: entry.fileName || 'unknown',
      size: Number(entry.size) || 0,
      direction: entry.direction || 'phone_to_pc',
      peerDeviceId: entry.peerDeviceId || '',
      peerDeviceName: entry.peerDeviceName || '',
      status: entry.status || 'completed',
      sha256: entry.sha256 || '',
      verified: Boolean(entry.verified),
      savedPath: entry.savedPath || '',
      error: entry.error || '',
      timestamp: entry.timestamp || Date.now(),
    };
    this.data.history.unshift(item);
    if (this.data.history.length > MAX_HISTORY) {
      this.data.history.length = MAX_HISTORY;
    }
    this.save();
    return item;
  }

  getHistory() {
    return [...this.data.history];
  }

  clearHistory() {
    this.data.history = [];
    this.save();
  }

  addMessage(msg) {
    const item = {
      id: msg.id || crypto.randomUUID(),
      text: String(msg.text ?? ''),
      senderName: msg.senderName || '',
      senderPlatform: msg.senderPlatform || 'desktop',
      direction: msg.direction || 'outgoing',
      timestamp: msg.timestamp || Date.now(),
    };
    this.data.messages.unshift(item);
    if (this.data.messages.length > MAX_MESSAGES) {
      this.data.messages.length = MAX_MESSAGES;
    }
    this.save();
    return item;
  }

  getMessages() {
    return [...this.data.messages];
  }

  clearMessages() {
    this.data.messages = [];
    this.save();
  }
}

module.exports = { DataStore };
