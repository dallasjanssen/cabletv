package com.dallas.cabletv.ui

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Back handling that can be reached without the whole app: [TabScaffold] installs a BackHandler that
 * first moves focus up to the selected tab, and only when the tab bar already has focus calls
 * [NavActions.back] (which CableApp turns into Live to Home, then Home to exit).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BackPathTest {
    @get:Rule
    val rule = createComposeRule()

    private class Owner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).also { it.currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
        override val onBackPressedDispatcher = OnBackPressedDispatcher()
    }

    @Test
    fun backFromContentFocusesTheTabBarThenSecondBackCallsNavBack() {
        val owner = Owner()
        var backs = 0
        rule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) {
                TabScaffold(
                    tab = Tab.Home,
                    nav = NavActions(select = {}, back = { backs++ }, profileName = "Test", onProfile = {})
                ) {
                    Box(Modifier.testTag("content")) { Text("content") }
                }
            }
        }
        // Nothing has focus yet, so the tab bar does not have it: first Back must not leave.
        rule.runOnUiThread { owner.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(0, backs)
        rule.onNodeWithText("Home").assertIsFocused()

        // The tab bar now has focus, so the next Back is handed to the app.
        rule.runOnUiThread { owner.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun disabledBackHandlerLeavesBackToTheCaller() {
        val owner = Owner()
        var backs = 0
        rule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) {
                TabScaffold(
                    tab = Tab.Home,
                    nav = NavActions(select = {}, back = { backs++ }, profileName = "Test", onProfile = {}),
                    backEnabled = false
                ) { Text("content") }
            }
        }
        rule.runOnUiThread { owner.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(0, backs)
    }
}
