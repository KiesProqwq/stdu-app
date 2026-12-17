package top.kiespro.stdu.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.kiespro.stdu.data.network.SharedHttpClient
import top.kiespro.stdu.ui.schedule.NoteBitmapCache
import top.kiespro.stdu.widget.WidgetAlarm
import top.kiespro.stdu.widget.WidgetStatus
import top.kiespro.stdu.widget.WidgetTone
import top.kiespro.stdu.widget.WidgetWeather
import java.time.ZoneId
import java.time.ZonedDateTime

class PerfAndWakeupOptimizationsTest {

    @Test
    fun widgetAlarmStaticStatesAlignToNextMidnightInsteadOf30MinPolling() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 12, 15, 22, 15, 10, 0, zone).toInstant().toEpochMilli()
        val expected = ZonedDateTime.of(2026, 12, 16, 0, 0, 30, 0, zone).toInstant().toEpochMilli()

        for (kind in listOf(
            WidgetStatus.Kind.DAY_OVER,
            WidgetStatus.Kind.NO_TODAY,
            WidgetStatus.Kind.VACATION,
            WidgetStatus.Kind.NO_DATA,
        )) {
            val status = WidgetStatus(
                kind = kind,
                tone = WidgetTone.IDLE,
                label = "静态",
                title = "静态",
                refreshMinutes = 30,
            )
            assertEquals("Static kind $kind should align to next 00:00:30", expected, WidgetAlarm.computeNextTriggerAt(now, status, zone))
        }
    }

    @Test
    fun widgetAlarmMinuteTickAlignsToNextMinuteBoundaryPlusOneSecond() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 12, 15, 8, 12, 27, 0, zone).toInstant().toEpochMilli()
        val expected = ZonedDateTime.of(2026, 12, 15, 8, 13, 1, 0, zone).toInstant().toEpochMilli()
        val status = WidgetStatus(
            kind = WidgetStatus.Kind.IN_CLASS,
            tone = WidgetTone.ACTIVE,
            label = "正在上课",
            title = "高数",
            refreshMinutes = 1,
        )
        assertEquals(expected, WidgetAlarm.computeNextTriggerAt(now, status, zone))
    }

    @Test
    fun widgetAlarmActiveMultiMinuteIntervalRespected() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 12, 15, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        val status = WidgetStatus(
            kind = WidgetStatus.Kind.COURSE_GAP,
            tone = WidgetTone.DONE,
            label = "已下课",
            title = "高数",
            refreshMinutes = 5,
        )
        assertEquals(now + 5 * 60_000L, WidgetAlarm.computeNextTriggerAt(now, status, zone))
    }

    @Test
    fun sharedHttpClientDerivedBuildersShareConnectionPoolAndDispatcher() {
        val derived = SharedHttpClient.newBuilder().build()
        assertSame(SharedHttpClient.instance.connectionPool, derived.connectionPool)
        assertSame(SharedHttpClient.instance.dispatcher, derived.dispatcher)
    }

    @Test
    fun noteBitmapInSampleSizeDownsamplesLargePhotosSafely() {
        assertEquals(1, NoteBitmapCache.computeInSampleSize(200, 200, 256))
        assertEquals(1, NoteBitmapCache.computeInSampleSize(0, 0, 256))
        assertEquals(8, NoteBitmapCache.computeInSampleSize(4000, 3000, 256))
        assertEquals(2, NoteBitmapCache.computeInSampleSize(4000, 3000, 1080))
        assertEquals(2, NoteBitmapCache.computeInSampleSize(4000, 3000, 1920))
    }

    @Test
    fun widgetWeatherDisplayLineFormatsSunnyAndRainAdvice() {
        val sunny = WidgetWeather.Info(code = 0, temp = 23, rainMinutes = null).displayLine()
        assertTrue(sunny.contains("23°") && sunny.contains("晴"))
        val rainNow = WidgetWeather.Info(code = 61, temp = 18, rainMinutes = 0).displayLine()
        assertTrue(rainNow.contains("记得带伞"))
        val rainSoon = WidgetWeather.Info(code = 2, temp = 20, rainMinutes = 30).displayLine()
        assertTrue(rainSoon.contains("约30分钟后有雨"))
    }
}
