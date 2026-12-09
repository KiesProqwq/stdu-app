package top.kiespro.stdu.data.update

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AppApkDownloaderTest {

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun awaitState(
        downloader: AppApkDownloader,
        timeoutMs: Long = 5_000L,
        predicate: (ApkDownloadState) -> Boolean,
    ): ApkDownloadState {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            val current = downloader.state.value
            if (predicate(current)) return current
            Thread.sleep(20)
        }
        return downloader.state.value
    }

    @Test
    fun switchingRouteSameFileName_oldTaskDoesNotOverwriteStateOrDeleteNewFile() {
        val dir = Files.createTempDirectory("apk_dl_race").toFile()
        val server = MockWebServer()
        val oldRequestStarted = CountDownLatch(1)
        val newPayload = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "new-route-apk-payload-1234567890".toByteArray()
        val newSha = sha256Hex(newPayload)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/slow.apk" -> {
                    oldRequestStarted.countDown()
                    // 故意卡住响应体，模拟切换线路时旧任务仍在阻塞读取并随后被取消/断开
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/vnd.android.package-archive")
                        .setBody(Buffer().write(byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(64 * 1024)))
                        .throttleBody(1024, 250, TimeUnit.MILLISECONDS)
                }
                "/fast.apk" -> {
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Type", "application/vnd.android.package-archive")
                        .setBody(Buffer().write(newPayload))
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val downloader = AppApkDownloader(
                updatesDirProvider = { dir },
                canInstallProvider = { true },
                http = OkHttpClient.Builder()
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .build(),
            )

            downloader.startDownload(
                targetId = AppApkDownloader.TARGET_APP,
                label = "铁大通 1.0.3",
                url = server.url("/slow.apk").toString(),
                fileName = "tiedatong-v1.0.3-arm64.apk",
                expectedSha256 = null,
            )
            assertTrue("old download did not start in time", oldRequestStarted.await(3, TimeUnit.SECONDS))

            // 立即切换到同文件名的快速线路
            downloader.startDownload(
                targetId = AppApkDownloader.TARGET_APP,
                label = "铁大通 1.0.3",
                url = server.url("/fast.apk").toString(),
                fileName = "tiedatong-v1.0.3-arm64.apk",
                expectedSha256 = newSha,
            )

            val done = awaitState(downloader) { it is ApkDownloadState.ReadyToInstall || it is ApkDownloadState.Failed }
            assertTrue("expected ReadyToInstall, got $done", done is ApkDownloadState.ReadyToInstall)
            val ready = done as ApkDownloadState.ReadyToInstall
            val apkFile = File(ready.filePath)
            assertTrue("target apk missing", apkFile.isFile)
            assertArrayEquals(newPayload, apkFile.readBytes())

            // 等待稍许时间，确认旧任务收尾不会把新状态覆写为 Idle/Failed 或误删产物
            Thread.sleep(300)
            assertEquals(ready, downloader.state.value)
            assertTrue("target apk deleted by stale task", apkFile.isFile)
            val leftoverParts = dir.listFiles()?.filter { it.name.endsWith(".part") }.orEmpty()
            assertTrue("leftover part files: $leftoverParts", leftoverParts.isEmpty())
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancelDuringActiveDownload_staysIdleAndCleansPartFile() {
        val dir = Files.createTempDirectory("apk_dl_cancel").toFile()
        val server = MockWebServer()
        val requestStarted = CountDownLatch(1)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestStarted.countDown()
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/vnd.android.package-archive")
                    .setBody(Buffer().write(byteArrayOf(0x50, 0x4B, 0x03, 0x04) + ByteArray(64 * 1024)))
                    .throttleBody(1024, 250, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
        try {
            val downloader = AppApkDownloader(
                updatesDirProvider = { dir },
                canInstallProvider = { true },
                http = OkHttpClient.Builder()
                    .connectTimeout(5, TimeUnit.SECONDS)
                    .readTimeout(5, TimeUnit.SECONDS)
                    .build(),
            )

            downloader.startDownload(
                targetId = AppApkDownloader.TARGET_APP,
                label = "铁大通 1.0.3",
                url = server.url("/slow.apk").toString(),
                fileName = "tiedatong-v1.0.3-arm64.apk",
            )
            assertTrue(requestStarted.await(3, TimeUnit.SECONDS))

            downloader.cancel()
            assertEquals(ApkDownloadState.Idle, downloader.state.value)

            // 确认旧 OkHttp Call 被 cancel 抛 IOException 时不会反写 Failed
            Thread.sleep(300)
            assertEquals(ApkDownloadState.Idle, downloader.state.value)
            val leftoverParts = dir.listFiles()?.filter { it.name.endsWith(".part") }.orEmpty()
            assertTrue("leftover part files: $leftoverParts", leftoverParts.isEmpty())
        } finally {
            server.shutdown()
            dir.deleteRecursively()
        }
    }
}
