package top.kiespro.stdu.widget.service

import top.kiespro.stdu.widget.ServiceOperationGate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ServiceWidgetPolicyTest {
    @Test fun concurrentWaterEntriesAreRejectedInsteadOfQueued() = runBlocking {
        assertTrue(ServiceOperationGate.water.tryLock())
        try {
            assertFalse(ServiceOperationGate.water.tryLock())
        } finally {
            ServiceOperationGate.water.unlock()
        }
        assertTrue(ServiceOperationGate.water.tryLock())
        ServiceOperationGate.water.unlock()
    }
}
