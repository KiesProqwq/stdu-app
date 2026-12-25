package top.kiespro.stdu.data.model

const val CAMPUS_LONGSHAN = "2"
const val CAMPUS_BENBU = "1"

data class CampusOption(
    val id: String,
    val name: String,
    val shortName: String = name,
    val latitude: Double = 37.8805,
    val longitude: Double = 114.3690,
)

val STDU_CAMPUSES = listOf(
    CampusOption(
        id = CAMPUS_LONGSHAN,
        name = "龙山校区",
        shortName = "龙山校区",
        latitude = 37.8805,
        longitude = 114.3690,
    ),
    CampusOption(
        id = CAMPUS_BENBU,
        name = "石家庄铁道大学本部校区",
        shortName = "本部校区",
        latitude = 38.0780,
        longitude = 114.5130,
    ),
)

fun campusById(id: String): CampusOption =
    STDU_CAMPUSES.firstOrNull { it.id == id } ?: STDU_CAMPUSES.first()

/** 校区与默认作息方案的单向绑定：切换校区时同步切换对应作息方案，修改作息方案不反写校区。 */
fun defaultPeriodProfileIdForCampus(campusId: String): String? = when (campusId) {
    CAMPUS_LONGSHAN -> PROFILE_SHIFT_810
    CAMPUS_BENBU -> PROFILE_STANDARD_800
    else -> null
}
