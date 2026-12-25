package top.kiespro.stdu

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.ui.MainScaffold
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.adaptive.ProvideAdaptiveLayout
import top.kiespro.stdu.ui.login.FetchProgressScreen
import top.kiespro.stdu.ui.login.LoginScreen
import top.kiespro.stdu.ui.theme.SageBg
import top.kiespro.stdu.ui.theme.TimetableTheme
import top.kiespro.stdu.ui.welcome.WelcomeScreen
import top.kiespro.stdu.widget.WidgetClicks
import top.kiespro.stdu.widget.WidgetUpdater

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var lastWidgetResumeAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleWidgetIntent(intent)
        setContent {
            TimetableTheme {
                ProvideAdaptiveLayout {
                    AppRoot(viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastWidgetResumeAt == 0L || now - lastWidgetResumeAt >= 4_000L) {
            lastWidgetResumeAt = now
            // 打开 App 即回写桌面 Widget 与灵动岛实时状态（节流防冷启动与 bootstrap 重复刷新，异步执行不阻塞主线程）
            WidgetUpdater.requestUpdateAll(this)
            top.kiespro.stdu.widget.ServiceWidgetUpdater.requestUpdateAll(this)
            top.kiespro.stdu.notify.CourseLiveIsland.requestSync(this)
            if (java.io.File(applicationInfo.dataDir, "shared_prefs/ekta_account.xml").exists()) {
                top.kiespro.stdu.notify.EktaReminders.requestSyncIfLoggedIn(this)
            }
        }
    }

    /** 桌面 Widget / 学习通通知深链 */
    private fun handleWidgetIntent(intent: Intent?) {
        when (intent?.action) {
            WidgetClicks.ACTION_OPEN_COURSE -> {
                val key = intent.getStringExtra(WidgetClicks.EXTRA_COURSE_KEY)
                if (!key.isNullOrBlank()) viewModel.openCourseFromWidget(key)
            }
            top.kiespro.stdu.data.xuexitong.XuexitongNotifier.ACTION_OPEN_NOTICES ->
                viewModel.requestOpenNotices()
            top.kiespro.stdu.notify.NoteReminders.ACTION_OPEN_NOTES ->
                intent.getStringExtra(top.kiespro.stdu.notify.NoteReminders.EXTRA_COURSE)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { viewModel.openNotesForCourse(it) }
            top.kiespro.stdu.notify.EktaReminders.ACTION_OPEN_EKTA -> {
                top.kiespro.stdu.ui.misc.EktaDeepLink.pendingOpen = true
                viewModel.setTab(2)
            }
        }
    }
}

@Composable
private fun AppRoot(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when {
        !state.bootstrapped -> Box(
            Modifier.fillMaxSize().background(SageBg),
            contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator(color = top.kiespro.stdu.ui.theme.BrandGreen) }

        !state.settings.welcomeCompleted -> WelcomeScreen(viewModel)

        !state.loggedIn -> LoginScreen(viewModel)

        // 登录后的首次课表获取：进度页（含日志），获取完成才进入主界面
        state.firstFetchActive || state.firstFetchFailed -> FetchProgressScreen(
            logs = state.fetchLogs,
            failed = state.firstFetchFailed,
            onRetry = viewModel::retryFirstFetch,
            onSkip = viewModel::skipFirstFetch,
        )

        else -> MainScaffold(viewModel)
    }
}
