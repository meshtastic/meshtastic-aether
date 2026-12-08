package org.meshtastic.aether.ui

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.update.PublishedBuild
import org.meshtastic.aether.update.UpdateState
import kotlin.test.Test
import kotlin.test.assertEquals

class SettingsScreenTest {
    private fun latest(code: Long) = PublishedBuild("1.2.0", code, "v1.2.0", emptyMap())

    // Regression: a build ahead of its channel's newest read "Up to date with 1.2.0",
    // an older version than the one running.
    @Test
    fun `a build ahead of its channel says nothing is newer and not up to date`() {
        assertEquals(
            "Nothing newer than this build; the latest is 1.2.0",
            checkStatus(UpdateState.UpToDate(latest(50)), runningCode = 70)
        )
        assertEquals("Up to date with 1.2.0", checkStatus(UpdateState.UpToDate(latest(70)), runningCode = 70))
    }

    @Test
    fun `the speakers line says what plays and when a change applies`() {
        assertEquals(
            "Applies when a session starts. An output with fewer speakers plays stereo.",
            speakersDetail(ChannelLayout.Surround51, null)
        )
        assertEquals("Playing 5.1 surround.", speakersDetail(ChannelLayout.Surround51, ChannelLayout.Surround51))
        assertEquals(
            "Playing stereo. 7.1 surround applies when a session starts, on an output that takes it.",
            speakersDetail(ChannelLayout.Surround71, ChannelLayout.Stereo),
        )
    }

    @Test
    fun `the speakers topic leads the list and sums up the choice`() {
        val content = SettingsContent(
            updates = null,
            midi = null,
            speakers = SpeakersState(ChannelLayout.Surround71, null) {}
        )
        assertEquals(listOf(SettingsTopic.Speakers, SettingsTopic.About), content.topics)
        assertEquals("7.1 surround", topicSummary(SettingsTopic.Speakers, content))
        assertEquals(listOf(SettingsTopic.About), SettingsContent(updates = null, midi = null).topics)
    }

    @Test
    fun `the appearance topic sits before About and sums up the opacity`() {
        val content = SettingsContent(updates = null, midi = null, appearance = AppearanceState(0.85f) {})
        assertEquals(listOf(SettingsTopic.Appearance, SettingsTopic.About), content.topics)
        assertEquals("Pane opacity 85%", topicSummary(SettingsTopic.Appearance, content))
    }

    // The slider moves in five percent steps and never below the least opaque pane the contrast test allows.
    @Test
    fun `pane opacity snaps to five percent steps within its range`() {
        assertEquals(0.85f, snapOpacity(0.862f), 1e-6f)
        assertEquals(PANE_OPACITY_MIN, snapOpacity(0.3f), 1e-6f)
        assertEquals(1f, snapOpacity(1.2f), 1e-6f)
        assertEquals("60%", opacityLabel(PANE_OPACITY_MIN))
    }
}
