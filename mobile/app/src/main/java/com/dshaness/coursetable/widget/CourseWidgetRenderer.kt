package com.dshaness.coursetable.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.dshaness.coursetable.AppFiles
import com.dshaness.coursetable.MainActivity
import com.dshaness.coursetable.R
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.FileTextFileStore
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.data.coursesOn
import com.dshaness.coursetable.data.chineseLabel
import com.dshaness.coursetable.data.timeRangeOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

private val WEEKDAY_CN = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/** 4x2 的小部件里纵向能塞下几行，用系统给的可用高度算。 */
private const val HEADER_AND_PADDING_DP = 46
private const val ROW_HEIGHT_DP = 30

internal fun loadTimetable(context: Context): TimetableData =
    TimetableStore(FileTextFileStore(AppFiles.timetable(context))).current

/**
 * 生成某个小部件的 RemoteViews。
 *
 * 小部件跑在 `:widgetProvider` 独立进程，不依赖主进程的内存状态，
 * 每次刷新直接读数据文件（几十条课程，代价可以忽略）。
 */
internal fun buildCourseWidget(
    context: Context,
    manager: AppWidgetManager,
    appWidgetId: Int,
    title: String,
    date: LocalDate,
): RemoteViews {
    val data = loadTimetable(context)
    val courses = data.coursesOn(date)
    val views = RemoteViews(context.packageName, R.layout.widget_course_list)

    views.setTextViewText(R.id.widget_title, title)
    views.setTextViewText(
        R.id.widget_date,
        "${date.chineseLabel()} ${WEEKDAY_CN[date.dayOfWeek.isoDayNumber - 1]}",
    )
    views.setOnClickPendingIntent(R.id.widget_root, openApp(context))

    if (courses.isEmpty()) {
        views.setViewVisibility(R.id.widget_empty, View.VISIBLE)
        views.setTextViewText(
            R.id.widget_empty,
            if (data.semester.startMonday == null) "先在应用里设置开学日期" else emptyText(title),
        )
        return views
    }

    // 上一次渲染可能是「没课」的空态，这里必须显式收回去，否则两段内容会同时显示
    views.setViewVisibility(R.id.widget_empty, View.GONE)

    val availableDp = availableHeightDp(manager, appWidgetId)
    val maxRows = ((availableDp - HEADER_AND_PADDING_DP) / ROW_HEIGHT_DP).coerceIn(1, 8)

    views.removeAllViews(R.id.widget_rows)
    for (course in courses.take(maxRows)) {
        views.addView(R.id.widget_rows, courseRow(context, data, course))
    }
    if (courses.size > maxRows) {
        views.addView(R.id.widget_rows, moreRow(context, courses.size - maxRows))
    }
    return views
}

private fun courseRow(context: Context, data: TimetableData, course: Course): RemoteViews {
    val row = RemoteViews(context.packageName, R.layout.widget_course_row)
    row.setTextViewText(R.id.row_time, data.timeRangeOf(course)?.first.orEmpty())
    row.setTextViewText(R.id.row_name, course.name)
    val sub = listOf(course.location, course.teacher)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    row.setTextViewText(R.id.row_sub, sub)
    row.setViewVisibility(R.id.row_sub, if (sub.isBlank()) View.GONE else View.VISIBLE)
    return row
}

private fun moreRow(context: Context, remaining: Int): RemoteViews {
    val row = RemoteViews(context.packageName, R.layout.widget_course_row)
    row.setViewVisibility(R.id.row_time, View.GONE)
    row.setTextViewText(R.id.row_name, "")
    row.setTextViewText(R.id.row_sub, "还有 $remaining 节…")
    return row
}

private fun emptyText(title: String): String =
    if (title.startsWith("明日")) "明天没有课" else "今天没有课，休息一下"

/**
 * 可用高度。Android 12+ 可以用 OPTION_APPWIDGET_SIZES；低版本退回 MIN_HEIGHT。
 * 拿不到就按 4x2 的标称高度算。
 */
private fun availableHeightDp(manager: AppWidgetManager, appWidgetId: Int): Int {
    val options: Bundle = manager.getAppWidgetOptions(appWidgetId)
    val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
    if (minHeight > 0) return minHeight
    return 110
}

private fun openApp(context: Context): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    return PendingIntent.getActivity(
        context,
        0,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
