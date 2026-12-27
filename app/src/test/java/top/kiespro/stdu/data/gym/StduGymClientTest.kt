package top.kiespro.stdu.data.gym

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StduGymClientTest {

    @Test
    fun casRedirectFlowAndBookingLifecycleWorkEndToEnd() {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val client = StduGymClient(
                baseUrl = base,
                clientBuilder = { OkHttpClient.Builder() },
            )

            // 1) /api/cas/login -> 307 -> /wxh5/login?cas_token=...
            server.enqueue(
                MockResponse()
                    .setResponseCode(307)
                    .setHeader(
                        "Location",
                        "$base/wxh5/login?cas_token=tok123.sig&cas_user=%E6%B5%8B%E8%AF%95%E5%90%8C%E5%AD%A6&cas_role=2&cas_identity=1&cas_unit_name=%E4%BF%A1%E6%81%AF%E5%AD%A6%E9%99%A2",
                    ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("<html>ok</html>"))

            // 2) /api/rules/opening
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "code": 0,
                          "message": "ok",
                          "data": {
                            "booking_days": 3,
                            "open_time": "07:00",
                            "open_start": "08:00",
                            "open_end": "21:30",
                            "season": "winter",
                            "bookable_dates": ["2026-12-27", "2026-12-28"],
                            "max_slots_per_booking": 4,
                            "max_per_week": 3,
                            "cancel_before_hours": 1,
                            "ban_days": 15,
                            "entry_advance_minutes": 30
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            // 3) POST /api/reservations
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """
                        {
                          "code": 0,
                          "message": "预约成功",
                          "data": {
                            "id": 9801,
                            "no": "YY202612280001",
                            "venue_name": "羽毛球8号场",
                            "venue_type": 1,
                            "date": "2026-12-28",
                            "start_time": "18:30",
                            "end_time": "19:30",
                            "status": "booked",
                            "people": 1,
                            "cancellable": true,
                            "is_companion": false,
                            "companions": [{"id": 103, "username": "20260003", "name": "李明"}]
                          }
                        }
                        """.trimIndent(),
                    ),
            )

            // 4) DELETE /api/reservations/9801
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"code":0,"message":"已取消","data":null}"""),
            )

            val rules = client.fetchOpeningRules(account = "20260001")
            assertEquals(3, rules.bookingDays)
            assertEquals(1, rules.cancelBeforeHours)
            assertEquals(listOf("2026-12-27", "2026-12-28"), rules.bookableDates)

            val created = client.createReservation(
                account = "20260001",
                venueId = 8,
                date = "2026-12-28",
                startTime = "18:30",
                durationSlots = 2,
                slotTimes = listOf("18:30", "19:00"),
                companionIds = listOf(103),
                idempotencyKey = "idem-uuid-1",
            )
            assertEquals(9801, created.id)
            assertEquals("羽毛球8号场", created.venueName)
            assertEquals(1, created.companions.size)

            client.cancelReservation(account = "20260001", reservationId = 9801)

            // Verify recorded HTTP requests
            assertEquals("/api/cas/login", server.takeRequest().path)
            assertTrue(server.takeRequest().path!!.startsWith("/wxh5/login?cas_token=tok123.sig"))

            val rulesReq = server.takeRequest()
            assertEquals("/api/rules/opening", rulesReq.path)
            assertEquals("Bearer tok123.sig", rulesReq.getHeader("Authorization"))

            val postReq = server.takeRequest()
            assertEquals("POST", postReq.method)
            assertEquals("/api/reservations", postReq.path)
            assertEquals("idem-uuid-1", postReq.getHeader("Idempotency-Key"))
            val payload = JSONObject(postReq.body.readUtf8())
            assertEquals(8, payload.getInt("venue_id"))
            assertEquals(2, payload.getInt("duration_slots"))
            assertEquals(1, payload.getInt("people"))
            assertEquals(103, payload.getJSONArray("companion_ids").getInt(0))

            val delReq = server.takeRequest()
            assertEquals("DELETE", delReq.method)
            assertEquals("/api/reservations/9801", delReq.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun bannedErrorCode1001ThrowsGymBannedExceptionWithUntilTime() {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("").toString().trimEnd('/')
            val client = StduGymClient(baseUrl = base, clientBuilder = { OkHttpClient.Builder() })

            server.enqueue(
                MockResponse()
                    .setResponseCode(307)
                    .setHeader("Location", "$base/wxh5/login?cas_token=tok.ban&cas_identity=1"),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"code":1001,"message":"您已被限制预约","data":{"ban_until":"2027-01-10 00:00"}}"""),
            )

            try {
                client.fetchAvailability("20260001", date = "2026-12-28", sport = GymSportType.BADMINTON)
                fail("Expected GymBannedException")
            } catch (e: GymBannedException) {
                assertEquals("2027-01-10 00:00", e.banUntil)
            }
        } finally {
            server.shutdown()
        }
    }
}
