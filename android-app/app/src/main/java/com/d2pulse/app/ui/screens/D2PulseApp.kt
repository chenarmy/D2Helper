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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import com.d2pulse.app.ImageCacheManager
import com.d2pulse.app.data.LocalStore
import com.d2pulse.app.domain.BackupCodec
import com.d2pulse.app.domain.BackupFile
import com.d2pulse.app.domain.DotaMeta
import com.d2pulse.app.domain.EventReport
import com.d2pulse.app.domain.ItemInfo
import com.d2pulse.app.domain.RankTrendBuilder
import com.d2pulse.app.domain.SteamItems
import com.d2pulse.app.network.ImageUrlMirrors
import com.d2pulse.app.domain.WeeklyReport
import com.d2pulse.app.model.*
import com.d2pulse.app.network.AiClient
import com.d2pulse.app.network.HeroInfoClient
import com.d2pulse.app.network.OpenDotaClient
import com.d2pulse.app.network.SteamClient
import com.d2pulse.app.network.UpdateChecker
import com.d2pulse.app.network.ValveClient
import com.d2pulse.app.ui.components.*
import com.d2pulse.app.ui.theme.D2PulseTheme
import com.d2pulse.app.ui.theme.LocalArco
import kotlinx.coroutines.async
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

sealed interface Route {
    data object Home : Route
    data object Explore : Route
    data object Mine : Route
    data class Player(val accountId: String) : Route
    data class Match(val matchId: String) : Route
    data class Social(val initialTab: String = "FRIEND") : Route
    data object Blacklist : Route
    data object AiSettings : Route
    data object Pros : Route
    data object Esports : Route
    data class League(val leagueId: String) : Route
    // v1.5.0 英雄资料库 / 物品资料库
    data object HeroBoard : Route
    data class Hero(val heroId: Int) : Route
    data object Items : Route
    data class Item(val itemId: Int) : Route
    // v1.5.1 每周战报 / 迷乱奇境（参数 = 账号 ID）
    data class Weekly(val accountId: String) : Route
    data class Event(val accountId: String) : Route
    // v1.5.2 Steam 物品库存
    data object SteamInventory : Route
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
    val currentVersion = "1.5.8"
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    // 英雄资料库 / 物品资料库：Valve 的中文资料（单独一份磁盘缓存）+ OpenDota 的技能顺序 / 胜率 / 克制 / 出装
    val heroClient = remember {
        HeroInfoClient(client, ValveClient(File(context.cacheDir, "valve_cache")))
    }
    // Steam 物品库存：Key 只存在本机，请求只发给 Steam；缓存单独一个目录（缓存键里只有 Key 的哈希）
    val steamClient = remember { SteamClient(File(context.cacheDir, "steam_cache")) }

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
    // 职业选手榜：先用内置快照 / 本地缓存画出来，向 OpenDota 同步完成后再更新一次
    var proScene by remember { mutableStateOf<ProScene?>(null) }
    fun loadProScene() {
        scope.launch {
            runCatching { client.loadProScene { fresh -> proScene = fresh } }.onSuccess { proScene = it }
        }
    }

    // 赛事中心：进行中的职业比赛 + 近期赛果 + 近期赛事。发现页的入口要显示"几场进行中"，所以数据放在这里；
    // 进入发现页时加载，赛事页每次出现时再加载一次（本地有缓存时先秒开，再后台刷新）
    var esports by remember { mutableStateOf<EsportsOverview?>(null) }
    // 还没有任何数据可显示时的错误文案；非空时赛事页显示失败态 + 重试
    var esportsError by remember { mutableStateOf<String?>(null) }
    // 赛事页选中的页签（null = 还没选过，跟着数据走）：从赛事详情 / 战报返回后还停在原来的页签
    var esportsTab by remember { mutableStateOf<String?>(null) }
    val esportsNotices = rememberNoticeBoard()
    fun loadEsports(force: Boolean = false) {
        scope.launch {
            runCatching {
                client.loadEsportsOverview(
                    force = force,
                    onRefreshed = { fresh -> esports = fresh },
                    onStatus = { s -> esportsNotices.set("esports", s.toNotice()) }
                )
            }.onSuccess {
                esports = it
                esportsError = null
            }.onFailure { e ->
                // 没有可显示的数据才记下错误；已有数据时继续显示（下拉刷新跳过了缓存，失败要让用户知道）
                if (esports == null) esportsError = esportsFailText(e, "赛事数据加载失败，请检查网络")
                else if (force) toast(esportsFailText(e, "刷新失败，请检查网络"))
            }
        }
    }

    // Dialog states
    var showBindDialog by remember { mutableStateOf(false) }
    var showRankDialog by remember { mutableStateOf(false) }
    var relationDialogState by remember { mutableStateOf<Triple<String, String, String>?>(null) } // (type, prefillId, prefillRemark)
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
        // 发现页的赛事入口和赛事页上写着"几场进行中"：回到前台时重新取一次（/live 只缓存 60 秒）
        if (current is Route.Explore || current is Route.Esports) loadEsports()
    }

    LaunchedEffect(Unit) {
        reloadDashboard()
        loadProScene()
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
                            is Route.Social -> "好友与关注"
                            Route.Blacklist -> "避坑名单"
                            Route.Pros -> "职业选手"
                            Route.Esports -> "赛事中心"
                            is Route.League -> "赛事详情"
                            Route.AiSettings -> "AI 教练设置"
                            Route.HeroBoard -> "英雄"
                            is Route.Hero -> DotaMeta.getHero(current.heroId).name
                            Route.Items -> "物品"
                            is Route.Item -> ItemInfo.items[current.itemId]?.name ?: "物品"
                            is Route.Weekly -> "每周战报"
                            is Route.Event -> "迷乱奇境"
                            Route.SteamInventory -> "Steam 物品库存"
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
                            label = { Text("战绩", fontSize = 12.sp) }
                        )
                        NavigationBarItem(
                            selected = current is Route.Explore,
                            onClick = { switchTab(Route.Explore); loadEsports() },
                            icon = { Icon(Icons.Rounded.Explore, contentDescription = "发现") },
                            label = { Text("发现", fontSize = 12.sp) }
                        )
                        NavigationBarItem(
                            selected = current is Route.Mine,
                            onClick = { switchTab(Route.Mine); reloadDashboard() },
                            icon = { Icon(Icons.Rounded.Person, contentDescription = "我的") },
                            label = { Text("我的", fontSize = 12.sp) }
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
                            onOpenExplore = { switchTab(Route.Explore); loadEsports() },
                            onOpenPlayer = { push(Route.Player(it)) },
                            onOpenAiSettings = { push(Route.AiSettings) },
                            proScene = proScene,
                            onOpenPros = { push(Route.Pros) },
                            onOpenEsports = { push(Route.Esports) },
                            onOpenMatch = { push(Route.Match(it)) },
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
                            proScene = proScene,
                            esports = esports,
                            onOpenPlayer = { push(Route.Player(it)) },
                            onOpenPros = { push(Route.Pros) },
                            onOpenEsports = { push(Route.Esports) },
                            onOpenHeroBoard = { push(Route.HeroBoard) },
                            onOpenItems = { push(Route.Items) },
                            onOpenHero = { push(Route.Hero(it)) },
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
                            onCheckUpdate = { checkAppUpdate(manual = true) },
                            steamApiKey = localData.settings.steamApiKey,
                            onOpenSteam = { push(Route.SteamInventory) }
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
                            onOpenHero = { push(Route.Hero(it)) },
                            onOpenWeekly = { push(Route.Weekly(accountId = current.accountId)) },
                            onOpenEvent = { push(Route.Event(accountId = current.accountId)) },
                            onOpenAiSettings = { push(Route.AiSettings) },
                            onCopyText = {
                                clipboard.setText(AnnotatedString(it))
                                toast("已复制")
                            },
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
                            onOpenHero = { push(Route.Hero(it)) },
                            onOpenItem = { push(Route.Item(it)) },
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

                        Route.Pros -> ProsScreen(
                            scene = proScene,
                            onOpenPlayer = { push(Route.Player(it)) }
                        )

                        Route.Esports -> EsportsScreen(
                            overview = esports,
                            loadError = esportsError,
                            notice = esportsNotices.overall,
                            pickedTab = esportsTab,
                            onTabSelect = { esportsTab = it },
                            onReload = { loadEsports() },
                            onRefresh = { loadEsports(force = true) },
                            onRetry = { loadEsports() },
                            onOpenLeague = { push(Route.League(it)) },
                            onOpenMatch = { push(Route.Match(it)) },
                            onCopyText = { clipboard.setText(AnnotatedString(it)); toast("已复制搜索关键词") },
                            onToast = ::toast
                        )

                        is Route.League -> LeagueScreen(
                            leagueId = current.leagueId,
                            client = client,
                            onOpenMatch = { push(Route.Match(it)) },
                            onCopyText = { clipboard.setText(AnnotatedString(it)); toast("已复制搜索关键词") },
                            onToast = ::toast
                        )

                        Route.AiSettings -> AiSettingsScreen(
                            store = store,
                            aiClient = aiClient,
                            onSaved = { localData = it },
                            onToast = ::toast
                        )

                        Route.HeroBoard -> HeroBoardScreen(
                            client = heroClient,
                            onOpenHero = { push(Route.Hero(it)) }
                        )

                        is Route.Hero -> HeroDetailScreen(
                            heroId = current.heroId,
                            client = heroClient,
                            onOpenHero = { push(Route.Hero(it)) },
                            onOpenItem = { push(Route.Item(it)) }
                        )

                        Route.Items -> ItemsScreen(
                            client = heroClient,
                            onOpenItem = { push(Route.Item(it)) }
                        )

                        is Route.Item -> ItemDetailScreen(
                            itemId = current.itemId,
                            client = heroClient,
                            onOpenItem = { push(Route.Item(it)) }
                        )

                        // v1.5.1 每周战报 / 迷乱奇境：数据直接从 OpenDota 取、在本机算
                        is Route.Weekly -> WeeklyReportScreen(
                            accountId = current.accountId,
                            client = client,
                            onOpenHero = { push(Route.Hero(it)) },
                            onOpenMatch = { push(Route.Match(it)) }
                        )

                        is Route.Event -> EventReportScreen(
                            accountId = current.accountId,
                            client = client,
                            onOpenHero = { push(Route.Hero(it)) },
                            onOpenMatch = { push(Route.Match(it)) }
                        )

                        // v1.5.2 Steam 物品库存：账号列表 = 已绑定的账号（主号在前），名字用 OpenDota 的昵称，退回备注 / 编号
                        Route.SteamInventory -> SteamInventoryScreen(
                            apiKey = localData.settings.steamApiKey,
                            accounts = localData.boundAccounts
                                .sortedByDescending { it.isPrimary }
                                .map { acc ->
                                    val name = accountCards.find { it.account.accountId == acc.accountId }?.personaName.orEmpty()
                                    acc.accountId to (name.ifBlank { acc.alias.ifBlank { "玩家 ${acc.accountId}" } })
                                },
                            store = store,
                            steam = steamClient,
                            onLocalDataChanged = { localData = it },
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
    aiRemember: (String, String, String) -> Unit,
    proScene: ProScene?,
    onOpenPros: () -> Unit,
    onOpenEsports: () -> Unit,
    onOpenMatch: (String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    val showLoading = rememberDelayedLoading(loading)
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf<List<SearchCandidate>>(emptyList()) }
    var socialTab by remember { mutableStateOf("FRIEND") }
    // AI 周报按"账号筛选"保存：切换筛选后各自显示上次的结果，想重来点"重新分析"
    val aiKey = "weekly:$activeFilter"
    val savedWeekly = remember(aiKey) { aiRecall(aiKey) }
    var aiWeeklyText by remember(aiKey) { mutableStateOf(savedWeekly?.text) }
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
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 页面正在显示本地缓存（刷新中 / 刷新失败）时的提示
        notice?.let { n ->
            item { StaleBanner(n, onRetry = onRetry) }
        }

        // Search Bar
        item {
            ArcoCard(padding = 7.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = arco.text3, modifier = Modifier.padding(start = 5.dp).size(19.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("输入 32位ID / Steam64 / 昵称", fontSize = 14.sp, color = arco.text3) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent
                        )
                    )
                    Button(
                        onClick = { doSearch() },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(if (searching) "..." else "查询", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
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
                                    Text("ID ${c.accountId}", fontSize = 12.sp, color = arco.text3)
                                }
                            }
                            ArcoTag("查看 ›", "blue")
                        }
                    }
                }
            }
        }

        // 只有两个以上账号才需要切换；绑定更多账号的入口在"我的"里
        if (accountCards.size > 1) {
            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChipItem("全部账号 (${accountCards.size})", activeFilter == "all") { onSelectFilter("all") }
                    accountCards.forEach { card ->
                        FilterChipItem(card.personaName, activeFilter == card.account.accountId) {
                            onSelectFilter(card.account.accountId)
                        }
                    }
                }
            }
        }

        // 本周战绩：胜率大字 + 最近 10 场的英雄格子（点格子直接进战报）；新用户只给一张引导卡，不摆空模块
        when {
            showLoading && accountCards.isEmpty() -> item { WeekCardSkeleton() }
            accountCards.isEmpty() -> item {
                ArcoCard {
                    Text("绑定你的 Dota 2 ID", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = arco.text1)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "本周战绩、每一局的战报、AI 复盘，打开就能看。没有广告，数据只存在你自己的设备上。",
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        color = arco.text2
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = onOpenBind,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text("绑定并查看", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            else -> {
                // 主号是完整的本周战绩卡；小号只留一行摘要，突出主号
                val primary = filtered.firstOrNull { it.account.isPrimary }
                    ?: filtered.firstOrNull()?.takeIf { activeFilter == "all" }
                val others = filtered.filter { it !== primary }
                primary?.let { card ->
                    item { WeekCard(card, onOpenPlayer = { onOpenPlayer(card.account.accountId) }, onOpenMatch = onOpenMatch) }
                }
                others.forEach { card ->
                    item { MiniAccountCard(card) { onOpenPlayer(card.account.accountId) } }
                }
            }
        }

        // AI Weekly Coach Card (when accounts bound)
        // AI 周报：没配置密钥时不显示空卡（入口在"我的"里）
        if (filtered.isNotEmpty() && aiProfile.apiKey.isNotBlank()) {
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
                                    aiRemember(aiKey, it, aiProfile.model)
                                }
                                .onFailure { aiWeeklyError = it.message ?: "AI 分析失败" }
                            aiWeeklyLoading = false
                        }
                    },
                    onOpenSettings = onOpenAiSettings,
                    onCopy = onCopyText
                )
            }
        }

        // 快捷入口：收在一张统一卡片里
        item {
            ArcoCard(padding = 10.dp) {
                Row(Modifier.fillMaxWidth()) {
                    QuickAction("版本答案", Icons.Rounded.EmojiEvents, "blue", Modifier.weight(1f), onOpenExplore)
                    QuickAction("开黑好友", Icons.Rounded.Groups, "green", Modifier.weight(1f)) { onOpenSocial("FRIEND") }
                    QuickAction("避坑名单", Icons.Rounded.Shield, "red", Modifier.weight(1f), onOpenBlacklist)
                    QuickAction("段位分数", Icons.Rounded.BarChart, "orange", Modifier.weight(1f), onOpenRank)
                    QuickAction("赛事直播", Icons.Rounded.LiveTv, "red", Modifier.weight(1f), onOpenEsports)
                }
            }
        }

        // Separated Friends / Follows / Teammates Quick Card
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("好友 / 关注 / 队友", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Text(
                        if (socialTab == "PEERS") "全部队友 ›" else "添加",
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
                                        Text("同队 ${pr.withGames}局 (${DotaMeta.fmtPct(pr.winRate)})", fontSize = 12.sp, color = arco.text3)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    // 队友的段位徽章（peers 接口只给段位阶数，冠绝没有名次）
                                    pr.rankTier?.takeIf { DotaMeta.rankMedalTier(it) != null }?.let { RankMedal(it, null, size = 18.dp) }
                                    ArcoTag(DotaMeta.fmtPct(pr.winRate), if (pr.winRate >= 50.0) "green" else "red")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 职业选手：名单每天从 OpenDota 同步（见 ProSceneBuilder），首页只摆前一排
        val pros = proScene?.players.orEmpty().take(10)
        item {
            SectionHeader(
                title = if (accountCards.isEmpty()) "先看看职业选手" else "职业选手",
                modifier = Modifier.padding(top = 4.dp),
                actionLabel = proScene?.total?.takeIf { it > 0 }?.let { "全部 $it 人 ›" } ?: "全部 ›",
                onAction = onOpenPros
            )
        }
        item {
            ArcoCard {
                if (pros.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pros.forEach { p ->
                            AvatarStripChip(p.avatarUrl, p.name, proTeamOf(proScene, p.accountId)) { onOpenPlayer(p.accountId) }
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(4) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Skeleton(Modifier.size(36.dp), radius = 18.dp)
                                Spacer(Modifier.height(6.dp))
                                SkeletonLine(48.dp, height = 12.dp)
                            }
                        }
                    }
                }
            }
        }

        // 最近查看（看过别人之后再出现）
        if (localData.viewHistory.isNotEmpty()) {
            item {
                SectionHeader(title = "最近查看")
                ArcoCard {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        localData.viewHistory.take(10).forEach { h ->
                            AvatarStripChip("", h.personaName, h.rankShort.ifBlank { h.accountId }) { onOpenPlayer(h.accountId) }
                        }
                    }
                }
            }
        }
    }
    }
}

/** 一名选手所在的队伍名（榜单是按队伍分组的） */
private fun proTeamOf(scene: ProScene?, accountId: String): String =
    scene?.teams?.firstOrNull { t -> t.players.any { it.accountId == accountId } }?.name.orEmpty()

/**
 * 一排头像里的一格（首页的职业选手 / 最近查看、发现页的职业选手）：头像 + 名字 + 一行小字（队伍 / 段位）。
 * 宽度跟着内容走（最窄 56dp、最宽 96dp），头像居中：短名字不再被截成"Team Y…"，长名字到 96dp 封顶、结尾省略。
 */
@Composable
private fun AvatarStripChip(avatarUrl: String, name: String, sub: String, onClick: () -> Unit) {
    val arco = LocalArco.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .widthIn(min = 56.dp, max = 96.dp)
            .clickable(onClick = onClick)
    ) {
        AvatarImage(avatarUrl, name, size = 36.dp)
        Spacer(Modifier.height(4.dp))
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 最近 10 场战绩卡：头像、名字和段位在第一行，最近 10 场胜率大字 + 胜负条，下面是最近 10 场的英雄格子 */
@Composable
private fun WeekCard(card: BoundAccountCard, onOpenPlayer: () -> Unit, onOpenMatch: (String) -> Unit) {
    val arco = LocalArco.current
    val recent10 = card.recentMatches.take(10)
    val win = recent10.count { it.win }
    val lose = recent10.size - win
    val total = win + lose
    val pct = if (total > 0) Math.round(win * 100.0 / total).toInt() else 0
    ArcoCard(padding = 0.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to arco.gold.copy(alpha = 0.11f),
                        0.45f to Color.Transparent
                    )
                )
                .clickable { onOpenPlayer() }
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AvatarImage(
                    card.avatarUrl,
                    card.personaName,
                    size = 46.dp,
                    circle = false,
                    modifier = Modifier.border(1.5.dp, arco.gold.copy(alpha = 0.55f), RoundedCornerShape(13.8.dp))
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(card.personaName, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        ArcoTag(card.account.alias, if (card.account.isPrimary) "blue" else "gray")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // 段位徽章（内置图片）+ 段位文字；未定级只显示文字
                        RankMedalRow(card.rankTier, card.leaderboardRank, card.rankShort.ifBlank { "未定级" }, size = 22.dp)
                        card.displayMmr?.let { mmr ->
                            Text("·", fontSize = 12.sp, color = arco.text4)
                            Text("≈$mmr 分", fontSize = 12.sp, color = arco.text3)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$win 胜", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textGreen, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                    Text(" / ", fontSize = 13.sp, color = arco.text4)
                    Text("$lose 负", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textRed, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                }
                Chevron(Modifier.padding(start = 4.dp))
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (total > 0) "$pct%" else "--",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (total == 0) arco.text3 else if (pct >= 50) arco.textGreen else arco.textRed,
                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                )
                Text("最近 10 场", fontSize = 12.sp, color = arco.text3, modifier = Modifier.padding(bottom = 6.dp))
                DotaMeta.currentStreak(recent10)?.let { (n, isWin) ->
                    ArcoTag("$n ${if (isWin) "连胜" else "连败"}", if (isWin) "green" else "red", Modifier.padding(bottom = 3.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            SplitWinBar(win, lose)
            if (recent10.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    recent10.forEach { m ->
                        Box(Modifier.weight(1f)) { HeroFormTile(m) { onOpenMatch(m.matchId) } }
                    }
                    repeat(10 - recent10.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** 小号：一行摘要卡（完整战绩卡只给主号，突出主号） */
@Composable
private fun MiniAccountCard(card: BoundAccountCard, onClick: () -> Unit) {
    val arco = LocalArco.current
    val recent10 = card.recentMatches.take(10)
    val win = recent10.count { it.win }
    val lose = recent10.size - win
    ArcoCard(padding = 0.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AvatarImage(card.avatarUrl, card.personaName, size = 40.dp, circle = false)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(card.personaName, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    ArcoTag(card.account.alias, "gray")
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RankMedalRow(card.rankTier, card.leaderboardRank, card.rankShort.ifBlank { "未定级" }, size = 22.dp)
                    card.displayMmr?.let { mmr ->
                        Text("·", fontSize = 12.sp, color = arco.text4)
                        Text("≈$mmr 分", fontSize = 12.sp, color = arco.text3)
                    }
                }
            }
            Text("$win 胜", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textGreen, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
            Text(" / ", fontSize = 13.sp, color = arco.text4)
            Text("$lose 负", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textRed, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
            Chevron(Modifier.padding(start = 2.dp))
        }
    }
}

@Composable
private fun WeekCardSkeleton() {
    ArcoCard {
        SkeletonPlayerHeader()
        Spacer(Modifier.height(20.dp))
        SkeletonLine(96.dp, height = 28.dp)
        Spacer(Modifier.height(16.dp))
        Skeleton(
            Modifier
                .fillMaxWidth()
                .height(8.dp),
            radius = 999.dp
        )
    }
}

/** 快捷入口：圆角方块里的线性图标 + 一行说明 */
@Composable
private fun QuickAction(label: String, icon: ImageVector, tone: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val arco = LocalArco.current
    val (bg, fg) = tagColors(arco, tone)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = arco.text2)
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
                Text(sub, fontSize = 12.sp, color = arco.text3)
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
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) arco.blue else arco.text2
        )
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
    onOpenHero: (Int) -> Unit,
    // v1.5.1：每周战报 / 迷乱奇境的详情页
    onOpenWeekly: () -> Unit,
    onOpenEvent: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onCopyText: (String) -> Unit,
    onAddRelation: (String, String, String) -> Unit,
    onOpenBind: () -> Unit,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
    aiRecall: (String) -> AiResultEntry?,
    aiRemember: (String, String, String) -> Unit
) {
    val arco = LocalArco.current
    val scope = rememberCoroutineScope()
    val playerListState = rememberLazyListState()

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

    // 每周战报 / 迷乱奇境：概览出来之后在后台慢慢取（不阻塞页面），到了再把卡片插进"近 20 场"下面；失败就先不显示。
    // 两个接口和模式页签无关（最近 500 场全部模式 / 活动模式），按账号记，切页签不重取
    var weekly by remember(accountId) { mutableStateOf<WeeklyReport?>(null) }
    var eventReport by remember(accountId) { mutableStateOf<EventReport?>(null) }
    // 哪个账号已经取过一次：概览每次重新加载都会走到这里，只对新的账号自动取
    var reportsLoadedFor by remember { mutableStateOf<String?>(null) }

    fun loadReports() {
        scope.launch {
            coroutineScope {
                val w = async {
                    runCatching {
                        client.loadWeeklyReport(
                            accountId,
                            onRefreshed = { fresh -> weekly = fresh },
                            onStatus = { s -> notices.set("weekly", s.toNotice()) }
                        )
                    }.onSuccess { weekly = it }.isSuccess
                }
                val e = async {
                    runCatching {
                        client.loadEventReport(
                            accountId,
                            onRefreshed = { fresh -> eventReport = fresh },
                            onStatus = { s -> notices.set("event", s.toNotice()) }
                        )
                    }.onSuccess { eventReport = it }.isSuccess
                }
                // 两个都拿到才算取过；有一个失败（例如当时没网）下次概览重新加载时再试
                if (w.await() && e.await()) reportsLoadedFor = accountId
            }
        }
    }

    // AI 分析结果按"玩家 + 模式"保存在本机：再次打开时直接显示上次的结果，想重来点"重新分析"
    val aiKey = "player:$accountId:${mode.key}"
    val savedAnalysis = remember(aiKey) { aiRecall(aiKey) }
    var aiResult by remember(aiKey) { mutableStateOf(savedAnalysis?.text) }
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
            // 概览出来之后再取每周战报 / 迷乱奇境：不抢概览的请求；取不到就先不显示卡片，不弹错误
            if (reportsLoadedFor != accountId) loadReports()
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
            // 战报两张卡也重新校验一遍（本地有缓存时先秒开，再后台刷新）
            loadReports()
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
            // 加载中：先摆出资料卡和近 20 场的形状
            ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
                Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ArcoCard(padding = 0.dp) {
                        Skeleton(Modifier.fillMaxWidth().height(72.dp), radius = 0.dp)
                        Column(Modifier.padding(12.dp).offset(y = (-18).dp)) {
                            SkeletonPlayerHeader()
                            Spacer(Modifier.height(20.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Skeleton(Modifier.size(56.dp), radius = 28.dp)
                                SkeletonLine(120.dp, height = 24.dp)
                            }
                            Spacer(Modifier.height(20.dp))
                            Skeleton(Modifier.fillMaxWidth().height(14.dp))
                        }
                    }
                    ArcoCard {
                        SkeletonLine(96.dp)
                        Spacer(Modifier.height(12.dp))
                        Skeleton(
                            Modifier
                                .fillMaxWidth()
                                .height(100.dp),
                            radius = 10.dp
                        )
                    }
                }
            }
        }
        return
    }

    val ov = overview ?: return
    // 点英雄榜里的英雄后要滚到的位置：页签卡片前面的条目 = 资料卡 + 近 20 场 +（可选）提示条 +（可选）战报卡 / 活动卡 +（可选）AI 卡
    val showWeekly = weekly?.weeks?.isNotEmpty() == true
    val showEvent = (eventReport?.games ?: 0) > 0
    val tabsItemIndex = 2 +
        (if (notices.overall != null) 1 else 0) +
        (if (showWeekly) 1 else 0) +
        (if (showEvent) 1 else 0) +
        (if (aiProfile.apiKey.isNotBlank()) 1 else 0)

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
                    Text("按人数筛选只在已经加载出来的对局里进行。", fontSize = 12.sp, color = arco.text3)
                }
            },
            confirmButton = { TextButton(onClick = { showPartyDialog = false }) { Text("关闭") } }
        )
    }

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        state = playerListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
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
                            Text("尝试刷新", fontSize = 12.sp)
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

        // 资料卡：最近一场的英雄原图当封面，头像压在封面下沿；段位徽章 + 天梯分大字 + 三个关键数
        item {
            val cover = ov.matches.firstOrNull()?.heroIconUrl.orEmpty()
            ArcoCard(padding = 0.dp) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(86.dp)
                ) {
                    if (cover.isNotBlank()) {
                        PlainImage(cover, null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color.Transparent, 1f to arco.card)
                            )
                        )
                    } else {
                        Box(Modifier.fillMaxSize().background(arco.fill2))
                    }
                }
                Column(
                    Modifier
                        .padding(horizontal = 12.dp)
                        .offset(y = (-18).dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AvatarImage(
                            url = ov.avatarUrl,
                            name = ov.personaName,
                            size = 48.dp,
                            circle = false,
                            modifier = Modifier.border(3.dp, arco.card, RoundedCornerShape(14.dp))
                        )
                        Column(Modifier.weight(1f)) {
                            Text(ov.personaName, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // 小徽章 + 段位名（和网页的资料卡一致）；未定级时只写文字
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                RankMedalRow(ov.rankTier, ov.leaderboardRank, ov.rankName.ifBlank { ov.rankShort }, size = 20.dp)
                                Text(
                                    "· ID ${ov.accountId}",
                                    fontSize = 12.sp,
                                    color = arco.text3,
                                    modifier = Modifier.clickable { onCopyText(ov.accountId) }
                                )
                            }
                        }
                        // 已绑定的账号只有一个刷新按钮；别人的档案可以关注 / 加好友
                        if (boundAccount != null) {
                            FilledTonalButton(
                                onClick = ::refreshAll,
                                enabled = !refreshing,
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = if (refreshing) "刷新中" else "刷新数据", modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    if (boundAccount == null) {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = ::refreshAll, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (refreshing) "刷新中..." else "刷新", fontSize = 13.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    if (followItem != null) {
                                        onLocalDataChanged(store.removeRelation(accountId, "FOLLOW"))
                                        onToast("已取消关注")
                                    } else {
                                        onAddRelation("FOLLOW", accountId, ov.personaName)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) { Text(if (followItem != null) "已关注" else "关注", fontSize = 13.sp) }
                            Button(
                                onClick = {
                                    if (friendItem != null) {
                                        onLocalDataChanged(store.removeRelation(accountId, "FRIEND"))
                                        onToast("已移出好友")
                                    } else {
                                        onAddRelation("FRIEND", accountId, ov.personaName)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) { Text(if (friendItem != null) "好友" else "加好友", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    val refRange = ov.mmrRefRange.ifEmpty { DotaMeta.rankRangeText(ov.rankTier) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(arco.gold.copy(alpha = 0.11f), arco.fill1)
                                )
                            )
                            .border(0.75.dp, arco.gold.copy(alpha = 0.24f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RankMedal(ov.rankTier, ov.leaderboardRank, size = 54.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            // 天梯分是自动估算的（段位区间 + 近期天梯胜负 ±25/场），显示为 ≈ 数值
                            Text(ov.displayMmr?.let { "≈$it" } ?: "--", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = arco.goldText, style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (refRange.isNotEmpty()) "估算 · 参考 $refRange" else "天梯分 · 估算",
                                fontSize = 12.sp,
                                color = arco.text3,
                                maxLines = 1,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                            )
                        }
                        ov.recentMmrDelta?.let { delta ->
                            val sign = when {
                                delta > 0 -> "+$delta"
                                delta < 0 -> "$delta"
                                else -> "±0"
                            }
                            val fg = when {
                                delta > 0 -> arco.textGreen
                                delta < 0 -> arco.textRed
                                else -> arco.text3
                            }
                            val bg = when {
                                delta > 0 -> arco.greenBg
                                delta < 0 -> arco.redBg
                                else -> arco.fill2
                            }
                            Text(
                                text = "近10场 $sign",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = fg,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(bg)
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    StatStrip(
                        values = listOf("场次" to ov.totalMatches.toString(), "胜率" to DotaMeta.fmtPct(ov.winRate), "近 20 场 KDA" to ov.evaluation.kdaText),
                        colors = listOf(arco.text1, if (ov.winRate >= 50.0) arco.textGreen else arco.textRed, arco.text1)
                    )
                    Spacer(Modifier.height(10.dp))
                    ArcoSegmented(
                        options = GameModeFilter.entries.map { it.key to it.label },
                        selectedKey = mode.key,
                        onSelect = { k -> mode = GameModeFilter.entries.first { it.key == k } }
                    )
                    ov.peerWithMe?.let { peer ->
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(arco.blueBg)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("与我的主号同队开黑 ${peer.total} 场", fontSize = 12.sp, color = arco.blue)
                            Text("${peer.wins} 胜 / ${peer.losses} 负（${DotaMeta.fmtPct(peer.winRate)}）", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = arco.blue)
                        }
                    }
                    // 已绑定的账号没有额外操作（天梯分是自动估算的，不再手动记录）
                    if (boundAccount == null) {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    if (blackItem != null) {
                                        onLocalDataChanged(store.removeRelation(accountId, "BLACKLIST"))
                                        onToast("已移出避坑名单")
                                    } else {
                                        onAddRelation("BLACKLIST", accountId, ov.personaName)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) { Text(if (blackItem != null) "已在避坑名单" else "加入避坑名单", fontSize = 13.sp, maxLines = 1) }
                            OutlinedButton(
                                onClick = {
                                    onLocalDataChanged(store.bindAccount(accountId, "我的账号"))
                                    onToast("已绑定到我的账号")
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("绑定为我的号", fontSize = 13.sp, maxLines = 1) }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }

        // 近 20 场：一格一场（英雄图铺满正方形，赢绿框、输红框、MVP 金框）
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("近 20 场", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = arco.text1)
                        DotaMeta.currentStreak(ov.matches)?.let { (n, win) ->
                            ArcoTag("$n ${if (win) "连胜" else "连败"}", if (win) "green" else "red")
                        }
                    }
                    // 胜 / 负一律写成"x 胜 / y 负"（和首页本周战绩卡一致），KDA 前面才是 " · "
                    Text("${ov.evaluation.wins} 胜", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textGreen)
                    Text(" / ", fontSize = 13.sp, color = arco.text4)
                    Text("${ov.evaluation.losses} 负", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = arco.textRed)
                    Text(" · ", fontSize = 13.sp, color = arco.text4)
                    Text("KDA ${ov.evaluation.kdaText}", fontSize = 13.sp, color = arco.text2)
                }
                Spacer(Modifier.height(8.dp))
                ov.matches.chunked(10).forEach { rowItems ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        rowItems.forEach { m ->
                            Box(Modifier.weight(1f)) { HeroFormTile(m) { onOpenMatch(m.matchId) } }
                        }
                        repeat(10 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    "评分 ${DotaMeta.fmt1(ov.evaluation.rating)} / 5 · ${ov.evaluation.comment}",
                    fontSize = 12.sp,
                    color = arco.text3,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }

        // 每周战报（最新一周的摘要）/ 迷乱奇境（有活动局才显示）：整张卡点进去看详情
        if (showWeekly) weekly?.let { rep ->
            item(key = "weekly") { PlayerWeeklyCard(rep, onOpen = { onOpenWeekly() }, onOpenHero = onOpenHero) }
        }
        if (showEvent) eventReport?.let { ev ->
            item(key = "event") { PlayerEventCard(ev) { onOpenEvent() } }
        }

        // AI 教练：没配置密钥时不显示（入口在"我的"里）
        if (aiProfile.apiKey.isNotBlank()) item {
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
                            aiRemember(aiKey, it, aiProfile.model)
                        }.onFailure { aiError = it.message ?: "AI 分析失败" }
                        aiLoading = false
                    }
                },
                onOpenSettings = onOpenAiSettings,
                onCopy = onCopyText
            )
        }

        // 页签卡片：5 个页签等分一行（dense：不留项间距和项内留白，窄屏 / 大字体下自动缩小字号），不横向滚动，每个页签都完整露出
        item {
            ArcoCard {
                ArcoSegmented(
                    options = listOf(
                        "matches" to "最近对局", "radar" to "能力模型", "heroes" to "擅长英雄",
                        "trend" to "段位走势", "peers" to "开黑战友"
                    ),
                    selectedKey = subTab,
                    onSelect = { tab ->
                        subTab = tab
                        if (tab == "radar" && radar == null) loadRadar()
                        if (tab == "heroes" && heroes.isEmpty()) loadHeroes()
                        if (tab == "trend" && trend == null) loadTrend()
                        if (tab == "peers" && peers.isEmpty()) loadPeers()
                    },
                    dense = true
                )
                Spacer(Modifier.height(8.dp))

                when (subTab) {
                    "matches" -> {
                        // 筛选：英雄 / 时间 / 开黑人数；右边是 全部 / 胜 / 负
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChipItem(filters.hero?.let { "英雄：${DotaMeta.getHero(it).name}" } ?: "英雄", filters.hero != null) { showHeroPicker = true }
                                FilterChipItem(filters.days?.let { "近 $it 天" } ?: "时间", filters.days != null) { showDaysDialog = true }
                                FilterChipItem(if (filters.party > 0) "${filters.party} 人开黑" else "开黑", filters.party > 0) { showPartyDialog = true }
                            }
                            ResultSwitch(resultFilter) { resultFilter = it }
                        }
                        if (filters.active) {
                            Text(
                                "清除筛选",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = arco.blue,
                                modifier = Modifier
                                    .clickable { applyFilters(MatchFilters()) }
                                    .padding(vertical = 10.dp)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        // 不筛选时前 20 场来自概览，后面的页从对局列表接口追加；有筛选时全部来自对局列表接口
                        val base = if (filters.active) emptyList() else ov.matches
                        val source = base + extraMatches
                        // 连胜 / 连败标记按完整来源序列算（筛选前的顺序），再按对局编号取，免得筛掉几场后把两段拼在一起
                        val streaks = DotaMeta.matchStreaks(source)
                        val list = source
                            .filter { filters.party == 0 || it.partySize == filters.party }
                            .filter { resultFilter == "all" || (resultFilter == "win" && it.win) || (resultFilter == "loss" && !it.win) }
                        if (list.isEmpty() && !listLoading) {
                            EmptyState(
                                title = if (filters.active) "该筛选条件下没有对局" else "该模式下暂无公开对局",
                                text = if (filters.active) "换一个筛选条件，或者清除筛选" else "这个模式下最近没有公开的对局"
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                list.forEach { m ->
                                    // "xx前"按当前时间现算，数据来自缓存时也不会显示过期的文字
                                    val rankPart = if (m.avgRankShort.isNotBlank() && m.avgRankShort != "-") " · ${m.avgRankShort}" else ""
                                    val meta = "${DotaMeta.whenText(m.startTime, m.ago)} · ${m.party}$rankPart"
                                    val streak = streaks[m.matchId]
                                    MatchRow(m, meta, streakText = streak?.first ?: "", streakWin = streak?.second ?: true) { onOpenMatch(m.matchId) }
                                }
                            }
                        }
                        val canLoadMore = hasMore && (filters.active || base.size >= 20)
                        when {
                            listLoading -> Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                            canLoadMore && list.isNotEmpty() -> {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = { loadMatchList(reset = false) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp)
                                ) { Text("加载更多对局", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                            }
                            else -> if (!hasMore && source.size > 20) {
                                Text("已经到底了", fontSize = 12.sp, color = arco.text3, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), textAlign = TextAlign.Center)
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
                                    // 段位升降记录只在升星 / 掉星时记一条（changes = 变化次数），最后一个点可能是补的"段位未变"
                                    Text(
                                        if (t.source == RankTrendBuilder.SOURCE_HISTORY) "段位升降记录" else "按对局平均段位估算",
                                        fontSize = 12.sp,
                                        color = arco.text2
                                    )
                                    ArcoTag(
                                        if (t.source == RankTrendBuilder.SOURCE_HISTORY) "${t.changes} 次变化" else "${pts.size} 个记录点",
                                        "gray"
                                    )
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
                                    StatCell("当前段位", ov.rankShort, arco.blue, Modifier.weight(1f))
                                    StatCell("天梯分", ov.displayMmr?.let { "≈$it" } ?: "--", arco.text1, Modifier.weight(1f))
                                    StatCell("期间最高", best.rankShort, arco.green, Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "走势按段位估算，不是天梯分数。" + if (t.source == RankTrendBuilder.SOURCE_MATCHES) {
                                        "每个点是当天天梯对局的平均段位（匹配按分数排队，平均段位接近当时的段位）。"
                                    } else if (pts.size > t.changes) {
                                        "每次升星 / 掉星记一个点；之后段位没变，所以是平线。"
                                    } else {
                                        "每次升星 / 掉星记一个点。"
                                    },
                                    fontSize = 12.sp,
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
                                // 尺寸和网页端一致：英雄图 48 × 28dp、间距 8dp、胜率一栏 46dp，
                                // 四个字的英雄名 + 三位数的场次在 360dp 宽的手机上也放得下
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onOpenHero(h.heroId) }
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    HeroTile(h.short, h.colorHex, h.heroIconUrl, width = 48.dp, height = 28.dp)
                                    Column(Modifier.weight(1f)) {
                                        // 英雄名在左、"x 胜 / y 场"贴着中间一栏的右缘：每行的数字右缘对齐，不随名字长短左右跳。
                                        // 先量右边这场次（不会被挤），英雄名占满剩下的宽度（文字靠左，真放不下时结尾才省略）
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                h.name,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = arco.text1,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                "${h.wins} 胜 / ${h.games} 场",
                                                fontSize = 12.sp,
                                                color = arco.text3,
                                                maxLines = 1,
                                                // 等宽数字：各行的 "123" / "456" 宽度相同
                                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        LinearProgressIndicator(
                                            progress = { h.games.toFloat() / maxG.toFloat() },
                                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
                                            color = if (h.winRate >= 52.0) arco.green else arco.blue,
                                            trackColor = arco.fill2
                                        )
                                    }
                                    // 行本身打开英雄资料；"对局"是原来的入口：看这个英雄的对局历史（切到"最近对局"并按该英雄筛选）
                                    Text(
                                        "对局",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = arco.blue,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable {
                                                resultFilter = "all"
                                                subTab = "matches"
                                                applyFilters(MatchFilters(hero = h.heroId))
                                                scope.launch { playerListState.animateScrollToItem(tabsItemIndex) }
                                            }
                                            .padding(horizontal = 6.dp, vertical = 6.dp)
                                    )
                                    Text(
                                        DotaMeta.fmtPct(h.winRate),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (h.winRate >= 50.0) arco.green else arco.red,
                                        textAlign = TextAlign.End,
                                        modifier = Modifier.width(46.dp)
                                    )
                                    Chevron()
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
                                            Text("同队 ${pr.withGames}局 (${DotaMeta.fmtPct(pr.winRate)})$agTxt", fontSize = 12.sp, color = arco.text3)
                                        }
                                    }
                                    // 段位徽章 + 同队胜率
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pr.rankTier?.takeIf { DotaMeta.rankMedalTier(it) != null }?.let {
                                            RankMedal(it, null, size = 18.dp)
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
}

/** 全部 / 胜 / 负 的小开关（放在筛选行右边） */
@Composable
private fun ResultSwitch(selected: String, onSelect: (String) -> Unit) {
    val arco = LocalArco.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(arco.fill2)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf("all" to "全部", "win" to "胜", "loss" to "负").forEach { (k, l) ->
            val active = k == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) arco.card else Color.Transparent)
                    .clickable { onSelect(k) }
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(l, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (active) arco.text1 else arco.text2)
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    val arco = LocalArco.current
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 12.sp, color = arco.text3)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

// Match detail UI is implemented in MatchDetailScreen.kt (MatchDetailScreenV2)

// ==================== EXPLORE SCREEN ====================
/** 胜率榜默认只摆前 16 个（4 行 × 4 列），其余的按一下再展开 */
private const val META_DEFAULT_SHOWN = 16

/** 样本场次：超过一万写成"x.x万场" */
private fun picksText(picks: Int): String =
    if (picks >= 10_000) String.format(Locale.US, "%.1f", picks / 10000.0).removeSuffix(".0") + "万场" else "${picks}场"

@Composable
private fun ExploreScreen(
    localData: LocalStoreData,
    client: OpenDotaClient,
    aiClient: AiClient,
    proScene: ProScene?,
    esports: EsportsOverview?,
    onOpenPlayer: (String) -> Unit,
    onOpenPros: () -> Unit,
    onOpenEsports: () -> Unit,
    onOpenHeroBoard: () -> Unit,
    onOpenItems: () -> Unit,
    onOpenHero: (Int) -> Unit,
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
    var expanded by remember { mutableStateOf(false) }
    val showLoading = rememberDelayedLoading(loading)
    // 版本分析的 AI 结果按定位保存：再次打开时直接显示上次的结果
    val aiKey = "meta:$role"
    val savedAnalysis = remember(aiKey) { aiRecall(aiKey) }
    var aiResult by remember(aiKey) { mutableStateOf(savedAnalysis?.text) }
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

    LaunchedEffect(role) {
        expanded = false
        loadMeta()
    }

    ArcoPullRefresh(refreshing = refreshing, onRefresh = ::refreshAll) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        notices.overall?.let { n -> item { StaleBanner(n, onRetry = ::refreshAll) } }

        // 3 列 Bento 快捷入口：英雄资料库 / 物品资料库 / 赛事中心
        item {
            val esSub = when {
                esports != null && esports.live.isNotEmpty() -> "${esports.live.size} 场进行中"
                else -> "赛果 · 赛事"
            }
            val esLive = esports != null && esports.live.isNotEmpty()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExploreBentoCard(
                    title = "英雄资料库",
                    sub = "胜率·技能·改动",
                    icon = Icons.Rounded.Insights,
                    tone = "blue",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenHeroBoard
                )
                ExploreBentoCard(
                    title = "物品资料库",
                    sub = "属性·合成·中立",
                    icon = Icons.Rounded.Inventory2,
                    tone = "orange",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenItems
                )
                ExploreBentoCard(
                    title = "赛事中心",
                    sub = esSub,
                    icon = Icons.Rounded.LiveTv,
                    tone = "red",
                    highlightSub = esLive,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenEsports
                )
            }
        }

        // 职业选手：名单每天从 OpenDota 同步，这里只摆前一排
        val pros = proScene?.players.orEmpty().take(10)
        item {
            SectionHeader(
                title = "职业选手",
                modifier = Modifier.padding(top = 4.dp),
                actionLabel = proScene?.total?.takeIf { it > 0 }?.let { "全部 $it 人 ›" } ?: "全部 ›",
                onAction = onOpenPros
            )
        }
        item {
            ArcoCard {
                if (pros.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pros.forEach { p ->
                            AvatarStripChip(p.avatarUrl, p.name, proTeamOf(proScene, p.accountId)) { onOpenPlayer(p.accountId) }
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        repeat(4) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Skeleton(Modifier.size(36.dp), radius = 18.dp)
                                Spacer(Modifier.height(6.dp))
                                SkeletonLine(48.dp, height = 12.dp)
                            }
                        }
                    }
                }
            }
        }

        // 版本英雄胜率榜：一格一个英雄（头像铺满，名字和胜率压在下沿，前三金框）；"全部英雄 ›"进英雄榜（按段位 / 位置看）
        item {
            SectionHeader(
                title = "版本英雄胜率榜",
                modifier = Modifier.padding(horizontal = 0.dp),
                aside = "超凡段位",
                actionLabel = "全部英雄 ›",
                onAction = onOpenHeroBoard
            )
        }
        item {
            ArcoSegmented(
                options = listOf("all" to "全部", "core" to "核心", "support" to "辅助"),
                selectedKey = role,
                onSelect = { role = it }
            )
        }
        if (list.isEmpty()) {
            item {
                if (showLoading) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(3) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                repeat(4) { Skeleton(Modifier.weight(1f).aspectRatio(1f), radius = 11.dp) }
                            }
                        }
                    }
                } else {
                    ArcoCard { EmptyState(title = "暂时拿不到版本数据", text = "稍后再试") }
                }
            }
        } else {
            item {
                Column {
                    val shown = if (expanded) list else list.take(META_DEFAULT_SHOWN)
                    shown.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { h ->
                                val idx = list.indexOf(h)
                                HeroBoardTile(
                                    rank = idx + 1,
                                    name = h.name,
                                    rateText = DotaMeta.fmtPct(h.winRate),
                                    up = h.winRate >= 50.0,
                                    role = h.role,
                                    picksText = picksText(h.picks),
                                    top = idx < 3,
                                    imageUrl = h.heroIconUrl,
                                    short = h.short,
                                    colorHex = h.colorHex,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenHero(h.heroId) }
                                )
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    if (list.size > META_DEFAULT_SHOWN) {
                        OutlinedButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text(if (expanded) "只看前 16 名" else "展开全部 ${list.size} 个英雄", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }

        // AI 版本指南：没配置密钥时不显示（入口在"我的"里）
        if (list.isNotEmpty() && aiProfile.apiKey.isNotBlank()) {
            item {
                val roleLabel = when (role) { "core" -> "核心"; "support" -> "辅助"; else -> "全位置" }
                AiAnalysisCard(
                    title = "AI 版本上分指南",
                    buttonText = "分析版本",
                    modelBadge = aiProfile.model,
                    result = aiResult,
                    loading = aiLoading,
                    error = aiError,
                    hasApiKey = true,
                    onAnalyze = {
                        scope.launch {
                            aiLoading = true
                            aiError = null
                            runCatching { aiClient.analyzeMeta(aiProfile, roleLabel, list) }
                                .onSuccess {
                                    aiResult = it
                                    aiRemember(aiKey, it, aiProfile.model)
                                }
                                .onFailure { aiError = it.message ?: "AI 版本分析失败" }
                            aiLoading = false
                        }
                    },
                    onOpenSettings = onOpenAiSettings,
                    onCopy = onCopyText
                )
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
    onCheckUpdate: () -> Unit,
    steamApiKey: String,
    onOpenSteam: () -> Unit
) {
    val arco = LocalArco.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val curAi = localData.settings.currentAiProfile()
    val aiOn = curAi.apiKey.isNotBlank()
    // 账号列表的"管理"状态：显示设主号 / 解绑按钮
    var manage by remember { mutableStateOf(false) }
    // 图片缓存状态与管理对话框
    var imgCount by remember { mutableIntStateOf(0) }
    var imgBytes by remember { mutableLongStateOf(0L) }
    var prefetchingImages by remember { mutableStateOf(false) }
    var prefetchDone by remember { mutableIntStateOf(0) }
    var prefetchTotal by remember { mutableIntStateOf(0) }
    var showImgCacheDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val (c, b) = ImageCacheManager.stats(context)
        imgCount = c
        imgBytes = b
    }
    if (showImgCacheDialog) {
        AlertDialog(
            onDismissRequest = { showImgCacheDialog = false },
            title = { Text("图片缓存") },
            text = {
                Text("已缓存 $imgCount 张（${ImageUrlMirrors.formatBytes(imgBytes)}）。头像、英雄与物品图标会持久保存在本机，打开页面无需重复联网加载。")
            },
            confirmButton = {
                TextButton(
                    enabled = !prefetchingImages,
                    onClick = {
                        showImgCacheDialog = false
                        prefetchingImages = true
                        prefetchDone = 0
                        prefetchTotal = 0
                        scope.launch {
                            ImageCacheManager.prefetchStaticAssets(context) { done, total ->
                                prefetchDone = done
                                prefetchTotal = total
                            }
                            val (c, b) = ImageCacheManager.stats(context)
                            imgCount = c
                            imgBytes = b
                            prefetchingImages = false
                        }
                    }
                ) { Text(if (prefetchingImages) "预缓存中..." else "预缓存全部图标") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            showImgCacheDialog = false
                            scope.launch {
                                ImageCacheManager.clearAll(context)
                                val (c, b) = ImageCacheManager.stats(context)
                                imgCount = c
                                imgBytes = b
                            }
                        }
                    ) { Text("清空缓存", color = arco.textRed) }
                    TextButton(onClick = { showImgCacheDialog = false }) { Text("取消") }
                }
            }
        )
    }
    ArcoPullRefresh(refreshing = refreshing, onRefresh = onRefresh) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        notice?.let { n -> item { StaleBanner(n, onRetry = onRetry) } }

        // 数据概览
        item {
            ArcoCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OverviewCell("账号", "${localData.boundAccounts.size}", Modifier.weight(1f)) { }
                    Box(Modifier.width(0.5.dp).height(24.dp).background(arco.border))
                    OverviewCell("好友", "$friendsCount", Modifier.weight(1f)) { onOpenSocial("FRIEND") }
                    Box(Modifier.width(0.5.dp).height(24.dp).background(arco.border))
                    OverviewCell("关注", "$followsCount", Modifier.weight(1f)) { onOpenSocial("FOLLOW") }
                    Box(Modifier.width(0.5.dp).height(24.dp).background(arco.border))
                    OverviewCell("避坑名单", "$blacklistCount", Modifier.weight(1f)) { onOpenBlacklist() }
                }
            }
        }

        // 账号：点一下进档案；"管理"里设主号、解绑
        item {
            SectionHeader(
                title = "账号",
                actionLabel = if (localData.boundAccounts.isNotEmpty()) (if (manage) "完成" else "管理") else "",
                onAction = { manage = !manage }
            )
        }
        item {
            ArcoCard(padding = 0.dp) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    localData.boundAccounts.forEach { acc ->
                        val card = accountCards.find { it.account.accountId == acc.accountId }
                        val name = card?.personaName ?: "玩家 ${acc.accountId}"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable(enabled = !manage) { onOpenPlayer(acc.accountId) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AvatarImage(card?.avatarUrl.orEmpty(), name, size = 36.dp, circle = false)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    ArcoTag(acc.alias, if (acc.isPrimary) "blue" else "gray")
                                }
                                Text("ID ${acc.accountId} · ${card?.rankShort ?: ""}", fontSize = 12.sp, color = arco.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (manage) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (!acc.isPrimary) {
                                        OutlinedButton(onClick = { onSetPrimary(acc.accountId) }, shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                                            Text("设为主号", fontSize = 13.sp)
                                        }
                                    }
                                    Button(
                                        onClick = { onUnbind(acc.accountId) },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = arco.redBg, contentColor = arco.textRed)
                                    ) { Text("解绑", fontSize = 13.sp) }
                                }
                            } else {
                                Chevron()
                            }
                        }
                        RowDivider()
                    }
                    ListRow(
                        title = "绑定新账号",
                        sub = "Dota 2 数字 ID 或 Steam64 ID",
                        onClick = onOpenBind,
                        leading = { RowIcon(Icons.Rounded.PersonAdd, "blue") }
                    )
                }
            }
        }

        // 好友与名单
        item { SectionHeader(title = "好友与名单") }
        item {
            ArcoCard(padding = 0.dp) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    ListRow(title = "好友", sub = "$friendsCount 人", onClick = { onOpenSocial("FRIEND") }, leading = { RowIcon(Icons.Rounded.Groups, "green") })
                    RowDivider()
                    ListRow(title = "关注", sub = "$followsCount 人", onClick = { onOpenSocial("FOLLOW") }, leading = { RowIcon(Icons.Rounded.Star, "orange") })
                    RowDivider()
                    ListRow(title = "避坑名单", sub = "$blacklistCount 条记录", onClick = onOpenBlacklist, leading = { RowIcon(Icons.Rounded.Shield, "red") })
                }
            }
        }

        // 通用
        item { SectionHeader(title = "通用") }
        item {
            ArcoCard(padding = 0.dp) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    ListRow(
                        title = "深色模式",
                        sub = "",
                        onClick = onToggleTheme,
                        showChevron = false,
                        leading = { RowIcon(if (localData.settings.darkMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, "orange") },
                        trailing = { Switch(checked = localData.settings.darkMode, onCheckedChange = { onToggleTheme() }) }
                    )
                    RowDivider()
                    ListRow(title = "天梯段位分数对照表", sub = "先锋到冠绝各段位对应的分数", onClick = onOpenRank, leading = { RowIcon(Icons.Rounded.BarChart, "blue") })
                    RowDivider()
                    ListRow(
                        title = "图片缓存",
                        sub = if (prefetchingImages && prefetchTotal > 0) "正在预缓存图标 $prefetchDone/$prefetchTotal..."
                            else if (prefetchingImages) "正在检查缺失图标..."
                            else "已缓存 $imgCount 张 · ${ImageUrlMirrors.formatBytes(imgBytes)}（自动持久保存）",
                        onClick = { showImgCacheDialog = true },
                        leading = { RowIcon(Icons.Rounded.Image, "blue") }
                    )
                    RowDivider()
                    ListRow(
                        title = "检查应用更新",
                        sub = if (checkingUpdate) "检查中..." else "当前 v$currentVersion",
                        onClick = onCheckUpdate,
                        showChevron = false,
                        leading = { RowIcon(Icons.Rounded.Refresh, "green") }
                    )
                }
            }
        }

        // Steam 物品库存：用自己的 Steam Web API Key 读饰品 / 信使 / 守卫（Key 只存本机）；副标题写明 Key 的状态
        item { SectionHeader(title = "Steam") }
        item {
            ArcoCard(padding = 0.dp) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    ListRow(
                        title = "Steam 物品库存",
                        sub = if (steamApiKey.isNotBlank()) "已配置 Key ${SteamItems.keyMask(steamApiKey)}" else "还没有填写 Steam Web API Key",
                        onClick = onOpenSteam,
                        leading = { RowIcon(Icons.Rounded.CardGiftcard, "green") }
                    )
                }
            }
        }

        // AI 教练
        item { SectionHeader(title = "AI 教练") }
        item {
            ArcoCard(padding = 0.dp) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    ListRow(
                        title = "AI 复盘与点评",
                        sub = if (aiOn) "正在使用 ${curAi.name} · ${curAi.model}" else "填一次密钥即可开启，只存本机",
                        onClick = onOpenAiSettings,
                        leading = { RowIcon(Icons.Rounded.AutoAwesome, "purple") },
                        trailing = { Text(if (aiOn) "设置" else "去开启", fontSize = 13.sp, color = arco.text3) }
                    )
                }
            }
        }

        // 数据备份与恢复：四端共用的 JSON 格式，可以和网页 / 小程序 / iOS 互相导入
        item { SectionHeader(title = "数据备份与恢复", aside = "各端通用") }
        item {
            ArcoCard(padding = 0.dp) {
                Column(Modifier.padding(horizontal = 12.dp)) {
                    ListRow(title = "导出备份", sub = "账号、好友、关注、避坑名单存成一个文件", onClick = onExportBackup, leading = { RowIcon(Icons.Rounded.Download, "green") })
                    RowDivider()
                    ListRow(title = "导入备份", sub = "与现有数据合并，不会覆盖", onClick = onImportBackup, leading = { RowIcon(Icons.Rounded.Upload, "green") })
                }
            }
        }
        item {
            Text(
                "D2Pulse v$currentVersion · 无广告 · 数据只保存在本机",
                fontSize = 12.sp,
                color = arco.text3,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
        }
    }
    }
}

/** "我的"页顶部的一个数字：数值大字在上，说明在下 */
@Composable
private fun ExploreBentoCard(
    title: String,
    sub: String,
    icon: ImageVector,
    tone: String,
    modifier: Modifier = Modifier,
    highlightSub: Boolean = false,
    onClick: () -> Unit
) {
    val arco = LocalArco.current
    val (bg, fg) = tagColors(arco, tone)
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(arco.card)
            .background(
                Brush.verticalGradient(
                    0f to bg.copy(alpha = 0.58f),
                    0.55f to Color.Transparent
                )
            )
            .border(0.75.dp, arco.border.copy(alpha = 0.8f), shape)
            .clickable { onClick() }
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(bg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(17.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = arco.text1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                sub,
                fontSize = 11.sp,
                color = if (highlightSub) arco.textRed else arco.text3,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OverviewCell(label: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val arco = LocalArco.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = arco.text1)
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 12.sp, color = arco.text3)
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
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        item {
            ArcoCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("$title (${items.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = arco.text1)
                    Button(
                        onClick = onAdd,
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) { Text(if (type == "FRIEND") "添加好友" else "记一笔", fontSize = 12.sp) }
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
                                    Text(r.item.remark.ifBlank { "ID ${r.item.accountId}" }, fontSize = 12.sp, color = arco.text3)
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
