# 英雄资料 / 物品资料 / 英雄榜 / 段位图片（v1.5.0）数据说明

四个端功能一致；本文是数据来源、拼装规则和各端落点的对照表。服务端的实现是参照（`server/src/services/heroInfo.js`、`itemInfo.js`、`heroBoard.js`、`textUtil.js`），Android / iOS 直接按同一套规则各自实现（它们不依赖服务端），小程序和 H5 走服务端接口。

## 数据来源

| 数据 | 来源 | 缓存 |
| --- | --- | --- |
| 英雄基础属性、技能中文描述、天赋、先天技能、背景故事 | Valve 官方数据接口 `https://www.dota2.com/datafeed/herodata?language=schinese&hero_id=N`（注意是 `hero_id`，`hero_key` 会返回 status 8） | 7 天（磁盘） |
| 技能顺序（Q W E R + 先天 / 次级）、图标、英文兜底 | OpenDota `/constants/hero_abilities`、`/constants/abilities` | 7 天 |
| 段位胜率 / 选择率（1~8 段位 + 全部）、趋势 | OpenDota `/heroStats`（字段 `1_pick`…`8_win`、`pub_win_trend`、`pub_pick_trend`） | 4 小时 |
| 克制 | OpenDota `/heroes/{id}/matchups`（`advantage` 高 = 这个英雄好打） | 12 小时 |
| 出装（出门 / 前期 / 中期 / 后期）、胜率随时长 | OpenDota `/heroes/{id}/itemPopularity`、`/heroes/{id}/durations` | 1 天 |
| 位置（1 优势路 … 5 纯辅助） | OpenDota `/scenarios/laneRoles?hero_id=N` 里走得最多的 `lane_role`；辅助英雄走优势路 = 纯辅助，走劣势路 / 游走 = 半辅助 | 12 小时 |
| 英雄改动 | Valve `patchnoteslist?language=schinese`（版本列表）→ `patchnotes?version=X&language=schinese`（`heroes[].abilities[].ability_id` → OpenDota `/constants/ability_ids` 反查名字 → 中文用 herodata 里的技能名 / 天赋文字） | 1 天 |
| 物品中文描述 / 属性 / 背景 / 合成 / 分类 | 发版前跑 `node tools/item-info/generate.mjs`，生成四端共用的物品表（Android `ItemInfo.kt`、iOS `ItemInfo.swift`、小程序 `utils/itemInfo.js`、服务端 `constants/itemInfo.js`） | 静态 |
| 物品胜率 | OpenDota `/scenarios/itemTimings?item=<内部名>` 各行 games / wins 加总（只覆盖会"做出来"的装备；消耗品显示 --） | 1 天 |
| 物品改动 | 同补丁说明：`items[]` / `neutral_items[]` 的 `ability_id` 就是物品编号 | 1 天 |
| 段位图片 | OpenDota 段位图标缩小后内置：`tools/rank-icons/generate.ps1` → `web/assets/rank/`、`miniprogram/assets/rank/`、Android `drawable-nodpi/rank_1..8.png + rank_star.png`、iOS `RankMedal1..8` / `RankStar` 图像集 | 静态 |

Valve 接口成功时 `result.status` 是 1（或没有这个字段）；8 = 没有这份数据。请求带浏览器 `User-Agent`。

## 拼装规则（三端一致）

- `stripHtml`：去标签，`<br>` 换行，`%%` → `%`，实体解码。
- `fmtNum`：整数不带小数，其余一位小数。
- 天赋文字 `+{s:value} 攻击力` → `+12 攻击力`：先看天赋自己的 `special_values`，再看它在哪个技能的 `special_values[].bonuses` 里（按天赋 name 匹配），最后看同名数值；找不到时占位换成 `?`。
- 技能描述 `%key%` 按选中的等级取值（名字不区分大小写，等级超过最高级按最高级）。
- 物品属性行：`+$str` 这种只有统计类型的标题换成中文（力量 / 敏捷 / 智力 / 全属性 / 攻击力 / 护甲 / 生命值 / 生命恢复 / 魔法值 / 魔法恢复 / 攻击速度 / 移动速度 / 魔法抗性 / 吸血 / 技能吸血 / 闪避 / 施法距离 / 攻击距离 …），加号挪到数值前（"+30"）。
- 天赋等级：OpenDota 的 `talents[].level` 是 1~4，对应 10 / 15 / 20 / 25 级。
- 技能顺序：OpenDota `hero_abilities` 的顺序，第 4 个是大招；`is_innate` 标先天，其余排在后面的标次级。
- 等级 1~30 的属性（`statsAtLevel`）：每点力量 +22 生命 +0.1 生命恢复；每点智力 +12 魔法 +0.05 魔法恢复；每点敏捷 +1/6 护甲 +1 攻速；主属性每点 +1 攻击（Valve 给的一级伤害已含一级主属性）；攻击次数/秒 = (1 / 基础攻击间隔) × (1 + 额外攻速 / 100)。
- 英雄榜分级：按胜率排序，场次 ≥ 200（5 段位以上 ≥ 30）的英雄前 10% T0、再 25% T1、再 35% T2、其余 T3；场次不足不分级。
- 段位图片：`rankTier` 74 = 超凡 IV → `rank_7.png` + 4 颗星；冠绝（80+）显示名次 `#N`；`rankTier < 10` 未定级不显示徽章。

## 服务端接口（H5 / 小程序用）

- `GET /api/meta/hero-board?bracket=all|1..8&position=0..5&sort=win|pick` → `{ bracket, bracketLabel, list: [{ heroId, name, nameEn, bg, heroIconUrl, heroFallbackUrl, position, positionLabel, roleLabel, roles[], picks, wins, winRate, pickRate, winTrend, pickTrend, tier }] }`
- `GET /api/meta/heroes/:id` → 英雄资料（概况）：`base`（一级数值）、`abilities[]`（`type` basic / ultimate / innate / sub，`descTemplate` + `special[]` 供按等级替换，`values[]`、`cooldowns[]`、`mana[]`、`notes[]`、`scepter`、`shard`、`behavior`、`damageType`、`bkbPierce`、`dispel`）、`talents[]`（`level`、`side`、已解析的 `name`）、`roles[]`、`stats`、`bio`
- `GET /api/meta/heroes/:id/counters` → `{ good[], bad[] }`
- `GET /api/meta/heroes/:id/builds` → `{ stages[4], durations[] }`
- `GET /api/meta/heroes/:id/changes` → `{ patches: [{ version, date, notes: [{ key, name, lines[] }] }] }`
- `GET /api/meta/items` → `{ groups: [basic / upgrade / neutral → sections → items], ratesReady, maxGames }`
- `GET /api/meta/items/:id` → 物品资料 + `components[]` + `builds[]` + `changes[]` + `rates`
- `GET /api/meta/ranks` → 每档段位带 `medal` / `star` 图片路径
- 账号 / 关系列表多了 `rankTier`、`leaderboardRank`（段位图片用）

## 各端落点

- H5：发现页两个入口卡 + 「全部英雄 ›」；页面 `heroBoard` / `hero` / `items` / `item`；资料卡、对局行、首页卡片、好友列表用段位图片；对局战报里点英雄名打开英雄资料，点装备图标打开物品资料。
- 小程序：同样两个入口（发现页）、新页面 `hero-board` / `hero` / `items` / `item`，段位图片用内置的 `assets/rank`。
- Android / iOS：发现页入口 + 新页面；数据直接从 Valve / OpenDota 取（带磁盘缓存，Valve 拿不到时用 OpenDota 英文兜底）；段位图片用内置资源。
