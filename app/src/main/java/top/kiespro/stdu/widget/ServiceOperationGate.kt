package top.kiespro.stdu.widget

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * Non-queuing mutual-exclusion gate.
 *
 * Acquires the underlying [Mutex] strictly inside the same coroutine frame that owns
 * `try / finally { unlock() }`, preventing permanent deadlock if a coroutine scope is
 * cancelled before dispatch.
 */
internal class OperationGate(private val mutex: Mutex = Mutex()) {
    val isLocked: Boolean
        get() = mutex.isLocked

    /**
     * Runs [block] exclusively without queuing.
     * Returns `true` if the gate was acquired and [block] ran, or `false` if already busy.
     * Always releases the lock in `finally`, including on exceptions and [CancellationException].
     */
    suspend fun tryRun(block: suspend () -> Unit): Boolean {
        currentCoroutineContext().ensureActive()
        if (!mutex.tryLock()) return false
        try {
            block()
        } finally {
            mutex.unlock()
        }
        return true
    }
}

internal data class WidgetUnlockResult(
    val message: String,
    val error: Boolean,
)

internal data class WidgetUnlockState(
    val running: Boolean,
    val message: String? = null,
    val error: Boolean = false,
)

/**
 * Application-scoped coordinator for desktop widget water unlock requests.
 *
 * Decouples the unlock call, widget status reset, and [OperationGate] release from the
 * ephemeral `ServiceWidgetActivity` lifecycle so dismissing/finishing the Activity mid-request
 * cannot abort unlock cleanup or leave the widget stuck on "正在解锁饮水机…".
 */
internal class WidgetUnlockCoordinator(
    private val gate: OperationGate,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private val states = HashMap<Int, MutableStateFlow<WidgetUnlockState>>()

    fun stateOf(widgetId: Int): StateFlow<WidgetUnlockState>? =
        synchronized(lock) { states[widgetId]?.asStateFlow() }

    fun start(
        widgetId: Int,
        pendingStatus: String = "正在解锁饮水机…",
        busyMessage: String = "饮水操作正在进行，请稍后再试",
        cancelledMessage: String = "操作已取消",
        writeStatus: (String) -> Unit,
        refreshWidget: () -> Unit,
        execute: suspend () -> WidgetUnlockResult,
    ): StateFlow<WidgetUnlockState> {
        val stateFlow: MutableStateFlow<WidgetUnlockState>
        synchronized(lock) {
            val existing = states[widgetId]
            if (existing != null && existing.value.running) {
                return existing.asStateFlow()
            }
            if (!scope.isActive) {
                return MutableStateFlow(
                    WidgetUnlockState(running = false, message = cancelledMessage, error = true),
                ).asStateFlow()
            }
            stateFlow = MutableStateFlow(WidgetUnlockState(running = true))
            states[widgetId] = stateFlow
        }

        val job = scope.launch {
            var acquired = false
            var terminalOutcome: WidgetUnlockResult? = null
            try {
                acquired = gate.tryRun {
                    var pendingWritten = false
                    try {
                        writeStatus(pendingStatus)
                        pendingWritten = true
                        try {
                            refreshWidget()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                        terminalOutcome = execute()
                    } catch (e: CancellationException) {
                        terminalOutcome = WidgetUnlockResult(cancelledMessage, error = true)
                        throw e
                    } catch (e: Exception) {
                        terminalOutcome = WidgetUnlockResult(e.message ?: "网络连接失败，请重试", error = true)
                    } finally {
                        val terminal = terminalOutcome ?: WidgetUnlockResult("操作已中断，请重试", error = true)
                        terminalOutcome = terminal
                        withContext(NonCancellable) {
                            if (pendingWritten) {
                                try {
                                    writeStatus(terminal.message)
                                } catch (_: Exception) {
                                }
                            }
                            runCatching { refreshWidget() }
                        }
                    }
                }
                if (acquired) {
                    val terminal = terminalOutcome ?: WidgetUnlockResult("操作已中断，请重试", error = true)
                    stateFlow.value = WidgetUnlockState(
                        running = false,
                        message = terminal.message,
                        error = terminal.error,
                    )
                } else {
                    stateFlow.value = WidgetUnlockState(
                        running = false,
                        message = busyMessage,
                        error = true,
                    )
                }
            } catch (e: CancellationException) {
                if (stateFlow.value.running) {
                    val terminal = terminalOutcome ?: WidgetUnlockResult(cancelledMessage, error = true)
                    stateFlow.value = WidgetUnlockState(
                        running = false,
                        message = terminal.message,
                        error = terminal.error,
                    )
                }
                throw e
            }
        }
        job.invokeOnCompletion { cause ->
            if (stateFlow.value.running) {
                stateFlow.value = WidgetUnlockState(
                    running = false,
                    message = if (cause is CancellationException) cancelledMessage else "操作已中断，请重试",
                    error = true,
                )
            }
        }
        return stateFlow.asStateFlow()
    }
}

/** Every foreground entry point shares a non-queuing control gate. */
internal object ServiceOperationGate {
    val water = OperationGate()
}
