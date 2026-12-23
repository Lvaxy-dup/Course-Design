package com.dshaness.coursetable.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.dshaness.coursetable.demo.CampusPage
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.JwImportActivity
import com.dshaness.coursetable.JwWebActivity
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseAdjustmentText
import com.dshaness.coursetable.data.CourseDisplay
import com.dshaness.coursetable.data.adjustmentFor
import com.dshaness.coursetable.data.FriendTimetable
import com.dshaness.coursetable.data.OrgMemberImport
import com.dshaness.coursetable.data.JwUrl
import com.dshaness.coursetable.data.JwAcademicWatch
import com.dshaness.coursetable.ui.courses.CourseEditSheet
import com.dshaness.coursetable.ui.assistant.AssistantScreen
import com.dshaness.coursetable.assistant.AssistantShortcut
import com.dshaness.coursetable.ui.tools.TOOL_CHARGING
import com.dshaness.coursetable.ui.tools.TOOL_EVALUATION
import com.dshaness.coursetable.ui.tools.TOOL_ROOMS
import com.dshaness.coursetable.ui.tools.TOOL_SELECTION
import com.dshaness.coursetable.ui.tools.ToolsScreen
import com.dshaness.coursetable.ui.courses.CoursesScreen
import com.dshaness.coursetable.ui.imports.ImportScreen
import com.dshaness.coursetable.ui.onboarding.OnboardingScreen
import com.dshaness.coursetable.ui.profile.ProfileHeader
import com.dshaness.coursetable.ui.profile.ProfileScreen
import com.dshaness.coursetable.ui.profile.secondaryNavTransition
import com.dshaness.coursetable.ui.profile.GradesScreen
import com.dshaness.coursetable.ui.profile.MemberScanBody
import com.dshaness.coursetable.ui.profile.MemberImportBody
import com.dshaness.coursetable.ui.profile.OrgQrBody
import com.dshaness.coursetable.ui.profile.ScanOutcome
import com.dshaness.coursetable.ui.timetable.FriendCourseSheet
import com.dshaness.coursetable.ui.timetable.FriendSwitcherSheet
import com.dshaness.coursetable.ui.timetable.TimetableViewer
import com.dshaness.coursetable.ui.timetable.friendDetail
import com.dshaness.coursetable.ui.settings.SettingsScreen
import com.dshaness.coursetable.ui.theme.TableBackground
import com.dshaness.coursetable.ui.timetable.TimetableScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import com.dshaness.coursetable.ui.profile.ProfileNavState

@Composable
fun CourseTableApp(
    vm: AppViewModel,
    incomingUri: Uri?,
    onIncomingUriHandled: () -> Unit,
    chatOnly: Boolean = false,
    coursePage: CampusPage? = null,
    openGrades: Boolean = false,
    onOpenGradesHandled: () -> Unit = {},
    /** 新手引导结束后才问通知权限（先讲清楚用来干什么），见 MainActivity。 */
    onRequestNotifications: () -> Unit = {},
) {
    val data by vm.data.collectAsState()
    val importState by vm.import.collectAsState()
    val jwCache by vm.jwCache.collectAsState()
    val jwRun by vm.jwRun.collectAsState()
    val orgs by vm.orgs.collectAsState()
    val ranking by vm.ranking.collectAsState()
    val friends by vm.friends.collectAsState()
    val charging by vm.charging.collectAsState()
    val management by vm.management.state.collectAsState()
    LaunchedEffect(management.maintenance("assistant")) {
        if (management.maintenance("assistant") != null) vm.assistant.stop()
    }
    val tabs = remember { Tab.entries.filter { it.primary } }
    val startTab = when (coursePage) {
        CampusPage.Timetable -> Tab.Timetable
        CampusPage.Tools -> Tab.Tools
        CampusPage.Grades -> Tab.Grades
        CampusPage.Profile -> Tab.Profile
        null -> if (chatOnly) Tab.Assistant else Tab.Timetable
    }
    var tab by rememberSaveable { mutableStateOf(startTab) }
    var openingAssistantTool by rememberSaveable { mutableStateOf<String?>(null) }
    val pager = remember { PrimaryTabPagerState(tabs.indexOf(tab), tabs.size) }
    val profileNavigation = remember { mutableStateOf(ProfileNavState()) }
    var dragOrigin by remember { mutableStateOf(Tab.Timetable) }
    var dragPosition by remember { mutableStateOf(0f) }
    var pageJob by remember { mutableStateOf<Job?>(null) }
    val reduceMotion = !ValueAnimator.areAnimatorsEnabled()
    // 课表标签自己的路由栈：课程 / 导入是它的子页（不是顶层页）。
    // 系统返回先回课表，底栏仍高亮「课表」；和「我的 → 设置」同一套语义。
    var timetableRoute by remember { mutableStateOf<TimetableRoute?>(null) }
    var editing by remember { mutableStateOf<Course?>(null) }
    // 从课表第几周点进来的（详情里显示「只改这一周」）；从课程列表 / 新建进来是 null
    var editingWeek by remember { mutableStateOf<Int?>(null) }
    // 课表页正在看谁：null = 自己。跨标签保留，进程重建也保留（只存 id，好友被删了自动回到自己）。
    var viewingFriendId by rememberSaveable { mutableStateOf<String?>(null) }
    val viewingFriend = friends.friends.firstOrNull { it.id == viewingFriendId }
    LaunchedEffect(viewingFriendId, viewingFriend) {
        if (viewingFriendId != null && viewingFriend == null) viewingFriendId = null
    }
    var showViewerPicker by remember { mutableStateOf(false) }
    var friendCourse by remember { mutableStateOf<Course?>(null) }
    val context = LocalContext.current
    val activity = context as? Activity
    val snackbarHost = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun selectTab(target: Tab, animated: Boolean = true) {
        focus.clearFocus()
        keyboard?.hide()
        pageJob?.cancel()
        pageJob = scope.launch {
            val index = tabs.indexOf(target).coerceAtLeast(0)
            pager.select(index, animate = !reduceMotion && animated)
        }
    }
    fun openAnnouncement(target: String) {
        when (target) {
            "timetable" -> { viewingFriendId = null; timetableRoute = null; selectTab(Tab.Timetable) }
            "grades" -> selectTab(Tab.Grades)
            "assistant" -> selectTab(Tab.Assistant)
            "rooms", "charging", "selection", "evaluation" -> {
                openingAssistantTool = when (target) {
                    "rooms" -> TOOL_ROOMS
                    "charging" -> TOOL_CHARGING
                    "selection" -> TOOL_SELECTION
                    else -> TOOL_EVALUATION
                }
                selectTab(Tab.Tools)
            }
        }
    }

    // 帧进度只在 graphicsLayer/Canvas 读取；整个业务页面不订阅每一帧位移。
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.distinctUntilChanged().collect { tab = tabs[it] }
    }

    // 根部的系统返回：能走到这一步就说明「确实无路可退」——
    // 「我的」的二级页（含设置）、弹窗、sheet、编辑课程的面板都由更靠内的一层先接住。
    // 第一次只提示「再按一次退出」，2 秒内第二次才真的退出；超时（或任何一次真正的返回）计数清零。
    val exitGuard = remember { BackExitGuard() }
    LaunchedEffect(tab) { exitGuard.reset() }
    LaunchedEffect(timetableRoute) { exitGuard.reset() }
    LaunchedEffect(editing) { exitGuard.reset() }
    LaunchedEffect(viewingFriendId) { exitGuard.reset() }
    BackHandler {
        // 课表的子页（课程 / 导入）先退回课表；回到课表之后才走「再按一次退出」
        if (tab == Tab.Timetable && timetableRoute != null) {
            timetableRoute = null
            exitGuard.reset()
            return@BackHandler
        }
        // 正在看好友的课表：返回先回到自己的，不直接走「再按一次退出」
        if (tab == Tab.Timetable && viewingFriendId != null) {
            viewingFriendId = null
            exitGuard.reset()
            return@BackHandler
        }
        if (chatOnly) {
            if (tab == startTab) activity?.finish() else selectTab(startTab, animated = false)
            return@BackHandler
        }
        if (exitGuard.onBack(System.currentTimeMillis())) {
            activity?.finish()
        } else {
            scope.launch {
                snackbarHost.currentSnackbarData?.dismiss()
                snackbarHost.showSnackbar("再按一次退出")
            }
        }
    }
    // 从文件管理器 / 微信「用课表打开」PDF 时，直接跳到导入页并开始解析
    LaunchedEffect(incomingUri) {
        val uri = incomingUri ?: return@LaunchedEffect
        selectTab(Tab.Timetable, animated = false)
        timetableRoute = TimetableRoute.Import
        vm.importPdf(uri)
        onIncomingUriHandled()
    }

    // 点了「教务有更新」通知：直接进成绩页，并切到有新内容的那个学期。
    LaunchedEffect(openGrades) {
        if (!openGrades) return@LaunchedEffect
        vm.focusFreshAcademicTerm()
        timetableRoute = null
        selectTab(Tab.Grades, animated = false)
        onOpenGradesHandled()
    }

    LaunchedEffect(importState.hasPreview) {
        if (importState.hasPreview) {
            selectTab(Tab.Timetable, animated = false)
            timetableRoute = TimetableRoute.Import
        }
    }

    // 引导最后一页点了「登录教务」：等账号页回来再问通知权限，别和账号页抢前台（登没登成都问）。
    var notifyAfterLogin by rememberSaveable { mutableStateOf(false) }
    var returnToAssistantAfterLogin by rememberSaveable { mutableStateOf(false) }
    val jwLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val returnToAssistant = returnToAssistantAfterLogin
        returnToAssistantAfterLogin = false
        if (notifyAfterLogin) {
            notifyAfterLogin = false
            onRequestNotifications()
        }
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult
        data.getStringExtra(JwImportActivity.EXTRA_BASE_URL)?.takeIf { it.isNotBlank() }?.let { url ->
            vm.updateSettings { it.copy(jwBaseUrl = url) }
        }
        // 账号页已完成导入和数据初始化，助手授权入口可继续原对话。
        vm.dismissImport()
        selectTab(if (returnToAssistant) Tab.Assistant else Tab.Timetable, animated = false)
        timetableRoute = null
        val summary = data.getStringExtra(JwImportActivity.EXTRA_SUMMARY).orEmpty()
        if (summary.isNotBlank()) scope.launch { snackbarHost.showSnackbar(summary) }
    }

    // 后台任务（「我的」页取数 / 课表自动同步）的一次性轻提示
    LaunchedEffect(Unit) {
        vm.jwEvents.collect { message -> snackbarHost.showSnackbar(message) }
    }

    // App 在前台时查到了新成绩 / 考试（就不发系统通知了）：给一个「查看」直达成绩页。
    LaunchedEffect(Unit) {
        vm.academicAnnouncements.filter { it.isNotEmpty() }.collect { changes ->
            vm.consumeAcademicAnnouncement()
            val result = snackbarHost.showSnackbar(
                JwAcademicWatch.title(changes),
                actionLabel = "查看",
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) {
                vm.focusFreshAcademicTerm()
                selectTab(Tab.Grades)
            }
        }
    }

    // 打开 App / 进「我的」时试一次自动同步。资格 + 节流都在 runner 里：
    // 没勾记住密码 / 没成功导入过 → 不会跑任何登录；同一时刻只跑一个。
    LaunchedEffect(tab) {
        if (tab == Tab.Timetable || tab == Tab.Profile) vm.maybeAutoSyncJw()
        if (tab != Tab.Timetable) timetableRoute = null
        if (tab != Tab.Assistant) { focus.clearFocus(); keyboard?.hide() }
    }

    // 尚未原生化的交互页面使用协议层建立的会话。
    val webLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { /* 只是看页面，回来了不用做什么 */ }

    // 顶部「下拉窗帘」：默认完全收起（没有顶栏），卡片贴状态栏；
    // 往下拉，卡片整体下移、后面那层面板露出来。手感复用 :core 的 MenuPullPhysics
    // （跟手弹簧 / 速度预测 / 橡皮筋 / 松手吸附），和旧版下拉菜单、iOS 共用同一份。
    val menuPull = rememberMenuPull(
        menuHeight = CURTAIN_HEIGHT,
        reduceMotion = !ValueAnimator.areAnimatorsEnabled(),
    )

    // 新装第一次打开：新手引导盖在整个 App 上，看完（或跳过）淡出露出课表。
    val showOnboarding = !chatOnly && !data.settings.onboardingDone

    // 底部切换课表 / 助手 / 成绩 / 充电 / 我的；课程 / 导入 收在下拉窗帘里，设置放在「我的」。
    TableBackground(
        modifier = Modifier
            .fillMaxSize()
            // 整块内容都拉得出窗帘：列表先滚，滚到顶之后剩下的位移归这里。
            // 引导盖着的时候不挂，引导页里的上下滚动不能把底下的窗帘拉出来。
            .then(if (showOnboarding || chatOnly) Modifier else Modifier.nestedScroll(menuPull.nestedScrollConnection)),
    ) {
        // 只保留状态栏安全区：卡片默认就顶在状态栏下面，没有任何常驻顶栏/留白
        val bottomInset = primaryTabHeight() + 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        CompositionLocalProvider(LocalPrimaryTabInset provides bottomInset) {
            // 主容器的高度保持不变。IME 每帧改变它会让所有保留的主页面一起重测量，
            // 屏幕外课表的 BoxWithConstraints / 预载周网格也会跟着重组。
            Box(
                modifier = Modifier.fillMaxSize().statusBarsPadding()
                    // 引导盖着时读屏只读引导，不读底下的课表
                    .then(if (showOnboarding) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                // 窗帘在卡片**后面**：卡片下移多少就露出多少
                if (!chatOnly) CurtainPanel(
                    pull = menuPull,
                    greeting = data.settings.greeting,
                    // 在课表的子页里时，面板上对应的图标也高亮
                    selected = when (timetableRoute) {
                        TimetableRoute.Courses -> Tab.Courses
                        TimetableRoute.Import -> Tab.Import
                        TimetableRoute.FriendScan, TimetableRoute.MyQr, null -> tab
                    },
                    onSelect = { target ->
                        when (target) {
                            Tab.Courses -> {
                                selectTab(Tab.Timetable)
                                timetableRoute = TimetableRoute.Courses
                            }
                            Tab.Import -> {
                                selectTab(Tab.Timetable)
                                timetableRoute = TimetableRoute.Import
                            }
                            else -> {
                                selectTab(target)
                                timetableRoute = null
                            }
                        }
                        menuPull.animateTo(false)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                // 页面占满底部；只有胶囊在上层，外面没有底板或整页玻璃描边。
                // 圆角跟着内容卡下拉，外露暖灰底；视口只裁溢出，不增加整页 padding。
                Box(
                    Modifier
                        .fillMaxSize()
                        .clipToBounds(),
                ) {
                    Box(
                        Modifier.fillMaxSize()
                            .graphicsLayer { translationY = menuPull.pullPx }
                            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        PrimaryTabPager(
                            state = pager,
                            selectedPage = tabs.indexOf(tab),
                            userScrollEnabled = !chatOnly && !reduceMotion && tab != Tab.Timetable &&
                                !(tab == Tab.Profile && profileNavigation.value.canGoBack) && !menuPull.isOpen,
                            onDragStart = {
                                pageJob?.cancel()
                                dragOrigin = tab
                                pager.beginDrag()
                                focus.clearFocus()
                                keyboard?.hide()
                            },
                            onDragEnd = { cancelled, target ->
                                val index = target ?: PrimaryTabGeometry.nearest(pager.position, tabs.size)
                                selectTab(if (cancelled) dragOrigin else tabs[index])
                                exitGuard.reset()
                            },
                        ) { page ->
                            val pageTab = tabs[page]
                            val contentModifier = Modifier.fillMaxSize()
                            when (pageTab) {
                                Tab.Assistant -> if (management.maintenance("assistant") != null) {
                                    com.dshaness.coursetable.management.MaintenancePage(
                                        kicker = "ASSISTANT", title = "助手", message = management.maintenance("assistant")!!,
                                        icon = com.dshaness.coursetable.ui.profile.ProfileIcons.of(com.dshaness.coursetable.ui.theme.ProfileIconGeometry.CHAT), modifier = contentModifier,
                                    )
                                } else AssistantScreen(
                                    chat = vm.assistant,
                                    standalone = chatOnly,
                                    permissions = vm.assistantPermissions,
                                    jwCache = jwCache,
                                    checkJwConnection = vm::assistantJwConnected,
                                    updatePermissions = vm::updateAssistantPermissions,
                                    onLogin = {
                                        returnToAssistantAfterLogin = true
                                        jwLauncher.launch(Intent(context, JwImportActivity::class.java)
                                            .putExtra(JwImportActivity.EXTRA_BASE_URL, data.settings.jwBaseUrl))
                                    },
                                    active = tab == Tab.Assistant,
                                    onShortcut = { shortcut ->
                                        if (shortcut == AssistantShortcut.Timetable) {
                                            viewingFriendId = null
                                            timetableRoute = null
                                            selectTab(Tab.Timetable)
                                        } else if (shortcut == AssistantShortcut.Grades) {
                                            selectTab(Tab.Grades)
                                        } else {
                                            openingAssistantTool = when (shortcut) {
                                                AssistantShortcut.Rooms -> TOOL_ROOMS
                                                AssistantShortcut.Evaluation -> TOOL_EVALUATION
                                                AssistantShortcut.Selection -> TOOL_SELECTION
                                                AssistantShortcut.Charging -> TOOL_CHARGING
                                                else -> null
                                            }
                                            selectTab(Tab.Tools)
                                        }
                                    },
                                    // 键盘避让由助手页自己在布局阶段处理（只在当前页生效），不传播到其他主页。
                                    modifier = contentModifier,
                                )

                                Tab.Grades -> GradesScreen(
                                    rankingMaintenance = management.maintenance("ranking"),
                                    cache = jwCache,
                                    active = tab == Tab.Grades,
                                    onSeen = vm::markAcademicSeen,
                                    ranking = ranking,
                                    onRefreshRanking = vm::refreshRanking,
                                    progress = jwRun,
                                    onQuery = vm::queryAcademic,
                                    onLogin = { jwLauncher.launch(Intent(context, JwImportActivity::class.java).putExtra(JwImportActivity.EXTRA_BASE_URL, data.settings.jwBaseUrl)) },
                                    diagnostics = { vm.jwDiagnosticsText() },
                                    onExportDiagnostics = { vm.exportJwDiagnostics() },
                                    modifier = contentModifier,
                                )

                                Tab.Tools -> ToolsScreen(
                                    chargingMaintenance = management.maintenance("charging"),
                                    chargingState = charging,
                                    active = tab == Tab.Tools,
                                    onRefreshCharging = vm::refreshCharging,
                                    modifier = contentModifier,
                                    onShowMessage = { message -> scope.launch { snackbarHost.showSnackbar(message) } },
                                    openingTool = openingAssistantTool,
                                    onToolOpened = { openingAssistantTool = null },
                                )

                                Tab.Profile -> ProfileScreen(
                                    appNews = if (!management.configured) null else com.dshaness.coursetable.ui.profile.AppNewsBadge(
                                        unread = management.announcements.count { it.id !in management.readIds },
                                        update = management.bootstrap?.hasUpdate(com.dshaness.coursetable.BuildConfig.VERSION_CODE) == true,
                                    ),
                                    managementContent = { com.dshaness.coursetable.management.ManagementScreen(vm.management, ::openAnnouncement) },
                                    cache = jwCache,
                                    progress = jwRun,
                                    data = data,
                                    orgs = orgs,
                                    navigation = profileNavigation,
                                    active = tab == Tab.Profile,
                                    modifier = contentModifier,
                                    onRefresh = { vm.refreshJw() },
                                    onCreateOrg = { vm.createOrg(it) },
                                    onDeleteOrg = { vm.deleteOrg(it) },
                                    onAddOrgMember = { orgId, member -> vm.addOrgMember(orgId, member) },
                                    onShowMessage = { message -> scope.launch { snackbarHost.showSnackbar(message) } },
                                    onRemoveOrgMember = { orgId, memberId -> vm.removeOrgMember(orgId, memberId) },
                                    onSetOrgSelfIdentity = { name, className -> vm.setOrgSelfIdentity(name, className) },
                                    onOpenWeb = { title, path ->
                                        // 路径一律交给 JwUrl.resolve 补 /jwglxt（实测不带前缀会 404）
                                        webLauncher.launch(
                                            jwWebIntent(context, data.settings.jwBaseUrl, title, path),
                                        )
                                    },
                                    onOpenLogin = {
                                        jwLauncher.launch(Intent(context, JwImportActivity::class.java)
                                            .putExtra(JwImportActivity.EXTRA_BASE_URL, data.settings.jwBaseUrl))
                                    },
                                    onOpenTimetable = { selectTab(Tab.Timetable) },
                                    onOpenGrades = { selectTab(Tab.Grades) },
                                    diagnostics = { vm.jwDiagnosticsText() },
                                    onExportDiagnostics = { vm.exportJwDiagnostics() },
                                    onClearCache = {
                                        vm.clearJwCache()
                                        scope.launch { snackbarHost.showSnackbar("已清除本机缓存") }
                                    },
                                    onLogout = {
                                        vm.logoutJw()
                                        scope.launch { snackbarHost.showSnackbar("已退出教务登录") }
                                    },
                                    // 任何一次真正的「返回上一级」都把退出计数清零，别让旧计时误伤
                                    onBackHandled = { exitGuard.reset() },
                                    // 设置页内容原样塞进「我的」的路由栈：内容/功能一行没改
                                    settingsContent = {
                                        SettingsScreen(
                                            jwSyncPaused = management.maintenance("jw_sync"),
                                            onCheckUpdates = if (!management.configured) null else {
                                                {
                                                    profileNavigation.value = profileNavigation.value.push(com.dshaness.coursetable.ui.profile.ProfileRoute.Management)
                                                    vm.management.refresh(true)
                                                }
                                            },
                                            data = data,
                                            active = tab == Tab.Profile,
                                            modifier = Modifier.fillMaxSize(),
                                            onUpdateSemester = vm::updateSemester,
                                            onSetSemesterStartDate = vm::setSemesterStartDate,
                                            onUpdateSettings = vm::updateSettings,
                                            onClearCourses = { vm.clearCourses() },
                                            onPickBackground = { vm.setBackgroundImage(it) },
                                            onClearBackground = { vm.clearBackgroundImage() },
                                        )
                                    },
                                )

                                Tab.Timetable -> AnimatedContent(
                                    targetState = timetableRoute,
                                    // 和「我的」二级页共用同一份推进动画（220ms，见 secondaryNavTransition）
                                    transitionSpec = {
                                        secondaryNavTransition(forward = targetState != null)
                                    },
                                    label = "timetable-subpage",
                                ) { route ->
                                    when (route) {
                                        null -> {
                                            val friend = viewingFriend
                                            val shown = remember(friend, data) {
                                                if (friend == null) data else FriendTimetable.view(friend, data)
                                            }
                                            val viewer = remember(friend) {
                                                friend?.let {
                                                    TimetableViewer(it.id, it.name, friendDetail(it, System.currentTimeMillis(), withCourseCount = false))
                                                }
                                            }
                                            TimetableScreen(
                                                data = shown,
                                                modifier = Modifier.fillMaxSize(),
                                                // 周次栏/星期栏不滚动，直接挂下拉手势：课表上任何地方往下拉都能拉出窗帘
                                                pullModifier = if (chatOnly) Modifier else menuPull.dragModifier,
                                                viewer = viewer,
                                                onPickViewer = { showViewerPicker = true },
                                                onBackToMine = { viewingFriendId = null },
                                                // 好友的课只读：点课看详情，点空白格不新建
                                                onCourseClick = { course, week ->
                                                    if (friend == null) { editing = course; editingWeek = week } else friendCourse = course
                                                },
                                                onMoveCourse = if (friend != null) null else { source, fromWeek, toWeek, toWeekday, toStart ->
                                                    val previous = data.adjustmentFor(source, fromWeek)
                                                    vm.moveCourseInWeek(source, fromWeek, toWeekday, toStart, toWeek)
                                                    val back = toWeek == fromWeek && toWeekday == source.weekday && toStart == source.startPeriod
                                                    val text = if (back) "《" + CourseDisplay.title(source) + "》第 " + fromWeek + " 周恢复原时间"
                                                        else if (toWeek != fromWeek) {
                                                            "已调到第 " + toWeek + " 周 " + CourseAdjustmentText.slot(toWeekday, toStart, toStart + source.span - 1)
                                                        } else {
                                                            "已调到" + CourseAdjustmentText.slot(toWeekday, toStart, toStart + source.span - 1) + "，只改第 " + fromWeek + " 周"
                                                        }
                                                    scope.launch {
                                                        snackbarHost.currentSnackbarData?.dismiss()
                                                        // 这条例行提示不用长时间占住底部，撤销仍保留；2.4 秒后自动收起。
                                                        val autoDismiss = launch {
                                                            delay(2400)
                                                            snackbarHost.currentSnackbarData?.dismiss()
                                                        }
                                                        val result = snackbarHost.showSnackbar(
                                                            text,
                                                            actionLabel = "撤销",
                                                            duration = SnackbarDuration.Indefinite,
                                                        )
                                                        autoDismiss.cancel()
                                                        if (result == SnackbarResult.ActionPerformed) vm.setWeekAdjustment(source, fromWeek, previous)
                                                    }
                                                },
                                                onMessage = { message ->
                                                    scope.launch {
                                                        snackbarHost.currentSnackbarData?.dismiss()
                                                        snackbarHost.showSnackbar(message)
                                                    }
                                                },
                                                onEmptyClick = if (friend != null) null else { weekday, period ->
                                                    editingWeek = null
                                                    editing = Course(
                                                        name = "",
                                                        weekday = weekday,
                                                        startPeriod = period,
                                                        endPeriod = period,
                                                    )
                                                },
                                            )
                                        }

                                        TimetableRoute.FriendScan -> Column(modifier = Modifier.fillMaxSize()) {
                                            ProfileHeader(
                                                title = "添加朋友课表",
                                                onBack = { timetableRoute = null; exitGuard.reset() },
                                            )
                                            val tabInset = PaddingValues(bottom = LocalPrimaryTabInset.current)
                                            // 胶囊让出的这段算作已消费：键盘盖住胶囊后，里面的 imePadding 只补超出的部分。
                                            Box(modifier = Modifier.weight(1f).padding(tabInset).consumeWindowInsets(tabInset)) {
                                                MemberImportBody(
                                                    onDone = { timetableRoute = null; exitGuard.reset() },
                                                    saveLabel = "添加到朋友课表",
                                                    // 保存后直接回到课表，看到的就是他的课表；底部提示一句就够了。
                                                    onSaved = { outcome ->
                                                        timetableRoute = null
                                                        exitGuard.reset()
                                                        scope.launch { snackbarHost.showSnackbar(outcome.notice) }
                                                    },
                                                ) { member ->
                                                    val imported = vm.addFriend(member)
                                                    // 扫完直接切到他的课表，「完成」回到课表页就能看到
                                                    when (imported) {
                                                        is OrgMemberImport.Added -> viewingFriendId = imported.member.id
                                                        is OrgMemberImport.Updated -> viewingFriendId = imported.member.id
                                                        null -> Unit
                                                    }
                                                    val className = member.className.ifBlank { "未填班级" }
                                                    when (imported) {
                                                        null -> ScanOutcome(false, "没能添加好友", "二维码里没有姓名，请对方填上姓名后重新生成。")
                                                        is OrgMemberImport.Added -> ScanOutcome(
                                                            true,
                                                            "已添加好友",
                                                            member.name + "（" + className + "）的 " + member.courses.size +
                                                                " 门课已保存。点「完成」回到课表就是他的课表，点周次旁的名字可以切回自己。",
                                                            notice = "已添加 " + member.name + " · " + member.courses.size + " 门课，点「回到我的」可切回自己",
                                                        )
                                                        is OrgMemberImport.Updated -> ScanOutcome(
                                                            true,
                                                            "已更新好友课表",
                                                            member.name + "（" + className + "）之前就是你的好友，课表已换成本次导入的（" +
                                                                member.courses.size + " 门课）。",
                                                            notice = "已更新 " + member.name + " 的课表 · " + member.courses.size + " 门课",
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        TimetableRoute.MyQr -> Column(modifier = Modifier.fillMaxSize()) {
                                            ProfileHeader(
                                                title = "我的课表二维码",
                                                onBack = { timetableRoute = null; exitGuard.reset() },
                                            )
                                            LazyColumn(
                                                modifier = Modifier.fillMaxSize(),
                                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + LocalPrimaryTabInset.current),
                                            ) {
                                                item {
                                                    OrgQrBody(
                                                        orgs = orgs,
                                                        data = data,
                                                        cache = jwCache,
                                                        onSaveIdentity = { name, className -> vm.setOrgSelfIdentity(name, className) },
                                                    )
                                                }
                                            }
                                        }

                                        TimetableRoute.Courses -> Column(modifier = Modifier.fillMaxSize()) {
                                            ProfileHeader(
                                                title = "",
                                                onBack = { timetableRoute = null; exitGuard.reset() },
                                            )
                                            CoursesScreen(
                                                courses = data.courses.sortedWith(
                                                    compareBy({ it.name }, { it.weekday }, { it.startPeriod }),
                                                ),
                                                modifier = Modifier.fillMaxSize(),
                                                onCourseClick = { editing = it; editingWeek = null },
                                                onAdd = { editing = Course(name = ""); editingWeek = null },
                                            )
                                        }

                                        TimetableRoute.Import -> Column(modifier = Modifier.fillMaxSize()) {
                                            ProfileHeader(
                                                title = "",
                                                onBack = { timetableRoute = null; exitGuard.reset() },
                                            )
                                            ImportScreen(
                                                state = importState,
                                                active = tab == Tab.Timetable,
                                                modifier = Modifier.fillMaxSize(),
                                                onPickPdf = { vm.importPdf(it) },
                                                onPasteText = { vm.importText(it) },
                                                onCommit = { replace ->
                                                    val count = vm.commitImport(replace)
                                                    timetableRoute = null
                                                    selectTab(Tab.Timetable)
                                                    scope.launch {
                                                        snackbarHost.showSnackbar("已导入 $count 节课")
                                                    }
                                                },
                                                onDismiss = { vm.dismissImport() },
                                                onManualAdd = { editing = Course(name = ""); editingWeek = null },
                                                onOpenJwImport = {
                                                    jwLauncher.launch(
                                                        Intent(context, JwImportActivity::class.java)
                                                            .putExtra(JwImportActivity.EXTRA_FROM_IMPORT, true)
                                                            .putExtra(
                                                                JwImportActivity.EXTRA_BASE_URL,
                                                                data.settings.jwBaseUrl,
                                                            ),
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }

                                // 旧入口：课程 / 导入现在是课表的子页（timetableRoute），枚举只留给窗帘用。
                                Tab.Courses, Tab.Import -> Unit

                            }
                        }
                        // 课表顶部的小提示：拉窗帘后淡出，不占布局高度。
                        if (tab == Tab.Timetable && timetableRoute == null) {
                            val curtainPx = with(LocalDensity.current) { CURTAIN_HEIGHT.toPx() }
                            PullHint(
                                Modifier
                                    .align(Alignment.TopCenter)
                                    .graphicsLayer {
                                        alpha = (1f - menuPull.pullPx / (curtainPx * 0.35f))
                                            .coerceIn(0f, 1f)
                                    }
                                    .padding(top = 1.dp),
                            )
                        }
                        // 窗帘展开时，点内容区任意位置收起（图标在面板里，高于这一层）
                        if (menuPull.isOpen) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { menuPull.animateTo(false) },
                            )
                        }
                    }
                }
                // 胶囊覆盖页面，留白只存在于各页面可滚动内容的末尾。
                // 在助手页打字时胶囊淡出、留在原位被键盘盖住；收起键盘再淡入，输入框直接贴着键盘。
                val typingInAssistant = tab == Tab.Assistant && imeVisible()
                AnimatedVisibility(
                    visible = !chatOnly && !typingInAssistant,
                    enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(180)),
                    exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(120)),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                BottomTabBar(
                    selected = tab,
                    position = { pager.position },
                    reduceMotion = reduceMotion,
                    onSelect = {
                        selectTab(it)
                        timetableRoute = null
                        exitGuard.reset()
                        menuPull.animateTo(false)
                    },
                    onScrubStart = {
                        pageJob?.cancel()
                        dragOrigin = tab
                        pager.beginDrag()
                        dragPosition = pager.position
                        focus.clearFocus()
                        keyboard?.hide()
                        menuPull.animateTo(false)
                    },
                    onScrub = { position ->
                        dragPosition = position
                        pager.dragTo(position)
                    },
                    onScrubEnd = { cancelled ->
                        val index = PrimaryTabGeometry.nearest(dragPosition, tabs.size)
                        selectTab(if (cancelled) dragOrigin else tabs[index])
                        timetableRoute = null
                        exitGuard.reset()
                    },
                    modifier = Modifier.navigationBarsPadding(),
                )
                }
            }
        }
        if (!showOnboarding && tab == Tab.Timetable && timetableRoute == null &&
            editing == null && !showViewerPicker && friendCourse == null) {
            com.dshaness.coursetable.management.ManagementAnnouncementPrompt(vm.management, ::openAnnouncement)
        }
        AnimatedVisibility(
            visible = showOnboarding,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(280)),
        ) {
            OnboardingScreen(
                onLogin = {
                    vm.updateSettings { it.copy(onboardingDone = true) }
                    notifyAfterLogin = true
                    jwLauncher.launch(
                        Intent(context, JwImportActivity::class.java)
                            .putExtra(JwImportActivity.EXTRA_FROM_IMPORT, true)
                            .putExtra(JwImportActivity.EXTRA_BASE_URL, data.settings.jwBaseUrl),
                    )
                },
                onFinish = {
                    vm.updateSettings { it.copy(onboardingDone = true) }
                    onRequestNotifications()
                },
                onExit = { activity?.finish() },
            )
        }
        SnackbarHost(
            hostState = snackbarHost,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = primaryTabHeight() + 20.dp),
        )
    }

    if (showViewerPicker) {
        FriendSwitcherSheet(
            friends = friends.friends,
            selectedId = viewingFriend?.id,
            nowEpochMs = remember { System.currentTimeMillis() },
            onSelect = { id ->
                viewingFriendId = id
                showViewerPicker = false
            },
            onAddFriend = {
                showViewerPicker = false
                timetableRoute = TimetableRoute.FriendScan
            },
            onShowMyQr = {
                showViewerPicker = false
                timetableRoute = TimetableRoute.MyQr
            },
            onRemove = { friend ->
                if (friend.id == viewingFriendId) viewingFriendId = null
                vm.removeFriend(friend.id)
            },
            onDismiss = { showViewerPicker = false },
        )
    }

    friendCourse?.let { course ->
        FriendCourseSheet(
            course = course,
            friendName = viewingFriend?.name.orEmpty(),
            onDismiss = { friendCourse = null },
        )
    }

    editing?.let { course ->
        CourseEditSheet(
            initial = course,
            semester = data.semester,
            onDismiss = { editing = null },
            onSave = { updated, applyReminderToAll ->
                vm.upsertCourse(updated, applyReminderToAll)
                editing = null
            },
            onDelete = if (data.courses.any { it.id == course.id }) {
                { vm.deleteCourse(it.id); editing = null }
            } else {
                null
            },
            week = editingWeek,
            adjustment = editingWeek?.let { data.adjustmentFor(course, it) },
            onCancelWeek = editingWeek?.let { week ->
                {
                    val previous = data.adjustmentFor(course, week)
                    val sourceWeek = previous?.week ?: week
                    vm.cancelCourseInWeek(course, sourceWeek)
                    editing = null
                    scope.launch {
                        snackbarHost.currentSnackbarData?.dismiss()
                        val result = snackbarHost.showSnackbar(
                            "《" + CourseDisplay.title(course) + "》第 " + sourceWeek + " 周停课",
                            actionLabel = "撤销",
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) vm.setWeekAdjustment(course, sourceWeek, previous)
                    }
                }
            },
            onRestoreWeek = editingWeek?.let { week ->
                {
                    val previous = data.adjustmentFor(course, week)
                    val sourceWeek = previous?.week ?: week
                    vm.restoreCourseInWeek(course, sourceWeek)
                    editing = null
                    scope.launch {
                        snackbarHost.currentSnackbarData?.dismiss()
                        val result = snackbarHost.showSnackbar(
                            "《" + CourseDisplay.title(course) + "》第 " + sourceWeek + " 周" +
                                if (previous?.cancelled == true) "恢复上课" else "恢复原时间",
                            actionLabel = "撤销",
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) vm.setWeekAdjustment(course, sourceWeek, previous)
                    }
                }
            },
        )
    }
}

/**
 * 「在教务页打开」的统一 Intent：地图里的路径一律交给 [JwUrl.resolve] 补 /jwglxt。
 * 实测（2026-10-16）：不带前缀会落到 404「Sorry, Page Not Found」，带前缀才会 302/200。
 */
private fun jwWebIntent(context: Context, baseUrl: String, title: String, path: String): Intent =
    Intent(context, JwWebActivity::class.java)
        .putExtra(JwWebActivity.EXTRA_URL, JwUrl.resolve(baseUrl, path))
        .putExtra(JwWebActivity.EXTRA_TITLE, title)
