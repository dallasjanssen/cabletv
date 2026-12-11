package com.dallas.cabletv.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class ContractTest {

    private fun find(vararg candidates: String): File =
        candidates.map(::File).first { it.isFile }

    /** The hash both repos check in: the file without its package line, newlines as LF, UTF-8 bytes. */
    private fun hashOf(text: String): String {
        val body = text.replace("\r\n", "\n").split("\n").filterNot { it.startsWith("package ") }.joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    @Test
    fun contractFileMatchesTheCheckedInHash() {
        val source = find(
            "src/main/java/com/dallas/cabletv/data/Contract.kt",
            "app/src/main/java/com/dallas/cabletv/data/Contract.kt",
        )
        val expected = find("../contract.sha256", "contract.sha256").readText().trim()
        assertEquals("Contract.kt changed: update contract.sha256 here and in the Lounge repo together", expected, hashOf(source.readText()))
    }

    @Test
    fun v1ColumnsAreUnchanged() {
        assertEquals(listOf("id", "number", "name", "logo", "now_title", "now_start", "now_end", "next_title", "next_start"), Contract.CHANNEL_COLUMNS.toList())
        assertEquals(listOf("id", "title", "subtitle", "progress", "minutes_left", "image"), Contract.CONTINUE_COLUMNS.toList())
        assertEquals(listOf("contract", "build", "features", "busy", "updated_at", "profile"), Contract.META_COLUMNS.toList())
    }

    @Test
    fun featuresServedMatchTheContract() {
        val served = FavoritesProvider.FEATURES.split(",")
        assertEquals(
            listOf(Contract.FEATURE_CHANNELS, Contract.FEATURE_LAST, Contract.FEATURE_CONTINUE, Contract.FEATURE_IMAGE, Contract.FEATURE_BUSY),
            served,
        )
    }

    @Test
    fun certificateComparisonIgnoresCaseAndColons() {
        val hash = FavoritesProvider.sha256Hex("cert".toByteArray())
        assertEquals(64, hash.length)
        assertTrue(FavoritesProvider.certMatches(hash.uppercase().chunked(2).joinToString(":"), listOf(hash)))
        assertEquals(false, FavoritesProvider.certMatches("00", listOf(hash)))
    }

    @Test
    fun stateJsonRoundTripsAndToleratesGarbage() {
        val state = SharedState(true, 1234L, "Dallas")
        assertEquals(state, StateShare.fromJson(StateShare.toJson(state)))
        assertEquals(SharedState.EMPTY, StateShare.fromJson("not json"))
        assertEquals(SharedState.EMPTY, StateShare.fromJson(null))
    }
}
