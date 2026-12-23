package com.dshaness.coursetable.ui.courses

import com.dshaness.coursetable.ui.LocalPrimaryTabInset
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.ui.theme.paletteFor
import com.dshaness.coursetable.ui.theme.PageHeading
import com.dshaness.coursetable.ui.theme.PagePadding

private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

@Composable
fun CoursesScreen(
    courses: List<Course>,
    onCourseClick: (Course) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
        PageHeading("我的课程", "${courses.size} 条课程安排，点按查看或编辑。", Modifier.padding(horizontal = PagePadding), kicker = "COURSES")
        if (courses.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("还没有课程", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "去「导入」页从 PDF 导入，或者点右下角手动加一节",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                // 顶部留一点，免得第一行贴着卡片圆角
                contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp + LocalPrimaryTabInset.current),
            ) {
                items(courses, key = { it.id }) { course ->
                    CourseRow(course = course, onClick = { onCourseClick(course) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }

        }
        ExtendedFloatingActionButton(
            onClick = onAdd,
            modifier = Modifier.align(Alignment.BottomEnd).padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 20.dp + LocalPrimaryTabInset.current),
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text("新增") },
        )
    }
}

@Composable
private fun CourseRow(course: Course, onClick: () -> Unit) {
    val palette = paletteFor(course.name, course.colorIndex)
    Surface(onClick = onClick, color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(10.dp).clip(CircleShape).background(palette.container),
            )
            Spacer(Modifier.size(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = course.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                val detail = listOf(
                    "${WEEKDAY_LABELS[course.weekday - 1]} ${course.periodText}",
                    course.weeksLabel,
                    course.location,
                    course.teacher,
                ).filter { it.isNotBlank() }.joinToString(" · ")
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
