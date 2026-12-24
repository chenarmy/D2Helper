// 赛事中心：进行中的职业比赛 / 近期赛果 / 近期赛事。数据来自服务端 /api/esports/*（OpenDota 的 /live、/proMatches、/leagues）。
// OpenDota 没有预告赛程接口，所以只有"进行中"和"已结束"，不编造还没打的赛程。
// 赛事页和赛事详情页共用这里的两样东西：把接口数据整理成一行行能直接画的文字，以及看直播的平台列表。
const api = require('./api');

const OVERVIEW_PATH = '/api/esports/overview';
// 进行中的比赛要摆双方阵容，英雄的缩写 / 底色 / 图标来自英雄列表
const HERO_LIST_PATH = '/api/meta/hero-list';

const leaguePath = (leagueId) => `/api/esports/leagues/${encodeURIComponent(String(leagueId || ''))}`;

// 看直播：跳到各平台的搜索结果（国内在前）。关键词 = 对阵或赛事名。地址和服务端 STREAM_PLATFORMS 保持一致
const STREAM_PLATFORMS = [
  { id: 'douyu', name: '斗鱼', region: '国内', url: (kw) => `https://www.douyu.com/search?keyword=${encodeURIComponent(kw)}` },
  { id: 'huya', name: '虎牙', region: '国内', url: (kw) => `https://www.huya.com/search?searchKeyword=${encodeURIComponent(kw)}` },
  { id: 'bilibili', name: 'B站直播', region: '国内', url: (kw) => `https://search.bilibili.com/live?keyword=${encodeURIComponent(kw)}` },
  { id: 'douyin', name: '抖音', region: '国内', url: (kw) => `https://www.douyin.com/search/${encodeURIComponent(kw)}?type=live` },
  { id: 'twitch', name: 'Twitch', region: '国外', url: () => 'https://www.twitch.tv/directory/game/Dota%202' },
  { id: 'youtube', name: 'YouTube', region: '国外', url: (kw) => `https://www.youtube.com/results?search_query=${encodeURIComponent(`${kw} live`)}` }
];

// 直播搜索关键词：有对阵用对阵，否则用赛事名
function streamKeyword({ leagueName, teamA, teamB }) {
  if (teamA && teamB) return `${teamA} vs ${teamB}`;
  return `Dota2 ${leagueName || ''}`.trim();
}

// 每个平台给关键词拼好的搜索地址
function streamChoices(keyword) {
  const kw = String(keyword || '').trim() || 'Dota2';
  return STREAM_PLATFORMS.map((p) => ({ id: p.id, name: p.name, region: p.region, url: p.url(kw) }));
}

// 看直播的底部弹层：title 是对阵或赛事名
function streamPicker(title, keyword) {
  const kw = String(keyword || '').trim() || 'Dota2';
  return { show: true, title: String(title || ''), keyword: kw, choices: streamChoices(kw) };
}

const num = (v) => (Number.isFinite(Number(v)) ? Number(v) : 0);
const pad2 = (n) => (n < 10 ? '0' : '') + n;
const rawName = (team) => String((team && team.name) || '').trim();
const joinParts = (parts) => parts.filter(Boolean).join(' · ');

// 秒 → m:ss（满一小时是 h:mm:ss）
function fmtClock(sec) {
  const t = Math.max(0, Math.floor(num(sec)));
  const h = Math.floor(t / 3600);
  const m = Math.floor((t % 3600) / 60);
  return `${h ? `${h}:${pad2(m)}` : m}:${pad2(t % 60)}`;
}

// 英雄编号 → 图格子里的缩写、底色、图标；英雄列表还没加载到（空数组）时返回 null，页面据此不摆英雄行
function heroMapOf(list) {
  if (!Array.isArray(list) || !list.length) return null;
  const map = {};
  list.forEach((h) => {
    map[h.heroId] = { heroId: h.heroId, short: h.short || '?', bg: h.bg || '', heroIconUrl: h.heroIconUrl || '' };
  });
  return map;
}

// 三个页签：进行中 / 赛果 / 赛事（OpenDota 没有预告赛程，所以没有"即将开始"）
const TABS = ['live', 'results', 'leagues'];

// 有进行中的比赛就看"进行中"，否则直接看"赛果"
const defaultTab = (liveCount) => (liveCount > 0 ? 'live' : 'results');

// 展开中的系列赛：再点一下收起
const toggleKey = (current, key) => (current === key ? '' : key);

// 进行中的比赛：一张对阵卡。"xx前"和时钟都按当前时间现算，不跟着缓存的数据一起存
function liveCards(live, heroMap) {
  return (live || []).map((g, idx) => {
    const radiantRaw = rawName(g.teamRadiant);
    const direRaw = rawName(g.teamDire);
    const radiant = radiantRaw || '待定';
    const dire = direRaw || '待定';
    const scoreRadiant = num(g.scoreRadiant);
    const scoreDire = num(g.scoreDire);
    const bestOf = num(g.bestOf);
    const heroes = g.heroes || {};
    // 英雄列表没加载到就不摆英雄行；列表里没有的英雄（新英雄）跳过
    const tiles = (ids) => (!heroMap ? [] : (ids || []).map((id) => heroMap[id]).filter(Boolean));
    const heroesRadiant = tiles(heroes.radiant);
    const heroesDire = tiles(heroes.dire);
    return {
      idx,
      matchId: g.matchId,
      leagueName: g.leagueName || '职业比赛',
      tierLabel: g.tierLabel || '',
      radiant,
      dire,
      scoreRadiant,
      scoreDire,
      // 系列赛大比分 = 已经打完的各赢了几局，所以这一局是第 (a + b + 1) 局。
      // 这行小字摆在对阵下面（es-note），中间一栏只留比分，两边队名才有足够的宽度
      sub: joinParts([`第 ${scoreRadiant + scoreDire + 1} 局`, fmtClock(g.gameClock), bestOf ? `BO${bestOf}` : '']),
      killsRadiant: num(g.killsRadiant),
      killsDire: num(g.killsDire),
      spectators: num(g.spectators),
      showHeroes: Boolean(heroesRadiant.length || heroesDire.length),
      heroesRadiant,
      heroesDire,
      streamTitle: `${radiant} vs ${dire}`,
      streamKeyword: g.streamKeyword || streamKeyword({ leagueName: g.leagueName, teamA: radiantRaw, teamB: direRaw })
    };
  });
}

// 系列赛：一行对阵 + 大比分；games 是展开后每一局的文字（新→旧，所以第几局要从后往前数）
// sameLeague = true 用在赛事详情页：那里的系列赛都是同一个赛事，小字里不再重复赛事名
function seriesCards(series, sameLeague = false) {
  return (series || []).map((s) => {
    const a = rawName(s.teamA);
    const b = rawName(s.teamB);
    const teamA = a || '待定';
    const teamB = b || '待定';
    const bestOf = num(s.bestOf);
    const games = s.games || [];
    return {
      key: s.seriesKey,
      leagueId: s.leagueId,
      teamA,
      teamB,
      scoreA: num(s.scoreA),
      scoreB: num(s.scoreB),
      sub: joinParts([sameLeague ? '' : (s.leagueName || '职业比赛'), bestOf > 1 ? `BO${bestOf}` : '单场', api.relativeTime(s.lastTime)]),
      countText: `${games.length} 局`,
      games: games.map((g, i) => ({
        matchId: g.matchId,
        no: `第 ${games.length - i} 局`,
        // A = 天辉队，B = 夜魇队
        winnerName: g.winner === 'A' ? teamA : teamB,
        time: joinParts([fmtClock(g.duration), api.relativeTime(g.startTime)])
      })),
      streamTitle: `${teamA} vs ${teamB}`,
      streamKeyword: streamKeyword({ leagueName: s.leagueName, teamA: a, teamB: b })
    };
  });
}

// 近期赛事列表的一行
function leagueRows(leagues) {
  return (leagues || []).map((c) => ({
    leagueId: c.leagueId,
    name: c.name || '职业比赛',
    tierLabel: c.tierLabel || '',
    sub: joinParts([`${num(c.seriesCount)} 个系列赛`, `${num(c.matchCount)} 场`, `最近 ${api.relativeTime(c.lastTime)}`])
  }));
}

// 赛事详情页顶部：名称 + 场数统计
function leagueHead(league) {
  const lg = league || {};
  return {
    name: lg.name || '赛事',
    tierLabel: lg.tierLabel || '',
    sub: joinParts([`${num(lg.seriesCount)} 个系列赛`, `${num(lg.matchCount)} 场`, lg.lastTime ? `最近一场 ${api.relativeTime(lg.lastTime)}` : ''])
  };
}

// 发现页入口卡的副标题
function entrySub(overview) {
  const d = overview || {};
  const count = Array.isArray(d.live) ? d.live.length : 0;
  return count ? `${count} 场职业比赛进行中 · 近期赛果` : '近期赛果 · 赛事列表';
}

// 接口数据是否可用（缓存里可能是旧结构或缺字段）
const usableOverview = (d) => Boolean(d) && Array.isArray(d.live) && Array.isArray(d.series);
const usableLeague = (d) => Boolean(d) && Array.isArray(d.series);

module.exports = {
  OVERVIEW_PATH,
  HERO_LIST_PATH,
  leaguePath,
  STREAM_PLATFORMS,
  streamKeyword,
  streamChoices,
  streamPicker,
  fmtClock,
  heroMapOf,
  TABS,
  defaultTab,
  toggleKey,
  liveCards,
  seriesCards,
  leagueRows,
  leagueHead,
  entrySub,
  usableOverview,
  usableLeague
};
