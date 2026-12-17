package top.kiespro.stdu.data.model

const val CAMPUS_LONGSHAN = "2"
const val CAMPUS_BENBU = "1"

data class CampusOption(val id: String, val name: String, val shortName: String = name)

val STDU_CAMPUSES = listOf(
    CampusOption(CAMPUS_LONGSHAN, "龙山校区", "龙山校区"),
    CampusOption(CAMPUS_BENBU, "石家庄铁道大学本部校区", "本部校区"),
)

fun campusById(id: String): CampusOption =
    STDU_CAMPUSES.firstOrNull { it.id == id } ?: STDU_CAMPUSES.first()
