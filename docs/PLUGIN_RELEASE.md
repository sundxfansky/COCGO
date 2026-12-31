# 插件发布、迁移与验证

新的发布链路为：编译独立 DEX JAR → 兼容旧格式的 ChaCha20 包装 → RSA/SHA-256 签名 → 管理员上传 → 客户端验签 → 停止旧脚本 → 加载新版。签名覆盖 `文件名 UTF-8 + NUL + 完整密文`，因此不能通过改名伪造新版本。

## GitHub Releases

在仓库的 **Settings → Secrets and variables → Actions** 中配置以下项目。覆盖安装时，必须沿用设备上原正式版的 Android 签名密钥，并使用更高的 `versionCode`。请保留离线备份，并限制正式标签的创建权限。

| 类型 | 名称 | 内容 |
|---|---|---|
| Secret | `ANDROID_KEYSTORE_BASE64` | 正式签名库（JKS 或 PKCS12）的单行 Base64 |
| Secret | `ANDROID_KEY_ALIAS` | 签名别名，例如 Windows 发布脚本使用的 `cocgo` |
| Secret | `SUN_STORE_PASS` | 签名库密码 |
| Secret | `SUN_KEY_PASS` | 私钥密码，与库密码相同时可省略 |
| Variable | `HOT_UPDATE_PUBLIC_KEY` | 可选，填写与服务端 `PLUGIN_PUBLIC_KEY` 相同的公钥。留空时宿主无法验证远程热更新 |

在仓库目录中，可用已登录的 GitHub CLI 直接写入签名库，避免把 Base64 内容打印到终端。其余 Secret 可通过 `gh secret set 名称` 的交互提示输入。

```sh
openssl base64 -A -in /private/location/android.p12 | gh secret set ANDROID_KEYSTORE_BASE64
```

将[发布工作流](../.github/workflows/apk-release.yml)合入目标提交后，在该提交上执行以下命令。示例版本号请按实际发布版本调整。

```sh
git tag v1.2.3
git push origin v1.2.3
```

- 仅新建的 `v主版本.次版本.补丁` 正式标签触发发布。数字不允许前导零，次版本和补丁均为 0–999。`versionCode = 主版本 × 1000000 + 次版本 × 1000 + 补丁`，范围为 1–2100000000。例如 `v1.2.3` 对应 `versionName=1.2.3`、`versionCode=1002003`。
- 工作流自动创建 Release 并上传 `COCGO-v1.2.3.apk` 和 `COCGO-v1.2.3.apk.sha256`。请勿提前创建同名 Release。若签名配置缺失，补齐后可在 Actions 中重跑失败的任务。
- 此流程只发布 APK。云端管理页面上传用的签名 ZIP 仍由下方离线流程生成。无需向 GitHub 上传 RSA 更新私钥。

## 一次性配置

在受控的私有目录生成发布密钥（不要放进仓库或上传到云端）：

```sh
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out /private/location/plugin-signing.pem
chmod 600 /private/location/plugin-signing.pem
openssl pkey -in /private/location/plugin-signing.pem -pubout -outform DER | openssl base64 -A
```

将最后输出的**公钥**配置到两个位置：

- Android `local.properties` 中的 `HOT_UPDATE_PUBLIC_KEY=<base64 DER>`，或构建环境的同名变量。
- Docker 部署 `.env` 中的 `PLUGIN_PUBLIC_KEY=<同一公钥>`；Compose 会传给后端。

私钥仅由发布人员保管。仓库不会自动生成生产信任根，缺少公钥时远程更新会明确拒绝执行。旧的未签名下载接口已经不再使用；客户端及云端须一起升级。旧密文格式可解密，但发布前仍须用新工具签名，插件也须按当前 MainCode 接口重新编译。

## Web 版本管理与本地一键打包

第一次升级必须先把新版宿主 APK 安装到设备，旧宿主不能单靠 JAR 获得版本上报、强制更新或 APK 安装能力。先备份 SQLite，再更新 Go 后端、Web 页面和 nginx 配置。升级会自动迁移旧核心包，原发布和下载地址保留。**管理员需退出再登录，给每台设备重新生成独立的设备 Token**；旧会话不区分浏览器和设备，不能用于新版管理或更新接口。不要把管理员会话提供给设备。

### 本地打包（Windows 示例）

需要 Python 3、OpenSSL（支持 Git for Windows 自带版本）、Android 项目工具链和已执行 `npm ci` 的 `web/`。APK 需要 `ANDROID_HOME` 或 `ANDROID_SDK_ROOT`、Build Tools 36.0.0 和 NDK。首次使用先按上节准备 RSA 更新私钥。脚本从私钥导出公钥并在这次构建中嵌入宿主；把它输出的 `PLUGIN_PUBLIC_KEY=...` 这一行放到服务端环境后重建后端容器。正常通过 Android Studio 构建时仍应配置同一 `HOT_UPDATE_PUBLIC_KEY`。

```powershell
# 构建公共核心及内置功能包，自动生成递增时间版本；也可传 --jar-version 123456789。
python scripts/build_updates.py jar --key D:\private\updates.pem

# 正式版 APK：versionCode 必须高于当前设备及已发布版本，使用原 APK 的 Android 签名证书。
python scripts/build_updates.py apk --key D:\private\updates.pem --apk-version 2 --keystore D:\private\sun.jks --alias sun

# 一次输出两份独立 ZIP；仅用于同一调试签名的测试设备。
python scripts/build_updates.py all --key D:\private\updates.pem --apk-version 2 --debug
```

`all` 也可替换正式版命令中的 `apk`。Android 签名密码由 apksigner 交互读取，或使用 `SUN_STORE_PASS` 和 `SUN_KEY_PASS` 环境变量。Android 安装证书与 RSA 更新签名是两套不同的凭据。不要将私钥、密钥库或密码放入仓库、上传到后台。默认产物目录 `app/build/updates/`（可用 `--output` 修改），同名文件不覆盖。每份 ZIP 只包含更新文件和对应二进制签名；Web 上传整个 ZIP，不要重新压缩。首次安装可提取 `sun_<versionCode>.apk`，不要安装 Gradle 的 unsigned 中间产物。

### Windows 本机正式签名与离线备份

若本机已在 `%LOCALAPPDATA%\COCGO\signing` 配置了加密的 `updates.pem`、`android.p12`（别名 `cocgo`）和对应的 `update.dpapi`、`android.dpapi`，可以直接使用下列脚本。它们不会自动创建或更换密钥。加密 PEM 的通用 Python 打包入口支持 `SUN_UPDATE_PASS`；Windows 脚本自动使用当前用户的 DPAPI 保护数据，密码不传给 Gradle。

```powershell
.\scripts\windows\build-release.ps1 -Kind jar
.\scripts\windows\build-release.ps1 -Kind all -ApkVersion 3
```

**只复制 `.dpapi` 文件不能保证重装系统后恢复。** 首次使用后，在当前 Windows 账号下运行下面的命令，使用仓库外、尚不存在的离线目录。交互输入两次独立的备份密码（至少 16 个可打印 ASCII 字符，不含空格），将密码与备份分开保管。

```powershell
.\scripts\windows\backup-signing.ps1 -Destination E:\COCGO-signing-backup
```

导出物为使用备份密码重新加密的 `updates.pem`、`android.p12`。恢复时用上面的 `python scripts/build_updates.py all` 命令指定这两份文件和 `--alias cocgo`，在本机交互输入备份密码。先比对更新公钥和 APK 证书指纹，再发布。不要把签名材料放在服务器或 Git 仓库里。

### 发布操作

1. 在设备端启用远端同步，填写 HTTPS 地址和该设备独立的 Token。仅允许本机回环 HTTP 调试。设备 Token 首次访问更新通道会绑定账号内的设备标识。未接入远端的本地设备不接收发布策略。
2. 管理员登录网页 → **版本管理 → 上传更新包**。选择 `encrypted_<版本>.jar.zip` 或 `sun_<versionCode>.apk.zip`。两类版本独立递增。JAR 最大 64 MiB，APK 最大 256 MiB。前置代理也要放行 258 MiB 的请求体，读取超时需大于 25 秒。
3. 默认按指定设备发布。需要精确选择时使用 100%；百分比灰度使用账号编号和设备标识的稳定哈希，扩大比例不会替换原设备，小样本不保证精确台数。全量范围包含其他账号及未来接入的设备。确认后可在“调整策略”扩大、暂停或取消强制，无需重复上传。
4. 每种类型选中命中的最高版本，较新版本没有命中时可继续使用符合条件的较旧版本。暂停只停止分发，不自动降级。旧客户端只能看到未暂停且全量 100% 的 JAR。为避免清理掉其他批次仍在使用的基线，当前保留发布历史，请关注数据库磁盘空间。
5. 普通更新跟随自动更新设置：关、启动检查、自动。强制策略以命中设备上仍生效的最高强制版本为最低要求，优先于自动更新开关。旧版自动化暂停，安装成功或管理员解除要求后才可恢复。JAR 在设置关闭且未切号时加载。APK 自动下载并校验更新签名、应用包名、版本和 Android 签名，交由系统安装器确认；无法弹出时在客户端设置顶部点击安装，授权后可重试。取消安装不会解除强制要求。
6. **在线设备** 按最近 90 秒内的更新心跳计数，展示实际 APK 版本号、活动 JAR（0 表示内置）、状态和最后上报时间。网页每 15 秒刷新。安卓端使用最长 25 秒的 HTTP 长轮询，后端在发布事务提交时立即唤醒等待请求；断线会重连，后台进程被系统终止的设备重启后补查。无需新增设备端监听端口。

### 接口（前缀 `/api/v1`）

| 方法与路径 | 用途 |
|---|---|
| `GET /releases` | 管理员查看历史、上报和公钥配置状态 |
| `POST /releases` | 管理员 multipart 上传 `bundle` 和 JSON 字符串 `policy` |
| `PUT /releases/{kind}/{version}` | 管理员更新 `policy`，不可修改二进制内容 |
| `POST /devices/{id}/updates` | 上报 `{apk,jar,status,cursor}`，首次 cursor 为空，后续携带响应的 cursor 等待推送 |
| `GET /devices/{id}/updates/{kind}/{version}` | 重新验证设备和当前发布范围后分块下载 |

`kind` 为 `jar` 或 `apk`。策略示例：`{"scope":"devices","targets":[{"owner":1,"device":"phone-01"}],"percent":100,"force":false,"paused":false}`。全量发布使用 `scope: "all"` 且 `targets: []`。


## 兼容旧版 Gradle 全量发布

```sh
./gradlew :app:buildJar
# 产物：app/build/plugin/code.jar，不再删除或修改 src/main/assets 中的旧产物。

python3 scripts/release_plugin.py \
  --input app/build/plugin/code.jar \
  --key /private/location/plugin-signing.pem
```

产物位于 `app/build/plugin/releases/`，包括 `encrypted_<version>.jar` 和二进制 `.jar.sig`。加密本身用于格式兼容，真实性来自独立 RSA 签名。

上传时先登录管理平台获取管理员会话 Token，放入 `SUN_UPLOAD_TOKEN` 环境变量，然后运行：

```sh
./gradlew uploadJar \
  -PsigningKey=/private/location/plugin-signing.pem \
  -PuploadUrl=https://your-host/api/v1
```

可用 `-Ppython=/path/to/python3` 指定 Python。上传命令不会把 Token 写进命令行参数。发布前保留原有 `validateUploadJarGuard` 检查：MainScript 的测试入口必须关闭。

客户端“云端配置”中的 API 地址和 Token 同时用于同步及下载插件。签名验证、版本检查、实际类加载失败时保留旧插件；设置窗口打开时延后热更新，保护未保存的草稿。

## 调试与增量构建

```sh
./gradlew assembleDebug -Pabis=arm64-v8a
./gradlew deployAndReload -Pdevice=<serial>
```

不传 `abis` 时构建四种 ABI。Rust 任务跟踪源码、Cargo 锁文件、ABI、Cargo 和 NDK 路径；不变时显示 UP-TO-DATE。旧 C++ 源码仍保留，但不再编译或装入 APK。

`deployAndReload` 使用 SDK 自带 adb、统一设备选择，检查每个子命令结果；只删除自己创建的临时文件。仅 Debug 接受未签名本地插件及调试重载广播。

## 内部 Root 后端迁移

文件、配置、Shell 与触摸已迁移到宿主内部 Root 工作进程，直接加载当前安装的宿主 APK，并通过私有标准输入输出管道通信。不再需要构建或复制 sunserver APK，也不监听 `6839` 端口；旧 HTTP/WebSocket 工具不能再连接宿主执行 Root 操作。

`ServerActions`、`FileHelper`、`ServerShell` 和 `RunShell` 保留现有脚本调用入口。`ServerActions` 保留原包名与宿主类型，确保动态 JAR 的 `MainCode.refreshConfigs(ServerActions)` 接口兼容。外部配置文件继续使用原路径，保存成功后才发布新的内存配置。

修改 Root 后端需更新宿主 APK。触摸目标选择还要求匹配的动态插件，更新时应同时构建宿主与插件。Android 悬浮窗 Service 和可选云同步不受此迁移影响。

## 会话与配置兼容性

- 新 Token 为数据库记录的随机会话，数据库只存摘要，有效期 30 天；`POST /api/v1/auth/logout` 立即撤销。
- 旧 HMAC Token 只有从数据库首次迁移起 7 天的过渡期，重启不会延长，注销也可立即撤销。用户应重新登录，并更新 Android 保存的 Token。
- 邮箱验证码最多尝试 5 次，预算存入数据库；重发才重置。登录、注册、验证还有账号及 TCP 来源速率限制。未信任任意转发头，反向代理后的来源配额会共享。
- `PUT /api/v1/config` 必须携带 `If-Match: <读取时的版本>`。缺失返回 428；版本冲突返回 409，数据保持原样。网页展示远端内容用于合并，并保留草稿。
- Android 在设置打开期间将新云配置放入待处理区，用户选择应用远端或保留本地；已处理的云版本保存在私有偏好中，重启不会重复覆盖同一版本。

## 可复现验证

```sh
./gradlew :app:testDebugUnitTest :app:buildJar :app:assembleDebug :app:assembleRelease
go -C backend test -race ./...
go -C backend vet ./...
python3 -m unittest discover -s scripts -p 'test_*.py'
(cd web && npm ci && npm run build)
python3 scripts/smoke_root.py --device <serial>
python3 scripts/smoke_cloud.py
```

设备 smoke 使用独立临时目录和 app_process 进程，不安装、停止或启动用户应用。它验证两版插件与宿主同名类的隔离、宿主接口身份及真实插件入口，结束时只清理自己的文件。内部 Root 文件、Shell、配置与触摸通过宿主 Android 设备测试验证，测试包须使用实际宿主的 Root 授权；运行前应停止辅助。
