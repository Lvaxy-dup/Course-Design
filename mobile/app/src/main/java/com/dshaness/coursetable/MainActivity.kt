package com.dshaness.coursetable

import com.dshaness.coursetable.demo.CampusPage
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.dshaness.coursetable.ui.AppViewModel
import com.dshaness.coursetable.ui.CourseTableApp
import com.dshaness.coursetable.ui.theme.CourseTableTheme
import com.dshaness.coursetable.widget.refreshCourseWidgets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    /** 从外部「用课表打开」传进来的 PDF，交给 Compose 层消费一次。 */
    private val incomingUri = MutableStateFlow<Uri?>(null)

    /** 点了「教务有更新」通知：进成绩页看新出的那几门。 */
    private val openGrades = MutableStateFlow(false)

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* 拒绝了也不影响课表本身，只是收不到提醒 */ }

    /**
     * 让窗口跑在屏幕支持的**最高刷新率**上。
     *
     * 很多 ROM（尤其国内）对「没有主动声明的应用」默认按 60Hz 渲染 —— 同一个手机上别的
     * 应用更顺就是这个原因。两条路都走：
     *  - API 35+：View.setRequestedFrameRate（现代做法，把这个 View 所在窗口的目标帧率报给系统）；
     *  - 窗口属性 preferredRefreshRate / preferredDisplayModeId（老设备与部分 ROM 只认这个）。
     *
     * preferredDisplayModeId 会真的切显示模式，所以只在**分辨率相同**的模式之间用，
     * 免得顺带把分辨率也改了。
     */
    private fun applyHighRefreshRate() {
        val current = display ?: return
        val modes = current.supportedModes
        val maxRate = modes.maxOfOrNull { it.refreshRate } ?: return
        // setRequestedFrameRate 是 **API 35** 才加的（不是 31，写错会直接 NoSuchMethodError 崩掉）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.decorView.setRequestedFrameRate(maxRate)
        }
        val sameSize = modes.filter {
            it.physicalWidth == current.mode.physicalWidth &&
                it.physicalHeight == current.mode.physicalHeight
        }
        val best = sameSize.maxByOrNull { it.refreshRate }
        window.attributes = window.attributes.apply {
            preferredRefreshRate = maxRate
            if (best != null && best.modeId != current.mode.modeId) preferredDisplayModeId = best.modeId
        }
        android.util.Log.i(
            "CourseTable",
            "刷新率：当前模式 " + current.mode.refreshRate + "Hz，屏幕最高 " + maxRate +
                "Hz，已请求 " + (best?.refreshRate ?: maxRate) + "Hz（模式 " + (best?.modeId ?: current.mode.modeId) + "）",
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyHighRefreshRate()
        consumeIncomingFile(intent)
        consumeOpenGrades(intent)
        // 新装的先看新手引导，看完再问（CourseTableApp 的 onRequestNotifications）；
        // 一打开就弹系统框、还没说用来干什么，容易被直接拒绝。
        val requestedPage = intent.getStringExtra(EXTRA_COURSE_PAGE)
        val coursePage = CampusPage.entries.firstOrNull { it.name == requestedPage }
        val chatOnly = coursePage != null || intent.getBooleanExtra(EXTRA_ONLINE_CHAT, false)
        if (!chatOnly && viewModel.data.value.settings.onboardingDone) maybeAskNotificationPermission()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    // A lightweight foreground timer; repository throttles actual network requests.
                    viewModel.management.onForeground(newSession = false)
                    delay(30_000)
                }
            }
        }

        setContent {
            val data by viewModel.data.collectAsState()
            val pending by incomingUri.collectAsState()
            val showGrades by openGrades.collectAsState()
            val dark = data.settings.darkMode ?: isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }

            CourseTableTheme(
                darkTheme = dark,
                dynamicColor = data.settings.dynamicColor,
                backgroundImage = data.settings.backgroundImage,
                courseSaturation = data.settings.courseSaturation,
            ) {
                CourseTableApp(
                    vm = viewModel,
                    chatOnly = chatOnly,
                    coursePage = coursePage,
                    incomingUri = pending,
                    onIncomingUriHandled = { incomingUri.value = null },
                    openGrades = showGrades,
                    onOpenGradesHandled = { openGrades.value = false },
                    onRequestNotifications = ::maybeAskNotificationPermission,
                )
                if (data.settings.onboardingDone) {
                    com.dshaness.coursetable.management.ManagementUpdatePrompt(viewModel.management)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        consumeIncomingFile(intent)
        consumeOpenGrades(intent)
    }

    override fun onDestroy() {
        // 取消当前页面发起的教务读取。
        viewModel.cancelJwRunner()
        super.onDestroy()
    }

    override fun onPause() {
        viewModel.setForeground(false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        viewModel.management.onForeground()
        // 早上那次没查成（没网 / 被系统杀）就在回到 App 时补查；查过了这里什么都不做。
        viewModel.setForeground(true)
        viewModel.maybeCheckAcademic()
        // 小米 / HyperOS 去掉了系统定时刷新，只在自己认为合适的时候刷。
        // 每次打开应用顺手刷一遍，保证桌面上看到的是最新课表。
        val app = application as? ScheduleApp ?: return
        app.container.scope.launch { refreshCourseWidgets(this@MainActivity) }
    }

    private fun consumeIncomingFile(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        if (intent?.type?.contains("pdf") == true || uri.toString().contains(".pdf", ignoreCase = true)) {
            incomingUri.value = uri
        }
    }

    private fun consumeOpenGrades(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_GRADES, false) != true) return
        intent.removeExtra(EXTRA_OPEN_GRADES)
        openGrades.value = true
    }

    private fun maybeAskNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        const val EXTRA_COURSE_PAGE = "campus_page"
        const val EXTRA_ONLINE_CHAT = "online_chat"
        /** 「教务有更新」通知点进来时带的标记。 */
        const val EXTRA_OPEN_GRADES = "open_grades"
    }
}
