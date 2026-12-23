package com.dshaness.coursetable.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 各内容页统一的左右内边距；与底部弹层一致，切 Tab 时内容左缘不跳。 */
val PagePadding = 20.dp

/** 用文字与留白建立页面层级：可选字母间距小标签（kicker）+ 衬线大标题 + 副标题 + 发丝线。 */
@Composable
fun PageHeading(title: String, subtitle: String, modifier: Modifier = Modifier, kicker: String = "") {
    Column(modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (kicker.isNotBlank()) {
            Kicker(kicker, color = MaterialTheme.colorScheme.primary)
        }
        Text(title, style = MaterialTheme.typography.headlineLarge)
        if (subtitle.isNotBlank()) {
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Hairline(Modifier.padding(top = 6.dp))
    }
}
