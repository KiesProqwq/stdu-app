package top.kiespro.stdu.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.local.LibraryStatsCache
import top.kiespro.stdu.data.model.ALL_LONGSHAN_LOCATION_CODES
import top.kiespro.stdu.data.model.CAMPUS_BENBU
import top.kiespro.stdu.data.model.CAMPUS_LONGSHAN
import top.kiespro.stdu.data.model.CachedLibraryStats
import top.kiespro.stdu.data.model.LibraryBorrowStats
import top.kiespro.stdu.data.model.LibraryCampusScope
import top.kiespro.stdu.data.model.LibraryDocType
import top.kiespro.stdu.data.model.LibrarySearchField
import top.kiespro.stdu.data.model.LibrarySortField
import top.kiespro.stdu.data.model.campusScopeFromCampusId
import java.io.IOException
import java.nio.file.Files

class StduLibraryClientTest {

    @Test
    fun parseBorrowStats_successPayload() {
        val raw = """
            {
                "data": [
                    {
                        "historyBooksNumber": 12,
                        "extendedNumber": 2,
                        "borrowBooksNumber": 3,
                        "zh": "20264043",
                        "expiredNumber": 1
                    }
                ],
                "error_code": 0,
                "message": "请求成功!"
            }
        """.trimIndent()

        val stats = StduLibraryClient.parseBorrowStats(raw, "fallback")
        assertEquals("20264043", stats.studentId)
        assertEquals(3, stats.borrowCount)
        assertEquals(2, stats.expiringCount)
        assertEquals(1, stats.expiredCount)
        assertEquals(12, stats.historyCount)
        assertTrue(stats.fetchedAt > 0L)
    }

    @Test(expected = IOException::class)
    fun parseBorrowStats_unauthenticatedThrows() {
        val raw = """{"error_code":-4,"message":"登录异常!"}"""
        assertNull(StduLibraryClient.parseBorrowStatsOrNull(raw, "20264043"))
        StduLibraryClient.parseBorrowStats(raw, "20264043")
    }

    @Test
    fun buildSearchPayload_longshanDefaultAndSpecificFloor() {
        val longshan = StduLibraryClient.buildSearchPayload(
            keyword = "算法",
            field = LibrarySearchField.ANY,
            campusScope = LibraryCampusScope.LONGSHAN,
        )
        val unionFilters = longshan.getJSONArray("unionFilters")
        assertEquals(1, unionFilters.length())
        val locFilter = unionFilters.getJSONObject(0)
        assertEquals("locationUnionFacet", locFilter.getString("fieldName"))
        val values = locFilter.getJSONArray("values")
        assertEquals(ALL_LONGSHAN_LOCATION_CODES.size, values.length())
        assertEquals("LS-A ", values.getString(0))
        assertEquals("LS-B ", values.getString(1))
        assertEquals(0, longshan.getJSONArray("filters").length())

        val specific = StduLibraryClient.buildSearchPayload(
            keyword = "tp301.6",
            field = LibrarySearchField.CALL_NO,
            campusScope = LibraryCampusScope.BENBU,
            selectedLocationCode = "00026",
            docType = LibraryDocType.CN_BOOK,
            sortField = LibrarySortField.PUB_YEAR,
            page = 2,
        )
        assertEquals(
            "TP301.6",
            specific.getJSONArray("searchWords")
                .getJSONObject(0)
                .getJSONArray("fieldList")
                .getJSONObject(0)
                .getString("fieldValue"),
        )
        assertEquals("00026", specific.getJSONArray("unionFilters").getJSONObject(0).getJSONArray("values").getString(0))
        assertEquals("docTypeFacet", specific.getJSONArray("filters").getJSONObject(0).getString("fieldName"))
        assertEquals("01", specific.getJSONArray("filters").getJSONObject(0).getJSONArray("values").getString(0))
        assertEquals("pubYear", specific.getString("sortField"))
        assertFalse(specific.getBoolean("first"))

        val allCampus = StduLibraryClient.buildSearchPayload(
            keyword = "三体",
            field = LibrarySearchField.TITLE,
            campusScope = LibraryCampusScope.ALL,
        )
        assertEquals(0, allCampus.getJSONArray("unionFilters").length())
    }

    @Test
    fun parseSearchResult_extractsBooksAndLocationFacets() {
        val raw = JSONObject(
            """
            {
              "total": 130,
              "content": [
                {
                  "author": "罗勇军, 杨建国编著",
                  "callNo": "TP301.6/216",
                  "docTypeName": "中文图书",
                  "isbn": "978-7-302-67397-2",
                  "marcRecNo": "abc123",
                  "pubYear": "2024",
                  "publisher": "清华大学出版社",
                  "sourceMarcRecNo": "0001020609",
                  "title": "蓝桥杯算法入门:C/C++"
                }
              ],
              "facetsList": [
                {
                  "id": "locationFacet",
                  "label": "馆藏地",
                  "facetList": [
                    {"code": "LS-B ", "count": 121, "name": "龙山校区B座（I,J,O,P,Q,R,S,T,U,V,X,N）"}
                  ]
                }
              ]
            }
            """.trimIndent()
        )
        val result = StduLibraryClient.parseSearchResult(raw, page = 1, pageSize = 20)
        assertEquals(130, result.total)
        assertEquals(1, result.items.size)
        assertEquals("蓝桥杯算法入门:C/C++", result.items[0].title)
        assertEquals("TP301.6/216", result.items[0].callNo)
        assertEquals(1, result.locationFacets.size)
        assertEquals("LS-B ", result.locationFacets[0].code)
        assertEquals(121, result.locationFacets[0].count)
    }

    @Test
    fun parseHoldingsHtml_parsesCopiesAndAvailability() {
        val html = """
            <table width="100%" id="item">
              <tr align="left" class="greytext1">
                <td>索书号</td><td>条码号</td><td>年卷期</td><td>馆藏地</td><td>书刊状态</td>
              </tr>
              <tr align="left" class="whitetext">
                <td>TP301.6/216 </td>
                <td>2075109</td>
                <td>&nbsp; </td>
                <td title="主书库5楼D区"><img src="../tpl/images/place_marker.gif" />主书库5楼D区</span></td>
                <td><font color=green>可借</font></td>
              </tr>
              <tr align="left" class="whitetext">
                <td>TP301.6/216</td>
                <td>2075110</td>
                <td></td>
                <td>龙山校区B座（I,J,O,P,Q,R,S,T,U,V,X,N）</td>
                <td>借出-应还日期：2026-12-20</td>
              </tr>
            </table>
        """.trimIndent()

        val holdings = StduLibraryClient.parseHoldingsHtml(html)
        assertEquals(2, holdings.size)
        assertEquals("主书库5楼D区", holdings[0].location)
        assertTrue(holdings[0].available)
        assertFalse(holdings[0].isLongshan)

        assertTrue(holdings[1].isLongshan)
        assertFalse(holdings[1].available)
        assertEquals("借出-应还日期：2026-12-20", holdings[1].status)
    }

    @Test
    fun campusMappingAndStatsCache() {
        assertEquals(LibraryCampusScope.LONGSHAN, campusScopeFromCampusId(CAMPUS_LONGSHAN))
        assertEquals(LibraryCampusScope.BENBU, campusScopeFromCampusId(CAMPUS_BENBU))

        val dir = Files.createTempDirectory("lib_cache_test").toFile()
        try {
            val cache = LibraryStatsCache(dir)
            val sample = CachedLibraryStats(
                account = "20264043",
                stats = LibraryBorrowStats("20264043", borrowCount = 2, expiringCount = 1, expiredCount = 0, historyCount = 5, fetchedAt = 12345L),
            )
            cache.save(sample)
            val loaded = cache.load("20264043")
            assertEquals(2, loaded?.stats?.borrowCount)
            assertEquals(1, loaded?.stats?.expiringCount)
            assertNull(cache.load("99999999"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
