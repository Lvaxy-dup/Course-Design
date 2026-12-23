package com.dshaness.coursetable.demo

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModel
import com.dshaness.coursetable.MainActivity
import com.dshaness.coursetable.ui.assistant.AssistantIcons as Icons

class ChatActivity : ComponentActivity() {
    private val session: ChatSession by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = if (dark) darkColorScheme(
                background = Color(0xff111d20), surface = Color(0xff1c2a2e),
                primary = Color(0xff82d9ce), onPrimary = Color(0xff053936),
                onSurface = Color(0xffeff7f6), onSurfaceVariant = Color(0xffaac1c1),
                primaryContainer = Color(0xff23403e), outlineVariant = Color(0xff34474a)
            ) else lightColorScheme(
                background = Color(0xfff5f8f8), surface = Color.White,
                primary = Color(0xff08665f), onPrimary = Color.White,
                onSurface = Color(0xff142f32), onSurfaceVariant = Color(0xff536a6d),
                primaryContainer = Color(0xffdff2ed), outlineVariant = Color(0xffdce6e6)
            )
            MaterialTheme(colorScheme = colors) {
                ChatHome(session, openPage = { page ->
                    startActivity(Intent(this, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_COURSE_PAGE, page.name))
                }) {
                    startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ONLINE_CHAT, true))
                }
            }
        }
    }
}

internal data class Turn(val question: String, val results: List<Answer>)

internal class ChatSession : ViewModel() {
    private var agent = CampusAgent()
    val threads = mutableStateListOf<List<Turn>>(emptyList())
    var selected by mutableIntStateOf(0)
        private set
    val turns get() = threads[selected]
    var live by mutableStateOf(false)
        private set

    fun submit(message: String, action: Long? = null) {
        val text = message.trim()
        if (text.isEmpty()) return
        val answer = if (action == null) agent.ask(text) else listOf(agent.resolve(action, text == "确认修改"))
        threads[selected] = (turns + Turn(text, answer)).takeLast(80)
        live = true
    }

    fun switch(to: Int) {
        if (to == selected) return
        agent.endTurnContext()
        live = false
        if (to == -1) {
            if (threads.first().isNotEmpty()) threads.add(0, emptyList())
            if (threads.size > 20) threads.removeAt(threads.lastIndex)
            selected = 0
        } else selected = to
    }

    fun reset() {
        agent = CampusAgent()
        selected = 0
        threads.clear()
        threads.add(emptyList())
        live = false
    }
}

internal data class Prompt(val label: String, val text: String, val icon: ImageVector)
internal val prompts by lazy {
    listOf(
        Prompt("今日课表","今天有什么课？",Icons.Calendar),
        Prompt("考试安排","近期有哪些考试？",Icons.Exam),
        Prompt("校园卡","查校园卡余额和今天的消费",Icons.Grades),
        Prompt("宿舍电量","宿舍还剩多少电，能用几天？",Icons.Charging),
        Prompt("随堂练习","开始做题",Icons.Handbook),
        Prompt("成绩分析","查成绩、绩点和专业排名",Icons.Ranking),
    )
}
internal val examples = listOf("查校园卡余额、宿舍电量和明天的课表", "按近期考试安排复习", "软件工程提前10分钟提醒")
internal val more = CampusPage.entries.map { "打开" + it.label } + listOf("找小组开会的空闲教室", "我的错题", "查询班车", "查充电桩", "转专业有什么条件", "蓝桥杯是什么级别",
    "查选课余量", "查评教进度", "查看提醒", "明天第一节提前15分钟提醒")

private val colors @Composable get() = MaterialTheme.colorScheme

@Composable
private fun ChatHome(session: ChatSession, openPage: (CampusPage) -> Unit, online: () -> Unit) {
    var modal by remember { mutableStateOf("") }
    var draft by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val scroll = rememberLazyListState()
    val turns = session.turns
    val send: (String) -> Unit = {
        session.submit(it)
        draft = ""
        focus.clearFocus()
    }
    LaunchedEffect(turns.lastOrNull(), session.selected) {
        scroll.scrollToItem(if (turns.isEmpty()) 0 else turns.lastIndex)
    }
    Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onSurface) {
        Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 660.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { modal = "历史对话" }) { Icon(Icons.History, "历史对话") }
                Text("徐小海", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                Spacer(Modifier.width(9.dp))
                Surface(shape = CircleShape, color = colors.primaryContainer, contentColor = colors.primary) {
                    Text("离线演示", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp))
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { session.switch(-1); draft = "" }) { Icon(Icons.NewChat, "新对话") }
                IconButton(onClick = { modal = "演示设置" }) { Icon(Icons.Capabilities, "演示设置") }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = scroll,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
                if (turns.isEmpty()) item { Welcome(send) { modal = "更多提问" } }
                itemsIndexed(turns) { index, turn ->
                    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(turn.question, color = colors.onPrimary, lineHeight = 23.sp,
                            modifier = Modifier.align(Alignment.End).fillMaxWidth(.88f).wrapContentWidth(Alignment.End)
                                .background(colors.primary, RoundedCornerShape(20.dp,20.dp,5.dp,20.dp)).padding(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Sparkles, null, Modifier.size(19.dp), tint = colors.primary)
                            Text("  徐小海  ·  ${turn.results.size} 项结果", fontSize = 13.sp, color = colors.onSurfaceVariant)
                        }
                        for (answer in turn.results) {
                            ResultCard(answer, index == turns.lastIndex && session.live, send) { id, approved ->
                                session.submit(if (approved) "确认修改" else "取消", id)
                            }
                            if (index == turns.lastIndex && session.live) {
                                answer.page?.let { page ->
                                    Button(onClick = { openPage(page) }) { Text("进入" + page.label) }
                                }
                            }
                        }
                    }
                }
            }
            if (turns.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 18.dp)) {
                    item { Suggest("更多提问") { modal = "更多提问" } }
                    items(prompts) { Suggest(it.label) { send(it.text) } }
                }
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth()
                .background(colors.surface, RoundedCornerShape(27.dp))
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(27.dp)).padding(7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(value = draft, onValueChange = { draft = it.take(400) },
                    modifier = Modifier.weight(1f).padding(horizontal = 13.dp).testTag("chat-input"),
                    textStyle = TextStyle(fontSize = 16.sp, color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary), maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (draft.isNotBlank()) send(draft) }),
                    decorationBox = { field ->
                        if (draft.isEmpty()) Text("问问徐小海…", color = colors.onSurfaceVariant)
                        field()
                    })
                FilledIconButton(onClick = { send(draft) }, enabled = draft.isNotBlank(),
                    colors = IconButtonDefaults.filledIconButtonColors(disabledContainerColor = colors.primaryContainer,
                        disabledContentColor = colors.primary)) { Icon(Icons.Send, "发送", Modifier.size(22.dp)) }
            }
            Text("模拟校园数据 · 仅在本次演示中保存", color = colors.onSurfaceVariant, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 7.dp))
        }
    }
    if (modal.isNotEmpty()) {
        AlertDialog(onDismissRequest = { modal = "" }, title = { Text(modal) }, containerColor = colors.surface,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when (modal) {
                        "历史对话" -> session.threads.forEachIndexed { i, conversation ->
                            TextButton(onClick = { session.switch(i); draft = ""; modal = "" }) {
                                Text(conversation.firstOrNull()?.question ?: "新对话", maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        "更多提问" -> (examples + more).forEach { q -> TextButton(onClick = { modal = ""; send(q) }) { Text(q) } }
                        "演示设置" -> {
                            Text("课表、余额、成绩和题目来自本地样例。在线助手需要连接已配置模型的后端。")
                            TextButton(onClick = { modal = ""; online() }) { Text("打开在线助手") }
                            TextButton(onClick = { modal = "重置演示" }) { Text("重置演示数据") }
                        }
                        else -> Text("清空演示对话、错题、课表变更和提醒，恢复初始数据？")
                    }
                }
            }, confirmButton = {
                if (modal == "重置演示") TextButton(onClick = { session.reset(); draft = ""; modal = "" }) { Text("确认重置") }
            }, dismissButton = { TextButton(onClick = { modal = "" }) { Text("关闭") } })
    }
}

@Composable
private fun Welcome(send: (String) -> Unit, moreQuestions: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Canvas(Modifier.size(62.dp).clip(CircleShape)) {
            val w = size.width
            drawCircle(Color(0xffc8ebe6))
            drawCircle(Color(0xffffb65c), w * .165f, Offset(w*.62f,w*.33f))
            fun wave(y: Float, tint: Color) {
                val path = Path().apply {
                    moveTo(0f,w*y)
                    cubicTo(w*.28f,w*(y-.26f),w*.61f,w*(y+.25f),w,w*(y-.06f))
                    lineTo(w,w); lineTo(0f,w); close()
                }
                drawPath(path,tint)
            }
            wave(.52f, Color(0xff53b9ae))
            wave(.69f, Color(0xff117c78))
            wave(.84f, Color(0xff064c51))
        }
        Spacer(Modifier.height(17.dp))
        Text("你好，我是徐小海", fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 36.sp)
        Text("今天想了解什么？", color = colors.onSurfaceVariant, fontSize = 17.sp, modifier = Modifier.padding(top = 5.dp, bottom = 22.dp))
        prompts.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(bottom = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { prompt ->
                    Surface(Modifier.weight(1f).clip(RoundedCornerShape(17.dp)).clickable { send(prompt.text) },
                        shape = RoundedCornerShape(17.dp), color = colors.surface, contentColor = colors.onSurface,
                        border = BorderStroke(1.dp, colors.outlineVariant)) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(prompt.icon, null, Modifier.size(21.dp), tint = colors.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(prompt.label, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("试着问我", color = colors.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = moreQuestions) { Text("更多提问") }
        }
        for (query in examples) {
            Row(Modifier.fillMaxWidth().clickable { send(query) }.padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(query, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Icon(Icons.ArrowUpRight, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Suggest(text: String, action: () -> Unit) {
    Surface(Modifier.clip(CircleShape).clickable(onClick = action), color = colors.surface,
        shape = CircleShape, border = BorderStroke(1.dp, colors.outlineVariant), contentColor = colors.primary) {
        Text(text, modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp), fontSize = 13.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultCard(answer: Answer, active: Boolean, send: (String) -> Unit, resolve: (Long, Boolean) -> Unit) {
    Surface(color = colors.surface, shape = RoundedCornerShape(19.dp), border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(answer.tool, color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(answer.title, color = colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 27.sp)
            for ((label, value) in answer.rows) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(label, color = colors.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.weight(.85f))
                    Text(value, color = colors.onSurface, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.weight(1.7f))
                }
            }
            if (answer.detail.isNotEmpty()) Text(answer.detail, color = colors.onSurfaceVariant, fontSize = 14.sp, lineHeight = 21.sp)
            if (active) {
                answer.options.forEachIndexed { i, option ->
                    val letter = ('A' + i).toString()
                    OutlinedButton(onClick = { send(letter) }, modifier = Modifier.fillMaxWidth()) {
                        Text("$letter   $option", modifier = Modifier.fillMaxWidth())
                    }
                }
                answer.actionId?.let { id ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { resolve(id, false) }) { Text("取消") }
                        Button(onClick = { resolve(id, true) }) { Text("确认修改") }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    answer.suggestions.forEach { q -> Suggest(q) { send(q) } }
                }
            }
        }
    }
}
