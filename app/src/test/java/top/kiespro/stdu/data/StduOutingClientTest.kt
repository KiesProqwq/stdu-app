package top.kiespro.stdu.data

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.local.OutingStore
import top.kiespro.stdu.data.model.OutingFormDraft
import top.kiespro.stdu.data.model.OutingPreset
import top.kiespro.stdu.data.model.OutingRecord
import java.net.URLDecoder
import java.nio.file.Files
import java.time.LocalDateTime

class StduOutingClientTest {

    @Test
    fun findOutingService_matchesRealPortalDirectoryEntry() {
        val raw = JSONObject(
            """
            {
              "error_code": 0,
              "data": [
                {
                  "fwid": "016abaa7f97943ce96e1b35913cb5697",
                  "fwmc": "请假申请",
                  "fwdz": "https://xgxt.stdu.edu.cn/zftal-xgxt-web/teacher/xtgl/index/check.zf?service=https://xgxt.stdu.edu.cn/service/bszn?id=A933A421FF515A64E0538713470AF868"
                },
                {
                  "fwid": "d0c31488770a4f77acd5155e8fdff1a7",
                  "fwmc": "外出登记",
                  "fwmcyw": "waichudengji",
                  "fwlbmcs": "学生管理",
                  "slbmmcs": "学生处",
                  "fwdz": "https://xgxt.stdu.edu.cn/zftal-xgxt-web/teacher/xtgl/index/check.zf?service=https://xgxt.stdu.edu.cn/information/1/wcdj"
                }
              ]
            }
            """.trimIndent(),
        )
        val item = StduOutingClient.findOutingService(raw)
        assertNotNull(item)
        assertEquals("d0c31488770a4f77acd5155e8fdff1a7", item!!.fwid)
        assertEquals("外出登记", item.fwmc)
        assertTrue(item.fwdz.endsWith("/information/1/wcdj"))
    }

    @Test
    fun validateInputs_enforcesHardServerRules() {
        assertNull(StduOutingClient.validateInputs("06:00:00", "21:59:59", "买饭", "门口"))
        assertNull(StduOutingClient.validateInputs("16:20:06", "16:29:54", "买饭", "门口"))

        assertNotNull(StduOutingClient.validateInputs("05:59:59", "08:00:00", "买饭", "门口"))
        assertNotNull(StduOutingClient.validateInputs("16:00:00", "22:00:00", "买饭", "门口"))
        assertNotNull(StduOutingClient.validateInputs("16:30:00", "16:30:00", "买饭", "门口"))
        assertNotNull(StduOutingClient.validateInputs("17:00:00", "16:30:00", "买饭", "门口"))
        assertNotNull(StduOutingClient.validateInputs("16:00:00", "17:00:00", "   ", "门口"))
        assertNotNull(StduOutingClient.validateInputs("16:00:00", "17:00:00", "买饭", ""))
    }

    @Test
    fun parseFormDraft_masksSensitiveInfoAndBuildsExactSubmitPayload() {
        val formJson = JSONObject(
            """
            {
              "code": 0,
              "data": {
                "formCode": "wcdj",
                "formId": "D9D85A9A28802F65E0534B1D470A9B5E",
                "saveUrl": "/form-manage/add/{bizCode}.zf",
                "groupFields": [
                  {
                    "groupCode": "xsjbxx",
                    "fields": [
                      {"fieldCode": "xh", "defaultValue": "20264043"},
                      {"fieldCode": "xm", "defaultValue": "高新钰"},
                      {"fieldCode": "xb", "defaultValue": "1", "defaultLabel": ["男性"]},
                      {"fieldCode": "zjhm", "defaultValue": "140303200701080094"},
                      {"fieldCode": "nj", "defaultValue": "2026"},
                      {"fieldCode": "bmdm", "defaultValue": "210", "defaultLabel": ["信息科学与技术学院"]},
                      {"fieldCode": "zydm", "defaultValue": "21008", "defaultLabel": ["电子信息工程"]},
                      {"fieldCode": "bjdm", "defaultValue": "21008070126082", "defaultLabel": ["信2608-2"]},
                      {"fieldCode": "zzmmdm", "defaultValue": "03", "defaultLabel": ["中国共产主义青年团团员"]},
                      {"fieldCode": "sjhm", "defaultValue": "13044479347"},
                      {"fieldCode": "yld", "defaultValue": "1022", "defaultLabel": ["新校区4号楼"]},
                      {"fieldCode": "yqs", "defaultValue": "513"}
                    ]
                  },
                  {
                    "groupCode": "xswcxx",
                    "fields": [
                      {"fieldCode": "xn", "defaultValue": "2026-2027"},
                      {"fieldCode": "xq", "defaultValue": "01", "defaultLabel": ["第一学期"]},
                      {"fieldCode": "wxts", "defaultValue": "龙山校区当日外出需要当天通过外出登记进行报备"},
                      {"fieldCode": "qjsq", "defaultValue": "https://xgxt.stdu.edu.cn/apply/qjsq"},
                      {"fieldCode": "sqsj", "editType": "datetime", "defaultValue": "now"}
                    ]
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        val fixedNow = LocalDateTime.of(2026, 12, 8, 16, 9, 47)
        val draft = StduOutingClient.parseFormDraft(formJson, now = fixedNow)
        assertEquals("/form-manage/add/wcdj.zf", draft.saveUrl)
        assertEquals("20264043", draft.studentId)
        assertEquals("高新钰", draft.name)
        assertEquals("140303********0094", draft.idCardMasked)
        assertEquals("130****9347", draft.phoneMasked)
        assertEquals("信息科学与技术学院", draft.collegeLabel)
        assertEquals("2026-12-08 16:09:47", draft.applyTime)

        val payload = StduOutingClient.buildSubmitParams(
            draft = draft,
            departTime = "16:20:06",
            returnTime = "16:29:54",
            reason = "买饭",
            destination = "门口",
            now = fixedNow,
        )
        assertEquals("20264043", payload["xh"])
        assertEquals("03", payload["zzmmdm"])
        assertEquals("1022", payload["yld"])
        assertEquals("16:20:06", payload["wcsj"])
        assertEquals("16:29:54", payload["fhsj"])
        assertEquals("买饭", payload["wcly"])
        assertEquals("门口", payload["xxdz"])
        assertEquals("", payload["jtgj"])
        assertEquals("", payload["lxr"])
        assertEquals("", payload["lxdh"])
        assertEquals("", payload["fj"])
    }

    @Test
    fun mockServer_fullOutingLoadSubmitAndRecordsFlow() {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = StduOutingClient(portalBaseUrl = base, xgxtBaseUrl = base)

            // 1) 表单定义
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "code": 0,
                      "data": {
                        "formCode": "wcdj",
                        "saveUrl": "/form-manage/add/{bizCode}.zf",
                        "groupFields": [
                          {
                            "fields": [
                              {"fieldCode": "xh", "defaultValue": "20264043"},
                              {"fieldCode": "xm", "defaultValue": "高新钰"},
                              {"fieldCode": "zzmmdm", "defaultValue": "03"},
                              {"fieldCode": "sqsj", "defaultValue": "2026-12-08 16:09:47"}
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val draft = client.fetchFormDraft("20264043")
            val defReq = server.takeRequest()
            assertEquals("/zftal-xgxt-web/dynamic/form/group/wcdj/default.zf", defReq.requestUrl?.encodedPath)
            assertEquals("xsxx|&wcdj|&sj", defReq.requestUrl?.queryParameter("dataId"))

            // 2) 提交外出登记
            server.enqueue(MockResponse().setBody("""{"msg":"操作成功","code":0}"""))
            val msg = client.submitOuting(
                account = "20264043",
                draft = draft,
                departTime = "16:20:06",
                returnTime = "16:29:54",
                reason = "买饭",
                destination = "门口",
            )
            assertEquals("操作成功", msg)
            val postReq = server.takeRequest()
            assertEquals("POST", postReq.method)
            assertEquals("/zftal-xgxt-web/form-manage/add/wcdj.zf", postReq.requestUrl?.encodedPath)
            val decodedBody = URLDecoder.decode(postReq.body.readUtf8(), "UTF-8")
            assertTrue(decodedBody.contains("xh=20264043"))
            assertTrue(decodedBody.contains("zzmmdm=03"))
            assertTrue(decodedBody.contains("wcsj=16:20:06"))
            assertTrue(decodedBody.contains("fhsj=16:29:54"))
            assertTrue(decodedBody.contains("wcly=买饭"))
            assertTrue(decodedBody.contains("xxdz=门口"))

            // 3) 结果列表
            server.enqueue(
                MockResponse().setBody(
                    """
                    {
                      "code": 0,
                      "data": {
                        "items": [
                          {
                            "ID": "445b060a1ebbb6f308dbca5b750cff1d",
                            "CREATE_TIME": "2026-12-08 16:13:46",
                            "wcsj": "16:20:06",
                            "fhsj": "16:29:54",
                            "wcly": "买饭",
                            "xxdz": "门口"
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val records = client.fetchRecentRecords("20264043")
            assertEquals(1, records.size)
            assertEquals("445b060a1ebbb6f308dbca5b750cff1d", records[0].id)
            assertEquals("买饭", records[0].reason)
            assertEquals("16:20:06", records[0].departTime)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun outingStore_savesCustomPresetsAndRecentRecords() {
        val dir = Files.createTempDirectory("outing_store_test").toFile()
        try {
            val store = OutingStore(dir)
            val added = store.addPreset(
                "20264043",
                OutingPreset("custom_1", "理发 · 北门", "理发", "北门", 60),
            )
            assertEquals("理发 · 北门", added.presets.first().label)

            val recorded = store.recordSubmission(
                account = "20264043",
                reason = "买饭",
                destination = "门口",
                record = OutingRecord(
                    id = "rec1",
                    createTime = "2026-12-08 16:13:46",
                    departTime = "16:20:06",
                    returnTime = "16:29:54",
                    reason = "买饭",
                    destination = "门口",
                ),
            )
            assertEquals("买饭", recorded.lastReason)
            assertEquals(1, recorded.recentRecords.size)
            assertEquals("rec1", store.load("20264043").recentRecords.first().id)

            assertEquals("140303********0094", OutingFormDraft.maskIdCard("140303200701080094"))
            assertEquals("130****9347", OutingFormDraft.maskPhone("13044479347"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
