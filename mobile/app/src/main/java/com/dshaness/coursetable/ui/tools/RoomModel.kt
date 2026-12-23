package com.dshaness.coursetable.ui.tools

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.data.currentDate
import com.dshaness.coursetable.data.currentTime
import com.dshaness.coursetable.data.plusDays
import com.dshaness.coursetable.jw.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber

/**
 * 空闲教室的状态（界面在 RoomScreen）。
 *
 * 2026-11-27 改版：打开页面自动读取筛选条件，并直接按「今天 · 此刻起」查一次；
 * 换「哪天 / 什么时候 / 哪栋楼 / 座位」都立刻重查。只读查询，不涉及任何写操作。
 */
internal class RoomModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as ScheduleApp).container
    private val client = container.jwClient
    private val base get() = container.store.current.settings.jwBaseUrl
    private val semester get() = container.store.current.semester
    var options by mutableStateOf<JwRoomOptions?>(null)
        private set
    var scope by mutableStateOf<JwRoomScope?>(null)
        private set
    var subcategories by mutableStateOf(emptyList<JwRoomOption>())
        private set
    var draft by mutableStateOf(JwRoomQuery("", "", emptyList(), listOf(currentDate().dayOfWeek.isoDayNumber), emptyList()))
        private set
    var searched by mutableStateOf<JwRoomQuery?>(null)
        private set
    var rooms by mutableStateOf(emptyList<JwFreeRoom>())
        private set
    var total by mutableIntStateOf(0)
        private set
    private var page = 0
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    /** 哪天：0 今天，1 明天，-1 自选周次星期。 */
    var day by mutableIntStateOf(0)
        private set
    /** 什么时候；null = 自选节次。 */
    var slot by mutableStateOf<JwRoomSlot?>(JwRoomSlot.Now)
        private set
    private var started = false

    private fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true; message = ""
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "教室查询暂时失败，请重试" }
            finally { busy = false }
        }
    }

    private fun clearResults() { rooms = emptyList(); searched = null; total = 0; page = 0 }

    /** 「更多条件」里手动改：改了周次 / 星期 / 节次就算自选。 */
    fun edit(change: (JwRoomQuery) -> JwRoomQuery) {
        if (busy) return
        val next = change(draft)
        if (next.weeks != draft.weeks || next.days != draft.days) day = -1
        if (next.periods != draft.periods || day == -1) slot = null
        draft = next; clearResults(); message = ""
    }

    /** 「今天 / 明天」对应的学期周次（学校这学期的周次里没有就返回 null）。 */
    fun weekFor(offset: Int): Int? {
        val week = semester.weekOf(currentDate().plusDays(offset)) ?: return null
        return week.takeIf { scope?.weeks?.contains(it) == true }
    }

    /** 某个时段对应学校的哪几节；明天没有「此刻起」。 */
    fun periodsFor(slot: JwRoomSlot, day: Int = this.day): List<Int> {
        val all = scope?.periods?.mapNotNull { it.id.toIntOrNull() }.orEmpty()
        if (slot == JwRoomSlot.Now && day != 0) return emptyList()
        return JwRoomPlanner.periods(slot, all, semester, if (day == 0) currentTime() else LocalTime(0, 0))
    }

    /** 按「哪天 + 什么时候」填好查询条件；能查就返回 true。 */
    private fun preset(day: Int, slot: JwRoomSlot?): Boolean {
        val week = weekFor(day.coerceAtLeast(0))
        if (day < 0 || slot == null || week == null) return false
        val periods = periodsFor(slot, day)
        if (periods.isEmpty()) return false
        this.day = day; this.slot = slot
        draft = draft.copy(weeks = listOf(week), days = listOf(currentDate().plusDays(day).dayOfWeek.isoDayNumber), periods = periods)
        clearResults()
        return true
    }

    /** 第一次打开：今天还有课就「今天 · 此刻起」，下课了就「明天 · 上午」。 */
    private fun presetDefault(): Boolean =
        preset(0, JwRoomSlot.Now) || preset(1, JwRoomSlot.Morning) || preset(0, JwRoomSlot.AllDay)

    fun start() { if (!started && options == null) { started = true; connect() } }

    private suspend fun loadScope(term: String, campus: String) {
        scope = null; subcategories = emptyList(); clearResults()
        draft = JwRoomQuery(term, campus, emptyList(), draft.days, emptyList(), minSeats = draft.minSeats)
        scope = client.roomScope(base, term, campus, container.jwRunner.credentials())
    }

    fun connect() = action {
        options = null; scope = null; clearResults()
        val result = client.roomOptions(base, container.jwRunner.credentials())
        options = result
        loadScope(result.selectedTerm, result.selectedCampus)
        if (presetDefault()) query(more = false) else { day = -1; slot = null }
    }

    fun selectScope(term: String = draft.termId, campus: String = draft.campusId) = action {
        val keepDay = day; val keepSlot = slot
        loadScope(term, campus)
        if (preset(keepDay, keepSlot) || (term == options?.selectedTerm && presetDefault())) query(more = false)
        else { day = -1; slot = null }
    }

    /** 点「今天 / 明天」或「上午 / 下午…」：直接重查。 */
    fun choose(day: Int = this.day.coerceAtLeast(0), slot: JwRoomSlot = this.slot ?: JwRoomSlot.AllDay) {
        if (busy) return
        val target = if (slot == JwRoomSlot.Now && day != 0) JwRoomSlot.AllDay else slot
        if (preset(day, target)) search()
        else message = if (weekFor(day) == null) "本机课表的开学日期和学校周次对不上，请在「更多条件」里自选周次" else "这个时段今天已经过去了，换一个试试"
    }

    fun setBuilding(id: String) { if (busy) return; edit { it.copy(building = id) }; if (JwRoomRules.validation(draft).isBlank()) search() }

    fun setSeats(min: Int) { if (busy) return; edit { it.copy(minSeats = if (min <= 0) "" else min.toString(), maxSeats = "") }; if (JwRoomRules.validation(draft).isBlank()) search() }

    fun selectCategory(id: String) = action {
        draft = draft.copy(category = id, subcategory = "")
        clearResults(); subcategories = emptyList()
        subcategories = client.roomSubcategories(base, id, container.jwRunner.credentials())
    }

    private suspend fun query(more: Boolean) {
        val query = if (more) searched ?: return else draft
        val error = JwRoomRules.validation(query)
        if (error.isNotBlank()) throw JwProtocolException(error)
        if (!more) clearResults()
        val next = if (more) page + 1 else 1
        val result = client.freeRooms(base, query, next, container.jwRunner.credentials())
        if (more && (result.total != total || result.rooms.any { r -> rooms.any { it.id == r.id } }))
            throw JwProtocolException("学校查询结果已变化，请重新查询")
        rooms = if (more) rooms + result.rooms else result.rooms
        total = result.total; page = result.page; searched = query
    }

    fun search(more: Boolean = false) = action { query(more) }
}
