package com.dallas.cabletv.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinPlanTest {
    private val plain = DeviceSupport(
        video = mapOf("h264" to VideoSupport(1920, 1088, false), "hevc" to VideoSupport(3840, 2160, true)),
        audio = setOf("aac", "ac3", "eac3")
    )

    private fun rules(profile: JSONObject, codec: String, container: String = ""): Map<String, String> {
        val all = profile.getJSONArray("CodecProfiles")
        val found = (0 until all.length()).map { all.getJSONObject(it) }
            .first { it.getString("Codec") == codec && it.optString("Container") == container }.getJSONArray("Conditions")
        return (0 until found.length()).map { found.getJSONObject(it) }
            .onEach { assertFalse(it.getBoolean("IsRequired")) }
            .associate { it.getString("Property") to it.getString("Value") }
    }

    @Test
    fun profileLimitsSizeAndColorDepth() {
        val profile = deviceProfile(plain)
        assertEquals("1920", rules(profile, "h264")["Width"])
        assertEquals("8", rules(profile, "h264")["VideoBitDepth"])
        assertNull(rules(profile, "hevc")["VideoBitDepth"])
    }

    @Test
    fun pureDolbyVisionNeedsADecoder() {
        assertFalse("DOVI" in rules(deviceProfile(plain), "hevc").getValue("VideoRangeType").split("|"))
        val dolby = deviceProfile(plain.copy(dolbyVision = true))
        assertTrue("DOVI" in rules(dolby, "hevc").getValue("VideoRangeType").split("|"))
        assertFalse("DOVI" in rules(dolby, "hevc", "ts").getValue("VideoRangeType").split("|"))
    }

    @Test
    fun convertedSoundIsDolbyOnlyWhenTheOutputTakesIt() {
        fun sound(s: DeviceSupport) = deviceProfile(s).getJSONArray("TranscodingProfiles").getJSONObject(0).getString("AudioCodec")
        assertEquals("aac,ac3,eac3,mp3", sound(plain))
        assertEquals("ac3,eac3,aac,mp3", sound(plain.copy(dolbyOutput = true)))
    }

    private fun stream(type: String, index: Int, codec: String, language: String? = null, text: Boolean = false, external: Boolean = false) =
        JSONObject().put("Type", type).put("Index", index).put("Codec", codec).put("Language", language)
            .put("DisplayTitle", "$type $index").put("IsTextSubtitleStream", text).put("IsExternal", external)

    private fun answer(direct: Boolean, url: String?) = JSONObject().put("PlaySessionId", "s1").put(
        "MediaSources",
        JSONArray()
            .put(JSONObject().put("Id", "other"))
            .put(
                JSONObject().put("Id", "ABC").put("SupportsDirectPlay", direct).put("TranscodingUrl", url).put("DefaultAudioStreamIndex", 1)
                    .put(
                        "MediaStreams",
                        JSONArray()
                            .put(JSONObject().put("Type", "Video").put("Index", 0).put("Codec", "h264").put("AverageFrameRate", 23.976))
                            .put(stream("Audio", 1, "dts", "eng"))
                            .put(stream("Audio", 2, "ac3", "fre"))
                            .put(stream("Subtitle", 3, "subrip", "eng", text = true))
                            .put(stream("Subtitle", 4, "dvdsub", "spa"))
                            .put(stream("Subtitle", 5, "subrip", "ger", text = true, external = true))
                    )
            )
    )

    private fun plan(direct: Boolean, url: String? = null) =
        parseTitlePlan(answer(direct, url), "http://tv", "abc", "http://tv/file", plain.audio, null)!!

    @Test
    fun playsTheFileWhenTheServerSaysSo() {
        val p = plan(direct = true)
        assertEquals("http://tv/file", p.url)
        assertFalse(p.converting)
        assertEquals("s1", p.playSession)
        assertEquals(23.976f, p.frameRate!!, 0.001f)
        // What the player cannot do by itself is offered through the server.
        assertEquals(listOf(1), p.serverAudio.map { it.index })
        assertEquals(listOf(4), p.serverSubtitles.map { it.index })
        assertEquals(listOf(5), p.sideSubtitles.map { it.index })
    }

    @Test
    fun convertsWhenTheServerGivesAnAddress() {
        val p = plan(direct = false, url = "/videos/abc/master.m3u8")
        assertEquals("http://tv/videos/abc/master.m3u8", p.url)
        assertTrue(p.converting)
        assertEquals(listOf(1, 2), p.serverAudio.map { it.index })
        assertEquals(listOf(3, 4), p.serverSubtitles.map { it.index })
        assertEquals(listOf(3, 5), p.copy(fetchedSubtitle = 3).sideSubtitles.map { it.index })
    }

    @Test
    fun aUserWhoMayNotConvertStillGetsTheFile() {
        val p = plan(direct = false)
        assertEquals("http://tv/file", p.url)
        assertFalse(p.converting)
    }

    @Test
    fun noSourceIsNoPlan() {
        assertNull(parseTitlePlan(JSONObject().put("MediaSources", JSONArray()), "b", "i", "u", emptySet(), null))
    }

    @Test
    fun savedAudioLanguageIsAskedForOnlyWhenItWouldNotBeHeard() {
        val direct = plan(direct = true)
        assertNull(audioToAskFor(direct, null))
        assertNull(audioToAskFor(direct, "fr"))
        assertEquals(1, audioToAskFor(direct, "en"))
        assertNull(audioToAskFor(direct, "ja"))
        val converting = plan(direct = false, url = "/x")
        assertNull(audioToAskFor(converting, "en"))
        assertEquals(2, audioToAskFor(converting, "fr"))
    }

    @Test
    fun savedCaptionsComeAlongWithAConversion() {
        val p = plan(direct = false, url = "/x")
        assertNull(captionToBring(p, null))
        assertNull(captionToBring(p, ""))
        assertEquals(3, captionToBring(p, "en")?.index)
        assertEquals(4, captionToBring(p, "es")?.index)
        // Kept beside the video, so the player has it already.
        assertNull(captionToBring(p, "de"))
    }

    @Test
    fun imageCaptionsNobodyAskedForDoNotForceAFullConversion() {
        val image = TitleTrack(7, "PGS", "eng", playable = true, isDefault = true)
        val p = TitlePlan("u", true, "m", subtitles = listOf(image))
        assertNull(captionToBring(p, null))
        assertEquals(7, captionToBring(p, CAPTIONS_ON)?.index)
    }

    @Test
    fun requestBodySaysWhatMayBeCopied() {
        val first = playbackInfoBody("u", "m", JSONObject(), null, null, Convert.No)
        assertEquals(-1, first.getInt("SubtitleStreamIndex"))
        assertFalse(first.has("AudioStreamIndex"))
        assertTrue(first.getBoolean("EnableDirectPlay"))
        val picture = playbackInfoBody("u", "m", JSONObject(), 2, null, Convert.Picture)
        assertFalse(picture.getBoolean("EnableDirectPlay"))
        assertFalse(picture.getBoolean("AllowVideoStreamCopy"))
        assertTrue(picture.getBoolean("AllowAudioStreamCopy"))
        assertFalse(playbackInfoBody("u", "m", JSONObject(), null, 4, Convert.No).getBoolean("EnableDirectPlay"))
    }

    @Test
    fun languageCodesMatchAcrossForms() {
        assertTrue(sameLanguage("en", "eng"))
        assertTrue(sameLanguage("fre", "fr-CA"))
        assertTrue(sameLanguage("ger", "deu"))
        assertFalse(sameLanguage("en", "fr"))
        assertFalse(sameLanguage("und", "und"))
        assertFalse(sameLanguage(null, null))
    }

    @Test
    fun chapters() {
        fun item(vararg starts: Long) = JSONObject().put(
            "Chapters", JSONArray().apply { starts.forEach { put(JSONObject().put("StartPositionTicks", it * 10_000L)) } }
        )
        assertTrue(parseChapters(item(0)).isEmpty())
        val list = parseChapters(item(0, 5_000))
        assertEquals("Chapter 2", list[1].name)
        assertEquals(0, chapterAt(list, 4_999))
        assertEquals(1, chapterAt(list, 5_000))
        assertEquals(-1, chapterAt(parseChapters(item(100, 200)), 50))
    }

    @Test
    fun eachDeviceHasItsOwnId() {
        assertNotEquals(jellyfinDeviceId("aaaa"), jellyfinDeviceId("bbbb"))
        assertEquals(jellyfinDeviceId("aaaa"), jellyfinDeviceId("aaaa"))
        assertFalse("aaaa" in jellyfinDeviceId("aaaa"))
    }

    @Test
    fun deviceNameIsSafeInAHeader() {
        val header = jellyfinAuth("Télé \"Den\", 2", "id1")
        assertTrue("Device=\"T%C3%A9l%C3%A9%20%22Den%22%2C%202\"" in header)
        assertTrue(header.all { it.code in 32..126 })
    }

    private fun mode(id: Int, rate: Float) = DisplayModeSpec(id, 3840, 2160, rate)

    @Test
    fun filmsGetAMatchingRefreshRate() {
        val modes = listOf(mode(1, 60f), mode(2, 50f), mode(3, 24f), mode(4, 23.976f), mode(5, 59.94f))
        fun pick(rate: Float) = titleDisplayMode(modes, modes[0], rate)?.id
        assertEquals(4, pick(23.976f))
        assertEquals(3, pick(24f))
        assertEquals(2, pick(25f))
        assertEquals(5, pick(29.97f))
        assertEquals(1, pick(30f))
    }

    @Test
    fun aFilmWithNoMatchingRateLeavesTheScreenAlone() {
        val modes = listOf(mode(1, 60f), mode(2, 50f))
        assertNull(titleDisplayMode(modes, modes[0], 24f))
        assertNull(titleDisplayMode(modes, modes[0], Float.NaN))
        assertNull(titleDisplayMode(listOf(mode(1, 60f).copy(width = 1920)), modes[0], 30f))
    }
}
