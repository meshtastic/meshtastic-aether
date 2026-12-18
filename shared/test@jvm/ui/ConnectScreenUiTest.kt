package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.meshtastic.aether.theme.AmbientTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ConnectScreenUiTest {
    /** The window and device a screen is shown on; every default is a plain 800 by 600 desktop. */
    private class ShowEnv(
        val width: Int = 800,
        val height: Int = 600,
        val serial: Boolean = false,
        val fontScale: Float = 1f,
        val television: Boolean = false,
    )

    private fun androidx.compose.ui.test.ComposeUiTest.show(
        pending: PendingConnect? = null,
        failure: String? = null,
        chosen: MutableList<LinkChoice> = mutableListOf(),
        onKind: (Transport) -> Unit = {},
        env: ShowEnv = ShowEnv(),
    ) = setContent {
        val density = LocalDensity.current
        AmbientTheme {
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, env.fontScale),
                LocalTelevision provides env.television,
            ) {
                Box(Modifier.size(env.width.dp, env.height.dp)) {
                    ConnectScreen(
                        chosen::add,
                        ConnectContext(pending, failure, LinkChoice.Tcp("node.local", 4403), null),
                        target = ConnectTarget(
                            supportsTcp = true,
                            bluetooth = false,
                            serial = env.serial,
                            secureWebSocket = false,
                        ),
                        onKind = onKind,
                    )
                }
            }
        }
    }

    // Regression: the chooser took focus on entry, and an icon-only segment's tooltip, which Material 3 shows for as
    // long as its anchor has focus, stayed up on a television from the moment the screen opened. The pane's heading
    // names the selected link type, so the segments carry no tooltip at all.
    @Test
    fun `nothing takes focus on entry and an icon-only segment shows no tooltip when focused`() = runComposeUiTest {
        show(env = ShowEnv(width = 360, height = 720, serial = true))
        waitForIdle()
        onAllNodesWithTag(LINK_LABEL_TAG, useUnmergedTree = true).assertCountEquals(0)
        onNode(hasContentDescription("Network") and hasClickAction() and isSelected()).assertIsNotFocused()
        onAllNodes(isPopup()).assertCountEquals(0)
        onNode(hasContentDescription("Network") and hasClickAction() and isSelected()).requestFocus().assertIsFocused()
        waitForIdle()
        onAllNodes(isPopup()).assertCountEquals(0)
    }

    // A remote has no pointer to start with, so a television opens on Connect, which the remembered address enables.
    @Test
    fun `on a television the screen opens with focus on Connect`() = runComposeUiTest {
        show(env = ShowEnv(television = true))
        waitForIdle()
        onNode(hasClickAction() and hasText("Connect")).assertIsFocused()
    }

    @Test
    fun `the first Tab press focuses a control with no focus code of our own`() = runComposeUiTest {
        show()
        waitForIdle()
        onAllNodes(isFocused()).assertCountEquals(0)
        onRoot().performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        onAllNodes(isFocused()).assertCountEquals(1)
    }

    @Test
    fun `the screen opens on Network and on the last chosen kind once there is one`() = runComposeUiTest {
        var shown by androidx.compose.runtime.mutableStateOf<Transport?>(null)
        setContent {
            AmbientTheme {
                Box(Modifier.size(800.dp, 600.dp)) {
                    androidx.compose.runtime.key(shown) {
                        ConnectScreen(
                            {},
                            ConnectContext(null, null, lastTransport = shown),
                            target = ConnectTarget(supportsTcp = true, bluetooth = false),
                        )
                    }
                }
            }
        }
        waitForIdle()
        onNode(hasContentDescription("Network") and hasClickAction()).assertIsSelected()
        shown = Transport.Demo
        waitForIdle()
        onNode(hasContentDescription("Demo") and hasClickAction()).assertIsSelected()
    }

    @Test
    fun `choosing a link kind reports it so it can be remembered`() = runComposeUiTest {
        val kinds = mutableListOf<Transport>()
        show(onKind = { kinds += it })
        waitForIdle()
        onNode(hasContentDescription("Demo") and hasClickAction()).performClick()
        waitForIdle()
        assertEquals(listOf(Transport.Demo), kinds)
    }

    // An HTTPS page can only open wss://; without TCP the Network address is a WebSocket URL from the start.
    @Test
    fun `without TCP the Network pane prefills the WebSocket URL and wss in the browser`() = runComposeUiTest {
        var secure by androidx.compose.runtime.mutableStateOf(true)
        setContent {
            AmbientTheme {
                Box(Modifier.size(800.dp, 600.dp)) {
                    androidx.compose.runtime.key(secure) {
                        ConnectScreen(
                            {},
                            ConnectContext(null, null),
                            target = ConnectTarget(supportsTcp = false, bluetooth = false, secureWebSocket = secure),
                        )
                    }
                }
            }
        }
        waitForIdle()
        onNode(hasSetTextAction() and hasText("wss://meshtastic.local/api/v1/ws")).assertExists()
        secure = false
        waitForIdle()
        onNode(hasSetTextAction() and hasText("ws://meshtastic.local/api/v1/ws")).assertExists()
        onNode(hasSetTextAction() and hasText("Port")).assertDoesNotExist()
    }

    // The WebSocket pane folded into Network: a ws:// address there is a WebSocket link and needs no port.
    @Test
    fun `a ws address in the Network pane hides the port and connects over WebSocket`() = runComposeUiTest {
        val chosen = mutableListOf<LinkChoice>()
        show(chosen = chosen)
        onNode(hasSetTextAction() and hasText("Port")).assertExists()
        onNode(hasSetTextAction() and hasText("Address")).performTextReplacement("ws://node.local/api/v1/ws")
        waitForIdle()
        onNode(hasSetTextAction() and hasText("Port")).assertDoesNotExist()
        onNode(hasClickAction() and hasText("Connect")).performClick()
        assertEquals(listOf<LinkChoice>(LinkChoice.WebSocket("ws://node.local/api/v1/ws")), chosen)
    }

    @Test
    fun `the USB pane lists likely radios first and picking one starts a serial link`() = runComposeUiTest {
        val chosen = mutableListOf<LinkChoice>()
        setContent {
            AmbientTheme {
                Box(Modifier.size(800.dp, 900.dp)) {
                    SerialSection({ chosen += LinkChoice.Serial(it.path, it.label) }, find = {
                        listOf(
                            org.meshtastic.aether.serial.SerialRadio("/dev/ttyUSB0", "CP2102 bridge", false),
                            org.meshtastic.aether.serial.SerialRadio("/dev/serial/by-id/usb-RAK-if00", "RAK4631", true),
                        )
                    })
                }
            }
        }
        onNode(hasText("Scan for USB devices") and hasClickAction()).performClick()
        waitForIdle()
        val rows = onAllNodes(
            hasClickAction() and (hasText("RAK4631") or hasText("CP2102 bridge")),
        ).fetchSemanticsNodes()
        assertEquals(2, rows.size)
        assertTrue(
            rows[0].boundsInRoot.top < rows[1].boundsInRoot.top && rows[0].config.toString().contains("RAK4631"),
            "the likely radio is listed first",
        )
        onNode(hasText("RAK4631") and hasClickAction()).performClick()
        assertEquals(listOf<LinkChoice>(LinkChoice.Serial("/dev/serial/by-id/usb-RAK-if00", "RAK4631")), chosen)
    }

    @Test
    fun `the USB pane says when no serial device is present`() = runComposeUiTest {
        setContent { AmbientTheme { SerialSection({}, find = { emptyList() }) } }
        onNode(hasText("Scan for USB devices") and hasClickAction()).performClick()
        waitForIdle()
        onNodeWithText(NO_SERIAL_PORTS).assertExists()
        onNode(hasText("Scan again") and hasClickAction()).assertExists()
    }

    @Test
    fun `typing in the host dismisses a deep link's question`() = runComposeUiTest {
        val pending = PendingConnect(LinkChoice.Tcp("node.local", 4403))
        show(pending)
        assertFalse(pending.cancelled)
        onNode(hasSetTextAction() and hasText("Address")).performTextInput("x")
        waitForIdle()
        assertTrue(pending.cancelled)
        onNodeWithText("Connect to node.local:4403?").assertDoesNotExist()
    }

    // Regression: a field in error told a screen reader only Material's generic "Invalid input", while the real reason
    // was a separate supporting-text node.
    @Test
    fun `a blank host names its own error to a screen reader`() = runComposeUiTest {
        show()
        onNode(hasSetTextAction() and hasText("Address")).performTextClearance()
        waitForIdle()
        onNode(
            hasSetTextAction() and SemanticsMatcher.expectValue(SemanticsProperties.Error, HOST_ERROR),
        ).assertExists()
    }

    @Test
    fun `changing the link kind dismisses a deep link's question`() = runComposeUiTest {
        val pending = PendingConnect(LinkChoice.Demo)
        show(pending)
        onNodeWithContentDescription("MQTT").performClick()
        assertTrue(pending.cancelled)
    }

    // Regression: Enter did not submit on desktop.
    @Test
    fun `Enter in the port field chooses the Tcp link`() = runComposeUiTest {
        val chosen = mutableListOf<LinkChoice>()
        show(chosen = chosen)
        onNodeWithContentDescription("Network").performClick()
        onNode(hasSetTextAction() and hasText("Port")).performClick()
        onNode(hasSetTextAction() and hasText("Port")).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf<LinkChoice>(LinkChoice.Tcp("node.local", 4403)), chosen)
    }

    // The public broker's login is the firmware default, so its fields would only crowd the pane;
    // another broker needs them.
    @Test
    fun `the MQTT pane asks for a login only for a broker other than the public one`() = runComposeUiTest {
        val chosen = mutableListOf<LinkChoice>()
        show(chosen = chosen)
        onNodeWithContentDescription("MQTT").performClick()
        onNode(hasSetTextAction() and hasText("Username")).assertDoesNotExist()
        onNode(hasSetTextAction() and hasText("Broker")).performTextReplacement("broker.example")
        onNode(hasSetTextAction() and hasText("Username")).assertExists()
        onNode(hasSetTextAction() and hasText("Password")).performClick()
        onNode(hasSetTextAction() and hasText("Password")).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(listOf<LinkChoice>(LinkChoice.Mqtt("broker.example", "msh/US", "meshdev", "large4cats")), chosen)
    }

    @Test
    fun `Connect on the MQTT pane joins the public broker with its shared login`() = runComposeUiTest {
        val chosen = mutableListOf<LinkChoice>()
        show(chosen = chosen)
        onNodeWithContentDescription("MQTT").performClick()
        onNodeWithText("Connect").performClick()
        assertEquals(
            listOf<LinkChoice>(LinkChoice.Mqtt("mqtt.meshtastic.org", "msh/US", "meshdev", "large4cats")),
            chosen,
        )
    }

    // A deep link asks before connecting, like meshtastic-android, and Connect uses the link it named.
    @Test
    fun `a deep link asks and Connect uses its link`() = runComposeUiTest {
        val chosen = mutableListOf<LinkChoice>()
        val link = LinkChoice.WebSocket("wss://node.example/ws")
        show(PendingConnect(link), chosen = chosen)
        onNodeWithText("Connect to wss://node.example/ws?").assertExists()
        // The banner's Connect comes before the pane's own.
        onAllNodesWithText("Connect").onFirst().performClick()
        assertEquals(listOf<LinkChoice>(link), chosen)
    }

    @Test
    fun `a deep link to a tcp node fills the network fields`() = runComposeUiTest {
        show(PendingConnect(LinkChoice.Tcp("10.1.2.3", 4404)))
        onNodeWithText("10.1.2.3").assertExists()
        onNodeWithText("4404").assertExists()
    }

    @Test
    fun `the chooser exposes which kind is selected`() = runComposeUiTest {
        show()
        onNodeWithContentDescription("Network").assertIsSelected()
        onNodeWithContentDescription("Demo").assertIsNotSelected()
        onNodeWithContentDescription("Demo").performClick()
        onNodeWithContentDescription("Demo").assertIsSelected()
        onNodeWithContentDescription("Network").assertIsNotSelected()
    }

    // Regression: the error was plain colored text that a screen reader never announced.
    @Test
    fun `the error is a polite live region`() = runComposeUiTest {
        show(failure = "Could not reach the node")
        onNode(
            hasText("Could not reach the node") and
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
            .assertExists()
    }

    // Regression: the screen overflowed the default 800x600 window.
    @Test
    fun `no pane needs vertical scrolling at 800 by 600`() = runComposeUiTest {
        show(PendingConnect(LinkChoice.Demo), failure = "Could not reach the node")
        for (label in listOf("Demo", "Network", "MQTT")) {
            onNodeWithContentDescription(label).performClick()
            waitForIdle()
            onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
            ).fetchSemanticsNodes().forEach {
                assertEquals(
                    0f,
                    it.config[SemanticsProperties.VerticalScrollAxisRange].maxValue(),
                    "$label pane scrolls",
                )
            }
        }
    }

    // Regression: the chooser clipped its labels mid-word at phone width;
    // its buttons are icons, which must keep their names for a screen reader.
    @Test
    fun `at phone width every link type is an icon named by its label`() = runComposeUiTest {
        show(env = ShowEnv(width = 360, height = 720, serial = true))
        for (label in listOf("Network", "USB", "MQTT", "Demo")) {
            onNodeWithText(label).assertDoesNotExist()
            onNode(hasContentDescription(label) and hasClickAction()).assertWidthIsAtLeast(44.dp)
        }
        onAllNodesWithTag(LINK_LABEL_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    // Regression: the chooser stayed icon-only on a window wide enough for its labels, which M3 connected groups show.
    @Test
    fun `a wide chooser shows each label and names each button once`() = runComposeUiTest {
        show(env = ShowEnv(width = 800, height = 600))
        onAllNodesWithTag(LINK_LABEL_TAG, useUnmergedTree = true).assertCountEquals(3)
        for (label in listOf("Network", "MQTT", "Demo")) {
            val node = onNode(hasContentDescription(label) and hasClickAction()).fetchSemanticsNode()
            assertEquals(listOf(label), node.config[SemanticsProperties.ContentDescription], "$label is named once")
            assertFalse(node.config.contains(SemanticsProperties.Text), "$label is read twice")
        }
    }

    // Regression: at 200% text, which the design standards require, the labels drew past their segments.
    @Test
    fun `at double text size a phone width chooser falls back to icons`() = runComposeUiTest {
        // Three short labels fit at 2x on a wide window, so this checks a phone.
        show(env = ShowEnv(width = 400, height = 800, fontScale = 2f))
        onAllNodesWithTag(LINK_LABEL_TAG, useUnmergedTree = true).assertCountEquals(0)
        onNode(hasContentDescription("MQTT") and hasClickAction()).assertExists()
    }

    // Regression: the heading said only Connect, so with an icon-only chooser nothing on screen named the chosen link.
    @Test
    fun `the pane heading names the chosen link`() = runComposeUiTest {
        show(env = ShowEnv(width = 360, height = 720))
        onNode(hasText("Connect over Network") and isHeading()).assertExists()
        onNode(hasContentDescription("Demo") and hasClickAction()).performClick()
        onNode(hasText("Demo Mode") and isHeading()).assertExists()
    }

    // The wordmark sets the name as æther, but a screen reader hears it as spelled everywhere else.
    @Test
    fun `the wordmark is a heading read as Aether`() = runComposeUiTest {
        show(env = ShowEnv(width = 800, height = 600))
        onNode(hasContentDescription(APP_NAME) and isHeading()).assertExists()
        onNodeWithText(WORDMARK).assertDoesNotExist()
        assertEquals(APP_NAME, WORDMARK.replace("\u00E6", "Ae"))
    }

    // Regression: touch targets under 44 dp are hard to hit with gloves or on a phone.
    @Test
    fun `every clickable is at least 44 dp`() = runComposeUiTest {
        show(PendingConnect(LinkChoice.Demo))
        for (node in onAllNodes(hasClickAction()).fetchSemanticsNodes().indices) {
            onAllNodes(hasClickAction())[node].assertHeightIsAtLeast(44.dp).assertWidthIsAtLeast(44.dp)
        }
    }
}
