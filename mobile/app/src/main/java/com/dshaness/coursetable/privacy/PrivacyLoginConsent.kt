package com.dshaness.coursetable.privacy

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.AppPrivacyPolicy

@Composable
fun PrivacyLoginConsent(checked: Boolean, onChecked: (Boolean) -> Unit, enabled: Boolean = true) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.Top) {
        Checkbox(checked, onChecked, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = "同意隐私政策" })
        Column(Modifier.weight(1f).padding(top = 12.dp)) {
            Text("我已阅读并同意", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AppPrivacyPolicy.URL))) }
                    .onFailure { android.widget.Toast.makeText(context, "暂时无法打开浏览器，请访问 ${AppPrivacyPolicy.URL}", android.widget.Toast.LENGTH_LONG).show() }
            }, contentPadding = PaddingValues(vertical = 4.dp)) { Text("《隐私政策》") }
        }
    }
}
