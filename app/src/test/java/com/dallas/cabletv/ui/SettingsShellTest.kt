package com.dallas.cabletv.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dallas.cabletv.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The Settings shell: five groups on the left, sections inside, focus and Back by one level. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp")
class SettingsShellTest {
    @get:Rule
    val rule = createComposeRule()

    private class Owner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
        override val onBackPressedDispatcher = OnBackPressedDispatcher()
    }

    private val owner = Owner()
    private var navBacks = 0

    private fun show(start: SettingsPane = SettingsPane.Live) {
        FakeAndroidKeyStore.install()
        rule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) {
                TvTheme {
                    SettingsScreen(
                        nav = NavActions(select = {}, back = { navBacks++ }, profileName = "Test", onProfile = {}),
                        settings = Settings(),
                        onSave = {},
                        startPane = start,
                        channelCount = 0,
                        allChannels = emptyList(),
                        profiles = emptyList(),
                        activeProfileId = "default",
                        onSwitchProfile = {},
                        onAddProfile = {},
                        onRemoveProfile = {},
                        pinSet = false,
                        onSetPin = {},
                        onRemovePin = {},
                        update = null,
                        updateMessage = null,
                        updateChecking = false,
                        updateInstalling = false,
                        onCheckUpdate = {},
                        onInstallUpdate = {},
                        lastCrash = null,
                        onClearCrash = {},
                        showToast = {},
                        hiddenFilters = "",
                        onHiddenFilters = {},
                        onJellyfinSave = {},
                        onBackupExportJson = { "{}" },
                        onBackupRestoreJson = {},
                        onBackupExport = {},
                        onBackupRestore = {},
                        guideRefreshing = false,
                        onRefreshGuide = {}
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    private fun press(tag: String, key: Key) {
        rule.onNodeWithTag(tag).performKeyInput { pressKey(key) }
        rule.waitForIdle()
    }

    private fun back() {
        rule.runOnUiThread { owner.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test
    fun opensOnTheGroupOfTheStartSection() {
        show(SettingsPane.Updates)
        rule.onNodeWithTag("settings-group-System").assertIsFocused()
    }

    @Test
    fun rightEntersTheGroupAndLeftReturnsToTheSameGroup() {
        show()
        rule.onNodeWithTag("settings-group-Sources").assertIsFocused()
        press("settings-group-Sources", Key.DirectionRight)
        rule.onNodeWithTag("settings-tab-Live").assertIsFocused()
        // Down goes into the section, Left leaves it for the group.
        press("settings-tab-Live", Key.DirectionRight)
        rule.onNodeWithTag("settings-tab-Library").assertIsFocused()
        press("settings-tab-Library", Key.DirectionLeft)
        press("settings-tab-Live", Key.DirectionLeft)
        rule.onNodeWithTag("settings-group-Sources").assertIsFocused()
    }

    @Test
    fun backFromInsideAGroupReturnsToTheGroupThenTheTabBarThenLeaves() {
        show()
        press("settings-group-Sources", Key.DirectionRight)
        rule.onNodeWithTag("settings-tab-Live").assertIsFocused()
        back()
        rule.onNodeWithTag("settings-group-Sources").assertIsFocused()
        assertEquals(0, navBacks)
        back()
        assertEquals(0, navBacks)
        back()
        assertEquals(1, navBacks)
    }

    @Test
    fun movingDownTheGroupsAndBackKeepsFocusOnTheGroupLeft() {
        show()
        press("settings-group-Sources", Key.DirectionDown)
        rule.onNodeWithTag("settings-group-Channels").assertIsFocused()
        press("settings-group-Channels", Key.DirectionDown)
        rule.onNodeWithTag("settings-group-Playback").assertIsFocused()
        // Playback has two sections, so Right lands on its tab row.
        press("settings-group-Playback", Key.DirectionRight)
        rule.onNodeWithTag("settings-tab-Picture").assertIsFocused()
        press("settings-tab-Picture", Key.DirectionLeft)
        rule.onNodeWithTag("settings-group-Playback").assertIsFocused()
    }

    @Test
    fun everyOldSectionBelongsToExactlyOneGroup() {
        val seen = SettingsGroup.entries.flatMap { SettingsPane.of(it) }
        assertEquals(SettingsPane.entries.toSet(), seen.toSet())
        assertEquals(SettingsPane.entries.size, seen.size)
        assertTrue(SettingsGroup.entries.all { SettingsPane.of(it).isNotEmpty() })
        assertEquals(SettingsGroup.Sources, SettingsPane.Live.group)
        assertEquals(SettingsGroup.Household, SettingsPane.Profiles.group)
        assertEquals(SettingsGroup.Household, SettingsPane.Phone.group)
    }
}
