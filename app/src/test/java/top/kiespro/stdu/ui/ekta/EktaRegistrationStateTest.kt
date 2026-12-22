package top.kiespro.stdu.ui.ekta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.ekta.EktaMyActivity
import top.kiespro.stdu.data.ekta.EktaPage

class EktaRegistrationStateTest {
    private val first = EktaMyActivity(1L, "志愿服务", applyStatus = 1)
    private val second = EktaMyActivity(2L, "志愿者培训", applyStatus = 2)

    @Test
    fun appendingKeepsOrderUpdatesDuplicatesAndUsesServerPagination() {
        val initial = EktaRegistrationState(search = "志愿", loading = true)
            .withPage(EktaPage(4, 1, 2, listOf(first, second)))
        assertEquals(2, initial.nextPage)
        val updated = first.copy(applyStatus = 2)
        val third = EktaMyActivity(3L, "志愿者交流会")
        val result = initial.copy(appending = true, loading = true)
            .withPage(EktaPage(4, 2, 2, listOf(updated, third)))
        assertEquals(listOf(updated, second, third), result.items)
        assertEquals("志愿", result.search)
        assertNull(result.nextPage)
        assertFalse(result.loading)
        assertFalse(result.appending)
    }

    @Test
    fun refreshReplacesRecordsAndKeepsReminderCacheSeparate() {
        val state = EktaUiState(
            selectedTab = EktaTab.ACTIVITIES,
            activitySubTab = EktaActivitySubTab.REGISTRATIONS,
            myActivities = listOf(second),
            registrations = EktaRegistrationState(items = listOf(first, second), loading = true),
        )
        assertTrue(state.activeTabBusy)
        val result = state.copy(registrations = state.registrations.withPage(EktaPage(0, 1, 30, emptyList())))
        assertFalse(result.activeTabBusy)
        assertTrue(result.registrations.items.isEmpty())
        assertNull(result.registrations.nextPage)
        assertEquals(listOf(second), result.myActivities)
        assertFalse(state.copy(activitySubTab = EktaActivitySubTab.EXPLORE).activeTabBusy)
    }
}
