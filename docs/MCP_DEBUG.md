# 用 MCP 调试太阳

电脑上的 MCP 服务通过标准输入输出（stdio）连接 AI 客户端。只看画面和本机日志时，无需启动 Go 后端。Android 端没有新增监听端口，也不需要额外服务 APK。

现有云端 HTTP 接口能查询设备、配置版本和运行状态，也能启动、暂停、切换相邻账号和退出。宿主通常每 3 秒轮询一次，断连后间隔更长。接口没有截图和日志。MCP 从本机已授权的 ADB 设备按需获取这两类数据，截图不会经过配置服务器。

## 快速开始

使用 Node.js 22.12+ 和 Android SDK Platform Tools。在项目根目录执行以下命令。

```sh
npm ci --prefix tools/mcp
npm test --prefix tools/mcp
codex mcp get cocgo
```

从仓库根目录打开受信任的 Codex 项目并启动新会话。[项目配置](../.codex/config.toml) 已声明 `cocgo`。其他 MCP 客户端可设置命令为 `node`，参数为 `tools/mcp/server.mjs` 的绝对路径。直接运行时进程会等待标准输入，标准输出仅用于 MCP。

可以先让 AI 执行以下任务。

> 列出 ADB 设备，检查太阳的运行状态，读取最近 30 条日志，连续截两帧，判断卡在权限、插件加载还是脚本运行阶段。先不要操作设备。

截图和 logcat 可用于已有安装。要读取宿主内存日志、插件状态或使用本地启动和暂停，请按[本地调试指南](LOCAL_DEBUG.md)构建并安装本分支的 Debug APK，启动太阳。单独更新 JAR 无法加入宿主入口。该入口只在 Debug 源集声明，使用显式有序广播并要求 `android.permission.DUMP`。

## 工具和参数

| 工具 | 何时可用 | 用途 |
| --- | --- | --- |
| `adb_devices` | 默认 | 显示序列号、型号、授权和连接状态，以及 MCP 的云端和控制开关 |
| `device_status` | 默认 | 查看 PID、前台包、截图条件。新版 Debug 包还返回模式、插件、配置、任务、邻近账号及同步状态 |
| `device_logs` | 默认 | `lines` 为 1–200，默认 50。`source` 可选 `host`、`logcat` 或 `auto`，默认优先读取 ShowMessage，失败或为空时读取宿主 UID 的日志 |
| `screenshot` | 默认 | 返回带主机时间、原图尺寸、裁剪范围和输出尺寸的 MCP 图片 |
| `device_control` | 开启控制 | 复用宿主 RuntimeControls，`action` 取 `start` 或 `pause`。默认附截图，可传 `screenshot: false` 关闭 |
| `cloud_devices` | 配置云端 | 列出账号下的设备、名称、配置版本和更新时间 |
| `cloud_status` | 配置云端 | 传入 `deviceId` 查询在线状态、运行状态、最近命令及配置版本 |
| `cloud_control` | 配置云端并开启控制 | 传入 `deviceId` 和 `action`，支持 `start`、`pause`、`switch`、`end`。只有 `switch` 需要 `account`，必须是当前相邻账号 |

多台 ADB 设备在线时，本机工具需传 `serial`。运行状态应结合 `ready`、`mode`、`playing`、`jobActive` 和日志判断。初始化时 `playing` 可能已为真，暂停时任务也可能仍在等待恢复。云端离线时 `runtime` 可能是最后一次上报的值。

## 画面反馈

- 连拍可传 `{"count":3,"intervalMs":300}`。每次调用返回 1–5 张新图，整组采完再返回。间隔为两次采集之间的等待时间，实际耗时还包括 ADB 和图像处理。
- 等待弹窗可传 `{"waitForChangeMs":5000,"region":{"left":100,"top":100,"width":400,"height":300}}`。以调用时首帧为基准，比较 96×96 灰度缩略图，至少 1% 像素的亮度差大于 16 时返回 `changed: true`。最长等待 15 秒，超时返回末帧和 `changed: false`。等待变化时只能使用单帧模式。
- 取色可传 `{"format":"png","maxEdge":4096}`。默认 JPEG 长边最多 1280 像素，原图不会放大。裁剪使用原图左上角为原点的像素坐标，先裁剪后缩放。检查返回尺寸以确认是否缩放。单次调用图片编码前的文件大小合计上限 6 MiB。
- 控制后默认等待 400 毫秒再截图，`settleMs` 可设 0–5000。云端控制只有明确传入 `serial` 时才尝试截图，提交前会先核对 Debug 宿主的 `deviceId`，无法匹配则拒绝操作。纯远端设备没有 ADB 画面。
- 仅允许太阳及项目支持的国服、国际服和私服游戏位于默认显示器前台。切到桌面、系统授权页或其他应用时可能返回 `screenshotError`。截图包含可见浮层，与宿主识别时隐藏日志的画面有差别。

## 可选环境变量

在启动 MCP 客户端的环境里设置，修改后重启服务。不要把真实令牌写入仓库或工具参数。

| 名称 | 说明 |
| --- | --- |
| `COCGO_ADB` | adb 可执行文件路径。默认查找 Android SDK 和 PATH |
| `COCGO_SERIAL` | 限定唯一可用的 ADB 设备，优先于 `ANDROID_SERIAL` |
| `COCGO_ALLOW_CONTROL` | 只有设为 `1` 才注册控制工具。该开关限制 MCP 工具，持有 DUMP 权限的本机调试者仍可直接使用 Debug 广播 |
| `COCGO_API_URL` | 云端地址，可带 `/api/v1`。使用 HTTPS，本机调试可用 `http://127.0.0.1:3280` |
| `COCGO_TOKEN` | 当前账号的有效 Bearer 令牌，只填令牌本身。需同时设置云端地址 |

配置云端后，MCP 复用 `GET /devices`、`GET /devices/{id}/config/version` 和 `GET/POST /devices/{id}/control`。不读取完整配置，也不调用设备领取命令的 `/agent`。云端操作默认等待 16 秒，`waitMs` 可设 0–30000。只有同一命令 ID 的 `completed` 表示执行成功。遇到 `pending`、`running`、断线或回执被替换，请先用 `cloud_status` 核对 ID，避免重复执行。截图失败不改变已确认的操作结果。

截图和日志会进入 AI 客户端上下文，可能包含账号、通知或其他敏感内容。日志会遮盖常见凭据，无法保证覆盖所有格式。建议使用专门的测试设备和必要的裁剪范围。

## 验证

`npm test --prefix tools/mcp` 使用官方 MCP 客户端启动真实 stdio 进程，以固定的 ADB 和 HTTP 响应验证工具行为，无需设备。Android 设备测试 `DebugMcpReceiverTest` 检查广播、日志和控制。请在停止辅助的测试机上运行，启动与暂停用例使用空插件并要求悬浮窗权限。

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest
(cd backend && go test ./...)
```
