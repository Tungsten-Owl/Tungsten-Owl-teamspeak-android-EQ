# teamspeak-android-EQ

**TeamSpeak 3 原生 Android 客户端 · 语音 EQ / AI 降噪 / 熄屏后台保活**

[![license](https://img.shields.io/badge/license-AGPL--3.0--only-0f766e?style=flat-square)](./LICENSE)
![platform](https://img.shields.io/badge/platform-Android%208.0%2B-3ddc84?style=flat-square)
![version](https://img.shields.io/badge/version-1.5.1051-blue?style=flat-square)

Java 直连 TS3 服务器（UDP 9987），走完整 `Init1 → clientinitiv → initivexpand2 → clientek → clientinit` 握手，不经过 WebSpeak 网关、WebSocket 或 HTTP。无 AndroidX，`minSdk 26` / `targetSdk 35`。

本仓库当前只保留主项目 [`android-ts3/`](./android-ts3/README.md)。

## 这一版做了什么

| 改动 | 要点 |
| --- | --- |
| **云端编译** | 本机不需要 JDK / Android SDK；`tools/cloud_build.py` 打包源码 → SSH 上传 → 远端 Gradle → 回传 APK |
| **版本号自增** | `version.properties` 每次 `assemble` +1；云端构建会把远端号回写本地，避免每次都产出同一个版本 |
| **熄屏 / 后台保活** | 前台服务 + 熄屏 `PARTIAL_WAKE_LOCK` + Wi-Fi 锁 + 电池优化豁免；重连上限 10 → 60 次 |
| **头像修复** | TS6 头像在 myTeamSpeak 云（`client_myteamspeak_avatar`），TS3 老客户端走频道 0 文件区兜底；此前只有一个成员能显示照片 |
| **头像上传** | 成员页点自己或设置里的「更换头像」：选图后自动裁到 256px、压到 200KB 内，走 `ftinitupload` + `clientupdate client_flag_avatar`；首字头像忽略 `[Android]` 标识 |
| **DeepFilterNet3 可用** | `dfn/` Rust 源码接入 Gradle，构建时用 NDK 交叉编译 `libts3dfn.so`；此前从未编译，设置里一直显示「当前设备不支持」 |
| **屏幕标志修正** | 房间不再无条件持有 `FLAG_KEEP_SCREEN_ON`，否则按电源键后屏幕约 200ms 自动重亮，保活根本走不到 |

当前版本 **1.5.1051**，产物 `android-ts3/dist/cloud/TS3Mobile-1.5.1051-debug.apk`（约 89 MB，含 DFN 与 16 KB 对齐的 ONNX Runtime）。

## 快速开始

本机只需 Python 3 与编译机连接信息 `ServerConnet.txt`（放在仓库根目录或其上级目录，含 `user@host -p port` 与密码，**不入库**）。

```bash
cd android-ts3
python tools/cloud_build.py                              # :app:assembleDebug
python tools/cloud_build.py --tasks :app:assembleRelease  # 指定任务
python tools/cloud_build.py --env KEY=VALUE --skip-upload # 复用远端源码包
```

产物落在 `android-ts3/dist/cloud/TS3Mobile-1.5.<build>-debug.apk`。编译机已预装 JDK 21、SDK platform 37 / build-tools 37.0.0 / NDK 30.0.16248370、CMake 3.22.1、Gradle 9.8.0 与 Rust（含 `aarch64-linux-android` target）。

真机安装与验证（无线 adb 设备 `10.10.50.101:5555`）：

```bash
tools/dev_adb.sh install -r dist/cloud/TS3Mobile-1.5.1051-debug.apk
tools/dev_enter_room.sh --hold     # 冷启动 → 进房间 → 切后台 → 打印唤醒锁与服务状态
tools/dev_adb.sh shot C:/tmp/s.png  # 一步截图拉取
```

完整构建、实现与排坑说明见 [`android-ts3/README.md`](./android-ts3/README.md)。

## 能力速查

| 类别 | 内容 |
| --- | --- |
| 连接 | TS3 身份（安全等级 8）生成 / 导入导出、服务器密码、默认频道、权限密钥、可选 UDP-over-TCP relay |
| 语音 | 48 kHz `AudioRecord` → 降噪 / 三段 EQ → Concentus Opus → ts3j；下行自适应抖动缓冲 + FEC + 丢包隐藏 |
| 降噪 | RNNoise 0.2（C/JNI，内置权重）、DeepFilterNet3（Rust）、lightweight-denoise-48k（ONNX，权重随仓库）、DFSMN（权重需自备）；默认关闭，单一主开关 |
| 界面 | 战术控制台主题（近黑底 + 荧光酸绿、等宽遥测条、编号频道表、底部四页导航 + 麦克风 FAB）、频道树、成员与头像、频道 / 服务器 / 私聊、事件日志、中英文切换、进出提示音 |
| 说话指示 | 谁在说话一目了然：头像绿色光环 + 昵称变绿 + 「说话中」徽章 + 频道行绿点；本地解码音频能量 + 服务器 `client_flag_talking` 双源判定，自己的麦克风同样参与 |
| 后台 | 常驻通知（静音 / 断开）、熄屏不断线、网络切换即重试、后台重连自动重建采集与播放 |
| 音频路由 | 蓝牙耳机通话（SCO）/ 媒体（A2DP·LE）双通道，输出与麦克风可分开选择；说话走 SCO，听歌走 A2DP |

## 验证状态

真机 SM-F7310 / Android 14，连一台可达的 TS3 服务器：

- 云端构建 `BUILD SUCCESSFUL`，`dumpsys package` 核对 `versionName=1.5.1036`、5 项新权限与服务注册齐全。
- 三名成员头像全部加载成功（logcat 三条 `avatar ready`）。
- DeepFilterNet3 在设置中可选，开麦后 `Ts3Dfn: DeepFilterNet3 active (atten 30.0 dB)`。
- 深度 Doze 保持 90 秒：前台服务存活、无重连记录、回前台房间数据完好。
- **未做**：真实电源键熄屏的听感测试 —— 测试机全程接了 HDMI 外接屏，系统持有带 `ACQUIRE_CAUSES_WAKEUP` 的 `mHDMIWakeLock`，杀掉应用后屏幕仍会立刻点亮，物理熄屏无法在这台设备上进行。

## 已知限制

- 仅在 Android 14 一台设备上验证；其它厂商 ROM 的麦克风、扬声器路由与权限流程未测，TeamSpeak 6 完整互通未测。
- 文件区头像需要 `b_filetransfer_download` 权限与可达的文件传输端口（通常 TCP 30033）；myTeamSpeak 头像取自 `storage.googleapis.com`，部分网络访问慢或不可达时会退回首字母头像。
- 构建产物与预编译 `.so` 由 `.gitignore` 排除，首次构建需由 NDK / Rust 现场编译。`DFSMN.onnx` 等额外权重请按 [模型说明](./android-ts3/app/src/main/assets/models/README.md) 自行放置。
- 仍缺屏幕共享、whisper、完整文件浏览器等；Opus 使用纯 Java Concentus，低端机 CPU 开销高于 native libopus。

## 鸣谢

名单完整沿用客户端「关于」页：感谢协助人员 [lishang999](https://github.com/lishang999)、[herontirel](https://github.com/herontirel)、[Tungsten-Owl](https://github.com/Tungsten-Owl)、[hyb-oyqq](https://github.com/hyb-oyqq)；特别鸣谢 [space.bilibili.com/38556474](https://space.bilibili.com/38556474)、[space.bilibili.com/38958171](https://space.bilibili.com/38958171)；项目鸣谢 [HoneyBBQ/teamspeak-js](https://github.com/HoneyBBQ/teamspeak-js)、[EchoSixHIYA/WebSpeak-client-for-TeamSpeak](https://github.com/EchoSixHIYA/WebSpeak-client-for-TeamSpeak)。

上游组件：vendored [ts3j](./android-ts3/ts3j/UPSTREAM-README.md)、[xiph/rnnoise](https://github.com/xiph/rnnoise)、Concentus Opus、[DeepFilterNet](https://github.com/Rikorose/DeepFilterNet)、[a2heng/lightweight-denoise-48k](https://github.com/a2heng/lightweight-denoise-48k)、[DakeQQ/Audio-Denoiser-ONNX](https://github.com/DakeQQ/Audio-Denoiser-ONNX)、ONNX Runtime，各组件遵循其原始许可证。

## 声明

本软件基于 [WebSpeak](https://github.com/EchoSixHIYA/WebSpeak-client-for-TeamSpeak) 项目的代码修改而来，仓库与部分设计同源；本客户端是原生 Android 实现，直连 TeamSpeak 服务器。**未获得 TeamSpeak 官方授权，亦未获 WebSpeak 授权**；与原项目及其作者没有隶属或代理关系，也不代表原项目立场。需要官方支持时，请使用原项目发布的版本。许可证见 [LICENSE](./LICENSE)。
