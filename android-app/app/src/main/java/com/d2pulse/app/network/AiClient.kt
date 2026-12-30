package com.d2pulse.app.network

import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class AiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    companion object {
        fun chatCompletionsUrl(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.endsWith("/chat/completions") -> clean
                clean.endsWith("/v4") || clean.endsWith("/v1") -> "$clean/chat/completions"
                else -> "$clean/v1/chat/completions"
            }
        }
    }

    suspend fun testConnection(profile: LlmProfile): Long {
        if (profile.apiKey.isBlank()) throw IllegalArgumentException("请先填写 ${profile.name} API Key")
        val start = System.currentTimeMillis()
        chat(
            profile = profile,
            systemPrompt = "你是一个连通性测试助手。",
            userPrompt = "请仅回复 OK",
            maxTokens = 16
        )
        return System.currentTimeMillis() - start
    }

    suspend fun analyzeWeekly(profile: LlmProfile, cards: List<BoundAccountCard>): String {
        val summary = cards.joinToString("\n") { c ->
            val recent10 = c.recentMatches.take(10)
            val w = if (recent10.isNotEmpty()) recent10.count { it.win } else c.weekWin
            val l = if (recent10.isNotEmpty()) recent10.size - w else c.weekLose
            val t = w + l
            val wr = DotaMeta.fmtPct(DotaMeta.calcPct(w, t))
            val recent = (if (recent10.isNotEmpty()) recent10.map { it.win } else c.recentOutcomes)
                .joinToString("") { if (it) "胜" else "负" }
            "- ${c.personaName}(${c.account.alias}, ${c.rankShort}, 估算天梯分约 ${c.displayMmr ?: "--"}): 最近 10 场 ${w}胜${l}负 (胜率 $wr), 近期序列: $recent"
        }
        return chat(
            profile = profile,
            systemPrompt = "你是资深 Dota 2 冠绝教练与数据分析师，语言精炼直接、有洞察力，用中文输出，不超过 220 字。",
            userPrompt = "以下是玩家已绑定账号的最近 10 场天梯战绩汇总：\n$summary\n\n请给出：1）近期状态一句话定性；2）账号分工/连胜连败心态建议；3）下阶段上分行动建议（2条）。"
        )
    }

    suspend fun analyzePlayer(
        profile: LlmProfile,
        ov: PlayerOverview,
        modeLabel: String,
        radar: RadarData?,
        heroes: List<HeroStatItem>
    ): String {
        val recentStr = ov.matches.take(10).joinToString("；") { m ->
            "${m.heroName}(${if (m.win) "胜" else "负"} ${m.kills}/${m.deaths}/${m.assists}, ${m.party}, ${m.duration})"
        }
        val radarStr = if (radar != null) {
            radar.labels.zip(radar.values).joinToString("，") { (l, v) -> "$l ${DotaMeta.fmt1(v)}" }
        } else "暂未加载"
        val heroStr = if (heroes.isNotEmpty()) {
            heroes.take(6).joinToString("，") { "${it.name}(${it.games}场 ${DotaMeta.fmtPct(it.winRate)})" }
        } else "暂未加载"
        val peerStr = ov.peerWithMe?.let {
            "与我主号同队开黑 ${it.total}场 ${it.wins}胜${it.losses}负 (${DotaMeta.fmtPct(it.winRate)})"
        } ?: "无"

        val prompt = """
            玩家：${ov.personaName}（ID ${ov.accountId}）
            段位：${ov.rankName}，估算天梯分约：${ov.displayMmr ?: "未知"}
            当前筛选模式：$modeLabel，总场次 ${ov.totalMatches}，总胜率 ${DotaMeta.fmtPct(ov.winRate)}
            近20场：${ov.evaluation.wins}胜 ${ov.evaluation.losses}负，均KDA ${ov.evaluation.kdaText}，系统评分 ${DotaMeta.fmt1(ov.evaluation.rating)}/5.0
            六维能力：$radarStr
            常用英雄：$heroStr
            开黑关系：$peerStr
            最近10局：$recentStr

            请从冠绝教练视角输出精炼分析（不超过 280 字）：
            1. 近期打法画像与核心亮点
            2. 最需要改进的 1~2 个短板（结合阵亡/KDA/英雄池）
            3. 针对性上分建议与推荐练习英雄
        """.trimIndent()

        return chat(
            profile = profile,
            systemPrompt = "你是资深 Dota 2 冠绝教练，擅长通过战绩、KDA、六维雷达与英雄池给出客观犀利且可落地的复盘建议。用清晰分点中文输出，不要使用复杂 Markdown 表格。",
            userPrompt = prompt
        )
    }

    suspend fun analyzeMatch(profile: LlmProfile, d: MatchDetail): String {
        fun fmtTeam(list: List<MatchPlayerDetail>): String = list.joinToString("\n") { p ->
            val takenStr = p.damageTaken?.let { "${DotaMeta.fmt1(it / 1000.0)}k" } ?: "--"
            "- ${p.heroName}(${p.name}): ${p.kills}/${p.deaths}/${p.assists}, 经济 ${DotaMeta.fmt1(p.netWorth / 1000.0)}k, GPM ${p.gpm}, 正反补 ${p.lastHits}/${p.denies}, 输出 ${DotaMeta.fmt1(p.heroDamage / 1000.0)}k(${DotaMeta.fmtPct(p.dmgSharePct)}), 承伤 $takenStr, 推塔 ${DotaMeta.fmt1(p.towerDamage / 1000.0)}k, 参战 ${DotaMeta.fmtPct(p.killParticipation)}, 出装: ${p.items.joinToString("/") { it.name }}"
        }
        val prompt = """
            对局 ID：${d.matchId} | 模式：${d.mode} | 时长：${d.duration}
            赛果：${if (d.radiantWin) "天辉胜利" else "夜魇胜利"}（人头比 ${d.radiantScore} : ${d.direScore}）
            【天辉方】
            ${fmtTeam(d.radiant)}
            【夜魇方】
            ${fmtTeam(d.dire)}

            请复盘本局比赛（不超过 280 字）：
            1. 胜负核心转折点与双方阵容/节奏对比
            2. 本场 MVP 与发挥欠佳位置点评
            3. 败方最值得调整的出装或打法建议
        """.trimIndent()

        return chat(
            profile = profile,
            systemPrompt = "你是专业 Dota 2 赛事解说与复盘教练，语言犀利客观、切中要害，用分点中文输出。",
            userPrompt = prompt
        )
    }

    suspend fun analyzeMeta(profile: LlmProfile, roleLabel: String, list: List<MetaHeroItem>): String {
        val topStr = list.take(12).joinToString("\n") { h ->
            "- ${h.name}(${h.role}): 胜率 ${DotaMeta.fmtPct(h.winRate)}, 高分局样本 ${h.picks}场"
        }
        return chat(
            profile = profile,
            systemPrompt = "你是 Dota 2 版本研究分析师，用简洁分点中文给出实战上分指南，不超过 240 字。",
            userPrompt = "当前超凡/冠绝分段「$roleLabel」胜率榜前 12 名如下：\n$topStr\n\n请总结：1）当前版本核心节奏特点；2）最推荐练的 3 个上分英雄及理由；3）Ban/Pick 克制思路。"
        )
    }

    suspend fun chat(
        profile: LlmProfile,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 700
    ): String = withContext(Dispatchers.IO) {
        if (profile.apiKey.isBlank()) {
            throw IllegalArgumentException("请先在「我的 → AI 模型设置」中填写 ${profile.name} API Key")
        }
        val url = chatCompletionsUrl(profile.baseUrl)
        val bodyObj = buildJsonObject {
            put("model", profile.model.trim().ifBlank { "deepseek-chat" })
            put("temperature", 0.6)
            put("max_tokens", maxTokens)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                }
                addJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                }
            }
        }
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${profile.apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(bodyObj.toString().toRequestBody(jsonMedia))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    json.parseToJsonElement(raw).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                throw RuntimeException(errMsg ?: "AI 请求失败 (${resp.code})")
            }
            val root = json.parseToJsonElement(raw).jsonObject
            val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                ?.trim()
            if (content.isNullOrBlank()) throw RuntimeException("AI 返回内容为空")
            content
        }
    }
}
