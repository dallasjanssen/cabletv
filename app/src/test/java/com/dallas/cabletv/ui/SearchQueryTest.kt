package com.dallas.cabletv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchQueryTest {
    @Test
    fun typingAppendsAndDeleteRemovesTheLastCharacter() {
        var q = ""
        q = typedQuery(q, "b")
        q = typedQuery(q, "b")
        q = typedQuery(q, "c")
        assertEquals("bbc", q)
        q = typedQuery(q, "del")
        assertEquals("bb", q)
    }

    @Test
    fun clearEmptiesTheQuery() {
        assertEquals("", typedQuery("news 24", "clear"))
    }

    @Test
    fun deleteOnAnEmptyQueryStaysEmpty() {
        assertEquals("", typedQuery("", "del"))
    }

    @Test
    fun queryStopsAtFortyCharacters() {
        val long = "a".repeat(40)
        assertEquals(long, typedQuery(long, "b"))
    }
}
