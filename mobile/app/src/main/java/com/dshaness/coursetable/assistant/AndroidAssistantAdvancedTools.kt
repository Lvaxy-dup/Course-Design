package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.AppContainer
import com.dshaness.coursetable.data.FriendData
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.jw.JwEvaluationCourse
import com.dshaness.coursetable.jw.JwRoomOptions
import com.dshaness.coursetable.jw.JwRoomPage
import com.dshaness.coursetable.jw.JwRoomPlanner
import com.dshaness.coursetable.jw.JwRoomQuery
import com.dshaness.coursetable.jw.JwRoomScope
import com.dshaness.coursetable.jw.JwSelectionCategory
import com.dshaness.coursetable.jw.JwSelectionChosen
import com.dshaness.coursetable.jw.JwSelectionContext
import com.dshaness.coursetable.jw.JwSelectionCourse
import com.dshaness.coursetable.jw.JwSelectionOffer

internal class AndroidAssistantAdvancedTools(
    val friends: () -> FriendData,
    val orgs: () -> OrgData,
    private val rooms: suspend (ChatEvent, TimetableData, Long) -> ClientToolResultItem,
    private val evaluation: suspend () -> List<JwEvaluationCourse>,
    private val selection: suspend (ChatEvent, TimetableData) -> ClientToolResultItem,
) {
    constructor(container: AppContainer) : this(
        friends = { container.friendStore.current },
        orgs = { container.orgStore.current },
        rooms = { request, data, now -> readAssistantJw(container) { base, saved ->
            val client = container.jwClient
            queryAssistantRooms(request, data, now, { client.roomOptions(base, saved) },
                { term, campus -> client.roomScope(base, term, campus, saved) },
                { query, page -> client.freeRooms(base, query, page, saved) })
        } },
        evaluation = { readAssistantJw(container) { base, saved -> container.jwClient.openEvaluation(base, saved).courses } },
        selection = { request, data -> readAssistantJw(container) { base, saved ->
            val client = container.jwClient
            queryAssistantSelection(request, data, client.openSelection(base, saved), client::selectionChosen,
                client::selectionCourses, client::selectionSections)
        } },
    )

    suspend fun query(request: ChatEvent, data: TimetableData, now: Long): ClientToolResultItem = when (request.name) {
        "find_free_rooms" -> rooms(request, data, now)
        "get_teaching_evaluations" -> assistantEvaluationResult(request, evaluation())
        "query_course_selection" -> selection(request, data)
        "get_social_availability" -> assistantSocialResult(request, friends(), orgs(), data, now)
        else -> request.toolError("unknown_tool", "未识别的手机查询。")
    }
}

internal suspend fun queryAssistantRooms(
    request: ChatEvent, timetable: TimetableData, now: Long,
    options: suspend () -> JwRoomOptions,
    scope: suspend (String, String) -> JwRoomScope,
    page: suspend (JwRoomQuery, Int) -> JwRoomPage,
): ClientToolResultItem {
    val choices = options()
    val campus = assistantRoomCampus(request, choices)
    val search = assistantRoomSearch(request, scope(choices.selectedTerm, campus), timetable, now)
    val first = page(search.query, 1)
    val second = if (search.limit > JwRoomPlanner.PAGE_SIZE && first.total > first.rooms.size) page(search.query, 2) else null
    return assistantRoomResult(request, search, first, second)
}

internal suspend fun queryAssistantSelection(
    request: ChatEvent, data: TimetableData, context: JwSelectionContext,
    chosenQuery: suspend (JwSelectionContext) -> List<JwSelectionChosen>,
    courseQuery: suspend (JwSelectionContext, JwSelectionCategory) -> List<JwSelectionCourse>,
    sectionsQuery: suspend (JwSelectionContext, JwSelectionCourse) -> List<JwSelectionOffer>,
): ClientToolResultItem {
    if (!context.open) return assistantSelectionResult(request, context, emptyList(), emptyList(), data, 0, false)
    val chosen = chosenQuery(context)
    val keyword = request.arguments.toolString("course_query").orEmpty()
    if (keyword.isBlank()) return assistantSelectionResult(request, context, chosen, emptyList(), data, 0, false)

    val matches = linkedMapOf<String, JwSelectionCourse>()
    var checked = 0
    for (category in context.categories.take(3)) {
        checked++
        courseQuery(context, category).filter { it.name.contains(keyword, true) || it.code.contains(keyword, true) }
            .forEach { matches.putIfAbsent(it.id, it) }
        if (matches.size >= 5) break
    }
    val offers = matches.values.take(5).map { course ->
        AssistantSelectionOffers(course, sectionsQuery(context, course))
    }
    return assistantSelectionResult(request, context, chosen, offers, data, checked,
        matches.size > offers.size || checked < context.categories.size)
}
