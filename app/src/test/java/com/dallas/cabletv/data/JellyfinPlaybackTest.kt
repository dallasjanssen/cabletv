package com.dallas.cabletv.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class JellyfinPlaybackTest {

    private val strip = TrickplayInfo(
        width = 320, height = 180, tileWidth = 10, tileHeight = 10, count = 250, intervalMs = 10_000L
    )

    @Test
    fun thumbnailAtStartIsFirstTileOrigin() {
        val t = trickplayTileAt(strip, 0L)!!
        assertEquals(0, t.tile)
        assertEquals(0, t.x)
        assertEquals(0, t.y)
        assertEquals(0, t.thumb)
    }

    @Test
    fun thumbnailInsideTileIsPlacedInGrid() {
        // Thumbnail 13 is the 4th column (index 3) of the 2nd row (index 1) of tile 0.
        val t = trickplayTileAt(strip, 13 * 10_000L + 500L)!!
        assertEquals(0, t.tile)
        assertEquals(3 * 320, t.x)
        assertEquals(1 * 180, t.y)
        assertEquals(13, t.thumb)
    }

    @Test
    fun thumbnailPastATileBoundaryMovesToNextTile() {
        // Thumbnail 100 starts tile 1 at its top left.
        val t = trickplayTileAt(strip, 100 * 10_000L)!!
        assertEquals(1, t.tile)
        assertEquals(0, t.x)
        assertEquals(0, t.y)
    }

    @Test
    fun positionsBeyondTheStripAreClampedToTheLastThumbnail() {
        val t = trickplayTileAt(strip, 999_999_999L)!!
        assertEquals(249, t.thumb)
        assertEquals(2, t.tile)
    }

    @Test
    fun negativePositionsUseTheFirstThumbnail() {
        assertEquals(0, trickplayTileAt(strip, -5L)!!.thumb)
    }

    @Test
    fun unusableStripGivesNoThumbnail() {
        assertNull(trickplayTileAt(strip.copy(count = 0), 1_000L))
        assertNull(trickplayTileAt(strip.copy(intervalMs = 0L), 1_000L))
        assertNull(trickplayTileAt(strip.copy(tileWidth = 0), 1_000L))
    }

    @Test
    fun parseTrickplayPicksWidthNearestPreferred() {
        val json = JSONObject(
            """
            {"Trickplay": {"abc": {
                "160": {"Width":160,"Height":90,"TileWidth":10,"TileHeight":10,"ThumbnailCount":40,"Interval":10000,"Bandwidth":1},
                "320": {"Width":320,"Height":180,"TileWidth":10,"TileHeight":10,"ThumbnailCount":40,"Interval":10000,"Bandwidth":1},
                "640": {"Width":640,"Height":360,"TileWidth":5,"TileHeight":5,"ThumbnailCount":40,"Interval":10000,"Bandwidth":1}
            }}}
            """.trimIndent()
        )
        val info = parseTrickplay(json, "abc")!!
        assertEquals(320, info.width)
        assertEquals(180, info.height)
        assertEquals(10_000L, info.intervalMs)
    }

    @Test
    fun parseTrickplayFallsBackToTheFirstSourceAndSkipsBadEntries() {
        val json = JSONObject(
            """
            {"Trickplay": {"other-version": {
                "320": {"Width":320,"Height":180,"TileWidth":0,"TileHeight":10,"ThumbnailCount":40,"Interval":10000},
                "240": {"Width":240,"Height":135,"TileWidth":10,"TileHeight":10,"ThumbnailCount":30,"Interval":5000}
            }}}
            """.trimIndent()
        )
        val info = parseTrickplay(json, "missing-id")!!
        assertEquals(240, info.width)
        assertEquals(5_000L, info.intervalMs)
    }

    @Test
    fun parseTrickplayIsNullWithoutAManifest() {
        assertNull(parseTrickplay(JSONObject("{}"), "abc"))
    }

    @Test
    fun segmentsReadNamesAndNumbersAndDropUnknownTypes() {
        val json = JSONObject(
            """
            {"Items": [
                {"Type":"Outro","StartTicks":6000000000,"EndTicks":6500000000},
                {"Type":"Intro","StartTicks":100000000,"EndTicks":900000000},
                {"Type":5,"StartTicks":0,"EndTicks":200000000},
                {"Type":"Recap","StartTicks":0,"EndTicks":10000000},
                {"Type":"Unknown","StartTicks":0,"EndTicks":10000000},
                {"Type":0,"StartTicks":0,"EndTicks":10000000},
                {"Type":"Intro","StartTicks":500,"EndTicks":100}
            ], "TotalRecordCount": 7}
            """.trimIndent()
        )
        val segments = parseSegments(json)
        assertEquals(4, segments.size)
        // Sorted by start time. Ticks are 100 nanoseconds, so 10,000 ticks make a millisecond.
        assertEquals(SegmentKind.Intro, segments[0].kind)
        assertEquals(0L, segments[0].startMs)
        assertEquals(20_000L, segments[0].endMs)
        assertEquals(SegmentKind.Recap, segments[1].kind)
        assertEquals(SegmentKind.Intro, segments[2].kind)
        assertEquals(10_000L, segments[2].startMs)
        assertEquals(90_000L, segments[2].endMs)
        assertEquals(SegmentKind.Outro, segments[3].kind)
        assertEquals(600_000L, segments[3].startMs)
    }

    @Test
    fun segmentsIsEmptyWhenTheServerSendsNoItems() {
        assertTrue(parseSegments(JSONObject("{}")).isEmpty())
    }

    @Test
    fun activeSegmentIncludesStartAndExcludesEnd() {
        val intro = PlaybackSegment(SegmentKind.Intro, 1_000L, 5_000L)
        val segments = listOf(intro)
        assertNull(activeSegment(segments, 999L))
        assertEquals(intro, activeSegment(segments, 1_000L))
        assertEquals(intro, activeSegment(segments, 4_999L))
        assertNull(activeSegment(segments, 5_000L))
    }

    @Test
    fun nextUpCutoffIsNullForNoLimit() {
        assertNull(nextUpCutoff(0))
        assertNull(nextUpCutoff(-3))
    }

    @Test
    fun nextUpCutoffGoesBackByWholeDays() {
        val now = Instant.parse("2026-11-29T12:30:45.900Z")
        assertEquals("2026-10-30T12:30:45Z", nextUpCutoff(30, now))
        assertEquals("2026-11-22T12:30:45Z", nextUpCutoff(7, now))
    }
}
