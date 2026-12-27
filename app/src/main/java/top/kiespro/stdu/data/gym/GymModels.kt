package top.kiespro.stdu.data.gym

import java.io.IOException

/** 校本部体育馆预约支持的项目（首版仅开放羽毛球与乒乓球）。 */
enum class GymSportType(
    val typeId: Int,
    val label: String,
    val hallName: String,
    val unitSuffix: String,
) {
    BADMINTON(typeId = 1, label = "羽毛球", hallName = "羽毛球室", unitSuffix = "号场"),
    TABLE_TENNIS(typeId = 2, label = "乒乓球", hallName = "乒乓球室", unitSuffix = "号台");

    companion object {
        fun fromTypeId(typeId: Int): GymSportType? = entries.firstOrNull { it.typeId == typeId }
    }
}

/** 开放规则与放号配置（对应 `GET /api/rules/opening`）。 */
data class GymOpeningRules(
    val bookingDays: Int = 3,
    val openTime: String = "07:00",
    val openStart: String = "08:00",
    val openEnd: String = "21:30",
    val season: String = "winter",
    val summerMonths: String = "5,6,7,8,9",
    val summerOpen: String = "08:00",
    val summerClose: String = "22:00",
    val winterOpen: String = "08:00",
    val winterClose: String = "21:30",
    val bookableDates: List<String> = emptyList(),
    val maxSlotsPerBooking: Int = 4,
    val maxPerWeek: Int = 3,
    val cancelBeforeHours: Int = 1,
    val banDays: Int = 15,
    val entryAdvanceMinutes: Int = 30,
)

/** 体育馆系统当前登录用户与身份信息（由 `/api/cas/login` 回调参数返回）。 */
data class GymUserProfile(
    val name: String = "",
    val username: String = "",
    val role: Int = 2,
    /** 1 = 学生, 2 = 教职工, 3 = 校外人员, 0 = 未知 */
    val identity: Int = 0,
    val unitName: String = "",
) {
    val isStudent: Boolean get() = identity == 1
    val isStaff: Boolean get() = identity == 2
}

/** 半小时时段底层状态枚举（对应 `availability.venues[].slots[].status`）。 */
enum class GymSlotStatus(val wire: String) {
    FREE("free"),
    BOOKED("booked"),
    LOCKED("locked"),
    PRIORITY("priority"),
    MINE("mine"),
    SHARED("shared"),
    OUTSIDE("outside"),
    DISABLED("disabled");

    companion object {
        private val byWire = entries.associateBy { it.wire }
        fun fromWire(raw: String): GymSlotStatus = byWire[raw.trim().lowercase()] ?: DISABLED
    }
}

data class GymSlot(
    val time: String,
    val status: GymSlotStatus,
)

data class GymVenue(
    val id: Int,
    val name: String,
    val number: Int?,
    /** 0 = 普通场, 1 = 教职工优先, 2 = 学生优先 */
    val isPriority: Int = 0,
    val slots: List<GymSlot> = emptyList(),
)

data class GymAvailability(
    val date: String,
    val sport: GymSportType,
    val openStart: String,
    val openEnd: String,
    val slots: List<String>,
    val venues: List<GymVenue>,
    val fetchedAtMillis: Long = System.currentTimeMillis(),
)

/** 随行人员模型（后端 `/api/companions/search` 返回单条记录，客户端仅用于精确匹配反推）。 */
data class GymCompanion(
    val id: Int,
    val username: String,
    val name: String,
    val identity: Int = 1,
    val unitName: String = "",
    val conflict: Boolean = false,
    val conflictVenue: String = "",
    val banned: Boolean = false,
    val quotaFull: Boolean = false,
)

/** 精确反推随行人员的结果（绝不向 UI 暴露模糊候选预览列表）。 */
sealed interface GymCompanionLookupResult {
    data class Matched(val companion: GymCompanion) : GymCompanionLookupResult
    data class NotFound(val message: String) : GymCompanionLookupResult
    data class AmbiguousName(val message: String) : GymCompanionLookupResult
    data class Unavailable(val message: String) : GymCompanionLookupResult
}

data class GymCompanionBrief(
    val id: Int,
    val username: String,
    val name: String,
    val unitName: String = "",
)

/** 我的预约筛选分组（对应 `GET /api/reservations/my?status=...`）。 */
enum class GymReservationTab(val wire: String, val label: String) {
    UPCOMING("upcoming", "待到场"),
    DONE("done", "已完成"),
    CANCELLED("cancelled", "已取消"),
    VIOLATED("violated", "违约"),
}

data class GymReservation(
    val id: Int,
    val no: String,
    val venueName: String,
    val venueType: Int,
    val date: String,
    val startTime: String,
    val endTime: String,
    /** booked / done / cancelled / violated */
    val status: String,
    val people: Int = 1,
    val cancellable: Boolean = false,
    val isCompanion: Boolean = false,
    val bookerName: String = "",
    val bookerUsername: String = "",
    val bookerUnit: String = "",
    val createdAt: String = "",
    val companionCount: Int = 0,
    val companions: List<GymCompanionBrief> = emptyList(),
) {
    val sportType: GymSportType? get() = GymSportType.fromTypeId(venueType)
    val venueNumber: Int? get() = GymBookingLogic.parseVenueNumber(venueName)
}

data class GymReservationLog(
    val id: Int,
    val action: String,
    val createdAt: String,
    val operator: String,
    val operatorType: Int = 0,
    val operatorTypeText: String = "",
    val detail: String = "",
)

data class GymNotice(
    val title: String,
    val content: String,
)

data class GymNotification(
    val id: Int,
    val type: String,
    val title: String,
    val content: String,
    val isRead: Boolean,
    val relatedId: Int?,
    val relatedNo: String,
    val createdAt: String,
)

/** 账号因违约处于禁约期（服务端返回 `code == 1001`）。 */
class GymBannedException(
    val banUntil: String,
    message: String,
) : IOException(message)

/** 体育馆 Bearer Token 过期或 CAS 会话失效（`code == 401` 或 HTTP `401`）。 */
class GymSessionExpiredException(message: String) : IOException(message)
