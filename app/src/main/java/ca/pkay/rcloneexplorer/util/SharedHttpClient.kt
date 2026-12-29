package ca.pkay.rcloneexplorer.util

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Process-wide base [OkHttpClient] so all callers share one connection pool and dispatcher.
 */
object SharedHttpClient {
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }
}
