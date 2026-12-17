package top.kiespro.stdu.data.library

import kotlinx.serialization.Serializable
import top.kiespro.stdu.data.model.CAMPUS_BENBU

/** 门户图书馆借阅统计（对应 portal.stdu.edu.cn/api/tsg/library/info） */
@Serializable
data class LibraryBorrowStats(
    val studentId: String = "",
    val borrowCount: Int = 0,
    val expiringCount: Int = 0,
    val expiredCount: Int = 0,
    val historyCount: Int = 0,
    val fetchedAt: Long = 0L,
)

@Serializable
data class CachedLibraryStats(
    val account: String = "",
    val stats: LibraryBorrowStats = LibraryBorrowStats(),
)

/** 馆藏检索校区范围 */
enum class LibraryCampusScope(val label: String, val shortLabel: String) {
    LONGSHAN("龙山校区", "龙山"),
    BENBU("本部校区", "本部"),
    ALL("全部校区", "全部"),
}

fun campusScopeFromCampusId(campusId: String): LibraryCampusScope =
    if (campusId == CAMPUS_BENBU) LibraryCampusScope.BENBU else LibraryCampusScope.LONGSHAN

/** OPAC 检索字段（对应 ajax_adv_info.php 的 searchFieldsList） */
enum class LibrarySearchField(val code: String, val label: String) {
    ANY("any", "任意词"),
    TITLE("02", "题名"),
    AUTHOR("03", "作者"),
    ISBN("05", "ISBN"),
    CALL_NO("08", "索书号"),
    PUBLISHER("09", "出版社"),
}

/** OPAC 文献类型（对应 ajax_adv_info.php 的 docTypeList） */
enum class LibraryDocType(val code: String, val label: String) {
    ALL("ALL", "全部书刊"),
    CN_BOOK("01", "中文图书"),
    EN_BOOK("02", "西文图书"),
    CN_JOURNAL("11", "中文期刊"),
    EN_JOURNAL("12", "西文期刊"),
}

/** OPAC 排序字段（对应 ajax_adv_info.php 的 sortsList） */
enum class LibrarySortField(val code: String, val label: String) {
    RELEVANCE("relevance", "相关度"),
    CATA_DATE("cataDate", "入藏日期"),
    PUB_YEAR("pubYear", "出版日期"),
    TITLE("title", "题名"),
}

data class LibraryLocationOption(
    val code: String,
    val name: String,
    val shortName: String,
    val campus: LibraryCampusScope,
)

/** 龙山校区 OPAC 馆藏地编码（注意汇文 5 字符定长含尾部空格） */
val LONGSHAN_LIBRARY_LOCATIONS: List<LibraryLocationOption> = listOf(
    LibraryLocationOption("LS-A ", "龙山校区A座（A,B,C,D,E,F,G,H,K,Z）", "龙山A座（社科/综合）", LibraryCampusScope.LONGSHAN),
    LibraryLocationOption("LS-B ", "龙山校区B座（I,J,O,P,Q,R,S,T,U,V,X,N）", "龙山B座（文学/理工）", LibraryCampusScope.LONGSHAN),
)

/** 本部校区常用楼层与书库（展开筛选列表展示） */
val BENBU_LIBRARY_LOCATIONS: List<LibraryLocationOption> = listOf(
    LibraryLocationOption("00008", "主书库1楼", "主书库1楼", LibraryCampusScope.BENBU),
    LibraryLocationOption("zsk1a", "主书库1楼A区", "主书库1楼A区", LibraryCampusScope.BENBU),
    LibraryLocationOption("00012", "主书库2楼", "主书库2楼", LibraryCampusScope.BENBU),
    LibraryLocationOption("zsk2c", "主书库2楼C区", "主书库2楼C区", LibraryCampusScope.BENBU),
    LibraryLocationOption("00016", "主书库3楼", "主书库3楼", LibraryCampusScope.BENBU),
    LibraryLocationOption("00022", "主书库4楼", "主书库4楼", LibraryCampusScope.BENBU),
    LibraryLocationOption("zsk4c", "主书库4楼C区", "主书库4楼C区", LibraryCampusScope.BENBU),
    LibraryLocationOption("ZSK4D", "主书库4楼D区", "主书库4楼D区", LibraryCampusScope.BENBU),
    LibraryLocationOption("00026", "主书库5楼", "主书库5楼", LibraryCampusScope.BENBU),
    LibraryLocationOption("ZSK5A", "主书库5楼A区", "主书库5楼A区", LibraryCampusScope.BENBU),
    LibraryLocationOption("ZSK5D", "主书库5楼D区", "主书库5楼D区", LibraryCampusScope.BENBU),
    LibraryLocationOption("00018", "4楼工具书阅览室新", "4楼工具书阅览室", LibraryCampusScope.BENBU),
    LibraryLocationOption("2cml ", "2楼马列特藏室", "2楼马列特藏室", LibraryCampusScope.BENBU),
    LibraryLocationOption("00037", "2楼校友专架", "2楼校友专架", LibraryCampusScope.BENBU),
    LibraryLocationOption("00068", "2022特价库（信息楼1楼）", "信息楼1楼特价库", LibraryCampusScope.BENBU),
    LibraryLocationOption("00034", "主楼104新", "主楼104", LibraryCampusScope.BENBU),
    LibraryLocationOption("jxk  ", "教学库", "教学库", LibraryCampusScope.BENBU),
    LibraryLocationOption("00030", "教材库", "教材库", LibraryCampusScope.BENBU),
    LibraryLocationOption("00035", "过刊库", "过刊库", LibraryCampusScope.BENBU),
    LibraryLocationOption("00002", "0滞书库新", "0滞书库新", LibraryCampusScope.BENBU),
    LibraryLocationOption("00001", "0滞书库", "0滞书库", LibraryCampusScope.BENBU),
    LibraryLocationOption("mj1  ", "密集书库1", "密集书库1", LibraryCampusScope.BENBU),
    LibraryLocationOption("mj2  ", "密集书库2", "密集书库2", LibraryCampusScope.BENBU),
    LibraryLocationOption("mj3  ", "密集书库3", "密集书库3", LibraryCampusScope.BENBU),
    LibraryLocationOption("mj4  ", "密集书库4", "密集书库4", LibraryCampusScope.BENBU),
)

/** 本部校区筛选覆盖的全部 OPAC 馆藏地代码（含旧馆藏编码及院系分库） */
val ALL_BENBU_LOCATION_CODES: List<String> = (
    BENBU_LIBRARY_LOCATIONS.map { it.code } + listOf(
        "00003", "00004", "00005", "00006", "00007", "00009", "00010", "00011",
        "00013", "00014", "00015", "00017", "00019", "00020", "00021", "00023",
        "00024", "00025", "00033", "001  ", "rdfgk", "kyk  ", "xsg  ", "g01  ",
        "yx001", "yx002", "yx004", "yx006", "yx008", "YX008", "yx009", "yx013",
        "yx014", "yx018",
    )
).distinct()

val ALL_LONGSHAN_LOCATION_CODES: List<String> = LONGSHAN_LIBRARY_LOCATIONS.map { it.code }

fun libraryLocationsForScope(scope: LibraryCampusScope): List<LibraryLocationOption> = when (scope) {
    LibraryCampusScope.LONGSHAN -> LONGSHAN_LIBRARY_LOCATIONS
    LibraryCampusScope.BENBU -> BENBU_LIBRARY_LOCATIONS
    LibraryCampusScope.ALL -> LONGSHAN_LIBRARY_LOCATIONS + BENBU_LIBRARY_LOCATIONS
}

data class LibraryLocationFacet(
    val code: String,
    val name: String,
    val count: Int,
)

data class LibraryBookItem(
    val marcRecNo: String,
    val sourceMarcRecNo: String = "",
    val title: String,
    val author: String = "",
    val publisher: String = "",
    val pubYear: String = "",
    val callNo: String = "",
    val isbn: String = "",
    val docTypeName: String = "",
)

data class LibrarySearchResult(
    val total: Int,
    val page: Int,
    val pageSize: Int,
    val items: List<LibraryBookItem>,
    val locationFacets: List<LibraryLocationFacet> = emptyList(),
)

data class LibraryHoldingItem(
    val callNo: String,
    val barcode: String,
    val volume: String,
    val location: String,
    val status: String,
) {
    val available: Boolean
        get() = status == "可借" || ("可借" in status && "不可" !in status)

    val isLongshan: Boolean
        get() = "龙山" in location
}
