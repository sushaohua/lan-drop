'use strict';

const state = {
  serverInfo: null,
  qr: null,
  devices: [],
  history: [],
  messages: [],
  pendingOffers: new Map(),
  activeTransfers: new Map(),
};

const $ = (id) => document.getElementById(id);

function formatBytes(bytes) {
  const value = Number(bytes) || 0;
  if (value < 1024) return `${value} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let v = value / 1024;
  let i = 0;
  while (v >= 1024 && i < units.length - 1) {
    v /= 1024;
    i += 1;
  }
  return `${v.toFixed(v >= 100 ? 0 : 1)} ${units[i]}`;
}

function formatTime(ts) {
  if (!ts) return '-';
  return new Date(ts).toLocaleString('zh-CN', { hour12: false });
}

function escapeHtml(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function showToast(text, isError = false) {
  const container = $('toastContainer');
  const el = document.createElement('div');
  el.className = `toast${isError ? ' error' : ''}`;
  el.textContent = text;
  container.appendChild(el);
  setTimeout(() => {
    el.remove();
  }, 3200);
}

function renderServerAndQr() {
  if (!state.serverInfo || !state.qr) return;
  const info = state.serverInfo;
  $('serverAddressText').textContent = `${info.host}:${info.port}`;
  $('qrImage').src = state.qr.dataUrl;
  $('qrEndpointCode').textContent = `http://${state.qr.payload.host}:${state.qr.payload.port}`;
  $('qrDeviceName').textContent = info.deviceName;
  $('settingDeviceName').value = info.deviceName;
  $('settingSaveDir').value = info.saveDir;
  $('settingAutoAccept').checked = Boolean(info.autoAccept);
  $('quickAutoAccept').checked = Boolean(info.autoAccept);

  const select = $('networkInterfaceSelect');
  const interfaces = info.interfaces || [];
  select.innerHTML = '';
  if (interfaces.length === 0) {
    const opt = document.createElement('option');
    opt.value = info.host;
    opt.textContent = `默认 (${info.host})`;
    select.appendChild(opt);
  } else {
    for (const iface of interfaces) {
      const opt = document.createElement('option');
      opt.value = iface.address;
      opt.textContent = `${iface.name} (${iface.address})`;
      if (iface.address === state.qr.payload.host) {
        opt.selected = true;
      }
      select.appendChild(opt);
    }
  }
}

function renderDevices() {
  const onlineDevices = state.devices.filter((d) => d.online);
  $('onlineCount').textContent = String(onlineDevices.length);
  $('pairedDevicesCount').textContent = `${state.devices.length} 台设备`;

  const select = $('targetDeviceSelect');
  const prevValue = select.value;
  select.innerHTML = '';
  if (onlineDevices.length === 0) {
    const opt = document.createElement('option');
    opt.value = '';
    opt.textContent = '暂无在线手机（请先扫码）';
    select.appendChild(opt);
  } else {
    for (const dev of onlineDevices) {
      const opt = document.createElement('option');
      opt.value = dev.deviceId;
      opt.textContent = `${dev.deviceName} (在线)`;
      select.appendChild(opt);
    }
    if (onlineDevices.some((d) => d.deviceId === prevValue)) {
      select.value = prevValue;
    }
  }

  const list = $('devicesList');
  if (state.devices.length === 0) {
    list.className = 'devices-list empty-state';
    list.textContent = '尚未配对任何手机，请先扫描二维码';
    return;
  }

  list.className = 'devices-list';
  list.innerHTML = state.devices
    .map(
      (d) => `
      <div class="device-item">
        <div class="device-left">
          <div style="display:flex;align-items:center;gap:8px;">
            <span class="dot ${d.online ? 'online' : 'offline'}"></span>
            <strong>${escapeHtml(d.deviceName)}</strong>
            <span class="pill ${d.online ? 'pill-ok' : 'pill-out'}">${d.online ? '在线' : '离线'}</span>
          </div>
          <div class="muted small">最近活跃: ${formatTime(d.lastSeenAt)} · ID: ${escapeHtml(d.deviceId.slice(0, 12))}</div>
        </div>
        <button class="btn btn-danger btn-sm" data-revoke="${escapeHtml(d.deviceId)}">移除配对</button>
      </div>
    `
    )
    .join('');

  list.querySelectorAll('[data-revoke]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const id = btn.getAttribute('data-revoke');
      const res = await window.lanDropApi.revokeDevice(id);
      state.devices = res.devices;
      renderDevices();
      showToast('已移除配对设备并断开连接');
    });
  });
}

function renderPendingOffers() {
  const container = $('incomingOffersContainer');
  const badge = $('pendingOffersBadge');
  const offers = Array.from(state.pendingOffers.values());

  if (offers.length === 0) {
    container.innerHTML = '';
    badge.classList.add('hidden');
    return;
  }

  badge.textContent = String(offers.length);
  badge.classList.remove('hidden');

  container.innerHTML = offers
    .map((offer) => {
      const names = offer.files.slice(0, 3).map((f) => f.name).join('、');
      const extra = offer.files.length > 3 ? ` 等 ${offer.files.length} 个文件` : ` (${offer.files.length} 个文件)`;
      return `
        <div class="offer-banner">
          <div class="offer-info">
            <h3>收到来自「${escapeHtml(offer.deviceName)}」的文件传输请求</h3>
            <div class="offer-files">${escapeHtml(names)}${extra} · 共 ${formatBytes(offer.totalSize)}</div>
          </div>
          <div class="offer-actions">
            <button class="btn btn-success btn-sm" data-accept="${escapeHtml(offer.transferId)}">接收</button>
            <button class="btn btn-danger btn-sm" data-decline="${escapeHtml(offer.transferId)}">拒绝</button>
          </div>
        </div>
      `;
    })
    .join('');

  container.querySelectorAll('[data-accept]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const transferId = btn.getAttribute('data-accept');
      await window.lanDropApi.respondOffer(transferId, true);
      state.pendingOffers.delete(transferId);
      renderPendingOffers();
    });
  });

  container.querySelectorAll('[data-decline]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const transferId = btn.getAttribute('data-decline');
      await window.lanDropApi.respondOffer(transferId, false, '电脑端已拒绝接收');
      state.pendingOffers.delete(transferId);
      renderPendingOffers();
      showToast('已拒绝传输请求');
    });
  });
}

function renderActiveTransfers() {
  const list = $('activeTransfersList');
  const items = Array.from(state.activeTransfers.values()).slice(0, 20);
  $('activeTransferHint').textContent = items.length ? `共 ${items.length} 项任务` : '等待传输任务';

  if (items.length === 0) {
    list.className = 'transfer-list empty-state';
    list.textContent = '当前没有正在进行的传输';
    return;
  }

  list.className = 'transfer-list';
  list.innerHTML = items
    .map((t) => {
      const isIn = t.direction === 'phone_to_pc';
      const fillClass = t.status === 'completed' ? 'done' : t.status === 'failed' ? 'failed' : '';
      const statusText =
        t.status === 'completed'
          ? t.verified
            ? 'SHA-256 校验通过'
            : '已完成'
          : t.status === 'failed'
            ? t.error || '传输失败'
            : `${t.percent}% · ${formatBytes(t.speedBps)}/s`;
      return `
        <div class="transfer-item">
          <div class="transfer-item-top">
            <span class="file-name">${escapeHtml(t.fileName)}</span>
            <span class="pill ${isIn ? 'pill-in' : 'pill-out'}">${isIn ? '手机 → 电脑' : '电脑 → 手机'}</span>
          </div>
          <div class="progress-track">
            <div class="progress-fill ${fillClass}" style="width:${t.percent}%"></div>
          </div>
          <div class="transfer-item-meta">
            <span>${formatBytes(t.bytesTransferred)} / ${formatBytes(t.totalBytes)}</span>
            <span>${escapeHtml(statusText)}</span>
          </div>
        </div>
      `;
    })
    .join('');
}

function renderMessages() {
  const list = $('messagesList');
  if (state.messages.length === 0) {
    list.className = 'messages-list empty-state';
    list.textContent = '暂无文本消息记录';
    return;
  }

  list.className = 'messages-list';
  list.innerHTML = state.messages
    .map(
      (m, idx) => `
      <div class="message-item">
        <div class="message-meta">
          <span>
            <span class="pill ${m.direction === 'incoming' ? 'pill-in' : 'pill-out'}">
              ${m.direction === 'incoming' ? '来自手机' : '本机发出'}
            </span>
            <strong style="margin-left:6px;color:#e2e8f0;">${escapeHtml(m.senderName || '')}</strong>
            <span style="margin-left:8px;">${formatTime(m.timestamp)}</span>
          </span>
          <button class="btn btn-subtle btn-sm" data-copy-msg="${idx}">复制</button>
        </div>
        <div class="message-body">${escapeHtml(m.text)}</div>
      </div>
    `
    )
    .join('');

  list.querySelectorAll('[data-copy-msg]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const idx = Number(btn.getAttribute('data-copy-msg'));
      const item = state.messages[idx];
      if (!item) return;
      await window.lanDropApi.writeSystemClipboard(item.text);
      showToast('已复制到系统剪贴板');
    });
  });
}

function renderHistory() {
  const list = $('historyList');
  if (state.history.length === 0) {
    list.className = 'history-list empty-state';
    list.textContent = '暂无文件传输记录';
    return;
  }

  list.className = 'history-list';
  list.innerHTML = state.history
    .map((h) => {
      const isIn = h.direction === 'phone_to_pc';
      const ok = h.status === 'completed';
      const shortHash = h.sha256 ? `${h.sha256.slice(0, 12)}...` : '';
      return `
        <div class="history-item">
          <div class="history-left">
            <div class="file-name">${escapeHtml(h.fileName)}</div>
            <div class="history-badges">
              <span class="pill ${isIn ? 'pill-in' : 'pill-out'}">${isIn ? '手机 → 电脑' : '电脑 → 手机'}</span>
              <span class="pill ${ok ? 'pill-ok' : 'pill-fail'}">
                ${ok ? (h.verified ? '✓ SHA-256 校验通过' : '已完成') : escapeHtml(h.error || h.status)}
              </span>
              <span class="muted small">${formatBytes(h.size)} · ${escapeHtml(h.peerDeviceName || '')} · ${formatTime(h.timestamp)}</span>
              ${shortHash ? `<span class="hash-tag" title="点击复制完整 SHA-256" data-copy-hash="${escapeHtml(h.sha256)}">SHA256: ${shortHash}</span>` : ''}
            </div>
          </div>
          ${h.savedPath ? `<button class="btn btn-subtle btn-sm" data-show-file="${escapeHtml(h.savedPath)}">定位文件</button>` : ''}
        </div>
      `;
    })
    .join('');

  list.querySelectorAll('[data-copy-hash]').forEach((el) => {
    el.addEventListener('click', async () => {
      await window.lanDropApi.writeSystemClipboard(el.getAttribute('data-copy-hash'));
      showToast('已复制完整 SHA-256 校验值');
    });
  });

  list.querySelectorAll('[data-show-file]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const ok = await window.lanDropApi.openFileLocation(btn.getAttribute('data-show-file'));
      if (!ok) showToast('文件不存在或已被移动', true);
    });
  });
}

async function sendFilePaths(filePaths) {
  if (!filePaths || filePaths.length === 0) return;
  const deviceId = $('targetDeviceSelect').value;
  if (!deviceId) {
    showToast('当前没有在线手机，请先用 Android App 扫描二维码', true);
    return;
  }
  try {
    const res = await window.lanDropApi.sendFiles(deviceId, filePaths);
    for (const f of res.files) {
      state.activeTransfers.set(`${res.transferId}:${f.fileId}`, {
        transferId: res.transferId,
        fileId: f.fileId,
        fileName: f.name,
        direction: 'pc_to_phone',
        bytesTransferred: 0,
        totalBytes: f.size,
        speedBps: 0,
        percent: 0,
        status: 'pending',
        verified: false,
      });
    }
    renderActiveTransfers();
    showToast(`已向手机发起 ${res.files.length} 个文件的传输请求`);
  } catch (err) {
    showToast(err.message || '发起文件传输失败', true);
  }
}

function wireNavigation() {
  document.querySelectorAll('.nav-item').forEach((btn) => {
    btn.addEventListener('click', () => {
      const tab = btn.getAttribute('data-tab');
      document.querySelectorAll('.nav-item').forEach((b) => b.classList.remove('active'));
      document.querySelectorAll('.tab-panel').forEach((p) => p.classList.remove('active'));
      btn.classList.add('active');
      $(`tab-${tab}`).classList.add('active');
    });
  });
}

function wireControls() {
  $('btnRefreshQr').addEventListener('click', async () => {
    const res = await window.lanDropApi.refreshQr();
    state.serverInfo = res.serverInfo;
    state.qr = res.qr;
    renderServerAndQr();
    showToast('二维码与配对令牌已刷新');
  });

  $('btnCopyPairPayload').addEventListener('click', async () => {
    if (!state.qr) return;
    await window.lanDropApi.writeSystemClipboard(state.qr.raw);
    showToast('已复制文本配对码，可在 Android 端手动粘贴配对');
  });

  $('networkInterfaceSelect').addEventListener('change', async (e) => {
    const res = await window.lanDropApi.updateConfig({ preferredHost: e.target.value });
    state.serverInfo = res.serverInfo;
    state.qr = res.qr;
    renderServerAndQr();
    showToast('已切换局域网网卡并更新二维码');
  });

  const handleAutoAcceptToggle = async (checked) => {
    const res = await window.lanDropApi.updateConfig({ autoAccept: checked });
    state.serverInfo = res.serverInfo;
    state.qr = res.qr;
    renderServerAndQr();
    showToast(checked ? '已开启自动接收手机文件' : '已开启接收前确认提示');
  };

  $('quickAutoAccept').addEventListener('change', (e) => handleAutoAcceptToggle(e.target.checked));
  $('settingAutoAccept').addEventListener('change', (e) => handleAutoAcceptToggle(e.target.checked));

  $('btnPickFiles').addEventListener('click', async () => {
    const paths = await window.lanDropApi.pickFiles();
    await sendFilePaths(paths);
  });

  const dropzone = $('dropzone');
  dropzone.addEventListener('dragover', (e) => {
    e.preventDefault();
    dropzone.classList.add('dragover');
  });
  dropzone.addEventListener('dragleave', () => {
    dropzone.classList.remove('dragover');
  });
  dropzone.addEventListener('drop', async (e) => {
    e.preventDefault();
    dropzone.classList.remove('dragover');
    const paths = [];
    for (const file of Array.from(e.dataTransfer.files || [])) {
      const p = window.lanDropApi.getPathForFile(file);
      if (p) paths.push(p);
    }
    if (paths.length === 0) {
      showToast('未读取到有效本地文件路径，请尝试点击「选择文件发送」', true);
      return;
    }
    await sendFilePaths(paths);
  });

  $('btnOpenSaveDir').addEventListener('click', () => window.lanDropApi.openSaveDir());

  $('btnChooseSaveDir').addEventListener('click', async () => {
    const res = await window.lanDropApi.chooseSaveDir();
    if (res) {
      state.serverInfo = res.serverInfo;
      renderServerAndQr();
      showToast('文件保存目录已更新');
    }
  });

  $('btnSaveDeviceName').addEventListener('click', async () => {
    const name = $('settingDeviceName').value.trim();
    if (!name) return;
    const res = await window.lanDropApi.updateConfig({ deviceName: name });
    state.serverInfo = res.serverInfo;
    state.qr = res.qr;
    renderServerAndQr();
    showToast('设备名称已保存');
  });

  const sendTextNow = async () => {
    const input = $('clipboardInput');
    const text = input.value;
    if (!text.trim()) return;
    try {
      const res = await window.lanDropApi.sendClipboard(text);
      input.value = '';
      showToast(res.delivered > 0 ? `已发送到 ${res.delivered} 台在线手机` : '已保存，但当前无在线手机');
    } catch (err) {
      showToast(err.message || '发送失败', true);
    }
  };

  $('btnSendText').addEventListener('click', sendTextNow);
  $('clipboardInput').addEventListener('keydown', (e) => {
    if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
      sendTextNow();
    }
  });

  $('btnSendSystemClipboard').addEventListener('click', async () => {
    const text = await window.lanDropApi.readSystemClipboard();
    if (!text || !text.trim()) {
      showToast('系统剪贴板当前为空或非文本内容', true);
      return;
    }
    const res = await window.lanDropApi.sendClipboard(text);
    showToast(res.delivered > 0 ? '已将系统剪贴板发送至手机' : '已记录剪贴板（当前无在线手机）');
  });

  $('btnClearMessages').addEventListener('click', async () => {
    state.messages = await window.lanDropApi.clearMessages();
    renderMessages();
  });

  $('btnClearHistory').addEventListener('click', async () => {
    state.history = await window.lanDropApi.clearHistory();
    renderHistory();
  });
}

function wireServerEvents() {
  window.lanDropApi.onEvent(({ type, data }) => {
    switch (type) {
      case 'device-paired':
        state.devices = data.devices;
        renderDevices();
        showToast(`新设备已配对：${data.device.deviceName}`);
        break;
      case 'device-status':
        state.devices = data.devices;
        renderDevices();
        break;
      case 'incoming-offer':
        state.pendingOffers.set(data.transferId, data);
        renderPendingOffers();
        showToast(`收到来自 ${data.deviceName} 的 ${data.files.length} 个文件，请确认接收`);
        break;
      case 'transfer-accepted':
        for (const f of data.files || []) {
          state.activeTransfers.set(`${data.transferId}:${f.fileId}`, {
            transferId: data.transferId,
            fileId: f.fileId,
            fileName: f.name,
            direction: data.direction || 'phone_to_pc',
            bytesTransferred: 0,
            totalBytes: f.size,
            speedBps: 0,
            percent: 0,
            status: 'transferring',
            verified: false,
          });
        }
        renderActiveTransfers();
        break;
      case 'outgoing-offer-response':
        if (!data.accepted) {
          showToast(`手机拒绝了文件传输：${data.reason || ''}`, true);
        }
        break;
      case 'transfer-progress': {
        const key = `${data.transferId}:${data.fileId}`;
        const prev = state.activeTransfers.get(key) || {};
        state.activeTransfers.set(key, {
          ...prev,
          ...data,
          status: 'transferring',
        });
        renderActiveTransfers();
        break;
      }
      case 'file-complete': {
        const key = `${data.transferId}:${data.fileId}`;
        const prev = state.activeTransfers.get(key) || {};
        state.activeTransfers.set(key, {
          ...prev,
          ...data,
          bytesTransferred: data.size,
          totalBytes: data.size,
          percent: data.status === 'completed' ? 100 : prev.percent || 0,
          status: data.status,
          verified: data.verified,
        });
        renderActiveTransfers();
        if (data.status === 'completed') {
          showToast(`传输完成：${data.fileName}${data.verified ? '（SHA-256 校验通过）' : ''}`);
        } else {
          showToast(`传输失败：${data.fileName} (${data.error || '未知错误'})`, true);
        }
        break;
      }
      case 'history-updated':
        state.history = data.history;
        renderHistory();
        break;
      case 'clipboard-message':
        state.messages = data.messages;
        renderMessages();
        if (data.message && data.message.direction === 'incoming') {
          showToast(`收到来自 ${data.message.senderName} 的文本消息`);
        }
        break;
      default:
        break;
    }
  });
}

async function init() {
  wireNavigation();
  wireControls();
  wireServerEvents();

  const bootstrap = await window.lanDropApi.getBootstrap();
  state.serverInfo = bootstrap.serverInfo;
  state.qr = bootstrap.qr;
  state.devices = bootstrap.devices;
  state.history = bootstrap.history;
  state.messages = bootstrap.messages;

  renderServerAndQr();
  renderDevices();
  renderPendingOffers();
  renderActiveTransfers();
  renderMessages();
  renderHistory();
}

init();
