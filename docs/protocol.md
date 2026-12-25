# LanDrop 局域网传输协议规范 (v1)

LanDrop 采用 **PC 作为局域网服务端（HTTP + WebSocket）**、**Android 作为客户端** 的 C/S 双向通信架构。双方在同一局域网（Wi-Fi / 热点 / 以太网同网段）下通过扫码完成首次信任配对，随后即可进行双向批量文件传输与文本/剪贴板同步。

## 1. 配对二维码格式

PC 端启动服务后，生成包含以下 JSON 载荷的二维码（同时支持文本配对码复制与手动输入）：

```json
{
  "app": "LanDrop",
  "v": 1,
  "host": "192.168.1.100",
  "hosts": ["192.168.1.100", "10.0.0.5"],
  "port": 52525,
  "pairToken": "a1b2c3d4e5f6...",
  "deviceId": "pc-uuid",
  "deviceName": "My-Desktop"
}
```

- `host`: PC 当前选中的首选局域网 IPv4 地址。
- `hosts`: PC 上所有可用的非回环 IPv4 地址列表；Android 端连接 `host` 超时时自动依次尝试备选地址。
- `pairToken`: 临时配对令牌，可在 PC 端随时刷新以作废旧二维码。

## 2. 配对与鉴权

### 2.1 发起配对
`POST /api/pair`

请求体：
```json
{
  "pairToken": "a1b2c3d4e5f6...",
  "deviceId": "android-uuid",
  "deviceName": "Pixel 9",
  "platform": "android"
}
```

响应 `200 OK`：
```json
{
  "authToken": "persistent-device-token",
  "serverDeviceId": "pc-uuid",
  "serverDeviceName": "My-Desktop",
  "serverPlatform": "desktop"
}
```

此后所有受保护的 HTTP 接口均需携带请求头：
```
Authorization: Bearer <authToken>
```
WebSocket 连接使用查询参数：
```
ws://<host>:<port>/ws?token=<authToken>
```

### 2.2 连通性探测（重连复用）
`GET /api/ping`（需鉴权）

返回服务端设备信息与当前配置状态：
```json
{
  "ok": true,
  "serverDeviceId": "pc-uuid",
  "serverDeviceName": "My-Desktop",
  "autoAccept": true,
  "protocolVersion": 1
}
```

## 3. WebSocket 实时信令 (`/ws`)

所有消息均为 JSON 对象，包含 `type` 字段：

| `type` | 方向 | 说明 |
| --- | --- | --- |
| `connected` | PC → Phone | 鉴权成功后下发服务端信息与历史摘要 |
| `offer_request` | 双向 | 发起多文件传输邀请（含 `transferId`、`direction`、`files[]`） |
| `offer_response` | 双向 | 接收方同意或拒绝邀请（`transferId`、`accepted`、`reason`） |
| `transfer_progress` | 双向 | 上报文件传输进度（`transferId`、`fileId`、`bytesTransferred`、`totalBytes`、`speedBps`） |
| `file_complete` | 双向 | 文件落盘及 SHA-256 校验结果通知（`transferId`、`fileId`、`sha256`、`verified`、`status`、`error`） |
| `clipboard_message` | 双向 | 文本/剪贴板消息推送（`id`、`text`、`senderName`、`senderPlatform`、`timestamp`） |
| `device_revoked` | PC → Phone | PC 移除该配对设备时通知客户端断开 |

## 4. 双向文件传输与 SHA-256 校验流程

### 4.1 手机 → PC（上传）
1. 手机通过 WebSocket 发送 `offer_request`（`direction: "phone_to_pc"`），列出待发送文件列表（`fileId`、`name`、`size`、`mimeType`）。
2. PC 端判断 `autoAccept` 开关：
   - 开启时自动回复 `offer_response (accepted: true)`；
   - 关闭时在界面弹出接收确认卡片，等待用户点击“接收”或“拒绝”。
3. 获得同意后，手机逐个将文件以流式二进制发送至：
   `PUT /api/upload/:transferId/:fileId`
   - 请求头：`X-File-Name`（URL 编码文件名）、`X-File-Size`、可选 `X-File-SHA256`。
   - 手机在流式发送的同时增量计算本地 `SHA-256`（仅单次读取磁盘，适合大文件）。
   - PC 端边写临时文件 `<name>.landrop.part` 边计算服务端 `SHA-256`，并实时推送进度与速率。
   - 响应 `200 OK` 返回 `{ fileId, bytesReceived, sha256, verified, savedPath }`。
4. 若上传请求头未预先携带 `X-File-SHA256`，手机对比本地与服务端哈希后调用：
   `POST /api/upload/:transferId/:fileId/commit`
   请求体：`{ "sha256": "<clientSha256>" }`
   - 哈希一致：PC 将 `.landrop.part` 原子重命名为最终文件（自动处理重名冲突），写入传输历史，返回 `200 { verified: true, savedPath, savedName }`；
   - 哈希不一致：PC 删除损坏临时文件，记录失败历史，返回 `409 Conflict`。

### 4.2 PC → 手机（下发与下载）
1. 用户在 PC 端拖拽或选择多个文件后，PC 注册下载批次并通过 WebSocket 向已连接手机发送 `offer_request`（`direction: "pc_to_phone"`）。
2. 手机判断自身 `autoAccept` 设置，自动接收或弹出确认卡片，随后回复 `offer_response`。
3. 同意后，手机逐个请求：
   `GET /api/download/:transferId/:fileId`
   - PC 流式输出文件内容，并在流式传输的同时计算文件 `SHA-256`，实时上报速率和进度。
   - 响应完成后，手机请求 `GET /api/download/:transferId/:fileId/hash` 获取 PC 端权威 `SHA-256` 并与本地写入时计算的哈希比对。
   - 手机通过 WebSocket 回报 `file_complete`，双方同步更新传输历史与校验徽章。

## 5. 文本与剪贴板互传

- 双方可通过 WebSocket `clipboard_message` 实时发送任意文本；也提供 `POST /api/messages` 和 `GET /api/messages` 用于同步历史消息。
- 收到消息后立即出现在聊天/剪贴板流中，支持一键复制到系统剪贴板。
