Project Context & Architecture
Type: Android Automation Software.
Stack: Kotlin, Jetpack Compose.
Architecture: The app functions as a host loader. It dynamically builds and loads logic from a specific source directory. This app will be run at Root envrionment. For all UI, try to use the componenets under app\src\main\java\com\coc\suncode\utils\components\Components.kt. 

When writing UI, if the UI has a key in Schema.kt, then you should display Schema.GLOBAL_SETTINGS.first { it.key == key }.displayName, instead of displaying hardcoded text.

Critical Directory Rules
Dynamic Source Path: app/src/main/java/com/coc/suncode/jar
Behavior: Treat all files in this directory as a standalone module. They are packed into a JAR and loaded dynamically at runtime.

I/O & Networking Constraints
Required I/O Method: All file reading and writing that are not in private path must use the host's internal Root backend. Dynamic modules must call the host file/configuration and shell APIs.
Root Backend: Host-owned Root app_process workers communicate through private stdin/stdout pipes. Do not add a WebSocket file server, a listening port, or an external server.apk dependency.

When adding debug information, you should use ShowMessage, which can be imported from com.coc.suncode.core.util.basic.ShowMessage.

When modify the code, you should add appropriate comments. Write all comments in English, but for other content (e.g. debug information, variable names or display information) can be written in Chinese.

When importing a class/object/function or others, you should import the full package name, and only use the last name inside the code.
For example, instead of using com.coc.suncode.jar.code.colorschema.ColorSchema in the code, you should import it as import com.coc.suncode.jar.code.colorschema.ColorSchema. Then, you can use ColorSchema in the code as ColorSchema.

When the instructions are unclear, you need to ask the user for clarification. Only proceed after you have understood every detail of the instructions.

## MuMu 端到端验收与迭代

### 准备与权限

1. 先用 `git status --short` 和 `adb devices -l` 核对工作树和目标实例。用明确的序列号设置 `ANDROID_SERIAL`、`COCGO_SERIAL`、`COCGO_ADB`，避免多个实例共用默认设备。确认国服包、横屏 1280×720、前台窗口及宿主状态。MuMu 桌面截图可能与游戏画面不同，以宿主验证前台后回传的游戏帧为准。
2. 记录宿主和测试包的签名与 SHA-256，记录设备 `sun_config.json`、`memory.json` 的摘要。使用同一工作树构建 `:app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest`。用同签名的 `adb install -r` 覆盖调试包并核对设备端摘要。保留玩家数据。不要打断已有对战或活动任务。
3. 使用项目的 stdio MCP。设置 `COCGO_ALLOW_DIAGNOSTICS=1`、`COCGO_ALLOW_CONTROL=0` 和私有目录 `COCGO_DIAGNOSTICS_DIR`。用 `node tools/mcp/run-case.mjs list` 检查用例。每次只运行一个设备任务。记录运行编号、起止时间、进程、阶段、识别结果、点击或停止原因及各帧摘要。不要输出账号凭据、存档、原始 OCR 或剪贴板，不将玩家截图提交到仓库。

### 逐项验证

1. 用 `debug_fields` 分页获取设置，核对 `web/src/schema.json`。单项复现用 `node tools/mcp/run-case.mjs settings_field auto_attack`，将末项换成待测键。用隔离的 WebView 草稿记录修改前、修改后、保存回读、恢复。核对其他账号和相邻排序。内部字段仅验证数据，锁定字段验证不可编辑。同一 PROFILE 模块可在 `SettingFieldTest#singleField` 以逗号传入最多 24 个不同键，按 `verified` 逐项判定，失败从未完成的键继续。
2. 分别跑 `settings_storage`、`settings_dispatch`、`settings_sync`、`settings_migrate`、`settings_catalog`、`settings_battle`、`settings_spend`、`settings_selectors`。区分设置能保存、调度生效、游戏已实际执行。对 `runtimeSupport.js` 中仅保存和需手动确认的键明确标注。不要为验收执行未授权的付费、发言、建号、切号或部落操作。
3. 运行 `main_home`、`village_tour`、`village_overlays`。逐张比对两村资源、工人、研究和侧栏价格。核对跨村后仍在正确世界，非建筑页不能出现建筑候选。验证遮挡、失焦、切换账号、断线和未知页的停止行为。用例失败时可用 `main_counters`、`builder_research` 等单项定位。
4. 先跑 `main_icons`、`main_confirm`、`main_train`。仅在用户授权实战时对该次进程设置 `COCGO_ALLOW_BATTLE=1` 并执行 `node tools/mcp/run-case.mjs main_battle --confirm-battle`。这会消耗游戏资源并改变战绩。记录满编和确认页、每位对手的资源与门槛、换人、选卡、实投、耗尽、战斗、结算、奖励、最终稳定主村。首帧回村后继续观察延迟弹窗。搜索退出只在侦察页确认，战斗中禁止误投降。

### 未识别页面闭环

1. 通过 `debug_status`、`debug_frame` 取回故障前后原帧和结构化事件。先核对前台包、尺寸、步长和加载动画。区分画面识别失败、状态机缺分支、回执缺字段和 ADB 超时。未知页面停止输入，保留原始失败证据。不要先重启掩盖故障。
2. 为实际新页面增加独立识别条件。共享识别放在 `universal`，仅模块内的操作留在对应功能包。组合多个独立锚点、按钮形态和必要文字，区分弹窗、动画、村庄、普通战及其他对战。进入新分支前核对账号、开关、前台和时限，二次采帧复核目标。奖励次数或页面未变化时不能重复点击。无确定目标时等待或停止，并用 `ShowMessage.record` 报告阶段与原因。
3. 同步更新入口、导航、运行流程和 MCP 白名单与断言，包括 `checkReceipt`。新增事件字段时同时更新解析白名单和结构化日志。对原始正样本和相似负样本运行 `AttackReplayTest#observe` 或 `VillageScreenTest#observeFrames`，使用调试宿主私有缓存 `cache/qa-scenes-<UUID>`，传 `framesDir` 与无扩展名的 `frames`。对照人工标注断言类别和动作。新增可重复执行的边界测试，保留商店、付费确认、编辑模式、战斗等反例。回放后只清理本次缓存。
4. 在同一设备覆盖安装并复测原入口、相邻流程和完整回村。检查 APK 摘要、截图顺序与哈希、测试退出状态、配置与进度前后摘要。仍有未知页则从第 1 步继续。随机页无法重现时明确区分原图回放与现场实测，不把跳过或超时记为通过。
5. 每修好一个模块，运行对应测试和 `git diff --cached --check`，检查暂存清单后单独本地提交。最终交付截图索引、运行记录、问题和修复对照、未覆盖项、构建摘要及提交号。关闭本轮诊断，确认没有遗留自动循环。

### 本轮发现的回归场景

1. 配兵检查前若起始帧为 `LOADING`，先确认前台和同一进程，等待进入可判定页面并记录 `resumed`。不要把暗色遮罩当作主村。记录启动广告前后及每次关闭的帧。遇到连续活动时，分别判定 `SKIN_PROMO` 和 `CARD_PROMO`，复核图案、按钮和关闭叉。相同坐标不能作为重复点击的理由。断线提示覆盖广告时优先核对断线类型，不点击后方广告。
2. 复测普通战必须保留每个兵种槽的 `unit_used` 或 `stack_used` 事件及对应战斗截图。结算横幅淡入可为 `SETTLEMENT` 且阶段仍为 `OTHER`，此时不点击。必须等到 `RESULT` 并复核按钮文字。回村观察延迟弹窗，分别保留 `returned`、`end` 和无后台任务的回执。
3. 每轮用交付版重新回放历次失败帧和相邻正常帧。用 `AttackReplayTest#observe` 的 `screen`、`phase`、`loot`、`popup`、`x`、`y` 检查预期分类和操作目标。回放不会发送触摸。记录运行编号、包摘要、截图哈希与原始结果，按首测、修复后实测、仅回放分列。为保留结算而临时停用战后重启时，应在报告中注明该分支未实测。

### MCP 与设备操作的易错项

1. 每台设备只运行一个诊断任务。开始前确认宿主可调试、匹配测试 APK 已安装、目标包在前台且没有活动任务。一个 MCP server 会话内的 `runId` 才有效，命令行退出后使用输出的报告、截图和日志做持久复查。
2. 每次截图按 `result.json` 中的 SHA-256 校验帧完整性。截图尺寸、裁剪范围、时间戳和序列号要写入运行记录。MCP 超时前后先核对触摸事件和宿主回执，再决定是否重试，避免重复搜敌、领奖或确认。
3. 诊断用例需要显式设置 `COCGO_ALLOW_DIAGNOSTICS=1`。`device_control` 等直接控制工具另需设置 `COCGO_ALLOW_CONTROL=1`，并限定 `COCGO_SERIAL`。运行主世界战斗用例还需要用户明确授权和 `--confirm-battle`。读取状态、日志或截图不等于设备动作已执行。
4. 诊断输出只保留阶段、识别结果、动作、原因和摘要。不要输出令牌、账号凭据、存档、剪贴板、完整 OCR 或可还原玩家身份的内容。玩家截图放在仓库外的私有报告目录，不得提交到 Git。
5. 设置验收要区分三种证据。配置可读写只证明字段保存和回读成功，运行决策通过只证明调度或状态机采用了字段，设备动作现场执行才证明真实游戏发生了对应行为。隔离 Web 设置草稿不能替代游戏内动作。

### 现场回归与异常陷阱

1. 启动后可能先出现启动遮罩、延迟胜利星、连环活动广告或系统闲置断线弹窗。相同关闭坐标不代表相同页面，必须分别匹配图案并逐页观察。断线提示覆盖广告时先处理连接状态，不能点击后方广告。
2. 战斗结算横幅淡入期间可能被识别为 `SETTLEMENT` 或 `OTHER`。此时禁止点击。必须等待 `RESULT`，再次确认按钮和文本，再观察回村的连续稳定帧和延迟奖励弹窗。
3. 相邻金币数字可能导致资源漏读。金额后缀、分隔符和模糊数字都要用真实边界样本测试。库存、建筑和研究旁栏中可能有不可购买或未确认项目，验收只统计和截图，未经授权不能点升级或消费。
4. 主世界和建筑村必须分别确认资源、工人、研究、侧栏价格以及当前世界标识。跨村后要验证仍处于预期世界，非建筑页不能出现建筑候选。遮挡、失焦、切换账号、断线和未知页都必须触发安全停止或可验证的恢复路径。
5. 进攻测试前记录满编、确认页、对手资源与门槛。过程要保留换人、选卡、实投、耗尽、战斗、结算、奖励和回村事件。搜索退出只能发生在已确认的侦察页，战斗中禁止误投降。首帧回村后继续观察延迟弹窗，直到没有后台任务。

### 模块提交与远端验证

1. 每修复一个模块，先运行对应单元测试、MCP 测试和 `git diff --cached --check`。只暂存源码、测试和必要文档，检查暂存清单中没有截图、报告、密钥、构建产物或本机路径。每个模块使用独立提交，提交信息说明模块和验证结果。
2. 推送前核对远端 URL、当前分支、工作树状态和 `git ls-remote origin refs/heads/main`。用显式 `main` ref 推送，推送后核对本地 HEAD、远端 SHA 和 clean status。
3. 推送会触发 `cloud-deploy.yml`。逐项记录验证、构建、镜像发布和 `Update production host` 的终态。生产 SSH 步骤只有配置 `DEPLOY_HOST` 时才执行，步骤显示 skipped 时不能声称生产主机已经更新。文档提交不创建版本标签，也不触发 APK 发布。
4. 最终报告必须列出真实设备运行编号、起止时间、APK 和配置摘要、截图索引、测试命令、发现的问题、修复提交、未覆盖项和 Actions 结果。区分首次实测、修复后实测和仅回放结果，保留失败回执以便后续追踪。
