# BondCast

Android TV 局域网投屏接收端。只需在电视安装，支持 iPhone、iPad、Mac 的实验性屏幕镜像和安卓视频应用的 DLNA 投屏。标准版通常默认请求 2K（2560×1440）、60 帧/秒，索尼 BRAVIA_ATV3_4K_CN 的 Android 9 固件默认 1080p、30 帧/秒。Android 5 兼容版默认 720p、30 帧/秒。安装包同时包含 ARM 32 位和 64 位库。

**v1.0.0 下载**　[GitHub 发行页](https://github.com/tlpower/BondCast/releases/tag/v1.0.0) · [Gitee 发行页](https://gitee.com/tlpower/bond-cast/releases/tag/v1.0.0) · [完整源码与依赖](https://github.com/tlpower/BondCast/releases/download/v1.0.0/BondCast-1.0.0-source.zip)

[1.0.0 更新说明](docs/release-1.0.0.md)　镜像和 DLNA 播放时的留边改为纯黑色。缩短镜像音频丢包等待，改善视频积压后的追帧。持续晚到的画面仍可能与声音不同步。

**只在可信网络使用。** 没有账户、广告、云端中转或后台常驻。未设置投屏密码，同一局域网内的其他设备也可发起投屏。

![BondCast 待机页](docs/home.png)

## 安装与使用

请按电视的 Android 系统版本选包。厂商界面版本号与 Android 版本号可能不同。

| 电视系统 | 安装包 | 下载 |
| --- | --- | --- |
| Android 6.0 及以上（API 23+） | 标准版 `BondCast-1.0.0.apk` | [GitHub](https://github.com/tlpower/BondCast/releases/download/v1.0.0/BondCast-1.0.0.apk) · [Gitee](https://gitee.com/tlpower/bond-cast/releases/download/v1.0.0/BondCast-1.0.0.apk) |
| Android 5.0 / 5.1（API 21 / 22） | 兼容版 `BondCast-1.0.0-android5.apk` | [GitHub](https://github.com/tlpower/BondCast/releases/download/v1.0.0/BondCast-1.0.0-android5.apk) · [Gitee](https://gitee.com/tlpower/bond-cast/releases/download/v1.0.0/BondCast-1.0.0-android5.apk) |
| Android 4.x 及以下 | 暂不支持 | — |

Android 5 兼容版的有声视频和部分镜像内容可能无法播放，详见[测试范围](#016-测试范围)。

1. 用 U 盘或电视文件管理器打开选好的 APK。若已授权 ADB，可执行 `adb -s <电视序列号> install -r <APK路径>`。
2. 打开 BondCast，保持应用在前台。手机或电脑与电视接入同一个局域网，电视可以使用网线。
3. 在手机或电脑选择 BondCast。若设备列表里没有它，检查电视左下角的网络地址和右上角的服务状态。

v0.1.4 为首个公开签名版本。旧家庭测试版与公开版签名不同，不能直接互相覆盖。需要保留数据时，使用和旧版相同签名的升级包。卸载会清除应用数据。

### 提示「解析错误」或「未安装应用」

先核对系统版本、剩余空间、是否装过旧版，再用随包的 `SHA256SUMS` 校验文件。安装器只显示通用提示时，可在已连接并授权的电视上运行以下命令。最后一条会尝试安装并报告具体错误。反馈时只需提供系统版本、CPU 架构和错误码，隐去设备序列号。

```sh
adb -s <电视序列号> shell getprop ro.build.version.sdk
adb -s <电视序列号> shell getprop ro.product.cpu.abilist
adb -s <电视序列号> shell pm path home.bondcast
adb -s <电视序列号> install -r <APK路径>
```

| 安装错误 | 处理方式 |
| --- | --- |
| `INSTALL_FAILED_OLDER_SDK` | 系统低于安装包的最低要求，按上表重新选包 |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 若提示签名不同，换用和旧版同一签名的安装包 |
| `INSTALL_FAILED_INSUFFICIENT_STORAGE` | 清理电视内部存储后重试 |
| `INSTALL_FAILED_NO_MATCHING_ABIS` | 检查系统是否支持 `armeabi-v7a` 或 `arm64-v8a` |
| `INSTALL_FAILED_USER_RESTRICTED` | 确认该来源是否获准安装，以及设备是否受管理策略限制 |

## 第一次试投

- **iPhone / iPad / Mac**　在控制中心点「屏幕镜像」，选择 BondCast。建议先投桌面，旋转手机，再播放一段自己拍的有声短片，确认方向、画面和声音。实际画质和帧率取决于发送设备、内容、电视解码能力和网络。苹果镜像属于实验功能，未验证具体 iOS 和 macOS 版本，不支持单独的 AirPlay 音乐接收、DRM 解密或完整 AirPlay 2 功能。
- **安卓手机或其他设备**　在支持 DLNA 的视频 App 内点击「投屏」或 TV 图标，选择 BondCast。播放器支持可直接访问的 HTTP(S) MP4、HLS 等媒体。电视自行拉取视频，播放互联网内容需要联网。受限链接、登录凭证、应用白名单或 DRM 可能导致看不到设备、黑屏或无法播放。没有实现安卓系统级整屏镜像、Miracast 或 Chromecast。
- **电视遥控器**　待机页按确定刷新接收服务，镜像时按确定查看输入尺寸。DLNA 播放时按确定暂停或继续，左右键快退或快进 10 秒。播放或镜像时按返回断开，在待机页再按返回退出。切到电视主界面也会停止接收。

### 标准版 1.0.0 的镜像画质

没有保存过画质时，索尼 `BRAVIA_ATV3_4K_CN` 的 Android 9 固件默认请求 **1080p、30 帧/秒**，其他设备默认请求 **2K（2560×1440）、60 帧/秒**。覆盖升级会保留已保存的分辨率和帧率。请停止镜像，等电视显示「等待投屏」后操作遥控器。选择会自动保存，重新发起镜像后生效。按左键可在「关于」页查看当前设置。

- **上键**按 60 → 120（实验）→ 30 → 60 帧/秒循环切换。**下键**按 2K（1440p）→ 4K（2160p，实验）→ 1080p → 2K 循环切换。两项可独立设置。
- 选择 120 帧后，接收端会声明 120 帧上限并在镜像时向 Android 请求高刷新率。手机仍可降低发送帧率，系统也可能保持原来的刷新率。应用不做插帧。
- 连续滚动手机页面几秒，按电视遥控器**确定键**查看输入尺寸、最近一秒的输入和解码帧数，以及系统报告的刷新率。解码统计包含追帧时跳过显示的画面，最终显示帧数还受系统调度和屏幕刷新率影响。对比各档时请使用同一段动态内容，静止画面可能只有几帧。
- 2K 和 4K 会额外声明 H.265（HEVC）支持，保留 H.264 接收。建议使用有线网络。若卡顿，先试 30 帧。若电视解码失败，按下键退回 1080p 再重新连接。切换设置不影响 DLNA。

### 镜像方向和 Android 5 分辨率

升级后先停止旧镜像，再重新选择 BondCast，让发送端重新读取旋转设置。用 iPad 桌面测试时，分别向左、向右转为横屏，再转回竖屏。电视上的状态栏应始终在上方，Dock 应始终在下方。若仍侧转，停止镜像后可在待机页按右键，选择 BondCast TV 重试。

Android 5 兼容版默认 720p。在电视待机页按遥控器**上键选择 1080p**，**下键选择 720p**。应用会记住选择。两档都请求每秒 30 帧。切换前先停止镜像，等电视显示「等待投屏」后再连接。若出现 A6 或 A7，可切回 720p 重试。DLNA 播放不受此设置影响。

## 关于与开源许可

在待机页按遥控器 **左键**，用上下键选择组件或协议，按确定键阅读。阅读时用上下键翻页，返回键回到目录，再按一次关闭。所有许可文本均可离线查阅。

![关于与开源许可](docs/about.png)

## 连接诊断

若 iPhone 能看到 BondCast 却一直显示「正在连接」，先停止其他手机的镜像，再在电视待机页按遥控器**右方向键**。等屏幕显示 **BondCast TV**，在 iPhone 上重新打开屏幕镜像列表并选择这个新名字。兼容模式使用独立的接收标识，只通过 IPv4 广播镜像服务。DLNA 名称仍为 BondCast。再按右键可回到标准模式。两种模式都会自动保存，下次启动沿用上次的选择。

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
| A7 | 兼容版的镜像服务中断。记录括号中的阶段，停止发送端镜像，按电视遥控器确定键后重新连接 |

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

从旧工程升级时需要重新运行对应的 crypto 脚本，以便在 `.build/android-21/` 重建两种架构的 libcrypto。构建后会得到两个独立的未签名 APK。

- 标准版为 `app/build/outputs/apk/standard/release/app-standard-release-unsigned.apk`。
- Android 5 兼容版为 `app/build/outputs/apk/legacy/release/app-legacy-release-unsigned.apk`。

用 Android SDK 的 apksigner 和自己的证书签名。两个版本共用包名，需使用同一张证书才能相互覆盖。签名文件和密码不属于源码包。完整源码包包含工程、OpenSSL 源码和 `dependency-sources/` 下的运行时依赖源码。Gradle 仍需获取相应工具与构建依赖。

- `UpnpTest` 覆盖描述文件、SOAP 响应、链接转义、输入限制和时间转换。
- `./gradlew :app:assembleStandardDebug :app:assembleStandardDebugAndroidTest` 生成标准版调试 APK 与独立的测试 APK。将任务名中的 `Standard` 替换为 `Legacy` 可测试 Android 5 兼容版。安装这两个包后执行 `adb -s <模拟器序列号> shell am instrument -w home.bondcast.test/home.bondcast.test.DecoderProbe`，用合成的 H.264 和 AAC-LC 片段检查镜像解码与视频帧输出。在 `-w` 后加 `-e mode noStart` 测试缺少启动通知，或加 `-e mode wire` 测试视频参数与首帧时间戳不同的 TCP 流，或在 Android 7.0 以上加 `-e mode tv` 检查实际 Activity 待机页切换、同一条 TCP 连接的 1920×1080 → 540×1080 → 1920×1080 切换、141 帧解码输出、SurfaceView 彩条及移动色块的像素和断开恢复。后两项仅通过调试包构建的测试入口运行，不包含 iPhone 真机协商。测试素材不进入发行版 APK。
- 在专用模拟器打开应用，运行 `python3 tools/multi_client.py <模拟器序列号>` 检查并行查询、初步配对、会话互斥及断开交接。使用空媒体列表的测试会话，不模拟真实手机完整协商。
- 在带有 `toybox nc` 的模拟器前台打开应用后，运行 `python3 tools/discovery.py <模拟器序列号>` 检查本机 SSDP 和 mDNS 查询。运行 `python3 tools/smoke.py <模拟器序列号> <测试片路径>` 测试镜像参数、媒体播放、遥控暂停、跳转、恢复与断开。使用 20 秒以上、元数据位于文件开头的 MP4，测试服务器仅绑定本机回环地址。

### 1.0.0 镜像排查

如果镜像画面落后于声音，先用同一段视频比较手机本地播放和屏幕镜像，再比较 1080p、30 帧与原画质。更改画质后要重新连接。

有声镜像播放几秒后按确定键。「最晚」显示上一个统计周期（约 3 秒）里，解码输出相对音频播放时钟的最大迟到时间。0 ms 表示有时间基准的帧均按时或提前就绪。没有可用的音频时钟时不显示该项。它无法测出片源本身的配音偏差或电视面板、音响的额外延迟。

使用 `adb -s <电视序列号> logcat -s BondCast BondCast.Native` 查看以下指标。请结合连续几个周期判断，静止画面和启动阶段可能有较长的间隔。

| 日志字段 | 含义 |
| --- | --- |
| `gapMs`、`queueMs` | 两次视频接收回调之间的最大间隔，以及视频进入回调后到解码线程开始处理的最长等待。接收线程也可能因队列满而阻塞 |
| `inputLateMs`、`outputLateMs` | 视频在接收和解码输出时相对音频时钟的最大迟到毫秒数。两项独立取最大值，可能对应不同帧。`null` 表示缺少有效时间基准 |
| `skipped` | 本周期追赶时跳过显示的已解码帧数 |
| `RTP audio gaps`、`audioDrops`、`underruns` | 原生层跳过的缺包数（在 1、2、4、8 等累计值时记录）、音频接收队列丢包数和当前音轨缓冲耗尽次数 |

标准版调试包的 `DecoderProbe` 增加 `-e mode loss` 和 `-e mode sync`。前者验证丢包、重传及序号回绕。后者在 Android 7 及以上模拟视频停收 1.5 秒、音频继续播放，再分批补发视频，对照系统渲染回调与音频时钟。`tv` 模式增加了上下及左右留边的合成屏幕像素检查。

### 0.1.7 设置与高帧率测试

- 在专用模拟器安装标准版，确认待机页显示 2K、60 帧/秒。用上下键更改画质，用右键切换发现模式。退出重开后核对待机页、设备名和镜像服务 `/info` 的分辨率及帧率。覆盖安装时保留数据，确认旧设置仍生效。
- 标准版调试包的 DecoderProbe 支持 `-e mode fps120`，通过回环镜像连接在两秒内发送 240 个 1080p H.264 视频帧，检查输入和解码速率、输出总帧数与首帧。用 `-e mode fps` 对比 60 帧档。该测试使用合成输入，苹果设备发送帧率和电视实际显示效果需在真机验证。

### 0.1.7-rc2 测试范围

- 标准版调试包的 DecoderProbe 新增三种模式。用 `-e mode fps` 以 60 帧/秒发送 120 个 1080p H.264 视频帧并检查输入速率和解码输出。用 `-e mode qhd` 和 `-e mode uhd` 通过回环镜像通道分别发送 1440p 和 2160p 的 H.265 测试片，每片 6 帧，检查尺寸、首帧及输出帧数。
- 以上短片在 Android 15 ARM64 模拟器通过。未覆盖苹果设备真机协商、电视实际显示刷新率或 4K 持续播放性能。

### 0.1.6 测试范围

- 已核对两种发现模式与两档分辨率的 AirPlay、RAOP 发现记录和 `/info` 参数，均关闭接收端旋转声明。合成视频经原生接收代码处理后，用 FFmpeg 解码的横屏、竖屏、横屏三段共 141 帧与原片逐帧一致。此次测试未覆盖 Android 电视解码显示和 iPad 真机协商。
- Android 5 兼容版在 rc2 阶段使用 Android 5.0.2 ARM64 模拟器验证了从 rc1 覆盖升级、重启保留设置、两档镜像协商，以及解码失败后切回 720p 重连。720p 和 1080p 的 H.264 Baseline 测试片均输出 30 帧。该模拟器仍无法播放 High Profile 测试片。兼容版 `DecoderProbe` 可用 `-e mode wire` 和 `-e mode fullHd` 分别复测两档，`high` 模式保留 1080p High Profile 诊断样本。
- Android 5 设备的音频与解码能力依机型而异，旧版测试中遇到的部分有声视频停在首帧的问题尚未确认解决。

### 0.1.5 测试范围

- Android 5.0.2 ARM64 模拟器拒绝安装 0.1.4，返回 `INSTALL_FAILED_OLDER_SDK`。兼容版可安装、启动两个接收服务并打开许可页。无声 H.264 测试片可通过 DLNA 播放、暂停和跳转。带音轨的测试片停在首帧，模拟器的 H.264 解码器也未能解码镜像测试用的 High Profile 样片。
- Android 10 ARM64 模拟器上，标准版通过全新安装、从公开版 0.1.4 覆盖升级、本机设备发现、DLNA 播放和镜像首帧测试。镜像横竖屏切换测试首段输入 30 帧，仅输出 28 帧，未通过逐帧检查。
- 32 位和 64 位原生库均已对照各自最低 API 的 NDK 系统库核对必需符号。32 位 Android TV 6 模拟引擎在安装时退出，未取得安装结果。
- 两个版本均未在微鲸、索尼等厂商固件上实测。模拟器不覆盖家庭路由器跨设备组播、苹果真机握手、AAC-ELD 实际声音与同步。

## 第三方代码

- [UxPlay](https://github.com/FDH2/UxPlay/tree/248d3c270addc999dca151b765c7ba4868627d46) 的接收库位于 vendor/uxplay，包含 llhttp 与 playfair 等依赖。Android 适配修改了 mDNS 主机名、设备标识、镜像连接状态回调、视频参数保留、旋转声明、重复尺寸通知、短包处理、音频重传等待与线程退出时的回收逻辑，JNI 入口在 app/src/main/cpp/bridge.c。未使用桌面渲染器。
- [libplist](https://github.com/libimobiledevice/libplist/tree/978fe4205bd4380da2d2aa1ab7a766edfddd0f82) 的 C 源码和 libcnary 位于 vendor/plist。
- [OpenSSL 3.5.10](https://github.com/openssl/openssl/tree/938b2b47eb2a7c2d12fd0f23aa14b560249883ca) 由 tools/crypto.sh 下载并校验提交，按两种 ABI 构建静态 libcrypto。
- 标准版播放使用 AndroidX Media3 1.9.2，Android 5 兼容版使用 1.8.1。原生组件许可证随包存放在 assets/licenses。依赖版本和来源见 [notices](notices/)。

## 许可

Copyright © 2026 BondCast contributors

BondCast 整体按 [GNU GPL 第 3 版](COPYING)（GPL-3.0-only）发布。可依照该许可使用、修改和再分发。在适用法律允许的范围内，本程序不提供任何担保。各第三方组件保留原有许可、版权和免责声明。详见 [修改记录](CHANGES.md) 和 [组件声明](app/src/main/assets/licenses/components.txt)。

本项目为独立实现，未获苹果或索尼官方认证。关于第三方 FairPlay 相关库的法律不确定性，请阅读 [UxPlay 上游声明](notices/UxPlay-credits.md)。
