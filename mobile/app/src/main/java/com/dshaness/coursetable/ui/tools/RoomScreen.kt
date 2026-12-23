package com.dshaness.coursetable.ui.tools

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dshaness.coursetable.JwImportActivity
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.data.currentDate
import com.dshaness.coursetable.data.plusDays
import com.dshaness.coursetable.jw.*
import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import com.dshaness.coursetable.ui.theme.DesignTokens
import com.dshaness.coursetable.ui.theme.HeroCard
import com.dshaness.coursetable.ui.theme.Kicker
import com.dshaness.coursetable.ui.theme.SectionLabel
import com.dshaness.coursetable.ui.theme.contentCardFill
import com.dshaness.coursetable.ui.theme.contentCardStroke
import kotlinx.datetime.isoDayNumber

private val WEEKDAY = listOf("一", "二", "三", "四", "五", "六", "日")

/**
 * 小工具 → 空闲教室（2026-11-27 改版）。
 *
 * 学生最常问的是「现在 / 下午哪儿有空教室」：打开就按「今天 · 此刻起」查好，
 * 上面一张卡换哪天、什么时候、哪栋楼、多大；结果按楼分组、一行三格，一屏能看十几间。
 * 学期、自选周次 / 节次、教室类别、教室名放进「更多条件」。
 */
@Composable
internal fun RoomScreen(active: Boolean, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val model: RoomModel = viewModel()
    val context = LocalContext.current
    var more by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(active) { if (active) model.start() }
    val scope = model.scope
    val enabled = active && !model.busy
    LazyColumn(
        modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(20.dp, 14.dp, 20.dp, 24.dp + LocalPrimaryTabInset.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回小工具") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = model::connect, enabled = enabled) { Icon(Icons.Outlined.Refresh, "重新读取") }
            }
            Kicker("FREE ROOMS · 空闲教室")
            Text("找间空教室", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 6.dp))
        }
        item {
            if (scope == null) StartCard(model.busy, model.message, enabled, onRetry = model::connect, onLogin = {
                val app = (context.applicationContext as ScheduleApp).container
                context.startActivity(Intent(context, JwImportActivity::class.java).putExtra(JwImportActivity.EXTRA_BASE_URL, app.store.current.settings.jwBaseUrl))
            }) else WhenCard(model, scope, enabled, onMore = { more = true })
        }
        if (model.busy && scope != null) item { LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape)) }
        if (model.message.isNotBlank() && scope != null) item { Text(model.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        if (model.searched != null) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
                    Text("${model.total}", fontSize = 30.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
                    Text(" 间空着", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 3.dp))
                    Spacer(Modifier.weight(1f))
                    if (model.total > 0) Text("已显示 ${model.rooms.size}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            if (model.rooms.isEmpty()) item {
                RoomPanel { Text("这个时段没查到空教室", style = MaterialTheme.typography.titleSmall)
                    Text("换个时间、换栋楼，或者把座位要求放宽一点试试。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            for (group in JwRoomPlanner.groups(model.rooms)) {
                item(key = "label-" + group.building) { SectionLabel("${group.building} · ${group.rooms.size} 间") }
                item(key = "grid-" + group.building) { RoomGrid(group.rooms) }
            }
            if (model.rooms.size < model.total) item {
                OutlinedButton(onClick = { model.search(more = true) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text("再看 ${minOf(JwRoomPlanner.PAGE_SIZE, model.total - model.rooms.size)} 间 · 还有 ${model.total - model.rooms.size} 间")
                }
            }
            item { Text("结果来自学校教务系统，教室是否开门以现场为准。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
    if (more && scope != null) MoreSheet(model, scope, enabled, onDismiss = { more = false })
}

@Composable
private fun StartCard(busy: Boolean, message: String, enabled: Boolean, onRetry: () -> Unit, onLogin: () -> Unit) {
    HeroCard {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Kicker(if (busy) "LOADING · 正在读取学校的教室安排" else "BEFORE YOU BEGIN · 开始之前")
            Text(if (busy) "马上就好" else "登录一次，沿用教务身份", style = MaterialTheme.typography.titleLarge)
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
            else {
                Text(message.ifBlank { "打开就按「今天 · 此刻起」帮你查好空教室。先在 App 里登录教务。" }, style = MaterialTheme.typography.bodyMedium,
                    color = if (message.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRetry, enabled = enabled) { Text("读取空闲教室") }
                    TextButton(onClick = onLogin, enabled = enabled) { Text("教务登录") }
                }
            }
        }
    }
}

/** 上面那张卡：哪个校区 / 哪天 / 什么时候 / 哪栋楼 / 多大。左边小标签、右边一排可横滑的选项，点一下就重查。 */
@Composable
private fun WhenCard(model: RoomModel, scope: JwRoomScope, enabled: Boolean, onMore: () -> Unit) {
    val q = model.draft
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    HeroCard {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val campuses = model.options?.campuses.orEmpty()
            if (campuses.size > 1) Field("校区") {
                campuses.forEach { c -> Choice(c.name, q.campusId == c.id, enabled) { model.selectScope(campus = c.id) } }
            }
            Field("哪天") {
                listOf(0, 1).forEach { offset ->
                    val date = currentDate().plusDays(offset)
                    Choice((if (offset == 0) "今天 " else "明天 ") + "周" + WEEKDAY[date.dayOfWeek.isoDayNumber - 1],
                        model.day == offset, enabled && model.weekFor(offset) != null) { model.choose(day = offset) }
                }
                Choice("自选…", model.day == -1, enabled, outlined = true, onClick = onMore)
            }
            Field("时段") {
                JwRoomSlot.entries.forEach { s ->
                    if (s == JwRoomSlot.Now && model.day != 0) return@forEach
                    // 选中的那个显示真正查过的节次（「此刻起」会随时间变，别和下面那行对不上）
                    val periods = if (model.slot == s && q.periods.isNotEmpty()) q.periods else model.periodsFor(s)
                    val range = periods.takeIf { it.isNotEmpty() }?.let { " " + it.first() + if (it.size > 1) "–" + it.last() else "" }.orEmpty()
                    Choice(s.label + range, model.slot == s, enabled && periods.isNotEmpty() && model.day >= 0) { model.choose(slot = s) }
                }
            }
            if (scope.buildings.isNotEmpty()) Field("楼") {
                Choice("全部", q.building.isEmpty(), enabled) { model.setBuilding("") }
                scope.buildings.forEach { b -> Choice(b.name, q.building == b.id, enabled) { model.setBuilding(b.id) } }
            }
            Field("座位") {
                JwRoomPlanner.SEAT_STEPS.forEach { n ->
                    val current = q.minSeats.toIntOrNull() ?: 0
                    Choice(if (n == 0) "不限" else "$n+", current == n && q.maxSeats.isEmpty(), enabled) { model.setSeats(n) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (q.weeks.isNotEmpty() && q.days.isNotEmpty() && q.periods.isNotEmpty()) scope.term.name + " · 第" + q.timeLabel else "点「自选…」选周次、星期和节次",
                    style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 2, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onMore, enabled = enabled) { Text("更多条件") }
            }
            if (model.day == -1 || model.slot == null) Button(
                onClick = { model.search() }, enabled = enabled && JwRoomRules.validation(q).isBlank(),
                modifier = Modifier.fillMaxWidth().padding(end = 16.dp, bottom = 10.dp),
            ) { Text("按自选条件查询") }
        }
    }
}

/** 一行：左边小标签，右边横滑的选项（溢出到卡片右边缘，提示还能滑）。 */
@Composable
private fun Field(label: String, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(40.dp))
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, enabled: Boolean, outlined: Boolean = false, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, enabled = enabled,
        label = { Text(text, maxLines = 1) },
        shape = RoundedCornerShape(50),
        border = if (outlined && !selected) FilterChipDefaults.filterChipBorder(enabled = enabled, selected = false) else null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = if (outlined) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        ),
    )
}

/** 一栋楼的空教室，一行三格：大号房间号 + 楼层座位。 */
@Composable
private fun RoomGrid(rooms: List<JwFreeRoom>) {
    val common = rooms.groupingBy { it.category }.eachCount().maxByOrNull { it.value }?.key
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rooms.chunked(3).forEach { row ->
            // 同一行等高：有的格多一行类别，不能高低不齐
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { room -> RoomTile(room, showCategory = room.category.isNotBlank() && room.category != common, Modifier.weight(1f).fillMaxHeight()) }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun RoomTile(room: JwFreeRoom, showCategory: Boolean, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(modifier, shape = RoundedCornerShape(DesignTokens.RADIUS_MD.dp), color = contentCardFill(), border = BorderStroke(1.dp, contentCardStroke())) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(JwRoomPlanner.roomNumber(room), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(room.floor.takeIf { it.isNotBlank() }?.let { "${it}层" }, room.seats.takeIf { it.isNotBlank() }?.let { "${it}座" }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1)
            if (showCategory) Text(room.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RoomPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(DesignTokens.RADIUS_LG.dp), color = contentCardFill(), border = BorderStroke(1.dp, contentCardStroke())) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

/** 更多条件：学期、自选周次 / 星期 / 节次、教室类别、教室名。 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MoreSheet(model: RoomModel, scope: JwRoomScope, enabled: Boolean, onDismiss: () -> Unit) {
    val q = model.draft
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = com.dshaness.coursetable.ui.theme.overlayContainer()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("更多条件", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            model.options?.let { o -> RoomSelect("学期", q.termId, o.terms, enabled) { model.selectScope(term = it) } }
            SheetLabel("周次 · 可多选") { TextButton(onClick = { model.edit { it.copy(weeks = emptyList()) } }, enabled = enabled) { Text("清空") } }
            Grid(scope.weeks.map { it to "$it" }, q.weeks, enabled) { n -> model.edit { it.copy(weeks = toggle(q.weeks, n)) } }
            SheetLabel("星期") {}
            Grid(WEEKDAY.mapIndexed { i, label -> i + 1 to label }, q.days, enabled) { n -> model.edit { it.copy(days = toggle(q.days, n)) } }
            SheetLabel("节次") {
                TextButton(onClick = { model.edit { it.copy(periods = scope.periods.mapNotNull { p -> p.id.toIntOrNull() }) } }, enabled = enabled) { Text("全天") }
                TextButton(onClick = { model.edit { it.copy(periods = emptyList()) } }, enabled = enabled) { Text("清空") }
            }
            Grid(scope.periods.mapNotNull { p -> p.id.toIntOrNull()?.let { it to p.name } }, q.periods, enabled) { n -> model.edit { it.copy(periods = toggle(q.periods, n)) } }
            RoomSelect("教室类别", q.category, listOf(JwRoomOption("", "全部类别")) + scope.categories, enabled, model::selectCategory)
            if (model.subcategories.isNotEmpty()) RoomSelect("二级类别", q.subcategory, listOf(JwRoomOption("", "全部")) + model.subcategories, enabled) { id -> model.edit { it.copy(subcategory = id) } }
            OutlinedTextField(q.name, { value -> model.edit { it.copy(name = value) } }, label = { Text("教室名称或编号") }, enabled = enabled, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), modifier = Modifier.fillMaxWidth())
            val validation = JwRoomRules.validation(q)
            if (validation.isNotBlank()) Text(validation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Button(onClick = { onDismiss(); model.search() }, enabled = enabled && validation.isBlank(), modifier = Modifier.fillMaxWidth()) { Text("按这些条件查询") }
        }
    }
}

@Composable
private fun SheetLabel(text: String, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        actions()
    }
}

private fun toggle(values: List<Int>, value: Int) = if (value in values) values - value else (values + value).sorted()

@Composable
private fun RoomSelect(label: String, selected: String, options: List<JwRoomOption>, enabled: Boolean, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("$label · ${options.firstOrNull { it.id == selected }?.name ?: "请选择"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded && enabled, { expanded = false }) {
            options.forEach { option -> DropdownMenuItem(text = { Text(option.name) }, onClick = { expanded = false; onSelect(option.id) }) }
        }
    }
}

@Composable
private fun Grid(options: List<Pair<Int, String>>, selected: List<Int>, enabled: Boolean, onToggle: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.chunked(7).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { (number, label) ->
                    FilterChip(number in selected, { onToggle(number) }, enabled = enabled,
                        modifier = Modifier.weight(1f), label = { Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1) })
                }
                repeat(7 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
