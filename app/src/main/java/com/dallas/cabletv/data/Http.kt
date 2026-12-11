package com.dallas.cabletv.data

import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/**
 * The one OkHttp stack for the app. Every client derived through [client] shares this base's
 * connection pool and dispatcher, and keeps only the timeouts and flags its caller sets.
 */
object Http {
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .dispatcher(Dispatcher().apply {
                maxRequests = 128
                maxRequestsPerHost = 16
            })
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** A client that shares [base]'s pool and dispatcher, with [configure] applied on top. */
    fun client(configure: OkHttpClient.Builder.() -> Unit = {}): OkHttpClient =
        base.newBuilder().apply(configure).build()
}
