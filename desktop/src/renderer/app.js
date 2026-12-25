'use strict';

const state = {
  serverInfo: null,
  qr: null,
  devices: [],
  history: [],
  messages: [],
  pendingOffers: new Map(),
  activeTransfers: new Map(),
  filter: 'all', // all | file | text
  forceShowStream: false,
  theme: localStorage.getItem('landrop-theme') || 'light',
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

function formatTimeShort(ts) {
  if (!ts) return '';
  const d = new Date(ts);
  const now = new Date();
  const sameDay =
    d.getFullYear() === now.getFullYear() &&
    d.getMonth() === now.getMonth() &&
    d.getDate() === now.getDate();
  if (sameDay) {
    return d.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false });
  }
  return d.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false });
}

function escapeHtml(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function getFileTypeMeta(fileName) {
  const ext = (String(fileName || '').split('.').pop() || '').toLowerCase();
  if (['jpg', 'jpeg', 'png', 'gif', 'webp', 'heic', 'bmp', 'svg'].includes(ext)) {
    return { label: 'IMG', cls: 'img' };
  }
  if (['mp4', 'mov', 'mkv', 'avi', 'webm'].includes(ext)) {
    return { label: 'VID', cls: 'vid' };
  }
  if (['zip', 'rar', '7z', 'tar', 'gz', 'apk', 'dmg', 'exe'].includes(ext)) {
    return { label: ext.toUpperCase().slice(0, 3), cls: 'zip' };
  }
  if (['pdf', 'doc', 'docx', 'xls', 'xlsx', 'ppt', 'pptx', 'txt', 'md'].includes(ext)) {
    return { label: ext.toUpperCase().slice(0, 3), cls: 'doc' };
  }
  return { label: (ext ? ext.toUpperCase().slice(0, 3) : 'FILE'), cls: '' };
}

function showToast(text, isError = false) {
  const container = $('toastContainer');
  const el = document.createElement('div');
  el.className = `toast${isError ? ' error' : ''}`;
  el.textContent = text;
  container.appendChild(el);
  setTimeout(() => el.remove(), 2600);
}

function applyTheme(theme) {
  state.theme = theme === 'dark' ? 'dark' : 'light';
  document.documentElement.setAttribute('data-theme', state.theme);
  localStorage.setItem('landrop-theme', state.theme);
  $('iconSun').classList.toggle('hidden', state.theme !== 'dark');
  $('iconMoon').classList.toggle('hidden', state.theme === 'dark');
}

function getOnlineDevices() {
  return state.devices.filter((d) => d.online);
}

function updateMainViewMode() {
  const hasOnline = getOnlineDevices().length > 0;
  const hasAnyRecords = state.history.length > 0 || state.messages.length > 0 || state.activeTransfers.size > 0;
  const showStream = hasOnline || state.forceShowStream;

  $('pairStage').classList.toggle('hidden', showStream);
  $('streamStage').classList.toggle('hidden', !showStream);
  $('streamFilter').classList.toggle('hidden', !showStream);
  $('btnViewHistoryOffline').classList.toggle('hidden', hasOnline || !hasAnyRecords);
}

function populateNicSelect(selectEl, interfaces, selectedHost) {
  selectEl.innerHTML = '';
  if (!interfaces || interfaces.length === 0) {
    const opt = document.createElement('option');
    opt.value = selectedHost || '';
    opt.textContent = `默认 (${selectedHost || '127.0.0.1'})`;
    selectEl.appendChild(opt);
    return;
  }
  for (const iface of interfaces) {
    const opt = document.createElement('option');
    opt.value = iface.address;
    opt.textContent = `${iface.name} · ${iface.address}`;
    if (iface.address === selectedHost) opt.selected = true;
    selectEl.appendChild(opt);
  }
}

function renderServerAndQr() {
  if (!state.serverInfo || !state.qr) return;
  const info = state.serverInfo;
  const endpoint = `http://${state.qr.payload.host}:${state.qr.payload.port}`;

  $('heroQrImage').src = state.qr.dataUrl;
  $('modalQrImage').src = state.qr.dataUrl;
  $('heroEndpointCode').textContent = endpoint;
  $('modalEndpointCode').textContent = endpoint;

  populateNicSelect($('heroNicSelect'), info.interfaces, state.qr.payload.host);
  populateNicSelect($('modalNicSelect'), info.interfaces, state.qr.payload.host);

  $('settingDeviceName').value = info.deviceName;
  $('settingSaveDir').value = info.saveDir;
  $('settingAutoAccept').checked = Boolean(info.autoAccept);
}

function renderDevices() {
  const online = getOnlineDevices();
  const dot = $('headerStatusDot');
  dot.classList.toggle('online', online.length > 0);

  const select = $('targetDeviceSelect');
  const prev = select.value;
  select.innerHTML = '';
  if (online.length === 0) {
    const opt = document.createElement('option');
    opt.value = '';
    opt.textContent = '等待手机扫码连接';
    select.appendChild(opt);
  } else {
    for (const dev of online) {
      const opt = document.createElement('option');
      opt.value = dev.deviceId;
      opt.textContent = dev.deviceName;
      select.appendChild(opt);
    }
    if (online.some((d) => d.deviceId === prev)) {
      select.value = prev;
    }
  }

  $('pairedCountText').textContent = `${state.devices.length} 台`;
  const list = $('devicesList');
  if (state.devices.length === 0) {
    list.innerHTML = '<div class="muted-text" style="padding:8px 2px;">尚未配对任何手机，请先扫码连接</div>';
  } else {
    list.innerHTML = state.devices
      .map(
        (d) => `
        <div class="device-row">
          <div>
            <div class="device-row-name">
              <span class="status-dot ${d.online ? 'online' : ''}"></span>
              <span>${escapeHtml(d.deviceName)}</span>
            </div>
            <div class="device-row-sub">${d.online ? '当前在线' : `上次活跃 ${formatTimeShort(d.lastSeenAt)}`}</div>
          </div>
          <button class="btn btn-danger-soft btn-sm" data-revoke="${escapeHtml(d.deviceId)}">移除</button>
        </div>
      `
      )
      .join('');

    list.querySelectorAll('[data-revoke]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const res = await window.lanDropApi.revokeDevice(btn.getAttribute('data-revoke'));
        state.devices = res.devices;
        renderDevices();
        showToast('已移除配对设备');
      });
    });
  }

  // If a phone just connected, auto-close QR modal so user lands right in the stream
  if (online.length > 0) {
    $('qrModal').classList.add('hidden');
  }
  updateMainViewMode();
}

function renderPendingOffers() {
  const container = $('incomingOffersContainer');
  const offers = Array.from(state.pendingOffers.values());
  if (offers.length === 0) {
    container.innerHTML = '';
    return;
  }

  container.innerHTML = offers
    .map((offer) => {
      const names = offer.files.slice(0, 3).map((f) => f.name).join('、');
      const suffix = offer.files.length > 3 ? ` 等 ${offer.files.length} 个文件` : '';
      return `
        <div class="offer-banner">
          <div>
            <div class="offer-title">「${escapeHtml(offer.deviceName)}」请求发送 ${offer.files.length} 个文件（${formatBytes(offer.totalSize)}）</div>
            <div class="offer-sub">${escapeHtml(names)}${suffix}</div>
          </div>
          <div class="offer-actions">
            <button class="btn btn-success btn-sm" data-accept="${escapeHtml(offer.transferId)}">接收</button>
            <button class="btn btn-danger-soft btn-sm" data-decline="${escapeHtml(offer.transferId)}">拒绝</button>
          </div>
        </div>
      `;
    })
    .join('');

  container.querySelectorAll('[data-accept]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const id = btn.getAttribute('data-accept');
      await window.lanDropApi.respondOffer(id, true);
      state.pendingOffers.delete(id);
      renderPendingOffers();
    });
  });

  container.querySelectorAll('[data-decline]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const id = btn.getAttribute('data-decline');
      await window.lanDropApi.respondOffer(id, false, '电脑端已拒绝接收');
      state.pendingOffers.delete(id);
      renderPendingOffers();
      showToast('已拒绝接收');
    });
  });
}

function buildUnifiedTimeline() {
  const entries = [];
  const activeKeySet = new Set();

  // 1. Active in-progress transfers (only those not yet finalized in history)
  for (const t of state.activeTransfers.values()) {
    if (t.status === 'pending' || t.status === 'transferring') {
      const key = `${t.transferId}:${t.fileId}`;
      activeKeySet.add(key);
      entries.push({
        kind: 'file',
        live: true,
        key,
        direction: t.direction === 'pc_to_phone' ? 'out' : 'in',
        fileName: t.fileName,
        size: t.totalBytes || t.size || 0,
        bytesTransferred: t.bytesTransferred || 0,
        percent: t.percent || 0,
        speedBps: t.speedBps || 0,
        status: t.status,
        verified: false,
        sha256: '',
        savedPath: '',
        error: t.error || '',
        peerName: t.peerDeviceName || '',
        timestamp: t.timestamp || Date.now(),
      });
    }
  }

  // 2. Historical file transfers
  for (const h of state.history) {
    const key = `${h.transferId}:${h.fileId}`;
    if (activeKeySet.has(key)) continue;
    entries.push({
      kind: 'file',
      live: false,
      key: h.id || key,
      direction: h.direction === 'pc_to_phone' ? 'out' : 'in',
      fileName: h.fileName,
      size: h.size || 0,
      bytesTransferred: h.size || 0,
      percent: h.status === 'completed' ? 100 : 0,
      speedBps: 0,
      status: h.status,
      verified: Boolean(h.verified),
      sha256: h.sha256 || '',
      savedPath: h.savedPath || '',
      error: h.error || '',
      peerName: h.peerDeviceName || '',
      timestamp: h.timestamp || 0,
    });
  }

  // 3. Text & Clipboard messages
  for (const m of state.messages) {
    entries.push({
      kind: 'text',
      key: m.id || `msg-${m.timestamp}`,
      direction: m.direction === 'outgoing' ? 'out' : 'in',
      text: m.text,
      senderName: m.senderName || '',
      timestamp: m.timestamp || 0,
    });
  }

  // Filter & sort chronologically (oldest at top, newest at bottom like chat)
  return entries
    .filter((item) => state.filter === 'all' || item.kind === state.filter)
    .sort((a, b) => a.timestamp - b.timestamp);
}

function renderStream(scrollToBottom = false) {
  const inner = $('streamInner');
  const scroll = $('streamScroll');
  const nearBottom = scroll.scrollHeight - scroll.scrollTop - scroll.clientHeight < 110;
  const items = buildUnifiedTimeline();

  if (items.length === 0) {
    const online = getOnlineDevices();
    const targetName = online.length > 0 ? online[0].deviceName : '手机';
    inner.innerHTML = `
      <div class="stream-empty">
        <div class="stream-empty-icon">
          <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/>
            <polyline points="17 8 12 3 7 8"/>
            <line x1="12" y1="3" x2="12" y2="15"/>
          </svg>
        </div>
        <h2>拖拽文件到窗口任意位置，立即发送给 ${escapeHtml(targetName)}</h2>
        <p>也可以点击下方「发文件」「发剪贴板」，或者直接按 <strong>Ctrl+V / Cmd+V</strong> 粘贴截图和文本发送。</p>
      </div>
    `;
    return;
  }

  inner.innerHTML = items
    .map((item) => {
      if (item.kind === 'text') {
        const who = item.direction === 'out' ? '本机' : (item.senderName || '手机');
        return `
          <div class="entry-row ${item.direction}">
            <div class="entry-meta">
              <span>${escapeHtml(who)}</span>
              <span>·</span>
              <span>${formatTimeShort(item.timestamp)}</span>
            </div>
            <div class="text-bubble">
              <div class="text-bubble-content">${escapeHtml(item.text)}</div>
              <div class="bubble-footer">
                <button class="mini-action" data-copy-text="${escapeHtml(item.text)}">复制</button>
              </div>
            </div>
          </div>
        `;
      }

      const meta = getFileTypeMeta(item.fileName);
      const who = item.direction === 'out' ? `发送到 ${item.peerName || '手机'}` : `来自 ${item.peerName || '手机'}`;
      const isDone = item.status === 'completed';
      const isFail = item.status === 'failed' || item.status === 'declined';
      const fillClass = isDone ? 'done' : isFail ? 'failed' : '';

      let statusHtml = '';
      if (isDone) {
        statusHtml = item.verified
          ? `<span class="status-tag ok" title="点击复制 SHA-256 校验值" data-copy-hash="${escapeHtml(item.sha256)}">✓ SHA-256 已校验</span>`
          : `<span class="status-tag ok">已完成</span>`;
      } else if (isFail) {
        statusHtml = `<span class="status-tag fail">${escapeHtml(item.error || '传输失败')}</span>`;
      } else if (item.status === 'pending') {
        statusHtml = `<span class="status-tag busy">等待手机确认...</span>`;
      } else {
        statusHtml = `<span class="status-tag busy">${item.percent}% · ${formatBytes(item.speedBps)}/s</span>`;
      }

      const actionButtons =
        isDone && item.savedPath
          ? `
            <div class="file-card-actions">
              <button class="mini-action" data-open-file="${escapeHtml(item.savedPath)}">打开</button>
              <button class="mini-action" data-show-file="${escapeHtml(item.savedPath)}">定位</button>
            </div>
          `
          : '';

      return `
        <div class="entry-row ${item.direction}" data-transfer-key="${escapeHtml(item.key)}">
          <div class="entry-meta">
            <span>${escapeHtml(who)}</span>
            <span>·</span>
            <span>${formatTimeShort(item.timestamp)}</span>
          </div>
          <div class="file-card">
            <div class="file-card-head">
              <div class="file-type-badge ${meta.cls}">${escapeHtml(meta.label)}</div>
              <div class="file-card-info">
                <div class="file-card-name" title="${escapeHtml(item.fileName)}">${escapeHtml(item.fileName)}</div>
                <div class="file-card-sub">
                  <span data-prog-bytes>${item.live ? `${formatBytes(item.bytesTransferred)} / ${formatBytes(item.size)}` : formatBytes(item.size)}</span>
                </div>
              </div>
            </div>
            ${!isDone ? `<div class="progress-bar"><div class="progress-bar-fill ${fillClass}" data-prog-bar style="width:${item.percent}%"></div></div>` : ''}
            <div class="file-card-footer">
              <span data-prog-status>${statusHtml}</span>
              ${actionButtons}
            </div>
          </div>
        </div>
      `;
    })
    .join('');

  // Bind inline actions
  inner.querySelectorAll('[data-copy-text]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      await window.lanDropApi.writeSystemClipboard(btn.getAttribute('data-copy-text'));
      showToast('已复制到剪贴板');
    });
  });

  inner.querySelectorAll('[data-copy-hash]').forEach((el) => {
    el.addEventListener('click', async () => {
      const h = el.getAttribute('data-copy-hash');
      if (!h) return;
      await window.lanDropApi.writeSystemClipboard(h);
      showToast('已复制完整 SHA-256 校验值');
    });
  });

  inner.querySelectorAll('[data-open-file]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const ok = await window.lanDropApi.openFile(btn.getAttribute('data-open-file'));
      if (!ok) showToast('文件不存在或无法打开', true);
    });
  });

  inner.querySelectorAll('[data-show-file]').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const ok = await window.lanDropApi.openFileLocation(btn.getAttribute('data-show-file'));
      if (!ok) showToast('文件不存在或已被移动', true);
    });
  });

  if (scrollToBottom || nearBottom) {
    requestAnimationFrame(() => {
      scroll.scrollTop = scroll.scrollHeight;
    });
  }
}

async function sendFilePaths(filePaths) {
  if (!filePaths || filePaths.length === 0) return;
  const deviceId = $('targetDeviceSelect').value;
  if (!deviceId) {
    showToast('请先用手机扫描二维码连接', true);
    $('qrModal').classList.remove('hidden');
    return;
  }
  try {
    const res = await window.lanDropApi.sendFiles(deviceId, filePaths);
    const dev = state.devices.find((d) => d.deviceId === deviceId);
    const now = Date.now();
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
        peerDeviceName: dev ? dev.deviceName : '手机',
        timestamp: now,
      });
    }
    renderStream(true);
    showToast(`已向手机发起 ${res.files.length} 个文件传输`);
  } catch (err) {
    showToast(err.message || '发送文件失败', true);
  }
}

async function sendComposerText() {
  const input = $('composerInput');
  const text = input.value;
  if (!text.trim()) return;
  const deviceId = $('targetDeviceSelect').value || null;
  try {
    const res = await window.lanDropApi.sendClipboard(text, deviceId);
    input.value = '';
    autoResizeTextarea(input);
    showToast(res.delivered > 0 ? '已发送到手机' : '已保存（当前无在线手机）');
  } catch (err) {
    showToast(err.message || '发送失败', true);
  }
}

async function smartPasteFromClipboard() {
  const deviceId = $('targetDeviceSelect').value;
  // Prefer pasted screenshot image if present in clipboard
  const imgPath = await window.lanDropApi.readSystemClipboardImage();
  if (imgPath) {
    if (!deviceId) {
      showToast('检测到剪贴板截图，请先扫码连接手机', true);
      return;
    }
    await sendFilePaths([imgPath]);
    showToast('已发送剪贴板截图到手机');
    return;
  }
  const text = await window.lanDropApi.readSystemClipboard();
  if (!text || !text.trim()) {
    showToast('系统剪贴板当前为空', true);
    return;
  }
  const res = await window.lanDropApi.sendClipboard(text, deviceId || null);
  showToast(res.delivered > 0 ? '已发送剪贴板文本到手机' : '已记录剪贴板文本（当前无在线手机）');
}

function autoResizeTextarea(el) {
  el.style.height = 'auto';
  el.style.height = `${Math.min(120, Math.max(32, el.scrollHeight))}px`;
}

function wireFullWindowDragDrop() {
  let dragDepth = 0;
  const overlay = $('dropOverlay');

  const hasFiles = (e) => e.dataTransfer && Array.from(e.dataTransfer.types || []).includes('Files');

  window.addEventListener('dragenter', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    dragDepth += 1;
    const online = getOnlineDevices();
    $('dropOverlayTitle').textContent =
      online.length > 0 ? `松开即可发送文件到「${online[0].deviceName}」` : '请先扫码连接手机后再拖放发送';
    overlay.classList.remove('hidden');
  });

  window.addEventListener('dragover', (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
  });

  window.addEventListener('dragleave', (e) => {
    if (!hasFiles(e)) return;
    dragDepth = Math.max(0, dragDepth - 1);
    if (dragDepth === 0) {
      overlay.classList.add('hidden');
    }
  });

  window.addEventListener('drop', async (e) => {
    if (!hasFiles(e)) return;
    e.preventDefault();
    dragDepth = 0;
    overlay.classList.add('hidden');

    const paths = [];
    for (const file of Array.from(e.dataTransfer.files || [])) {
      const p = window.lanDropApi.getPathForFile(file);
      if (p) paths.push(p);
    }
    if (paths.length === 0) {
      showToast('未读取到有效文件路径，请点击「发文件」选择', true);
      return;
    }
    await sendFilePaths(paths);
  });
}

function wireControls() {
  // Theme toggle
  $('btnThemeToggle').addEventListener('click', () => {
    applyTheme(state.theme === 'dark' ? 'light' : 'dark');
  });

  // Stream filter tabs
  $('streamFilter').querySelectorAll('.seg-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      state.filter = btn.getAttribute('data-filter');
      $('streamFilter').querySelectorAll('.seg-btn').forEach((b) => b.classList.remove('active'));
      btn.classList.add('active');
      renderStream(false);
    });
  });

  // Modals & Drawer
  $('btnToggleQrModal').addEventListener('click', () => $('qrModal').classList.remove('hidden'));
  $('btnCloseQrModal').addEventListener('click', () => $('qrModal').classList.add('hidden'));
  $('qrModal').addEventListener('click', (e) => {
    if (e.target === $('qrModal')) $('qrModal').classList.add('hidden');
  });

  $('btnOpenSettings').addEventListener('click', () => $('settingsDrawer').classList.remove('hidden'));
  $('btnCloseSettings').addEventListener('click', () => $('settingsDrawer').classList.add('hidden'));
  $('settingsDrawer').addEventListener('click', (e) => {
    if (e.target === $('settingsDrawer')) $('settingsDrawer').classList.add('hidden');
  });

  window.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') {
      $('qrModal').classList.add('hidden');
      $('settingsDrawer').classList.add('hidden');
    }
  });

  // Global Ctrl+V / Cmd+V screenshot paste support
  window.addEventListener('paste', async (e) => {
    const items = Array.from(e.clipboardData?.items || []);
    const hasImage = items.some((it) => it.type && it.type.startsWith('image/'));
    if (hasImage) {
      e.preventDefault();
      await smartPasteFromClipboard();
    }
  });

  // QR controls (both Hero and Modal)
  const refreshQr = async () => {
    const res = await window.lanDropApi.refreshQr();
    state.serverInfo = res.serverInfo;
    state.qr = res.qr;
    renderServerAndQr();
    showToast('二维码与配对令牌已刷新');
  };
  const copyQrCode = async () => {
    if (!state.qr) return;
    await window.lanDropApi.writeSystemClipboard(state.qr.raw);
    showToast('已复制文本配对码');
  };
  const changeNic = async (host) => {
    const res = await window.lanDropApi.updateConfig({ preferredHost: host });
    state.serverInfo = res.serverInfo;
    state.qr = res.qr;
    renderServerAndQr();
    showToast('已切换局域网网卡');
  };

  $('btnHeroRefreshQr').addEventListener('click', refreshQr);
  $('btnModalRefreshQr').addEventListener('click', refreshQr);
  $('btnHeroCopyCode').addEventListener('click', copyQrCode);
  $('btnModalCopyCode').addEventListener('click', copyQrCode);
  $('heroNicSelect').addEventListener('change', (e) => changeNic(e.target.value));
  $('modalNicSelect').addEventListener('change', (e) => changeNic(e.target.value));

  $('btnViewHistoryOffline').addEventListener('click', () => {
    state.forceShowStream = true;
    updateMainViewMode();
    renderStream(true);
  });

  // Composer controls
  $('btnPickFiles').addEventListener('click', async () => {
    const paths = await window.lanDropApi.pickFiles();
    await sendFilePaths(paths);
  });
  $('btnPasteSmart').addEventListener('click', smartPasteFromClipboard);
  $('btnSendText').addEventListener('click', sendComposerText);

  const input = $('composerInput');
  input.addEventListener('input', () => autoResizeTextarea(input));
  input.addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      sendComposerText();
    }
  });

  // Settings controls
  $('btnOpenSaveDir').addEventListener('click', () => window.lanDropApi.openSaveDir());
  $('btnChooseSaveDir').addEventListener('click', async () => {
    const res = await window.lanDropApi.chooseSaveDir();
    if (res) {
      state.serverInfo = res.serverInfo;
      renderServerAndQr();
      showToast('接收目录已更新');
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
  $('settingAutoAccept').addEventListener('change', async (e) => {
    const res = await window.lanDropApi.updateConfig({ autoAccept: e.target.checked });
    state.serverInfo = res.serverInfo;
    state.qr = res.qr;
    renderServerAndQr();
    showToast(e.target.checked ? '已开启自动接收' : '已开启接收前确认');
  });
  $('btnClearHistory').addEventListener('click', async () => {
    state.history = await window.lanDropApi.clearHistory();
    renderStream(false);
    showToast('已清空文件传输记录');
  });
  $('btnClearMessages').addEventListener('click', async () => {
    state.messages = await window.lanDropApi.clearMessages();
    renderStream(false);
    showToast('已清空文本消息记录');
  });
}

function wireServerEvents() {
  window.lanDropApi.onEvent(({ type, data }) => {
    switch (type) {
      case 'device-paired':
        state.devices = data.devices;
        renderDevices();
        showToast(`已配对新手机：${data.device.deviceName}`);
        break;
      case 'device-status':
        state.devices = data.devices;
        renderDevices();
        if (data.online) {
          showToast(`${data.deviceName} 已上线`);
          renderStream(true);
        }
        break;
      case 'incoming-offer':
        state.pendingOffers.set(data.transferId, data);
        renderPendingOffers();
        showToast(`收到来自 ${data.deviceName} 的 ${data.files.length} 个文件`);
        break;
      case 'transfer-accepted': {
        const now = Date.now();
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
            peerDeviceName: data.deviceName || '手机',
            timestamp: now,
          });
        }
        renderStream(true);
        break;
      }
      case 'outgoing-offer-response':
        if (!data.accepted) {
          showToast(`手机拒绝接收：${data.reason || ''}`, true);
        }
        break;
      case 'transfer-progress': {
        const key = `${data.transferId}:${data.fileId}`;
        const prev = state.activeTransfers.get(key) || { timestamp: Date.now() };
        const updated = {
          ...prev,
          ...data,
          status: 'transferring',
        };
        state.activeTransfers.set(key, updated);

        const card = $('streamInner').querySelector(`[data-transfer-key="${CSS.escape(key)}"]`);
        if (card) {
          const bar = card.querySelector('[data-prog-bar]');
          const bytesEl = card.querySelector('[data-prog-bytes]');
          const statusEl = card.querySelector('[data-prog-status]');
          if (bar) bar.style.width = `${updated.percent || 0}%`;
          if (bytesEl) {
            bytesEl.textContent = `${formatBytes(updated.bytesTransferred)} / ${formatBytes(updated.totalBytes || updated.size || 0)}`;
          }
          if (statusEl) {
            statusEl.innerHTML = `<span class="status-tag busy">${updated.percent || 0}% · ${formatBytes(updated.speedBps || 0)}/s</span>`;
          }
        } else {
          renderStream(false);
        }
        break;
      }
      case 'file-complete': {
        const key = `${data.transferId}:${data.fileId}`;
        state.activeTransfers.delete(key);
        renderStream(true);
        if (data.status === 'completed') {
          showToast(`传输完成：${data.fileName}`);
        } else {
          showToast(`传输失败：${data.fileName}`, true);
        }
        break;
      }
      case 'history-updated':
        state.history = data.history;
        renderStream(true);
        break;
      case 'clipboard-message':
        state.messages = data.messages;
        renderStream(true);
        if (data.message && data.message.direction === 'incoming') {
          showToast(`收到来自 ${data.message.senderName} 的文本`);
        }
        break;
      default:
        break;
    }
  });
}

async function init() {
  applyTheme(state.theme);
  wireFullWindowDragDrop();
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
  renderStream(true);
}

init();
