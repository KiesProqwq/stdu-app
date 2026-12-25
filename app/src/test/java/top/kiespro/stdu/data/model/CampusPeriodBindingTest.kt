package top.kiespro.stdu.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CampusPeriodBindingTest {

    @Test
    fun longshanMapsToShift810AndBenbuMapsToStandard800() {
        assertEquals(PROFILE_SHIFT_810, defaultPeriodProfileIdForCampus(CAMPUS_LONGSHAN))
        assertEquals(PROFILE_STANDARD_800, defaultPeriodProfileIdForCampus(CAMPUS_BENBU))
        assertNull(defaultPeriodProfileIdForCampus(""))
        assertNull(defaultPeriodProfileIdForCampus("unknown"))
    }

    @Test
    fun everyCampusMapsToAnExistingBuiltinProfile() {
        val builtins = builtinPeriodProfiles().associateBy { it.id }
        for (campus in STDU_CAMPUSES) {
            val profileId = defaultPeriodProfileIdForCampus(campus.id)
            assertNotNull("Campus ${campus.id} must map to a period profile", profileId)
            assertNotNull("Profile $profileId must exist in builtins", builtins[profileId])
        }
    }
}
