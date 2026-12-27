package top.kiespro.stdu.widget

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class ServiceOperationGateTest {

    @Test
    fun tryRun_releasesLockOnSuccessAndRejectsConcurrentCallerWithoutQueuing() = runBlocking {
        val gate = OperationGate()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val executed = AtomicInteger(0)

        val first = launch(Dispatchers.Default) {
            val acquired = gate.tryRun {
                assertTrue(gate.isLocked)
                executed.incrementAndGet()
                entered.complete(Unit)
                release.await()
            }
            assertTrue(acquired)
        }

        withTimeout(2_000) { entered.await() }
        assertTrue(gate.isLocked)

        val secondAcquired = gate.tryRun { executed.incrementAndGet() }
        assertFalse(secondAcquired)
        assertEquals(1, executed.get())

        release.complete(Unit)
        withTimeout(2_000) { first.join() }
        assertFalse(gate.isLocked)

        val thirdAcquired = gate.tryRun { executed.incrementAndGet() }
        assertTrue(thirdAcquired)
        assertEquals(2, executed.get())
        assertFalse(gate.isLocked)
    }

    @Test
    fun tryRun_releasesLockOnExceptionAndRethrows() = runBlocking {
        val gate = OperationGate()
        var caught: IOException? = null
        try {
            gate.tryRun {
                assertTrue(gate.isLocked)
                throw IOException("network error")
            }
        } catch (e: IOException) {
            caught = e
        }
        assertEquals("network error", caught?.message)
        assertFalse(gate.isLocked)
        assertTrue(gate.tryRun { })
    }

    @Test
    fun tryRun_releasesLockOnCancellationAndRethrowsCancellationException() = runBlocking {
        val gate = OperationGate()
        val entered = CompletableDeferred<Unit>()
        var rethrownCancellation = false

        val job = launch(Dispatchers.Default) {
            try {
                gate.tryRun {
                    entered.complete(Unit)
                    CompletableDeferred<Unit>().await()
                }
            } catch (e: CancellationException) {
                rethrownCancellation = true
                throw e
            }
        }

        withTimeout(2_000) { entered.await() }
        assertTrue(gate.isLocked)

        job.cancel()
        withTimeout(2_000) { job.join() }

        assertTrue(rethrownCancellation)
        assertFalse(gate.isLocked)
        assertTrue(gate.tryRun { })
    }

    @Test
    fun tryRun_cancelledScopeNeverLeaksLock() = runBlocking {
        val gate = OperationGate()
        val cancelledScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        cancelledScope.cancel()

        val job = cancelledScope.launch {
            gate.tryRun {
                throw AssertionError("block must not run on cancelled scope")
            }
        }
        job.join()

        assertFalse(gate.isLocked)
        assertTrue(gate.tryRun { })
    }

    @Test
    fun coordinator_completesAndUpdatesWidgetAfterActivityStopsCollecting() = runBlocking {
        val gate = OperationGate()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WidgetUnlockCoordinator(gate, appScope)
        val events = Collections.synchronizedList(mutableListOf<String>())
        val started = CompletableDeferred<Unit>()
        val finishUnlock = CompletableDeferred<Unit>()

        try {
            val flow = coordinator.start(
                widgetId = 42,
                writeStatus = { s -> events.add("status:$s") },
                refreshWidget = { events.add("refresh") },
                execute = {
                    started.complete(Unit)
                    finishUnlock.await()
                    WidgetUnlockResult(message = "「教学楼一层」已解锁", error = false)
                },
            )

            // Simulate ServiceWidgetActivity collecting and then finishing mid-request.
            val activityCollector = launch {
                flow.first { it.running }
                CompletableDeferred<Unit>().await()
            }
            withTimeout(2_000) { started.await() }
            activityCollector.cancel()
            activityCollector.join()

            // Unlock still runs in app scope after Activity dismissal.
            assertTrue(gate.isLocked)
            finishUnlock.complete(Unit)

            val terminal = withTimeout(2_000) { flow.first { !it.running } }
            assertEquals("「教学楼一层」已解锁", terminal.message)
            assertFalse(terminal.error)
            assertFalse(gate.isLocked)
            assertEquals(
                listOf(
                    "status:正在解锁饮水机…",
                    "refresh",
                    "status:「教学楼一层」已解锁",
                    "refresh",
                ),
                events,
            )
            assertEquals(terminal, coordinator.stateOf(42)?.value)
        } finally {
            appScope.cancel()
        }
    }

    @Test
    fun coordinator_resetsPendingStatusAndReleasesLockWhenAppScopeCancelled() = runBlocking {
        val gate = OperationGate()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WidgetUnlockCoordinator(gate, appScope)
        val statuses = Collections.synchronizedList(mutableListOf<String>())
        val refreshes = AtomicInteger(0)
        val started = CompletableDeferred<Unit>()

        val flow = coordinator.start(
            widgetId = 7,
            writeStatus = { statuses.add(it) },
            refreshWidget = { refreshes.incrementAndGet() },
            execute = {
                started.complete(Unit)
                CompletableDeferred<Unit>().await()
                WidgetUnlockResult("unreachable", error = false)
            },
        )

        withTimeout(2_000) { started.await() }
        assertTrue(gate.isLocked)

        appScope.cancel()

        val terminal = withTimeout(2_000) { flow.first { !it.running } }
        assertEquals("操作已取消", terminal.message)
        assertTrue(terminal.error)
        assertFalse(gate.isLocked)
        assertEquals(listOf("正在解锁饮水机…", "操作已取消"), statuses)
        assertEquals(2, refreshes.get())
    }

    @Test
    fun coordinator_deduplicatesSameWidgetAndRejectsBusyWithoutOverwritingStatus() = runBlocking {
        val gate = OperationGate()
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = WidgetUnlockCoordinator(gate, appScope)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runCount = AtomicInteger(0)
        val widget2Statuses = Collections.synchronizedList(mutableListOf<String>())

        try {
            val flow1 = coordinator.start(
                widgetId = 1,
                writeStatus = { },
                refreshWidget = { },
                execute = {
                    runCount.incrementAndGet()
                    started.complete(Unit)
                    release.await()
                    WidgetUnlockResult("完成", error = false)
                },
            )
            withTimeout(2_000) { started.await() }

            // Same widget re-entering while active attaches to the existing flow.
            val flow1Again = coordinator.start(
                widgetId = 1,
                writeStatus = { throw AssertionError("must not re-write pending status") },
                refreshWidget = { throw AssertionError("must not duplicate refresh") },
                execute = { throw AssertionError("must not duplicate execute") },
            )
            assertEquals(flow1.value, flow1Again.value)
            assertEquals(1, runCount.get())

            // Different widget gets busy without clobbering its own status or releasing widget 1's lock.
            val flow2 = coordinator.start(
                widgetId = 2,
                writeStatus = { widget2Statuses.add(it) },
                refreshWidget = { },
                execute = { throw AssertionError("must not run while gate is locked") },
            )
            val result2 = withTimeout(2_000) { flow2.first { !it.running } }
            assertEquals("饮水操作正在进行，请稍后再试", result2.message)
            assertTrue(result2.error)
            assertTrue(widget2Statuses.isEmpty())
            assertTrue(gate.isLocked)

            release.complete(Unit)
            val result1 = withTimeout(2_000) { flow1.first { !it.running } }
            assertEquals("完成", result1.message)
            assertFalse(result1.error)
            assertFalse(gate.isLocked)
            assertSame(result1, coordinator.stateOf(1)?.value)
        } finally {
            appScope.cancel()
        }
    }

    @Test
    fun coordinator_preCancelledScopeReturnsImmediatelyWithoutLockLeak() = runBlocking {
        val gate = OperationGate()
        val cancelledScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        cancelledScope.cancel()
        val coordinator = WidgetUnlockCoordinator(gate, cancelledScope)
        val statuses = mutableListOf<String>()

        val flow = coordinator.start(
            widgetId = 99,
            writeStatus = { statuses.add(it) },
            refreshWidget = { },
            execute = { throw AssertionError("must not run") },
        )

        assertFalse(flow.value.running)
        assertTrue(flow.value.error)
        assertEquals("操作已取消", flow.value.message)
        assertTrue(statuses.isEmpty())
        assertFalse(gate.isLocked)
    }
}
