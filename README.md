# D2Pulse · Arco Design 纯净版 Dota 2 战绩软件（Android + iOS + H5）

零广告、零推销，采用 **Arco Design** 浅色/暗黑双主题打造。**Android 与 iOS 原生 App 数据 100% 存储在手机本地并直连 OpenDota API（无需自建服务器）**，同时完整保留 **H5 网页版与 Node.js / Docker 1Panel 部署方案**。

## 核心功能
- **多账号绑定（本地存储）**：支持同时绑定多个主号/小号，自动兼容 32 位游戏 ID 与 17 位 Steam64ID，支持手动维护天梯分（MMR）与首页顶部切换/汇总本周天梯战绩。
- **任意公开 ID 一键穿透查战绩**：输入昵称或数字 ID 直达玩家档案；单场 10 人对局明细中，点击天辉/夜魇任意公开玩家直接跳转其主页。
- **好友通讯录 & 避坑黑名单**：本地保存好友备注与避坑记录，查看任意好友时自动统计与主号的**同队开黑胜率**。
- **深度数据分析**：模式切换（天梯 / 匹配 / 加速 / 联赛）、近 20 场走势矩阵与评分、六维能力雷达图（近20场 / 近100场 / 生涯）、擅长英雄池、常开黑战友、超凡/冠绝版本英雄胜率榜。
- **本地缓存秒开**：四个端的接口响应都会缓存到本地（App 落磁盘、H5 服务端落 SQLite + 浏览器 localStorage、小程序落本地存储）。再次打开页面先显示缓存、再后台刷新；断网时也能看最近的数据；对局详情缓存 30 天，刚结束不久的对局 10 分钟后自动重取。
- **装备图标与全量中文名**：对局战报的出装显示官方装备图标（点一下图标提示名称），内置全部 522 件装备的中文名；新版本新增的装备由运行时从 OpenDota 拉取的装备清单自动兜底（英文名 + 图标），不再出现 "#编号"。装备表由 `tools/item-table/generate.mjs` 生成，三端始终一致。
- **AI 回复排版**：AI 教练的回复按 Markdown 渲染（标题、有序 / 无序列表、加粗、斜体、行内代码、链接），不再直接显示 `**` 等标记。
- **对局战报增强**：BP 阵容（选人 / 禁用）、每位玩家的段位、开黑分组、中立物品与背包道具、同英雄玩家里的数据百分位（GPM / 输出 / 补刀 / XPM），以及好友 / 关注 / 黑名单 / "与我同队 N 场"标记，一眼认出熟人。战报里的数字尽量用图表呈现：输出 / 经济 / 参战是横条，同英雄百分位是小柱状图，"输出""经济"两个页签里的推塔 / 治疗 / 视野 / GPM / XPM 等也都是横条（长度是本场 10 人里最大值的占比），只在刷新失败时才有顶部提示条。
- **段位走势**：玩家页新增走势图。OpenDota 已不提供真实天梯分：有段位变化历史的玩家显示历史，其余按近期天梯对局的平均段位估算，图上会标明数据来源。
- **对局列表筛选**：按英雄 / 时间范围 / 开黑人数筛选，列表到底自动 / 点击加载更多（OpenDota 不支持按开黑人数查询，这一项在本地过滤）。
- **刷新体验**：首页、玩家页、对局页支持下拉刷新；回到前台自动校验数据，已绑定账号每 10 分钟自动向 OpenDota 提交一次刷新；刷新失败时顶部提示"当前显示的是多久以前的数据"并可重试；首次加载失败显示失败态而不是一直转圈。"xx 分钟前"按当前时间现算，不再随缓存过期；"账号不存在 / OpenDota 未收录"与"未公开比赛数据"分开提示。
- **AI 结果保存**：AI 周报 / 点评 / 复盘 / 版本分析的结果按对象保存在本机，再次打开直接显示上次的结果，不必重新调用模型。
- **数据备份与恢复**：把已绑定账号、好友 / 关注 / 黑名单导出成一个 JSON 文件，换设备后导入即可恢复（合并，不覆盖）。四个端共用同一种格式，可以互相导入；API Key 不在备份里。

## 目录结构

```text
d:\D2Helper
├── android-app/             # Android 原生端（Kotlin + Jetpack Compose，100% 本地存储 + 直连 OpenDota）
├── ios-app/                 # iOS 原生端（SwiftUI + XcodeGen，100% 本地存储 + 直连 OpenDota）
├── web/                     # Arco Design 实时 H5 网页版（保留）
├── server/                  # Node.js (Fastify + SQLite) 后端服务（用于 H5 / 1Panel Docker 部署）
├── miniprogram/             # 微信小程序端（保留备份）
├── prototype/               # 静态高保真 HTML 原型
├── Dockerfile               # 1Panel / Docker 镜像构建文件
├── docker-compose.yml       # 1Panel 一键编排文件
└── .github/workflows/ci-build.yml  # GitHub Actions 自动打包 APK + 未签名 IPA 并发布 Release
```

## 获取安装包（APK + IPA）

### 方式一：GitHub Actions 自动云端打包（推荐，免装 Android SDK / Xcode）
1. 每次推送到 `main` 分支（或在 GitHub 仓库 **Actions → D2Pulse CI & Release → Run workflow** 手动触发），都会自动产出：
   - **Android**：`D2Pulse-Android-APK`（内含可直接安装的 `D2Pulse-*-android.apk`）
   - **iOS**：`D2Pulse-iOS-IPA`（内含 `D2Pulse-*-ios-unsigned.ipa`，可用 **TrollStore / AltStore / Sideloadly / 爱思助手** 自签安装）
2. 推送版本标签（如 `git tag v1.0.0 && git push origin v1.0.0`）会自动在 GitHub **Releases** 页面同时发布 APK 与 IPA 下载链接。

### 方式二：运行保留的 H5 网页版
```powershell
cd server
npm.cmd start
# 浏览器打开 http://localhost:3100
```
或使用根目录 `docker-compose.yml` 在 **1Panel** 中一键部署 H5 网页版。
