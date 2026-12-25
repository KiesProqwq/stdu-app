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
        assertEquals(8, MiscLayoutPolicy.visibleEntryCount(CAMPUS_BENBU, emptyMap()))
    }

    @Test fun longshanShowsAllSectionsAndEntriesByDefault() {
        val groups = MiscLayoutPolicy.groupedVisibleEntries(emptyList(), emptyList(), CAMPUS_LONGSHAN, emptyMap())
        assertEquals(MiscEntrySection.defaultOrder, groups.map { it.first })
        assertEquals(MiscEntryId.defaultOrder, groups.flatMap { it.second })
        assertEquals(10, MiscLayoutPolicy.visibleEntryCount(CAMPUS_LONGSHAN, emptyMap()))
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
                    it.second == listOf(MiscEntryId.CAMPUS_NET, MiscEntryId.FOOD_WHEEL)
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
        val movedSections = MiscLayoutPolicy.moveItem(MiscEntrySection.defaultOrder, 4, 0)
        val encoded = MiscLayoutPolicy.encodeSectionOrder(movedSections)
        assertTrue(MiscLayoutPolicy.hasCustomSectionOrder(encoded))
        assertEquals(MiscEntrySection.CAMPUS_CARD, movedSections.first())

        val groups = MiscLayoutPolicy.groupedVisibleEntries(encoded, emptyList(), CAMPUS_LONGSHAN, emptyMap())
        assertEquals(MiscEntrySection.CAMPUS_CARD, groups.first().first)
        assertEquals(listOf(MiscEntryId.CAMPUS_CARD, MiscEntryId.IDENTITY_QR), groups.first().second)
        assertEquals(5, groups.size)

        val restored = MiscLayoutPolicy.moveItem(movedSections, 0, 4)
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
            listOf(MiscEntryId.EKTA, MiscEntryId.EMPTY_CLASSROOM, MiscEntryId.GRADES, MiscEntryId.EXAMS),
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
            listOf(MiscEntryId.EXAMS, MiscEntryId.EMPTY_CLASSROOM, MiscEntryId.GRADES, MiscEntryId.EKTA),
            academic,
        )
    }
}
