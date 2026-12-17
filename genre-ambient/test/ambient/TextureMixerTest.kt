package org.meshtastic.aether.ambient

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mood.LocalSignals
import org.meshtastic.aether.mood.MeshMood
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.music.DayState
import org.meshtastic.aether.music.Harmony
import org.meshtastic.aether.music.Mode
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The texture's sensor fallbacks; expected values come from the mixer's documented weights. */
class TextureMixerTest {
    private val day = DayState(130.81, 0.0, Mode.Ionian, 0.5, 0.5, 0.0, 1.0)
    private val now = 1_000_000L

    private class Rig {
        val score = Score(48_000, Form(1L), Harmony(1L))
        val weather = WeatherGestures(score, MeshMood(), NodeRegistry())
        val mixer = TextureMixer(score, weather)
    }

    private fun texture(mood: MoodSnapshot, vararg readings: MeshEvent.Environment): Texture {
        val rig = Rig()
        rig.score.begin(mood, mood.params)
        for (e in readings) rig.weather.onEnvironment(e)
        return rig.mixer.texture(day, 0.0, now)
    }

    private fun env(node: Long, humidity: Float? = null, pressure: Float? = null, lux: Float? = null) =
        MeshEvent.Environment(node, null, humidity, pressure, null, lux, now)

    private val neutral = MoodSnapshot.NEUTRAL

    @Test
    fun `with no sensors and no mesh data the texture keeps its old neutral values`() {
        val t = texture(neutral)
        assertEquals(0.3f + 0.4f * 0.5f, t.reverbSize, 1e-6f)
        assertEquals(0.3f + 0.4f * 0.5f, t.reverbWet, 1e-6f)
        assertEquals(0.2f, t.detune, 1e-6f)
    }

    // Regression: without a humidity sensor the reverb only followed the clock, so most meshes never moved it.
    @Test
    fun `without humidity the space follows reach and the time since the last packet`() {
        val far = texture(neutral.copy(reach = 1.0, reachConfidence = 1.0, silence = 1.0, silenceConfidence = 1.0))
        val near = texture(neutral.copy(reach = 0.0, reachConfidence = 1.0, silence = 0.0, silenceConfidence = 1.0))
        assertEquals(0.3f + 0.4f, far.reverbSize, 1e-6f)
        assertEquals(0.3f, near.reverbSize, 1e-6f)
        assertEquals(0.3f + 0.4f, far.reverbWet, 1e-6f)
        assertEquals(0.3f, near.reverbWet, 1e-6f)
    }

    @Test
    fun `a reported humidity still sets the space whatever the mesh does`() {
        val mood = neutral.copy(reach = 1.0, reachConfidence = 1.0, silence = 1.0, silenceConfidence = 1.0)
        val humid = texture(mood, env(1, humidity = 0f), env(2, humidity = 100f), env(3, humidity = 0f))
        assertTrue(humid.reverbSize < 0.5f, "size ${humid.reverbSize}")
    }

    // Regression: without a pressure sensor the detune sat at 0.2 for good.
    @Test
    fun `without pressure the detune follows the median channel use`() {
        assertEquals(0.1f, texture(neutral.copy(channelUse = 0.0, channelUseConfidence = 1.0)).detune, 1e-6f)
        assertEquals(0.5f, texture(neutral.copy(channelUse = 1.0, channelUseConfidence = 1.0)).detune, 1e-6f)
        assertEquals(
            0.2f + (0.5f - 0.2f) * 0.5f,
            texture(neutral.copy(channelUse = 1.0, channelUseConfidence = 0.5)).detune,
            1e-6f,
        )
    }

    @Test
    fun `a reported pressure still sets the detune`() {
        val mood = neutral.copy(channelUse = 1.0, channelUseConfidence = 1.0)
        val high = texture(mood, env(1, pressure = 1040f), env(2, pressure = 1040f))
        assertEquals(0.1f, high.detune, 0.05f)
    }

    // Regression: without a light sensor the shimmer only followed the form.
    @Test
    fun `without light charging batteries lift the shimmer and draining ones do not`() {
        val base = texture(neutral).shimmer
        val charging = texture(neutral.copy(batteryTrend = 1.0, batteryTrendConfidence = 1.0)).shimmer
        val draining = texture(neutral.copy(batteryTrend = -1.0, batteryTrendConfidence = 1.0)).shimmer
        assertEquals(base + 0.5f, charging, 1e-6f)
        assertEquals(base, draining, 1e-6f)
    }

    @Test
    fun `a chord lasts 480 s on a quiet mesh and 120 s on a busy one`() {
        assertEquals(480.0, chordSeconds(0.0, 1.0, Rng(1L)), 1e-9)
        assertEquals(120.0, chordSeconds(1.0, 1.0, Rng(1L)), 1e-9)
    }

    @Test
    fun `without trusted activity a chord is drawn from the whole 120 to 480 s`() {
        val rng = Rng(7L)
        val draws = (1..400).map { chordSeconds(1.0, 0.0, rng) }
        assertTrue(draws.all { it in 120.0..480.0 })
        assertTrue(draws.min() < 140.0 && draws.max() > 460.0, "${draws.min()}..${draws.max()}")
    }

    @Test
    fun `our node's interference joins the channel use in the detune`() {
        val mood = neutral.copy(
            channelUse = 0.0,
            channelUseConfidence = 1.0,
            local = LocalSignals(interference = 1.0, interferenceConfidence = 1.0),
        )
        assertEquals(0.1f + 0.4f * 0.5f, texture(mood).detune, 1e-6f)
        val alone = neutral.copy(local = LocalSignals(interference = 1.0, interferenceConfidence = 1.0))
        assertEquals(0.5f, texture(alone).detune, 1e-6f)
    }

    @Test
    fun `rebroadcast copies our node hears join the silence in the reverb wetness`() {
        val mood = neutral.copy(
            silence = 0.0,
            silenceConfidence = 1.0,
            local = LocalSignals(duplication = 1.0, duplicationConfidence = 1.0),
        )
        assertEquals(0.3f + 0.4f * 0.5f, texture(mood).reverbWet, 1e-6f)
    }
}
