package top.kiespro.stdu.ui.ekta

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.ekta.EktaCreditSummary
import top.kiespro.stdu.data.ekta.EktaMyActivity
import top.kiespro.stdu.data.ekta.EktaProfile
import top.kiespro.stdu.data.ekta.EktaRegistrationSummary
import top.kiespro.stdu.ui.misc.MiscPage

class EktaNavigationTest {
    @Test
    fun overviewIsDefaultAndCreditIsADetailPage() {
        assertEquals(listOf("总览", "找活动", "已报名", "申报"), EktaTab.entries.map { it.label })
        assertEquals(EktaTab.OVERVIEW, EktaUiState().selectedTab)
        assertEquals(MiscPage.EKTA, MiscPage.EKTA_CREDIT.parent)
    }

    @Test
    fun applicationsKeepSeparateLoadingIndicatorsForRecordsAndProjects() {
        val records = EktaUiState(selectedTab = EktaTab.REWARDS, rewardsLoading = true)
        assertTrue(records.activeTabBusy)
        val online = records.copy(rewardSubTab = EktaRewardSubTab.ONLINE_APPLY)
        assertFalse(online.activeTabBusy)
        assertTrue(online.copy(projectsLoading = true).activeTabBusy)
    }

    @Test
    fun overviewShortcutOpensTheFilterWithActionableRegistrations() {
        val pending = EktaMyActivity(1L, "审核中", applyStatus = 1, status = 5)
        val ongoing = EktaMyActivity(2L, "进行中", applyStatus = 2, status = 7)
        val cancelled = ongoing.copy(id = 3L, cancelStatus = 2)
        val summary = EktaRegistrationSummary.from(listOf(pending, cancelled))
        assertEquals(EktaRegistrationFilter.PENDING, summary.shortcutFilter)
        assertEquals(
            EktaRegistrationFilter.UNATTENDED,
            EktaRegistrationSummary.from(listOf(pending, ongoing)).shortcutFilter,
        )
        assertNull(EktaRegistrationSummary.from(listOf(cancelled)).shortcutFilter)
    }

    @Test
    fun ongoingAndUpcomingAreSubsetsOfUnattendedAndSearchHidesGlobalCounts() {
        val filters = EktaRegistrationFilter.entries
        assertEquals(listOf("未参加", "待审核", "已结束", "全部"), filters.filter { it.parent == null }.map { it.label })
        val children = filters.filter { it.parent == EktaRegistrationFilter.UNATTENDED }
        val counts = EktaRegistrationSummary(unattendedCount = 3, ongoingCount = 1, upcomingCount = 2)
        assertEquals(listOf("进行中 1", "待开始 2"), children.map { it.displayLabel(counts) })
        assertEquals(listOf("进行中", "待开始"), children.map { it.displayLabel(null) })
    }

    @Test
    fun overviewAndCreditDetailUseTheSameLatestScore() {
        val profile = EktaProfile(credit = 96.0, faithUpdateTime = 2L)
        val state = EktaUiState(profile = profile)
        assertEquals(96.0, state.creditScore)
        val older = state.copy(creditSummary = EktaCreditSummary(credit = 80.0, faithUpdateTime = 1L))
        assertEquals(96.0, older.currentCreditSummary?.credit)
        assertEquals(older.creditScore, older.currentCreditSummary?.credit)
        val newer = state.copy(creditSummary = EktaCreditSummary(credit = 100.0, faithUpdateTime = 3L))
        assertEquals(100.0, newer.creditScore)
    }
}
