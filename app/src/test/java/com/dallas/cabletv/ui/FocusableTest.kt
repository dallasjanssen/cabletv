package com.dallas.cabletv.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Focus behaviour of the shared [Focusable] building block, driven with remote keys.
 * Robolectric SDK 34 (see src/test/resources/robolectric.properties, repeated here so the intent is explicit).
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FocusableTest {
    @get:Rule
    val rule = createComposeRule()

    private fun setTwo(
        first: FocusRequester,
        onA: () -> Unit = {},
        onB: () -> Unit = {},
        focusLog: MutableList<String> = mutableListOf()
    ) {
        rule.setContent {
            Row {
                Focusable(
                    onClick = onA,
                    modifier = Modifier.size(80.dp).focusRequester(first).testTag("a"),
                    onFocus = { focusLog += "a:$it" }
                ) { Text(if (LocalFocused.current) "A focused" else "A idle") }
                Focusable(
                    onClick = onB,
                    modifier = Modifier.size(80.dp).testTag("b"),
                    onFocus = { focusLog += "b:$it" }
                ) { Text(if (LocalFocused.current) "B focused" else "B idle") }
            }
        }
    }

    @Test
    fun focusMovesBetweenSiblingsWithDpad() {
        val first = FocusRequester()
        setTwo(first)
        rule.runOnIdle { first.requestFocus() }
        rule.onNodeWithTag("a").assertIsFocused()
        rule.onNodeWithTag("b").assertIsNotFocused()

        rule.onNodeWithTag("a").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag("b").assertIsFocused()
        rule.onNodeWithTag("a").assertIsNotFocused()

        rule.onNodeWithTag("b").performKeyInput { pressKey(Key.DirectionLeft) }
        rule.onNodeWithTag("a").assertIsFocused()
    }

    @Test
    fun focusedStateIsAppliedToContentAndCallback() {
        val first = FocusRequester()
        val log = mutableListOf<String>()
        setTwo(first, focusLog = log)
        rule.onNodeWithTextExact("A idle")
        rule.runOnIdle { first.requestFocus() }
        rule.onNodeWithTextExact("A focused")
        rule.onNodeWithTextExact("B idle")
        rule.onNodeWithTag("a").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTextExact("A idle")
        rule.onNodeWithTextExact("B focused")
        assertEquals(listOf("a:true", "a:false", "b:true"), log)
    }

    @Test
    fun okKeysFireOnClickOfTheFocusedItemOnly() {
        val first = FocusRequester()
        var a = 0
        var b = 0
        setTwo(first, onA = { a++ }, onB = { b++ })
        rule.runOnIdle { first.requestFocus() }
        rule.onNodeWithTag("a").performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(1 to 0, a to b)
        rule.onNodeWithTag("a").performKeyInput { pressKey(Key.Enter) }
        assertEquals(2 to 0, a to b)
        rule.onNodeWithTag("a").performKeyInput { pressKey(Key.DirectionRight) }
        rule.onNodeWithTag("b").performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(2 to 1, a to b)
    }

    @Test
    fun disabledItemKeepsFocusButIgnoresOk() {
        val first = FocusRequester()
        var clicks = 0
        rule.setContent {
            Focusable(
                onClick = { clicks++ },
                enabled = false,
                modifier = Modifier.size(80.dp).focusRequester(first).testTag("d")
            ) { Text("Disabled") }
        }
        rule.runOnIdle { first.requestFocus() }
        rule.onNodeWithTag("d").assertIsFocused()
        rule.onNodeWithTag("d").performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(0, clicks)
        rule.onNodeWithTag("d").assertIsFocused()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onNodeWithTextExact(text: String) =
        onNodeWithText(text).assertExists()
}
