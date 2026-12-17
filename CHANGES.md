# BondCast 修改记录

## 0.1.7 · 2026-12-17

- 标准版默认请求 2K（2560×1440）、60 帧/秒，支持 1080p、2K 和 4K，以及 30、60 和 120 帧/秒。4K 和 120 帧为实验档。2K 和 4K 增加 H.265 镜像支持。
- 在待机页切换分辨率、帧率或连接模式时自动保存，下次打开按上次选择启动。覆盖安装保留已有画质设置。「关于」页显示当前配置，标准版镜像时按确定可查看输入和解码帧率及系统刷新率。
- 分开处理镜像音频和视频，按播放进度安排画面，缓解短暂的音画卡顿。
- Android 5 兼容版默认 720p，支持切换到 1080p，固定请求 30 帧/秒。

## 0.1.7-rc3 · 高帧率测试版 · 2026-12-17

- 标准版待机时按上键在 60、120（实验）、30 帧/秒之间循环选择。首次安装默认 1080p、60 帧/秒，升级保留原有选择。Android 5 兼容版仍请求 30 帧/秒。
- 选择 120 帧后，镜像接收端向发送设备声明 120 帧上限及 120 Hz 虚拟显示时序。镜像期间向 Android 请求高刷新率，结束后撤回。实际效果取决于发送设备、视频内容、网络和电视。
- 镜像时按确定键查看输入尺寸、最近一秒的输入和解码帧数，以及系统报告的显示刷新率。

## 0.1.7-rc2 · 镜像画质测试版 · 2026-12-17

- 标准版默认请求 1080p、60 帧/秒。待机页按上键切换 30 或 60 帧/秒，下键循环切换 1080p、1440p、4K。自动保存选择，重新发起镜像生效。
- 1440p 和 4K 为实验档，新增 H.265 镜像接收和解码。镜像时按确定键查看输入尺寸和最近一秒收到的帧数。发送端可能降低分辨率或帧率。
- Android 5 兼容版保留上下键切换 1080p 和 720p、固定请求 30 帧/秒的设置。

## 0.1.7-rc1 · 镜像播放测试版 · 2026-12-17

- 标准版和 Android 5 兼容版单独处理镜像音频。视频解码等待时声音可以继续播放，音频输出一时写不完时保留剩余数据并补写。
- 有声镜像启动或长时间静音后恢复时预留约 150 毫秒的音频，按播放进度安排画面，减少短时网络抖动引起的音画停顿。操作反馈可能略有延迟。
- Android 5 兼容版仍在首帧输出后启动音频。DLNA 播放逻辑不变。

## 0.1.6 · 2026-12-14

- 标准版和 Android 5 兼容版统一调整 AirPlay 旋转声明，让发送端处理画面方向。升级后请停止镜像并重新连接。
- 镜像时按确定键可查看输入尺寸。Android 5 兼容版使用独立镜像进程，默认 720p，支持在待机页切换到 1080p 并记住选择。

## 0.1.6-rc3 · 标准版与 Android 5 兼容版测试包 · 2026-12-14

- 修正 AirPlay 的旋转能力声明，避免 iPad 横竖屏切换后电视上的桌面侧转 90°。发送端负责画面方向，电视按收到的宽高等比居中显示。升级后请停止旧镜像再重新连接。

## 0.1.6-rc2 · Android 5 兼容版测试包 · 2026-12-13

- 待机时按遥控器上键选择 1080p，下键选择 720p。默认 720p，选择会保留到下次启动。更改后需要重新发起镜像。
- 镜像播放时按确定键显示实际收到的视频尺寸。两档共用独立镜像进程和首帧保护，解码失败时可按下键退回 720p。

## 0.1.6-rc1 · Android 5 兼容版测试包 · 2026-12-13

- 屏幕镜像请求 1280×720、30 帧，降低首帧的输入缓冲需求，画面输出后才启动音频解码。
- 兼容版把镜像接收和解码放到独立进程。镜像服务中断时主界面显示 A7 和最后阶段，按确定可重新启动接收服务。标准版继续使用原来的进程和 1080p 镜像设置。
- 修改 UxPlay 的 `vendor/uxplay/lib/raop_rtp_mirror.c`，视频帧内存分配失败时结束当前流，释放资源。处理系统解码器释放时报出的异常。

## 0.1.5 · 2026-12-13

- 标准版最低系统从 Android 8.0 调整到 6.0。另为 Android 5.0 和 5.1 提供使用 Media3 1.8.1 的兼容版。两版沿用公开版包名和签名，保留两种 ARM 架构，安装时解压所需的原生库。
- 调整旧系统的网络选择、组播锁、音频输出、订阅清理和离线许可排版。有线电视可在没有 Wi-Fi 服务时启动。
- 以 API 21 重新构建 OpenSSL。修改 UxPlay 的 `vendor/uxplay/lib/mdnsd/mdnsd.c`，只在 Android 7.0 及以上调用 IPv6 网卡枚举接口，旧系统使用 IPv4 发现。

## 0.1.4 · 2026-12-12

增加关于与开源许可页面、离线许可文本阅读、组件声明、待机页入口和遥控器导航。首次使用独立发布签名。源代码归档附带运行时库源码，版本及校验值见 notices/source-archives.txt。

## 0.1.0 至 0.1.3

2026 年 12 月 11 日至 12 日，BondCast 项目在 UxPlay 的基础上制作 Android TV 版接收端，新增 Android 生命周期管理、JNI 桥接、MediaCodec 解码、遥控界面和 DLNA 接收。修改涉及服务发现、设备标识、连接释放、并行查询、待机状态、码流处理及横竖屏切换。

下列移入工程的文件与 README 所列的上游提交有差异。保留其上游声明。

- `vendor/uxplay/lib/dnssd.c`
- `vendor/uxplay/lib/dnssd.h`
- `vendor/uxplay/lib/httpd.c`
- `vendor/uxplay/lib/mdnsd/dnssd_mdnsd.c`
- `vendor/uxplay/lib/mdnsd/mdnsd.c`
- `vendor/uxplay/lib/mdnsd/mdnsd.h`
- `vendor/uxplay/lib/mirror_buffer.c`
- `vendor/uxplay/lib/raop.c`
- `vendor/uxplay/lib/raop.h`
- `vendor/uxplay/lib/raop_handlers.h`
- `vendor/uxplay/lib/raop_ntp.c`
- `vendor/uxplay/lib/raop_rtp.c`
- `vendor/uxplay/lib/raop_rtp_mirror.c`

## 组件及附带材料

- UxPlay 接收代码在 vendor/uxplay，其许可及 Playfair 的 GPLv3、llhttp 的 MIT 等原始声明保留于相应子目录。参见 notices/UxPlay-credits.md。
- libplist 及 libcnary 来自 README 指明的提交，见 vendor/plist 内的版权声明、COPYING 和 COPYING.LESSER。
- 静态链接使用的 OpenSSL 3.5.10 源码归档来自提交 938b2b47eb2a7c2d12fd0f23aa14b560249883ca。使用 git archive 导出，保留上游 LICENSE.txt 和 AUTHORS.md。
- Gradle 8.13 Wrapper 随项目提供，其发行版许可和说明置于 notices。Gradle 运行时依赖树见 notices/release-dependencies.txt。此清单不能替代各个组件应提供的声明及源码。
- 完整源码包另附构建脚本 tools/crypto-bundled.sh，可使用随附的 OpenSSL 归档，未改动原工程的 tools/crypto.sh。
