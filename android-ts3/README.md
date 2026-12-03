# ts3移动端 · 主项目说明

> 仓库入口见 [../README.md](../README.md)。本文是构建、实现要点与真机验证的速查。

Java 原生实现，直连 TeamSpeak 3 服务器（UDP 9987），完成 `Init1 → clientinitiv → initivexpand2 → clientek → clientinit` 握手后走标准命令协议；**无 WebSpeak 网关、WebSocket、join ticket 或 HTTP 层**。`minSdk 26` / `targetSdk 35` / 无 AndroidX。

## 目录

| 路径 | 内容 |
| --- | --- |
| `ts3j/` | vendored TS3 协议栈（Apache-2.0） |
| `core/` | 不依赖 Android 的会话 / 目录 / 身份 / Opus 语音引擎；`core/src/test/` 是连真服务器的 JVM 探针 |
| `app/` | Android UI、采集播放、`Ts3App` 装配、`jniLibs/` 与 RNNoise 的 C 源码 |
| `dfn/` | DeepFilterNet3 的 Rust cdylib（JNI + `deep-filter-rt`） |
| `relay/` | 可选 UDP-over-TCP 中继（[说明](relay/README.md)） |
| `tools/` | 云端编译与真机验证脚本 |
| `dist/cloud/` | 云端构建产物 APK |
| `app/src/main/assets/models/` | ONNX 权重与[模型说明](app/src/main/assets/models/README.md) |

## 构建

### 推荐：云端编译（本机无需 JDK / SDK）

连接信息由 `ServerConnet.txt` 提供（仓库根目录或其上级目录，`user@host -p port` + 密码，**不入库**）。

```bash
cd android-ts3
python tools/cloud_build.py                               # 默认 :app:assembleDebug
python tools/cloud_build.py --tasks :app:assembleRelease   # 指定任务
python tools/cloud_build.py --env KEY=VALUE --skip-upload  # 传环境变量 / 复用远端源码包
```

流程：打包 `android-ts3/`（排除 `.git`/`build`/`.gradle`/`dist`）→ SFTP 上传 → 远端 Gradle → APK 回传 `dist/cloud/TS3Mobile-1.5.<build>-debug.apk`。

编译机已预装：

| 组件 | 位置 / 说明 |
| --- | --- |
| JDK 21 | `/usr/lib/jvm/java-21-openjdk-amd64` |
| Android SDK | `/opt/android-sdk`：platform 37、build-tools 37.0.0、NDK 30.0.16248370、cmake 3.22.1 |
| Gradle 9.8.0 | `~/.gradle/wrapper/dists/gradle-9.8.0-bin`（国内镜像预置） |
| Rust | `~/.cargo/bin`，target `aarch64-linux-android`，crates 走 `rsproxy.cn` |

底层助手 `tools/cloud_ssh.py`：

```bash
python tools/cloud_ssh.py "uname -a"                       # 远端执行
python tools/cloud_ssh.py -f setup.sh                     # 本地脚本内容走 base64 传输
MSYS_NO_PATHCONV=1 python tools/cloud_ssh.py --put a.py /home/tungsten/a.py
MSYS_NO_PATHCONV=1 python tools/cloud_ssh.py --get /home/tungsten/x.log ./x.log
```

### 本地编译（备选）

需 JDK 21、SDK platform 37 / build-tools 37.0.0 / NDK 30.0.16248370 / CMake 3.22.1；要 DFN 还需 Rust toolchain。

```powershell
$env:JAVA_HOME    = 'C:\Tools\jdk-21'
$env:ANDROID_HOME = 'C:\Android\sdk'
.\gradlew.bat :app:assembleDebug
```

`.\package-apk.ps1`（或双击 `package-apk.bat`）会自动探测 JDK/SDK、清理旧包并把 APK 复制到 `dist/`。仓库只提交 `gradlew.bat`；Linux 上改用 `java -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain`。

### 版本号

`version.properties` 的 `build` 在每次 `assemble` 时 +1，`versionName` / `versionCode` 同为 `1.5.<build>`；IDE sync、clean、lint、单测不触发。**云端每次重建工作目录**，所以 `cloud_build.py` 会把自增后的号回写本地，否则每次都产出同一版本。当前 `build=1036`。

### DeepFilterNet3 的 native 库

`libts3dfn.so` 被 `.gitignore` 的 `*.so` 排除，仓库只有 `dfn/` 源码。`:app:buildDeepFilterNet` 在 `preBuild` 前用 NDK api-26 clang 作 linker 交叉编译，产物拷到 `app/src/main/jniLibs/arm64-v8a/`。模型（config + 3 个 ONNX 图）内嵌在库里，运行时不需要 asset。

- **找不到 cargo 时不注册该任务**，构建照样成功，但 APK 只有 RNNoise —— 这正是此前设置里显示「当前设备不支持」的根因。
- 仅 arm64-v8a；四核以下设备不选它作默认（30ms 模型套进 20ms 帧会掉音频），回退 RNNoise。
- 成功加载后 logcat 有 `Ts3Dfn: DeepFilterNet3 active`。APK 体积因该库从 55.5MB → 81.3MB。

## 语音链路

`AudioRecord` 48kHz 单声道 → 降噪 / 三段 EQ（200Hz 低架、1kHz 峰值、4kHz 高架，各 ±12dB）/ 固定增益 → Concentus Opus → ts3j 麦克风队列；下行 自适应抖动缓冲（60→160ms）→ Opus 解码 → 混音 `AudioTrack`，含 in-band FEC 与 PLC。

EQ 与增益是采集链里的双二阶 + 一次乘法，不用 Android `AudioEffect`（很多机型会静默忽略采集会话效果）；固定增益不做 AGC，避免破坏「四」的齿音。降噪默认关闭，单一主开关，只有选中模型的参数会显示。

| 模型 | 来源 | 状态 |
| --- | --- | --- |
| RNNoise 0.2 | C/JNI，权重编译进 `libts3rnnoise.so` | 始终可用，最终兜底 |
| DeepFilterNet3 | Rust `dfn/`，48kHz / 30ms 延迟 | 构建时交叉编译；最大衰减 0–40dB（默认 30）、后滤波 0–100% |
| lightweight-denoise-48k | ONNX Runtime，MIT | 权重 `lightweight-denoise-48k.onnx` 已随仓库提供，存在时成为默认 |
| DFSMN 48k causal | ONNX，需自行导出 | 权重不入库，见[模型说明](app/src/main/assets/models/README.md) |

> Android 16 的 16 KB 页对齐：ONNX Runtime 自 **1.23.2** 起两个 JNI 库都是 `p_align=0x4000`；本项目的 `libts3rnnoise.so`（NDK 30 CMake）与 `libts3dfn.so`（Rust + NDK 30）同样是 16 KB 对齐，APK 用 `zipalign -c -P 16` 校验通过（`extractNativeLibs=false`，so 以 Stored 方式 16 KB 对齐打包）。低版本 ONNX Runtime（≤1.21.0）会把整个 APK 判为 4 KB 对齐并弹「Android 应用兼容性」提示。

### 蓝牙耳机：通话（SCO）与媒体（A2DP）双通道

设置里的「音频输出 / 麦克风输入」是两个独立下拉框，对应 `AndroidAudioEngine` 的 `ROUTE_*` / `INPUT_*`：

| 输出 | 平台路由 | 说明 |
| --- | --- | --- |
| 自动（优先蓝牙） | 有 SCO 走通话；否则有 A2DP/LE 走媒体；再否则听筒 | 默认听筒，行为与旧版一致 |
| 手机听筒 | `MODE_NORMAL` + 媒体 usage + preferred earpiece | 48 kHz |
| 手机扬声器 | `MODE_IN_COMMUNICATION` + communication device speaker | 走平台 AEC |
| 蓝牙耳机 · 通话（SCO） | `MODE_IN_COMMUNICATION` + `setCommunicationDevice(SCO)` | 上下行都走耳机：麦克风按 16 kHz 采集后上采样到 48 kHz，播放交系统降到 SCO 速率 |
| 蓝牙耳机 · 媒体（A2DP） | `MODE_NORMAL` + 媒体 usage + preferred A2DP/LE 设备 | 高音质仅下行，麦克风用手机 |

输入：自动 / 手机麦克风 / 蓝牙耳机麦克风（通话）。蓝牙麦克风只存在于 SCO 链路上，所以「蓝牙麦克风 + 媒体输出」保存时会被提升为通话链路并提示；A2DP 输出则固定配手机麦克风，避免开启录音时触发 SCO 把媒体踢掉。Android 12+ 需要 `BLUETOOTH_CONNECT` 运行时权限（「附近的设备」），没有权限时自动回退到手机听筒/麦克风。注意：SCO 输出时输入也可能被平台强制到耳机麦克风（communication device 优先于 preferred device），要稳定的双向蓝牙请把输入也选「蓝牙麦克风（通话）」。插入或拔出耳机时 `AudioDeviceCallback` 会重解析路由并重建音频流；Android 11 及以下走 `startBluetoothSco()` 兼容路径。

## 启动页与关于页

启动入口是 `SplashActivity`：紫罗兰渐变背景 + 角色插画淡入/轻微呼吸 + 旋转细环 + 不确定进度条，约 1.9 秒后淡入连接页（`MainActivity`）。启动页只负责遮住首帧，不做网络等待。

关于 / 免责声明不再作为首屏 gate：入口在连接页底部「关于」，以及房间设置里的「关于」；`AboutActivity` 打开后是带返回按钮的普通页面。

## 说话指示（谁在说话）

三个来源在 `RoomActivity.pollTalking()` 合并，任一命中即算「正在说话」：

| 来源 | 机制 | 覆盖场景 |
| --- | --- | --- |
| 下行音频能量 | `VoiceEngine.pump()` 对每个客户端解码后的 20 ms PCM 计算 RMS，> 200 记为说话，450 ms 无新命中自动熄灭 | 所有能听到声音的成员；连续发送模式下的静音帧（Opus DTX/舒适噪声）不会误报 |
| 服务器广播 | `clientupdated` 里的 `client_flag_talking`（ts3j `ClientProperty.CLIENT_FLAG_TALKING`），在 `Ts3Session.mergeMember` 落到 `MemberInfo.talking` | 与本地解码互相印证；注意 `client_is_talker` 是「讲话者权限」，与说话状态无关，已分开存到 `MemberInfo.talker` |
| 本机麦克风 | `VoiceEngine.pushPcm()` 对上行 PCM 计算同样的 RMS | 自己的行也会亮；麦克风静音时不参与 |

房间页前台时以 120 ms 轮询合并集合，只有集合发生变化才 `notifyDataSetChanged()`，空闲时零重绘。视觉呈现：头像绿色光环（`talking_ring`）+ 昵称与状态行变绿 + 「说话中」徽章；频道行左侧绿点表示该频道内有人说话；成员页（Members tab）同样有头像与光环，另带「静音」徽章（`client_input_muted`）。扬声器静音时下行不解码，指示随之熄灭——听不到也就无所谓谁在说。

## UI 主题（1.5.1051）

全局换成「战术控制台」主题（`values/colors.xml`，accent `#C6FF3D`，底色 `#070906`）：

- **窗口**：`bg_app` 近黑渐变 + 顶部极淡酸绿辉光；顶栏/底栏用 `bg_ops` / `bg_nav`（1dp 分隔线）；状态栏与导航栏 `#070906`。
- **列表**：频道/成员行改为带编号的表格行（`bg_row`，选中态左侧 2dp 酸绿条），ListView 去分隔线；聊天改为时间/发送者/目标标签/正文的日志行（`bg_chat_row`），自己发送的消息带酸绿左边；事件为 INFO/WARN/ERR 标签行。
- **控件**：主按钮直角酸绿块（`bg_primary`）、次按钮细线框（`bg_ghost`）；输入框为无框底线样式（`bg_field_line`），底部聊天框聚焦描边；四分区标签带 `01–04` 序号和酸绿下划线；底部四页导航 + 58dp 麦克风 FAB。
- **状态色**：说话 = 酸绿；静音/离开 = 红或降透明度；RTT 有值时遥测 chip 为酸绿。

## 头像上传与首字

- 房间「成员」页点自己，或设置顶部「更换头像」，选择相册图片即可上传。
- 客户端把图片裁到最长边 256px、白底压成 JPEG，确保不超过服务器 i_client_max_avatar_filesize（默认 200000 字节）。
- 协议：ftinitupload cid=0 name=/avatar_<md5> size=... overwrite=1 resume=0 proto=0 → 文件传输端口写字节 → clientupdate client_flag_avatar=<md5>。服务端会把文件按 UID 派生名存储；下载端仍按 UID 派生名取。
- 无头像时的首字会先去掉 [Android] 标记，避免显示成 [。

## 头像：为什么以前只显示一个

TS3 老客户端把头像放在**频道 0 文件区**（`client_flag_avatar` 是 32 位 md5，文件名 `avatar_` + a–p nibble 编码，走 `ftinitdownload` + 文件传输端口）；**TS6 客户端把头像搬到了 myTeamSpeak 云**，`client_flag_avatar` 为 null，只给 `client_myteamspeak_avatar = "<flag>,<https url>"`。所以只读文件区永远只能拿到 TS3 成员那一张 —— 与传输槽位、重试次数无关，文件根本不存在。

`AvatarRepository` 现在**先云后文件区**：云图用 `HttpURLConnection` 直取（8s 超时、2MB 上限；GCS 的 content-type 是 text/plain 但内容是 PNG）；无 marker 时文件区只探测 1.5s，避免占满单线程队列。位图用 cover 居中裁切（非正方形不再被拉扁）+ 双线性过滤；两者都失败则退回首字母头像。

## 熄屏 / 后台保活

设置项「熄屏 / 后台保持连接」**默认开启**。会话保存在 `Ts3App`，`KeepAliveService` 负责维持进程与链路：

| 机制 | 作用 |
| --- | --- |
| 前台服务 | `mediaPlayback` + 仅在已授 `RECORD_AUDIO` 时附加 `microphone`（Android 14 会拒绝无权限的 mic 类型）；常驻通知带「静音 / 断开」 |
| `PARTIAL_WAKE_LOCK` | `ACTION_SCREEN_OFF` 获取、`ACTION_SCREEN_ON` 释放；ts3j 每秒的 UDP ping 靠它不被挂起 |
| Wi-Fi 锁 | Android 10+ `WIFI_MODE_FULL_LOW_LATENCY`，回退 `FULL_HIGH_PERF` |
| 电池优化豁免 | 进房间时弹一次系统对话框；Doze 会忽略未白名单应用的唤醒锁 |
| 重连窗口 | 上限 10 → 60 次（8s 退避封顶，约 8 分钟）；连接成功 / 网络切换清零 |
| 后台重连重建音频 | 重连后即使房间未在前台也重建播放与采集，否则回到应用前一直是哑的 |

`RoomActivity.onPause` 原本无条件 `stopMicrophone()` 并释放 Wi-Fi 锁，导致熄屏即静音掉线；现在保活开启时跳过。

**关键修正**：房间窗口过去无条件 `addFlags(FLAG_KEEP_SCREEN_ON)`，WindowManager 因此持有带 `ON_AFTER_RELEASE` 的 `SCREEN_BRIGHT_WAKE_LOCK`，按电源键后约 200ms 屏幕自动重亮 —— 熄屏根本走不到，保活逻辑再对也没用。现由 `applyKeepScreenOn()` 按开关状态设置：保活开启时 clear，关闭时加回；设置里切换开关时同步重算。

关闭开关即回到旧行为（`onPause` 释放采集与 Wi-Fi 锁）；从最近任务划掉应用仍会结束通话。

### 验证方法

接了 HDMI / DeX 外接屏的手机**不能**用电源键测熄屏：`DisplayDeviceRepository.mHDMIWakeLock` 是带 `ACQUIRE_CAUSES_WAKEUP` 的 `SCREEN_DIM_WAKE_LOCK`，`KEYCODE_SLEEP` 后屏幕立刻亮回来，即使把应用 force-stop 也一样。改用 Doze（这正是唤醒锁要挡的场景）：

```bash
tools/dev_adb.sh shell "input keyevent KEYCODE_HOME"
tools/dev_adb.sh shell "dumpsys deviceidle force-idle"    # 保持 90s
tools/dev_adb.sh shell "dumpsys deviceidle get deep"      # IDLE
tools/dev_adb.sh shell "dumpsys activity services com.webspeak.ts3"   # isForeground=true
tools/dev_adb.sh shell "dumpsys deviceidle unforce"
```

已实测：深度 Doze 90 秒后服务仍前台、logcat 无 reconnect/disconnect、回前台房间数据（24 频道 / 2 成员）完好。

## 桌面协议验证

`core/` 不依赖 Android，可连真服务器跑 JVM 探针（服务器 3.13.7，`127.0.0.1:9987`）：

```powershell
.\gradlew.bat :core:coreProbe          # 身份 / 握手 / 目录 / 聊天 / 双端 Opus，末尾 CORE OK
.\gradlew.bat :core:directoryProbe
.\gradlew.bat :core:reconnectProbe     # 真实断网后的重连序列
.\gradlew.bat :core:avatarProbe        # 文件区头像 ftinitdownload
```

查 TS6 头像字段时用过三个一次性探针，环境变量 `TS3_HOST` / `TS3_PORT` / `TS3_NICK`：

```bash
TS3_HOST=<服务器地址> TS3_PORT=9987 ./gradlew :core:avatarSweepProbe
TS3_HOST=<服务器地址> ./gradlew :core:clientFieldProbe
TS3_HOST=<服务器地址> ./gradlew :core:avatarOneProbe
```

## 真机工具

| 脚本 | 用途 |
| --- | --- |
| `tools/dev_adb.sh` | 无线 adb 每几分钟掉线，封装 5 次重连；内置 `MSYS_NO_PATHCONV=1`。`./dev_adb.sh shot C:/tmp/s.png` 一步截图拉取 |
| `tools/dev_enter_room.sh` | 冷启动 → 左滑过「关于」页 → 滚到底 → 按 resource-id 点「连接」→ 等 RoomActivity → 打印唤醒锁与服务状态；`--hold` 顺便切后台 |

连接表单藏在「关于」页之后且按钮在折叠线以下，所以用 resource-id 定位而非固定坐标。

## 排坑速查

| 现象 | 原因 / 处理 |
| --- | --- |
| Gradle wrapper 下载卡在几 KB/s | `services.gradle.org` 限速；用 `mirrors.cloud.tencent.com/gradle/gradle-9.8.0-bin.zip` 预置到 wrapper dists，删 `.part/.lck`、解压、`touch *.ok` |
| 远端 `./gradlew` 不存在 | 仓库只有 `gradlew.bat`；直接 `java -cp gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain` |
| 命令整条无输出 | 先怀疑 `set -e`（首行 `chmod +x gradlew` 失败会静默退出）；含 `$PATH` 的命令会被 Git Bash 本地展开，写进脚本用 `-f` 走 base64 |
| 远端 `/home/...` 被改写成 Windows 路径 | 所有路径操作加 `MSYS_NO_PATHCONV=1` |
| `rustup target add` 卡死 | `static.rust-lang.org` 不通，设 `RUSTUP_DIST_SERVER=https://rsproxy.cn`，cargo 源同换 |
| `:app:buildDeepFilterNet` 不注册 | `dfn/` 在 rootProject，不是 app 模块；用 `rootProject.file('dfn')` |
| 每次云端构建版本号不变 | 远端工作目录每次重建；`sync_back_version()` 把远端号回写本地 |
| 熄屏后屏幕立刻重亮 | 见上文 `FLAG_KEEP_SCREEN_ON`；若杀掉应用仍重亮，查 HDMI 外接屏的 `mHDMIWakeLock` |
| 应用内点了电池优化「允许」却没生效 | 三星那层对话框可能没落到 deviceidle；`cmd deviceidle whitelist +com.webspeak.ts3` 后查 `dumpsys deviceidle whitelist` |

## 已知限制

- 真机验证仅 SM-F7310 / Android 14 一台；其它厂商 ROM 的麦克风、扬声器路由与权限流程未测，TeamSpeak 6 完整互通未测。
- 无外接屏手机上的真实电源键熄屏听感测试仍待补。
- 文件区头像需 `b_filetransfer_download` 权限与可达的 TCP 30033；myTeamSpeak 头像取自 `storage.googleapis.com`，慢或不可达时退回首字母头像。
- Guest 客户端不能执行 `channellist` / `clientlist`，目录依赖 welcome 序列与通知；服务器若抑制 welcome 行会显示不完整。
- relay 有 TCP 队头阻塞，仅在 UDP 被封的受控网络使用，需设 `RELAY_TOKEN`。
- 仍缺蓝牙路由、屏幕共享、whisper、完整文件浏览器；Opus 为纯 Java Concentus，低端机 CPU 开销偏高。

## 声明

基于 [WebSpeak](https://github.com/EchoSixHIYA/WebSpeak-client-for-TeamSpeak) 代码修改而来，原生 Android 直连实现。**未获 TeamSpeak 官方或 WebSpeak 授权**，与原项目及作者无隶属或代理关系。内置 AI 降噪模型各自遵循原始许可证，详见[模型说明](app/src/main/assets/models/README.md)。
