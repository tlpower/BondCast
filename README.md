# BondCast

Android TV 局域网投屏接收端。只需在电视安装，支持 iPhone、iPad、Mac 的实验性屏幕镜像和安卓视频应用的 DLNA 投屏。目标为 1080p、30 帧。适用于 Android 8.0 及以上 ARM 32 位和 64 位设备。

[下载 v0.1.4 APK](https://github.com/tlpower/BondCast/releases/download/v0.1.4/BondCast-0.1.4.apk) · [对应源码与依赖](https://github.com/tlpower/BondCast/releases/download/v0.1.4/BondCast-0.1.4-source.zip) · [发行说明与校验文件](https://github.com/tlpower/BondCast/releases/tag/v0.1.4)

**只在可信网络使用。** 没有账户、广告、云端中转或后台常驻。未设置投屏密码，同一局域网内的其他设备也可发起投屏。

![BondCast 待机页](docs/home.png)

## 安装与使用

1. 下载发行页中的 APK，通过 U 盘或电视文件管理器安装。如果已授权 ADB，也可以执行 `adb -s <电视序列号> install -r BondCast-0.1.4.apk`。
2. 打开 BondCast，保持应用在前台。手机或电脑与电视接入同一个局域网，电视可以使用网线。
3. 在手机或电脑选择 BondCast。若设备列表里没有它，检查电视左下角的网络地址和右上角的服务状态。

v0.1.4 为首个公开签名版本。旧家庭测试版与公开版签名不同。迁移前请确认可以清除旧应用的数据，再卸载旧版安装公开版。后续同一证书签名的新版本可直接覆盖安装。

## 第一次试投

- **iPhone / iPad / Mac**　在控制中心点「屏幕镜像」，选择 BondCast。建议先投桌面，旋转手机，再播放一段自己拍的有声短片，确认方向、画面和声音。目标为 H.264、最高 1920×1080、30 帧每秒，实际画质取决于发送设备和网络。苹果镜像属于实验功能，未验证具体 iOS 和 macOS 版本，不支持单独的 AirPlay 音乐接收、DRM 解密或完整 AirPlay 2 功能。
- **安卓手机或其他设备**　在支持 DLNA 的视频 App 内点击「投屏」或 TV 图标，选择 BondCast。播放器支持可直接访问的 HTTP(S) MP4、HLS 等媒体。电视自行拉取视频，播放互联网内容需要联网。受限链接、登录凭证、应用白名单或 DRM 可能导致看不到设备、黑屏或无法播放。没有实现安卓系统级整屏镜像、Miracast 或 Chromecast。
- **电视遥控器**　待机页按确定刷新接收服务。DLNA 播放时按确定暂停或继续，左右键快退或快进 10 秒。播放或镜像时按返回断开，在待机页再按返回退出。切到电视主界面也会停止接收。

## 关于与开源许可

在待机页按遥控器 **左键**，用上下键选择组件或协议，按确定键阅读。阅读时用上下键翻页，返回键回到目录，再按一次关闭。所有许可文本均可离线查阅。

![关于与开源许可](docs/about.png)

## 连接诊断

若 iPhone 能看到 BondCast 却一直显示「正在连接」，先停止其他手机的镜像，再在电视待机页按遥控器**右方向键**。等屏幕显示 **BondCast TV**，在 iPhone 上重新打开屏幕镜像列表并选择这个新名字。兼容模式使用独立的接收标识，只通过 IPv4 广播镜像服务。DLNA 名称仍为 BondCast。再按右键可回到标准模式。退出应用后重新打开默认使用标准模式。

待机页左下角显示最近一次访问的 N 码，其他设备的自动查询也可能更新它。可按确定刷新后只用待测手机重试。进入镜像协商后显示 A 码。若超过 8 秒还没画面，记录电视停留的状态码和提示。按确定键可刷新连接，手机停止镜像后重新选择 BondCast。

| 状态 | 当前阶段 |
| --- | --- |
| N0 | 本次刷新后尚未收到连接。确认手机和电视在同一家庭网络，选择电视当前显示的名字 |
| N1 | 收到网络连接，尚未识别出设备查询或配对请求 |
| N2 | 收到设备信息或能力查询 |
| N3 | 收到初步配对或协商请求 |
| N4 | 提交请求时曾发生连接冲突。停止其他设备镜像后按确定刷新 |
| A0 | 正在建立连接 |
| A1 | 已收到设备请求，等待镜像通道 |
| A2 | 已开启镜像通道，等待视频数据 |
| A3 | 等待完整的编码参数和关键帧 |
| A4 | 解码第一帧 |
| A5 | 收到的视频数据无法识别 |
| A6 | 解码失败 |

## 找不到或连不上

先确认手机有本地网络权限，电视和手机未接入相互隔离的访客网络。路由器需允许同网设备间通信和组播。退出其他投屏接收软件，在 BondCast 主页按确定重试。若显示「部分可用」，看对应的提示确认是哪一项服务没有启动。

若要排查，记录电视软件版本、发送设备型号与系统版本、使用的 App、能否发现 BondCast，以及问题发生在连接、出图、播放声音还是断开阶段。若已连接 ADB，可查看 `adb -s <电视设备序列号> logcat -s BondCast BondCast.Native`。分享日志前请遮盖私人信息和媒体地址。

## 开发与验证

使用 JDK 17、Android SDK 36、NDK 28.2.13676358、CMake 3.22.1，设置 ANDROID_HOME。首次构建还需要 Git、Perl、Make 及网络。该项目使用 Gradle Wrapper 8.13。

```sh
# 下载的完整源码包内已提供 OpenSSL 归档。直接克隆 Git 仓库时按固定提交下载。
if [ -f openssl-3.5.10.tar.gz ]; then
  ./tools/crypto-bundled.sh
else
  ./tools/crypto.sh
fi
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

未签名产物为 `app/build/outputs/apk/release/app-release-unsigned.apk`，可使用 Android SDK 的 apksigner 和自己的证书签名。直接测试可用 `./gradlew :app:assembleDebug`。签名文件和密码不属于源码包。发行页的 `BondCast-0.1.4-source.zip` 包含对应标签的工程、OpenSSL 源码和 `dependency-sources/` 下的运行时依赖源码。Gradle 仍需获取相应工具与构建依赖。

- `UpnpTest` 覆盖描述文件、SOAP 响应、链接转义、输入限制和时间转换。
- `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` 生成调试 APK 与独立的测试 APK。安装这两个包后执行 `adb -s <模拟器序列号> shell am instrument -w home.bondcast.test/home.bondcast.test.DecoderProbe`，用合成的 H.264 和 AAC-LC 片段检查镜像解码与视频帧输出。在 `-w` 后加 `-e mode noStart` 测试缺少启动通知，或加 `-e mode wire` 测试视频参数与首帧时间戳不同的 TCP 流，或加 `-e mode tv` 检查实际 Activity 待机页切换、同一条 TCP 连接的 1920×1080 → 540×1080 → 1920×1080 切换、141 帧解码输出、SurfaceView 彩条及移动色块的像素和断开恢复。后两项仅通过调试包构建的测试入口运行，不包含 iPhone 真机协商。测试素材不进入家庭版 APK。
- 在专用模拟器打开应用，运行 `python3 tools/multi_client.py <模拟器序列号>` 检查并行查询、初步配对、会话互斥及断开交接。使用空媒体列表的测试会话，不模拟真实手机完整协商。
- 模拟器前台打开应用后，运行 `python3 tools/discovery.py <模拟器序列号>` 检查本机 SSDP 和 mDNS 查询。运行 `python3 tools/smoke.py <模拟器序列号> <测试片路径>` 测试镜像参数、媒体播放、遥控暂停、跳转、恢复与断开。使用 20 秒以上、元数据位于文件开头的 MP4，测试服务器仅绑定本机回环地址。
- 本机测试环境是 Android 15 ARM64 模拟器。已验证本机协议请求、合成片解码和 1080p 媒体播放。模拟器测试不覆盖家庭路由器跨设备组播、苹果真机握手、AAC-ELD 实际声音与同步、索尼固件和 32 位真机运行。

## 第三方代码

- [UxPlay](https://github.com/FDH2/UxPlay/tree/248d3c270addc999dca151b765c7ba4868627d46) 的接收库位于 vendor/uxplay，包含 llhttp 与 playfair 等依赖。Android 适配修改了 mDNS 主机名、设备标识、镜像连接状态回调、视频参数保留、旋转声明、重复尺寸通知、短包处理与线程退出时的回收逻辑，JNI 入口在 app/src/main/cpp/bridge.c。未使用桌面渲染器。
- [libplist](https://github.com/libimobiledevice/libplist/tree/978fe4205bd4380da2d2aa1ab7a766edfddd0f82) 的 C 源码和 libcnary 位于 vendor/plist。
- [OpenSSL 3.5.10](https://github.com/openssl/openssl/tree/938b2b47eb2a7c2d12fd0f23aa14b560249883ca) 由 tools/crypto.sh 下载并校验提交，按两种 ABI 构建静态 libcrypto。
- 播放使用 AndroidX Media3 1.9.2。原生组件许可证随包存放在 assets/licenses。依赖版本和来源见 [notices](notices/)。

## 许可

Copyright © 2026 BondCast contributors

BondCast 整体按 [GNU GPL 第 3 版](COPYING)（GPL-3.0-only）发布。可依照该许可使用、修改和再分发。在适用法律允许的范围内，本程序不提供任何担保。各第三方组件保留原有许可、版权和免责声明。详见 [修改记录](CHANGES.md) 和 [组件声明](app/src/main/assets/licenses/components.txt)。

本项目为独立实现，未获苹果或索尼官方认证。关于第三方 FairPlay 相关库的法律不确定性，请阅读 [UxPlay 上游声明](notices/UxPlay-credits.md)。
