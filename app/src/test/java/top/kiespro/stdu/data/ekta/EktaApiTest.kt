package top.kiespro.stdu.data.ekta

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import top.kiespro.stdu.notify.EktaReminderKind
import top.kiespro.stdu.notify.EktaReminderPlanner
import java.net.URLDecoder

class EktaApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: EktaApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = EktaApi(
            baseUrl = server.url("/api/app/client/v1").toString(),
            client = OkHttpClient(),
            clock = { 1797347723851L },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun cryptoRoundTripAndFirstPlusWireEncodingMatchCapturedTraffic() {
        val rawJson = """{"pageNum":1,"pageSize":10,"sortType":1,"status":"5"}"""
        val cipher = EktaCrypto.encrypt(rawJson)
        assertEquals(rawJson, EktaCrypto.decrypt(cipher))
        assertEquals(
            "T5UMlxSk4NME/uEmQoClHGav1gyCJYZH3HytTwKlTZj9zo5eryG8oG118T+2auyWfScap/NV4ObD0oHh3pacow==",
            cipher,
        )
        assertEquals(
            "T5UMlxSk4NME/uEmQoClHGav1gyCJYZH3HytTwKlTZj9zo5eryG8oG118T%2B2auyWfScap/NV4ObD0oHh3pacow==",
            EktaCrypto.encodeParamsValue(rawJson),
        )

        val multiPlus = """{"search":"","pageNum":1,"pageSize":10,"sortType":1,"activityTime":1797264000000,"classifyId":0,"status":"4,5,6,7","level":0,"organizationName":""}"""
        val multiEnc = EktaCrypto.encrypt(multiPlus)
        assertTrue(multiEnc.count { it == '+' } >= 2)
        val encoded = EktaCrypto.encodeParamsValue(multiPlus)
        assertEquals(1, encoded.split("%2B").size - 1)
        assertEquals(multiEnc.count { it == '+' } - 1, encoded.count { it == '+' })

        val authHeader = EktaCrypto.buildAuthorization(token = "demo-tok", timestampMs = 1797347723851L)
        val authObj = JSONObject(EktaCrypto.decrypt(authHeader))
        assertEquals("demo-tok", authObj.getString("token"))
        assertEquals(3, authObj.getInt("platform"))
        assertEquals("2.0.5", authObj.getString("version"))
        assertEquals(1797347723851L, authObj.getLong("timestamp"))
    }

    @Test
    fun qrParserHandlesSignInSignOutShareCodeAndInvalid() {
        // 签到：含 waitSign（注意大小写，不能误判为 sign）-> type = 1
        val waitSignPlain = "https://ekta-tuanwei.stdu.edu.cn/#/waitSign?activityId=2751&userId=49986&sp=abc123"
        val encWaitSign = EktaCrypto.encrypt(waitSignPlain) + "?yiban=yiban_scan_result"
        val r1 = EktaQrParser.parse(encWaitSign) as EktaQrParseResult.SignInOut
        assertEquals("2751", r1.payload.activityId)
        assertEquals("49986", r1.payload.userId)
        assertEquals(1, r1.payload.type)
        assertEquals("abc123", r1.payload.sp)
        assertEquals("签到", r1.payload.actionLabel)

        // 签退：含小写 sign -> type = 2
        val signOutPlain = "https://ekta-tuanwei.stdu.edu.cn/#/sign?activityId=2751&userId=49986&sp=xyz789"
        val r2 = EktaQrParser.parse(EktaCrypto.encrypt(signOutPlain)) as EktaQrParseResult.SignInOut
        assertEquals(2, r2.payload.type)
        assertEquals("xyz789", r2.payload.sp)
        assertEquals("签退", r2.payload.actionLabel)

        // 活动分享二维码（次密钥 BjwlX#Client2022）
        val shareUrl = "https://ekta-tuanwei.stdu.edu.cn/?sourceName=${EktaCrypto.encryptShareCode("schActivityCode@Xj")}&activityid=${EktaCrypto.encryptShareCode("2699")}"
        val r3 = EktaQrParser.parse(shareUrl) as EktaQrParseResult.ActivityShare
        assertEquals(2699L, r3.activityId)

        // 非法二维码
        val r4 = EktaQrParser.parse("https://example.com/hello")
        assertTrue(r4 is EktaQrParseResult.Invalid)
    }

    @Test
    fun enrollVerifyConfirmsServerStateAndFlagsUnconfirmedServer() = runBlocking {
        // 场景 A：报名 POST 成功 + 服务端二次核查命中 my-list & identity=1
        server.enqueue(encryptedResponse("""{"code":0,"data":null,"msg":"ok"}"""))
        server.enqueue(encryptedResponse("""{"code":0,"data":{"identity":1},"msg":"ok"}"""))
        server.enqueue(
            encryptedResponse(
                """{"code":0,"data":{"total":1,"pageNum":1,"pageSize":50,"list":[{"id":2751,"name":"测试活动","applyStatus":2,"status":5}]},"msg":"ok"}"""
            )
        )
        val ok = api.enrollActivityAndVerify("tok", 2751L, retryDelayMs = 0L)
        assertTrue(ok.enrolled)
        assertTrue(ok.verifiedByServer)
        assertEquals(2, ok.applyStatus)
        assertTrue(ok.message.contains("二次核验"))
        repeat(3) { server.takeRequest() }

        // 场景 B：报名 POST 返回 0，但服务端两次回查均未查到记录 -> 绝不伪造成功
        server.enqueue(encryptedResponse("""{"code":0,"data":null,"msg":"ok"}"""))
        server.enqueue(encryptedResponse("""{"code":0,"data":{"identity":0},"msg":"ok"}"""))
        server.enqueue(encryptedResponse("""{"code":0,"data":{"total":0,"pageNum":1,"pageSize":50,"list":[]},"msg":"ok"}"""))
        server.enqueue(encryptedResponse("""{"code":0,"data":{"identity":0},"msg":"ok"}"""))
        server.enqueue(encryptedResponse("""{"code":0,"data":{"total":0,"pageNum":1,"pageSize":50,"list":[]},"msg":"ok"}"""))
        val unconfirmed = api.enrollActivityAndVerify("tok", 9999L, retryDelayMs = 0L)
        assertFalse(unconfirmed.enrolled)
        assertFalse(unconfirmed.verifiedByServer)
        assertTrue(unconfirmed.message.contains("暂未查到"))
    }

    @Test
    fun qrSignInNoticesAndOnlineRewardApplyWorkEndToEnd() = runBlocking {
        // 1) 扫码签到
        server.enqueue(encryptedResponse("""{"code":0,"data":null,"msg":"ok"}"""))
        // 2) 未读通知 + 一键已读
        server.enqueue(encryptedResponse("""{"code":0,"data":{"unReadCount":24},"msg":"ok"}"""))
        server.enqueue(encryptedResponse("""{"code":0,"data":null,"msg":"ok"}"""))
        // 3) 证明材料上传
        server.enqueue(encryptedResponse("""{"code":0,"data":["https://ekta-tuanwei.stdu.edu.cn/fast/proof1.jpg"],"msg":"ok"}"""))
        // 4) 提交奖励在线申报
        server.enqueue(encryptedResponse("""{"code":0,"data":{"id":20888},"msg":"ok"}"""))

        val signMsg = api.submitQrSignInOut("tok", EktaQrSignPayload("2751", "49986", 1, "sp01"))
        assertEquals("签到成功", signMsg)
        val signReq = server.takeRequest()
        assertEquals("POST", signReq.method)
        val signBody = decryptWireParam(signReq.body.readUtf8().substringAfter("params="))
        assertEquals("2751", signBody.getString("id"))
        assertEquals(1, signBody.getInt("type"))
        assertEquals("sp01", signBody.getString("sp"))

        assertEquals(24, api.fetchUnreadNoticeCount("tok"))
        server.takeRequest()
        api.markAllNoticesRead("tok")
        val readAllReq = server.takeRequest()
        assertEquals("/api/app/client/v1/message/notice/read-all", readAllReq.path)
        assertEquals(0, decryptWireParam(readAllReq.body.readUtf8().substringAfter("params=")).getInt("id"))

        val proof = api.uploadProofFile("tok", "cert.jpg", "image/jpeg", byteArrayOf(1, 2, 3, 4))
        assertEquals("https://ekta-tuanwei.stdu.edu.cn/fast/proof1.jpg", proof.url)
        assertEquals(1, proof.type)
        val uploadReq = server.takeRequest()
        assertEquals("/api/app/client/v1/import/upload/image", uploadReq.path)

        val applyId = api.submitRewardApply(
            token = "tok",
            projectId = 92L,
            optionId = 301L,
            startTimeMs = 1795881600000L,
            endTimeMs = 1795881600000L,
            report = "校级二等奖",
            proofs = listOf(proof),
        )
        assertEquals(20888L, applyId)
        val applyReq = server.takeRequest()
        assertEquals("/api/app/client/v1/project/apply/add_3_0_1", applyReq.path)
        val applyBody = decryptWireParam(applyReq.body.readUtf8().substringAfter("params="))
        assertEquals(92L, applyBody.getLong("projectId"))
        assertEquals(301L, applyBody.getLong("optionId"))
        assertEquals(1, applyBody.getJSONArray("urls").length())
    }

    @Test
    fun reminderPlannerBuildsThreeUrgentTriggersForApprovedActivitiesOnly() {
        val baseStart = 2_000_000_000_000L
        val baseEnd = baseStart + 60 * 60_000L // 1 hour duration
        val approved = EktaMyActivity(
            id = 101L,
            name = "志愿服务",
            address = "教学楼A101",
            startTime = baseStart,
            endTime = baseEnd,
            status = 6,
            applyStatus = 2,
        )
        val pendingAudit = approved.copy(id = 102L, applyStatus = 1)
        val finished = approved.copy(id = 103L, status = 12)

        val triggers = EktaReminderPlanner.buildTriggers(listOf(approved, pendingAudit, finished))
        assertEquals(3, triggers.size)
        assertEquals(EktaReminderKind.PRE_SIGN_IN, triggers[0].kind)
        assertEquals(baseStart - 15 * 60_000L, triggers[0].triggerAt)
        assertEquals(EktaReminderKind.SIGN_IN_NOW, triggers[1].kind)
        assertEquals(baseStart, triggers[1].triggerAt)
        assertEquals(EktaReminderKind.SIGN_OUT_SOON, triggers[2].kind)
        assertEquals(baseEnd - 10 * 60_000L, triggers[2].triggerAt)

        // 跳过已触发过的节点与手动忽略的活动
        val next = EktaReminderPlanner.nextTrigger(
            listOf(approved),
            nowMs = baseStart - 20 * 60_000L,
            firedKeys = setOf(triggers[0].key),
        )
        assertNotNull(next)
        assertEquals(EktaReminderKind.SIGN_IN_NOW, next!!.kind)

        assertTrue(EktaReminderPlanner.buildTriggers(listOf(approved), ignoredIds = setOf(101L)).isEmpty())

        // 长周期活动（例如持续 14 天）中途不误报强提醒，仅在临近开始或结束 2 小时内展示
        val longAct = EktaMyActivity(
            id = 201L,
            name = "信息学院清扫落叶活动",
            startTime = baseStart - 5 * 24 * 3_600_000L,
            endTime = baseStart + 14 * 24 * 3_600_000L,
            status = 7,
            applyStatus = 2,
        )
        assertTrue(EktaReminderPlanner.urgentBannerActivities(listOf(longAct), nowMs = baseStart).isEmpty())
        assertEquals(
            1,
            EktaReminderPlanner.urgentBannerActivities(listOf(longAct), nowMs = longAct.endTime - 30 * 60_000L).size,
        )
        assertTrue(
            EktaReminderPlanner.urgentBannerActivities(
                listOf(longAct),
                nowMs = longAct.endTime - 30 * 60_000L,
                ignoredIds = setOf(201L),
            ).isEmpty(),
        )
    }

    @Test
    fun activityFilterExcludesMisconfiguredOtherClassActivitiesAndFullEvents() {
        val otherClass1 = EktaActivityItem(
            id = 2749L,
            name = "工程力学专业2026级2班团支部大会",
            activityStatus = 5,
            isAbleEnroll = 1,
            enrollCount = 1,
            peopleLimit = 35,
            organizationName = "力2601-2_2026",
        )
        val otherClass2 = EktaActivityItem(
            id = 2700L,
            name = "周一晨练",
            activityStatus = 5,
            isAbleEnroll = 1,
            enrollCount = 1,
            peopleLimit = 35,
            organizationName = "土2601-6_2026",
        )
        val ownClass = EktaActivityItem(
            id = 2800L,
            name = "信2608-2 班会",
            activityStatus = 5,
            isAbleEnroll = 1,
            enrollCount = 10,
            peopleLimit = 35,
            organizationName = "信2608-2_2026",
        )
        val schoolClub = EktaActivityItem(
            id = 2801L,
            name = "全校科技文化节讲座",
            activityStatus = 5,
            isAbleEnroll = 1,
            enrollCount = 40,
            peopleLimit = 200,
            organizationName = "信息科学与技术学院学生会",
        )
        val fullEvent = schoolClub.copy(id = 2802L, enrollCount = 200, peopleLimit = 200)

        assertFalse(EktaActivityFilterRules.isTrulyEnrollable(otherClass1, "信2608-2"))
        assertFalse(EktaActivityFilterRules.isTrulyEnrollable(otherClass2, "信2608-2"))
        assertTrue(EktaActivityFilterRules.isTrulyEnrollable(ownClass, "信2608-2"))
        assertTrue(EktaActivityFilterRules.isTrulyEnrollable(schoolClub, "信2608-2"))
        assertFalse(EktaActivityFilterRules.isTrulyEnrollable(fullEvent, "信2608-2"))
    }

    @Test
    fun plain10001ResponseThrowsTokenExpiredException() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"code":10001,"data":null,"msg":"Token已过期或无效","timestamp":1797347699000,"token":""}""")
        )
        var expired = false
        try {
            api.fetchMineInfo("stale-token")
        } catch (e: EktaTokenExpiredException) {
            expired = true
            assertTrue(e.message!!.contains("Token"))
        }
        assertTrue(expired)
    }

    @Test
    fun creditSummaryGradeResolutionAndCanAppealRules() {
        val tiers = listOf(
            EktaCreditTier("完美", 100, 100, 0, 0),
            EktaCreditTier("优异", 90, 99, 1, 1),
            EktaCreditTier("良好", 80, 89, 2, 2),
        )
        val summary = EktaCreditSummary(credit = 99.09, tiers = tiers)
        assertEquals("优异", summary.currentGrade)

        assertTrue(EktaCreditRecord(1L, "班会", appealStatus = 0).canAppeal)
        assertFalse(EktaCreditRecord(1L, "班会", appealStatus = 1).canAppeal)
        assertFalse(EktaCreditRecord(1L, "班会", appealStatus = 2).canAppeal)
        assertTrue(EktaCreditRecord(1L, "班会", appealStatus = 3).canAppeal)
    }

    private fun encryptedResponse(plainJson: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setBody(EktaCrypto.encrypt(plainJson))

    private fun decryptWireParam(encoded: String): JSONObject {
        val step1 = URLDecoder.decode(encoded, "UTF-8")
        val b64 = URLDecoder.decode(step1, "UTF-8").replace(" ", "+")
        return JSONObject(EktaCrypto.decrypt(b64))
    }
}
