package com.dallas.cabletv.ui.companion

import com.dallas.cabletv.data.companion.client.LiveSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsDraftsTest {
    @Test
    fun typingStaysWhenTheTvSendsItsSettingsAgain() {
        val drafts = SettingsDrafts()
        drafts.type("live.server", "new.example")
        assertEquals("new.example", drafts.text("live.server", "old.example"))
        assertEquals("new.example", drafts.text("live.server", "changed.on.the.tv"))
        assertEquals("changed.on.the.tv", drafts.text("live.guide", "changed.on.the.tv"))
    }

    @Test
    fun aSaveClearsOnlyWhatItSent() {
        val drafts = SettingsDrafts()
        drafts.type("live.server", "a")
        drafts.type("live.guide", "g")
        drafts.type("channels.hidden", "h")
        val sent = drafts.typedIn("live")
        drafts.type("live.guide", "typed while saving")
        drafts.saved(sent)
        assertEquals("tv", drafts.text("live.server", "tv"))
        assertEquals("typed while saving", drafts.text("live.guide", "g"))
        assertEquals("h", drafts.text("channels.hidden", ""))
    }

    @Test
    fun clearingAFieldIsADraftToo() {
        val drafts = SettingsDrafts()
        drafts.type("home_assistant.webhook", "")
        assertEquals("", drafts.text("home_assistant.webhook", "http://ha"))
    }

    private fun live(server: String = "", playlist: String = "", portal: String = "") =
        LiveSettings(server, "", "", playlist, "", portal, "", false, 0, 0)

    @Test
    fun theWaysInUseStartOpen() {
        assertEquals(setOf(LiveSource.LOGIN), sourcesInUse(live()))
        assertEquals(setOf(LiveSource.PLAYLIST), sourcesInUse(live(playlist = "http://p")))
        assertEquals(setOf(LiveSource.LOGIN, LiveSource.STALKER), sourcesInUse(live(server = "s", portal = "http://p")))
    }
}
