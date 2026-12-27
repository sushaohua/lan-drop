'use strict';

// Pure-JS incremental SHA-256 (works over plain HTTP in iOS Safari where crypto.subtle is unavailable)
class Sha256 {
  constructor() {
    this.h = new Uint32Array([
      0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
      0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19,
    ]);
    this.buf = new Uint8Array(64);
    this.bufLen = 0;
    this.totalBytes = 0;
  }

  _compress(block, offset) {
    const K = Sha256.K;
    const W = Sha256.W;
    for (let i = 0; i < 16; i++) {
      const j = offset + i * 4;
      W[i] = ((block[j] << 24) | (block[j + 1] << 16) | (block[j + 2] << 8) | block[j + 3]) >>> 0;
    }
    for (let i = 16; i < 64; i++) {
      const w15 = W[i - 15];
      const w2 = W[i - 2];
      const s0 = (((w15 >>> 7) | (w15 << 25)) ^ ((w15 >>> 18) | (w15 << 14)) ^ (w15 >>> 3)) >>> 0;
      const s1 = (((w2 >>> 17) | (w2 << 15)) ^ ((w2 >>> 19) | (w2 << 13)) ^ (w2 >>> 10)) >>> 0;
      W[i] = (W[i - 16] + s0 + W[i - 7] + s1) >>> 0;
    }
    let a = this.h[0], b = this.h[1], c = this.h[2], d = this.h[3];
    let e = this.h[4], f = this.h[5], g = this.h[6], h = this.h[7];
    for (let i = 0; i < 64; i++) {
      const S1 = (((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7))) >>> 0;
      const ch = ((e & f) ^ (~e & g)) >>> 0;
      const t1 = (h + S1 + ch + K[i] + W[i]) >>> 0;
      const S0 = (((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10))) >>> 0;
      const maj = ((a & b) ^ (a & c) ^ (b & c)) >>> 0;
      const t2 = (S0 + maj) >>> 0;
      h = g; g = f; f = e; e = (d + t1) >>> 0;
      d = c; c = b; b = a; a = (t1 + t2) >>> 0;
    }
    this.h[0] = (this.h[0] + a) >>> 0;
    this.h[1] = (this.h[1] + b) >>> 0;
    this.h[2] = (this.h[2] + c) >>> 0;
    this.h[3] = (this.h[3] + d) >>> 0;
    this.h[4] = (this.h[4] + e) >>> 0;
    this.h[5] = (this.h[5] + f) >>> 0;
    this.h[6] = (this.h[6] + g) >>> 0;
    this.h[7] = (this.h[7] + h) >>> 0;
  }

  update(bytes) {
    const data = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
    let offset = 0;
    this.totalBytes += data.length;
    if (this.bufLen > 0) {
      const need = 64 - this.bufLen;
      const take = Math.min(need, data.length);
      this.buf.set(data.subarray(0, take), this.bufLen);
      this.bufLen += take;
      offset += take;
      if (this.bufLen === 64) {
        this._compress(this.buf, 0);
        this.bufLen = 0;
      }
    }
    while (offset + 64 <= data.length) {
      this._compress(data, offset);
      offset += 64;
    }
    if (offset < data.length) {
      const rem = data.subarray(offset);
      this.buf.set(rem, 0);
      this.bufLen = rem.length;
    }
  }

  hex() {
    const bitLenHi = Math.floor((this.totalBytes * 8) / 0x100000000) >>> 0;
    const bitLenLo = ((this.totalBytes * 8) >>> 0);
    const pad = new Uint8Array(this.bufLen < 56 ? 56 - this.bufLen : 120 - this.bufLen);
    pad[0] = 0x80;
    this.update(pad);
    const lenBuf = new Uint8Array(8);
    const dv = new DataView(lenBuf.buffer);
    dv.setUint32(0, bitLenHi, false);
    dv.setUint32(4, bitLenLo, false);
    this.update(lenBuf);
    let out = '';
    for (let i = 0; i < 8; i++) {
      out += this.h[i].toString(16).padStart(8, '0');
    }
    return out;
  }
}

Sha256.W = new Uint32Array(64);
Sha256.K = new Uint32Array([
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
]);

async function hashFileIncremental(file) {
  const hasher = new Sha256();
  const chunkSize = 2 * 1024 * 1024;
  let offset = 0;
  while (offset < file.size) {
    const slice = file.slice(offset, Math.min(offset + chunkSize, file.size));
    const buf = await slice.arrayBuffer();
    hasher.update(new Uint8Array(buf));
    offset += chunkSize;
  }
  return hasher.hex();
}

const $ = (id) => document.getElementById(id);

function uid() {
  if (window.crypto && typeof window.crypto.randomUUID === 'function') {
    return window.crypto.randomUUID();
  }
  return 'id-' + Math.random().toString(16).slice(2) + '-' + Date.now().toString(16);
}

function detectDeviceName() {
  const ua = navigator.userAgent || '';
  if (/iPhone/i.test(ua)) return 'iPhone (Safari)';
  if (/iPad/i.test(ua)) return 'iPad (Safari)';
  if (/Android/i.test(ua)) return 'Android (浏览器)';
  return '移动浏览器';
}

function detectPlatform() {
  const ua = navigator.userAgent || '';
  if (/iPhone|iPad|iPod/i.test(ua)) return 'ios-web';
  return 'mobile-web';
}

const state = {
  deviceId: localStorage.getItem('ld_device_id') || uid(),
  deviceName: localStorage.getItem('ld_device_name') || detectDeviceName(),
  authToken: localStorage.getItem('ld_auth_token') || '',
  serverName: localStorage.getItem('ld_server_name') || '电脑端',
  autoAccept: localStorage.getItem('ld_auto_accept') === '1',
  theme: localStorage.getItem('ld_theme') || 'light',
  connected: false,
  filter: 'all',
  ws: null,
  offers: new Map(),
  pendingOutgoing: new Map(),
  entries: [], // { kind:'file'|'text', key, dir:'in'|'out', ... }
};
localStorage.setItem('ld_device_id', state.deviceId);

try {
  const saved = JSON.parse(localStorage.getItem('ld_entries') || '[]');
  if (Array.isArray(saved)) state.entries = saved.slice(-120);
} catch (_) {
  state.entries = [];
}

function saveEntries() {
  try {
    const persistable = state.entries
      .filter((e) => e.kind === 'text' || e.status === 'completed' || e.status === 'failed' || e.status === 'declined')
      .slice(-120);
    localStorage.setItem('ld_entries', JSON.stringify(persistable));
  } catch (_) {
    // ignore quota errors
  }
}

function formatBytes(n) {
  const v = Number(n) || 0;
  if (v < 1024) return `${v} B`;
  const units = ['KB', 'MB', 'GB'];
  let val = v / 1024;
  let i = 0;
  while (val >= 1024 && i < units.length - 1) { val /= 1024; i += 1; }
  return `${val.toFixed(val >= 100 ? 0 : 1)} ${units[i]}`;
}

function formatTime(ts) {
  const d = new Date(ts || Date.now());
  return d.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit', hour12: false });
}

function esc(s) {
  return String(s ?? '')
    .replace(/&/g, '&amp;').replace(/</g, '&lt;')
    .replace(/>/g, '&gt;').replace(/"/g, '&quot;');
}

function fileBadge(name) {
  const ext = (String(name || '').split('.').pop() || '').toLowerCase();
  if (['jpg', 'jpeg', 'png', 'gif', 'webp', 'heic'].includes(ext)) return { label: 'IMG', cls: 'img' };
  if (['mp4', 'mov', 'mkv', 'avi'].includes(ext)) return { label: 'VID', cls: 'vid' };
  return { label: (ext ? ext.toUpperCase().slice(0, 3) : 'FILE'), cls: '' };
}

let toastTimer = null;
function showToast(msg) {
  const el = $('toast');
  el.textContent = msg;
  el.classList.remove('hidden');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.add('hidden'), 2400);
}

async function copyText(text) {
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(text);
      showToast('已复制到剪贴板');
      return;
    }
  } catch (_) {
    // fallback below for iOS Safari over plain HTTP
  }
  const ta = document.createElement('textarea');
  ta.value = text;
  ta.style.position = 'fixed';
  ta.style.opacity = '0';
  document.body.appendChild(ta);
  ta.focus();
  ta.select();
  try {
    document.execCommand('copy');
    showToast('已复制到剪贴板');
  } catch (_) {
    showToast('请长按文本手动复制');
  }
  ta.remove();
}

function applyTheme(t) {
  state.theme = t === 'dark' ? 'dark' : 'light';
  document.documentElement.setAttribute('data-theme', state.theme);
  localStorage.setItem('ld_theme', state.theme);
  $('iconSun').classList.toggle('hidden', state.theme !== 'dark');
  $('iconMoon').classList.toggle('hidden', state.theme === 'dark');
}

function setStatus(mode, text) {
  const dot = $('statusDot');
  dot.className = `dot ${mode}`;
  $('statusText').textContent = text;
  $('peerName').textContent = state.serverName || 'LanDrop 快传';
  $('btnReconnect').classList.toggle('hidden', mode === 'online');
}

function upsertEntry(entry) {
  const idx = state.entries.findIndex((e) => e.key === entry.key);
  if (idx >= 0) {
    state.entries[idx] = { ...state.entries[idx], ...entry };
  } else {
    state.entries.push(entry);
  }
  saveEntries();
}

function patchProgress(key, bytes, total, speedBps, statusLabel) {
  const el = $('streamInner').querySelector(`[data-key="${CSS.escape(key)}"]`);
  if (!el) return false;
  const pct = total > 0 ? Math.min(100, Math.round((bytes / total) * 100)) : 0;
  const bar = el.querySelector('[data-bar]');
  const sub = el.querySelector('[data-sub]');
  const pill = el.querySelector('[data-pill]');
  if (bar) bar.style.width = `${pct}%`;
  if (sub) sub.textContent = `${formatBytes(bytes)} / ${formatBytes(total)}`;
  if (pill) pill.textContent = statusLabel || `${pct}% · ${formatBytes(speedBps)}/s`;
  return true;
}

function renderStream(scrollBottom = false) {
  const inner = $('streamInner');
  const scroll = $('streamScroll');
  const items = state.entries
    .filter((e) => state.filter === 'all' || e.kind === state.filter)
    .sort((a, b) => (a.timestamp || 0) - (b.timestamp || 0));

  if (items.length === 0) {
    inner.innerHTML = `
      <div class="empty-view">
        <div class="empty-icon">
          <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M7 16V4m0 0L3 8m4-4l4 4"/><path d="M17 8v12m0 0l4-4m-4 4l-4-4"/>
          </svg>
        </div>
        <h3>已连接 ${esc(state.serverName)}</h3>
        <p>点击下方「照片/视频」「文件」或直接输入文本，局域网极速互传。</p>
      </div>
    `;
    return;
  }

  inner.innerHTML = items.map((item) => {
    if (item.kind === 'text') {
      const who = item.dir === 'out' ? '本机' : (item.senderName || state.serverName);
      return `
        <div class="entry ${item.dir}" data-key="${esc(item.key)}">
          <div class="meta">${esc(who)} · ${formatTime(item.timestamp)}</div>
          <div class="bubble">
            <div class="bubble-text">${esc(item.text)}</div>
            <div class="bubble-actions">
              <button class="mini-btn" data-copy="${esc(item.text)}">复制</button>
            </div>
          </div>
        </div>
      `;
    }

    const b = fileBadge(item.fileName);
    const who = item.dir === 'out' ? `发送到 ${state.serverName}` : `来自 ${state.serverName}`;
    const done = item.status === 'completed';
    const fail = item.status === 'failed' || item.status === 'declined';
    const pct = done ? 100 : (item.totalBytes > 0 ? Math.min(100, Math.round(((item.bytes || 0) / item.totalBytes) * 100)) : 0);

    let pillCls = 'busy';
    let pillText = item.statusText || `${pct}%`;
    if (done) {
      pillCls = 'ok';
      pillText = item.verified ? '✓ SHA-256 已校验' : '已完成';
    } else if (fail) {
      pillCls = 'fail';
      pillText = item.error || '失败';
    }

    const dlBtn = item.downloadUrl
      ? `<a class="mini-btn" href="${esc(item.downloadUrl)}" download="${esc(item.fileName)}">保存</a>`
      : '';

    return `
      <div class="entry ${item.dir}" data-key="${esc(item.key)}">
        <div class="meta">${esc(who)} · ${formatTime(item.timestamp)}</div>
        <div class="file-card">
          <div class="file-head">
            <div class="file-badge ${b.cls}">${esc(b.label)}</div>
            <div class="file-info">
              <div class="file-name">${esc(item.fileName)}</div>
              <div class="file-sub" data-sub>${done ? formatBytes(item.totalBytes) : `${formatBytes(item.bytes || 0)} / ${formatBytes(item.totalBytes)}`}</div>
            </div>
          </div>
          ${!done ? `<div class="prog-track"><div class="prog-fill ${fail ? 'fail' : ''}" data-bar style="width:${pct}%"></div></div>` : ''}
          <div class="file-foot">
            <span class="pill ${pillCls}" data-pill>${esc(pillText)}</span>
            ${dlBtn}
          </div>
        </div>
      </div>
    `;
  }).join('');

  inner.querySelectorAll('[data-copy]').forEach((btn) => {
    btn.addEventListener('click', () => copyText(btn.getAttribute('data-copy')));
  });

  if (scrollBottom) {
    requestAnimationFrame(() => { scroll.scrollTop = scroll.scrollHeight; });
  }
}

function renderOffers() {
  const bar = $('offersBar');
  const list = Array.from(state.offers.values());
  if (list.length === 0) {
    bar.innerHTML = '';
    return;
  }
  bar.innerHTML = list.map((o) => {
    const names = o.files.slice(0, 3).map((f) => f.name).join('、');
    const total = o.files.reduce((a, f) => a + (f.size || 0), 0);
    return `
      <div class="offer-card">
        <div class="offer-title">「${esc(o.senderName || state.serverName)}」发来 ${o.files.length} 个文件（${formatBytes(total)}）</div>
        <div class="offer-sub">${esc(names)}${o.files.length > 3 ? ' 等' : ''}</div>
        <div class="offer-btns">
          <button class="btn-success" data-acc="${esc(o.transferId)}">接收</button>
          <button class="btn-danger-soft" data-dec="${esc(o.transferId)}">拒绝</button>
        </div>
      </div>
    `;
  }).join('');

  bar.querySelectorAll('[data-acc]').forEach((b) => {
    b.addEventListener('click', () => respondOffer(b.getAttribute('data-acc'), true));
  });
  bar.querySelectorAll('[data-dec]').forEach((b) => {
    b.addEventListener('click', () => respondOffer(b.getAttribute('data-dec'), false));
  });
}

function extractPairToken(raw) {
  const s = String(raw || '').trim();
  if (!s) return '';
  try {
    const obj = JSON.parse(s);
    if (obj && obj.pairToken) return obj.pairToken;
  } catch (_) {}
  try {
    const u = new URL(s);
    const t = u.searchParams.get('pairToken');
    if (t) return t;
  } catch (_) {}
  return s;
}

async function pairWithToken(pairToken) {
  setStatus('connecting', '正在配对...');
  const res = await fetch('/api/pair', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      pairToken,
      deviceId: state.deviceId,
      deviceName: state.deviceName,
      platform: detectPlatform(),
    }),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || !data.authToken) {
    throw new Error(data.error || `配对失败 (${res.status})`);
  }
  state.authToken = data.authToken;
  state.serverName = data.serverDeviceName || '电脑端';
  localStorage.setItem('ld_auth_token', state.authToken);
  localStorage.setItem('ld_server_name', state.serverName);
  $('pairPrompt').classList.add('hidden');
  showToast(`已配对 ${state.serverName}`);
  connectWs();
}

function connectWs() {
  if (!state.authToken) {
    setStatus('', '未配对');
    $('pairPrompt').classList.remove('hidden');
    return;
  }
  if (state.ws) {
    try { state.ws.close(); } catch (_) {}
    state.ws = null;
  }
  setStatus('connecting', '正在连接...');
  const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
  const ws = new WebSocket(`${proto}//${location.host}/ws?token=${encodeURIComponent(state.authToken)}`);
  state.ws = ws;

  ws.onopen = () => {
    state.connected = true;
    $('pairPrompt').classList.add('hidden');
    setStatus('online', `${location.hostname} · 已连接`);
  };

  ws.onmessage = (ev) => {
    let msg;
    try { msg = JSON.parse(ev.data); } catch (_) { return; }
    handleWsMessage(msg);
  };

  ws.onclose = async (ev) => {
    state.connected = false;
    for (const resolver of state.pendingOutgoing.values()) {
      resolver({ accepted: false, reason: '连接已断开' });
    }
    state.pendingOutgoing.clear();
    if (ev.code === 4001) {
      localStorage.removeItem('ld_auth_token');
      state.authToken = '';
      setStatus('', '配对已被电脑端移除');
      $('pairPrompt').classList.remove('hidden');
      return;
    }
    // Verify whether authToken is still valid
    try {
      const ping = await fetch('/api/ping', { headers: { Authorization: `Bearer ${state.authToken}` } });
      if (ping.status === 401) {
        localStorage.removeItem('ld_auth_token');
        state.authToken = '';
        setStatus('', '配对已失效，请重新扫码');
        $('pairPrompt').classList.remove('hidden');
        return;
      }
    } catch (_) {}
    setStatus('', '连接已断开');
  };

  ws.onerror = () => {
    // handled by onclose
  };
}

function handleWsMessage(msg) {
  switch (msg.type) {
    case 'connected':
      state.serverName = msg.serverDeviceName || state.serverName;
      localStorage.setItem('ld_server_name', state.serverName);
      setStatus('online', `${location.hostname} · 已连接`);
      if (Array.isArray(msg.messages)) {
        for (let i = msg.messages.length - 1; i >= 0; i--) {
          const m = msg.messages[i];
          upsertEntry({
            kind: 'text',
            key: `msg:${m.id}`,
            dir: m.senderPlatform === 'desktop' ? 'in' : 'out',
            text: m.text,
            senderName: m.senderName,
            timestamp: m.timestamp,
          });
        }
        renderStream(true);
      }
      break;

    case 'offer_response': {
      const resolve = state.pendingOutgoing.get(msg.transferId);
      if (resolve) {
        state.pendingOutgoing.delete(msg.transferId);
        resolve({ accepted: Boolean(msg.accepted), reason: msg.reason || '' });
      }
      break;
    }

    case 'offer_request': {
      if (msg.direction !== 'pc_to_phone') return;
      const offer = {
        transferId: msg.transferId,
        senderName: msg.senderName || state.serverName,
        files: Array.isArray(msg.files) ? msg.files : [],
      };
      if (state.autoAccept) {
        respondOfferDirect(offer, true);
      } else {
        state.offers.set(offer.transferId, offer);
        renderOffers();
        showToast(`收到 ${offer.files.length} 个文件，请确认接收`);
      }
      break;
    }

    case 'clipboard_message':
      upsertEntry({
        kind: 'text',
        key: `msg:${msg.id || uid()}`,
        dir: 'in',
        text: msg.text,
        senderName: msg.senderName || state.serverName,
        timestamp: msg.timestamp || Date.now(),
      });
      renderStream(true);
      showToast('收到来自电脑的文本');
      break;

    case 'device_revoked':
      localStorage.removeItem('ld_auth_token');
      state.authToken = '';
      setStatus('', '配对已被移除');
      $('pairPrompt').classList.remove('hidden');
      break;

    default:
      break;
  }
}

function sendWs(obj) {
  if (state.ws && state.ws.readyState === 1) {
    state.ws.send(JSON.stringify(obj));
    return true;
  }
  return false;
}

function respondOffer(transferId, accepted) {
  const offer = state.offers.get(transferId);
  if (!offer) return;
  state.offers.delete(transferId);
  renderOffers();
  respondOfferDirect(offer, accepted);
}

function respondOfferDirect(offer, accepted) {
  sendWs({
    type: 'offer_response',
    transferId: offer.transferId,
    accepted,
    reason: accepted ? '' : '手机网页端已拒绝',
  });
  if (accepted) {
    downloadOfferFiles(offer);
  }
}

async function downloadOfferFiles(offer) {
  const MAX_BLOB_BYTES = 150 * 1024 * 1024; // 150 MB safe Safari in-memory Blob threshold

  for (const f of offer.files) {
    const key = `file:${offer.transferId}:${f.fileId}`;
    const dlUrl = `/api/download/${encodeURIComponent(offer.transferId)}/${encodeURIComponent(f.fileId)}?token=${encodeURIComponent(state.authToken)}`;

    upsertEntry({
      kind: 'file',
      key,
      dir: 'in',
      fileName: f.name,
      bytes: 0,
      totalBytes: f.size || 0,
      status: 'transferring',
      statusText: '准备下载...',
      downloadUrl: dlUrl,
      timestamp: Date.now(),
    });
    renderStream(true);

    // Very large files (> 150 MB): delegate directly to Safari's native streaming download manager
    if ((f.size || 0) > MAX_BLOB_BYTES) {
      const a = document.createElement('a');
      a.href = dlUrl;
      a.download = f.name;
      document.body.appendChild(a);
      a.click();
      a.remove();
      upsertEntry({
        kind: 'file',
        key,
        dir: 'in',
        fileName: f.name,
        bytes: f.size || 0,
        totalBytes: f.size || 0,
        status: 'completed',
        verified: false,
        downloadUrl: dlUrl,
      });
      renderStream(true);
      sendWs({
        type: 'file_complete',
        transferId: offer.transferId,
        fileId: f.fileId,
        sha256: '',
        verified: false,
        status: 'completed',
      });
      showToast(`已交由浏览器下载：${f.name}`);
      continue;
    }

    try {
      const res = await fetch(dlUrl);
      if (!res.ok) throw new Error(`下载失败 (${res.status})`);
      const total = Number(res.headers.get('content-length')) || f.size || 0;
      const reader = res.body.getReader();
      const chunks = [];
      const hasher = new Sha256();
      let received = 0;
      let lastAt = Date.now();
      let lastBytes = 0;
      let speed = 0;

      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        chunks.push(value);
        hasher.update(value);
        received += value.length;
        const now = Date.now();
        if (now - lastAt >= 250) {
          const inst = ((received - lastBytes) * 1000) / (now - lastAt);
          speed = speed === 0 ? inst : speed * 0.4 + inst * 0.6;
          lastAt = now;
          lastBytes = received;
          patchProgress(key, received, total || received, speed);
        }
      }

      const localSha = hasher.hex();
      const hashRes = await fetch(
        `/api/download/${encodeURIComponent(offer.transferId)}/${encodeURIComponent(f.fileId)}/hash`,
        { headers: { Authorization: `Bearer ${state.authToken}` } }
      );
      const hashJson = await hashRes.json();
      if (!hashRes.ok || !hashJson.sha256 || hashJson.sha256.toLowerCase() !== localSha.toLowerCase()) {
        throw new Error('SHA-256 校验失败');
      }

      const blob = new Blob(chunks, { type: f.mimeType || 'application/octet-stream' });
      const blobUrl = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = blobUrl;
      a.download = f.name;
      document.body.appendChild(a);
      a.click();
      a.remove();

      upsertEntry({
        kind: 'file',
        key,
        dir: 'in',
        fileName: f.name,
        bytes: received,
        totalBytes: received,
        status: 'completed',
        verified: true,
        sha256: localSha,
        downloadUrl: blobUrl,
      });
      renderStream(true);

      sendWs({
        type: 'file_complete',
        transferId: offer.transferId,
        fileId: f.fileId,
        sha256: localSha,
        verified: true,
        status: 'completed',
      });
      showToast(`接收完成：${f.name}`);
    } catch (err) {
      upsertEntry({
        kind: 'file',
        key,
        dir: 'in',
        fileName: f.name,
        status: 'failed',
        error: err.message || '下载失败',
      });
      renderStream(true);
      sendWs({
        type: 'file_complete',
        transferId: offer.transferId,
        fileId: f.fileId,
        sha256: '',
        verified: false,
        status: 'failed',
        error: err.message || '下载失败',
      });
    }
  }
}

function uploadWithXhr(url, file, onProgress) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    xhr.open('PUT', url, true);
    xhr.setRequestHeader('Authorization', `Bearer ${state.authToken}`);
    xhr.setRequestHeader('X-File-Name', encodeURIComponent(file.name));
    xhr.setRequestHeader('X-File-Size', String(file.size));
    xhr.setRequestHeader('Content-Type', file.type || 'application/octet-stream');

    let lastAt = Date.now();
    let lastLoaded = 0;
    let speed = 0;

    xhr.upload.onprogress = (ev) => {
      const now = Date.now();
      if (now - lastAt >= 250 || ev.loaded === ev.total) {
        const dt = Math.max(50, now - lastAt);
        const inst = ((ev.loaded - lastLoaded) * 1000) / dt;
        speed = speed === 0 ? inst : speed * 0.4 + inst * 0.6;
        lastAt = now;
        lastLoaded = ev.loaded;
        onProgress(ev.loaded, ev.total || file.size, speed);
      }
    };

    xhr.onload = () => {
      let json = {};
      try { json = JSON.parse(xhr.responseText || '{}'); } catch (_) {}
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve(json);
      } else {
        reject(new Error(json.error || `上传失败 (${xhr.status})`));
      }
    };
    xhr.onerror = () => reject(new Error('网络连接中断'));
    xhr.onabort = () => reject(new Error('上传已取消'));
    xhr.send(file);
  });
}

async function sendSelectedFiles(fileList) {
  const files = Array.from(fileList || []);
  if (files.length === 0) return;
  if (!state.connected) {
    showToast('当前未连接电脑');
    return;
  }

  const transferId = uid();
  const batchTime = Date.now();
  const mapped = files.map((file) => ({
    file,
    fileId: uid(),
    name: file.name || `file_${Date.now()}`,
    size: file.size || 0,
    mimeType: file.type || 'application/octet-stream',
  }));

  for (const m of mapped) {
    upsertEntry({
      kind: 'file',
      key: `file:${transferId}:${m.fileId}`,
      dir: 'out',
      fileName: m.name,
      bytes: 0,
      totalBytes: m.size,
      status: 'pending',
      statusText: '等待电脑确认...',
      timestamp: batchTime,
    });
  }
  renderStream(true);

  const decisionPromise = new Promise((resolve) => {
    state.pendingOutgoing.set(transferId, resolve);
    setTimeout(() => {
      if (state.pendingOutgoing.has(transferId)) {
        state.pendingOutgoing.delete(transferId);
        resolve({ accepted: false, reason: '电脑端超时未确认' });
      }
    }, 120000);
  });

  sendWs({
    type: 'offer_request',
    transferId,
    direction: 'phone_to_pc',
    files: mapped.map((m) => ({ fileId: m.fileId, name: m.name, size: m.size, mimeType: m.mimeType })),
  });

  const decision = await decisionPromise;
  if (!decision.accepted) {
    for (const m of mapped) {
      upsertEntry({
        kind: 'file',
        key: `file:${transferId}:${m.fileId}`,
        dir: 'out',
        fileName: m.name,
        totalBytes: m.size,
        status: 'declined',
        error: decision.reason || '电脑端已拒绝',
      });
    }
    renderStream(true);
    showToast(decision.reason || '电脑端已拒绝接收');
    return;
  }

  for (const m of mapped) {
    const key = `file:${transferId}:${m.fileId}`;
    try {
      const uploadRes = await uploadWithXhr(
        `/api/upload/${encodeURIComponent(transferId)}/${encodeURIComponent(m.fileId)}`,
        m.file,
        (loaded, total, speed) => {
          patchProgress(key, loaded, total, speed);
        }
      );

      patchProgress(key, m.size, m.size, 0, '校验 SHA-256...');
      const localSha = await hashFileIncremental(m.file);

      const commitRes = await fetch(
        `/api/upload/${encodeURIComponent(transferId)}/${encodeURIComponent(m.fileId)}/commit`,
        {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${state.authToken}`,
            'Content-Type': 'application/json',
          },
          body: JSON.stringify({ sha256: localSha }),
        }
      );
      const commitJson = await commitRes.json().catch(() => ({}));
      if (!commitRes.ok || !commitJson.verified || localSha !== uploadRes.sha256) {
        throw new Error(commitJson.error || 'SHA-256 校验失败');
      }

      upsertEntry({
        kind: 'file',
        key,
        dir: 'out',
        fileName: commitJson.savedName || m.name,
        bytes: m.size,
        totalBytes: m.size,
        status: 'completed',
        verified: true,
        sha256: localSha,
      });
      renderStream(true);
    } catch (err) {
      upsertEntry({
        kind: 'file',
        key,
        dir: 'out',
        fileName: m.name,
        totalBytes: m.size,
        status: 'failed',
        error: err.message || '上传失败',
      });
      renderStream(true);
      showToast(`发送失败：${m.name}`);
    }
  }
}

function sendText(text) {
  const val = String(text || '');
  if (!val.trim()) return;
  if (!state.connected) {
    showToast('当前未连接电脑');
    return;
  }
  const id = uid();
  const ts = Date.now();
  sendWs({
    type: 'clipboard_message',
    id,
    text: val,
    senderName: state.deviceName,
    senderPlatform: detectPlatform(),
    timestamp: ts,
  });
  upsertEntry({
    kind: 'text',
    key: `msg:${id}`,
    dir: 'out',
    text: val,
    senderName: state.deviceName,
    timestamp: ts,
  });
  renderStream(true);
}

function wireUi() {
  $('btnTheme').addEventListener('click', () => applyTheme(state.theme === 'dark' ? 'light' : 'dark'));

  $('filterBar').querySelectorAll('.seg').forEach((btn) => {
    btn.addEventListener('click', () => {
      state.filter = btn.getAttribute('data-filter');
      $('filterBar').querySelectorAll('.seg').forEach((b) => b.classList.remove('active'));
      btn.classList.add('active');
      renderStream(false);
    });
  });

  $('btnReconnect').addEventListener('click', () => connectWs());

  $('btnPickMedia').addEventListener('click', () => $('mediaInput').click());
  $('btnPickFiles').addEventListener('click', () => $('fileInput').click());
  $('mediaInput').addEventListener('change', (e) => {
    sendSelectedFiles(e.target.files);
    e.target.value = '';
  });
  $('fileInput').addEventListener('change', (e) => {
    sendSelectedFiles(e.target.files);
    e.target.value = '';
  });

  $('btnSendClipboard').addEventListener('click', async () => {
    try {
      if (navigator.clipboard && navigator.clipboard.readText) {
        const text = await navigator.clipboard.readText();
        if (text && text.trim()) {
          sendText(text);
          showToast('已发送剪贴板');
          return;
        }
      }
    } catch (_) {}
    $('textInput').focus();
    showToast('请在输入框直接粘贴后点发送');
  });

  $('btnSendText').addEventListener('click', () => {
    const input = $('textInput');
    sendText(input.value);
    input.value = '';
  });

  $('btnManualPair').addEventListener('click', async () => {
    const token = extractPairToken($('manualTokenInput').value);
    if (!token) return;
    try {
      await pairWithToken(token);
      $('manualTokenInput').value = '';
    } catch (err) {
      showToast(err.message || '配对失败');
    }
  });

  // Settings modal
  $('btnSettings').addEventListener('click', () => {
    $('deviceNameInput').value = state.deviceName;
    $('autoAcceptSwitch').checked = state.autoAccept;
    $('settingsModal').classList.remove('hidden');
  });
  $('btnCloseSettings').addEventListener('click', () => $('settingsModal').classList.add('hidden'));
  $('settingsModal').addEventListener('click', (e) => {
    if (e.target === $('settingsModal')) $('settingsModal').classList.add('hidden');
  });
  $('btnSaveName').addEventListener('click', () => {
    const n = $('deviceNameInput').value.trim();
    if (!n) return;
    state.deviceName = n;
    localStorage.setItem('ld_device_name', n);
    showToast('名称已保存');
  });
  $('autoAcceptSwitch').addEventListener('change', (e) => {
    state.autoAccept = e.target.checked;
    localStorage.setItem('ld_auto_accept', state.autoAccept ? '1' : '0');
  });
  $('btnClearLocal').addEventListener('click', () => {
    state.entries = [];
    saveEntries();
    renderStream(false);
    $('settingsModal').classList.add('hidden');
    showToast('已清空本页记录');
  });
  $('btnUnpairLocal').addEventListener('click', () => {
    localStorage.removeItem('ld_auth_token');
    state.authToken = '';
    if (state.ws) state.ws.close();
    $('settingsModal').classList.add('hidden');
    $('pairPrompt').classList.remove('hidden');
  });

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible' && state.authToken && !state.connected) {
      connectWs();
    }
  });
}

async function init() {
  applyTheme(state.theme);
  wireUi();
  renderStream(true);

  const params = new URLSearchParams(location.search);
  const urlPairToken = params.get('pairToken');
  if (urlPairToken) {
    // Clean sensitive pairToken out of browser address bar
    try { window.history.replaceState({}, '', '/m'); } catch (_) {}
    try {
      await pairWithToken(urlPairToken);
      return;
    } catch (err) {
      showToast(err.message || '配对码已过期，请刷新电脑端二维码');
    }
  }

  connectWs();
}

init();
