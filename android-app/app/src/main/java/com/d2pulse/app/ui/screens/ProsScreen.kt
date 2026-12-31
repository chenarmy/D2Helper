package com.d2pulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.ProScene
import com.d2pulse.app.model.ProTeam
import com.d2pulse.app.ui.components.ArcoCard
import com.d2pulse.app.ui.components.AvatarImage
import com.d2pulse.app.ui.components.EmptyState
import com.d2pulse.app.ui.components.ListRow
import com.d2pulse.app.ui.components.RowDivider
import com.d2pulse.app.ui.components.Skeleton
import com.d2pulse.app.ui.components.SkeletonLine
import com.d2pulse.app.ui.theme.LocalArco

/**
 * 职业选手榜：最近还在打职业比赛的强队及其现役阵容（约 100 人，每天同步）。按队伍分组，可以按选手或队伍搜索。
 */
@Composable
fun ProsScreen(scene: ProScene?, onOpenPlayer: (String) -> Unit) {
    val arco = LocalArco.current
    var query by remember { mutableStateOf("") }
    val q = query.trim().lowercase()
    val cards = remember(scene, q) {
        (scene?.teams ?: emptyList()).filter { t ->
            q.isBlank() || t.name.lowercase().contains(q) || t.players.any { it.name.lowercase().contains(q) }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            singleLine = true,
            placeholder = { Text("搜索选手或队伍", fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = arco.text3) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, contentDescription = "清除搜索", tint = arco.text3) }
                }
            },
            shape = RoundedCornerShape(14.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
        )
        val meta = scene?.takeIf { it.teams.isNotEmpty() }?.let {
            val base = "共 ${it.total} 人 · ${it.teams.size} 支队"
            if (it.generatedAt > 0L) "$base · 按队伍评分排序 · ${DotaMeta.whenText(it.generatedAt, "")}更新" else "$base · 内置名单"
        }
        if (meta != null) {
            Text(
                meta,
                fontSize = 12.sp,
                color = arco.text3,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        when {
            scene == null || scene.teams.isEmpty() -> Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(3) {
                    ArcoCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Skeleton(Modifier.size(32.dp), radius = 8.dp)
                            Column {
                                SkeletonLine(140.dp)
                                Spacer(Modifier.height(6.dp))
                                SkeletonLine(220.dp)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Skeleton(Modifier.size(36.dp), radius = 18.dp)
                            SkeletonLine(110.dp)
                        }
                    }
                }
                Text("正在加载职业选手…", fontSize = 12.sp, color = arco.text3, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }

            cards.isEmpty() -> ArcoCard(Modifier.padding(12.dp)) {
                EmptyState(title = "没有匹配的选手或队伍", text = "换个名字或队伍试试")
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                cards.forEach { team -> item { TeamCard(team, onOpenPlayer) } }
            }
        }
    }
}

@Composable
private fun TeamCard(team: ProTeam, onOpenPlayer: (String) -> Unit) {
    val arco = LocalArco.current
    ArcoCard(padding = 0.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            if (team.rank in 1..3) arco.gold.copy(alpha = 0.13f) else Color.Transparent,
                            Color.Transparent
                        )
                    )
                )
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 队标放在"对角一半白、一半灰"的小方块里：队标有的按白底设计、有的按深色底设计，这样两种都看得见
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFFC4BEB5)))),
                contentAlignment = Alignment.Center
            ) {
                if (team.logoUrl.isNotBlank()) {
                    SubcomposeAsyncImage(
                        model = team.logoUrl,
                        contentDescription = team.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(3.dp),
                        loading = {},
                        error = { LogoText(team) }
                    )
                } else {
                    LogoText(team)
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (team.rank > 0) {
                        Text(
                            "${team.rank}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (team.rank <= 3) Color(0xFF1A1408) else arco.text2,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (team.rank <= 3) arco.gold else arco.fill2)
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                    Text(
                        team.name,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = arco.text1,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val last = if (team.lastMatchTime > 0L) " · 最近一场 ${DotaMeta.whenText(team.lastMatchTime, "")}" else ""
                // 胜 / 负一律写成"x 胜 / y 负"
                Text(
                    "评分 ${team.rating} · ${team.wins} 胜 / ${team.losses} 负$last",
                    fontSize = 12.sp,
                    color = arco.text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        RowDivider()
        Column(Modifier.padding(horizontal = 12.dp)) {
            team.players.forEach { p ->
                ListRow(
                    title = p.name,
                    sub = if (p.games > 0) "同队 ${p.games} 场 · 胜率 ${DotaMeta.fmtPct(p.winRate)}" else "",
                    onClick = { onOpenPlayer(p.accountId) },
                    leading = { AvatarImage(p.avatarUrl, p.name, size = 36.dp) }
                )
            }
        }
    }
}

@Composable
private fun LogoText(team: ProTeam) {
    Text(
        text = team.tag.ifBlank { team.name }.filter { it.isLetterOrDigit() }.take(3).uppercase().ifBlank { "?" },
        fontSize = 12.sp,
        fontWeight = FontWeight.ExtraBold,
        color = Color(0xFF1A1715),
        maxLines = 1
    )
}
