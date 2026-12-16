package com.d2pulse.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.data.LocalStore
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.model.*
import com.d2pulse.app.network.AiClient
import com.d2pulse.app.network.OpenDotaClient
import com.d2pulse.app.ui.components.*
import com.d2pulse.app.ui.theme.D2PulseTheme
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.launch

sealed interface Route {
    data object Home : Route
    data object Explore : Route
    data object Mine : Route
    data class Player(val accountId: String) : Route
    data class Match(val matchId: String) : Route
    data object Friends : Route
    data object Blacklist : Route
    data object AiSettings : Route
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun D2PulseRoot(store: LocalStore) {
    var localData by remember { mutableStateOf(store.read()) }
    val client = remember {
        OpenDotaClient(
            baseUrlProvider = { store.read().settings.openDotaBaseUrl },
            apiKeyProvider = { store.read().settings.openDotaApiKey }
        )
    }
    val aiClient = remember { AiClient() }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    fun toast(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    var stack by remember { mutableStateOf<List<Route>>(listOf(Route.Home)) }
    val current = stack.last()
    val isRootTab = stack.size == 1 && (current is Route.Home || current is Route.Explore || current is Route.Mine)

    fun push(route: Route) { stack = stack + route }
    fun pop() { if (stack.size > 1) stack = stack.dropLast(1) }
    fun switchTab(route: Route) { stack = listOf(route) }

    BackHandler(enabled = stack.size > 1) { pop() }

    // Shared dashboard data
    var accountCards by remember { mutableStateOf<List<BoundAccountCard>>(emptyList()) }
    var friendsEnriched by remember { mutableStateOf<List<EnrichedRelation>>(emptyList()) }
    var blacklistEnriched by remember { mutableStateOf<List<EnrichedRelation>>(emptyList()) }
    var dashboardLoading by remember { mutableStateOf(false) }
    var homeFilter by remember { mutableStateOf("all") }

    // Dialog states
    var showBindDialog by remember { mutableStateOf(false) }
    var showRankDialog by remember { mutableStateOf(false) }
    var showApiDialog by remember { mutableStateOf(false) }
    var relationDialogState by remember { mutableStateOf<Triple<String, String, String>?>(null) } // (type, prefillId, prefillRemark)
    var mmrDialogAccount by remember { mutableStateOf<Pair<String, Int?>?>(null) }

    fun reloadDashboard() {
        val data = store.read()
        localData = data
        scope.launch {
            dashboardLoading = true
            runCatching {
                accountCards = client.loadBoundAccountCards(data.boundAccounts)
                friendsEnriched = client.loadRelationsEnriched(data.relations.filter { it.type == "FRIEND" })
                blacklistEnriched = client.loadRelationsEnriched(data.relations.filter { it.type == "BLACKLIST" })
            }.onFailure { toast(it.message ?: "刷新失败") }
            dashboardLoading = false
        }
    }

    LaunchedEffect(Unit) { reloadDashboard() }

    D2PulseTheme(darkMode = localData.settings.darkMode) {
        val arco = LocalArco.current
        Scaffold(
            containerColor = arco.canvas,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = arco.card,
                        titleContentColor = arco.text1,
                        navigationIconContentColor = arco.text1,
                        actionIconContentColor = arco.text1
                    ),
                    navigationIcon = {
                        if (!isRootTab) {
                            IconButton(onClick = { pop() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                            }
                        }
                    },
                    title = {
                        val title = when (current) {
                            Route.Home -> "D2Pulse · 战绩"
                            Route.Explore -> "版本与发现"
                            Route.Mine -> "账号与设置"
                            is Route.Player -> "玩家档案"
                            is Route.Match -> "对局战报"
                            Route.Friends -> "好友通讯录"
                            Route.Blacklist -> "避坑黑名单"
                            Route.AiSettings -> "AI 模型与数据源设置"
                        }
                        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    },
                    actions = {
                        if (isRootTab) {
                            IconButton(onClick = {
                                localData = store.updateSettings { it.copy(darkMode = !it.darkMode) }
                            }) {
                                Icon(
                                    if (localData.settings.darkMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                    contentDescription = "切换主题"
                                )
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (isRootTab) {
                    NavigationBar(containerColor = arco.card, tonalElevation = 0.dp) {
                        NavigationBarItem(
                            selected = current is Route.Home,
                            onClick = { switchTab(Route.Home); reloadDashboard() },
                            icon = { Icon(Icons.Rounded.Dashboard, contentDescription = "战绩") },
                            label = { Text("战绩", fontSize = 11.sp) }
                        )
                        NavigationBarItem(
                            selected = current is Route.Explore,
                            onClick = { switchTab(Route.Explore) },
                            icon = { Icon(Icons.Rounded.Explore, contentDescription = "发现") },
                            label = { Text("发现", fontSize = 11.sp) }
                        )
                        NavigationBarItem(
                            selected = current is Route.Mine,
                            onClick = { switchTab(Route.Mine); reloadDashboard() },
                            icon = { Icon(Icons.Rounded.Person, contentDescription = "我的") },
                            label = { Text("我的", fontSize = 11.sp) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (current) {
                    Route.Home -> HomeScreen(
                        localData = localData,
                        accountCards = accountCards,
                        friends = friendsEnriched,
                        loading = dashboardLoading,
                        activeFilter = homeFilter,
                        aiClient = aiClient,
                        onSelectFilter = { homeFilter = it },
                        onOpenBind = { showBindDialog = true },
                        onOpenRank = { showRankDialog = true },
                        onOpenFriends = { push(Route.Friends) },
                        onOpenBlacklist = { push(Route.Blacklist) },
                        onOpenExplore = { switchTab(Route.Explore) },
                        onOpenPlayer = { push(Route.Player(it)) },
                        onOpenAiSettings = { push(Route.AiSettings) },
                        onAddFriend = { relationDialogState = Triple("FRIEND", "", "") },
                        onSearch = { q -> client.searchPlayers(q) },
                        onCopyText = { clipboard.setText(AnnotatedString(it)); toast("已复制分析内容") },
                        onToast = ::toast
                    )

                    Route.Explore -> ExploreScreen(
                        localData = localData,
                        client = client,
                        aiClient = aiClient,
                        onOpenPlayer = { push(Route.Player(it)) },
                        onOpenRank = { showRankDialog = true },
                        onOpenAiSettings = { push(Route.AiSettings) },
                        onCopyText = { clipboard.setText(AnnotatedString(it)); toast("已复制分析内容") },
                        onToast = ::toast
                    )

                    Route.Mine -> MineScreen(
                        localData = localData,
                        accountCards = accountCards,
                        friendsCount = localData.relations.count { it.type == "FRIEND" },
                        blacklistCount = localData.relations.count { it.type == "BLACKLIST" },
                        onToggleTheme = { localData = store.updateSettings { it.copy(darkMode = !it.darkMode) } },
                        onOpenBind = { showBindDialog = true },
                        onOpenPlayer = { push(Route.Player(it)) },
                        onSetPrimary = {
                            localData = store.setPrimary(it)
                            reloadDashboard()
                            toast("已设为主账号")
                        },
                        onUnbind = {
                            localData = store.unbindAccount(it)
                            if (homeFilter == it) homeFilter = "all"
                            reloadDashboard()
                            toast("已解绑")
                        },
                        onOpenFriends = { push(Route.Friends) },
                        onOpenBlacklist = { push(Route.Blacklist) },
                        onOpenRank = { showRankDialog = true },
                        onOpenAiSettings = { push(Route.AiSettings) }
                    )

                    is Route.Player -> PlayerScreen(
                        accountId = current.accountId,
                        store = store,
                        localData = localData,
                        client = client,
                        aiClient = aiClient,
                        onLocalDataChanged = { localData = it; reloadDashboard() },
                        onOpenMatch = { push(Route.Match(it)) },
                        onOpenPlayer = { push(Route.Player(it)) },
                        onOpenAiSettings = { push(Route.AiSettings) },
                        onCopyText = {
                            clipboard.setText(AnnotatedString(it))
                            toast("已复制")
                        },
                        onEditMmr = { id, cur -> mmrDialogAccount = id to cur },
                        onAddRelation = { type, id, name -> relationDialogState = Triple(type, id, name) },
                        onOpenBind = { showBindDialog = true },
                        onToast = ::toast
                    )

                    is Route.Match -> MatchDetailScreen(
                        matchId = current.matchId,
                        localData = localData,
                        client = client,
                        aiClient = aiClient,
                        onOpenPlayer = { push(Route.Player(it)) },
                        onOpenAiSettings = { push(Route.AiSettings) },
                        onCopyText = {
                            clipboard.setText(AnnotatedString(it))
                            toast("已复制")
                        },
                        onToast = ::toast
                    )

                    Route.Friends -> RelationListScreen(
                        title = "好友通讯录",
                        type = "FRIEND",
                        items = friendsEnriched,
                        onAdd = { relationDialogState = Triple("FRIEND", "", "") },
                        onRemove = {
                            localData = store.removeRelation(it, "FRIEND")
                            reloadDashboard()
                            toast("已移除好友")
                        },
                        onOpenPlayer = { push(Route.Player(it)) }
                    )

                    Route.Blacklist -> RelationListScreen(
                        title = "避坑黑名单",
                        type = "BLACKLIST",
                        items = blacklistEnriched,
                        onAdd = { relationDialogState = Triple("BLACKLIST", "", "") },
                        onRemove = {
                            localData = store.removeRelation(it, "BLACKLIST")
                            reloadDashboard()
                            toast("已移除记录")
                        },
                        onOpenPlayer = { push(Route.Player(it)) }
                    )

                    Route.AiSettings -> AiSettingsScreen(
                        store = store,
                        aiClient = aiClient,
                        onSaved = { localData = it },
                        onToast = ::toast
                    )
                }
            }
        }

        // ---- Dialogs ----
        if (showBindDialog) {
            BindAccountDialog(
                defaultAlias = if (localData.boundAccounts.isEmpty()) "主号" else "小号",
                onDismiss = { showBindDialog = false },
                onConfirm = { rawId, alias ->
                    val normalized = DotaMeta.normalizeAccountId(rawId)
                    if (normalized == null) {
                        toast("请输入有效的 32位游戏 ID 或 17位 SteamID")
                    } else {
                        localData = store.bindAccount(normalized, alias)
                        showBindDialog = false
                        reloadDashboard()
                        toast("已绑定账号 $normalized")
                    }
                }
            )
        }

        relationDialogState?.let { (type, preId, preRemark) ->
            RelationDialog(
                type = type,
                initialId = preId,
                initialRemark = preRemark,
                onDismiss = { relationDialogState = null },
                onConfirm = { rawId, remark ->
                    val normalized = DotaMeta.normalizeAccountId(rawId)
                    if (normalized == null) {
                        toast("请输入有效数字 ID")
                    } else {
                        localData = store.upsertRelation(
                            accountId = normalized,
                            type = type,
                            remark = remark,
                            tag = if (type == "BLACKLIST") "避坑" else "好友"
                        )
                        relationDialogState = null
                        reloadDashboard()
                        toast(if (type == "FRIEND") "已添加好友" else "已加入黑名单")
                    }
                }
            )
        }

        mmrDialogAccount?.let { (accId, curMmr) ->
            EditMmrDialog(
                initialMmr = curMmr,
                onDismiss = { mmrDialogAccount = null },
                onConfirm = { mmr ->
                    localData = store.updateManualMmr(accId, mmr)
                    mmrDialogAccount = null
                    reloadDashboard()
                    toast("天梯分已更新为 $mmr")
                }
            )
        }

        if (showRankDialog) {
            RankTableDialog(onDismiss = { showRankDialog = false })
        }

        if (showApiDialog) {
            ApiSettingsDialog(
                settings = localData.settings,
                onDismiss = { showApiDialog = false },
                onSave = { baseUrl, apiKey ->
                    localData = store.updateSettings {
                        it.copy(
                            openDotaBaseUrl = baseUrl.ifBlank { "https://api.opendota.com/api" },
                            openDotaApiKey = apiKey
                        )
                    }
                    showApiDialog = false
                    toast("数据源设置已保存")
                }
            )
        }
    }
}

// ==================== HOME SCREEN ====================
@Composable
private fun HomeScreen(
    localData: LocalStoreData,
    accountCards: List<BoundAccountCard>,
    friends: List<EnrichedRelation>,
    loading: Boolean,
    activeFilter: String,
    aiClient: AiClient,
    onSelectFilter: (String) -> Unit,
    onOpenBind: () -> Unit,
    onOpenRank: () -> Unit,
    onOpenFriends: () -> Unit,
    onOpenBlacklist: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenPlayer: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onAddFriend: () -> Unit,
    onSearch: suspend (String) -> List<SearchCandidate>,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<SearchCandidate>>(emptyList()) }
    var aiWeeklyText by remember { mutableStateOf<String?>(null) }
    var aiWeeklyLoading by remember { mutableStateOf(false) }
    var aiWeeklyError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()

    fun doSearch() {
        val q = query.trim()
        if (q.isEmpty()) { onToast("请输入数字 ID 或昵称"); return }
        val direct = DotaMeta.normalizeAccountId(q)
        if (direct != null) {
            candidates = emptyList()
            query = ""
            onOpenPlayer(direct)
            return
        }
        scope.launch {
            searching = true
            runCatching { onSearch(q) }
                .onSuccess { list ->
                    candidates = list
                    if (list.isEmpty()) onToast("未找到匹配昵称，可直接输入数字 ID")
                }
                .onFailure { onToast(it.message ?: "搜索失败") }
            searching = false
        }
    }

    val filtered = if (activeFilter == "all") accountCards else accountCards.filter { it.account.accountId == activeFilter }
    val sumW = filtered.sumOf { it.weekWin }
    val sumL = filtered.sumOf { it.weekLose }
    val sumT = sumW + sumL
    val sumWr = DotaMeta.calcPct(sumW, sumT)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Search Bar
        item {
            ArcoCard(padding = 8.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = arco.text3, modifier = Modifier.size(18.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("输入 32位ID / Steam64 / 昵称", fontSize = 13.sp, color = arco.text3) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent
                        )
                    )
                    Button(
                        onClick = { doSearch() },
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(if (searching) "..." else "查询", fontSize = 12.sp)
                    }
                }
            }
        }

        // Search Results
        if (candidates.isNotEmpty()) {
            item {
                ArcoCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("搜索结果", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("收起", color = arco.blue, fontSize = 12.sp, modifier = Modifier.clickable { candidates = emptyList() })
                    }
                    Spacer(Modifier.height(8.dp))
                    candidates.forEach { c ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { candidates = emptyList(); query = ""; onOpenPlayer(c.accountId) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AvatarBadge(c.personaName, size = 32.dp, circle = true)
                                Column {
                                    Text(c.personaName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                    Text("ID ${c.accountId}", fontSize = 11.sp, color = arco.text3)
                                }
                            }
                            ArcoTag("查看 ›", "blue")
                        }
                    }
                }
            }
        }

        // Multi-Account Switcher Pills
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChipItem("全部账号 (${localData.boundAccounts.size})", activeFilter == "all") { onSelectFilter("all") }
                accountCards.forEach { card ->
                    FilterChipItem(card.personaName, activeFilter == card.account.accountId) {
                        onSelectFilter(card.account.accountId)
                    }
                }
                FilterChipItem("＋ 绑定新号", false) { onOpenBind() }
            }
        }

        // Multi-Account Weekly Dashboard
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("本周天梯概览", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                        if (sumT > 0) ArcoTag("胜率 ${DotaMeta.fmtPct(sumWr)}", if (sumWr >= 50.0) "green" else "red")
                    }
                    Text("${sumW}胜 ${sumL}负", fontSize = 12.sp, color = arco.text3)
                }
                Spacer(Modifier.height(10.dp))
                when {
                    loading && accountCards.isEmpty() -> {
                        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                    filtered.isEmpty() -> {
                        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("暂未绑定 Dota 2 账号（支持多号本地存储）", fontSize = 13.sp, color = arco.text2)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = onOpenBind, shape = RoundedCornerShape(6.dp)) {
                                Text("＋ 立即绑定我的 ID", fontSize = 12.sp)
                            }
                        }
                    }
                    else -> {
                        filtered.forEach { card ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(arco.fill1)
                                    .border(1.dp, arco.border, RoundedCornerShape(8.dp))
                                    .clickable { onOpenPlayer(card.account.accountId) }
                                    .padding(11.dp)
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                                        AvatarBadge(card.personaName)
                                        Column {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(card.personaName, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                ArcoTag(card.account.alias, if (card.account.isPrimary) "blue" else "gray")
                                            }
                                            Text("${card.rankShort} · ${card.displayMmr ?: "--"}分 · ID ${card.account.accountId}", fontSize = 11.sp, color = arco.text3)
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Row {
                                            Text("${card.weekWin}胜", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.green)
                                            Text(" / ", fontSize = 12.sp, color = arco.text3)
                                            Text("${card.weekLose}负", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.red)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                            card.recentOutcomes.forEach { w ->
                                                Box(Modifier.size(6.dp).clip(RoundedCornerShape(2.dp)).background(if (w) arco.green else arco.red))
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                SplitWinBar(card.weekWin, card.weekLose)
                            }
                        }
                    }
                }
            }
        }

        // AI Weekly Coach Card (when accounts bound)
        if (filtered.isNotEmpty()) {
            item {
                AiAnalysisCard(
                    title = "AI 本周战绩诊断",
                    buttonText = "生成周报",
                    modelBadge = aiProfile.model,
                    result = aiWeeklyText,
                    loading = aiWeeklyLoading,
                    error = aiWeeklyError,
                    hasApiKey = aiProfile.apiKey.isNotBlank(),
                    onAnalyze = {
                        scope.launch {
                            aiWeeklyLoading = true
                            aiWeeklyError = null
                            runCatching { aiClient.analyzeWeekly(aiProfile, filtered) }
                                .onSuccess { aiWeeklyText = it }
                                .onFailure { aiWeeklyError = it.message ?: "AI 分析失败" }
                            aiWeeklyLoading = false
                        }
                    },
                    onOpenSettings = onOpenAiSettings,
                    onCopy = onCopyText
                )
            }
        }

        // 2x2 Quick Tool Tiles
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolTile("版本答案", "高分局实时胜率", "♛", "blue", Modifier.weight(1f), onOpenExplore)
                    ToolTile("段位分数表", "先锋至冠绝", "★", "orange", Modifier.weight(1f), onOpenRank)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolTile("好友通讯录", "${localData.relations.count { it.type == "FRIEND" }} 位好友", "友", "green", Modifier.weight(1f), onOpenFriends)
                    ToolTile("避坑黑名单", "${localData.relations.count { it.type == "BLACKLIST" }} 条记录", "盾", "red", Modifier.weight(1f), onOpenBlacklist)
                }
            }
        }

        // Friends Quick List
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("好友战绩速查", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Text("＋ 添加好友 ID", color = arco.blue, fontSize = 12.sp, modifier = Modifier.clickable { onAddFriend() })
                }
                Spacer(Modifier.height(8.dp))
                if (friends.isEmpty()) {
                    Text("输入好友 ID 即可一键添加并本地保存", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    friends.forEach { fr ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenPlayer(fr.item.accountId) }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AvatarBadge(fr.personaName, size = 34.dp, circle = true)
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(fr.personaName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                        ArcoTag(fr.rankShort, fr.rankTag)
                                    }
                                    Text(fr.item.remark.ifBlank { "ID ${fr.item.accountId}" }, fontSize = 11.sp, color = arco.text3)
                                }
                            }
                            Text("查看 ›", color = arco.blue, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Recent History or Pro Public IDs
        item {
            ArcoCard {
                val hasHist = localData.viewHistory.isNotEmpty()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (hasHist) "最近查看" else "公开职业选手（一键实测）", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Text("直连 OpenDota", fontSize = 11.sp, color = arco.text3)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val items = if (hasHist) {
                        localData.viewHistory.map { Triple(it.accountId, it.personaName, it.rankShort) }
                    } else {
                        DotaMeta.PRO_SAMPLES
                    }
                    items.forEach { (id, name, sub) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(64.dp).clickable { onOpenPlayer(id) }
                        ) {
                            AvatarBadge(name, size = 40.dp, circle = true)
                            Spacer(Modifier.height(4.dp))
                            Text(name, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(sub.ifBlank { id }, fontSize = 10.sp, color = arco.text3, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChipItem(label: String, active: Boolean, onClick: () -> Unit) {
    val arco = LocalArco.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) arco.blueBg else arco.card)
            .border(1.dp, if (active) arco.blue else arco.border, RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) arco.blue else arco.text2
        )
    }
}

@Composable
private fun ToolTile(title: String, sub: String, glyph: String, tone: String, modifier: Modifier, onClick: () -> Unit) {
    val arco = LocalArco.current
    val (bg, fg) = tagColors(arco, tone)
    Surface(
        modifier = modifier.clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        color = arco.card,
        border = androidx.compose.foundation.BorderStroke(1.dp, arco.border)
    ) {
        Row(modifier = Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(bg), contentAlignment = Alignment.Center) {
                Text(glyph, color = fg, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Column {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                Text(sub, fontSize = 11.sp, color = arco.text3)
            }
        }
    }
}

// ==================== PLAYER SCREEN ====================
@Composable
private fun PlayerScreen(
    accountId: String,
    store: LocalStore,
    localData: LocalStoreData,
    client: OpenDotaClient,
    aiClient: AiClient,
    onLocalDataChanged: (LocalStoreData) -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenPlayer: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onCopyText: (String) -> Unit,
    onEditMmr: (String, Int?) -> Unit,
    onAddRelation: (String, String, String) -> Unit,
    onOpenBind: () -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(GameModeFilter.RANKED) }
    var subTab by remember { mutableStateOf("matches") } // matches | radar | heroes | peers
    var resultFilter by remember { mutableStateOf("all") }
    var radarRange by remember { mutableStateOf("20") }

    var overview by remember { mutableStateOf<PlayerOverview?>(null) }
    var loading by remember { mutableStateOf(true) }
    var radar by remember { mutableStateOf<RadarData?>(null) }
    var heroes by remember { mutableStateOf<List<HeroStatItem>>(emptyList()) }
    var peers by remember { mutableStateOf<List<PeerStatItem>>(emptyList()) }
    var subLoading by remember { mutableStateOf(false) }

    var aiResult by remember { mutableStateOf<String?>(null) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()

    val boundAccount = localData.boundAccounts.find { it.accountId == accountId }
    val primaryId = localData.boundAccounts.find { it.isPrimary }?.accountId ?: localData.boundAccounts.firstOrNull()?.accountId
    val friendItem = localData.relations.find { it.accountId == accountId && it.type == "FRIEND" }
    val blackItem = localData.relations.find { it.accountId == accountId && it.type == "BLACKLIST" }

    fun loadOverview() {
        scope.launch {
            loading = true
            runCatching {
                val ov = client.loadPlayerOverview(accountId, mode, boundAccount, primaryId)
                overview = ov
                if (ov.isPublic) store.recordHistory(accountId, ov.personaName, ov.rankShort)
            }.onFailure { onToast(it.message ?: "加载玩家数据失败") }
            loading = false
        }
    }

    fun loadRadar() {
        scope.launch {
            subLoading = true
            runCatching { radar = client.loadPlayerRadar(accountId, mode, radarRange) }
                .onFailure { onToast(it.message ?: "雷达计算失败") }
            subLoading = false
        }
    }

    fun loadHeroes() {
        scope.launch {
            subLoading = true
            runCatching { heroes = client.loadPlayerHeroes(accountId, mode) }
                .onFailure { onToast(it.message ?: "英雄统计加载失败") }
            subLoading = false
        }
    }

    fun loadPeers() {
        scope.launch {
            subLoading = true
            runCatching { peers = client.loadPlayerPeers(accountId) }
                .onFailure { onToast(it.message ?: "开黑战友加载失败") }
            subLoading = false
        }
    }

    LaunchedEffect(accountId, mode, localData.boundAccounts) {
        radar = null
        heroes = emptyList()
        loadOverview()
        if (subTab == "radar") loadRadar()
        if (subTab == "heroes") loadHeroes()
    }

    if (loading && overview == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                Spacer(Modifier.height(10.dp))
                Text("正在从 OpenDota 拉取实时战绩...", fontSize = 13.sp, color = arco.text3)
            }
        }
        return
    }

    val ov = overview ?: return

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!ov.isPublic) {
            item {
                ArcoCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AvatarBadge(ov.personaName, size = 44.dp)
                            Column {
                                Text(ov.personaName, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                                Text("ID: ${ov.accountId}", fontSize = 12.sp, color = arco.text3)
                            }
                        }
                        ArcoTag("未公开数据", "orange")
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "该玩家未在 Dota 2「设置 → 社交」中勾选「公开比赛数据」，暂时无法获取近期对局。",
                        fontSize = 12.sp,
                        color = arco.text2,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { scope.launch { client.refreshPlayer(accountId); loadOverview(); onToast("已请求刷新") } },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(6.dp)
                        ) { Text("↻ 尝试刷新", fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = {
                                if (friendItem != null) {
                                    onLocalDataChanged(store.removeRelation(accountId, "FRIEND"))
                                    onToast("已移出好友")
                                } else {
                                    onAddRelation("FRIEND", accountId, ov.personaName)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(6.dp)
                        ) { Text(if (friendItem != null) "移出好友" else "加为好友", fontSize = 12.sp) }
                    }
                }
            }
            return@LazyColumn
        }

        // Profile Header Card
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                        AvatarBadge(ov.personaName, size = 44.dp)
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(ov.personaName, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                ArcoTag(ov.rankShort, ov.rankTag)
                            }
                            Text(
                                "ID: ${ov.accountId} · 点击复制",
                                fontSize = 11.sp,
                                color = arco.text3,
                                modifier = Modifier.clickable { onCopyText(ov.accountId) }
                            )
                        }
                    }
                    if (boundAccount != null) {
                        FilledTonalButton(
                            onClick = { scope.launch { client.refreshPlayer(accountId); loadOverview(); onToast("已触发刷新") } },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text("↻ 刷新", fontSize = 12.sp) }
                    } else {
                        Button(
                            onClick = {
                                if (friendItem != null) {
                                    onLocalDataChanged(store.removeRelation(accountId, "FRIEND"))
                                    onToast("已移出好友")
                                } else {
                                    onAddRelation("FRIEND", accountId, ov.personaName)
                                }
                            },
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text(if (friendItem != null) "✓ 好友" else "＋ 好友", fontSize = 12.sp) }
                    }
                }

                Spacer(Modifier.height(12.dp))
                ArcoSegmented(
                    options = GameModeFilter.entries.map { it.key to it.label },
                    selectedKey = mode.key,
                    onSelect = { k -> mode = GameModeFilter.entries.first { it.key == k } }
                )

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(arco.fill1)
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    StatCell(
                        label = if (boundAccount != null) "天梯分 ✎" else "参考分",
                        value = ov.displayMmr?.toString() ?: "--",
                        valueColor = arco.blue,
                        modifier = Modifier.weight(1f).clickable(enabled = boundAccount != null) { onEditMmr(accountId, ov.displayMmr) }
                    )
                    StatCell("场次", ov.totalMatches.toString(), arco.text1, Modifier.weight(1f))
                    StatCell("胜率", DotaMeta.fmtPct(ov.winRate), if (ov.winRate >= 50.0) arco.green else arco.red, Modifier.weight(1f))
                    StatCell("近20 KDA", ov.evaluation.kdaText, arco.text1, Modifier.weight(1f))
                }

                ov.peerWithMe?.let { peer ->
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(arco.blueBg)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("与我的主号同队开黑 ${peer.total} 场", fontSize = 12.sp, color = arco.blue)
                        Text("${peer.wins}胜 ${peer.losses}负 (${DotaMeta.fmtPct(peer.winRate)})", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.blue)
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (boundAccount != null) {
                        OutlinedButton(onClick = { onEditMmr(accountId, ov.displayMmr) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(6.dp)) {
                            Text("手动记录天梯分", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = onOpenBind, modifier = Modifier.weight(1f), shape = RoundedCornerShape(6.dp)) {
                            Text("＋ 绑定小号", fontSize = 12.sp)
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                if (blackItem != null) {
                                    onLocalDataChanged(store.removeRelation(accountId, "BLACKLIST"))
                                    onToast("已移出黑名单")
                                } else {
                                    onAddRelation("BLACKLIST", accountId, ov.personaName)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(6.dp)
                        ) { Text(if (blackItem != null) "已在黑名单" else "加入黑名单", fontSize = 12.sp) }
                        OutlinedButton(
                            onClick = {
                                onLocalDataChanged(store.bindAccount(accountId, "我的账号"))
                                onToast("已绑定到我的账号")
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(6.dp)
                        ) { Text("绑定为我的号", fontSize = 12.sp) }
                    }
                }
            }
        }

        // 20-Match Form Matrix Card
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("近 20 场走势", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                        ArcoTag("${ov.evaluation.wins}胜", "green")
                        ArcoTag("${ov.evaluation.losses}负", "red")
                    }
                    ArcoTag("评分 ${DotaMeta.fmt1(ov.evaluation.rating)} / 5", "orange")
                }
                Spacer(Modifier.height(5.dp))
                Text(ov.evaluation.comment, fontSize = 12.sp, color = arco.text3)
                Spacer(Modifier.height(10.dp))
                val rows = ov.matches.chunked(10)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    rows.forEach { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            rowItems.forEach { m ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(24.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(if (m.win) arco.greenBg else arco.redBg)
                                        .then(if (m.mvp) Modifier.border(1.5.dp, arco.orange, RoundedCornerShape(5.dp)) else Modifier)
                                        .clickable { onOpenMatch(m.matchId) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (m.mvp) "★" else if (m.win) "W" else "L",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (m.win) arco.green else arco.red
                                    )
                                }
                            }
                            repeat(10 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        // AI Coach Deep Evaluation Card
        item {
            AiAnalysisCard(
                title = "AI 教练综合点评",
                buttonText = "深度分析",
                modelBadge = aiProfile.model,
                result = aiResult,
                loading = aiLoading,
                error = aiError,
                hasApiKey = aiProfile.apiKey.isNotBlank(),
                onAnalyze = {
                    scope.launch {
                        aiLoading = true
                        aiError = null
                        runCatching {
                            val r = radar ?: runCatching { client.loadPlayerRadar(accountId, mode, "20") }.getOrNull()
                            val hs = if (heroes.isNotEmpty()) heroes else runCatching { client.loadPlayerHeroes(accountId, mode) }.getOrDefault(emptyList())
                            aiClient.analyzePlayer(aiProfile, ov, mode.label, r, hs)
                        }.onSuccess { aiResult = it }
                            .onFailure { aiError = it.message ?: "AI 分析失败" }
                        aiLoading = false
                    }
                },
                onOpenSettings = onOpenAiSettings,
                onCopy = onCopyText
            )
        }

        // Sub-Tabs Card
        item {
            ArcoCard {
                ArcoSegmented(
                    options = listOf("matches" to "最近对局", "radar" to "能力模型", "heroes" to "擅长英雄", "peers" to "开黑战友"),
                    selectedKey = subTab,
                    onSelect = { tab ->
                        subTab = tab
                        if (tab == "radar" && radar == null) loadRadar()
                        if (tab == "heroes" && heroes.isEmpty()) loadHeroes()
                        if (tab == "peers" && peers.isEmpty()) loadPeers()
                    }
                )
                Spacer(Modifier.height(12.dp))

                when (subTab) {
                    "matches" -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("点击任意对局穿透查 10 人", fontSize = 11.sp, color = arco.text3)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("all" to "全部", "win" to "胜场", "loss" to "败场").forEach { (k, l) ->
                                    Text(
                                        l,
                                        fontSize = 11.sp,
                                        fontWeight = if (resultFilter == k) FontWeight.Bold else FontWeight.Normal,
                                        color = if (resultFilter == k) arco.blue else arco.text3,
                                        modifier = Modifier.clickable { resultFilter = k }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        val list = ov.matches.filter {
                            resultFilter == "all" || (resultFilter == "win" && it.win) || (resultFilter == "loss" && !it.win)
                        }
                        if (list.isEmpty()) {
                            Text("该筛选下暂无对局", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 14.dp))
                        } else {
                            list.forEach { m ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenMatch(m.matchId) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                        Box(Modifier.width(3.dp).height(34.dp).clip(RoundedCornerShape(2.dp)).background(if (m.win) arco.green else arco.red))
                                        HeroTile(m.heroShort, m.heroColorHex)
                                        Column {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                Text(m.heroName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                                ArcoTag(if (m.win) "胜" else "负", if (m.win) "green" else "red")
                                            }
                                            Text("${m.ago} · ${m.party} · ${m.avgRankShort}", fontSize = 11.sp, color = arco.text3)
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("${m.kills}/${m.deaths}/${m.assists}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                                        Text("KDA ${m.kdaText} · ${m.duration}", fontSize = 11.sp, color = arco.text3)
                                    }
                                }
                                HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                            }
                        }
                    }

                    "radar" -> {
                        ArcoSegmented(
                            options = listOf("20" to "近20场", "100" to "近100场", "all" to "生涯"),
                            selectedKey = radarRange,
                            onSelect = { r -> radarRange = r; radar = null; loadRadar() }
                        )
                        Spacer(Modifier.height(10.dp))
                        val rd = radar
                        if (subLoading || rd == null) {
                            Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            RadarChartCanvas(rd)
                        }
                    }

                    "heroes" -> {
                        if (subLoading) {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        } else if (heroes.isEmpty()) {
                            Text("暂无英雄统计", fontSize = 12.sp, color = arco.text3)
                        } else {
                            val maxG = heroes.maxOf { it.games }.coerceAtLeast(1)
                            heroes.forEach { h ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    HeroTile(h.short, h.colorHex)
                                    Column(Modifier.weight(1f)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(h.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                            Text("${h.wins}胜/${h.games}场", fontSize = 11.sp, color = arco.text3)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        LinearProgressIndicator(
                                            progress = { h.games.toFloat() / maxG.toFloat() },
                                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                                            color = if (h.winRate >= 52.0) arco.green else arco.blue,
                                            trackColor = arco.fill2
                                        )
                                    }
                                    Text(
                                        DotaMeta.fmtPct(h.winRate),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (h.winRate >= 50.0) arco.green else arco.red,
                                        modifier = Modifier.width(54.dp)
                                    )
                                }
                            }
                        }
                    }

                    "peers" -> {
                        if (subLoading) {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        } else if (peers.isEmpty()) {
                            Text("暂无公开开黑战友记录", fontSize = 12.sp, color = arco.text3)
                        } else {
                            peers.forEach { pr ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpenPlayer(pr.accountId) }
                                        .padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        AvatarBadge(pr.personaName, size = 34.dp, circle = true)
                                        Column {
                                            Text(pr.personaName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                            Text("同场 ${pr.withGames} 局 · ${pr.withWins} 胜", fontSize = 11.sp, color = arco.text3)
                                        }
                                    }
                                    ArcoTag(DotaMeta.fmtPct(pr.winRate), if (pr.winRate >= 50.0) "green" else "red")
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
private fun StatCell(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 11.sp, color = arco.text3)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

// ==================== MATCH DETAIL SCREEN ====================
@Composable
private fun MatchDetailScreen(
    matchId: String,
    localData: LocalStoreData,
    client: OpenDotaClient,
    aiClient: AiClient,
    onOpenPlayer: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<MatchDetail?>(null) }
    var loading by remember { mutableStateOf(true) }
    var aiResult by remember { mutableStateOf<String?>(null) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()

    LaunchedEffect(matchId) {
        loading = true
        runCatching { detail = client.loadMatchDetail(matchId) }
            .onFailure { onToast(it.message ?: "对局加载失败") }
        loading = false
    }

    if (loading || detail == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
        }
        return
    }

    val d = detail!!
    val maxDmg = (d.radiant + d.dire).maxOfOrNull { it.heroDamage }?.coerceAtLeast(1) ?: 1

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ArcoCard {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ArcoTag(d.mode, "gray")
                        ArcoTag(d.ago, "gray")
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (d.radiantWin) "天辉胜利" else "夜魇胜利",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (d.radiantWin) arco.green else arco.red
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(d.radiantScore.toString(), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = arco.green)
                        Text(d.duration, fontSize = 13.sp, color = arco.text3)
                        Text(d.direScore.toString(), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = arco.red)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Match ID: ${d.matchId}（点击复制）· 点击公开玩家查档案",
                        fontSize = 11.sp,
                        color = arco.text3,
                        modifier = Modifier.clickable { onCopyText(d.matchId) }
                    )
                }
            }
        }

        item {
            AiAnalysisCard(
                title = "AI 复盘本局战报",
                buttonText = "复盘本局",
                modelBadge = aiProfile.model,
                result = aiResult,
                loading = aiLoading,
                error = aiError,
                hasApiKey = aiProfile.apiKey.isNotBlank(),
                onAnalyze = {
                    scope.launch {
                        aiLoading = true
                        aiError = null
                        runCatching { aiClient.analyzeMatch(aiProfile, d) }
                            .onSuccess { aiResult = it }
                            .onFailure { aiError = it.message ?: "AI 复盘失败" }
                        aiLoading = false
                    }
                },
                onOpenSettings = onOpenAiSettings,
                onCopy = onCopyText
            )
        }

        item {
            TeamDetailCard("天辉方 Radiant", d.radiantWin, true, d.radiant, maxDmg, onOpenPlayer, onToast)
        }
        item {
            TeamDetailCard("夜魇方 Dire", !d.radiantWin, false, d.dire, maxDmg, onOpenPlayer, onToast)
        }
    }
}

@Composable
private fun TeamDetailCard(
    title: String,
    isWinner: Boolean,
    isRadiant: Boolean,
    players: List<MatchPlayerDetail>,
    maxDmg: Int,
    onOpenPlayer: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    ArcoCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(if (isRadiant) arco.greenBg else arco.redBg)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (isRadiant) arco.green else arco.red)
            Text(if (isWinner) "胜利" else "失败", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (isRadiant) arco.green else arco.red)
        }
        Spacer(Modifier.height(6.dp))
        players.forEach { p ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (p.isPublic && p.accountId != null) onOpenPlayer(p.accountId)
                        else onToast("该玩家未公开比赛数据")
                    }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp), modifier = Modifier.weight(1f)) {
                    HeroTile(p.heroShort, p.heroColorHex)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text(
                                p.name,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (p.isPublic) arco.text1 else arco.text3,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (p.isPublic) ArcoTag("查档案 ›", "blue")
                        }
                        if (p.items.isNotEmpty()) {
                            Text(p.items.joinToString(" · "), fontSize = 10.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(86.dp)) {
                    Text("${p.kills}/${p.deaths}/${p.assists}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                    Text("GPM ${p.gpm} · ${DotaMeta.fmt1(p.heroDamage / 1000.0)}k", fontSize = 10.sp, color = arco.text3)
                    Spacer(Modifier.height(3.dp))
                    LinearProgressIndicator(
                        progress = { p.heroDamage.toFloat() / maxDmg.toFloat() },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)),
                        color = arco.blue,
                        trackColor = arco.fill2
                    )
                }
            }
            HorizontalDivider(color = arco.border, thickness = 0.5.dp)
        }
    }
}

// ==================== EXPLORE SCREEN ====================
@Composable
private fun ExploreScreen(
    localData: LocalStoreData,
    client: OpenDotaClient,
    aiClient: AiClient,
    onOpenPlayer: (String) -> Unit,
    onOpenRank: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var role by remember { mutableStateOf("all") }
    var list by remember { mutableStateOf<List<MetaHeroItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var aiResult by remember { mutableStateOf<String?>(null) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()

    LaunchedEffect(role) {
        loading = true
        runCatching { list = client.loadMetaHeroes(role) }
            .onFailure { onToast(it.message ?: "加载版本榜失败") }
        loading = false
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("公开职业选手体验", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Text("段位对照 ›", color = arco.blue, fontSize = 12.sp, modifier = Modifier.clickable { onOpenRank() })
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DotaMeta.PRO_SAMPLES.forEach { (id, name, desc) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(66.dp).clickable { onOpenPlayer(id) }) {
                            AvatarBadge(name, size = 42.dp, circle = true)
                            Spacer(Modifier.height(4.dp))
                            Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                            ArcoTag(desc, "blue")
                        }
                    }
                }
            }
        }

        if (list.isNotEmpty()) {
            item {
                val roleLabel = when (role) { "core" -> "核心"; "support" -> "辅助"; else -> "全位置" }
                AiAnalysisCard(
                    title = "AI 版本上分指南",
                    buttonText = "分析版本",
                    modelBadge = aiProfile.model,
                    result = aiResult,
                    loading = aiLoading,
                    error = aiError,
                    hasApiKey = aiProfile.apiKey.isNotBlank(),
                    onAnalyze = {
                        scope.launch {
                            aiLoading = true
                            aiError = null
                            runCatching { aiClient.analyzeMeta(aiProfile, roleLabel, list) }
                                .onSuccess { aiResult = it }
                                .onFailure { aiError = it.message ?: "AI 版本分析失败" }
                            aiLoading = false
                        }
                    },
                    onOpenSettings = onOpenAiSettings,
                    onCopy = onCopyText
                )
            }
        }

        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("版本英雄胜率榜", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                        ArcoTag("超凡/冠绝", "blue")
                    }
                }
                Spacer(Modifier.height(10.dp))
                ArcoSegmented(
                    options = listOf("all" to "全部", "core" to "核心", "support" to "辅助"),
                    selectedKey = role,
                    onSelect = { role = it }
                )
                Spacer(Modifier.height(8.dp))
                if (loading) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                } else {
                    list.forEachIndexed { idx, h ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("${idx + 1}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (idx < 3) arco.blue else arco.text3, modifier = Modifier.width(20.dp))
                                HeroTile(h.short, h.colorHex)
                                Column {
                                    Text(h.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                    Text("${h.role} · 样本 ${h.picks}", fontSize = 11.sp, color = arco.text3)
                                }
                            }
                            Text(DotaMeta.fmtPct(h.winRate), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (h.winRate >= 50.0) arco.green else arco.red)
                        }
                        HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

// ==================== MINE SCREEN ====================
@Composable
private fun MineScreen(
    localData: LocalStoreData,
    accountCards: List<BoundAccountCard>,
    friendsCount: Int,
    blacklistCount: Int,
    onToggleTheme: () -> Unit,
    onOpenBind: () -> Unit,
    onOpenPlayer: (String) -> Unit,
    onSetPrimary: (String) -> Unit,
    onUnbind: (String) -> Unit,
    onOpenFriends: () -> Unit,
    onOpenBlacklist: () -> Unit,
    onOpenRank: () -> Unit,
    onOpenAiSettings: () -> Unit
) {
    val arco = LocalArco.current
    val curAi = localData.settings.currentAiProfile()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AvatarBadge("我", size = 44.dp, circle = true)
                        Column {
                            Text("D2Pulse 纯净版", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                            Text("100% 本地存储 · 零广告 · 直连 OpenDota", fontSize = 11.sp, color = arco.text3)
                        }
                    }
                    FilledTonalButton(onClick = onToggleTheme, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(if (localData.settings.darkMode) "☀ 浅色" else "☾ 暗黑", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(arco.fill1).padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    StatCell("已绑账号", localData.boundAccounts.size.toString(), arco.text1, Modifier.weight(1f))
                    StatCell("我的好友", friendsCount.toString(), arco.blue, Modifier.weight(1f).clickable { onOpenFriends() })
                    StatCell("避坑名单", blacklistCount.toString(), arco.red, Modifier.weight(1f).clickable { onOpenBlacklist() })
                }
            }
        }

        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("已绑定 Dota 2 账号", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Text("＋ 绑定新号", color = arco.blue, fontSize = 12.sp, modifier = Modifier.clickable { onOpenBind() })
                }
                Spacer(Modifier.height(8.dp))
                if (localData.boundAccounts.isEmpty()) {
                    Text("暂未绑定账号", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 10.dp))
                } else {
                    localData.boundAccounts.forEach { acc ->
                        val card = accountCards.find { it.account.accountId == acc.accountId }
                        val name = card?.personaName ?: "玩家 ${acc.accountId}"
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f).clickable { onOpenPlayer(acc.accountId) }
                            ) {
                                AvatarBadge(name, size = 36.dp)
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                        ArcoTag(acc.alias, if (acc.isPrimary) "blue" else "gray")
                                    }
                                    Text("ID ${acc.accountId} · ${card?.rankShort ?: ""}", fontSize = 11.sp, color = arco.text3)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!acc.isPrimary) {
                                    Text("设主号", fontSize = 11.sp, color = arco.blue, modifier = Modifier.clickable { onSetPrimary(acc.accountId) })
                                }
                                Text("解绑", fontSize = 11.sp, color = arco.red, modifier = Modifier.clickable { onUnbind(acc.accountId) })
                            }
                        }
                        HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                    }
                }
            }
        }

        item {
            ArcoCard {
                MenuRow(
                    "✦ AI 教练模型设置（DeepSeek / 智谱）",
                    if (curAi.apiKey.isNotBlank()) "${curAi.model} · 已配置 ›" else "未配置 Key ›",
                    onOpenAiSettings
                )
                HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                MenuRow("好友通讯录管理", "$friendsCount 人 ›", onOpenFriends)
                HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                MenuRow("避坑黑名单管理", "$blacklistCount 人 ›", onOpenBlacklist)
                HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                MenuRow("天梯段位分数对照表", "查看 ›", onOpenRank)
            }
        }
    }
}

@Composable
private fun MenuRow(title: String, trailing: String, onClick: () -> Unit) {
    val arco = LocalArco.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, fontSize = 13.sp, color = arco.text1)
        Text(trailing, fontSize = 12.sp, color = arco.text3)
    }
}

// ==================== FRIENDS & BLACKLIST SCREEN ====================
@Composable
private fun RelationListScreen(
    title: String,
    type: String,
    items: List<EnrichedRelation>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onOpenPlayer: (String) -> Unit
) {
    val arco = LocalArco.current
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("$title (${items.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Button(
                        onClick = onAdd,
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) { Text(if (type == "FRIEND") "＋ 添加好友 ID" else "＋ 记一笔", fontSize = 12.sp) }
                }
                Spacer(Modifier.height(8.dp))
                if (items.isEmpty()) {
                    Text("暂无记录，所有数据均保存在本机", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 18.dp))
                } else {
                    items.forEach { r ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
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
                                        Text(r.personaName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                        ArcoTag(if (type == "BLACKLIST") "避坑" else r.rankShort, if (type == "BLACKLIST") "red" else r.rankTag)
                                    }
                                    Text(r.item.remark.ifBlank { "ID ${r.item.accountId}" }, fontSize = 11.sp, color = arco.text3)
                                }
                            }
                            Text("移除", fontSize = 12.sp, color = arco.red, modifier = Modifier.clickable { onRemove(r.item.accountId) })
                        }
                        HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

// ==================== DIALOGS ====================
@Composable
private fun BindAccountDialog(defaultAlias: String, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var id by remember { mutableStateOf("") }
    var alias by remember { mutableStateOf(defaultAlias) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("绑定 Dota 2 账号", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("数据保存在本机，支持同时绑定多个主号/小号", fontSize = 12.sp)
                OutlinedTextField(
                    value = id,
                    onValueChange = { id = it },
                    label = { Text("32位游戏 ID 或 17位 SteamID") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("账号标签（如 主号/小号）") }, singleLine = true)
            }
        },
        confirmButton = { Button(onClick = { onConfirm(id, alias) }) { Text("确认绑定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun RelationDialog(type: String, initialId: String, initialRemark: String, onDismiss: () -> Unit, onConfirm: (String, String) -> Unit) {
    var id by remember { mutableStateOf(initialId) }
    var remark by remember { mutableStateOf(initialRemark) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (type == "FRIEND") "添加好友" else "加入避坑黑名单", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = id,
                    onValueChange = { id = it },
                    label = { Text("对方 Dota 2 数字 ID") },
                    singleLine = true,
                    enabled = initialId.isBlank(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                OutlinedTextField(
                    value = remark,
                    onValueChange = { remark = it },
                    label = { Text(if (type == "FRIEND") "好友备注" else "避坑说明") },
                    singleLine = true
                )
            }
        },
        confirmButton = { Button(onClick = { onConfirm(id, remark) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun EditMmrDialog(initialMmr: Int?, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var text by remember { mutableStateOf(initialMmr?.toString() ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动记录天梯分", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("当前 MMR（如 5325）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
        },
        confirmButton = {
            Button(onClick = { text.toIntOrNull()?.let(onConfirm) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun RankTableDialog(onDismiss: () -> Unit) {
    val arco = LocalArco.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dota 2 段位分数对照", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DotaMeta.RANK_TABLE.forEach { r ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        ArcoTag(r.name, r.tag)
                        Text(r.mmr, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("知道了") } }
    )
}

@Composable
private fun ApiSettingsDialog(settings: AppSettings, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var baseUrl by remember { mutableStateOf(settings.openDotaBaseUrl) }
    var apiKey by remember { mutableStateOf(settings.openDotaApiKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("数据源配置", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("默认手机直连 OpenDota 官方 API，无需自建服务器。", fontSize = 12.sp)
                OutlinedTextField(value = baseUrl, onValueChange = { baseUrl = it }, label = { Text("OpenDota Base URL") }, singleLine = true)
                OutlinedTextField(value = apiKey, onValueChange = { apiKey = it }, label = { Text("OpenDota API Key（可选）") }, singleLine = true)
            }
        },
        confirmButton = { Button(onClick = { onSave(baseUrl.trim(), apiKey.trim()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
