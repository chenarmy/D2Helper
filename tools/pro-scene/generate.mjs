// 生成职业选手榜的内置快照：server/src/constants/proSceneSnapshot.js
//
//   node tools/pro-scene/generate.mjs
//
// 发版前跑一次。运行时服务端每天会自己向 OpenDota 同步（见 server/src/services/proScene.js），
// 这份快照只在首次启动、或连不上 OpenDota 时兜底，保证新用户一打开就有 100 名现役职业选手可看。
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { fetchProScene, daysSince } from '../../server/src/services/proSceneCore.js';

const here = path.dirname(fileURLToPath(import.meta.url));
const outFile = path.resolve(here, '../../server/src/constants/proSceneSnapshot.js');
const BASE = process.env.OPENDOTA_BASE_URL || 'https://api.opendota.com/api';

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// 休赛期要多翻一些队伍，总共会请求几十次：撞上 OpenDota 的限流就等一分钟再接着来
async function get(p) {
  for (let attempt = 0; attempt < 6; attempt++) {
    let res;
    try {
      res = await fetch(BASE + p, {
        headers: { Accept: 'application/json', 'User-Agent': 'D2Pulse/1.0' },
        signal: AbortSignal.timeout(60_000)
      });
    } catch (err) {
      if (attempt === 5) throw err;
      await sleep(3000);
      continue;
    }
    if (res.status === 429) {
      console.log('  触发 OpenDota 限流，等 65 秒后继续…');
      await sleep(65_000);
      continue;
    }
    if (!res.ok) {
      if (attempt === 5) throw new Error(`HTTP ${res.status}`);
      await sleep(3000);
      continue;
    }
    return res.json();
  }
  throw new Error(`多次请求失败：${p}`);
}

// 请求之间留出间隔，避开 OpenDota 每分钟 60 次的限制
async function paced(p) {
  const data = await get(p);
  await sleep(1100);
  return data;
}

const scene = await fetchProScene(paced);
const body = `// 职业选手榜的内置快照：最近还在打职业比赛的强队及其现役阵容（OpenDota 队伍评分榜）。
// 由 tools/pro-scene/generate.mjs 生成，请勿手工修改；发版前重新生成一次即可。
// 运行时服务端每天自动同步（services/proScene.js），这里只做首次启动 / 连不上 OpenDota 时的兜底。
export const PRO_SCENE_SNAPSHOT = ${JSON.stringify(scene, null, 2)};
`;
fs.writeFileSync(outFile, body);

// 小程序离线 / 连到旧版服务端时的兜底：同一份数据换成 CommonJS 导出
const mpFile = path.resolve(here, '../../miniprogram/utils/proSceneSnapshot.js');
fs.writeFileSync(mpFile, `// 职业选手榜的内置快照（小程序离线、或服务端版本太旧没有 /api/meta/pros 时兜底）。
// 由 tools/pro-scene/generate.mjs 生成，请勿手工修改；发版前重新生成一次即可。
module.exports = ${JSON.stringify(scene, null, 2)};
`);

// Android / iOS 直连 OpenDota、不经过服务端：第一次打开（还没同步完）或断网时先显示这份
const compact = JSON.stringify(scene);
const androidFile = path.resolve(here, '../../android-app/app/src/main/java/com/d2pulse/app/domain/ProSceneSnapshot.kt');
fs.writeFileSync(androidFile, `package com.d2pulse.app.domain

/**
 * 职业选手榜的内置快照（发版时生成）：App 第一次打开、还没同步完，或断网时先显示这份。
 * 由 tools/pro-scene/generate.mjs 生成，请勿手工修改。
 */
internal object ProSceneSnapshot {
    val json: String = """${compact.replace(/\$/g, () => '${' + "'$'" + '}')}"""
}
`);
const iosFile = path.resolve(here, '../../ios-app/Sources/Domain/ProSceneSnapshot.swift');
fs.writeFileSync(iosFile, `// 职业选手榜的内置快照（发版时生成）：App 第一次打开、还没同步完，或断网时先显示这份。
// 由 tools/pro-scene/generate.mjs 生成，请勿手工修改。
let proSceneSnapshotJSON = """
${compact.replace(/\\/g, "\\\\")}
"""
`);

const kb = Math.round(Buffer.byteLength(body) / 1024);
console.log(`已写入 ${path.relative(process.cwd(), outFile)}（${kb} KB）：${scene.teams.length} 支队 / ${scene.total} 人`);
for (const f of [mpFile, androidFile, iosFile]) console.log(`已写入 ${path.relative(process.cwd(), f)}`);
for (const t of scene.teams) {
  console.log(`${String(t.rank).padStart(2)}. ${t.name.padEnd(20)} 评分 ${String(t.rating).padStart(4)}  最近一场 ${daysSince(t.lastMatchTime)} 天前  ${t.players.map((p) => p.name).join(' / ')}`);
}
