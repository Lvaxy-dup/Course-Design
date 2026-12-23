package com.dshaness.coursetable

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewModelScope
import com.dshaness.coursetable.data.JwUrl
import com.dshaness.coursetable.ui.profile.JwDiagnosticsPanel
import com.dshaness.coursetable.ui.theme.CourseTableTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** 原生账号页。登录后自动导入课表并初始化其他教务数据。 */
class JwImportActivity : ComponentActivity() {
    private val vm: JwSignInViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        vm.configure(intent.getStringExtra(EXTRA_BASE_URL).orEmpty(), intent.getBooleanExtra(EXTRA_FROM_IMPORT, false))
        setContent {
            val ui by vm.state.collectAsState()
            val settings by (application as ScheduleApp).container.store.data.collectAsState()
            val dark = settings.settings.darkMode ?: isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            CourseTableTheme(darkTheme = dark, dynamicColor = settings.settings.dynamicColor) {
                LaunchedEffect(ui.result) {
                    ui.result?.let { result ->
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_BASE_URL, ui.base)
                            .putExtra(EXTRA_SUMMARY, result.summary))
                        finish()
                    }
                }
                LaunchedEffect(Unit) { vm.signInAutomaticallyIfAllowed() }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
                    Column(
                        Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        TextButton(onClick = { finish() }) { Text("返回") }
                        Text(if (vm.fromImport) "教务系统导入" else "教务账号登录", style = MaterialTheme.typography.headlineSmall)
                        Text("登录后自动导入课表，并加载成绩、考试安排和个人信息。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("使用本校教务账号时，还会通过 HTTPS 将账号密码交给 ranking.example.invalid 验证身份，读取本人总评排名与学业预警；该服务不保存密码。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(ui.base, { vm.edit { copy(base = it, username = "", password = "", remember = false) } }, label = { Text("教务系统地址") }, modifier = Modifier.fillMaxWidth(), enabled = !ui.busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        OutlinedTextField(ui.username, { value -> vm.edit { copy(username = value) } }, label = { Text("学号") }, modifier = Modifier.fillMaxWidth(), enabled = !ui.busy, singleLine = true)
                        OutlinedTextField(ui.password, { value -> vm.edit { copy(password = value) } }, label = { Text("教务密码") }, modifier = Modifier.fillMaxWidth(), enabled = !ui.busy, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                        Row {
                            Checkbox(ui.remember, { value -> vm.edit { copy(remember = value) } }, enabled = !ui.busy)
                            Text("记住账号密码，允许自动登录", Modifier.padding(top = 12.dp))
                        }
                        Text("勾选后凭据只以加密形式保存在本机；不勾选则仅在本次应用会话中使用。", style = MaterialTheme.typography.bodySmall)
                        com.dshaness.coursetable.privacy.PrivacyLoginConsent(ui.privacyAgreed, { value -> vm.edit { copy(privacyAgreed = value) } }, !ui.busy)
                        if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (ui.message.isNotBlank()) Text(ui.message, color = if (ui.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        // 登录失败时把现场摊开：最终 URL / 状态 / 重定向 / 参数 / 响应体；
                        // 不再让用户截图一段看不懂的异常，或让开发者靠猜。
                        if (ui.failed) JwDiagnosticsPanel(text = vm.diagnosticsText(), onExport = vm::exportDiagnostics)
                        Button(onClick = { vm.submit() }, enabled = !ui.busy && ui.privacyAgreed && ui.username.isNotBlank() && ui.password.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                            Text(if (ui.busy) "正在同步…" else "登录并同步")
                        }
                        TextButton(onClick = vm::clearSaved, enabled = !ui.busy) { Text("清除已保存的账号") }
                    }
                }
            }
        }
    }
    companion object {
        const val EXTRA_BASE_URL = "base_url"
        const val EXTRA_SUMMARY = "sync_summary"
        const val EXTRA_FROM_IMPORT = "from_import"
    }
}

data class JwSignInResult(val summary: String)
data class JwSignInState(
    val base: String = "", val username: String = "", val password: String = "", val remember: Boolean = false,
    val busy: Boolean = false, val message: String = "", val failed: Boolean = false, val result: JwSignInResult? = null,
    val privacyAgreed: Boolean = false,
)

class JwSignInViewModel(application: Application) : AndroidViewModel(application) {
    private val container get() = (getApplication<Application>() as ScheduleApp).container
    private val mutable = MutableStateFlow(JwSignInState())
    val state = mutable.asStateFlow()
    var fromImport = false
        private set
    private var shouldAutoSignIn = false
    private var configured = false

    fun configure(value: String, importEntry: Boolean) {
        if (configured) return
        configured = true
        fromImport = importEntry
        val settings = container.store.current.settings
        val base = JwUrl.normalizeBase(value.ifBlank { settings.jwBaseUrl.ifBlank { JwUrl.DEFAULT_BASE_URL } })
        val saved = container.jwCredentials.load()?.takeIf { JwUrl.normalizeBase(it.baseUrl) == base }
        val remember = saved != null && settings.jwAutoLogin
        mutable.value = JwSignInState(base, saved?.username.orEmpty(), saved?.password.orEmpty(), remember)
        shouldAutoSignIn = remember && fromImport
    }

    fun edit(transform: JwSignInState.() -> JwSignInState) {
        if (!state.value.busy) mutable.update { it.transform().copy(message = "", failed = false) }
    }

    fun clearSaved() {
        container.jwCredentials.clear()
        container.store.setJwAutoLogin(false)
        mutable.update { it.copy(username = "", password = "", remember = false, message = "已清除本机保存的账号") }
    }

    fun signInAutomaticallyIfAllowed() {
        if (!shouldAutoSignIn) return
        shouldAutoSignIn = false
        // 仅沿用已保存凭据的原有自动登录；新用户没有凭据，仍须手动勾选。
        performSignIn(requirePrivacy = false)
    }

    /** 登录失败现场的诊断文本（:core 生成；不含账号 / 密码 / Cookie 值）。 */
    fun diagnosticsText(): String = container.jwClient.diagnosticsText()

    /** 导出诊断包（noBackupFilesDir），返回文件给界面分享。 */
    fun exportDiagnostics(): File? = JwDiagnosticsExport.write(
        getApplication(),
        container.jwClient.diagnosticsBundleText(
            listOf(
                "应用：徐小助 " + BuildConfig.VERSION_NAME + "（" + BuildConfig.VERSION_CODE + "）",
                "系统：Android " + Build.VERSION.RELEASE + "（API " + Build.VERSION.SDK_INT + "）/ " +
                    Build.MANUFACTURER + " " + Build.MODEL,
            ),
        ),
    )

    fun submit() = performSignIn(requirePrivacy = true)

    private fun performSignIn(requirePrivacy: Boolean) {
        val input = state.value
        if (requirePrivacy && !input.privacyAgreed) {
            mutable.update { it.copy(message = "请先阅读并同意隐私政策") }
            return
        }
        if (input.busy || input.username.isBlank() || input.password.isEmpty()) return
        mutable.update { it.copy(busy = true, failed = false, message = "正在通过协议登录…") }
        container.jwRunner.cancel()
        container.ranking.clear()
        viewModelScope.launch {
            try {
                // 只有换账号才清缓存：同一账号重登时保留个人信息，
                // 否则成绩/考试接口一旦报错，「我的」页就会先变成「未获取」。
                val previousStudentId = container.jwCache.current.profile?.studentId.orEmpty()
                container.jwClient.login(input.base, input.username, input.password)
                if (previousStudentId.isNotBlank() && previousStudentId != input.username.trim()) {
                    container.jwCache.clear() // 切换身份后不能展示上一位用户的个人信息。
                }
                val base = JwUrl.normalizeBase(input.base)
                container.store.setJwBaseUrl(base)
                if (input.remember) container.jwCredentials.save(input.username.trim(), input.password, base)
                else container.jwCredentials.clear()
                container.store.setJwAutoLogin(input.remember)
                val saved = container.jwRunner.credentials()
                val result = container.jwData.afterLogin(base, saved) { label ->
                    mutable.update { it.copy(message = label) }
                }
                // 后台把排名开成维护时，登录也不再把账号发给排名服务（成绩页那边同样拦着）。
                val rankingError = if (container.management.maintenance("ranking") != null) null else {
                    mutable.update { it.copy(message = "正在读取总评排名与学业预警…") }
                    container.ranking.afterSchoolLogin(base, input.username, input.password)
                }
                mutable.update { it.copy(result = JwSignInResult(result.summary + if (rankingError != null) "；排名与预警暂未更新，可在成绩页重试" else ""), password = "") }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                mutable.update { it.copy(failed = true, message = e.message ?: "登录失败，请检查网络；本次未自动重试") }
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }
}
