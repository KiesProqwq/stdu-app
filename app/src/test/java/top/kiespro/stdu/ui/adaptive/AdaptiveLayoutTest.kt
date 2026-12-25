package top.kiespro.stdu.ui.adaptive

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLayoutTest {

    @Test
    fun defaultMatchesStandardPhonePortrait() {
        val info = AdaptiveLayoutInfo.Default
        assertEquals(AdaptiveLayoutInfo.fromSize(411, 915), info)
        assertEquals(411, info.widthDp)
        assertEquals(915, info.heightDp)
        assertEquals(WindowWidthClass.Compact, info.widthClass)
        assertEquals(WindowHeightClass.Expanded, info.heightClass)
        assertFalse(info.isLandscape)
        assertFalse(info.useNavigationRail)
        assertFalse(info.useScheduleTwoPane)
        assertFalse(info.useMasterDetail)
        assertFalse(info.useTwoColumnCards)
        assertFalse(info.isCompactHeight)
        assertEquals(96.dp, info.bottomBarInset)
    }

    @Test
    fun phonePortraitKeepsBottomBarAndSinglePane() {
        val smallPhone = AdaptiveLayoutInfo.fromSize(360, 780)
        assertEquals(WindowWidthClass.Compact, smallPhone.widthClass)
        assertEquals(WindowHeightClass.Medium, smallPhone.heightClass)
        assertFalse(smallPhone.isLandscape)
        assertFalse(smallPhone.useNavigationRail)
        assertFalse(smallPhone.useScheduleTwoPane)
        assertFalse(smallPhone.useMasterDetail)
        assertFalse(smallPhone.useTwoColumnCards)
        assertFalse(smallPhone.isCompactHeight)
        assertEquals(96.dp, smallPhone.bottomBarInset)
    }

    @Test
    fun phoneLandscapeEnablesRailAndCompactHeight() {
        val landscape = AdaptiveLayoutInfo.fromSize(800, 390)
        assertEquals(WindowWidthClass.Medium, landscape.widthClass)
        assertEquals(WindowHeightClass.Compact, landscape.heightClass)
        assertTrue(landscape.isLandscape)
        assertTrue(landscape.useNavigationRail)
        assertTrue(landscape.useScheduleTwoPane)
        assertTrue(landscape.useMasterDetail)
        assertTrue(landscape.useTwoColumnCards)
        assertTrue(landscape.isCompactHeight)
        assertEquals(16.dp, landscape.bottomBarInset)

        val largePhoneLandscape = AdaptiveLayoutInfo.fromSize(915, 411)
        assertEquals(WindowWidthClass.Expanded, largePhoneLandscape.widthClass)
        assertEquals(WindowHeightClass.Compact, largePhoneLandscape.heightClass)
        assertTrue(largePhoneLandscape.isLandscape)
        assertTrue(largePhoneLandscape.useNavigationRail)
        assertTrue(largePhoneLandscape.isCompactHeight)
        assertEquals(16.dp, largePhoneLandscape.bottomBarInset)
    }

    @Test
    fun foldableUnfoldedEnablesRailAndScheduleTwoPane() {
        val foldable690 = AdaptiveLayoutInfo.fromSize(690, 840)
        assertEquals(WindowWidthClass.Medium, foldable690.widthClass)
        assertEquals(WindowHeightClass.Medium, foldable690.heightClass)
        assertFalse(foldable690.isLandscape)
        assertTrue(foldable690.useNavigationRail)
        assertTrue(foldable690.useScheduleTwoPane)
        assertFalse(foldable690.useMasterDetail)
        assertTrue(foldable690.useTwoColumnCards)
        assertFalse(foldable690.isCompactHeight)
        assertEquals(16.dp, foldable690.bottomBarInset)

        val wideFoldable = AdaptiveLayoutInfo.fromSize(760, 840)
        assertEquals(WindowWidthClass.Medium, wideFoldable.widthClass)
        assertTrue(wideFoldable.useNavigationRail)
        assertTrue(wideFoldable.useScheduleTwoPane)
        assertTrue(wideFoldable.useMasterDetail)
        assertTrue(wideFoldable.useTwoColumnCards)
        assertEquals(16.dp, wideFoldable.bottomBarInset)
    }

    @Test
    fun tabletPortraitAndLandscape() {
        val tabletPortrait = AdaptiveLayoutInfo.fromSize(800, 1280)
        assertEquals(WindowWidthClass.Medium, tabletPortrait.widthClass)
        assertEquals(WindowHeightClass.Expanded, tabletPortrait.heightClass)
        assertFalse(tabletPortrait.isLandscape)
        assertTrue(tabletPortrait.useNavigationRail)
        assertTrue(tabletPortrait.useScheduleTwoPane)
        assertTrue(tabletPortrait.useMasterDetail)
        assertTrue(tabletPortrait.useTwoColumnCards)
        assertFalse(tabletPortrait.isCompactHeight)
        assertEquals(16.dp, tabletPortrait.bottomBarInset)

        val tabletLandscape = AdaptiveLayoutInfo.fromSize(1280, 800)
        assertEquals(WindowWidthClass.Expanded, tabletLandscape.widthClass)
        assertEquals(WindowHeightClass.Medium, tabletLandscape.heightClass)
        assertTrue(tabletLandscape.isLandscape)
        assertTrue(tabletLandscape.useNavigationRail)
        assertTrue(tabletLandscape.useScheduleTwoPane)
        assertTrue(tabletLandscape.useMasterDetail)
        assertTrue(tabletLandscape.useTwoColumnCards)
        assertFalse(tabletLandscape.isCompactHeight)
        assertEquals(16.dp, tabletLandscape.bottomBarInset)
    }

    @Test
    fun splitScreenMultiWindow() {
        val narrowSplit = AdaptiveLayoutInfo.fromSize(340, 800)
        assertEquals(WindowWidthClass.Compact, narrowSplit.widthClass)
        assertFalse(narrowSplit.useNavigationRail)
        assertFalse(narrowSplit.useScheduleTwoPane)
        assertFalse(narrowSplit.useMasterDetail)
        assertFalse(narrowSplit.useTwoColumnCards)
        assertEquals(96.dp, narrowSplit.bottomBarInset)

        val shortSplit = AdaptiveLayoutInfo.fromSize(420, 450)
        assertEquals(WindowWidthClass.Compact, shortSplit.widthClass)
        assertEquals(WindowHeightClass.Compact, shortSplit.heightClass)
        assertFalse(shortSplit.isLandscape)
        assertFalse(shortSplit.useNavigationRail)
        assertTrue(shortSplit.isCompactHeight)
        assertEquals(96.dp, shortSplit.bottomBarInset)

        val mediumSplit = AdaptiveLayoutInfo.fromSize(640, 800)
        assertEquals(WindowWidthClass.Medium, mediumSplit.widthClass)
        assertTrue(mediumSplit.useNavigationRail)
        assertFalse(mediumSplit.useScheduleTwoPane)
        assertFalse(mediumSplit.useMasterDetail)
        assertFalse(mediumSplit.useTwoColumnCards)
        assertEquals(16.dp, mediumSplit.bottomBarInset)
    }

    @Test
    fun exactBreakpointBoundaries() {
        // Width 599 -> 600: Compact -> Medium, bottomBar -> navigationRail
        val w599 = AdaptiveLayoutInfo.fromSize(599, 800)
        val w600 = AdaptiveLayoutInfo.fromSize(600, 800)
        assertEquals(WindowWidthClass.Compact, w599.widthClass)
        assertFalse(w599.useNavigationRail)
        assertEquals(96.dp, w599.bottomBarInset)
        assertEquals(WindowWidthClass.Medium, w600.widthClass)
        assertTrue(w600.useNavigationRail)
        assertEquals(16.dp, w600.bottomBarInset)

        // Width 679 -> 680: two-pane schedule & two-column cards
        val w679 = AdaptiveLayoutInfo.fromSize(679, 800)
        val w680 = AdaptiveLayoutInfo.fromSize(680, 800)
        assertFalse(w679.useScheduleTwoPane)
        assertFalse(w679.useTwoColumnCards)
        assertTrue(w680.useScheduleTwoPane)
        assertTrue(w680.useTwoColumnCards)

        // Width 719 -> 720: master-detail
        assertFalse(AdaptiveLayoutInfo.fromSize(719, 800).useMasterDetail)
        assertTrue(AdaptiveLayoutInfo.fromSize(720, 800).useMasterDetail)

        // Width 839 -> 840: Medium -> Expanded
        assertEquals(WindowWidthClass.Medium, AdaptiveLayoutInfo.fromSize(839, 800).widthClass)
        assertEquals(WindowWidthClass.Expanded, AdaptiveLayoutInfo.fromSize(840, 800).widthClass)

        // Height 479 -> 480 -> 499 -> 500 -> 899 -> 900
        assertEquals(WindowHeightClass.Compact, AdaptiveLayoutInfo.fromSize(700, 479).heightClass)
        assertEquals(WindowHeightClass.Medium, AdaptiveLayoutInfo.fromSize(700, 480).heightClass)
        assertTrue(AdaptiveLayoutInfo.fromSize(700, 499).isCompactHeight)
        assertFalse(AdaptiveLayoutInfo.fromSize(700, 500).isCompactHeight)
        assertEquals(WindowHeightClass.Medium, AdaptiveLayoutInfo.fromSize(700, 899).heightClass)
        assertEquals(WindowHeightClass.Expanded, AdaptiveLayoutInfo.fromSize(700, 900).heightClass)

        // Square vs strictly wider landscape
        assertFalse(AdaptiveLayoutInfo.fromSize(700, 700).isLandscape)
        assertTrue(AdaptiveLayoutInfo.fromSize(701, 700).isLandscape)
    }

    @Test
    fun zeroAndNegativeSizesAreClampedSafely() {
        val zero = AdaptiveLayoutInfo.fromSize(0, 0)
        assertEquals(0, zero.widthDp)
        assertEquals(0, zero.heightDp)
        assertEquals(WindowWidthClass.Compact, zero.widthClass)
        assertEquals(WindowHeightClass.Compact, zero.heightClass)
        assertFalse(zero.isLandscape)
        assertFalse(zero.useNavigationRail)
        assertFalse(zero.useScheduleTwoPane)
        assertFalse(zero.useMasterDetail)
        assertFalse(zero.useTwoColumnCards)
        assertTrue(zero.isCompactHeight)
        assertEquals(96.dp, zero.bottomBarInset)

        assertEquals(zero, AdaptiveLayoutInfo.fromSize(-100, -50))

        val negativeWidth = AdaptiveLayoutInfo.fromSize(-40, 900)
        assertEquals(0, negativeWidth.widthDp)
        assertEquals(900, negativeWidth.heightDp)
        assertEquals(WindowWidthClass.Compact, negativeWidth.widthClass)
        assertEquals(WindowHeightClass.Expanded, negativeWidth.heightClass)
        assertFalse(negativeWidth.isLandscape)
        assertFalse(negativeWidth.useNavigationRail)
        assertFalse(negativeWidth.isCompactHeight)

        val negativeHeight = AdaptiveLayoutInfo.fromSize(700, -20)
        assertEquals(700, negativeHeight.widthDp)
        assertEquals(0, negativeHeight.heightDp)
        assertEquals(WindowWidthClass.Medium, negativeHeight.widthClass)
        assertEquals(WindowHeightClass.Compact, negativeHeight.heightClass)
        assertTrue(negativeHeight.isLandscape)
        assertTrue(negativeHeight.useNavigationRail)
        assertTrue(negativeHeight.useScheduleTwoPane)
        assertTrue(negativeHeight.isCompactHeight)
        assertEquals(16.dp, negativeHeight.bottomBarInset)
    }
}
