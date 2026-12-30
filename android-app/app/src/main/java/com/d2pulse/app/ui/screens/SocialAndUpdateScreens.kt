package com.d2pulse.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.*
import com.d2pulse.app.network.UpdateChecker
import com.d2pulse.app.ui.components.*
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.launch

@Composable
fun SocialCenterScreen(
    initialTab: String, // "FRIEND" | "FOLLOW" | "PEERS"
    friends: List<EnrichedRelation>,
    follows: List<EnrichedRelation>,
    peers: List<PeerStatItem>,
    peersLoading: Boolean,
    hasPrimaryAccount: Boolean,
    onAddRelation: (String) -> Unit,
    onQuickSaveRelation: (String, String, String) -> Unit, // (type, accountId, name)
    onRemoveRelation: (String, String) -> Unit,
    onOpenPlayer: (String) -> Unit
) {
    val arco = LocalArco.current
    var tab by remember(initialTab) { mutableStateOf(initialTab) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ArcoCard(padding = 8.dp) {
                ArcoSegmented(
                    options = listOf(
                        "FRIEND" to "好友 (${friends.size})",
                        "FOLLOW" to "关注 (${follows.size})",
                        "PEERS" to "队友 (${peers.size})"
                    ),
                    selectedKey = tab,
                    onSelect = { tab = it }
                )
            }
        }

        item {
            ArcoCard {
                when (tab) {
                    "FRIEND" -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("亲友 / 固定开黑好友", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                Text("保存在本机，查看档案时自动展示同队开黑胜率", fontSize = 12.sp, color = arco.text3)
                            }
                            Button(onClick = { onAddRelation("FRIEND") }, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                Text("添加", fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (friends.isEmpty()) {
                            Text("还没有添加好友，可点右上角输入 ID 或从「队友」列表一键添加", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 14.dp))
                        } else {
                            friends.forEach { r ->
                                SocialRelationRow(r, "FRIEND", onOpenPlayer) { onRemoveRelation("FRIEND", r.item.accountId) }
                            }
                        }
                    }

                    "FOLLOW" -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("关注的选手 / 主播 / 高手", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                Text("区分于开黑好友，专门用来追踪大佬与职业选手战绩", fontSize = 12.sp, color = arco.text3)
                            }
                            Button(onClick = { onAddRelation("FOLLOW") }, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                Text("关注", fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (follows.isEmpty()) {
                            Text("暂无关注对象，去「发现」页点职业选手或输入 ID 一键关注", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 14.dp))
                        } else {
                            follows.forEach { r ->
                                SocialRelationRow(r, "FOLLOW", onOpenPlayer) { onRemoveRelation("FOLLOW", r.item.accountId) }
                            }
                        }
                    }

                    else -> {
                        Text("历史同场队友（自动同步主号 OpenDota 记录）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                        Text("展示与主号真实同场过的玩家、同队胜率与对手胜率", fontSize = 12.sp, color = arco.text3)
                        Spacer(Modifier.height(8.dp))
                        when {
                            !hasPrimaryAccount -> Text("请先绑定你的主号 Dota 2 ID，即可自动分析历史队友", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 14.dp))
                            peersLoading -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            }
                            peers.isEmpty() -> Text("暂未拉取到公开同场队友记录", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 14.dp))
                            else -> {
                                val friendIds = friends.map { it.item.accountId }.toSet()
                                val followIds = follows.map { it.item.accountId }.toSet()
                                peers.forEach { pr ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.weight(1f).clickable { onOpenPlayer(pr.accountId) }
                                        ) {
                                            AvatarBadge(pr.personaName, size = 36.dp, circle = true)
                                            Column {
                                                Text(pr.personaName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                                val againstTxt = if (pr.againstGames > 0) " · 对手 ${pr.againstGames}局(${DotaMeta.fmtPct(pr.againstWinRate)})" else ""
                                                Text("同队 ${pr.withGames}局 (${DotaMeta.fmtPct(pr.winRate)})$againstTxt", fontSize = 12.sp, color = arco.text3)
                                            }
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            if (!friendIds.contains(pr.accountId)) {
                                                Text(
                                                    "加好友",
                                                    fontSize = 12.sp,
                                                    color = arco.green,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.clickable { onQuickSaveRelation("FRIEND", pr.accountId, pr.personaName) }
                                                )
                                            } else {
                                                ArcoTag("好友", "green")
                                            }
                                            if (!followIds.contains(pr.accountId)) {
                                                Text(
                                                    "关注",
                                                    fontSize = 12.sp,
                                                    color = arco.blue,
                                                    modifier = Modifier.clickable { onQuickSaveRelation("FOLLOW", pr.accountId, pr.personaName) }
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SocialRelationRow(
    r: EnrichedRelation,
    type: String,
    onOpenPlayer: (String) -> Unit,
    onRemove: () -> Unit
) {
    val arco = LocalArco.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f).clickable { onOpenPlayer(r.item.accountId) }
        ) {
            AvatarBadge(r.personaName, size = 36.dp, circle = true)
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.personaName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    // 段位徽章 + 段位名（和首页卡片一致）；未定级时只有文字
                    RankMedalRow(r.rankTier, null, r.rankShort.ifBlank { "未定级" }, size = 16.dp)
                    if (type == "FOLLOW") ArcoTag("关注", "purple")
                }
                Text(r.item.remark.ifBlank { "ID ${r.item.accountId}" }, fontSize = 12.sp, color = arco.text3)
            }
        }
        Text("移除", fontSize = 12.sp, color = arco.red, modifier = Modifier.clickable { onRemove() })
    }
    HorizontalDivider(color = arco.border, thickness = 0.5.dp)
}

@Composable
fun AppUpdateDialog(
    release: AppReleaseInfo,
    currentVersion: String,
    updater: UpdateChecker,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val arco = LocalArco.current
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var errMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("发现新版本 ${release.tag}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                ArcoTag("v$currentVersion → ${release.tag}", "blue")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(release.releaseNotes.take(420), fontSize = 12.sp, lineHeight = 18.sp, color = arco.text2)
                if (downloading) {
                    Spacer(Modifier.height(4.dp))
                    Text("正在下载安装包 $progress%...", fontSize = 12.sp, color = arco.blue)
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                    )
                }
                if (!errMsg.isNullOrBlank()) {
                    Text(errMsg!!, fontSize = 12.sp, color = arco.red)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !downloading,
                onClick = {
                    if (release.apkUrl.isBlank()) {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.releaseUrl)))
                        }
                        onDismiss()
                        return@Button
                    }
                    downloading = true
                    errMsg = null
                    scope.launch {
                        runCatching {
                            val file = updater.downloadApk(context, release.apkUrl, release.tag) { pct -> progress = pct }
                            updater.launchInstaller(context, file)
                        }.onSuccess {
                            downloading = false
                            onToast("安装包已下载，正在拉起系统安装器")
                            onDismiss()
                        }.onFailure { e ->
                            downloading = false
                            errMsg = "下载失败：${e.message}，可点击下方用浏览器下载"
                        }
                    }
                }
            ) { Text(if (downloading) "下载中..." else "应用内更新") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    enabled = !downloading,
                    onClick = {
                        val url = release.apkUrl.ifBlank { release.releaseUrl }
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        onDismiss()
                    }
                ) { Text("浏览器下载") }
                TextButton(enabled = !downloading, onClick = onDismiss) { Text("稍后") }
            }
        }
    )
}
