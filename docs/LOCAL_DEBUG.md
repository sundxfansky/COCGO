# 本地启动与调试指南

项目使用 Kotlin/Jetpack Compose、Rust 原生库和宿主内置的 Root 后端。文件、配置、Shell 与触摸通过宿主加载的 Root 工作进程执行，不需要独立的服务 APK，也不监听文件服务端口。

## 1. 准备工具链

在仓库根目录执行：

```sh
./scripts/setup_dev.sh
```

脚本检测或安装 JDK、Android command-line tools、SDK Platform 36、Build Tools 36、NDK `28.2.13676358`、CMake `3.22.1`、Rust 四个 Android target 和 `cargo-ndk`，然后构建主应用。它只在仓库内写入 `local.properties`，不修改 shell 配置文件。

```sh
./scripts/setup_dev.sh --check-only
./scripts/setup_dev.sh --skip-build
./scripts/setup_dev.sh --run --device 127.0.0.1:5555
```

依赖 JDK 17+、Android SDK/NDK、Rust stable、`cargo-ndk`、ADB 和已获取 Root 的 Android 设备或模拟器。Linux 主机需自行安装 Android Studio 或 command-line tools。SDK 无法自动定位时设置 `ANDROID_SDK_ROOT`。

```sh
java -version
./gradlew --version
rustc --version
cargo-ndk --version
adb version
rustup target list --installed
```

四个 Rust target 为 `aarch64-linux-android`、`armv7-linux-androideabi`、`i686-linux-android`、`x86_64-linux-android`。

## 2. 连接设备并授权

```sh
adb connect 127.0.0.1:5555
adb devices
adb -s 127.0.0.1:5555 shell getprop ro.build.version.sdk
```

在 Root 管理器中授权 `com.coc.suncode`，并按应用提示授予悬浮窗、通知、无障碍和录屏权限。ADB shell 的 Root 授权与应用授权彼此独立：`adb shell su -c id` 被拒绝，不能据此判断应用是否已获 Root。内部 Root 回归应以实际宿主包名运行。

## 3. 构建并启动

```sh
./gradlew :app:assembleDebug :app:buildJar --no-daemon
./gradlew -Pdevice=127.0.0.1:5555 runDebugOnDevice
```

`assembleDebug` 自动执行 `rustBuild`，默认编译四种 ABI。可用 `-Pabis=arm64-v8a` 等参数缩小本次构建范围。内部 Root 工作进程直接使用当前安装的宿主 APK，修改其代码后必须更新宿主 APK。

`third_party/sunserver` 仅保留历史源码，不参与主应用构建。YOLO/OCR 使用主应用内的本地模型；`--build-building-plugin` 仅供需要单独构建历史识别插件时使用。

`runDebugOnDevice` 安装调试 APK、停止旧应用并启动 `MainActivity`。单设备时可省略 `-Pdevice`。正常退出使用应用退出按钮；需要强制停止时执行：

```sh
adb -s 127.0.0.1:5555 shell am force-stop com.coc.suncode
```

Root 后端通过私有管道绑定宿主生命周期，退出和管道关闭时释放资源。

## 4. 日志与验证

使用 Codex 或其他 MCP 客户端调试时，参见 [MCP 调试指南](MCP_DEBUG.md)。可通过 ADB 查看运行状态、读取日志、截取当前画面或等待指定区域变化。

```sh
./gradlew -Pdevice=127.0.0.1:5555 debugLogs
adb -s 127.0.0.1:5555 logcat -v time | rg 'sun_debug|sun_rust|Root|coc.suncode'
./gradlew :app:testDebugUnitTest :app:assembleDebugAndroidTest
```

运行应用内日志按钮可打开半透明日志浮层，不会暂停辅助；日志默认触摸穿透，自动手势期间也会为目标应用让出触摸。截图时短暂隐藏日志以免干扰识别，可能产生短暂闪动。

Root 文件/Shell 的设备回归与触摸回归须使用实际宿主的 Root 授权。完整设备用例可通过 Android Studio 或 `connectedDebugAndroidTest` 执行。设备测试会启动测试界面，应在停止辅助后运行。

插件类加载隔离可单独验证；它使用临时目录，不安装、停止或启动用户应用：

```sh
python3 scripts/smoke_root.py --device 127.0.0.1:5555
```

Root 文件服务不再使用 `6839` 端口。历史插件的 `13462` HTTP 端口不是主应用本地识别和输入所需依赖。

## 5. 动态插件与产物

仅修改 `app/src/main/java/com/coc/suncode/jar` 时，可执行 `deployAndReload` 增量加载；Manifest、宿主类、资源和 JNI 变更仍需重装 APK。此任务要求 ADB shell 本身具有 Root 授权；只有应用获授权时，应通过应用内插件安装流程更新。

```sh
./gradlew deployAndReload -Pdevice=127.0.0.1:5555
```

主 APK：`app/build/outputs/apk/debug/app-debug.apk`。
动态插件：`app/build/plugin/code.jar`。
Rust 中间产物：`rust_logic/target/`。

发布流程见 [PLUGIN_RELEASE.md](PLUGIN_RELEASE.md)，内部兼容接口见 [ServerDoc.md](ServerDoc.md)，触摸限制见 [TargetInput.md](TargetInput.md)。

## 6. 常见故障

**没有设备**：等待 `adb devices` 显示 `device`；若为 `unauthorized`，先完成设备端授权。

**找不到 cargo/cargo-ndk**：执行 `source "$HOME/.cargo/env"`，再执行 `cargo install cargo-ndk`。

**NDK 或原生库缺失**：确认 `local.properties` 的 `sdk.dir` 正确、NDK 版本匹配，再构建主应用。

**Root 后端启动失败**：确认 Root 管理器允许实际宿主应用，更新 APK 后完全退出再启动，并检查应用内日志。无需检查端口或单独安装服务 APK。

**触摸被拒绝**：检查目标应用是否在前台、选择的版本和包名是否正确。触摸使用默认显示坐标，不支持后台游戏或独立虚拟显示。

**配置保存失败**：保留当前配置和错误日志，检查外部路径可访问性及剩余空间；不要删除已有配置文件来掩盖错误。

## 7. 游戏分辨率与断线回归

「运行时自动调整到 1280×720、300 DPI」默认开启。开始运行或快速切号时，宿主通过 Root 工作进程读取默认显示器的有效尺寸和密度。竖屏设备的自然尺寸为 720×1280，游戏转为横屏后是 1280×720。已达标的项目不会写入。调整后会再次读取参数，确认失败则中止本次操作。

这项调整会影响同一显示器上的其他应用。仅在工具栏暂停时保留运行环境，打开设置停止任务、快速切号结束或正常退出时恢复先前的覆盖值。若进程被强制终止，会在下次启动且 Root 就绪后重试恢复。恢复会保留用户后来手动改到其他值的项目。如需始终使用自己的设备参数，先进入设置，关闭此开关并保存。

宿主负责调整和恢复，动态插件负责提供开关、识别画面和重试。更新已有调试安装时，应同时更新 APK 和已安装的编号插件。日志中的「插件加载成功」可核对文件名和摘要。全新安装没有外置插件时使用 APK 内置实现。

### 在指定测试模拟器上复测

先安装匹配的调试 APK 与测试 APK，停止辅助并授权 Root 和录屏。以下命令只针对指定设备，显示测试会临时改变整台设备的显示参数。如要测试实际切换，可使用原本就不符合目标参数的测试模拟器，比较测试前后的两次读数。

```sh
export ANDROID_SERIAL=emulator-5554
runner=com.coc.suncode.test/androidx.test.runner.AndroidJUnitRunner
adb shell wm size
adb shell wm density
adb shell am instrument -w -e testDisplay true -e class com.coc.suncode.core.data.websocket.DisplayRecoveryTest "$runner"
adb shell wm size
adb shell wm density
adb shell am instrument -w -e testProjection true -e class com.coc.suncode.core.system.screencapture.ProjectionRotationTest "$runner"
```

离线识别回放使用应用私有缓存目录 `cache/village-replay/` 下的八张 1280×720 PNG。文件依次为村庄 `village.png`、连接中断 `retry.png`、战斗菜单 `battle.png`、配兵编辑 `editor.png`、建造列表 `build.png`、个人资料 `profile.png`、设置 `settings.png`、复制入口 `export.png`。使用本地脱敏画面，测试后移除缓存，不把账号截图打包进项目。回放会验证重试坐标和其他标签不触发重试，不向游戏发送触摸事件。

```sh
adb shell am instrument -w -e villageReplay true -e class com.coc.suncode.jar.code.universal.VillageReplayTest "$runner"
```

## 8. 国服游戏自动更新

本功能随辅助运行，使用现有 Root 工作进程，不依赖电脑、MCP 或云端。升级旧版本辅助时，需同时更新宿主 APK 和编号 JAR。当前适配腾讯国服 `com.tencent.tmgp.supercell.clashofclans` 的 1280×720 横屏全量更新框。

- 识别到确认框后，辅助点击左侧“是”。游戏自行下载并校验，可能产生较大的网络流量。遇到灰色下载进度框时，辅助直接跟踪进度。下载有单独的 45 分钟期限。
- 下载期间的 `.mottd` 文件会预分配长度。日志中的百分比来自已写入的块数，仅供参考。辅助等待游戏生成稳定的 `*_apkupdate.apk` 文件，过滤不匹配的文件名与旧版本。
- 存储紧张且设备明确支持仅清缓存时，辅助会释放该游戏的缓存。安装通过私有 Root 命令管道交给 Android 包管理器，指定国服包名，保留签名检查，不允许降级，不卸载原游戏。安装后核对版本、重新启动游戏，并仅在下载包与已安装的 APK 内容相同时移除重复下载。
- 安装期间系统可能唤起太阳主页。此时宿主会关闭临时出现的主页，保留正在执行的任务。用户仍可通过悬浮栏暂停。系统安装界面不在 MCP 截图范围内，可用 `device_logs` 跟踪安装进度。
- 安装失败、超时或下载反复无法启动时会记录原因并暂停。其他渠道、增量补丁和不同样式的更新框未验证。

本机回归使用 Android 15 模拟器，从 19.100.1 覆盖升级至 19.101.1。单元测试 `CnGameUpdateTest` 覆盖真实采样颜色、下载状态和安装包筛选。设备测试 `GameUpdateLifecycleTest` 模拟安装期间连续两次重建主页。
