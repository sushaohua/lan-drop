# LanDrop 局域网快传

跨平台局域网文件互传套件：**原生 Android App（Kotlin + Jetpack Compose）** + **跨平台桌面端应用（Electron + Node.js，兼容 Windows / macOS / Linux）**。

支持手机扫描电脑端二维码一键配对，无需云端中转与公网流量，在同一局域网内实现双向高速流式文件传输与文本/剪贴板互传。

## 核心特性

- **扫码配对 & 多网卡自动容错**：PC 端自动识别并优先选择真实局域网 IPv4 网卡（支持手动切换与刷新配对令牌），Android 端内置 **CameraX + ZXing** 离线扫码（无需 Google Play 服务），并支持多 IP 自动探测回退与已配对设备一键重连。
- **双向多文件批量流式传输**：
  - 手机 → 电脑：支持 Android 多文件选择及系统「分享到 LanDrop」；
  - 电脑 → 手机：支持拖拽多文件或弹窗选择批量发送；
  - 实时展示传输进度条、已传大小与瞬时速率（MB/s）。
- **SHA-256 端到端完整性校验**：文件在流式上传/下载的同时边读边写增量计算 SHA-256（单次 IO，适合大文件），完成后双方比对哈希值；校验失败自动清理损坏临时文件并告警。
- **接收确认开关 & 自定义保存目录**：
  - 双端均支持切换「自动接收」或「接收前弹窗确认」，防止误传；
  - PC 端可自定义默认保存目录并一键定位文件；Android 端默认保存至 `Downloads/LanDrop`（MediaStore），也支持通过 SAF 授权任意自定义目录。
- **文本与剪贴板双向互传**：支持发送自定义文本或一键发送系统剪贴板内容，接收端支持一键复制。
- **传输历史 & 已配对设备管理**：双端本地持久化保存传输历史（含 SHA-256 摘要）与配对记录，PC 端可随时撤销并踢下线任意已配对手机。

## 目录结构

```text
lan-drop/
├── docs/
│   └── protocol.md          # LanDrop v1 局域网 HTTP + WebSocket 通信协议规范
├── desktop/                 # Electron 跨平台电脑端应用
│   ├── package.json
│   ├── src/
│   │   ├── main/            # 主进程、LAN 服务端、持久化存储、网卡识别
│   │   └── renderer/        # 桌面端现代暗色界面（HTML/CSS/JS）
│   └── test/
│       └── server.test.js   # 端到端协议与文件传输自动化测试
└── android/                 # 原生 Android 应用 (Kotlin + Jetpack Compose)
    ├── build.gradle.kts
    ├── settings.gradle.kts
    └── app/
        └── src/
            ├── main/java/com/landrop/app/
            │   ├── MainActivity.kt
            │   ├── model/ProtocolModels.kt
            │   ├── data/    # SettingsStore / FileStorageHelper / LanDropClient
            │   └── ui/      # Compose 界面 / ViewModel / CameraX+ZXing 扫码器
            └── test/        # JUnit 单元测试
```

## 快速开始

### 1. 运行桌面端（Windows / macOS / Linux）

前置要求：Node.js 18+（推荐 Node.js 20/22）。

```bash
cd desktop
npm install
npm start
```

运行自动化协议测试：

```bash
cd desktop
npm test
```

打包为各平台安装包：

```bash
# Windows (.exe 安装包)
npm run build:win

# macOS (.dmg)
npm run build:mac

# Linux (.AppImage)
npm run build:linux
```

### 2. 编译与安装 Android 端

前置要求：JDK 17+ 与 Android SDK（API 35）。

```bash
cd android
gradle assembleDebug
```

编译生成的 Debug APK 位于：
`android/app/build/outputs/apk/debug/app-debug.apk`

运行单元测试：

```bash
cd android
gradle testDebugUnitTest
```

也可直接用 Android Studio 打开 `android/` 目录，连接真机点击 Run 安装。

## 使用步骤

1. 确保手机与电脑连接在**同一 Wi-Fi / 局域网**（若开启 Windows 防火墙，首次启动请允许 Node/Electron 访问专用网络，默认监听 TCP 端口 `52525`）。
2. 打开电脑端 **LanDrop**，右侧即显示配对二维码；如电脑存在多个网卡（如虚拟机/VPN），可在二维码下方下拉框选择正确的局域网 IP。
3. 打开手机端 **LanDrop**，点击「扫码配对」扫描电脑端二维码（也可点击电脑端「复制文本配对码」后在手机端粘贴配对）。
4. 配对成功后：
   - **发文件到电脑**：在手机端点击「选择文件发送到电脑」，或在相册/文件管理器中直接「分享 → LanDrop」。
   - **发文件到手机**：在电脑端将文件拖拽至虚线框或点击「选择文件发送」。
   - **互传文本/剪贴板**：切换至「文本与剪贴板」页签即可实时互发并一键复制。
