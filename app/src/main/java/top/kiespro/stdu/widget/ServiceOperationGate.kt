package top.kiespro.stdu.widget

import kotlinx.coroutines.sync.Mutex

/** Every foreground entry point shares a non-queuing control gate. */
internal object ServiceOperationGate {
    val water = Mutex()
}
