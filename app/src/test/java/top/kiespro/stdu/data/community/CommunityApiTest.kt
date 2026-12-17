package top.kiespro.stdu.data.community

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class CommunityApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: CommunityApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = CommunityApi(baseUrl = server.url("/update/api").toString())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun pingReturnsUnreadCountAndLatestMessage() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"unread_count":2,"latest_unread":{"id":7,"title":"反馈回复","content":"已修复","is_broadcast":false,"is_read":false,"created_at":"2026-12-11 17:30:00"}}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"ok":true,"unread_count":0,"latest_unread":null}"""))

        val opted = api.ping("stdu_1234567890ab", "1.0.4", "Pixel", "benbu", uxOptIn = true, uxSettings = "外观:浅色").getOrThrow()
        assertEquals(2, opted.unreadCount)
        assertEquals(7L, opted.latestUnread?.id)
        assertEquals("反馈回复", opted.latestUnread?.title)

        val recorded = server.takeRequest()
        assertEquals("/update/api/index.php?action=ping", recorded.path)
        assertEquals("POST", recorded.method)
        val reqBody = recorded.body.readUtf8()
        assertTrue(reqBody.contains("stdu_1234567890ab"))
        assertTrue(reqBody.contains("\"campus\":\"benbu\""))
        assertTrue(reqBody.contains("\"ux_opt_in\":true"))
        assertTrue(reqBody.contains("\"device_model\":\"Pixel\""))

        // When uxOptIn is false, device model and settings must be stripped while app_version stays reported.
        api.ping("stdu_1234567890ab", "1.0.4", "Pixel", "benbu", uxOptIn = false, uxSettings = "外观:浅色").getOrThrow()
        val minimalBody = server.takeRequest().body.readUtf8()
        assertTrue(minimalBody.contains("\"ux_opt_in\":false"))
        assertTrue(minimalBody.contains("\"app_version\":\"1.0.4\""))
        assertTrue(minimalBody.contains("\"device_model\":\"\""))
        assertTrue(minimalBody.contains("\"ux_settings\":\"\""))
    }

    @Test
    fun messagesAndReadStateFlowWorks() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"unread_count":1,"items":[{"id":10,"title":"全员通知","content":"欢迎使用","is_broadcast":true,"is_read":false,"created_at":"2026-12-11 17:31:00"}]}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"ok":true,"unread_count":0}"""))

        val list = api.fetchMessages("stdu_1234567890ab").getOrThrow()
        assertEquals(1, list.unreadCount)
        assertEquals(1, list.items.size)
        assertTrue(list.items.first().isBroadcast)

        val remaining = api.markMessagesRead("stdu_1234567890ab", 10L).getOrThrow()
        assertEquals(0, remaining)
    }

    @Test
    fun guestbookListAndPostAndDeleteWorks() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"page":1,"total":1,"has_more":false,"items":[{"id":3,"nickname":"匿名同学","content":"你好铁大","is_pinned":true,"is_admin":false,"is_mine":true,"created_at":"2026-12-11 17:32:00"}]}"""
            )
        )
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"item":{"id":4,"nickname":"小明","content":"测试留言","is_pinned":false,"is_admin":false,"is_mine":true,"created_at":"2026-12-11 17:33:00"}}"""
            )
        )
        server.enqueue(MockResponse().setBody("""{"ok":true,"deleted":true}"""))

        val page = api.fetchGuestbook("stdu_1234567890ab").getOrThrow()
        assertEquals(1, page.items.size)
        assertTrue(page.items.first().isPinned)
        assertTrue(page.items.first().isMine)

        val created = api.postGuestbook("stdu_1234567890ab", "小明", "测试留言", "1.0.4", "Pixel").getOrThrow()
        assertEquals(4L, created.id)
        assertEquals("小明", created.nickname)

        val deleted = api.deleteMyGuestbookPost("stdu_1234567890ab", 4L).getOrThrow()
        assertTrue(deleted)
    }

    @Test
    fun feedbackSupportsCampusAndOptionalContact() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"id":9}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"items":[{"id":9,"campus":"benbu","category":"bug","content":"反馈内容","contact":"","status":"open","admin_reply":null,"replied_at":null,"created_at":"2026-12-11 17:45:00"}]}"""
            )
        )
        val id = api.submitFeedback("stdu_1234567890ab", "benbu", "bug", "反馈内容", "", "1.0.4", "Pixel").getOrThrow()
        assertEquals(9L, id)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"campus\":\"benbu\""))
        assertTrue(body.contains("\"contact\":\"\""))

        val list = api.fetchMyFeedbacks("stdu_1234567890ab").getOrThrow()
        assertEquals(1, list.size)
        assertEquals("benbu", list.first().campus)
    }

    @Test
    fun serverErrorMessageIsSurfacedCleanly() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setBody("""{"ok":false,"code":"rate_limited","error":"操作太频繁，请 10 秒后再试"}""")
        )
        val result = api.submitFeedback("stdu_1234567890ab", "longshan", "bug", "测试内容", "", "1.0.4", "Pixel")
        assertTrue(result.isFailure)
        assertEquals("操作太频繁，请 10 秒后再试", result.exceptionOrNull()?.message)
    }

    @Test
    fun stableIdHashIsDeterministicAndSalted() {
        val a = CommunityIdGenerator.fromAndroidId("abcdef0123456789")
        val b = CommunityIdGenerator.fromAndroidId("ABCDEF0123456789")
        assertNotNull(a)
        assertEquals(a, b)
        assertTrue(a!!.startsWith("stdu_"))
        assertEquals(17, a.length)
        assertFalse(a.contains("abcdef012345"))
        assertNull(CommunityIdGenerator.fromAndroidId("9774d56d682e549c"))
        assertNull(CommunityIdGenerator.fromAndroidId(""))
        assertTrue(CommunityIdGenerator.isValidUserId(CommunityIdGenerator.randomFallback()))
    }

    @Test
    fun pingSendsLegacyUserIdAndReadsMergedFlag() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"unread_count":1,"latest_unread":null,"legacy_merged":true}"""))
        val res = api.ping(
            userId = "stdu_new000000001",
            appVersion = "1.1.2",
            legacyUserId = "stdu_old000000001",
        ).getOrThrow()
        assertTrue(res.legacyMerged)
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"legacy_user_id\":\"stdu_old000000001\""))
    }
}
