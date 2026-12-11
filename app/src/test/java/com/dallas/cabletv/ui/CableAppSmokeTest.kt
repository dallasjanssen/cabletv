package com.dallas.cabletv.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dallas.cabletv.data.SettingsStore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** CableApp composes on the Welcome screen when no logins are saved. Robolectric SDK 34. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class CableAppSmokeTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun composesWelcomeScreenWithNoLogins() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        FakeAndroidKeyStore.install()
        val store = SettingsStore(app)
        rule.setContent { TvTheme { CableApp(store) } }
        rule.waitForIdle()
        rule.onNodeWithText("Add your TV service").assertExists()
    }
}
