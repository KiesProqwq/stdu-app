package top.kiespro.stdu.widget

import android.appwidget.AppWidgetManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import top.kiespro.stdu.TimetableApp
import top.kiespro.stdu.data.water.Life798WaterApi
import top.kiespro.stdu.data.water.WaterStore
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.InkGray
import top.kiespro.stdu.ui.theme.InkMid
import top.kiespro.stdu.ui.theme.TimetableTheme
import top.kiespro.stdu.ui.water.*
import top.kiespro.stdu.widget.service.ServiceWidgetBinding
import top.kiespro.stdu.widget.service.ServiceWidgetStore
import top.kiespro.stdu.widget.service.WidgetService

class ServiceWidgetActivity : ComponentActivity() {
    private val water: WaterViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val service = ServiceWidgetUpdater.service(this, id) ?: run { finish(); return }
        val binding = ServiceWidgetStore(this).binding(id)?.takeIf { it.service == service }
        enableEdgeToEdge()
        setContent {
            TimetableTheme {
                LifeTheme(ServiceKind.Drinking) {
                    var bind by rememberSaveable { mutableStateOf(intent.getBooleanExtra("bind", false) || binding == null) }
                    if (bind) WidgetBindingPage(id, water, ::finish)
                    else WidgetControlPage(id, binding!!, { bind = true }, ::finish)
                }
            }
        }
    }
}

@Composable
private fun WidgetBindingPage(id: Int, waterModel: WaterViewModel, close: () -> Unit) {
    val context = LocalContext.current
    val water = remember { WaterStore(context) }
    val widget = remember { ServiceWidgetStore(context) }
    var revision by remember { mutableIntStateOf(0) }
    var showService by rememberSaveable { mutableStateOf(false) }
    var selectedDevice by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    LifecycleResumeEffect(Unit) { revision++; onPauseOrDispose {} }
    LaunchedEffect(showService) { if (!showService) revision++ }

    if (showService) {
        BackHandler { showService = false }
        Column {
            TextButton(onClick = { showService = false }) { Text("返回组件绑定") }
            Box(Modifier.weight(1f)) { WaterScreen(waterModel) }
        }
        return
    }

    val waterOptions = remember(revision) { water.bindableWidgetDevices() }
    LifePage {
        DeviceManagementHeader("绑定喝水组件", close)
        Text("选择这个桌面组件使用的饮水机", color = InkMid, fontSize = 15.sp)
        if (waterOptions.isEmpty()) {
            LifeCard {
                Text("请先在喝水页面连接账户并添加常用饮水机", fontSize = 16.sp, color = InkDark)
                TextButton(onClick = { showService = true }) { Text("打开喝水页面") }
            }
        } else {
            LifeCard {
                Text("常用饮水机", fontWeight = FontWeight.SemiBold, color = InkDark)
                waterOptions.forEach { option ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(option.widgetDeviceId == selectedDevice, onClick = { selectedDevice = option.widgetDeviceId })
                        TextButton(onClick = { selectedDevice = option.widgetDeviceId }, modifier = Modifier.weight(1f)) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(option.displayName, fontSize = 15.sp, color = InkDark)
                                Text(option.widgetDeviceId.removePrefix("tmall:"), fontSize = 12.sp, color = InkGray)
                            }
                        }
                    }
                }
            }
            val chosen = waterOptions.firstOrNull { it.widgetDeviceId == selectedDevice }
            ServiceActionButton(
                "绑定到此组件",
                Icons.Outlined.Check,
                enabled = chosen != null,
                kind = ServiceKind.Drinking,
                onClick = {
                    runCatching {
                        val target = chosen ?: return@runCatching
                        widget.save(id, ServiceWidgetBinding(WidgetService.WATER, target.widgetDeviceId, target.accountKey))
                        ServiceWidgetUpdater.update(context, id)
                    }.onSuccess { close() }.onFailure { error = it.message ?: "绑定失败，请重试" }
                },
            )
            TextButton(onClick = { showService = true }) { Text("账户与设备设置") }
        }
        ServiceMessage(error, true)
    }
}

@Composable
private fun WidgetControlPage(
    id: Int,
    binding: ServiceWidgetBinding,
    rebind: () -> Unit,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as TimetableApp }
    val coordinator = remember(app) { app.container.waterWidgetCoordinator }
    var launched by rememberSaveable { mutableStateOf(false) }
    var opFlow by remember(id) { mutableStateOf(if (launched) coordinator.stateOf(id) else null) }
    val fallbackFlow = remember(launched) {
        MutableStateFlow(
            if (launched) WidgetUnlockState(running = false, message = "操作已中断，请返回桌面确认状态", error = true)
            else WidgetUnlockState(running = true),
        )
    }

    LaunchedEffect(id) {
        if (!launched) {
            opFlow = coordinator.start(
                widgetId = id,
                writeStatus = { status -> ServiceWidgetStore(app).status(id, status) },
                refreshWidget = { ServiceWidgetUpdater.updateAll(app) },
                execute = {
                    val outcome = WaterViewModel.executeStoredDeviceUnlock(
                        store = WaterStore(app),
                        api798 = Life798WaterApi(),
                        account = binding.accountPhone,
                        widgetDeviceId = binding.deviceId,
                    )
                    WidgetUnlockResult(message = outcome.message, error = outcome.error)
                },
            )
            launched = true
        } else if (opFlow == null) {
            opFlow = coordinator.stateOf(id)
        }
    }

    val opState by (opFlow ?: fallbackFlow).collectAsStateWithLifecycle()
    val busy = opState.running
    val message = opState.message
    val error = opState.error

    LaunchedEffect(launched, busy, message, error) {
        if (launched && !busy && message != null && !error) {
            delay(900)
            close()
        }
    }

    val waterStore = remember { WaterStore(context) }
    val targetName = remember(binding) {
        waterStore.resolveWidgetTarget(binding.deviceId, binding.accountPhone)?.name
            ?: binding.deviceId.removePrefix("tmall:")
    }

    LifePage {
        LifeHeader("喝水", "桌面组件", Icons.Outlined.WaterDrop, ServiceKind.Drinking)
        LifeCard {
            Text(targetName, color = InkDark, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(20.dp))
            if (busy || !launched) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("正在确认设备状态…", color = InkMid, fontSize = 15.sp)
                }
            } else {
                ServiceMessage(message ?: "操作已中断，请返回桌面确认状态", error)
            }
            if (!busy) {
                TextButton(onClick = close) { Text("返回桌面") }
                TextButton(onClick = rebind) { Text("重新绑定组件") }
            }
        }
    }
}
