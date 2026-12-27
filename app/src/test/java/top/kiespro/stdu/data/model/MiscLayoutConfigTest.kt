package top.kiespro.stdu.data.model

import org.junit.Assert.*
import org.junit.Test

class MiscLayoutConfigTest {

    @Test fun benbuHidesLongshanOnlyEntriesAndEmptySectionsByDefault() {
        val groups = MiscLayoutPolicy.groupedVisibleEntries(emptyList(), emptyList(), CAMPUS_BENBU, emptyMap())
        assertEquals(
            listOf(
                MiscEntrySection.ACADEMIC,
                MiscEntrySection.CAMPUS_LIFE,
                MiscEntrySection.LIBRARY,
                MiscEntrySection.CAMPUS_CARD,
            ),
            groups.map { it.first },
        )
        val visible = groups.flatMap { it.second }
        assertTrue(MiscEntryId.CAMPUS_NET in visible)
        assertFalse(MiscEntryId.OUTING in visible)
        assertFalse(MiscEntryId.FOOD_WHEEL in visible)
        assertTrue(MiscEntryId.CAMPUS_MAP in visible)
        assertTrue(MiscEntryId.GYM_BOOKING in visible)
        assertEquals(11, MiscLayoutPolicy.visibleEntryCount(CAMPUS_BENBU, emptyMap()))
    }

    @Test fun longshanShowsAllSectionsAndEntriesExceptBenbuOnlyByDefault() {
        val groups = MiscLayoutPolicy.groupedVisibleEntries(emptyList(), emptyList(), CAMPUS_LONGSHAN, emptyMap())
        assertEquals(MiscEntrySection.defaultOrder, groups.map { it.first })
        val visible = groups.flatMap { it.second }
        assertFalse(MiscEntryId.GYM_BOOKING in visible)
        assertEquals(MiscEntryId.defaultOrder.filterNot { it.benbuOnly }, visible)
        assertEquals(12, MiscLayoutPolicy.visibleEntryCount(CAMPUS_LONGSHAN, emptyMap()))
        // 龙山编辑页同样隐藏仅校本部服务，即使覆写为 true 也不生效
        val editorEntries = MiscLayoutPolicy.groupedEntriesForCampus(emptyList(), emptyList(), CAMPUS_LONGSHAN)
            .flatMap { it.second }
        assertFalse(MiscEntryId.GYM_BOOKING in editorEntries)
        assertFalse(MiscLayoutPolicy.isVisible(MiscEntryId.GYM_BOOKING, CAMPUS_LONGSHAN, mapOf(MiscEntryId.GYM_BOOKING.id to true)))
    }

    @Test fun singleNewsEntryCanBeMovedOrHiddenUnderAcademic() {
        val order = listOf(MiscEntryId.JWC_INFO.id)
        val groups = MiscLayoutPolicy.groupedVisibleEntries(emptyList(), order, CAMPUS_BENBU, emptyMap()).toMap()
        assertEquals(MiscEntryId.JWC_INFO, groups.getValue(MiscEntrySection.ACADEMIC).first())
        val hidden = mapOf(MiscEntryId.JWC_INFO.id to false)
        assertFalse(MiscLayoutPolicy.groupedVisibleEntries(emptyList(), order, CAMPUS_LONGSHAN, hidden)
            .any { MiscEntryId.JWC_INFO in it.second })
    }

    @Test fun benbuCanManuallyEnableLongshanOnlyEntryAndToggleBack() {
        val enabled = MiscLayoutPolicy.toggleVisibility(
            entry = MiscEntryId.FOOD_WHEEL,
            visible = true,
            campusId = CAMPUS_BENBU,
            current = emptyMap(),
        )
        assertEquals(mapOf(MiscEntryId.FOOD_WHEEL.id to true), enabled)
        val groups = MiscLayoutPolicy.groupedVisibleEntries(emptyList(), emptyList(), CAMPUS_BENBU, enabled)
        assertTrue(
            groups.any {
                it.first == MiscEntrySection.CAMPUS_LIFE &&
                    it.second == listOf(
                        MiscEntryId.CAMPUS_NET,
                        MiscEntryId.CAMPUS_MAP,
                        MiscEntryId.GYM_BOOKING,
                        MiscEntryId.FOOD_WHEEL,
                    )
            },
        )
        assertTrue(MiscLayoutPolicy.hasCustomization(emptyList(), emptyList(), enabled))

        val restored = MiscLayoutPolicy.toggleVisibility(
            entry = MiscEntryId.FOOD_WHEEL,
            visible = false,
            campusId = CAMPUS_BENBU,
            current = enabled,
        )
        assertTrue(restored.isEmpty())
        assertFalse(MiscLayoutPolicy.hasCustomization(emptyList(), emptyList(), restored))
    }

    @Test fun switchingCampusPreservesExplicitOverrideAndAppliesDefaultToUntouched() {
        val overrides = MiscLayoutPolicy.toggleVisibility(
            entry = MiscEntryId.LIBRARY,
            visible = false,
            campusId = CAMPUS_LONGSHAN,
            current = emptyMap(),
        )
        assertFalse(MiscLayoutPolicy.isVisible(MiscEntryId.LIBRARY, CAMPUS_BENBU, overrides))
        assertFalse(MiscLayoutPolicy.isVisible(MiscEntryId.OUTING, CAMPUS_BENBU, overrides))
        assertTrue(MiscLayoutPolicy.isVisible(MiscEntryId.OUTING, CAMPUS_LONGSHAN, overrides))
    }

    @Test fun sectionReorderingPreservesAllSectionsAndKeepsCategoriesIntact() {
        val cardIndex = MiscEntrySection.defaultOrder.indexOf(MiscEntrySection.CAMPUS_CARD)
        val movedSections = MiscLayoutPolicy.moveItem(MiscEntrySection.defaultOrder, cardIndex, 0)
        val encoded = MiscLayoutPolicy.encodeSectionOrder(movedSections)
        assertTrue(MiscLayoutPolicy.hasCustomSectionOrder(encoded))
        assertEquals(MiscEntrySection.CAMPUS_CARD, movedSections.first())

        val groups = MiscLayoutPolicy.groupedVisibleEntries(encoded, emptyList(), CAMPUS_LONGSHAN, emptyMap())
        assertEquals(MiscEntrySection.CAMPUS_CARD, groups.first().first)
        assertEquals(listOf(MiscEntryId.CAMPUS_CARD, MiscEntryId.IDENTITY_QR), groups.first().second)
        assertEquals(MiscEntrySection.entries.size, groups.size)

        val restored = MiscLayoutPolicy.moveItem(movedSections, 0, cardIndex)
        assertEquals(emptyList<String>(), MiscLayoutPolicy.encodeSectionOrder(restored))
    }

    @Test fun subEntryReorderingStaysStrictlyWithinItsSection() {
        val academicMoved = MiscLayoutPolicy.moveItem(
            MiscLayoutPolicy.defaultEntriesInSection(MiscEntrySection.ACADEMIC),
            3,
            0,
        )
        val cardMoved = MiscLayoutPolicy.moveItem(
            MiscLayoutPolicy.defaultEntriesInSection(MiscEntrySection.CAMPUS_CARD),
            1,
            0,
        )
        val encoded = MiscLayoutPolicy.encodeEntryOrder(
            mapOf(
                MiscEntrySection.ACADEMIC to academicMoved,
                MiscEntrySection.CAMPUS_CARD to cardMoved,
            ),
        )
        assertTrue(MiscLayoutPolicy.hasCustomEntryOrder(encoded))
        val groups = MiscLayoutPolicy.groupedEntries(emptyList(), encoded).toMap()
        assertEquals(
            listOf(MiscEntryId.EKTA, MiscEntryId.EMPTY_CLASSROOM, MiscEntryId.GRADES, MiscEntryId.EXAMS, MiscEntryId.JWC_INFO),
            groups[MiscEntrySection.ACADEMIC],
        )
        assertEquals(
            listOf(MiscEntryId.IDENTITY_QR, MiscEntryId.CAMPUS_CARD),
            groups[MiscEntrySection.CAMPUS_CARD],
        )
        assertEquals(listOf(MiscEntryId.LIBRARY), groups[MiscEntrySection.LIBRARY])
    }

    @Test fun unknownAndDuplicateIdsNormalizeSafely() {
        val sections = MiscLayoutPolicy.orderedSections(listOf("unknown", "campus_card", "campus_card"))
        assertEquals(MiscEntrySection.entries.size, sections.size)
        assertEquals(MiscEntrySection.CAMPUS_CARD, sections.first())

        val academic = MiscLayoutPolicy.orderedEntriesInSection(
            MiscEntrySection.ACADEMIC,
            listOf("unknown", MiscEntryId.CAMPUS_CARD.id, MiscEntryId.EXAMS.id, MiscEntryId.EXAMS.id),
        )
        assertEquals(
            listOf(MiscEntryId.EXAMS, MiscEntryId.EMPTY_CLASSROOM, MiscEntryId.GRADES, MiscEntryId.EKTA, MiscEntryId.JWC_INFO),
            academic,
        )
    }
}
