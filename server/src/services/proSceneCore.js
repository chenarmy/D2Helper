// 职业选手榜：哪些队伍和选手"现在"还在打职业。
//
// OpenDota 的队伍评分不会随退役衰减（十年前的强队至今还排在前面），所以不能直接取评分榜：
// 先按"最近 ACTIVE_DAYS 天内打过职业比赛"过滤，再按评分从高到低取队伍，直到凑够 TARGET_PLAYERS 名现役选手。
// 阵容来自 /teams/{id}/players 的现役成员标记，换人后会跟着变。
//
// 这里只放纯逻辑，不碰缓存和数据库：服务端（services/proScene.js）和内置快照生成器（tools/pro-scene/generate.mjs）共用。

export const ACTIVE_DAYS = 120;
export const TARGET_PLAYERS = 100;
export const MAX_TEAMS = 45;
// /teams 每页 1000 支、按评分从高到低。平时第一页就够；休赛期阵容完整的活跃队少，凑不够人时再翻一页（前 2000 名足够）
const MAX_PAGES = 2;
const DAY = 86400;
const byRatingDesc = (a, b) => (Number(b.rating) || 0) - (Number(a.rating) || 0);

// get(path) → OpenDota 接口的 JSON
export async function fetchProScene(get) {
  const now = Math.floor(Date.now() / 1000);
  const picked = [];
  const chosen = new Set();
  // 现役阵容一般是 5 人；不到 4 人的多半是阵容已经散了。先只要 4 人以上的，凑不够 100 人再放宽到 3 人
  const rosterCache = new Map();
  const rosterOf = async (team) => {
    if (!rosterCache.has(team.team_id)) {
      let roster = [];
      try {
        roster = await get(`/teams/${team.team_id}/players`);
      } catch {
        roster = [];
      }
      rosterCache.set(team.team_id, (Array.isArray(roster) ? roster : [])
        .filter((p) => p && p.account_id && p.is_current_team_member)
        .sort((a, b) => (Number(b.games_played) || 0) - (Number(a.games_played) || 0)));
    }
    return rosterCache.get(team.team_id);
  };
  let total = 0;

  for (let page = 1; page <= MAX_PAGES && total < TARGET_PLAYERS; page++) {
    const rows = await get(page === 1 ? '/teams' : `/teams?page=${page}`);
    if (!Array.isArray(rows) || rows.length === 0) {
      if (page === 1) throw new Error('OpenDota 队伍榜为空');
      break;
    }
    const active = rows
      .filter((t) => t && t.team_id && t.name && t.last_match_time && now - t.last_match_time <= ACTIVE_DAYS * DAY)
      .sort(byRatingDesc);
    for (const minMembers of [4, 3]) {
      for (const team of active) {
        if (picked.length >= MAX_TEAMS || total >= TARGET_PLAYERS) break;
        if (chosen.has(team.team_id)) continue;
        const members = await rosterOf(team);
        if (members.length < minMembers) continue;
        chosen.add(team.team_id);
        picked.push({ team, members });
        total += members.length;
      }
      if (total >= TARGET_PLAYERS) break;
    }
    if (rows.length < 1000) break;
  }
  if (!picked.length) throw new Error('OpenDota 队伍榜里没有近期的现役阵容');

  // /proPlayers 只用来补头像（它的分队和位置字段 OpenDota 已不再维护，不能当名单来源）；拿不到就不显示头像
  let pros = [];
  try {
    pros = await get('/proPlayers');
  } catch {
    pros = [];
  }
  return composeProScene(picked, pros, now);
}

// picked: [{ team: /teams 的一行, members: 现役成员 }]，已按评分从高到低（不够 100 人时后面可能接着下一页）
export function composeProScene(picked, pros, now = Math.floor(Date.now() / 1000)) {
  const proById = new Map((Array.isArray(pros) ? pros : []).filter((p) => p && p.account_id).map((p) => [p.account_id, p]));

  // 同一个人可能同时被标在两支队里（刚转会，或者同一俱乐部在 OpenDota 里有两个队伍条目）：
  // 每个人只算一次，归到最近打过比赛的那支
  const home = new Map();
  picked.forEach(({ team, members }, order) => {
    for (const m of members) {
      if (!m.account_id) continue;
      const last = Number(team.last_match_time) || 0;
      const cur = home.get(m.account_id);
      if (!cur || last > cur.last || (last === cur.last && order < cur.order)) home.set(m.account_id, { team, member: m, last, order });
    }
  });

  const byTeam = new Map();
  for (const { team, member } of home.values()) {
    if (!byTeam.has(team.team_id)) byTeam.set(team.team_id, { team, members: [] });
    byTeam.get(team.team_id).members.push(member);
  }

  const teams = [...byTeam.values()]
    .sort((a, b) => byRatingDesc(a.team, b.team))
    .map(({ team, members }) => {
      const players = members
        .sort((a, b) => (Number(b.games_played) || 0) - (Number(a.games_played) || 0))
        .map((m) => {
          const pro = proById.get(m.account_id) || {};
          const games = Number(m.games_played) || 0;
          const wins = Number(m.wins) || 0;
          return {
            accountId: String(m.account_id),
            name: m.name || pro.name || pro.personaname || `玩家 ${m.account_id}`,
            avatarUrl: pro.avatarmedium || pro.avatar || '',
            games,
            wins,
            winRate: games > 0 ? Number(((wins / games) * 100).toFixed(1)) : 0
          };
        });
      return {
        teamId: String(team.team_id),
        name: String(team.name),
        tag: String(team.tag || ''),
        logoUrl: String(team.logo_url || ''),
        rating: Math.round(Number(team.rating) || 0),
        wins: Number(team.wins) || 0,
        losses: Number(team.losses) || 0,
        lastMatchTime: Number(team.last_match_time) || 0,
        players
      };
    })
    .filter((t) => t.players.length > 0)
    .map((t, i) => ({ rank: i + 1, ...t }));

  return {
    generatedAt: now,
    source: 'OpenDota',
    activeDays: ACTIVE_DAYS,
    teams,
    total: teams.reduce((n, t) => n + t.players.length, 0)
  };
}

// 展开成一维的选手列表（按队伍排名、队内出场数排序）
export function proScenePlayers(scene) {
  return (scene && Array.isArray(scene.teams) ? scene.teams : []).flatMap((t) => t.players.map((p) => ({ ...p, team: t })));
}

// 距离这支队最近一场职业比赛过了多少天
export function daysSince(unixSec, now = Math.floor(Date.now() / 1000)) {
  return unixSec ? Math.max(0, Math.floor((now - unixSec) / DAY)) : null;
}
