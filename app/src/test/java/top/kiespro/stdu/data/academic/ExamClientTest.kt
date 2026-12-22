package top.kiespro.stdu.data.academic

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ExamClientTest {
    @Test
    fun fetchExamsReusesSessionAndPostsSelectedTerm() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"items":[{"kcmc":"大学物理"}]}"""))
            server.enqueue(MockResponse().setBody("""{"items":[],"totalResult":0}"""))
            val client = clientWithSession(server)

            val autumn = client.fetchExams("student", year = 2026, term = 1)
            assertEquals("大学物理", autumn.single().courseName)
            assertTrue(client.fetchExams("student", year = 2026, term = 2).isEmpty())
            assertEquals(2, server.requestCount)
            for (xqm in listOf("3", "12")) {
                val request = server.takeRequest()
                assertEquals("POST", request.method)
                assertEquals("/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105", request.path)
                assertEquals("XMLHttpRequest", request.getHeader("X-Requested-With"))
                assertEquals("JSESSIONID=exam-test", request.getHeader("Cookie"))
                val form = request.body.readUtf8().split('&')
                assertTrue("xnm=2026" in form)
                assertTrue("xqm=$xqm" in form)
                assertTrue("queryModel.currentPage=1" in form)
            }
        }
    }

    @Test
    fun parseExamsPreservesBatchesAndCleansDisplayFields() {
        val exams = StduAcademicClient.parseExams(JSONObject("""
            {"items":[
              {"kcmc":" 高等数学 ","kssj":"2027-01-05<br>09:00-11:00","ksrq":"2027-01-05",
               "cdmc":"<span>新教A101</span>","cdxqmc":"龙山校区","zwh":"007",
               "ksmc":"期末考试","ksfs":"闭卷","bz":"携带&nbsp;学生证"},
              {"kcmc":"高等数学","ksrq":"2027-02-28","kssj":"14:00-16:00",
               "cdmc":null,"ksdd":"第一教学楼201","xqmc":"本部","zwh":10,"ksmc":"补考"},
              {"kcmc":"线性代数","kssj":"时间待定","zwh":"null"}
            ]}
        """.trimIndent()))

        assertEquals(3, exams.size)
        assertEquals(
            ExamItem(
                courseName = "高等数学", time = "2027-01-05 09:00-11:00", location = "新教A101",
                campus = "龙山校区", seat = "007", examName = "期末考试", method = "闭卷", note = "携带 学生证",
            ),
            exams[0],
        )
        assertEquals("2027-02-28 14:00-16:00", exams[1].time)
        assertEquals("第一教学楼201", exams[1].location)
        assertEquals("本部", exams[1].campus)
        assertEquals("10", exams[1].seat)
        assertEquals("时间待定", exams[2].time)
        assertEquals("", exams[2].seat)
    }

    @Test
    fun malformedResultsCannotOverwriteCachedExamsWithAnEmptyList() {
        for (json in listOf(
            """{"message":"服务不可用"}""",
            """{"success":false,"items":[]}""",
            """{"totalResult":1,"items":[]}""",
            """{"items":[{"kcmc":null}]}""",
            """{"items":[{"kcmc":"英语"},{"kssj":"2027-01-05(09:00-11:00)"}]}""",
        )) {
            assertThrows(IOException::class.java) { StduAcademicClient.parseExams(JSONObject(json)) }
        }
    }

    @Test
    fun invalidJsonAndExpiredLoginAreNotReportedAsNoExams() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"items":["""))
            server.enqueue(MockResponse().setBody("""<html><form id="fm1"></form></html>"""))
            val client = clientWithSession(server)
            repeat(2) {
                assertThrows(IOException::class.java) { client.fetchExams("student", year = 2026, term = 1) }
            }
            assertEquals(2, server.requestCount)
            assertNull(client.sessionClientFor("student"))
        }
    }

    private fun clientWithSession(server: MockWebServer): StduAcademicClient {
        val base = server.url("/")
        return StduAcademicClient(defaultBaseUrl = base.toString()).apply {
            restoreCookiesIfNeeded("student", """[{"name":"JSESSIONID","value":"exam-test","domain":"${base.host}"}]""")
        }
    }
}
