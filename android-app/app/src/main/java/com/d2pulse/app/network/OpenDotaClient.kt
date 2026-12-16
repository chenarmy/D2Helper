package com.d2pulse.app.network

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

class OpenDotaClient(
    private val baseUrlProvider: () -> String,
    private val apiKeyProvider: () -> String
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private data class CacheEntry(val body: String, val expiresAt: Long)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private fun buildUrl(path: String, query: Map<String, String> = emptyMap()): String {
        val rawBase = baseUrlProvider().trim().trimEnd('/').ifBlank { "https://api.opendota.com/api" }
        val urlBuilder = "$rawBase$path".toHttpUrlOrNull()?.newBuilder()
            ?: throw IllegalArgumentException("无效的 API 地址: $rawBase")
        query.forEach { (k, v) -> if (v.isNotBlank()) urlBuilder.addQueryParameter(k, v) }
        val key = apiKeyProvider().trim()
        if (key.isNotBlank()) urlBuilder.addQueryParameter("api_key", key)
        return urlBuilder.build().toString()
    }

    private suspend fun getJson(path: String, query: Map<String, String> = emptyMap(), ttlMs: Long = 240_000L): JsonElement =
        withContext(Dispatchers.IO) {
            val url = buildUrl(path, query)
            val now = System.currentTimeMillis()
            cache[url]?.let { if (now < it.expiresAt) return@withContext json.parseToJsonElement(it.body) }

            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "D2Pulse-Android/1.0")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 429) throw RuntimeException("OpenDota 请求频率受限，请稍后再试")
                if (!resp.isSuccessful) throw RuntimeException("接口请求失败 (${resp.code})")
                val text = resp.body?.string().orEmpty()
                if (ttlMs > 0) cache[url] = CacheEntry(text, now + ttlMs)
                json.parseToJsonElement(text)
            }
        }

    suspend fun refreshPlayer(accountId: String) = withContext(Dispatchers.IO) {
        val url = buildUrl("/players/$accountId/refresh")
        val req = Request.Builder()
            .url(url)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        runCatching { client.newCall(req).execute().close() }
        cache.keys.removeIf { it.contains("/players/$accountId") }
    }

    private fun modeQuery(mode: GameModeFilter): Map<String, String> = when (mode) {
        GameModeFilter.RANKED -> mapOf("lobby_type" to "7")
        GameModeFilter.NORMAL -> mapOf("lobby_type" to "0")
        GameModeFilter.TURBO -> mapOf("game_mode" to "23", "significant" to "0")
        GameModeFilter.LEAGUE -> mapOf("lobby_type" to "1")
    }

    suspend fun loadBoundAccountCards(accounts: List<BoundAccount>): List<BoundAccountCard> = coroutineScope {
        accounts.map { acc ->
            async {
                val profDef = async { runCatching { getJson("/players/${acc.accountId}") }.getOrNull() }
                val wlDef = async {
                    runCatching { getJson("/players/${acc.accountId}/wl", mapOf("date" to "7", "lobby_type" to "7")) }.getOrNull()
                }
                val matchDef = async {
                    runCatching { getJson("/players/${acc.accountId}/matches", mapOf("limit" to "8", "lobby_type" to "7")) }.getOrNull()
                }
                val prof = profDef.await()?.jsonObject
                val wl = wlDef.await()?.jsonObject
                val matches = matchDef.await()?.jsonArray ?: JsonArray(emptyList())

                val profileObj = prof?.get("profile")?.jsonObject
                val rank = DotaMeta.decodeRankTier(prof?.intOrNull("rank_tier"), prof?.intOrNull("leaderboard_rank"))
                val outcomes = matches.take(8).mapNotNull { el ->
                    val o = el.jsonObject
                    val slot = o.intOrNull("player_slot") ?: return@mapNotNull null
                    val radWin = o.boolOrNull("radiant_win") ?: false
                    if (slot < 128) radWin else !radWin
                }

                BoundAccountCard(
                    account = acc,
                    personaName = profileObj?.strOrNull("personaname") ?: "玩家 ${acc.accountId}",
                    rankShort = rank.rankShort,
                    rankTag = rank.tag,
                    displayMmr = acc.manualMmr ?: rank.estimatedMmr,
                    weekWin = wl?.intOrNull("win") ?: 0,
                    weekLose = wl?.intOrNull("lose") ?: 0,
                    recentOutcomes = outcomes
                )
            }
        }.awaitAll()
    }

    suspend fun loadRelationsEnriched(items: List<RelationItem>): List<EnrichedRelation> = coroutineScope {
        items.map { item ->
            async {
                val prof = runCatching { getJson("/players/${item.accountId}") }.getOrNull()?.jsonObject
                val rank = DotaMeta.decodeRankTier(prof?.intOrNull("rank_tier"), prof?.intOrNull("leaderboard_rank"))
                val name = prof?.get("profile")?.jsonObject?.strOrNull("personaname") ?: "玩家 ${item.accountId}"
                EnrichedRelation(item, name, rank.rankShort, rank.tag)
            }
        }.awaitAll()
    }

    suspend fun searchPlayers(query: String): List<SearchCandidate> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val directId = DotaMeta.normalizeAccountId(q)
        if (directId != null) {
            val prof = runCatching { getJson("/players/$directId") }.getOrNull()?.jsonObject
            val rank = DotaMeta.decodeRankTier(prof?.intOrNull("rank_tier"), prof?.intOrNull("leaderboard_rank"))
            val name = prof?.get("profile")?.jsonObject?.strOrNull("personaname") ?: "玩家 $directId"
            return listOf(SearchCandidate(directId, name, rank.rankShort, exact = true))
        }
        val arr = getJson("/search", mapOf("q" to q), ttlMs = 120_000L).jsonArray
        return arr.take(12).mapNotNull { el ->
            val o = el.jsonObject
            val id = o.longOrNull("account_id")?.toString() ?: return@mapNotNull null
            val name = o.strOrNull("personaname") ?: "玩家 $id"
            SearchCandidate(id, name, exact = false)
        }
    }

    suspend fun loadPlayerOverview(
        accountId: String,
        mode: GameModeFilter,
        boundAccount: BoundAccount?,
        primaryAccountId: String?
    ): PlayerOverview = coroutineScope {
        val q = modeQuery(mode)
        val profDef = async { getJson("/players/$accountId") }
        val modeWlDef = async { runCatching { getJson("/players/$accountId/wl", q) }.getOrNull() }
        val allWlDef = async { runCatching { getJson("/players/$accountId/wl") }.getOrNull() }
        val matchesDef = async {
            runCatching { getJson("/players/$accountId/matches", q + ("limit" to "20")) }.getOrNull()
        }
        val peerDef = async {
            if (!primaryAccountId.isNullOrBlank() && primaryAccountId != accountId) {
                runCatching {
                    getJson("/players/$primaryAccountId/wl", mapOf("included_account_id" to accountId))
                }.getOrNull()
            } else null
        }

        val prof = profDef.await().jsonObject
        val profileObj = prof["profile"]?.jsonObject
        val rank = DotaMeta.decodeRankTier(prof.intOrNull("rank_tier"), prof.intOrNull("leaderboard_rank"))

        val mWl = modeWlDef.await()?.jsonObject
        val aWl = allWlDef.await()?.jsonObject
        val modeWin = mWl?.intOrNull("win") ?: 0
        val modeLose = mWl?.intOrNull("lose") ?: 0
        val modeTotal = modeWin + modeLose
        val modeWr = if (modeTotal > 0) ((modeWin * 1000.0 / modeTotal).roundToInt() / 10.0) else 0.0

        val allTotal = (aWl?.intOrNull("win") ?: 0) + (aWl?.intOrNull("lose") ?: 0)
        val rawMatches = matchesDef.await()?.jsonArray ?: JsonArray(emptyList())
        val matches = rawMatches.mapNotNull { parseMatchSummary(it.jsonObject) }
        val evaluation = DotaMeta.evaluateRecent(matches)

        val hasProfile = profileObj?.longOrNull("account_id") != null
        val isPublic = hasProfile && (allTotal > 0 || matches.isNotEmpty())

        val peerObj = peerDef.await()?.jsonObject
        val peerWithMe = if (peerObj != null) {
            val pw = peerObj.intOrNull("win") ?: 0
            val pl = peerObj.intOrNull("lose") ?: 0
            if (pw + pl > 0) {
                PeerWithMe(pw, pl, pw + pl, ((pw * 1000.0 / (pw + pl)).roundToInt() / 10.0))
            } else null
        } else null

        PlayerOverview(
            accountId = accountId,
            isPublic = isPublic,
            personaName = profileObj?.strOrNull("personaname") ?: "玩家 $accountId",
            rankName = rank.rankName,
            rankShort = rank.rankShort,
            rankTag = rank.tag,
            displayMmr = boundAccount?.manualMmr ?: rank.estimatedMmr,
            manualMmr = boundAccount?.manualMmr,
            totalMatches = modeTotal,
            wins = modeWin,
            winRate = modeWr,
            evaluation = evaluation,
            matches = matches,
            peerWithMe = peerWithMe
        )
    }

    suspend fun loadPlayerRadar(accountId: String, mode: GameModeFilter, range: String): RadarData = coroutineScope {
        val base = modeQuery(mode).toMutableMap()
        if (range != "all") base["limit"] = range
        val totalsDef = async { runCatching { getJson("/players/$accountId/totals", base, 600_000L) }.getOrNull() }
        val wlDef = async { runCatching { getJson("/players/$accountId/wl", base, 600_000L) }.getOrNull() }

        val totalsArr = totalsDef.await()?.jsonArray ?: JsonArray(emptyList())
        val map = mutableMapOf<String, Double>()
        for (el in totalsArr) {
            val o = el.jsonObject
            val field = o.strOrNull("field") ?: continue
            val n = o.doubleOrNull("n") ?: 0.0
            val sum = o.doubleOrNull("sum") ?: 0.0
            if (n > 0) map[field] = sum / n
        }
        val wl = wlDef.await()?.jsonObject
        val w = wl?.intOrNull("win") ?: 0
        val l = wl?.intOrNull("lose") ?: 0
        val wr = if (w + l > 0) (w * 100.0 / (w + l)) else 50.0
        DotaMeta.computeRadar(map, wr)
    }

    suspend fun loadPlayerHeroes(accountId: String, mode: GameModeFilter): List<HeroStatItem> {
        val arr = getJson("/players/$accountId/heroes", modeQuery(mode), 600_000L).jsonArray
        return arr.mapNotNull { el ->
            val o = el.jsonObject
            val heroId = o.intOrNull("hero_id") ?: return@mapNotNull null
            val games = o.intOrNull("games") ?: 0
            if (games <= 0) return@mapNotNull null
            val win = o.intOrNull("win") ?: 0
            val meta = DotaMeta.getHero(heroId)
            HeroStatItem(
                heroId = heroId,
                name = meta.name,
                short = meta.short,
                colorHex = meta.colorHex,
                heroIconUrl = DotaMeta.heroIconUrl(heroId),
                games = games,
                wins = win,
                winRate = ((win * 1000.0 / games).roundToInt() / 10.0)
            )
        }.take(20)
    }

    suspend fun loadPlayerPeers(accountId: String): List<PeerStatItem> {
        val arr = getJson("/players/$accountId/peers", emptyMap(), 600_000L).jsonArray
        return arr.take(20).mapNotNull { el ->
            val o = el.jsonObject
            val id = o.longOrNull("account_id")?.toString() ?: return@mapNotNull null
            val games = o.intOrNull("with_games") ?: 0
            val wins = o.intOrNull("with_win") ?: 0
            val wr = if (games > 0) ((wins * 1000.0 / games).roundToInt() / 10.0) else 0.0
            val ag = o.intOrNull("against_games") ?: 0
            val aw = o.intOrNull("against_win") ?: 0
            val awr = if (ag > 0) ((aw * 1000.0 / ag).roundToInt() / 10.0) else 0.0
            PeerStatItem(id, o.strOrNull("personaname") ?: "玩家 $id", games, wins, wr, ag, aw, awr)
        }
    }

    suspend fun loadMatchDetail(matchId: String): MatchDetail {
        val o = getJson("/matches/$matchId", emptyMap(), ttlMs = 86_400_000L).jsonObject
        val players = o["players"]?.jsonArray ?: JsonArray(emptyList())
        val radScoreRaw = o.intOrNull("radiant_score")
        val direScoreRaw = o.intOrNull("dire_score")
        val radWin = o.boolOrNull("radiant_win") ?: false

        val rawList = players.map { el ->
            val p = el.jsonObject
            val slot = p.intOrNull("player_slot") ?: 0
            val heroId = p.intOrNull("hero_id") ?: 0
            val hero = DotaMeta.getHero(heroId)
            val accId = p.longOrNull("account_id")?.toString()
            val items = listOf("item_0", "item_1", "item_2", "item_3", "item_4", "item_5")
                .mapNotNull { DotaMeta.getItemShortName(p.intOrNull(it) ?: 0) }
                .toMutableList()
            if ((p.intOrNull("aghanims_scepter") ?: 0) > 0) items.add("A杖")
            if ((p.intOrNull("aghanims_shard") ?: 0) > 0) items.add("魔晶")

            val dmgTakenObj = p["damage_taken"] as? JsonObject
            val dmgTaken: Int? = dmgTakenObj?.values?.sumOf { (it as? JsonPrimitive)?.intOrNull ?: 0 }
            val tfp = p.doubleOrNull("teamfight_participation")?.let { it * 100.0 }

            Triple(
                slot,
                tfp,
                MatchPlayerDetail(
                    accountId = accId,
                    isPublic = accId != null,
                    name = p.strOrNull("personaname") ?: (if (accId != null) "玩家 $accId" else "匿名玩家"),
                    heroName = hero.name,
                    heroShort = hero.short,
                    heroColorHex = hero.colorHex,
                    heroIconUrl = DotaMeta.heroIconUrl(heroId),
                    level = p.intOrNull("level") ?: 1,
                    kills = p.intOrNull("kills") ?: 0,
                    deaths = p.intOrNull("deaths") ?: 0,
                    assists = p.intOrNull("assists") ?: 0,
                    gpm = p.intOrNull("gold_per_min") ?: 0,
                    xpm = p.intOrNull("xp_per_min") ?: 0,
                    netWorth = p.intOrNull("net_worth") ?: (p.intOrNull("total_gold") ?: 0),
                    lastHits = p.intOrNull("last_hits") ?: 0,
                    denies = p.intOrNull("denies") ?: 0,
                    heroDamage = p.intOrNull("hero_damage") ?: 0,
                    damageTaken = dmgTaken,
                    towerDamage = p.intOrNull("tower_damage") ?: 0,
                    heroHealing = p.intOrNull("hero_healing") ?: 0,
                    obsPlaced = p.intOrNull("obs_placed") ?: 0,
                    senPlaced = p.intOrNull("sen_placed") ?: 0,
                    items = items.take(6)
                )
            )
        }

        val radRaw = rawList.filter { it.first < 128 }
        val direRaw = rawList.filter { it.first >= 128 }
        val radScore = radScoreRaw ?: radRaw.sumOf { it.third.kills }
        val direScore = direScoreRaw ?: direRaw.sumOf { it.third.kills }
        val radTotalDmg = radRaw.sumOf { it.third.heroDamage }.coerceAtLeast(1)
        val direTotalDmg = direRaw.sumOf { it.third.heroDamage }.coerceAtLeast(1)

        val allPlayersTmp = rawList.map { (slot, tfp, pl) ->
            val teamScore = (if (slot < 128) radScore else direScore).coerceAtLeast(1)
            val teamDmg = if (slot < 128) radTotalDmg else direTotalDmg
            val kp = tfp ?: (((pl.kills + pl.assists) * 100.0) / teamScore).coerceAtMost(100.0)
            val share = (pl.heroDamage * 100.0) / teamDmg
            slot to pl.copy(killParticipation = kp, dmgSharePct = share)
        }

        val maxHeroDmg = allPlayersTmp.maxOfOrNull { it.second.heroDamage } ?: 0
        val maxDmgTaken = allPlayersTmp.mapNotNull { it.second.damageTaken }.maxOrNull() ?: 0
        val maxTowerDmg = allPlayersTmp.maxOfOrNull { it.second.towerDamage } ?: 0

        fun scorePerf(p: MatchPlayerDetail): Double {
            val kda = (p.kills + p.assists).toDouble() / max(p.deaths, 1)
            return kda * 12.0 + p.heroDamage / 2500.0 + p.towerDamage / 1200.0 + p.killParticipation * 0.25 + p.gpm / 80.0
        }
        val winSide = allPlayersTmp.filter { (it.first < 128) == radWin }
        val loseSide = allPlayersTmp.filter { (it.first < 128) != radWin }
        val mvpSlot = winSide.maxByOrNull { scorePerf(it.second) }?.first
        val soulSlot = loseSide.maxByOrNull { scorePerf(it.second) }?.first

        val badged = allPlayersTmp.map { (slot, pl) ->
            val tags = mutableListOf<String>()
            if (slot == mvpSlot) tags.add("MVP")
            if (slot == soulSlot) tags.add("魂")
            if (maxHeroDmg > 0 && pl.heroDamage == maxHeroDmg) tags.add("输出王")
            if (maxDmgTaken > 0 && pl.damageTaken == maxDmgTaken) tags.add("承伤王")
            if (maxTowerDmg > 1500 && pl.towerDamage == maxTowerDmg) tags.add("推塔王")
            slot to pl.copy(badges = tags.take(2))
        }

        val radiant = badged.filter { it.first < 128 }.map { it.second }
        val dire = badged.filter { it.first >= 128 }.map { it.second }
        val lobby = o.intOrNull("lobby_type") ?: 0
        val gm = o.intOrNull("game_mode") ?: 0
        val modeLabel = when {
            lobby == 7 -> "天梯匹配"
            gm == 23 -> "加速模式"
            else -> "普通对局"
        }
        return MatchDetail(
            matchId = matchId,
            radiantWin = radWin,
            radiantScore = radScore,
            direScore = direScore,
            duration = DotaMeta.formatDuration(o.intOrNull("duration") ?: 0),
            ago = DotaMeta.formatRelativeTime(o.longOrNull("start_time") ?: 0L),
            mode = modeLabel,
            radiantNetWorth = radiant.sumOf { it.netWorth },
            direNetWorth = dire.sumOf { it.netWorth },
            radiantHeroDamage = radiant.sumOf { it.heroDamage },
            direHeroDamage = dire.sumOf { it.heroDamage },
            radiantTowerDamage = radiant.sumOf { it.towerDamage },
            direTowerDamage = dire.sumOf { it.towerDamage },
            radiant = radiant,
            dire = dire
        )
    }

    suspend fun loadMetaHeroes(roleFilter: String): List<MetaHeroItem> {
        val arr = getJson("/heroStats", emptyMap(), ttlMs = 3_600_000L * 4).jsonArray
        return arr.mapNotNull { el ->
            val o = el.jsonObject
            val id = o.intOrNull("id") ?: return@mapNotNull null
            val meta = DotaMeta.getHero(id, o.strOrNull("localized_name"))
            val roles = o["roles"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull } ?: emptyList()
            val role = if (roles.contains("Support") && !roles.contains("Carry")) "辅助" else "核心"
            val picks = (o.intOrNull("7_pick") ?: 0) + (o.intOrNull("8_pick") ?: 0)
            val wins = (o.intOrNull("7_win") ?: 0) + (o.intOrNull("8_win") ?: 0)
            if (picks < 200) return@mapNotNull null
            MetaHeroItem(
                heroId = id,
                name = meta.name,
                short = meta.short,
                colorHex = meta.colorHex,
                heroIconUrl = DotaMeta.heroIconUrl(id),
                role = role,
                picks = picks,
                winRate = ((wins * 1000.0 / picks).roundToInt() / 10.0)
            )
        }
            .filter { roleFilter == "all" || (roleFilter == "core" && it.role == "核心") || (roleFilter == "support" && it.role == "辅助") }
            .sortedByDescending { it.winRate }
            .take(30)
    }

    private fun parseMatchSummary(o: JsonObject): MatchSummary? {
        val matchId = o.longOrNull("match_id")?.toString() ?: return null
        val slot = o.intOrNull("player_slot") ?: 0
        val radWin = o.boolOrNull("radiant_win") ?: false
        val win = if (slot < 128) radWin else !radWin
        val k = o.intOrNull("kills") ?: 0
        val d = o.intOrNull("deaths") ?: 0
        val a = o.intOrNull("assists") ?: 0
        val kda = (k + a).toDouble() / max(d, 1)
        val hero = DotaMeta.getHero(o.intOrNull("hero_id") ?: 0)
        val partySize = o.intOrNull("party_size") ?: 1
        val avgRank = DotaMeta.decodeRankTier(o.intOrNull("average_rank"))
        return MatchSummary(
            matchId = matchId,
            win = win,
            heroId = hero.id,
            heroName = hero.name,
            heroShort = hero.short,
            heroColorHex = hero.colorHex,
            heroIconUrl = DotaMeta.heroIconUrl(hero.id),
            kills = k,
            deaths = d,
            assists = a,
            kdaText = String.format("%.1f", kda),
            duration = DotaMeta.formatDuration(o.intOrNull("duration") ?: 0),
            ago = DotaMeta.formatRelativeTime(o.longOrNull("start_time") ?: 0L),
            party = if (partySize <= 1) "单排" else "${partySize}人开黑",
            avgRankShort = if (avgRank.rankShort == "未定级") "-" else avgRank.rankShort,
            mvp = win && kda >= 6.5 && (k + a) >= 16
        )
    }

    private fun JsonObject.strOrNull(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

    private fun JsonObject.intOrNull(k: String): Int? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.intOrNull

    private fun JsonObject.longOrNull(k: String): Long? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.longOrNull

    private fun JsonObject.doubleOrNull(k: String): Double? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.doubleOrNull

    private fun JsonObject.boolOrNull(k: String): Boolean? =
        (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.booleanOrNull
}
