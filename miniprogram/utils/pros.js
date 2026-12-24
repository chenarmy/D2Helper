// 职业选手榜：名单由服务端每天从 OpenDota 同步（最近还在打职业比赛的强队 + 现役阵容，约 100 人）。
// 服务端版本太旧、没有 /api/meta/pros，或者断网时，退回发版时带上的内置快照。
const api = require('./api');
const SNAPSHOT = require('./proSceneSnapshot');

const PATH = '/api/meta/pros';

const initials = (name) => String(name || '?').slice(0, 2);
const usable = (d) => Boolean(d) && Array.isArray(d.teams) && d.teams.length > 0;

// 展开成一排"头像 + 名字 + 队名"，最多 limit 个（首页、发现页的那一条）
function strip(scene, limit) {
  const out = [];
  (usable(scene) ? scene.teams : []).forEach((t) => (t.players || []).forEach((p) => {
    if (out.length < limit) out.push({ id: p.accountId, name: p.name, initial: initials(p.name), avatarUrl: p.avatarUrl || '', team: t.name });
  }));
  return out;
}

// 完整名单页：按队伍分组的卡片。q 是搜索词（选手或队伍名，不分大小写）。文字都在这里拼好，wxml 里不写表达式
function teamCards(scene, q) {
  const query = String(q || '').trim().toLowerCase();
  return (usable(scene) ? scene.teams : []).map((t) => ({
    teamId: t.teamId || t.name,
    rank: t.rank || 0,
    rankTop: t.rank > 0 && t.rank <= 3,
    name: t.name,
    logoUrl: t.logoUrl || '',
    logoText: String(t.tag || t.name || '').replace(/[^\w\u4e00-\u9fa5]/g, '').slice(0, 3).toUpperCase() || '?',
    sub: [
      t.rating ? `评分 ${t.rating} · ${t.wins} 胜 / ${t.losses} 负` : '',
      t.lastMatchTime ? `最近一场 ${api.relativeTime(t.lastMatchTime)}` : ''
    ].filter(Boolean).join(' · '),
    players: (t.players || []).map((p) => ({
      id: p.accountId,
      name: p.name,
      initial: initials(p.name),
      avatarUrl: p.avatarUrl || '',
      sub: p.games ? `同队 ${p.games} 场 · 胜率 ${(Number(p.winRate) || 0).toFixed(1)}%` : ''
    }))
  })).filter((t) => !query || t.name.toLowerCase().indexOf(query) >= 0 || t.players.some((p) => p.name.toLowerCase().indexOf(query) >= 0));
}

function metaText(scene) {
  if (!usable(scene)) return '';
  const base = `共 ${scene.total} 人 · ${scene.teams.length} 支队`;
  if (!scene.generatedAt) return `${base} · 内置名单`;
  return `${base} · 按队伍评分排序 · ${api.relativeTime(scene.generatedAt)}更新`;
}

// 本地缓存先给出来，再向服务端校验最新数据。apply 会被调用 0~2 次（缓存、最新）
function loadProScene(apply) {
  const cached = api.peekCache(PATH);
  if (usable(cached)) apply(cached);
  return api.revalidate(PATH, (d) => { if (usable(d)) apply(d); })
    .catch(() => { if (!usable(cached)) apply(SNAPSHOT); });
}

module.exports = { PATH, SNAPSHOT, strip, teamCards, metaText, loadProScene };
