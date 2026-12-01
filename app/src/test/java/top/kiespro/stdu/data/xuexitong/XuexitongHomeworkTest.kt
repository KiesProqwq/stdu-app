package top.kiespro.stdu.data.xuexitong

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4
import java.nio.charset.Charset

@RunWith(JUnit4::class)
class XuexitongHomeworkTest {

    private lateinit var server: MockWebServer
    private lateinit var jar: XuexitongCookieJar
    private lateinit var api: XuexitongApi

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        jar = XuexitongCookieJar()
        val base = server.url("/").toString().trimEnd('/')
        api = XuexitongApi(
            passportBase = base,
            noticeBase = base,
            cookieJar = jar,
            client = OkHttpClient(),
            moocBase = base,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun decodeHtmlBytesHandlesMislabeledUtf8AndRealGbk() {
        val sample = "无权限的操作！课程作业"
        val utf8Bytes = sample.toByteArray(Charsets.UTF_8)
        assertEquals(sample, XuexitongHtmlParser.decodeHtmlBytes(utf8Bytes, declaredCharset = "gbk"))

        val gbkBytes = sample.toByteArray(Charset.forName("GB18030"))
        assertEquals(sample, XuexitongHtmlParser.decodeHtmlBytes(gbkBytes, declaredCharset = "gbk"))
    }

    @Test
    fun parseCourseListDeduplicatesAndNormalizesUrl() {
        val html = """
            <div>
              <a href="https://mooc1.chaoxing.com/mooc-ans/visit/stucoursemiddle?courseid=267530050&amp;clazzid=155823420&amp;vc=1&amp;cpi=562623583&amp;ismooc2=1">
                <img src="cover.png" />
              </a>
              <a class="color1" href="https://mooc1.chaoxing.com/mooc-ans/visit/stucoursemiddle?courseid=267530050&amp;clazzid=155823420&amp;vc=1&amp;cpi=562623583&amp;ismooc2=1">
                <span class="course-name" title="数据结构">数据结构</span>
              </a>
            </div>
        """.trimIndent()

        val courses = XuexitongHtmlParser.parseCourseList(html)
        assertEquals(1, courses.size)
        val c = courses.single()
        assertEquals("267530050", c.courseId)
        assertEquals("155823420", c.clazzId)
        assertEquals("562623583", c.cpi)
        assertEquals("数据结构", c.name)

        val normalized = XuexitongHtmlParser.normalizeCoursePageUrl(c.pageUrl)
        assertFalse(normalized.contains("ismooc2"))
        assertTrue(normalized.contains("courseid=267530050"))
    }

    @Test
    fun parseCourseContextAndBuildWorkListUrlUseDistinctEncParams() {
        val html = """
            <input type="hidden" id="courseid" value="267530050"/>
            <input type="hidden" id="clazzid" value="155823420"/>
            <input type="hidden" id="cpi" value="562623583"/>
            <input type="hidden" id="enc" value="stu_enc_111"/>
            <input type="hidden" id="oldenc" value="old_enc_999"/>
            <input type="hidden" id="workEnc" value="work_enc_222"/>
            <input type="hidden" id="t" value="1795599010129"/>
        """.trimIndent()

        val ctx = XuexitongHtmlParser.parseCourseContext(html)
        assertNotNull(ctx)
        val url = XuexitongHtmlParser.buildWorkListUrl(ctx!!, "https://mooc1.chaoxing.com/mooc2/work/list")
        val parsed = url.toHttpUrl()
        assertEquals("267530050", parsed.queryParameter("courseId"))
        assertEquals("155823420", parsed.queryParameter("classId"))
        assertEquals("work_enc_222", parsed.queryParameter("enc"))
        assertEquals("stu_enc_111", parsed.queryParameter("stuenc"))
        assertEquals("1795599010129", parsed.queryParameter("t"))
    }

    @Test
    fun parseWorkListExtractsItemsStatusesAndNullData() {
        val course = XuexitongCourse("101", "202", "303", "软件工程")
        val html = """
            <div class="main task-list">
              <ul>
                <li onclick="goTask(this)" data="https://mooc1.chaoxing.com/mooc2/work/task?workId=9001&amp;taskrefId=REF-1">
                  <p class="overHidden2 title">第三章需求分析作业</p>
                  <p class="status fl">未交</p>
                  <span class="time">截止时间：2026-12-05 23:59</span>
                </li>
                <li onclick="goTask(this)" data="https://mooc1.chaoxing.com/mooc2/work/task?workId=9002">
                  <p class="overHidden2 title">第一章随堂测验</p>
                  <p class="status fl">已完成</p>
                  <span class="time">2026-11-20 18:00</span>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val items = XuexitongHtmlParser.parseWorkList(html, course)
        assertEquals(2, items.size)
        assertEquals("第三章需求分析作业", items[0].title)
        assertEquals(HomeworkStatus.NOT_SUBMITTED, items[0].status)
        assertEquals("2026-12-05 23:59", items[0].deadline)
        assertNotNull(items[0].deadlineMillis)
        assertTrue(items[0].url.contains("workId=9001"))

        assertEquals("第一章随堂测验", items[1].title)
        assertEquals(HomeworkStatus.SUBMITTED, items[1].status)

        val emptyHtml = """<div class="main task-list"><div class="null-data">暂无作业</div></div>"""
        assertTrue(XuexitongHtmlParser.parseWorkList(emptyHtml, course).isEmpty())
    }

    @Test(expected = XuexitongDeniedException::class)
    fun parseWorkListThrowsOnDeniedMarker() {
        val course = XuexitongCourse("101", "202", "303", "软件工程")
        XuexitongHtmlParser.parseWorkList("<div>无权限的操作！</div>", course)
    }

    @Test
    fun webCookieImportIsolatesHostSessionIdsAndSharesAuthCookies() {
        val testJar = XuexitongCookieJar()
        testJar.importWebCookies(
            mapOf(
                "passport2.chaoxing.com" to "JSESSIONID=pass_sid; _uid=42; uf=abc",
                "mooc1.chaoxing.com" to "JSESSIONID=mooc1_sid; _uid=42; uf=abc",
                "i.chaoxing.com" to "JSESSIONID=i_sid; _uid=42",
            )
        )

        val moocHeader = testJar.cookieHeaderFor("https://mooc1.chaoxing.com/mooc2/work/list".toHttpUrl())
        assertTrue(moocHeader.contains("JSESSIONID=mooc1_sid"))
        assertFalse(moocHeader.contains("pass_sid"))
        assertTrue(moocHeader.contains("_uid=42"))

        // 未直接访问过的 notice.chaoxing.com 也能收到跨子域认证票据，但不会收到 mooc1 的 JSESSIONID。
        val noticeHeader = testJar.cookieHeaderFor("https://notice.chaoxing.com/pc/notice/getNoticeList".toHttpUrl())
        assertTrue(noticeHeader.contains("_uid=42"))
        assertTrue(noticeHeader.contains("uf=abc"))
        assertFalse(noticeHeader.contains("JSESSIONID="))
    }

    @Test
    fun fetchAllHomeworkRunsConcurrentlyAndIsolatesSingleCourseFailure() = runBlocking {
        val base = server.url("/").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/mooc-ans/visit/courselistdata") -> MockResponse().setBody(
                        """
                        <a href="$base/mooc-ans/visit/stucoursemiddle?courseid=1&clazzid=11&cpi=111&ismooc2=1">
                          <span class="course-name" title="高等数学">高等数学</span>
                        </a>
                        <a href="$base/mooc-ans/visit/stucoursemiddle?courseid=2&clazzid=22&cpi=222&ismooc2=1">
                          <span class="course-name" title="大学物理">大学物理</span>
                        </a>
                        """.trimIndent()
                    )
                    path.startsWith("/mooc-ans/visit/stucoursemiddle?courseid=1") -> MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", "/mooc-ans/mycourse/studentcourse?courseid=1")
                    path.startsWith("/mooc-ans/mycourse/studentcourse?courseid=1") -> MockResponse().setBody(
                        """
                        <input type="hidden" id="courseid" value="1"/>
                        <input type="hidden" id="clazzid" value="11"/>
                        <input type="hidden" id="cpi" value="111"/>
                        <input type="hidden" id="enc" value="enc1"/>
                        <input type="hidden" id="workEnc" value="wenc1"/>
                        <input type="hidden" id="t" value="1700000001"/>
                        """.trimIndent()
                    )
                    path.startsWith("/mooc-ans/visit/stucoursemiddle?courseid=2") -> MockResponse().setBody(
                        "<html><title>空页面</title></html>"
                    )
                    path.startsWith("/mooc2/work/list") -> MockResponse().setBody(
                        """
                        <div class="main task-list">
                          <ul>
                            <li data="$base/mooc2/work/task?workId=555">
                              <p class="title">极限与连续练习</p>
                              <p class="status">未提交</p>
                              <span>2026-12-10 23:00</span>
                            </li>
                          </ul>
                        </div>
                        """.trimIndent()
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val result = api.fetchAllHomework(concurrency = 2)
        assertEquals(2, result.courses.size)
        assertEquals(1, result.items.size)
        assertEquals("极限与连续练习", result.items.single().title)
        assertEquals(HomeworkStatus.NOT_SUBMITTED, result.items.single().status)
        assertEquals(1, result.failures.size)
        assertTrue(result.failures.single().contains("大学物理"))
    }

    @Test
    fun mergeCourseHomeworksEnrichesNoticeTasksAndAddsUnannouncedHomework() {
        val now = 1_796_000_000_000L
        val notice = XuexitongNotice(
            id = "N1",
            title = "作业提醒",
            content = "课程名称：软件工程\n作业名称：第三章作业\n结束时间：2026-12-05 23:59",
            timeMillis = now - 3_600_000L,
            category = NoticeCategory.HOMEWORK,
            attachmentName = "第三章作业",
            attachmentUrl = "https://mooc1.chaoxing.com/work?taskrefId=REF-100",
            attachmentKind = "work",
        )
        val noticeTasks = NoticeExtract.buildTasks(listOf(notice), now)
        val homeworks = listOf(
            XuexitongHomeworkItem(
                id = "1:REF-100",
                courseId = "1",
                clazzId = "11",
                courseName = "软件工程",
                title = "第三章作业",
                status = HomeworkStatus.SUBMITTED,
                statusText = "已完成",
                url = "https://mooc1.chaoxing.com/mooc2/work/task?taskrefId=REF-100",
                deadline = "2026-12-05 23:59",
                deadlineMillis = XuexitongHtmlParser.parseDeadlineMillis("2026-12-05 23:59"),
            ),
            XuexitongHomeworkItem(
                id = "2:W-200",
                courseId = "2",
                clazzId = "22",
                courseName = "计算机网络",
                title = "抓包实验报告",
                status = HomeworkStatus.NOT_SUBMITTED,
                statusText = "未交",
                url = "https://mooc1.chaoxing.com/mooc2/work/task?workId=W-200",
                deadline = "2026-12-03 22:00",
                deadlineMillis = XuexitongHtmlParser.parseDeadlineMillis("2026-12-03 22:00"),
            ),
        )

        val merged = NoticeExtract.mergeCourseHomeworks(noticeTasks, homeworks, now)
        assertEquals(2, merged.size)
        // 未交的新作业应排在已完成的通知作业之前
        assertEquals("抓包实验报告", merged[0].title)
        assertEquals(HomeworkStatus.NOT_SUBMITTED, merged[0].homeworkStatus)
        assertEquals("https://mooc1.chaoxing.com/mooc2/work/task?workId=W-200", merged[0].detailUrl)

        assertEquals("第三章作业", merged[1].title)
        assertEquals(HomeworkStatus.SUBMITTED, merged[1].homeworkStatus)
        assertTrue(merged[1].fromCourseList)
    }
}
