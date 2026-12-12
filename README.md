# 局域屏 · LanScreen

在同一个 Wi-Fi 下，用一台安卓手机查看或操作另一台安卓手机。普通模式无需电脑、Root、ADB 或云端账号，支持 Android 9 及以上。

**[下载 Android 通用 APK](https://github.com/ghhhhughg638/LanScreen/releases/latest/download/LanScreen-1.2.1.apk)** · [版本记录与校验文件](https://github.com/ghhhhughg638/LanScreen/releases) · [反馈问题](https://github.com/ghhhhughg638/LanScreen/issues)

| 发现附近设备 | 等待对方连接 | 查看与操作 |
|:---:|:---:|:---:|
| ![附近设备](docs/discover.png) | ![共享屏幕](docs/sharing.png) | ![投屏界面](docs/mirror12.png) |

截图来自 Android 9 模拟器上的 v1.2 测试。右图使用测试发送端回放已采集的画面。

## 第一次连接

1. 两台手机安装同一个 APK，连接同一个可信 Wi-Fi。
2. 在被控手机点 **共享屏幕**，保持该页面打开。仅观看无需开启无障碍服务。需要触控时，先在系统无障碍设置中开启 **局域屏 · 触摸协助**，再返回共享页。
3. 在主控手机点 **控制设备**，选中另一台手机。若两台手机型号相同，可对照设备名末尾的数字。
4. 核对两边显示的字符。只在字符一致、认识对方且确实发起过请求时，选择 **仅观看** 或 **允许操作**，再确认系统录屏授权。
5. 主控手机点 **断开**，或在被控手机的应用、通知中停止共享。被控端锁屏也会结束共享。

如果找不到设备，请检查访客 Wi-Fi、路由器客户端隔离和多播限制。部分系统会限制侧载应用开启无障碍服务，仅观看仍可使用。

## 选择连接方式

| | 普通模式 | ADB 专业模式 |
|---|---|---|
| 被控端 | 安装局域屏，Android 9+ | 系统支持无线调试扫码，通常为 Android 11+ |
| 连接 | 局域网自动发现，双方核对 | 在主控端打开 ADB 扫码，用被控端无线调试中的扫码器扫描 |
| 适用场景 | 日常协助、演示、仅观看 | 需要 scrcpy 输入方式或音频时 |

普通模式使用 DNS-SD、TLS、MediaProjection 和 H.264，目标为 30 FPS、最长边 1280 像素。仅传视频，支持点击、长按、单指滑动、返回和主页。手势在抬手后发送，暂不支持连续多指操作。受系统保护的窗口可能显示黑屏。

## 权限与隐私

- 普通模式每次连接单独授权。共享整个屏幕可能暴露通知、验证码或其他敏感信息，请在打开敏感页面前停止共享。
- 触摸协助只用于用户允许的控制会话，未申请读取窗口内容。结束后可以在系统设置中关闭服务。
- 通知用于显示正在共享的状态和停止入口。局域网发现会向同一网络广播设备型号和临时识别号。
- 使用 ADB 时只为自己的设备配对。删除本地记录不会撤销被控端的授权，请在被控端取消配对或关闭无线调试。

## 从源码构建

当前使用 Windows PowerShell、Python 3、JDK 21+ 和 Android SDK。设置 JAVA_HOME 和 ANDROID_HOME，安装 Android SDK Platform 37.0 与 Build Tools 36.0.0。进入仓库根目录运行

```powershell
python fetch.py
python build.py
```

首次运行需要联网获取依赖，下载内容按 [SHA-256 清单](checksums.txt) 校验。构建结果为 `LanScreen.apk`。默认在 `localbuild/dev.jks` 生成本地开发密钥，自行构建的签名与发布版不同。请勿提交密钥。

## 测试范围

v1.2 在 Android 9 模拟器上分端验证了局域网发现、授权与拒绝、视频采集和解码、手势回传、主页操作与断开停止。v1.2.1 清理发布资源并更新版本与构建脚本。尚未完成两台实体手机之间的端到端测试。反馈时请说明两端型号、安卓版本、连接模式和复现步骤，勿上传配对码、密钥或私人屏幕内容。

## 来源与许可

本项目基于 [Ghostpanter/scrcpy-android](https://github.com/Ghostpanter/scrcpy-android/tree/v0.5.19-ghostpanter) 改编，增加普通模式、中文连接界面与旧版安卓兼容处理。专业模式使用 [scrcpy-server 4.1](https://github.com/Genymobile/scrcpy/releases/tag/v4.1) 和 [libadb-android](https://github.com/MuntashirAkon/libadb-android)。本项目与上述项目独立维护。

项目代码采用 [Apache-2.0](LICENSE)。各组件保留各自许可，详见 [第三方声明](app/src/main/assets/THIRD_PARTY_NOTICES) 和 [依赖许可](vendor/libadb-android/LICENSES)。替换兼容的 SPAKE2 库后，更新本地校验清单并重新构建即可。
