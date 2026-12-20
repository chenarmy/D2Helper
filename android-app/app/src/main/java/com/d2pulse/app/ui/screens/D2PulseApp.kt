package com.d2pulse.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.d2pulse.app.ForegroundSignal
import com.d2pulse.app.data.LocalStore
import com.d2pulse.app.domain.BackupCodec
import com.d2pulse.app.domain.BackupFile
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.RankTrendBuilder
import com.d2pulse.app.model.*
import com.d2pulse.app.network.AiClient
import com.d2pulse.app.network.OpenDotaClient
import com.d2pulse.app.network.UpdateChecker
import com.d2pulse.app.ui.components.*
import com.d2pulse.app.ui.theme.D2PulseTheme
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** 已绑定账号的自动刷新间隔：打完对局后 OpenDota 通常要收到一次刷新请求才会尽快解析 */
private const val AUTO_REFRESH_INTERVAL_MS = 10 * 60_000L
/** 回到前台后，离开不足这么久不重新校验数据 */
private const val FOREGROUND_RELOAD_MIN_GAP_MS = 60_000L

/** 对局列表的筛选条件（OpenDota 不支持按开黑人数查询，那一项在本地过滤） */
private data class MatchFilters(val hero: Int? = null, val days: Int? = null, val party: Int = 0) {
    val active: Boolean get() = hero != null || days != null || party > 0
}

/** AI 卡片上的说明：当前显示的是上次保存的分析结果 */
internal fun savedAiNote(entry: AiResultEntry?): String? =
    entry?.let { "这是上次保存的分析结果（${DotaMeta.formatRelativeTime(it.savedAt / 1000L)}）" }

sealed interface Route {
    data object Home : Route
    data object Explore : Route
    data object Mine : Route
    data class Player(val accountId: String) : Route
    data class Match(val matchId: String) : Route
    data class Social(val initialTab: String = "FRIEND") : Route
    data object Blacklist : Route
    data object AiSettings : Route
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun D2PulseRoot(store: LocalStore) {
    var localData by remember { mutableStateOf(store.read()) }
    val context = LocalContext.current
    val client = remember {
        OpenDotaClient(
            baseUrlProvider = { store.read().settings.openDotaBaseUrl },
            apiKeyProvider = { store.read().settings.openDotaApiKey },
            // 接口响应落盘：杀进程后再次打开页面直接读缓存，不用重新等网络
            cacheDir = File(context.cacheDir, "opendota_cache")
        )
    }
    val aiClient = remember { AiClient() }
    val updater = remember { UpdateChecker() }
    val currentVersion = "1.2.3"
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
    var followsEnriched by remember { mutableStateOf<List<EnrichedRelation>>(emptyList()) }
    var blacklistEnriched by remember { mutableStateOf<List<EnrichedRelation>>(emptyList()) }
    var primaryPeers by remember { mutableStateOf<List<PeerStatItem>>(emptyList()) }
    var peersLoading by remember { mutableStateOf(false) }
    var dashboardLoading by remember { mutableStateOf(false) }
    var homeFilter by remember { mutableStateOf("all") }
    // 首页加载的批次号：只让最新一次 reload 的结果（含后台刷新）写回，避免旧的刷新结果覆盖新数据
    val dashboardReq = remember { AtomicInteger(0) }
    // 首页各加载器的数据新鲜程度（是否正在显示缓存、刷新是否失败）
    val dashboardNotices = rememberNoticeBoard()
    // 下拉刷新中：至少显示一小会儿转圈
    var pullRefreshing by remember { mutableStateOf(false) }
    // 待确认导入的备份
    var pendingBackup by remember { mutableStateOf<BackupFile?>(null) }
    var lastReloadAt by remember { mutableStateOf(System.currentTimeMillis()) }

    // Dialog states
    var showBindDialog by remember { mutableStateOf(false) }
    var showRankDialog by remember { mutableStateOf(false) }
    var relationDialogState by remember { mutableStateOf<Triple<String, String, String>?>(null) } // (type, prefillId, prefillRemark)
    var mmrDialogAccount by remember { mutableStateOf<Pair<String, Int?>?>(null) }
    var pendingRelease by remember { mutableStateOf<AppReleaseInfo?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }

    fun checkAppUpdate(manual: Boolean) {
        scope.launch {
            checkingUpdate = true
            val info = runCatching { updater.checkLatest(currentVersion) }.getOrNull()
            checkingUpdate = false
            if (info != null && info.hasUpdate) {
                pendingRelease = info
            } else if (manual) {
                toast(if (info == null) "检查更新失败，请检查网络" else "当前已是最新版本 v$currentVersion")
            }
        }
    }

    // 为已绑定的账号向 OpenDota 提交刷新（标记本地缓存过期，页面先显示旧数据再后台更新）。
    // 每 10 分钟最多一次；返回这次是否真的提交了。
    fun autoRefreshBoundAccounts(): Boolean {
        val data = store.read()
        val now = System.currentTimeMillis()
        if (data.boundAccounts.isEmpty() || now - data.lastAutoRefreshAt < AUTO_REFRESH_INTERVAL_MS) return false
        localData = store.markAutoRefreshed(now)
        data.boundAccounts.forEach { acc ->
            scope.launch { runCatching { client.refreshPlayer(acc.accountId) } }
        }
        return true
    }

    fun reloadDashboard() {
        val data = store.read()
        localData = data
        lastReloadAt = System.currentTimeMillis()
        val req = dashboardReq.incrementAndGet()
        fun <T> deliver(set: (T) -> Unit): (T) -> Unit = { value -> if (dashboardReq.get() == req) set(value) }
        scope.launch {
            dashboardLoading = true
            // 四部分并行加载；本地有缓存时各自先秒开，后台刷新的结果通过 onRefreshed 写回
            coroutineScope {
                launch {
                    val set: (List<BoundAccountCard>) -> Unit = deliver { accountCards = it }
                    val status: (StaleNotice?) -> Unit = deliver { dashboardNotices.set("accounts", it) }
                    runCatching { set(client.loadBoundAccountCards(data.boundAccounts, onRefreshed = set, onStatus = { status(it.toNotice()) })) }
                        .onFailure { toast(it.message ?: "刷新失败") }
                }
                launch {
                    val set: (List<EnrichedRelation>) -> Unit = deliver { friendsEnriched = it }
                    val status: (StaleNotice?) -> Unit = deliver { dashboardNotices.set("friends", it) }
                    runCatching { set(client.loadRelationsEnriched(data.relations.filter { it.type == "FRIEND" }, onRefreshed = set, onStatus = { status(it.toNotice()) })) }
                        .onFailure { toast(it.message ?: "刷新失败") }
                }
                launch {
                    val set: (List<EnrichedRelation>) -> Unit = deliver { followsEnriched = it }
                    val status: (StaleNotice?) -> Unit = deliver { dashboardNotices.set("follows", it) }
                    runCatching { set(client.loadRelationsEnriched(data.relations.filter { it.type == "FOLLOW" }, onRefreshed = set, onStatus = { status(it.toNotice()) })) }
                        .onFailure { toast(it.message ?: "刷新失败") }
                }
                launch {
                    val set: (List<EnrichedRelation>) -> Unit = deliver { blacklistEnriched = it }
                    val status: (StaleNotice?) -> Unit = deliver { dashboardNotices.set("blacklist", it) }
                    runCatching { set(client.loadRelationsEnriched(data.relations.filter { it.type == "BLACKLIST" }, onRefreshed = set, onStatus = { status(it.toNotice()) })) }
                        .onFailure { toast(it.message ?: "刷新失败") }
                }
            }
            dashboardLoading = false
        }
        val primaryId = data.boundAccounts.find { it.isPrimary }?.accountId ?: data.boundAccounts.firstOrNull()?.accountId
        if (primaryId != null) {
            scope.launch {
                peersLoading = true
                val set: (List<PeerStatItem>) -> Unit = deliver { primaryPeers = it }
                val status: (StaleNotice?) -> Unit = deliver { dashboardNotices.set("peers", it) }
                runCatching { set(client.loadPlayerPeers(primaryId, onRefreshed = set, onStatus = { status(it.toNotice()) })) }
                    .onFailure { dashboardNotices.set("peers", StaleNotice(0L, failed = true)) }
                peersLoading = false
            }
        } else {
            primaryPeers = emptyList()
        }
    }

    // 首页 / 我的页面下拉刷新：向 OpenDota 提交刷新 → 重新加载；转圈至少停留 800ms，避免一闪而过
    fun pullToRefresh() {
        if (pullRefreshing) return
        pullRefreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            val data = store.read()
            data.boundAccounts.forEach { acc -> runCatching { client.refreshPlayer(acc.accountId) } }
            localData = store.markAutoRefreshed(started)
            reloadDashboard()
            // OpenDota 解析需要几秒：稍后再拉一次，让刚打完的对局显示出来
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            pullRefreshing = false
            delay(3200L)
            reloadDashboard()
        }
    }

    // 回到前台：离开超过一分钟就重新校验数据，并顺带触发绑定账号的自动刷新（10 分钟节流）
    val foregroundTick by ForegroundSignal.ticks.collectAsState()
    LaunchedEffect(foregroundTick) {
        if (foregroundTick == 0) return@LaunchedEffect
        if (System.currentTimeMillis() - lastReloadAt < FOREGROUND_RELOAD_MIN_GAP_MS) return@LaunchedEffect
        val refreshed = autoRefreshBoundAccounts()
        reloadDashboard()
        if (refreshed) {
            delay(4000L)
            reloadDashboard()
        }
    }

    LaunchedEffect(Unit) {
        reloadDashboard()
        checkAppUpdate(manual = false)
    }

    // ---- 数据备份与恢复（四端共用的 JSON 格式）----
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(BackupCodec.encode(store.read()).toByteArray(Charsets.UTF_8))
                } ?: error("无法打开文件")
            }.onSuccess { toast("备份已导出") }
                .onFailure { toast("导出失败：${it.message}") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val text = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                }.getOrNull()
                if (text == null) {
                    toast("备份文件读取失败")
                } else {
                    runCatching { BackupCodec.decode(text) }
                        .onSuccess { pendingBackup = it }
                        .onFailure { toast(it.message ?: "备份文件无法识别") }
                }
            }
        }
    }
    fun exportBackup() {
        exportLauncher.launch("d2pulse-backup-${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())}.json")
    }

    // AI 分析结果按对象保存在本机：再次打开时直接显示，不必重新调用模型
    fun aiRecall(key: String): AiResultEntry? = store.read().aiResults[key]
    fun aiRemember(key: String, text: String, model: String) {
        localData = store.saveAiResult(key, text, model)
    }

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
                            is Route.Social -> "社交关系 · 好友 / 关注 / 队友"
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
                // 以当前路由为 key：例如从玩家 A 进入玩家 B 时页面状态会重新建立，不会短暂显示上一位玩家的数据
                key(current) {
                    when (current) {
                        Route.Home -> HomeScreen(
                            localData = localData,
                            accountCards = accountCards,
                            friends = friendsEnriched,
                            follows = followsEnriched,
                            peers = primaryPeers,
                            loading = dashboardLoading,
                            activeFilter = homeFilter,
                            refreshing = pullRefreshing,
                            notice = dashboardNotices.overall,
                            aiClient = aiClient,
                            onSelectFilter = { homeFilter = it },
                            onRefresh = ::pullToRefresh,
                            onRetry = { reloadDashboard() },
                            onOpenBind = { showBindDialog = true },
                            onOpenRank = { showRankDialog = true },
                            onOpenSocial = { tab -> push(Route.Social(tab)) },
                            onOpenBlacklist = { push(Route.Blacklist) },
                            onOpenExplore = { switchTab(Route.Explore) },
                            onOpenPlayer = { push(Route.Player(it)) },
                            onOpenAiSettings = { push(Route.AiSettings) },
                            onAddRelation = { type -> relationDialogState = Triple(type, "", "") },
                            onSearch = { q -> client.searchPlayers(q) },
                            onCopyText = { clipboard.setText(AnnotatedString(it)); toast("已复制分析内容") },
                            onToast = ::toast,
                            aiRecall = ::aiRecall,
                            aiRemember = ::aiRemember
                        )

                        Route.Explore -> ExploreScreen(
                            localData = localData,
                            client = client,
                            aiClient = aiClient,
                            onOpenPlayer = { push(Route.Player(it)) },
                            onOpenRank = { showRankDialog = true },
                            onOpenAiSettings = { push(Route.AiSettings) },
                            onCopyText = { clipboard.setText(AnnotatedString(it)); toast("已复制分析内容") },
                            onToast = ::toast,
                            aiRecall = ::aiRecall,
                            aiRemember = ::aiRemember
                        )

                        Route.Mine -> MineScreen(
                            localData = localData,
                            accountCards = accountCards,
                            friendsCount = localData.relations.count { it.type == "FRIEND" },
                            followsCount = localData.relations.count { it.type == "FOLLOW" },
                            blacklistCount = localData.relations.count { it.type == "BLACKLIST" },
                            currentVersion = currentVersion,
                            checkingUpdate = checkingUpdate,
                            notice = dashboardNotices.overall,
                            refreshing = pullRefreshing,
                            onToggleTheme = { localData = store.updateSettings { it.copy(darkMode = !it.darkMode) } },
                            onRefresh = ::pullToRefresh,
                            onRetry = { reloadDashboard() },
                            onExportBackup = ::exportBackup,
                            onImportBackup = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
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
                            onOpenSocial = { tab -> push(Route.Social(tab)) },
                            onOpenBlacklist = { push(Route.Blacklist) },
                            onOpenRank = { showRankDialog = true },
                            onOpenAiSettings = { push(Route.AiSettings) },
                            onCheckUpdate = { checkAppUpdate(manual = true) }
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
                            onBack = { pop() },
                            onToast = ::toast,
                            aiRecall = ::aiRecall,
                            aiRemember = ::aiRemember
                        )

                        is Route.Match -> MatchDetailScreenV2(
                            matchId = current.matchId,
                            localData = localData,
                            client = client,
                            aiClient = aiClient,
                            primaryPeers = primaryPeers,
                            onOpenPlayer = { push(Route.Player(it)) },
                            onOpenAiSettings = { push(Route.AiSettings) },
                            onCopyText = {
                                clipboard.setText(AnnotatedString(it))
                                toast("已复制")
                            },
                            onToast = ::toast,
                            aiRecall = ::aiRecall,
                            aiRemember = ::aiRemember
                        )

                        is Route.Social -> SocialCenterScreen(
                            initialTab = current.initialTab,
                            friends = friendsEnriched,
                            follows = followsEnriched,
                            peers = primaryPeers,
                            peersLoading = peersLoading,
                            hasPrimaryAccount = localData.boundAccounts.isNotEmpty(),
                            onAddRelation = { type -> relationDialogState = Triple(type, "", "") },
                            onQuickSaveRelation = { type, id, name ->
                                localData = store.upsertRelation(id, type, name, if (type == "FOLLOW") "关注" else "好友")
                                reloadDashboard()
                                toast(if (type == "FRIEND") "已将 $name 加为好友" else "已关注 $name")
                            },
                            onRemoveRelation = { type, id ->
                                localData = store.removeRelation(id, type)
                                reloadDashboard()
                                toast(if (type == "FRIEND") "已移除好友" else "已取消关注")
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
                            tag = when (type) { "BLACKLIST" -> "避坑"; "FOLLOW" -> "关注"; else -> "好友" }
                        )
                        relationDialogState = null
                        reloadDashboard()
                        toast(when (type) { "FRIEND" -> "已添加好友"; "FOLLOW" -> "已关注该玩家"; else -> "已加入黑名单" })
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

        // 导入备份前确认：说明会导入多少条，且是"合并"而不是覆盖
        pendingBackup?.let { backup ->
            val accCount = backup.accounts.size
            val relCount = backup.relations.size
            AlertDialog(
                onDismissRequest = { pendingBackup = null },
                title = { Text("导入备份", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        "将导入 $accCount 个账号、$relCount 条好友 / 关注 / 黑名单，与现有数据合并（不会覆盖）。继续？",
                        fontSize = 13.sp
                    )
                },
                confirmButton = {
                    Button(onClick = {
                        val (next, result) = store.importBackup(backup)
                        localData = next
                        pendingBackup = null
                        reloadDashboard()
                        toast(
                            "导入完成：账号 ${result.importedAccounts} 个，好友 / 关注 / 黑名单 ${result.importedRelations} 条" +
                                if (result.skipped > 0) "，跳过无效条目 ${result.skipped} 条" else ""
                        )
                    }) { Text("导入") }
                },
                dismissButton = { TextButton(onClick = { pendingBackup = null }) { Text("取消") } }
            )
        }

        pendingRelease?.let { rel ->
            AppUpdateDialog(
                release = rel,
                currentVersion = currentVersion,
                updater = updater,
                onDismiss = { pendingRelease = null },
                onToast = ::toast
            )
        }
    }
}

// ==================== HOME SCREEN ====================
/**
 * loading 持续超过 [delayMs] 才返回 true。
 * 本地缓存命中时加载瞬间就完成，稍等一下再显示转圈，避免打开已缓存页面时转圈一闪而过。
 */
@Composable
internal fun rememberDelayedLoading(loading: Boolean, delayMs: Long = 120): Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            delay(delayMs)
            shown = true
        } else {
            shown = false
        }
    }
    return loading && shown
}

@Composable
private fun HomeScreen(
    localData: LocalStoreData,
    accountCards: List<BoundAccountCard>,
    friends: List<EnrichedRelation>,
    follows: List<EnrichedRelation>,
    peers: List<PeerStatItem>,
    loading: Boolean,
    activeFilter: String,
    refreshing: Boolean,
    notice: StaleNotice?,
    aiClient: AiClient,
    onSelectFilter: (String) -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onOpenBind: () -> Unit,
    onOpenRank: () -> Unit,
    onOpenSocial: (String) -> Unit,
    onOpenBlacklist: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenPlayer: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onAddRelation: (String) -> Unit,
    onSearch: suspend (String) -> List<SearchCandidate>,
    onCopyText: (String) -> Unit,
    onToast: (String) -> Unit,
    aiRecall: (String) -> AiResultEntry?,
    aiRemember: (String, String, String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    val showLoading = rememberDelayedLoading(loading)
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<SearchCandidate>>(emptyList()) }
    var socialTab by remember { mutableStateOf("FRIEND") }
    // AI 周报按"账号筛选"保存：切换筛选后各自显示上次的结果
    val aiKey = "weekly:$activeFilter"
    val savedWeekly = remember(aiKey) { aiRecall(aiKey) }
    var aiWeeklyText by remember(aiKey) { mutableStateOf(savedWeekly?.text) }
    // 当前显示的是不是之前保存的结果（是的话卡片上说明，并提示可以重新分析）
    var aiWeeklyIsSaved by remember(aiKey) { mutableStateOf(savedWeekly != null) }
    var aiWeeklyLoading by remember(aiKey) { mutableStateOf(false) }
    var aiWeeklyError by remember(aiKey) { mutableStateOf<String?>(null) }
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

    ArcoPullRefresh(refreshing = refreshing, onRefresh = onRefresh) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
        notice?.let { n ->
            item { StaleBanner(n, onRetry = onRetry) }
        }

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
                    showLoading && accountCards.isEmpty() -> {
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
                                .onSuccess {
                                    aiWeeklyText = it
                                    aiWeeklyIsSaved = false
                                    aiRemember(aiKey, it, aiProfile.model)
                                }
                                .onFailure { aiWeeklyError = it.message ?: "AI 分析失败" }
                            aiWeeklyLoading = false
                        }
                    },
                    onOpenSettings = onOpenAiSettings,
                    onCopy = onCopyText,
                    savedNote = if (aiWeeklyIsSaved) savedAiNote(savedWeekly) else null
                )
            }
        }

        // 2x2 Quick Tool Tiles
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolTile("版本答案", "高分局实时胜率", "♛", "blue", Modifier.weight(1f), onOpenExplore)
                    ToolTile("社交中心", "好友 / 关注 / 队友", "友", "green", Modifier.weight(1f)) { onOpenSocial("FRIEND") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolTile("避坑黑名单", "${localData.relations.count { it.type == "BLACKLIST" }} 条记录", "盾", "red", Modifier.weight(1f), onOpenBlacklist)
                    ToolTile("段位分数表", "先锋至冠绝", "★", "orange", Modifier.weight(1f), onOpenRank)
                }
            }
        }

        // Separated Friends / Follows / Teammates Quick Card
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("好友 / 关注 / 队友", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Text(
                        if (socialTab == "PEERS") "全部队友 ›" else "＋ 添加",
                        color = arco.blue,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            if (socialTab == "PEERS") onOpenSocial("PEERS") else onAddRelation(socialTab)
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                ArcoSegmented(
                    options = listOf(
                        "FRIEND" to "好友 (${friends.size})",
                        "FOLLOW" to "关注 (${follows.size})",
                        "PEERS" to "队友 (${peers.size})"
                    ),
                    selectedKey = socialTab,
                    onSelect = { socialTab = it }
                )
                Spacer(Modifier.height(8.dp))
                when (socialTab) {
                    "FRIEND" -> if (friends.isEmpty()) {
                        Text("暂未添加开黑好友，可点右上角输入 ID 或去「队友」一键添加", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        friends.take(5).forEach { fr ->
                            HomeRelationItem(fr.personaName, fr.rankShort, fr.rankTag, fr.item.remark.ifBlank { "ID ${fr.item.accountId}" }) {
                                onOpenPlayer(fr.item.accountId)
                            }
                        }
                    }

                    "FOLLOW" -> if (follows.isEmpty()) {
                        Text("暂未关注大神或选手，进入任意玩家档案可一键关注", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        follows.take(5).forEach { fl ->
                            HomeRelationItem(fl.personaName, fl.rankShort, fl.rankTag, fl.item.remark.ifBlank { "ID ${fl.item.accountId}" }) {
                                onOpenPlayer(fl.item.accountId)
                            }
                        }
                    }

                    else -> if (peers.isEmpty()) {
                        Text("绑定主号后自动同步最近一起玩过的历史队友", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(vertical = 8.dp))
                    } else {
                        peers.take(5).forEach { pr ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onOpenPlayer(pr.accountId) }.padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    AvatarBadge(pr.personaName, size = 34.dp, circle = true)
                                    Column {
                                        Text(pr.personaName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                        Text("同队 ${pr.withGames}局 (${DotaMeta.fmtPct(pr.winRate)})", fontSize = 11.sp, color = arco.text3)
                                    }
                                }
                                ArcoTag(DotaMeta.fmtPct(pr.winRate), if (pr.winRate >= 50.0) "green" else "red")
                            }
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
}

@Composable
private fun HomeRelationItem(name: String, rankShort: String, rankTag: String, sub: String, onClick: () -> Unit) {
    val arco = LocalArco.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AvatarBadge(name, size = 34.dp, circle = true)
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                    ArcoTag(rankShort, rankTag)
                }
                Text(sub, fontSize = 11.sp, color = arco.text3)
            }
        }
        Text("查看 ›", color = arco.blue, fontSize = 12.sp)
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
    onBack: () -> Unit,
    onToast: (String) -> Unit,
    aiRecall: (String) -> AiResultEntry?,
    aiRemember: (String, String, String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(GameModeFilter.RANKED) }
    var subTab by remember { mutableStateOf("matches") } // matches | radar | heroes | trend | peers
    var resultFilter by remember { mutableStateOf("all") }
    var radarRange by remember { mutableStateOf("20") }

    var overview by remember { mutableStateOf<PlayerOverview?>(null) }
    var loading by remember { mutableStateOf(true) }
    // 没有缓存且加载失败时的错误文案；非空时页面显示失败态 + 重试，而不是一直转圈
    var loadError by remember { mutableStateOf<String?>(null) }
    var radar by remember { mutableStateOf<RadarData?>(null) }
    var heroes by remember { mutableStateOf<List<HeroStatItem>>(emptyList()) }
    var peers by remember { mutableStateOf<List<PeerStatItem>>(emptyList()) }
    var subLoading by remember { mutableStateOf(false) }
    // 本地缓存命中时加载瞬间完成，转圈延迟出现，避免一闪而过
    val showLoading = rememberDelayedLoading(loading && overview == null)
    val subShowLoading = rememberDelayedLoading(subLoading)
    // 这个页面上各块数据的新鲜程度：是否正在显示缓存、刷新是否失败（顶部提示条用）
    val notices = rememberNoticeBoard()
    var refreshing by remember { mutableStateOf(false) }

    // 对局列表的筛选与分页：不筛选时前 20 场来自概览，"加载更多"从第 21 场开始；有筛选时全部来自对局列表接口
    var filters by remember { mutableStateOf(MatchFilters()) }
    var extraMatches by remember { mutableStateOf<List<MatchSummary>>(emptyList()) }
    var listOffset by remember { mutableStateOf(20) }
    var hasMore by remember { mutableStateOf(true) }
    var listLoading by remember { mutableStateOf(false) }
    var listReq by remember { mutableStateOf(0) }
    var showHeroPicker by remember { mutableStateOf(false) }
    var showDaysDialog by remember { mutableStateOf(false) }
    var showPartyDialog by remember { mutableStateOf(false) }

    // 段位 / 参考分走势
    var trend by remember { mutableStateOf<RankTrend?>(null) }
    var trendLoading by remember { mutableStateOf(false) }

    // AI 分析结果按"玩家 + 模式"保存在本机：再次打开时直接显示上次的结果
    val aiKey = "player:$accountId:${mode.key}"
    val savedAnalysis = remember(aiKey) { aiRecall(aiKey) }
    var aiResult by remember(aiKey) { mutableStateOf(savedAnalysis?.text) }
    var aiIsSaved by remember(aiKey) { mutableStateOf(savedAnalysis != null) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()

    val boundAccount = localData.boundAccounts.find { it.accountId == accountId }
    val primaryId = localData.boundAccounts.find { it.isPrimary }?.accountId ?: localData.boundAccounts.firstOrNull()?.accountId
    val friendItem = localData.relations.find { it.accountId == accountId && it.type == "FRIEND" }
    val followItem = localData.relations.find { it.accountId == accountId && it.type == "FOLLOW" }
    val blackItem = localData.relations.find { it.accountId == accountId && it.type == "BLACKLIST" }

    fun loadOverview() {
        // 请求令牌：模式已切换时，旧请求和后台刷新的结果不再写回
        val reqMode = mode
        scope.launch {
            loading = true
            loadError = null
            runCatching {
                client.loadPlayerOverview(
                    accountId,
                    mode,
                    boundAccount,
                    primaryId,
                    onRefreshed = { fresh -> if (mode == reqMode) overview = fresh },
                    onStatus = { s -> if (mode == reqMode) notices.set("overview", s.toNotice()) }
                ).let { ov ->
                    if (mode == reqMode) {
                        overview = ov
                        if (ov.isPublic) store.recordHistory(accountId, ov.personaName, ov.rankShort)
                    }
                }
            }.onFailure { e ->
                if (mode == reqMode) {
                    // 没有可显示的数据才进入失败态；已有数据时继续显示，由提示条说明刷新失败
                    if (overview == null) loadError = e.message ?: "加载玩家数据失败"
                }
            }
            loading = false
        }
    }

    fun resetMatchList() {
        // 作正在进行中的加载
        listReq++
        extraMatches = emptyList()
        listOffset = if (filters.active) 0 else 20
        hasMore = true
        listLoading = false
    }

    fun loadMatchList(reset: Boolean) {
        if (listLoading) return
        if (!reset && !hasMore) return
        val req = ++listReq
        val reqMode = mode
        val reqFilters = filters
        scope.launch {
            listLoading = true
            runCatching {
                var offset = if (reset) (if (reqFilters.active) 0 else 20) else listOffset
                var collected = emptyList<MatchSummary>()
                var more = false
                // 开黑人数 OpenDota 不支持筛选：某一页被过滤空了就继续取下一页（最多 5 页）
                for (hop in 0 until 5) {
                    val page = client.loadMatchList(
                        accountId,
                        reqMode,
                        offset,
                        heroId = reqFilters.hero,
                        days = reqFilters.days,
                        onStatus = { s -> if (req == listReq) notices.set("list", s.toNotice()) }
                    )
                    if (req != listReq) return@launch
                    offset += page.matches.size
                    more = page.hasMore
                    collected = collected + page.matches.filter { reqFilters.party == 0 || it.partySize == reqFilters.party }
                    if (collected.isNotEmpty() || !more) break
                }
                extraMatches = if (reset) collected else extraMatches + collected
                listOffset = offset
                hasMore = more
            }.onFailure { e -> if (req == listReq) onToast(e.message ?: "对局列表加载失败") }
            if (req == listReq) listLoading = false
        }
    }

    fun applyFilters(next: MatchFilters) {
        filters = next
        resetMatchList()
        if (next.active) loadMatchList(reset = true)
    }

    fun loadTrend() {
        scope.launch {
            trendLoading = true
            runCatching { client.loadRankTrend(accountId, onStatus = { s -> notices.set("trend", s.toNotice()) }) }
                .onSuccess { trend = it }
                .onFailure { onToast(it.message ?: "段位走势获取失败") }
            trendLoading = false
        }
    }

    fun loadRadar() {
        // 结果只写回对应的"模式 + 范围"，快速切换时不会被旧请求覆盖
        val reqMode = mode
        val reqRange = radarRange
        fun deliver(value: RadarData) {
            if (mode == reqMode && radarRange == reqRange) radar = value
        }
        scope.launch {
            subLoading = true
            runCatching {
                deliver(
                    client.loadPlayerRadar(
                        accountId, mode, radarRange,
                        onRefreshed = { fresh -> deliver(fresh) },
                        onStatus = { s -> if (mode == reqMode && radarRange == reqRange) notices.set("radar", s.toNotice()) }
                    )
                )
            }.onFailure { onToast(it.message ?: "雷达计算失败") }
            subLoading = false
        }
    }

    fun loadHeroes() {
        val reqMode = mode
        fun deliver(value: List<HeroStatItem>) {
            if (mode == reqMode) heroes = value
        }
        scope.launch {
            subLoading = true
            runCatching {
                deliver(
                    client.loadPlayerHeroes(
                        accountId, mode,
                        onRefreshed = { fresh -> deliver(fresh) },
                        onStatus = { s -> if (mode == reqMode) notices.set("heroes", s.toNotice()) }
                    )
                )
            }.onFailure { onToast(it.message ?: "英雄统计加载失败") }
            subLoading = false
        }
    }

    fun loadPeers() {
        scope.launch {
            subLoading = true
            runCatching {
                peers = client.loadPlayerPeers(
                    accountId,
                    onRefreshed = { fresh -> peers = fresh },
                    onStatus = { s -> notices.set("peers", s.toNotice()) }
                )
            }.onFailure { onToast(it.message ?: "开黑战友加载失败") }
            subLoading = false
        }
    }

    // 下拉刷新 / 提示条上的重试：向 OpenDota 提交刷新，然后把当前页面的数据全部重新拉一遍
    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            runCatching { client.refreshPlayer(accountId) }
            loadOverview()
            resetMatchList()
            if (filters.active) loadMatchList(reset = true)
            if (subTab == "trend") loadTrend()
            if (subTab == "radar") loadRadar()
            if (subTab == "heroes") loadHeroes()
            if (subTab == "peers") loadPeers()
            // 转圈至少停留 800ms，避免一闪而过
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    LaunchedEffect(accountId, mode, localData.boundAccounts) {
        radar = null
        heroes = emptyList()
        trend = null
        resetMatchList()
        loadOverview()
        if (subTab == "radar") loadRadar()
        if (subTab == "heroes") loadHeroes()
        if (subTab == "trend") loadTrend()
    }

    if (overview == null) {
        val err = loadError
        if (err != null) {
            ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
                ErrorBox(err, onRetry = { loadOverview() })
            }
            return
        }
        if (showLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    Spacer(Modifier.height(10.dp))
                    Text("正在从 OpenDota 拉取实时战绩...", fontSize = 13.sp, color = arco.text3)
                }
            }
        }
        return
    }

    val ov = overview ?: return

    if (showHeroPicker) {
        HeroPickerDialog(
            selected = filters.hero,
            onSelect = { id -> applyFilters(filters.copy(hero = id)) },
            onDismiss = { showHeroPicker = false }
        )
    }
    if (showDaysDialog) {
        AlertDialog(
            onDismissRequest = { showDaysDialog = false },
            title = { Text("时间范围", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    val options = listOf(null to "全部时间", 7 to "近 7 天", 30 to "近 30 天", 90 to "近 90 天", 365 to "近一年")
                    options.forEach { (days, label) ->
                        val active = filters.days == days
                        Text(
                            label,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) arco.blue else arco.text1,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showDaysDialog = false
                                    applyFilters(filters.copy(days = days))
                                }
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDaysDialog = false }) { Text("关闭") } }
        )
    }
    if (showPartyDialog) {
        AlertDialog(
            onDismissRequest = { showPartyDialog = false },
            title = { Text("开黑人数", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    val options = listOf(0 to "不限", 1 to "单排", 2 to "2 人", 3 to "3 人", 4 to "4 人", 5 to "5 人")
                    options.forEach { (party, label) ->
                        val active = filters.party == party
                        Text(
                            label,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) arco.blue else arco.text1,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showPartyDialog = false
                                    applyFilters(filters.copy(party = party))
                                }
                                .padding(vertical = 10.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("OpenDota 不支持按开黑人数查询，这一项会在已加载的对局里过滤。", fontSize = 11.sp, color = arco.text3)
                }
            },
            confirmButton = { TextButton(onClick = { showPartyDialog = false }) { Text("关闭") } }
        )
    }

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        // OpenDota 查不到这个账号：和"没开公开比赛数据"是两回事，提示要区分开
        if (!ov.hasProfile) {
            item {
                ArcoCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AvatarBadge("未找到", size = 44.dp)
                        Column {
                            Text("未找到该账号", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                            Text("ID: ${ov.accountId}", fontSize = 12.sp, color = arco.text3)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "OpenDota 没有这个账号的资料。可能是 ID 不对（支持 32 位游戏 ID，如 898754153；或 17 位 Steam64 ID），" +
                            "也可能是 OpenDota 还没收录——点「尝试刷新」让它去 Steam 查一次，稍后再看。",
                        fontSize = 12.sp,
                        color = arco.text2,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::refreshAll, modifier = Modifier.weight(1f), shape = RoundedCornerShape(6.dp)) {
                            Text("↻ 尝试刷新", fontSize = 12.sp)
                        }
                        OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f), shape = RoundedCornerShape(6.dp)) {
                            Text("返回首页", fontSize = 12.sp)
                        }
                    }
                }
            }
            return@LazyColumn
        }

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
                        ArcoTag("暂无对局数据", "orange")
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        "OpenDota 还没有这个玩家的对局记录。两种可能：对方没有在 Dota 2「设置 → 社交」里开启「公开比赛数据」；" +
                            "或者 OpenDota 还没去 Steam 同步过这个账号。点下方刷新会让 OpenDota 立即同步一次，通常几十秒后就有数据。",
                        fontSize = 12.sp,
                        color = arco.text2,
                        lineHeight = 19.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::refreshAll, modifier = Modifier.weight(1f), shape = RoundedCornerShape(6.dp)) {
                            Text("↻ 尝试刷新", fontSize = 12.sp)
                        }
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
                            onClick = ::refreshAll,
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text(if (refreshing) "刷新中..." else "↻ 刷新", fontSize = 12.sp) }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = ::refreshAll,
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) { Text("↻", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    if (followItem != null) {
                                        onLocalDataChanged(store.removeRelation(accountId, "FOLLOW"))
                                        onToast("已取消关注")
                                    } else {
                                        onAddRelation("FOLLOW", accountId, ov.personaName)
                                    }
                                },
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) { Text(if (followItem != null) "已关注" else "＋关注", fontSize = 11.sp) }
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
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) { Text(if (friendItem != null) "✓ 好友" else "＋好友", fontSize = 11.sp) }
                        }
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
                        }.onSuccess {
                            aiResult = it
                            aiIsSaved = false
                            aiRemember(aiKey, it, aiProfile.model)
                        }.onFailure { aiError = it.message ?: "AI 分析失败" }
                        aiLoading = false
                    }
                },
                onOpenSettings = onOpenAiSettings,
                onCopy = onCopyText,
                savedNote = if (aiIsSaved) savedAiNote(savedAnalysis) else null
            )
        }

        // Sub-Tabs Card
        item {
            ArcoCard {
                ArcoSegmented(
                    options = listOf(
                        "matches" to "对局", "radar" to "能力", "heroes" to "英雄",
                        "trend" to "段位走势", "peers" to "战友"
                    ),
                    selectedKey = subTab,
                    onSelect = { tab ->
                        subTab = tab
                        if (tab == "radar" && radar == null) loadRadar()
                        if (tab == "heroes" && heroes.isEmpty()) loadHeroes()
                        if (tab == "trend" && trend == null) loadTrend()
                        if (tab == "peers" && peers.isEmpty()) loadPeers()
                    }
                )
                Spacer(Modifier.height(12.dp))

                when (subTab) {
                    "matches" -> {
                        // 筛选条：英雄 / 时间范围 / 开黑人数
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilterChipItem(filters.hero?.let { "英雄：${DotaMeta.getHero(it).name}" } ?: "按英雄筛选", filters.hero != null) { showHeroPicker = true }
                            FilterChipItem(filters.days?.let { "近 $it 天" } ?: "时间范围", filters.days != null) { showDaysDialog = true }
                            FilterChipItem(if (filters.party > 0) "${filters.party} 人开黑" else "开黑人数", filters.party > 0) { showPartyDialog = true }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (filters.active) "点击对局查看 10 人详情" else "点击对局查看 10 人详情 · 可筛选",
                                fontSize = 11.sp,
                                color = arco.text3
                            )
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
                        if (filters.active) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "清除筛选",
                                fontSize = 11.sp,
                                color = arco.blue,
                                modifier = Modifier.clickable { applyFilters(MatchFilters()) }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        // 不筛选时前 20 场来自概览，后面的页从对局列表接口追加；有筛选时全部来自对局列表接口
                        val base = if (filters.active) emptyList() else ov.matches
                        val source = base + extraMatches
                        val list = source
                            .filter { filters.party == 0 || it.partySize == filters.party }
                            .filter { resultFilter == "all" || (resultFilter == "win" && it.win) || (resultFilter == "loss" && !it.win) }
                        if (list.isEmpty() && !listLoading) {
                            Text(
                                if (filters.active) "该筛选条件下没有对局" else "该模式下暂无公开对局",
                                fontSize = 12.sp,
                                color = arco.text3,
                                modifier = Modifier.padding(vertical = 14.dp)
                            )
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
                                        HeroTile(m.heroShort, m.heroColorHex, m.heroIconUrl)
                                        Column {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                                Text(m.heroName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = arco.text1)
                                                ArcoTag(if (m.win) "胜" else "负", if (m.win) "green" else "red")
                                            }
                                            // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
                                            Text("${DotaMeta.whenText(m.startTime, m.ago)} · ${m.party} · ${m.avgRankShort}", fontSize = 11.sp, color = arco.text3)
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
                        val canLoadMore = hasMore && (filters.active || base.size >= 20)
                        when {
                            listLoading -> Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            canLoadMore && list.isNotEmpty() -> Text(
                                "加载更多对局",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = arco.blue,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { loadMatchList(reset = false) }
                                    .padding(vertical = 10.dp),
                                textAlign = TextAlign.Center
                            )
                            else -> if (!hasMore && source.size > 20) {
                                Text("已经到底了", fontSize = 11.sp, color = arco.text3, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), textAlign = TextAlign.Center)
                            }
                        }
                    }

                    "trend" -> {
                        val t = trend
                        when {
                            (subShowLoading || trendLoading) && t == null -> {
                                Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                            t == null || !t.hasData -> {
                                Text(
                                    "暂无可用的段位走势数据。OpenDota 只为部分玩家保留段位历史，近期也没有足够的天梯对局用来估算。",
                                    fontSize = 12.sp,
                                    color = arco.text3,
                                    lineHeight = 18.sp,
                                    modifier = Modifier.padding(vertical = 14.dp)
                                )
                            }
                            else -> {
                                val pts = t.points
                                val last = pts.last()
                                val best = pts.maxByOrNull { it.mmr ?: it.estimatedMmr } ?: last
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (t.source == RankTrendBuilder.SOURCE_HISTORY) "段位变化历史" else "按对局平均段位估算",
                                        fontSize = 12.sp,
                                        color = arco.text2
                                    )
                                    ArcoTag("${pts.size} 个记录点", "gray")
                                }
                                Spacer(Modifier.height(8.dp))
                                RankTrendChart(pts)
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(arco.fill1)
                                        .padding(vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    StatCell("当前段位", last.rankShort, arco.blue, Modifier.weight(1f))
                                    StatCell("参考分", (last.mmr ?: last.estimatedMmr).toString(), arco.text1, Modifier.weight(1f))
                                    StatCell("期间最高", best.rankShort, arco.green, Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "参考分按段位估算，不是天梯分数。" + if (t.source == RankTrendBuilder.SOURCE_MATCHES) {
                                        "每个点是当天天梯对局的平均段位（匹配按分数排队，平均段位接近当时的段位）。"
                                    } else "",
                                    fontSize = 11.sp,
                                    color = arco.text3,
                                    lineHeight = 17.sp
                                )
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
                        if (subShowLoading || rd == null) {
                            Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            RadarChartCanvas(rd)
                            Spacer(Modifier.height(8.dp))
                            val mt = rd.metrics
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(arco.fill1).padding(vertical = 8.dp)) {
                                    StatCell("场均GPM", mt.avgGpm.toString(), arco.orange, Modifier.weight(1f))
                                    StatCell("场均XPM", mt.avgXpm.toString(), arco.blue, Modifier.weight(1f))
                                    StatCell("场均KDA", DotaMeta.fmt1(mt.avgKda), arco.text1, Modifier.weight(1f))
                                }
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(arco.fill1).padding(vertical = 8.dp)) {
                                    StatCell("场均输出", "${DotaMeta.fmt1(mt.avgHeroDmg / 1000.0)}k", arco.red, Modifier.weight(1f))
                                    StatCell("场均推塔", "${DotaMeta.fmt1(mt.avgTowerDmg / 1000.0)}k", arco.green, Modifier.weight(1f))
                                    StatCell("场均阵亡", DotaMeta.fmt1(mt.avgDeaths), arco.text2, Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    "heroes" -> {
                        if (subShowLoading) {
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
                                    HeroTile(h.short, h.colorHex, h.heroIconUrl)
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

                    else -> {
                        if (subShowLoading) {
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
                                            val agTxt = if (pr.againstGames > 0) " · 对手 ${pr.againstGames}局(${DotaMeta.fmtPct(pr.againstWinRate)})" else ""
                                            Text("同队 ${pr.withGames}局 (${DotaMeta.fmtPct(pr.winRate)})$agTxt", fontSize = 11.sp, color = arco.text3)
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

// Match detail UI is implemented in MatchDetailScreen.kt (MatchDetailScreenV2)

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
    onToast: (String) -> Unit,
    aiRecall: (String) -> AiResultEntry?,
    aiRemember: (String, String, String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    var role by remember { mutableStateOf("all") }
    var list by remember { mutableStateOf<List<MetaHeroItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val showLoading = rememberDelayedLoading(loading)
    // 版本分析的 AI 结果按定位保存：再次打开时直接显示上次的结果
    val aiKey = "meta:$role"
    val savedAnalysis = remember(aiKey) { aiRecall(aiKey) }
    var aiResult by remember(aiKey) { mutableStateOf(savedAnalysis?.text) }
    var aiIsSaved by remember(aiKey) { mutableStateOf(savedAnalysis != null) }
    var aiLoading by remember { mutableStateOf(false) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val aiProfile = localData.settings.currentAiProfile()
    val notices = rememberNoticeBoard()
    var refreshing by remember { mutableStateOf(false) }

    fun loadMeta() {
        // 请求令牌：切到其它定位后，旧定位的后台刷新结果不再写回
        val reqRole = role
        loading = true
        scope.launch {
            runCatching {
                list = client.loadMetaHeroes(
                    role,
                    onRefreshed = { fresh -> if (role == reqRole) list = fresh },
                    onStatus = { s -> if (role == reqRole) notices.set("meta", s.toNotice()) }
                )
            }.onFailure { onToast(it.message ?: "加载版本榜失败") }
            loading = false
        }
    }

    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val started = System.currentTimeMillis()
            loadMeta()
            delay((800L - (System.currentTimeMillis() - started)).coerceAtLeast(0L))
            refreshing = false
        }
    }

    LaunchedEffect(role) { loadMeta() }

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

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
                                .onSuccess {
                                    aiResult = it
                                    aiIsSaved = false
                                    aiRemember(aiKey, it, aiProfile.model)
                                }
                                .onFailure { aiError = it.message ?: "AI 版本分析失败" }
                            aiLoading = false
                        }
                    },
                    onOpenSettings = onOpenAiSettings,
                    onCopy = onCopyText,
                    savedNote = if (aiIsSaved) savedAiNote(savedAnalysis) else null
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
                if (showLoading) {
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
                                HeroTile(h.short, h.colorHex, h.heroIconUrl)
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
}

// ==================== MINE SCREEN ====================
@Composable
private fun MineScreen(
    localData: LocalStoreData,
    accountCards: List<BoundAccountCard>,
    friendsCount: Int,
    followsCount: Int,
    blacklistCount: Int,
    currentVersion: String,
    checkingUpdate: Boolean,
    notice: StaleNotice?,
    refreshing: Boolean,
    onToggleTheme: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onOpenBind: () -> Unit,
    onOpenPlayer: (String) -> Unit,
    onSetPrimary: (String) -> Unit,
    onUnbind: (String) -> Unit,
    onOpenSocial: (String) -> Unit,
    onOpenBlacklist: () -> Unit,
    onOpenRank: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onCheckUpdate: () -> Unit
) {
    val arco = LocalArco.current
    val curAi = localData.settings.currentAiProfile()
    ArcoPullRefresh(refreshing = refreshing, onRefresh = onRefresh) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        notice?.let { n -> item { StaleBanner(n, onRetry = onRetry) } }

        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AvatarBadge("我", size = 44.dp, circle = true)
                        Column {
                            Text("D2Pulse 纯净版 v$currentVersion", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = arco.text1)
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
                    StatCell("好友", friendsCount.toString(), arco.green, Modifier.weight(1f).clickable { onOpenSocial("FRIEND") })
                    StatCell("关注", followsCount.toString(), arco.blue, Modifier.weight(1f).clickable { onOpenSocial("FOLLOW") })
                    StatCell("黑名单", blacklistCount.toString(), arco.red, Modifier.weight(1f).clickable { onOpenBlacklist() })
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
                MenuRow("好友 / 关注 / 历史队友", "好友$friendsCount · 关注$followsCount ›") { onOpenSocial("FRIEND") }
                HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                MenuRow("避坑黑名单管理", "$blacklistCount 人 ›", onOpenBlacklist)
                HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                MenuRow("天梯段位分数对照表", "查看 ›", onOpenRank)
                HorizontalDivider(color = arco.border, thickness = 0.5.dp)
                MenuRow(
                    "检查应用更新",
                    if (checkingUpdate) "检查中..." else "当前 v$currentVersion ›",
                    onCheckUpdate
                )
            }
        }

        // 数据备份与恢复：四端共用的 JSON 格式，可以和网页 / 小程序 / iOS 互相导入
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("数据备份与恢复", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Text("${localData.boundAccounts.size} 个账号 · ${localData.relations.size} 条关系", fontSize = 11.sp, color = arco.text3)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "把已绑定账号、好友 / 关注 / 黑名单导出成一个 JSON 文件，换设备后导入即可恢复（与现有数据合并，不会覆盖）。" +
                        "备份不含 AI 的 API Key，Android / iOS / 网页 / 小程序之间可以互相导入。",
                    fontSize = 12.sp,
                    color = arco.text3,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExportBackup, modifier = Modifier.weight(1f), shape = RoundedCornerShape(6.dp)) {
                        Text("导出备份", fontSize = 12.sp)
                    }
                    Button(onClick = onImportBackup, modifier = Modifier.weight(1f), shape = RoundedCornerShape(6.dp)) {
                        Text("导入备份", fontSize = 12.sp)
                    }
                }
            }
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
        title = {
            Text(
                when (type) { "FRIEND" -> "添加好友"; "FOLLOW" -> "关注玩家"; else -> "加入避坑黑名单" },
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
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
                    label = {
                        Text(when (type) { "FRIEND" -> "好友备注"; "FOLLOW" -> "关注备注（如：主播/绝活哥）"; else -> "避坑说明" })
                    },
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
