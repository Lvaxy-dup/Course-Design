package com.dshaness.coursetable.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import com.dshaness.coursetable.data.currentDate
import com.dshaness.coursetable.data.plusDays

abstract class CourseWidgetProvider : AppWidgetProvider() {

    abstract val title: String
    abstract val dayOffset: Long

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val date = currentDate().plusDays(dayOffset.toInt())
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(
                id,
                buildCourseWidget(context, appWidgetManager, id, title, date),
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        // 用户拉伸小部件，行数要跟着变
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        appWidgetManager.updateAppWidget(
            appWidgetId,
            buildCourseWidget(
                context,
                appWidgetManager,
                appWidgetId,
                title,
                currentDate().plusDays(dayOffset.toInt()),
            ),
        )
    }

}

class TodayWidgetReceiver : CourseWidgetProvider() {
    override val title: String = "今日课程"
    override val dayOffset: Long = 0
}

class TomorrowWidgetReceiver : CourseWidgetProvider() {
    override val title: String = "明日课程"
    override val dayOffset: Long = 1
}

/**
 * 主进程里课表一变就刷小部件。
 * 直接按组件名找所有实例然后 updateAppWidget，不用跨进程广播——
 * 渲染时读的 JSON 文件在主进程刚写完，内容一定是最新的。
 */
fun refreshCourseWidgets(context: Context) {
    val manager = AppWidgetManager.getInstance(context)
    listOf(TodayWidgetReceiver::class.java, TomorrowWidgetReceiver::class.java).forEach { clazz ->
        val ids = manager.getAppWidgetIds(ComponentName(context, clazz))
        if (ids.isEmpty()) return@forEach
        val date = currentDate().plusDays(if (clazz == TomorrowWidgetReceiver::class.java) 1 else 0)
        val title = if (clazz == TomorrowWidgetReceiver::class.java) "明日课程" else "今日课程"
        for (id in ids) {
            manager.updateAppWidget(id, buildCourseWidget(context, manager, id, title, date))
        }
    }
}
