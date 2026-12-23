package com.dshaness.coursetable

import android.content.Context
import com.dshaness.coursetable.academic.AcademicWatchScheduler
import com.dshaness.coursetable.academic.AcademicWatcher
import com.dshaness.coursetable.assistant.HandbookClient
import com.dshaness.coursetable.assistant.HandbookSessionFile
import com.dshaness.coursetable.assistant.AndroidAssistantTools
import com.dshaness.coursetable.assistant.AssistantPermissionStore
import com.dshaness.coursetable.jw.JwProtocolClient
import com.dshaness.coursetable.jw.JwDataSync
import com.dshaness.coursetable.ranking.RankingRepository
import com.dshaness.coursetable.charging.ChargingRepository
import com.dshaness.coursetable.data.AndroidKeystoreSecretKey
import com.dshaness.coursetable.data.FileTextFileStore
import com.dshaness.coursetable.data.FriendStore
import com.dshaness.coursetable.data.JwCacheStore
import com.dshaness.coursetable.data.JwCredentialsStore
import com.dshaness.coursetable.data.OrgStore
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.parse.PdfTimetableReader
import com.dshaness.coursetable.reminder.ReminderScheduler
import com.dshaness.coursetable.widget.refreshCourseWidgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/** 应用数据文件的位置。小组件跑在独立进程，也要按同一份路径去读。 */
object AppFiles {
    const val TIMETABLE = "timetable.json"

    /**
     * 「我的」页从教务系统读到的数据。里面是**用户真实个人信息**，
     * 和账号密码一样放 noBackupFilesDir：**不参与云备份**，不会被备份/换机带走。
     */
    const val JW_CACHE = "jw_cache.json"

    /**
     * 「我的组织」：成员姓名 + 别人的课表。和 jw_cache 一样是**别人的个人信息**，
     * 放 noBackupFilesDir（不参与云备份），退出组织/删成员时整份重写。
     */
    const val ORGS = "orgs.json"

    /** 「好友课表」：同样是别人的姓名 + 课表，放 noBackupFilesDir，删好友时整份重写。 */
    const val FRIENDS = "friends.json"

    fun timetable(context: Context): File = File(context.filesDir, TIMETABLE)

    fun jwCache(context: Context): File = File(context.noBackupFilesDir, JW_CACHE)

    fun orgs(context: Context): File = File(context.noBackupFilesDir, ORGS)

    fun friends(context: Context): File = File(context.noBackupFilesDir, FRIENDS)
}

/**
 * 手写的依赖容器。项目只有一层依赖，用 Hilt 属于杀鸡用牛刀，
 * 还得多引一个注解处理器。
 */
class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val management = com.dshaness.coursetable.management.AppManagement(appContext, scope)

    val store = TimetableStore(FileTextFileStore(AppFiles.timetable(appContext)))

    /** 「我的」页的离线缓存（个人信息 / 成绩 / 考试 / 头像）。同样不参与备份。 */
    val jwCache = JwCacheStore(FileTextFileStore(AppFiles.jwCache(appContext)))

    /** 「我的组织」：完全离线，存在 noBackupFilesDir（不进云备份）。 */
    val orgStore = OrgStore(FileTextFileStore(AppFiles.orgs(appContext)))

    /** 「好友课表」：和组织共用同一张二维码，但单独存，互不牵连。 */
    val friendStore = FriendStore(FileTextFileStore(AppFiles.friends(appContext)))

    val pdfReader = PdfTimetableReader(appContext)

    val reminderScheduler = ReminderScheduler(appContext)
    private var lastTimetableOutputs: TimetableData? = null

    @Synchronized
    fun refreshTimetableOutputs(): Boolean {
        val latest = store.current
        if (lastTimetableOutputs == latest) return true
        val reminders = runCatching { reminderScheduler.reschedule(latest) }.isSuccess
        val widgets = runCatching { refreshCourseWidgets(appContext) }.isSuccess
        if (reminders && widgets) lastTimetableOutputs = latest
        return reminders && widgets
    }

    /**
     * 教务系统账号密码。**放在 noBackupFilesDir**：密钥在 Keystore（不参与备份），
     * 密文备份出去也解不开，索性不备份，少一处可能被云备份带走的敏感文件。
     */
    val jwCredentials = JwCredentialsStore(
        file = File(appContext.noBackupFilesDir, "jw_credentials.bin"),
        keyProvider = AndroidKeystoreSecretKey,
    )

    /**
     * 唯一教务 HTTP 会话，供登录、个人信息、成绩、考试与课表同步共用。
     * runner 协调读取，进度通过 StateFlow 在原生页面内联显示。
     */
    val jwClient = JwProtocolClient()
    val jwData = JwDataSync(jwClient, store, jwCache)
    val jwRunner = JwBackgroundRunner(this)

    /** 每天清晨查一次成绩/考试更新（闹钟 + 系统任务），打开 App 时补查。 */
    val academicScheduler = AcademicWatchScheduler(appContext)
    val academicWatcher = AcademicWatcher(appContext, this)
    val ranking = RankingRepository(FileTextFileStore(File(appContext.noBackupFilesDir, "ranking_cache.json")))

    /** 校园充电桩空闲查询：只读、只在内存，不需要任何登录凭据。 */
    val charging = ChargingRepository()

    val assistantPermissions by lazy {
        AssistantPermissionStore(FileTextFileStore(File(appContext.noBackupFilesDir, "assistant_permissions.json")))
    }
    val assistantTools by lazy { AndroidAssistantTools(this) }

    /** 仅进入助手页时初始化；会话不参与备份，也不和教务登录混用。 */
    val handbookClient by lazy {
        HandbookClient(
            HandbookSessionFile(File(appContext.noBackupFilesDir, "handbook_session.json")),
            BuildConfig.HANDBOOK_BASE_URL,
        )
    }
}
