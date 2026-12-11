package com.dallas.cabletv.data

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpTest {
    @Test fun derivedClientsShareThePoolAndDispatcher() {
        val a = Http.client { readTimeout(120, TimeUnit.SECONDS) }
        val b = Http.client()
        assertSame(Http.base.connectionPool, a.connectionPool)
        assertSame(Http.base.dispatcher, a.dispatcher)
        assertSame(Http.base.connectionPool, b.connectionPool)
        assertSame(Http.base.dispatcher, b.dispatcher)
    }

    @Test fun defaultsAreKeptAndOverridesApply() {
        val base = Http.base
        assertEquals(10_000, base.connectTimeoutMillis)
        assertEquals(15_000, base.readTimeoutMillis)
        assertTrue(base.followRedirects && base.followSslRedirects && base.retryOnConnectionFailure)
        val c = Http.client {
            connectTimeout(4, TimeUnit.SECONDS)
            callTimeout(60, TimeUnit.SECONDS)
            followRedirects(false)
            retryOnConnectionFailure(false)
        }
        assertEquals(4_000, c.connectTimeoutMillis)
        assertEquals(15_000, c.readTimeoutMillis)
        assertEquals(60_000, c.callTimeoutMillis)
        assertTrue(!c.followRedirects && !c.retryOnConnectionFailure)
        assertEquals(10_000, Http.base.connectTimeoutMillis)
    }
}
