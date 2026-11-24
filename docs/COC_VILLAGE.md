# COC 村庄详情

客户端 WebView 和远程配置页面都可在「村庄」标签中打开村庄列表。已有的 `sunFiles/exports` 文件也会列出。手动导入可读取剪贴板或粘贴 JSON，远程页面还可选择文件。

## 导出和更新

- 自动轮号切到不同账号，以及从客户端或远程页面执行快速切号，都会在目标账号进入家乡后尝试导出一次。普通登录仍按账号的「导出游戏内 JSON」开关，每个账号、每个区服每天导出一次，调试模式可跳过日间隔。
- 游戏必须在前台，设置里的 JSON 复制入口必须可用。客户端校验剪贴板是否为本次复制且含有效的大本营数据，旧快照按导出时间保护。游戏没加载完或复制失败时可查看客户端日志。
- 客户端通过 Root 后端写到 `sunFiles/exports`。启用远端同步后，自动提交村庄摘要，网络失败会重试。打开的村庄标签约每 3 秒读取一次更新。列表按快照时间倒序排列，同一区服、同一玩家标签显示最新一条。缺少标签的自动记录按区服和账号保留。

## 快照用途

每条显示区服、大本营等级、普通工人与实验室的空闲状态，以及最近一个普通工人的预计完工时间。展开记录后可以在家乡和夜世界之间切换，查看「全景」「详情」「规划」。

- 全景直接显示导出 JSON 记录的工人药水、研究药水、战宠药水、建筑师零食和研究汤。剩余时长从导出时间推算，到期自动隐藏；缺少导出时间时显示导出时剩余时长。全景也包含正在升级的项目、预计完工、等级进度及图鉴缩略图。工人药水按 10 倍、建筑师零食按 4 倍计算，重叠时取较高倍率，各效果独立到期。
- 详情可按分类、进度筛选，支持按名称或游戏 ID 搜索、按耗时排序，并显示下一等级和升至当前本上限的资源与耗时。
- 规划可从导入已有项目中选择目标等级，汇总串行耗时与资源。规划在本次展开期间有效。等级进度只统计导入记录中有图鉴对照的项目。耗时和资源使用国际服图鉴，可以试算家乡黄金令牌折扣。

有导出时间的记录会更新倒计时。缺少时间的手动记录显示导出时预计用时。游戏内新开的升级、另行使用的加速道具或手动调整的助手，需要重新导出后才会进入记录。

客户端的「发布到远程」可以手动补发以前留在本地的快照。

## 区服来源

- 自动导出使用验证过的前台客户端包名。国服为 `com.tencent.tmgp.supercell.clashofclans`，国际服为 `com.supercell.clashofclans`。COCGO 记录 `gamePackage`，以 `game-cn-账号.json` 和 `game-global-账号.json` 保存，并按区服发布。[国服腾讯官网](https://coc.qq.com/) · [国际服 Google Play 页面](https://play.google.com/store/apps/details?id=com.supercell.clashofclans)
- 已核对的公开游戏导出样例与开源字段模型包含玩家标签、时间和村庄项目，均未提供稳定的区服字段。手动导入支持通过 COCGO 记录的包名或文件名预选区服，也可直接选择。普通 JSON 默认显示「未标记区服」。[ClashKing 导出字段模型](https://github.com/ClashKingInc/clashy.py/blob/main/coc/game_data.py)
- 国际服 API 查到玩家可作国际服匹配信号，查询失败无法确认国服。当前导入流程在本地应用或配置服务器处理，无须查询第三方。[Clash of Clans 官方 API](https://developer.clashofclans.com/)

## 调研和素材

- CoC Base Tracker 的 MIT 项目已有导入、离线 ID 映射和升级计时。客户端解析参考其中的导出字段结构，包括夜世界分组、精制防御及模块。补充图鉴使用其公开的 ID 和部分图片索引。[CoC Base Tracker](https://github.com/MasteR-NY/CoC-Base-Tracker)
- ClashKing Assets 提供按游戏 ID 组织的静态数据、简中名称、建筑等级图及其他图标。项目打包对应的离线缩略图和升级图鉴，两端共用。[ClashKing Assets](https://github.com/ClashKingInc/ClashKingAssets)
- `clash-of-clans-data` 提供 `dataId` 和分等级的图片，适合建筑数据对照。[clash-of-clans-data](https://github.com/chiefpansancolt/clash-of-clans-data)

素材版本和署名见 `web/public/coc-village/CREDITS.txt`。维护时安装 Pillow 并运行 `python3 web/scripts/import-coc-catalog.py --cache /tmp/coc-catalog-cache`，生成的索引和缩略图随 Web 前端与 Android 构建一起分发。
