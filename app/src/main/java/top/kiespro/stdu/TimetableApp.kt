package top.kiespro.stdu

import android.app.Application
import android.content.Context
import androidx.work.*
import kotlinx.coroutines.flow.MutableStateFlow
import top.kiespro.stdu.data.ScheduleRepository
import top.kiespro.stdu.data.StduAcademicClient
import top.kiespro.stdu.data.StduCardClient
import top.kiespro.stdu.data.StduLibraryClient
import top.kiespro.stdu.data.StduOutingClient
import top.kiespro.stdu.data.local.*
import top.kiespro.stdu.data.update.AppApkDownloader
import top.kiespro.stdu.data.xuexitong.XuexitongRepository
import java.time.Duration

/** 手工依赖容器（按需懒加载，避免冷启动及后台唤醒时构造无关模块） */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val settings by lazy { SettingsStore(appContext) }
    val cache by lazy { ScheduleCache(appContext) }
    val gradesCache by lazy { GradesCache(appContext) }
    val libraryStatsCache by lazy { LibraryStatsCache(appContext) }
    val campusCardStore by lazy { CampusCardStore(appContext) }
    val outingStore by lazy { OutingStore(appContext) }
    val longshanFoodCache by lazy { LongshanFoodCache(appContext) }
    val ektaStore by lazy { top.kiespro.stdu.data.ekta.EktaStore(appContext) }
    val changes by lazy { CourseChangeStore(appContext) }
    val notes by lazy { CourseNoteStore(appContext) }
    val academicClient by lazy { StduAcademicClient() }
    val libraryClient by lazy { StduLibraryClient(sharedClientProvider = academicClient::sessionClientFor) }
    val cardClient by lazy { StduCardClient(sharedClientProvider = academicClient::sessionClientFor) }
    val outingClient by lazy { StduOutingClient(sharedClientProvider = academicClient::sessionClientFor) }
    val longshanFoodApi by lazy { top.kiespro.stdu.data.food.LongshanFoodApi() }
    val ektaApi by lazy { top.kiespro.stdu.data.ekta.EktaApi() }
    val repository by lazy { ScheduleRepository(appContext, settings, cache, changes, academicClient) }
    val xuexitong by lazy { XuexitongRepository(appContext) }
    val apkDownloader by lazy { AppApkDownloader(appContext) }
    val communityApi by lazy { top.kiespro.stdu.data.community.CommunityApi() }
    // 展示本进程内最近的后台同步结果，不改变原任务或持久化结构。
    val backgroundSyncError = MutableStateFlow<String?>(null)
}

class TimetableApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // 仅当存在本地笔记文件时才恢复提醒闹钟，避免冷启动白读 JSON 与调用 AlarmManager
        if (java.io.File(filesDir, "course_notes.json").exists()) {
            Thread { runCatching { top.kiespro.stdu.notify.NoteReminders.reschedule(this) } }.start()
        }
        if (java.io.File(applicationInfo.dataDir, "shared_prefs/ekta_account.xml").exists()) {
            Thread { runCatching { top.kiespro.stdu.notify.EktaReminders.reschedule(this) } }.start()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 深浅模式切换：玻璃底图按新配置重绘（进程存活时立即生效）
        top.kiespro.stdu.widget.WidgetUpdater.requestUpdateAll(this)
    }
}

/** 周期性后台同步：登录态有效时自动拉取最新课表并更新本地缓存 */
class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TimetableApp ?: return Result.failure()
        val container = app.container
        val s = runCatching { container.settings.first() }.getOrNull()
            ?: return Result.retry()
        if (!s.autoSync || s.account.isBlank() || s.passwordEnc.isBlank()) {
            return Result.success()
        }
        container.backgroundSyncError.value = null
        return when (val outcome = container.repository.sync()) {
            is ScheduleRepository.SyncOutcome.Success -> Result.success()
            is ScheduleRepository.SyncOutcome.Failure -> {
                container.backgroundSyncError.value = outcome.message
                if (runAttemptCount < 3) Result.retry() else Result.success()
            }
        }
    }
}

object SyncScheduler {
    const val WORK_NAME = "timetable_periodic_sync"
    const val PERIOD_HOURS = 6L

    fun ensure(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(Duration.ofHours(PERIOD_HOURS))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }
}
