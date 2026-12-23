package com.dshaness.coursetable.ui.profile

import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.JwBackgroundRunner
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.JwField
import com.dshaness.coursetable.data.JwNavItem
import com.dshaness.coursetable.data.JwNativeTarget
import com.dshaness.coursetable.data.JwProfile
import com.dshaness.coursetable.data.JwTable
import com.dshaness.coursetable.data.JwMenuCatalog
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.OrgMemberImport
import com.dshaness.coursetable.data.Organization
import com.dshaness.coursetable.data.ProfileAvatarStore
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.ProfileShortcut
import com.dshaness.coursetable.data.displayTitle
import com.dshaness.coursetable.data.profileIconPath
import com.dshaness.coursetable.data.profileSummary
import com.dshaness.coursetable.data.profileTone
import com.dshaness.coursetable.data.syncedAtLabel
import com.dshaness.coursetable.data.jwMenuGlyph
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import com.dshaness.coursetable.ui.theme.DesignTokens
import com.dshaness.coursetable.ui.theme.IconTone
import com.dshaness.coursetable.ui.theme.ProfileIconGeometry
import com.dshaness.coursetable.ui.theme.overlayContainer
import com.dshaness.coursetable.ui.theme.HeroCard
import com.dshaness.coursetable.ui.theme.Kicker
import com.dshaness.coursetable.ui.theme.PagePadding
import com.dshaness.coursetable.ui.theme.SectionLabel
import java.io.File

/**
 * 「我的」页：把教务系统当**数据源**，用 App 现有的设计语言（低饱和灰调 + 磨砂玻璃 + 圆角）
 * 画成原生界面，**不嵌网页**。
 *
 * 结构（二级菜单）：
 * - 顶部名片（头像 / 姓名 / 学号 / 学院·专业·班级），头像走教务照片接口；
 * - 个人信息 / 学业 / 教务服务 三个一级入口，点进去是二级（教务服务再下一级是 5 组 41 项）；
 * - 能读到数据的（个人信息各标签页、成绩、考试）是**原生详情**；
 *   只能操作、拿不到数据的（报名申请等）二级项是**在教务页打开**；
 * - 底部：退出登录 / 清除本机缓存。
 *
 * 没有数据时给体面的空态，不白屏——菜单结构照旧在，用户可以看到能点什么。
 */
@Composable
internal fun ProfileScreen(
    cache: JwCache,
    progress: JwBackgroundRunner.State,
    /** 当前课表/作息：「我的组织」算可用性、生成二维码都读它。 */
    data: TimetableData,
    /** 「我的组织」的本地数据（组织 + 扫进来的成员）。 */
    orgs: OrgData,
    onRefresh: () -> Unit,
    onOpenWeb: (title: String, path: String) -> Unit,
    onOpenLogin: () -> Unit,
    onOpenTimetable: () -> Unit,
    /** 成绩 / 考试：跳到底栏「成绩」页（和「个人课表」跳课表页一个思路），不再开旧的横向表格。 */
    onOpenGrades: () -> Unit,
    onClearCache: () -> Unit,
    onLogout: () -> Unit,
    onBackHandled: () -> Unit,
    onCreateOrg: (String) -> Organization?,
    onDeleteOrg: (String) -> Unit,
    onAddOrgMember: (String, OrgMember) -> OrgMemberImport?,
    onRemoveOrgMember: (String, String) -> Unit,
    onSetOrgSelfIdentity: (String, String) -> Unit,
    /** 刷新失败现场的诊断文本（:core 生成）。 */
    diagnostics: () -> String,
    /** 导出诊断包；返回 null 表示写文件失败。 */
    onExportDiagnostics: () -> File?,
    /** 底部提示条（按班级导入成员后回到组织页时用）。 */
    onShowMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    settingsContent: @Composable () -> Unit,
    managementContent: @Composable () -> Unit = {},
    /** 「消息中心」入口的未读数 / 有无新版本；null = 这个包没接更新服务，不显示入口。 */
    appNews: AppNewsBadge? = null,
    active: Boolean = true,
    navigation: MutableState<ProfileNavState> = remember { mutableStateOf(ProfileNavState()) },
) {
    var nav by navigation
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    // 系统返回：栈里还有上一级（含设置）就先返回上一级；回到一级后不拦，
    // 交给根部的「再按一次退出」。settingsContent 里那层（个性化）由 SettingsScreen 自己接。
    BackHandler(enabled = active && nav.canGoBack) {
        nav = nav.pop()
        onBackHandled()
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 二级/三级菜单的进入、退出：水平推进 + 淡入淡出（时长/曲线见 profileNavTransition）
        AnimatedContent(
            targetState = nav.stack,
            transitionSpec = { profileNavTransition(initialState, targetState) },
            label = "profile-nav",
        ) { routes ->
            val route = routes.last()
            if (route is ProfileRoute.Management) {
                Column(Modifier.fillMaxSize()) {
                    ProfileHeader(title = "", onBack = { nav = nav.pop(); onBackHandled() })
                    managementContent()
                }
                return@AnimatedContent
            }
            if (route is ProfileRoute.Settings) {
                // 设置页自带大标题「设置」（内容一行没改），这里只放返回箭头、不再叠标题。
                // 返回箭头落到「我的」——设置现在是「我的」栈里的一页，不再是顶层 Tab。
                Column(modifier = Modifier.fillMaxSize()) {
                    ProfileHeader(title = "", onBack = { nav = nav.pop(); onBackHandled() })
                    settingsContent()
                }
                return@AnimatedContent
            }
            // 扫码页要独占整块高度放相机预览，和设置页一样不套 LazyColumn。
            if (route is ProfileRoute.OrgScan) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ProfileHeader(title = route.title, onBack = { nav = nav.pop(); onBackHandled() })
                    val tabInset = PaddingValues(bottom = LocalPrimaryTabInset.current)
                    // 胶囊让出的这段算作已消费：键盘弹出后盖住胶囊，里面的 imePadding 只补超出的部分，
                    // 否则输入框和键盘之间会多出一整截胶囊高度的空白。
                    Box(modifier = Modifier.weight(1f).padding(tabInset).consumeWindowInsets(tabInset)) {
                        OrgScanBody(
                            onAddMember = { onAddOrgMember(route.orgId, it) },
                            onDone = { nav = nav.pop(); onBackHandled() },
                            onSaved = { nav = nav.pop(); onBackHandled(); onShowMessage(it.notice) },
                        )
                    }
                }
                return@AnimatedContent
            }
            Column(modifier = Modifier.fillMaxSize()) {
                if (route !is ProfileRoute.Home) {
                    ProfileHeader(title = route.title, onBack = { nav = nav.pop(); onBackHandled() })
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = PagePadding, end = PagePadding, top = 12.dp, bottom = 24.dp + LocalPrimaryTabInset.current),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (route) {
                        ProfileRoute.Home -> {
                            item { HomeHeader(onOpenSettings = { nav = nav.push(ProfileRoute.Settings) }) }
                            item {
                                ProfileCard(
                                    cache = cache,
                                    progress = progress,
                                    onRefresh = onRefresh,
                                    onOpenLogin = onOpenLogin,
                                )
                            }
                            // 刷新失败（含成绩 / 考试接口回错误页）时把现场摊开；
                            // 和 iOS「我的」页的 JwDiagnosticsView 是同一份内容。
                            if (cache.lastError.isNotBlank()) {
                                item {
                                    // 「我的」页的失败现场默认收起：个人信息照常显示，
                                    // 需要把证据发给开发者时再展开 / 导出。
                                    JwDiagnosticsPanel(
                                        text = diagnostics(),
                                        onExport = onExportDiagnostics,
                                        startExpanded = false,
                                    )
                                }
                            }
                            // 最常用的四个直达：考试、校历两个原本藏在「学业」下一级，
                            // 组织和课表二维码原本占一整组。点进去和从列表进是同一页。
                            item {
                                QuickActions { shortcut ->
                                    val item = shortcut.catalogItem
                                    when {
                                        item != null -> openItem(item, cache, onOpenTimetable, onOpenGrades, onOpenWeb) { next ->
                                            nav = nav.push(next)
                                        }
                                        // 我的课表二维码：不依赖组织，没创建组织也能直接给对方扫。
                                        shortcut == ProfileShortcut.TimetableQr -> nav = nav.push(ProfileRoute.OrgQr)
                                        else -> nav = nav.push(ProfileRoute.OrgList)
                                    }
                                }
                            }
                            item {
                                LabeledSection("教务系统") {
                                    val sections = JwMenuCatalog.sections
                                    sections.forEachIndexed { index, section ->
                                        if (index > 0) GroupDivider(inset = true)
                                        EntryRow(
                                            title = section.title,
                                            subtitle = section.profileSummary,
                                            icon = ProfileIcons.of(section.profileIconPath),
                                            tone = section.profileTone,
                                            onClick = {
                                                nav = nav.push(ProfileRoute.Items(section.title, section.items))
                                            },
                                        )
                                    }
                                }
                            }
                            // 没配更新服务地址的包不显示：点进去也只有空页面
                            if (appNews != null) item {
                                LabeledSection("徐小助") {
                                    EntryRow(
                                        title = "消息中心",
                                        subtitle = when {
                                            appNews.unread > 0 -> "${appNews.unread} 条新消息"
                                            appNews.update -> "有新版本可以更新"
                                            else -> "新版本和开发团队的消息"
                                        },
                                        icon = ProfileIcons.of(ProfileIconGeometry.BELL),
                                        tone = IconTone.Clay,
                                        badge = when {
                                            appNews.unread > 0 -> appNews.unread.coerceAtMost(99).toString()
                                            appNews.update -> "新"
                                            else -> null
                                        },
                                        onClick = { nav = nav.push(ProfileRoute.Management) },
                                    )
                                }
                            }
                            item { FooterActions(onClear = { confirmClear = true }, onLogout = { confirmLogout = true }) }
                        }

                        is ProfileRoute.Items -> {
                            item {
                                EntryGroup {
                                    route.items.forEachIndexed { index, item ->
                                        if (index > 0) GroupDivider(inset = true)
                                        MenuRow(
                                            item = item,
                                            menuTitles = cache.menuTitles,
                                            onOpen = { openItem(item, cache, onOpenTimetable, onOpenGrades, onOpenWeb) { next ->
                                                nav = nav.push(next)
                                            } },
                                        )
                                    }
                                }
                            }
                            if (route.items.any { it.opensWeb }) {
                                item { WebFootnote() }
                            }
                        }

                        is ProfileRoute.Native -> {
                            when (val target = route.target) {
                                is JwNativeTarget.ProfileGroup -> {
                                    val group = cache.profile?.groups?.firstOrNull { it.title == target.title }
                                    item { ProfileFieldsCard(group?.fields.orEmpty()) }
                                }
                                JwNativeTarget.Grades -> item { TablesCard(cache.grades, emptyText = "还没有成绩数据") }
                                JwNativeTarget.Exams -> item { TablesCard(cache.exams, emptyText = "还没有考试安排") }
                                JwNativeTarget.Timetable -> item { EmptyHint("课表在底部「课表」页") }
                            }
                        }

                        ProfileRoute.OrgList -> item {
                            OrgListBody(
                                orgs = orgs,
                                onCreate = onCreateOrg,
                                onOpen = { org ->
                                    nav = nav.push(ProfileRoute.OrgDetail(org.id, org.name))
                                },
                            )
                        }

                        is ProfileRoute.OrgDetail -> item {
                            OrgDetailBody(
                                org = orgs.organizations.firstOrNull { it.id == route.orgId },
                                data = data,
                                cache = cache,
                                orgs = orgs,
                                onOpenQr = { nav = nav.push(ProfileRoute.OrgQr) },
                                onOpenScan = { nav = nav.push(ProfileRoute.OrgScan(route.orgId)) },
                                onRemoveMember = { memberId -> onRemoveOrgMember(route.orgId, memberId) },
                                onDeleteOrg = {
                                    onDeleteOrg(route.orgId)
                                    nav = nav.pop()
                                    onBackHandled()
                                },
                            )
                        }

                        ProfileRoute.OrgQr -> item {
                            OrgQrBody(
                                orgs = orgs,
                                data = data,
                                cache = cache,
                                onSaveIdentity = onSetOrgSelfIdentity,
                            )
                        }

                        // 扫码页走上面的独立分支（要整块高度给相机），这里只是让 when 完整。
                        is ProfileRoute.OrgScan -> Unit

                        // 设置走上面的独立分支，这里只是让 when 完整。
                        ProfileRoute.Settings -> Unit
                        ProfileRoute.Management -> Unit
                    }
                }
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false; onBackHandled() },
            // 浮层要实心：Material 默认的 surfaceContainer 在深色下是半透明白，
            // 底下的内容会穿上来（和成绩页下拉同一类问题）。
            containerColor = overlayContainer(),
            title = { Text("退出教务登录") },
            text = {
                Text(
                    "会清除教务系统的登录状态和本机缓存的个人信息，" +
                        "并清掉已保存的账号密码（下次要用时重新输入）。课表数据不受影响。",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; onLogout() }) { Text("退出登录") }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false; onBackHandled() },
            containerColor = overlayContainer(),
            title = { Text("清除本机缓存") },
            text = { Text("只清掉「我的」页缓存的个人信息 / 成绩 / 考试 / 头像，课表不动。") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClearCache() }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
}

/**
 * 二级菜单推进/返回的水平滑动。
 *
 * 时长与曲线和 App 现有观感（磨砂玻璃那套）一致：220ms + FastOutSlowIn，不用弹簧。
 *
 * 无障碍：Compose 的 tween 会按系统的「动画程序时长缩放」自动缩放；系统设成 0
 * （关闭动画 / 减少动态效果）时这一步瞬间完成，不会强行播动画。
 */
private fun profileNavTransition(
    initial: List<ProfileRoute>,
    target: List<ProfileRoute>,
): ContentTransform = secondaryNavTransition(forward = target.size > initial.size)

/**
 * 二级页水平推进 + 淡入淡出（220ms + FastOutSlowIn），**只有这一份实现**：
 * 「我的」的二级菜单和课表的子页（课程 / 导入）共用，不要再写另一套。
 *
 * 无障碍：Compose 的 tween 会跟随系统「动画程序时长缩放」，设 0（减少动态效果）时瞬间完成。
 */
internal fun secondaryNavTransition(forward: Boolean): ContentTransform {
    val slide = tween<IntOffset>(durationMillis = NAV_DURATION_MS, easing = FastOutSlowInEasing)
    val fade = tween<Float>(durationMillis = NAV_DURATION_MS, easing = FastOutSlowInEasing)
    return if (forward) {
        (slideInHorizontally(slide) { it / 3 } + fadeIn(fade)) togetherWith
            (slideOutHorizontally(slide) { -it / 3 } + fadeOut(fade))
    } else {
        (slideInHorizontally(slide) { -it / 3 } + fadeIn(fade)) togetherWith
            (slideOutHorizontally(slide) { it / 3 } + fadeOut(fade))
    }
}

private const val NAV_DURATION_MS = 220

private fun openItem(
    item: JwNavItem,
    cache: JwCache,
    onOpenTimetable: () -> Unit,
    onOpenGrades: () -> Unit,
    onOpenWeb: (String, String) -> Unit,
    push: (ProfileRoute) -> Unit,
) {
    val title = item.displayTitle(cache.menuTitles)
    // 先落到局部变量：JwNavItem 在 :core 里，跨模块的属性不能 smart cast
    val target = item.native
    when {
        item.children.isNotEmpty() -> push(ProfileRoute.Items(title, item.children))
        target is JwNativeTarget.Timetable -> onOpenTimetable()
        // 旧的横向表格列会截断、学期也和成绩页不一致（2026-10-31 体检发现），统一去成绩页
        target is JwNativeTarget.Grades || target is JwNativeTarget.Exams -> onOpenGrades()
        target != null -> push(ProfileRoute.Native(title, target))
        item.path.isNotBlank() -> onOpenWeb(title, item.webPath())
    }
}

// ------------------------------------------------------------------ 页头 / 金刚区

/** 眉标 + 衬线标题，右边圆形设置按钮；去掉了原来那句口号和发丝线，首屏多留给内容。 */
@Composable
private fun HomeHeader(onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Kicker("MY CAMPUS", color = MaterialTheme.colorScheme.primary)
            Text("我的校园", style = MaterialTheme.typography.headlineLarge)
        }
        Surface(
            onClick = onOpenSettings,
            shape = CircleShape,
            color = contentCardFill(),
            border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
            modifier = Modifier.semantics { contentDescription = "设置" },
        ) {
            Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = ProfileIcons.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

/** 四格快捷入口；内容和顺序在 :core [ProfileShortcut]，和 iOS 一致。 */
@Composable
private fun QuickActions(onOpen: (ProfileShortcut) -> Unit) {
    EntryGroup {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp)) {
            ProfileShortcut.entries.forEach { shortcut ->
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(DesignTokens.RADIUS_MD.dp))
                        .clickable(role = Role.Button) { onOpen(shortcut) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconChip(ProfileIcons.of(shortcut.iconPath), shortcut.tone, size = 48.dp, iconSize = 26.dp)
                    Text(
                        text = shortcut.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 名片

@Composable
private fun ProfileCard(
    cache: JwCache,
    progress: JwBackgroundRunner.State,
    onRefresh: () -> Unit,
    onOpenLogin: () -> Unit,
) {
    val profile: JwProfile? = cache.profile
    val photo = remember(cache.photoBase64) { decodePhoto(cache.photoBase64) }
    val context = LocalContext.current
    // 自定义头像覆盖教务照片；只存本机，清除缓存/退出登录都不会动它。
    var customAvatar by remember { mutableStateOf(ProfileAvatarStore.load(context)?.asImageBitmap()) }
    var showAvatarMenu by remember { mutableStateOf(false) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && ProfileAvatarStore.save(context, uri)) {
            customAvatar = ProfileAvatarStore.load(context)?.asImageBitmap()
        }
    }
    val name = profile?.name?.takeIf { it.isNotBlank() } ?: "欢迎，同学"
    val identity = identityParts(profile)
    val running = progress.running
    // 未登录 / 会话过期时，卡片里**直接**给登录入口（复用 JwCache.showsLoginEntry 的判定，
    // 不再等用户点「刷新」才发现要登录）。
    val showLogin = cache.showsLoginEntry
    val failed = !running && cache.lastError.isNotBlank()

    HeroCard {
        Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(
                    photo = customAvatar ?: photo,
                    name = profile?.name.orEmpty(),
                    onClick = { showAvatarMenu = true },
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = profile?.studentId?.takeIf { it.isNotBlank() } ?: "登录后查看成绩、考试和个人信息",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 学院 / 专业 / 班级拆成小胶囊：长名字自动换行，不再挤成一行省略号。
            if (identity.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    identity.forEach { IdentityTag(it) }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                val synced = syncedAtLabel(cache.updatedAtEpochMs, System.currentTimeMillis())
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(
                            color = when {
                                running -> MaterialTheme.colorScheme.primary
                                failed -> MaterialTheme.colorScheme.error
                                synced.isNotBlank() -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.outline
                            },
                            shape = CircleShape,
                        ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        // 取数/同步进行中：原地显示进度（例如「正在读取个人信息…（1/4）」）
                        running && progress.status.isNotBlank() -> progress.status
                        cache.lastError.isNotBlank() -> cache.lastError
                        synced.isNotBlank() -> "已同步 · " + synced
                        else -> "还没有读取到教务数据"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // 已登录（读到过数据、也没过期）才只留「刷新」，和用户要求一致。
                if (!showLogin) {
                    Spacer(Modifier.width(8.dp))
                    RefreshPill(running = running, onClick = onRefresh)
                }
            }

            // 未登录 / 会话过期：卡片里直接一个明确的登录入口（文案由 :core 统一给）。
            if (showLogin) {
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = onOpenLogin,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(cache.loginEntryLabel)
                }
            }

            // 进度条内联在名片里：读完了原地变成结果，不再另开一个页面
            if (running) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }

    if (showAvatarMenu) {
        AlertDialog(
            onDismissRequest = { showAvatarMenu = false },
            title = { Text("自定义头像") },
            text = { Text("从相册选一张图片；只保存在本机，不会上传。") },
            confirmButton = {
                TextButton(onClick = {
                    showAvatarMenu = false
                    avatarPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                }) { Text("从相册选择") }
            },
            dismissButton = {
                Row {
                    if (customAvatar != null) {
                        TextButton(onClick = {
                            ProfileAvatarStore.clear(context)
                            customAvatar = null
                            showAvatarMenu = false
                        }) { Text("恢复教务头像") }
                    }
                    TextButton(onClick = { showAvatarMenu = false }) { Text("取消") }
                }
            },
        )
    }
}

private fun identityParts(profile: JwProfile?): List<String> =
    listOfNotNull(profile?.college, profile?.major, profile?.className).filter { it.isNotBlank() }

@Composable
private fun IdentityTag(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun RefreshPill(running: Boolean, onClick: () -> Unit) {
    val tint = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        enabled = !running,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (running) 0.5f else 1f),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(ProfileIcons.Refresh, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Text(
                text = if (running) "读取中…" else "刷新",
                style = MaterialTheme.typography.labelLarge,
                color = tint,
            )
        }
    }
}



private fun decodePhoto(base64: String): ImageBitmap? {
    if (base64.isBlank()) return null
    return runCatching {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }.getOrNull()
}

@Composable
private fun Avatar(photo: ImageBitmap?, name: String, onClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(
                bitmap = photo,
                contentDescription = "头像，点按更换",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(64.dp).clip(CircleShape),
            )
        } else {
            Text(
                text = name.trim().take(1).ifBlank { "我" },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (onClick != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 列表

@Composable
private fun EntryGroup(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(content = { content() })
    }
}

/** 小节标签 + 分组卡：建立「我的」页的编辑式结构。 */
@Composable
private fun LabeledSection(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionLabel(label)
        EntryGroup(content)
    }
}

/** [inset] = 带图标的行之间，分割线从文字左缘起（让出图标那一列）。 */
@Composable
private fun GroupDivider(inset: Boolean = false) {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = if (inset) Modifier.padding(start = ROW_TEXT_START) else Modifier,
    )
}

/**
 * 行尾：进下一页画箭头；在教务网页里打开画外链标记（代替原来的「在教务页打开」副标题）；
 * 打开弹窗的操作（清缓存 / 退出）不是「进下一页」，什么都不画。
 */
private enum class RowTrailing { Chevron, External, None }

/** 「我的」首页「消息中心」那一行要显示的东西。 */
internal data class AppNewsBadge(val unread: Int, val update: Boolean)

private val ROW_ICON_SIZE = 36.dp
private val ROW_TEXT_START = 16.dp + ROW_ICON_SIZE + 14.dp

@Composable
private fun EntryRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    tone: IconTone = IconTone.Neutral,
    titleColor: Color = Color.Unspecified,
    trailing: RowTrailing = RowTrailing.Chevron,
    /** 行尾箭头前的小红点文字（未读数 /「新」）。 */
    badge: String? = null,
) {
    Surface(onClick = onClick, color = Color.Transparent) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (icon != null) 12.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                IconChip(icon, tone, size = ROW_ICON_SIZE)
                Spacer(Modifier.width(14.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (badge != null) {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50))
                        .padding(horizontal = 7.dp, vertical = 1.dp),
                )
            }
            when (trailing) {
                RowTrailing.Chevron -> Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                RowTrailing.External -> Icon(
                    imageVector = ProfileIcons.External,
                    contentDescription = "在教务页打开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 3.dp).size(18.dp),
                )
                RowTrailing.None -> Unit
            }
        }
    }
}

@Composable
private fun MenuRow(
    item: JwNavItem,
    menuTitles: Map<String, String>,
    onOpen: () -> Unit,
) {
    val title = item.displayTitle(menuTitles)
    val (icon, tone) = jwMenuGlyph(title).icon()
    EntryRow(
        title = title,
        subtitle = if (item.children.isNotEmpty()) item.children.size.toString() + " 项" else "",
        onClick = onOpen,
        icon = icon,
        tone = tone,
        trailing = if (item.opensWeb) RowTrailing.External else RowTrailing.Chevron,
    )
}

/** 列表里有要跳教务网页的项时，在底下说明一次外链标记的意思，不再每行写一遍。 */
@Composable
private fun WebFootnote() {
    Row(
        modifier = Modifier.padding(start = 6.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = ProfileIcons.External,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = "带这个标记的会在教务网页里打开，其余在 App 里直接看",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FooterActions(onClear: () -> Unit, onLogout: () -> Unit) {
    LabeledSection("账号") {
        EntryRow(
            title = "清除本机缓存",
            subtitle = "清掉本页缓存的数据，课表不动",
            onClick = onClear,
            icon = ProfileIcons.Trash,
            tone = IconTone.Neutral,
            trailing = RowTrailing.None,
        )
        GroupDivider(inset = true)
        EntryRow(
            title = "退出登录",
            subtitle = "清除教务登录状态与已保存的账号",
            onClick = onLogout,
            icon = ProfileIcons.Logout,
            tone = IconTone.Danger,
            titleColor = MaterialTheme.colorScheme.error,
            trailing = RowTrailing.None,
        )
    }
}

// ------------------------------------------------------------------ 原生详情

@Composable
internal fun ProfileHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 12.dp, top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
        }
        // 设置页这一栏只放返回箭头（它自己有个大标题「设置」），其余下钻页显示标题。
        if (title.isNotBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProfileFieldsCard(fields: List<JwField>) {
    if (fields.isEmpty()) {
        EmptyHint("这一项暂时没有数据。先在「导入」页登录教务系统，再回「我的」刷新。")
        return
    }
    EntryGroup {
        fields.forEachIndexed { index, field ->
            if (index > 0) GroupDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = field.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(96.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = field.value,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun TablesCard(tables: List<JwTable>, emptyText: String) {
    val nonEmpty = tables.filter { it.rows.isNotEmpty() }
    if (nonEmpty.isEmpty()) {
        EmptyHint(if (tables.isNotEmpty()) "该学期暂无${tables.first().title}。"
            else emptyText + "。先登录教务账号，登录后会自动读取。")
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        nonEmpty.forEach { table -> JwTableCard(table) }
    }
}

@Composable
private fun JwTableCard(table: JwTable) {
    val columnCount = maxOf(table.headers.size, table.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    val widths = (0 until columnCount).map { column ->
        val longest = (listOf(table.headers.getOrNull(column).orEmpty()) +
            table.rows.map { it.getOrNull(column).orEmpty() })
            .maxOfOrNull { it.length } ?: 1
        (longest * 13).coerceIn(64, 200).dp
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            if (table.title.isNotBlank()) {
                Text(
                    text = table.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Column {
                    TableRowText(
                        cells = (0 until columnCount).map { table.headers.getOrNull(it).orEmpty() },
                        widths = widths,
                        header = true,
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                    table.rows.forEach { row ->
                        TableRowText(
                            cells = (0 until columnCount).map { row.getOrNull(it).orEmpty() },
                            widths = widths,
                            header = false,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRowText(cells: List<String>, widths: List<Dp>, header: Boolean) {
    Row {
        cells.forEachIndexed { index, cell ->
            Text(
                text = cell,
                style = if (header) {
                    MaterialTheme.typography.labelMedium
                } else {
                    MaterialTheme.typography.bodySmall
                },
                fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                color = if (header) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier
                    .width(widths.getOrElse(index) { 80.dp })
                    .padding(end = 10.dp),
            )
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = contentCardFill()),
        border = androidx.compose.foundation.BorderStroke(1.dp, contentCardStroke()),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}
