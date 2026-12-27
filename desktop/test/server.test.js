'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const WebSocket = require('ws');
const { DataStore } = require('../src/main/store');
const { LanDropServer, sanitizeFileName } = require('../src/main/server');

function waitForWsMessage(ws, predicate, timeoutMs = 4000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      ws.off('message', onMsg);
      reject(new Error('Timed out waiting for WebSocket message'));
    }, timeoutMs);
    const onMsg = (raw) => {
      const msg = JSON.parse(raw.toString('utf8'));
      if (predicate(msg)) {
        clearTimeout(timer);
        ws.off('message', onMsg);
        resolve(msg);
      }
    };
    ws.on('message', onMsg);
  });
}

function waitForEvent(emitter, eventName, timeoutMs = 4000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      emitter.off(eventName, onEv);
      reject(new Error(`Timed out waiting for event ${eventName}`));
    }, timeoutMs);
    const onEv = (data) => {
      clearTimeout(timer);
      resolve(data);
    };
    emitter.once(eventName, onEv);
  });
}

test('sanitizeFileName removes traversal and forbidden characters', () => {
  assert.equal(sanitizeFileName('../../etc/passwd'), 'passwd');
  assert.equal(sanitizeFileName('C:\\Users\\test\\bad:name?.txt'), 'bad_name_.txt');
  assert.equal(sanitizeFileName('报告 (最终版).pdf'), '报告 (最终版).pdf');
});

test('LanDropServer end-to-end pairing, bidirectional file transfer, SHA-256 verification, and clipboard sync', async (t) => {
  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'landrop-test-'));
  const saveDir = path.join(tmpRoot, 'received');
  const sendDir = path.join(tmpRoot, 'to-send');
  fs.mkdirSync(saveDir, { recursive: true });
  fs.mkdirSync(sendDir, { recursive: true });

  const store = new DataStore(path.join(tmpRoot, 'store.json'));
  store.updateConfig({
    deviceName: 'Test-PC',
    saveDir,
    autoAccept: false,
  });

  const server = new LanDropServer(store);
  const info = await server.start(0);
  const baseUrl = `http://127.0.0.1:${info.port}`;

  t.after(async () => {
    await server.stop();
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  });

  // 1. QR code generation (Universal URL) & built-in mobile web PWA routes
  const qr = await server.getPairingQrDataUrl('127.0.0.1');
  assert.ok(qr.dataUrl.startsWith('data:image/png;base64,'));
  assert.equal(qr.payload.app, 'LanDrop');
  assert.equal(qr.payload.port, info.port);
  assert.ok(qr.url.startsWith(`http://127.0.0.1:${info.port}/m?`));
  assert.ok(qr.url.includes(`pairToken=${qr.payload.pairToken}`));

  const mobileHtmlRes = await fetch(`${baseUrl}/m`);
  assert.equal(mobileHtmlRes.status, 200);
  const mobileHtml = await mobileHtmlRes.text();
  assert.ok(mobileHtml.includes('/m/app.js'));
  const mobileJsRes = await fetch(`${baseUrl}/m/app.js`);
  assert.equal(mobileJsRes.status, 200);

  const badPairRes = await fetch(`${baseUrl}/api/pair`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ pairToken: 'wrong-token', deviceId: 'phone-1', deviceName: 'Pixel 9' }),
  });
  assert.equal(badPairRes.status, 403);

  // 2. Valid pairing handshake
  const pairRes = await fetch(`${baseUrl}/api/pair`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      pairToken: qr.payload.pairToken,
      deviceId: 'phone-1',
      deviceName: 'Pixel 9',
      platform: 'android',
    }),
  });
  assert.equal(pairRes.status, 200);
  const pairBody = await pairRes.json();
  assert.ok(pairBody.authToken);
  assert.equal(pairBody.serverDeviceName, 'Test-PC');
  const authToken = pairBody.authToken;

  // 3. Authenticated WebSocket connection
  const ws = new WebSocket(`ws://127.0.0.1:${info.port}/ws?token=${authToken}`);
  const connectedMsg = await waitForWsMessage(ws, (m) => m.type === 'connected');
  assert.equal(connectedMsg.serverDeviceName, 'Test-PC');
  assert.deepEqual(server.getOnlineDeviceIds(), ['phone-1']);

  // 4. Phone -> PC upload with confirmation + two-phase SHA-256 verification
  const payloadBuf = crypto.randomBytes(256 * 1024); // 256 KB
  const expectedSha = crypto.createHash('sha256').update(payloadBuf).digest('hex');
  const transferId = crypto.randomUUID();
  const fileId = crypto.randomUUID();

  const offerEventPromise = waitForEvent(server, 'incoming-offer');
  ws.send(
    JSON.stringify({
      type: 'offer_request',
      transferId,
      direction: 'phone_to_pc',
      files: [{ fileId, name: 'photo.bin', size: payloadBuf.length, mimeType: 'application/octet-stream' }],
    })
  );
  const incomingOffer = await offerEventPromise;
  assert.equal(incomingOffer.transferId, transferId);
  assert.equal(incomingOffer.files.length, 1);

  // Before acceptance, upload must be forbidden
  const earlyUpload = await fetch(`${baseUrl}/api/upload/${transferId}/${fileId}`, {
    method: 'PUT',
    headers: {
      Authorization: `Bearer ${authToken}`,
      'X-File-Name': encodeURIComponent('photo.bin'),
      'X-File-Size': String(payloadBuf.length),
    },
    body: payloadBuf,
  });
  assert.equal(earlyUpload.status, 403);

  // Desktop accepts offer
  const offerRespPromise = waitForWsMessage(ws, (m) => m.type === 'offer_response' && m.transferId === transferId);
  server.respondToOffer(transferId, true);
  const offerResp = await offerRespPromise;
  assert.equal(offerResp.accepted, true);

  // Phone streams upload
  const uploadRes = await fetch(`${baseUrl}/api/upload/${transferId}/${fileId}`, {
    method: 'PUT',
    headers: {
      Authorization: `Bearer ${authToken}`,
      'X-File-Name': encodeURIComponent('photo.bin'),
      'X-File-Size': String(payloadBuf.length),
    },
    body: payloadBuf,
  });
  assert.equal(uploadRes.status, 200);
  const uploadJson = await uploadRes.json();
  assert.equal(uploadJson.sha256, expectedSha);
  assert.equal(uploadJson.committed, false);

  // Commit with matching SHA-256
  const commitRes = await fetch(`${baseUrl}/api/upload/${transferId}/${fileId}/commit`, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${authToken}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ sha256: expectedSha }),
  });
  assert.equal(commitRes.status, 200);
  const commitJson = await commitRes.json();
  assert.equal(commitJson.verified, true);
  assert.ok(fs.existsSync(commitJson.savedPath));
  assert.deepEqual(fs.readFileSync(commitJson.savedPath), payloadBuf);

  // 5. SHA-256 mismatch rejection cleans up temporary file
  store.updateConfig({ autoAccept: true });
  const badTransferId = crypto.randomUUID();
  const badFileId = crypto.randomUUID();
  const corruptRes = await fetch(`${baseUrl}/api/upload/${badTransferId}/${badFileId}`, {
    method: 'PUT',
    headers: {
      Authorization: `Bearer ${authToken}`,
      'X-File-Name': encodeURIComponent('corrupt.bin'),
      'X-File-Size': String(payloadBuf.length),
      'X-File-SHA256': '0'.repeat(64),
    },
    body: payloadBuf,
  });
  assert.equal(corruptRes.status, 409);
  assert.equal(fs.existsSync(path.join(saveDir, 'corrupt.bin')), false);

  // 6. PC -> Phone download + SHA-256 verification
  const pcFilePath = path.join(sendDir, 'report.txt');
  const pcFileContent = Buffer.from('LanDrop PC to Phone test payload 中文内容 1234567890\n'.repeat(500), 'utf8');
  const pcFileSha = crypto.createHash('sha256').update(pcFileContent).digest('hex');
  fs.writeFileSync(pcFilePath, pcFileContent);

  const phoneOfferPromise = waitForWsMessage(ws, (m) => m.type === 'offer_request' && m.direction === 'pc_to_phone');
  const sentBatch = server.sendFilesToDevice('phone-1', [pcFilePath]);
  const phoneOffer = await phoneOfferPromise;
  assert.equal(phoneOffer.transferId, sentBatch.transferId);
  assert.equal(phoneOffer.files[0].name, 'report.txt');

  ws.send(JSON.stringify({ type: 'offer_response', transferId: sentBatch.transferId, accepted: true }));

  const dlRes = await fetch(`${baseUrl}/api/download/${sentBatch.transferId}/${phoneOffer.files[0].fileId}`, {
    headers: { Authorization: `Bearer ${authToken}` },
  });
  assert.equal(dlRes.status, 200);
  const downloadedBuf = Buffer.from(await dlRes.arrayBuffer());
  assert.deepEqual(downloadedBuf, pcFileContent);

  const dlHashRes = await fetch(`${baseUrl}/api/download/${sentBatch.transferId}/${phoneOffer.files[0].fileId}/hash`, {
    headers: { Authorization: `Bearer ${authToken}` },
  });
  assert.equal(dlHashRes.status, 200);
  const dlHashJson = await dlHashRes.json();
  assert.equal(dlHashJson.sha256, pcFileSha);

  const completeEv = waitForEvent(server, 'file-complete');
  ws.send(
    JSON.stringify({
      type: 'file_complete',
      transferId: sentBatch.transferId,
      fileId: phoneOffer.files[0].fileId,
      sha256: pcFileSha,
      verified: true,
      status: 'completed',
    })
  );
  const completedRecord = await completeEv;
  assert.equal(completedRecord.verified, true);
  assert.equal(completedRecord.direction, 'pc_to_phone');

  // 7. Bidirectional clipboard sync
  const clipToPhonePromise = waitForWsMessage(ws, (m) => m.type === 'clipboard_message');
  const clipSent = server.sendClipboardText('Hello Android Clipboard!', 'phone-1');
  assert.equal(clipSent.delivered, 1);
  const clipOnPhone = await clipToPhonePromise;
  assert.equal(clipOnPhone.text, 'Hello Android Clipboard!');

  const clipToPcPromise = waitForEvent(server, 'clipboard-message');
  ws.send(
    JSON.stringify({
      type: 'clipboard_message',
      id: crypto.randomUUID(),
      text: 'Hello PC Clipboard!',
      senderName: 'Pixel 9',
      senderPlatform: 'android',
      timestamp: Date.now(),
    })
  );
  const clipOnPc = await clipToPcPromise;
  assert.equal(clipOnPc.text, 'Hello PC Clipboard!');

  // 8. Revoking device disconnects WS and rejects token
  const revokedPromise = waitForWsMessage(ws, (m) => m.type === 'device_revoked');
  server.revokeDevice('phone-1');
  await revokedPromise;
  ws.close();

  const pingAfterRevoke = await fetch(`${baseUrl}/api/ping`, {
    headers: { Authorization: `Bearer ${authToken}` },
  });
  assert.equal(pingAfterRevoke.status, 401);
});
