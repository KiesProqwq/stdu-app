package top.kiespro.stdu.data.network

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 全应用共享的基础 OkHttpClient 单例：
 * 统一复用同一套 ConnectionPool 与 Dispatcher 线程池，
 * 各业务模块通过 [newBuilder] 派生独立的超时、CookieJar 或重定向策略。
 */
object SharedHttpClient {
    val instance: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun newBuilder(): OkHttpClient.Builder = instance.newBuilder()
}
