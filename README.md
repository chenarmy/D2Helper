# D2Pulse · Arco Design 纯净版 Dota 2 战绩小程序

零广告、零推销，基于 **Arco Design** 浅色/暗黑双主题视觉规范打造，支持 **多账号绑定**、**好友/避坑名单管理** 与 **任意公开 ID 穿透查战绩**（实时对接 OpenDota API）。

## 目录结构

```text
d:\D2Helper
├── server/          # Node.js (Fastify + 内置 SQLite) 后端代理、缓存与业务服务
│   └── src/
│       ├── index.js               # REST API 路由与 H5 静态托管
│       ├── db.js                  # SQLite 持久化（多绑定/好友/黑名单/历史/比赛缓存）
│       ├── constants/dotaMeta.js  # 全英雄中文名、物品名、段位解码、Steam64转换
│       └── services/
│           ├── opendota.js        # OpenDota 实时 API 客户端与并发去重
│           ├── analytics.js       # 六维雷达算法、近20场评分评语、10人战报解析
│           └── cache.js           # TTL 内存缓存
├── web/             # Arco Design 实时 H5 网页版（与小程序共用同一套后端 API）
├── miniprogram/     # 原生微信小程序工程（可直接导入微信开发者工具）
└── prototype/       # 独立静态高保真原型（无后端依赖，双击即看）
```

## 快速启动

### 1. 启动后端与实时 H5 版
```powershell
cd d:\D2Helper\server
npm.cmd start
```
启动后浏览器访问：**http://localhost:3100** 即可直接输入任意 Dota 2 公开 ID 查询真实战绩、绑定多账号、添加好友与穿透查看对局 10 人数据。

### 2. 在微信开发者工具中运行小程序
1. 打开 **微信开发者工具** → 导入项目 → 目录选择 `d:\D2Helper\miniprogram`。
2. 详情 → 本地设置 → 勾选 **「不校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书」**。
3. 确认后端已运行在 `http://127.0.0.1:3100`，即可直接联调真实数据。

### 3. 线上部署环境变量（可选）
- `PORT`：监听端口（默认 `3100`）
- `OPENDOTA_API_KEY`：可选，填入后可解除 OpenDota 免费每日 2000 次限额
- `WX_APPID` / `WX_SECRET`：正式上线微信小程序时配置，用于 `code2Session` 获取真实 `openid`
- 小程序上线前请将 `miniprogram/utils/api.js` 中的 `BASE_URL` 改为已备案的 HTTPS 域名，并在微信公众平台配置 `request` 合法域名。
