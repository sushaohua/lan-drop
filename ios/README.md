# LanDrop iOS 原生应用 (SwiftUI)

支持 iOS 16.0+，零第三方依赖（纯 SwiftUI + PhotosUI + AVFoundation + CryptoKit + URLSession）。

## 方式一：在 Mac 上用 Xcode 直接安装到你的 iPhone（免费 Apple ID 可用）

```bash
cd ios
brew install xcodegen
xcodegen generate
open LanDrop.xcodeproj
```

1. 在 Xcode 左侧选择 `LanDrop` Target → **Signing & Capabilities**；
2. 在 **Team** 下拉框选择你的 Apple ID（免费个人账号即可），如提示 Bundle Identifier 冲突，把 `com.landrop.ios` 改成任意唯一标识（如 `com.yourname.landrop`）；
3. 用数据线连接 iPhone，顶部选择你的真机，按 **`Cmd + R`** 编译并安装到手机；
4. 首次打开需在 iPhone「设置 → 通用 → VPN 与设备管理」里点击信任开发者证书。

## 方式二：安装 GitHub Releases 提供的未签名 `.ipa`

从 GitHub Releases 下载 `LanDrop-iOS-1.2.0-unsigned.ipa`，使用 **AltStore / SideStore / Sideloadly / 巨魔（TrollStore）** 签名安装到 iPhone。

> 接收的文件会自动保存在 iPhone 的 **「文件 App → 我的 iPhone → LanDrop」** 中，也可在应用内点击「打开 / 分享」直接存入相册或转发。
