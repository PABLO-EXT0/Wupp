package com.wa.beastclient.ui.components

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.wa.beastclient.data.db.MessageEntity
import com.wa.beastclient.ui.theme.LocalWaColors
import com.wa.beastclient.ui.theme.WuppTheme
import com.wa.beastclient.ui.theme.WuppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Long messages show their start and "Read more", like WhatsApp (#473). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class ReadMoreScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val longText = (1..60).joinToString(" ") { "Sentence number $it of a long message." }

    @Test
    fun cutRules() {
        assertNull(readMoreCut("short"))
        assertNull(readMoreCut("a".repeat(READ_MORE_CHARS + 50)))
        val cut = readMoreCut(longText)!!
        assertTrue(cut.length <= READ_MORE_CHARS)
        assertTrue(longText.startsWith(cut))
        assertTrue(longText[cut.length].isWhitespace())
        // Never splits an emoji in two.
        val emoji = "😀".repeat(500)
        val emojiCut = readMoreCut(emoji)!!
        assertEquals(0, emojiCut.length % 2)
    }

    // #581: a received text of a few hundred characters folds too, not only very long ones.
    @Test
    fun mediumTextFolds() {
        val medium = (1..20).joinToString(" ") { "Sentence number $it of a message." }
        assertTrue(medium.length in 500..700)
        assertTrue(readMoreCut(medium) != null)
    }

    // #581: a very long text opens step by step, like WhatsApp.
    @Test
    fun veryLongTextOpensStepByStep() {
        val huge = (1..500).joinToString("\n") { "Line $it" }
        val first = readMoreCut(huge, 0)!!
        val second = readMoreCut(huge, 1)!!
        val third = readMoreCut(huge, 2)!!
        assertEquals(READ_MORE_LINES, first.lines().size)
        assertEquals(READ_MORE_LINES + READ_MORE_STEP_LINES, second.lines().size)
        assertEquals(READ_MORE_LINES + 2 * READ_MORE_STEP_LINES, third.lines().size)
        assertTrue(huge.startsWith(third))
        // Enough taps open it all.
        assertNull(readMoreCut(huge, 9))

        val prose = (1..900).joinToString(" ") { "Word$it" }
        val p0 = readMoreCut(prose, 0)!!
        val p1 = readMoreCut(prose, 1)!!
        assertTrue(p0.length <= READ_MORE_CHARS)
        assertTrue(p1.length in (READ_MORE_CHARS + 1)..(READ_MORE_CHARS + READ_MORE_STEP_CHARS))
        assertTrue(prose.startsWith(p1))
    }

    @Test
    fun longTextCollapsesAndOpensInPlace() {
        RuntimeEnvironment.setQualifiers("en-w411dp-h900dp-xxhdpi")
        val msg = MessageEntity(
            id = "long",
            chatJid = "1@s.whatsapp.net",
            senderJid = "1@s.whatsapp.net",
            isFromMe = false,
            timestamp = 1_764_870_000_000L,
            body = longText,
            msgType = "TEXT"
        )
        composeRule.setContent {
            val opened = remember { mutableStateMapOf<String, Int>() }
            val readMore = remember {
                ReadMoreState(
                    openedSteps = { opened[it] ?: 0 },
                    expand = { opened[it] = (opened[it] ?: 0) + 1 },
                    canCollapse = { true }
                )
            }
            WuppTheme(themeMode = WuppThemeMode.AMOLED, assetManager = LocalContext.current.assets) {
                val colors = LocalWaColors.current
                CompositionLocalProvider(LocalReadMore provides readMore) {
                    Box(Modifier.fillMaxWidth().background(colors.chatCanvas).padding(8.dp)) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(15.dp))
                                .background(colors.incomingBubble)
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                                .widthIn(max = 320.dp)
                        ) {
                            InlineTimestampMessage(msg = msg)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("build/outputs/roborazzi/read_more_collapsed.png")
        composeRule.onNodeWithText("Read more", substring = true).assertExists()
        composeRule.onNodeWithText("Sentence number 60", substring = true).assertDoesNotExist()

        composeRule.onNodeWithText("Read more", substring = true)
            .performCustomAccessibilityActionWithLabel("Read more")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Sentence number 60", substring = true).assertExists()
        composeRule.onNodeWithText("Read more", substring = true).assertDoesNotExist()
    }
}
