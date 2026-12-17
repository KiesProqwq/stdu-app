package top.kiespro.stdu.data.academic

import top.kiespro.stdu.data.model.CourseBlock
import top.kiespro.stdu.data.model.CustomCourse
import top.kiespro.stdu.data.model.builtinPeriodProfiles
import top.kiespro.stdu.data.model.defaultPeriodTimes
import top.kiespro.stdu.data.model.shiftPeriods
import top.kiespro.stdu.ui.schedule.buildGreeting
import top.kiespro.stdu.ui.schedule.groupDayConflicts
import top.kiespro.stdu.ui.schedule.isBirthdayToday
import java.time.LocalDate
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher

class StduAcademicClientTest {

    @Test
    fun parseWeeksHandlesRangesAndOddEven() {
        assertEquals((1..16).toList(), StduAcademicClient.parseWeeks("1-16周"))
        assertEquals(listOf(1, 3, 5, 7), StduAcademicClient.parseWeeks("1-8周(单)"))
        assertEquals(listOf(2, 4, 6, 8), StduAcademicClient.parseWeeks("1-8周(双)"))
        assertEquals(listOf(1, 3, 5, 6, 7), StduAcademicClient.parseWeeks("1,3,5-7周"))
    }

    @Test
    fun parseTermStartHandlesSeasonalAndNumericTerms() {
        val autumn = "<div>2026-2027学年秋学期(2026-09-14至2027-01-17)</div>"
        assertEquals("2026-09-14", StduAcademicClient.parseTermStart(autumn, 2026, 1))
        assertEquals("", StduAcademicClient.parseTermStart(autumn, 2026, 2))

        val spring = "<div>2026-2027学年春学期(2027-03-01至2027-07-10)</div>"
        assertEquals("2027-03-01", StduAcademicClient.parseTermStart(spring, 2026, 2))

        val numeric = "<div>2026-2027学年1学期(2026-09-07至2027-01-17)</div>"
        assertEquals("2026-09-07", StduAcademicClient.parseTermStart(numeric, 2026, 1))
    }

    @Test
    fun rsaEncryptShapiroDecryptsBackToPlain() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(512) }
        val pair = kpg.generateKeyPair()
        val kf = java.security.KeyFactory.getInstance("RSA")
        val pubSpec = kf.getKeySpec(pair.public, RSAPublicKeySpec::class.java)
        val privSpec = kf.getKeySpec(pair.private, java.security.spec.RSAPrivateKeySpec::class.java)

        val modHex = pubSpec.modulus.toString(16)
        val expHex = pubSpec.publicExponent.toString(16)
        val encryptedHex = StduAcademicClient.rsaEncryptShapiro(expHex, modHex, "secret123".reversed())
        val decryptedBig = BigInteger(encryptedHex.trim(), 16).modPow(privSpec.privateExponent, privSpec.modulus)

        // Rebuild little-endian 16-bit chars
        val chars = StringBuilder()
        var tmp = decryptedBig
        val mask = BigInteger.valueOf(0xFFFFL)
        while (tmp > BigInteger.ZERO) {
            val word = tmp.and(mask).toInt()
            val lo = word and 0xFF
            val hi = (word shr 8) and 0xFF
            if (lo != 0) chars.append(lo.toChar())
            if (hi != 0) chars.append(hi.toChar())
            tmp = tmp.shiftRight(16)
        }
        assertEquals("secret123", chars.toString().reversed())
    }

    @Test
    fun builtinProfilesInclude800And810() {
        val profiles = builtinPeriodProfiles()
        assertEquals(2, profiles.size)

        // 校本部作息（13 节）
        val benbu = profiles[0]
        assertEquals("校本部作息（08:00）", benbu.name)
        assertEquals(13, benbu.periods.size)
        assertEquals("08:00", benbu.periods[0].startText())
        assertEquals("08:45", benbu.periods[0].endText())
        assertEquals("11:30", benbu.periods[4].startText())
        assertEquals("12:15", benbu.periods[4].endText())
        assertEquals("14:00", benbu.periods[5].startText())
        assertEquals("14:45", benbu.periods[5].endText())
        assertEquals("17:30", benbu.periods[9].startText())
        assertEquals("18:15", benbu.periods[9].endText())
        assertEquals("19:00", benbu.periods[10].startText())
        assertEquals("19:45", benbu.periods[10].endText())
        assertEquals("20:40", benbu.periods[12].startText())
        assertEquals("21:25", benbu.periods[12].endText())

        // 龙山校区作息（11 节）
        val longshan = profiles[1]
        assertEquals("龙山校区作息（08:10）", longshan.name)
        assertEquals(11, longshan.periods.size)
        assertEquals("08:10", longshan.periods[0].startText())
        assertEquals("08:55", longshan.periods[0].endText())
        assertEquals("10:50", longshan.periods[3].startText())
        assertEquals("11:35", longshan.periods[3].endText())
        assertEquals("14:00", longshan.periods[4].startText())
        assertEquals("14:45", longshan.periods[4].endText())
        assertEquals("16:40", longshan.periods[7].startText())
        assertEquals("17:25", longshan.periods[7].endText())
        assertEquals("19:00", longshan.periods[8].startText())
        assertEquals("19:45", longshan.periods[8].endText())
        assertEquals("20:40", longshan.periods[10].startText())
        assertEquals("21:25", longshan.periods[10].endText())
    }

    @Test
    fun fetchScheduleViaCasAndSsoRoundTrip() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(512) }
        val pair = kpg.generateKeyPair()
        val pubSpec = java.security.KeyFactory.getInstance("RSA")
            .getKeySpec(pair.public, RSAPublicKeySpec::class.java)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/xtgl/login_slogin.html") -> MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", "/cas/login?service=http://jw")
                    path.startsWith("/cas/login") && request.method == "GET" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""<form id="fm1" action="login?v=1" method="post"><input type="hidden" name="execution" value="exec-1"/></form>""")
                    path.startsWith("/cas/v2/getKaptchaStatus") -> MockResponse().setBody("false")
                    path.startsWith("/cas/v2/getPubKey") -> MockResponse()
                        .setBody("""{"modulus":"${pubSpec.modulus.toString(16)}","exponent":"${pubSpec.publicExponent.toString(16)}"}""")
                    path.startsWith("/cas/login") && request.method == "POST" -> MockResponse()
                        .setResponseCode(302)
                        .addHeader("Set-Cookie", "wengine_new_ticket=abc; Path=/")
                        .addHeader("Location", "/xtgl/login_slogin.html")
                    path.startsWith("/sso/zfiotlogin") -> MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", "/xtgl/index_initMenu.html?jsdm=xs")
                    path.startsWith("/xtgl/index_initMenu.html") -> MockResponse()
                        .setBody("<html><body>20264043 退出</body></html>")
                    path.startsWith("/kbcx/xskbcx_cxXsKb.html") -> MockResponse()
                        .setBody(
                            """
                            {
                              "xsxx": {"XM": "测试同学", "BJMC": "信2608-2"},
                              "kbList": [
                                {"kcmc":"线性代数","cdmc":"新教D201","xqmc":"龙山校区","xm":"张君","zcd":"1-16周","xqj":"1","jcs":"1-2"},
                                {"kcmc":"大学英语","cdmc":"新教A102","xqmc":"龙山校区","xm":"李老师","zcd":"1-8周(单)","xqj":"3","jcs":"11-13"}
                              ]
                            }
                            """.trimIndent()
                        )
                    path.startsWith("/xtgl/index_cxAreaFive.html") -> MockResponse()
                        .setBody("<div>2026-2027学年秋学期(2026-09-14至2027-01-17)</div>")
                    path.startsWith("/xsxxxggl/xsgrxxwh_cxXsgrxx.html") -> MockResponse()
                        .setBody(
                            """
                            <div class="form-group">
                              <label class="col-sm-4 control-label">出生日期：</label>
                              <div class="col-sm-8" id="col_csrq">
                                <p class="form-control-static">2005-12-01</p>
                              </div>
                            </div>
                            """.trimIndent()
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().removeSuffix("/")
            val client = StduAcademicClient(defaultBaseUrl = base)
            val result = client.fetchSchedule(
                "20264043",
                "pass123",
                2026,
                1,
                wantTermStart = true,
                wantBirthday = true,
                baseUrl = base,
            )
            assertEquals("测试同学", result.schedule.student.name)
            assertEquals("2005-12-01", result.schedule.student.birthday)
            assertEquals(2, result.schedule.courses.size)
            assertEquals("2026-09-14", result.termStartText)
            assertEquals(13, result.schedule.courses[1].endPeriod)
            assertEquals(listOf(1, 3, 5, 7), result.schedule.courses[1].weeks)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun fetchScheduleViaDirectZfsoftFallback() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pair = kpg.generateKeyPair()
        val pubSpec = java.security.KeyFactory.getInstance("RSA")
            .getKeySpec(pair.public, RSAPublicKeySpec::class.java)
        val modB64 = Base64.getEncoder().encodeToString(pubSpec.modulus.toByteArray())
        val expB64 = Base64.getEncoder().encodeToString(pubSpec.publicExponent.toByteArray())

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "GET" -> MockResponse()
                        .setBody("""<input id="csrftoken" name="csrftoken" value="csrf-123"/>""")
                    path.startsWith("/xtgl/login_getPublicKey.html") -> MockResponse()
                        .setBody("""{"modulus":"$modB64","exponent":"$expB64"}""")
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "POST" -> {
                        val body = request.body.readUtf8()
                        assertTrue(body.contains("yhm=20264043"))
                        // Also verify cipher decrypts cleanly
                        val encParam = body.split("&").first { it.startsWith("mm=") }.removePrefix("mm=")
                        val cipherBytes = Base64.getDecoder().decode(java.net.URLDecoder.decode(encParam, "UTF-8"))
                        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, pair.private) }
                        assertEquals("pass123", String(cipher.doFinal(cipherBytes)))
                        MockResponse().setBody("""<html>value="20264043"</html>""")
                    }
                    path.startsWith("/kbcx/xskbcx_cxXsKb.html") -> MockResponse()
                        .setBody("""{"xsxx":{"XM":"测试同学","BJMC":"信2608-2"},"kbList":[{"kcmc":"高等数学","cdmc":"A101","xqmc":"本部","xm":"王老师","zcd":"1-16周","xqj":"2","jcs":"3-4"}]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().removeSuffix("/")
            val client = StduAcademicClient(defaultBaseUrl = base)
            val result = client.fetchSchedule("20264043", "pass123", 2026, 1, wantTermStart = false, baseUrl = base)
            assertEquals(1, result.schedule.courses.size)
            assertEquals("高等数学", result.schedule.courses[0].name)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun parseGradesAndSummaryCalculatesWeightedGpa() {
        val raw = JSONObject(
            """
            {
              "items": [
                {"kcmc":"高等数学AI","kch":"M101","kcxzmc":"必修课","xf":"5.0","cj":"90","bfzcj":"90","jd":"4.0","jsxm":"孙秋杰","khfsmc":"考试","ksxz":"正常考试","kkbmmc":"数理系","xnm":"2026","xqm":"3","xnmmc":"2026-2027","xqmmc":"1"},
                {"kcmc":"程序设计基础B","kch":"C102","kcxzmc":"必修课","xf":"3.0","cj":"80","bfzcj":"80","jd":"3.0","jsxm":"霍磊","khfsmc":"考试","ksxz":"正常考试","kkbmmc":"信息学院","xnm":"2026","xqm":"3"},
                {"kcmc":"线性代数","kch":"M102","kcxzmc":"必修课","xf":"2.0","cj":"不及格","bfzcj":"52","jd":"0","jsxm":"张君","khfsmc":"考试","ksxz":"正常考试","xnm":"2026","xqm":"3"}
              ]
            }
            """.trimIndent()
        )
        val grades = StduAcademicClient.parseGrades(raw)
        assertEquals(3, grades.size)
        val failed = grades.first { it.courseName == "线性代数" }
        assertFalse(failed.passed)

        val summary = summarizeGrades(grades)
        assertEquals(3, summary.totalCount)
        assertEquals(2, summary.passedCount)
        assertEquals(8.0, summary.totalCredits, 0.001)
        // (5*4.0 + 3*3.0 + 2*0.0) / 10 = 2.90
        assertEquals(2.90, summary.weightedGpa ?: 0.0, 0.001)
        // (5*90 + 3*80 + 2*52) / 10 = 79.4
        assertEquals(79.4, summary.weightedAvgScore ?: 0.0, 0.01)
    }

    @Test
    fun bitmasksAndEmptyClassroomParsingFilterVirtualRooms() {
        assertEquals(1L, weekBitmask(1))
        assertEquals(256L, weekBitmask(9))
        assertEquals(3L, periodsBitmask(setOf(1, 2)))
        assertEquals(48L, periodsBitmask(setOf(5, 6)))

        val metaJson = JSONObject(
            """{"lhList":[{"JXLDM":"36","JXLMC":"新教A"},{"JXLDM":"0102","JXLMC":"虚拟"},{"JXLDM":"wlh","JXLMC":"无楼号"}],"jcList":[{},{},{},{},{},{},{},{},{},{},{}]}"""
        )
        val meta = StduAcademicClient.parseCampusClassroomMeta("2", metaJson)
        assertEquals(11, meta.maxPeriod)
        assertEquals(listOf("", "36"), meta.buildings.map { it.id })

        val roomsJson = JSONObject(
            """
            {
              "items": [
                {"cd_id":"1723","cdmc":"新教D504","jxlmc":"新教D","lch":"5","xqmc":"龙山校区","cdlbmc":"普通教室","zws":"25","kszws1":"0","bz":" "},
                {"cd_id":"v1","cdmc":"土木实习教室","jxlmc":"虚拟","lch":"1","xqmc":"本部","cdlbmc":"其他","zws":"0","bz":"虚拟教室"}
              ]
            }
            """.trimIndent()
        )
        val rooms = StduAcademicClient.parseEmptyClassrooms(roomsJson)
        assertEquals(1, rooms.size)
        assertEquals("新教D504", rooms[0].name)
        assertEquals(25, rooms[0].seats)
    }

    @Test
    fun fetchGradesAndEmptyClassroomsReuseSession() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pair = kpg.generateKeyPair()
        val pubSpec = java.security.KeyFactory.getInstance("RSA")
            .getKeySpec(pair.public, RSAPublicKeySpec::class.java)
        val modB64 = Base64.getEncoder().encodeToString(pubSpec.modulus.toByteArray())
        val expB64 = Base64.getEncoder().encodeToString(pubSpec.publicExponent.toByteArray())

        var loginCount = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "GET" -> MockResponse()
                        .setBody("""<input id="csrftoken" name="csrftoken" value="csrf-abc"/>""")
                    path.startsWith("/xtgl/login_getPublicKey.html") -> MockResponse()
                        .setBody("""{"modulus":"$modB64","exponent":"$expB64"}""")
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "POST" -> {
                        loginCount++
                        MockResponse().addHeader("Set-Cookie", "JSESSIONID=s1; Path=/")
                            .setBody("""<html>value="20264043"</html>""")
                    }
                    path.startsWith("/cjcx/cjcx_cxDgXscj.html") -> MockResponse()
                        .setBody("""{"items":[{"kcmc":"大学英语Ⅰ","xf":"3.0","cj":"89","bfzcj":"89","jd":"3.9","xnm":"2026","xqm":"3"}]}""")
                    path.startsWith("/cdjy/cdjy_cxKxcdlb.html") -> {
                        val form = request.body.readUtf8()
                        assertTrue(form.contains("xqh_id=2"))
                        assertTrue(form.contains("zcd=256"))
                        assertTrue(form.contains("jcd=3"))
                        MockResponse().setBody("""{"items":[{"cd_id":"101","cdmc":"新教A201","jxlmc":"新教A","lch":"2","xqmc":"龙山校区","cdlbmc":"多媒体","zws":"120"}]}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().removeSuffix("/")
            val client = StduAcademicClient(defaultBaseUrl = base)
            val grades = client.fetchGrades("20264043", "pass123", baseUrl = base)
            assertEquals(1, grades.size)
            assertEquals("大学英语Ⅰ", grades[0].courseName)

            val rooms = client.fetchEmptyClassrooms(
                "20264043",
                "pass123",
                EmptyClassroomQuery(campusId = "2", xnm = 2026, term = 1, week = 9, dayOfWeek = 1, periods = setOf(1, 2)),
                baseUrl = base,
            )
            assertEquals(1, rooms.size)
            assertEquals("新教A201", rooms[0].name)
            assertEquals(1, loginCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun parseBirthdayHandlesZfsoftFormatsWithoutBleeding() {
        val colStatic = """
            <div class="form-group">
              <label class="col-sm-4 control-label">出生日期：</label>
              <div class="col-sm-8" id="col_csrq"><p class="form-control-static">2005-6-5</p></div>
            </div>
        """.trimIndent()
        assertEquals("2005-06-05", StduAcademicClient.parseBirthday(colStatic))

        val inputField = """<input type="text" id="csrq" name="csrq" value="2004/03/19"/>"""
        assertEquals("2004-03-19", StduAcademicClient.parseBirthday(inputField))

        val tableCell = """<tr><th>出生日期：</th><td>20031108</td><th>入学日期</th><td>2022-09-01</td></tr>"""
        assertEquals("2003-11-08", StduAcademicClient.parseBirthday(tableCell))

        val jsonField = """{"xm":"张新钰","csrq":"2005年12月1日"}"""
        assertEquals("2005-12-01", StduAcademicClient.parseBirthday(jsonField))

        // Empty csrq must not bleed into the next form-group date (e.g. enrollment date).
        val emptyFollowedByEnrollment = """
            <div class="form-group">
              <label class="col-sm-4 control-label">出生日期：</label>
              <div class="col-sm-8" id="col_csrq"><p class="form-control-static"></p></div>
            </div>
            <div class="form-group">
              <label class="col-sm-4 control-label">入学日期：</label>
              <div class="col-sm-8" id="col_rxrq"><p class="form-control-static">2024-09-01</p></div>
            </div>
        """.trimIndent()
        assertEquals("", StduAcademicClient.parseBirthday(emptyFollowedByEnrollment))
    }

    @Test
    fun buildGreetingUsesFullNameAndBirthdayCake() {
        val today = LocalDate.of(2026, 12, 1)
        assertTrue(isBirthdayToday("2005-12-01", today))
        assertFalse(isBirthdayToday("2005-12-02", today))
        assertFalse(isBirthdayToday("", today))

        // Full name (3+ chars) is no longer truncated to last 2 chars; no trailing period.
        assertEquals("🌞" to "上午好，张新钰", buildGreeting("张新钰", "2005-05-20", 10, today))
        assertEquals("🌤️" to "下午好，同学", buildGreeting("  ", "", 15, today))

        // Birthday always overrides icon and greeting text with real student name regardless of showName/customName.
        assertEquals("🎂" to "生日快乐，张新钰", buildGreeting("张新钰", "2005-12-01", 10, today))
        assertEquals("🎂" to "生日快乐，同学", buildGreeting("", "2005-12-01", 23, today))
        assertEquals("🎂" to "生日快乐，张新钰", buildGreeting("张新钰", "2005-12-01", 10, today, showName = false, customName = "小铁"))
        assertEquals("🎂" to "生日快乐，张新钰", buildGreeting("张新钰", "2005-12-01", 10, today, showName = true, customName = "小铁"))

        // Hiding name omits any personal name from normal time greetings.
        assertEquals("🍃" to "午安", buildGreeting("张新钰", "2005-05-20", 12, today, showName = false))
        assertEquals("🍃" to "午安", buildGreeting("张新钰", "2005-05-20", 12, today, showName = false, customName = "小铁"))

        // Custom name overrides student name when shown; blank custom name falls back to student name.
        assertEquals("🍃" to "午安，小铁", buildGreeting("张新钰", "2005-05-20", 12, today, showName = true, customName = "  小铁 "))
        assertEquals("🍃" to "午安，张新钰", buildGreeting("张新钰", "2005-05-20", 12, today, showName = true, customName = "   "))
    }

    @Test
    fun weChatQrAndPollParsingHandlesAllStates() {
        val html = """<img class="qrcode" src="/connect/qrcode/091edWZR14HE1w3u" />"""
        assertEquals("091edWZR14HE1w3u", StduAcademicClient.extractWeChatUuid(html))
        assertEquals(StduAcademicClient.WeChatPollResult.Waiting, StduAcademicClient.parseWeChatPollBody("window.wx_errcode=408;window.wx_code='';"))
        assertEquals(StduAcademicClient.WeChatPollResult.Scanned, StduAcademicClient.parseWeChatPollBody("window.wx_errcode=404;window.wx_code='';"))
        assertEquals(
            StduAcademicClient.WeChatPollResult.Confirmed("081abcXYZ"),
            StduAcademicClient.parseWeChatPollBody("window.wx_errcode=405;window.wx_code='081abcXYZ';"),
        )
        assertEquals(StduAcademicClient.WeChatPollResult.Expired, StduAcademicClient.parseWeChatPollBody("window.wx_errcode=402;window.wx_code='';"))
        assertEquals(StduAcademicClient.WeChatPollResult.Cancelled, StduAcademicClient.parseWeChatPollBody("window.wx_errcode=403;window.wx_code='';"))
    }

    @Test
    fun cookieSessionSupportsPasswordlessScheduleSync() {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val cookie = request.getHeader("Cookie").orEmpty()
                return when {
                    path.startsWith("/sso/zfiotlogin") && cookie.contains("TGC=ticket123") ->
                        MockResponse().setResponseCode(200).setBody("""<html><input id="sessionUserKey" value="20264043"/>退出</html>""")
                    path.startsWith("/kbcx/xskbcx_cxXsKb.html") && cookie.contains("TGC=ticket123") ->
                        MockResponse().setBody("""{"xsxx":{"XM":"扫码同学","XH":"20264043"},"kbList":[{"kcmc":"高等数学","cdmc":"新教A101","xqmc":"龙山校区","xm":"王老师","zcd":"1-16周","xqj":"1","jcs":"1-2"}]}""")
                    else -> MockResponse().setResponseCode(401).setBody("unauthorized")
                }
            }
        }
        server.start()
        try {
            val base = server.url("").toString().removeSuffix("/")
            val client1 = StduAcademicClient()
            val sso = client1.completeWebViewLogin(
                domainCookies = mapOf(base to "TGC=ticket123; JSESSIONID=sid1"),
                baseUrl = base,
            )
            assertEquals("20264043", sso.account)
            assertTrue(sso.seededServices.contains("正方教务"))
            assertTrue(sso.cookiesJson.contains("ticket123"))

            // Cold-start client restores encrypted cookie JSON and fetches schedule with empty password.
            val client2 = StduAcademicClient()
            client2.restoreCookiesIfNeeded(sso.account, sso.cookiesJson)
            val res = client2.fetchSchedule(account = sso.account, password = "", year = 2026, term = 1, baseUrl = base)
            assertEquals("扫码同学", res.schedule.student.name)
            assertEquals(1, res.schedule.courses.size)
            assertEquals("高等数学", res.schedule.courses.first().name)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun parseSectionsAndScheduleKeepMultiSegmentsRetakesAndNestedConflicts() {
        assertEquals(listOf(1 to 2, 5 to 6), StduAcademicClient.parseSections("1-2,5-6"))
        assertEquals(listOf(1 to 3), StduAcademicClient.parseSections("1-2-3"))
        assertEquals(listOf(3 to 3, 7 to 8, 10 to 11), StduAcademicClient.parseSections("3；7-8、10-11"))

        val raw = JSONObject(
            """
            {
              "xsxx": {"XM": "测试同学", "BJMC": "信2608-2"},
              "kbList": [
                {"kcmc":"物理实验","cdmc":"实验楼201","xqmc":"本部","xm":"赵老师","zcd":"1-4周","xqj":"1","jcs":"1-2,5-6","jxbmc":"物理实验-01"},
                {"kcmc":"物理实验","cdmc":"实验楼201","xqmc":"本部","xm":"赵老师","zcd":"9-12周","xqj":"1","jcs":"1-2","jxbmc":"物理实验-01"},
                [
                  {"kcmc":"高等数学","cdmc":"新教A101","xqmc":"龙山校区","xm":"王老师","zcd":"1-16周","xqj":"1","jcs":"1-2","jxbmc":"高数-重修1班","cxbj":"1"},
                  {"kcmc":"线性代数","cdmc":"新教B202","xqmc":"龙山校区","xm":"张老师","zcd":"1-16周","xqj":"1","jcs":"2-3","jxbmc":"线代-01"}
                ]
              ]
            }
            """.trimIndent()
        )
        val parsed = StduAcademicClient.parseSchedule(raw, "20264043", 2026, 1)
        assertEquals(4, parsed.courses.size)

        val exp12 = parsed.courses.first { it.name == "物理实验" && it.startPeriod == 1 }
        assertEquals(listOf(1, 2, 3, 4, 9, 10, 11, 12), exp12.weeks)
        assertEquals("1-4周 9-12周", exp12.weeksText)
        assertTrue(parsed.courses.any { it.name == "物理实验" && it.startPeriod == 5 && it.endPeriod == 6 })

        val retake = parsed.courses.first { it.name == "高等数学" }
        assertTrue("重修" in retake.className)

        // Conflict grouping clusters chained overlaps (1-2 with 2-3) and puts official courses before custom courses.
        val custom = CustomCourse(
            name = "自习",
            dayOfWeek = 1,
            startPeriod = 1,
            endPeriod = 2,
            startWeek = 1,
            endWeek = 16,
        ).toCourseBlock()
        assertTrue(custom.isCustom)
        val groups = groupDayConflicts(parsed.courses + custom)
        assertEquals(2, groups.size)
        val conflict = groups[0]
        assertTrue(conflict.hasConflict)
        assertEquals(1, conflict.startPeriod)
        assertEquals(3, conflict.endPeriod)
        assertEquals(4, conflict.courses.size)
        assertFalse(conflict.primary.isCustom)
        assertTrue(conflict.courses.last().isCustom)
        assertFalse(groups[1].hasConflict)
    }

    @Test
    fun zfsoftWrongPasswordWithPrefilledAccountAndNestedTipsThrowsOnce() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pair = kpg.generateKeyPair()
        val pubSpec = java.security.KeyFactory.getInstance("RSA")
            .getKeySpec(pair.public, RSAPublicKeySpec::class.java)
        val modB64 = Base64.getEncoder().encodeToString(pubSpec.modulus.toByteArray())
        val expB64 = Base64.getEncoder().encodeToString(pubSpec.publicExponent.toByteArray())

        var postCount = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "GET" -> MockResponse()
                        .setBody("""<input id="csrftoken" name="csrftoken" value="csrf-123"/>""")
                    path.startsWith("/xtgl/login_getPublicKey.html") -> MockResponse()
                        .setBody("""{"modulus":"$modB64","exponent":"$expB64"}""")
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "POST" -> {
                        postCount++
                        MockResponse().setBody(
                            """
                            <html><body>
                              <input name="csrftoken" value="csrf-new"/>
                              <input name="yhm" value="20264043"/>
                              <p id="tips" class="bg_danger"><span class="glyphicon"></span>用户名或密码不正确，请重新输入！</p>
                            </body></html>
                            """.trimIndent()
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().removeSuffix("/")
            val client = StduAcademicClient(defaultBaseUrl = base)
            val err = org.junit.Assert.assertThrows(StduAcademicClient.AuthenticationException::class.java) {
                client.fetchSchedule("20264043", "wrongpass", 2026, 1, baseUrl = base)
            }
            assertEquals("用户名或密码不正确，请重新输入！", err.message)
            assertEquals(1, postCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun casWrongPasswordWithArbitraryMessageDoesNotRetryAndExpiredSessionReloginsOnce() {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }
        val pair = kpg.generateKeyPair()
        val pubSpec = java.security.KeyFactory.getInstance("RSA")
            .getKeySpec(pair.public, RSAPublicKeySpec::class.java)
        val modB64 = Base64.getEncoder().encodeToString(pubSpec.modulus.toByteArray())
        val expB64 = Base64.getEncoder().encodeToString(pubSpec.publicExponent.toByteArray())

        // Verify nested CAS error extraction without keyword reliance
        val casHtml = """<div id="errormsg"><span></span>口令校验未通过&nbsp;(剩余2次)</div>"""
        assertEquals("口令校验未通过 (剩余2次)", StduAcademicClient.extractCasError(casHtml))

        // Verify expired session triggers single automatic re-login
        var loginCount = 0
        var kbCalls = 0
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "GET" -> MockResponse()
                        .setBody("""<input id="csrftoken" name="csrftoken" value="csrf-123"/>""")
                    path.startsWith("/xtgl/login_getPublicKey.html") -> MockResponse()
                        .setBody("""{"modulus":"$modB64","exponent":"$expB64"}""")
                    path.startsWith("/xtgl/login_slogin.html") && request.method == "POST" -> {
                        loginCount++
                        MockResponse().setBody("""<html><body>index_initMenu 退出</body></html>""")
                    }
                    path.startsWith("/kbcx/xskbcx_cxXsKb.html") -> {
                        kbCalls++
                        if (kbCalls == 2) {
                            MockResponse().setBody("""<html>login page</html>""")
                        } else {
                            MockResponse().setBody("""{"xsxx":{"XM":"测试同学"},"kbList":[{"kcmc":"高数","cdmc":"A101","xqmc":"本部","xm":"王老师","zcd":"1-16周","xqj":"1","jcs":"1-2"}]}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().removeSuffix("/")
            val client = StduAcademicClient(defaultBaseUrl = base)
            client.fetchSchedule("20264043", "pass123", 2026, 1, baseUrl = base)
            assertEquals(1, loginCount)
            // Second call gets non-JSON (session expired), re-logins once, then succeeds on 3rd kb call.
            val refreshed = client.fetchSchedule("20264043", "pass123", 2026, 1, baseUrl = base)
            assertEquals(2, loginCount)
            assertEquals(3, kbCalls)
            assertEquals(1, refreshed.schedule.courses.size)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun diffScheduleReportsExactChangedSlotForMultiSlotCourse() {
        val unchanged = CourseBlock("高等数学", "新教A101", "王老师", "本部", 1, 1, 2, listOf(1, 2), "1-2周")
        val oldSlot = CourseBlock("高等数学", "新教A101", "王老师", "本部", 3, 5, 6, listOf(1, 2), "1-2周")
        val newSlot = CourseBlock("高等数学", "新教B305", "王老师", "本部", 4, 7, 8, listOf(1, 2), "1-2周")
        val oldSchedule = top.kiespro.stdu.data.model.CachedSchedule(xnm = 2026, term = 1, courses = listOf(unchanged, oldSlot))
        val newSchedule = top.kiespro.stdu.data.model.CachedSchedule(xnm = 2026, term = 1, courses = listOf(unchanged, newSlot))

        val changes = ScheduleRepository.diffSchedule(oldSchedule, newSchedule, now = 1000L)
        assertEquals(1, changes.size)
        assertEquals(top.kiespro.stdu.data.model.ChangeType.CHANGED, changes[0].type)
        assertTrue(changes[0].detail.contains("周三 5-6节 · 新教A101"))
        assertTrue(changes[0].detail.contains("周四 7-8节 · 新教B305"))
    }
}
