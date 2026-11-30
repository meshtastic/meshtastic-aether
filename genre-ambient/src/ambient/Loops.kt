package org.meshtastic.aether.ambient
import org.meshtastic.aether.music.DayState
import org.meshtastic.aether.music.FactorOracle
import org.meshtastic.aether.music.KuramotoField
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Tempo
import org.meshtastic.aether.music.Voice
import kotlin.math.max

/** The first [PAD_LOOPS] bed loops each hold one chord voice on the pad; the rest shimmer the top voice. */
private const val BED_LOOPS = 5
private const val PAD_LOOPS = 4
private const val TOP_VOICE = PAD_LOOPS - 1
private const val MEMORY_LOOPS = 3

/** Each loop first fires a random time after the start, at least this many seconds in. */
private const val BED_FIRST_SECONDS = 1.0
private const val MEMORY_FIRST_SECONDS = 5.0

private const val LOOP_DAY_WEIGHT = 0.6
private const val LOOP_FIRE_BASE = 0.35
private const val MIN_LOOP_NOTE_SECONDS = 1.0
private const val PAD_LOOP_LEVEL = 0.03f
private const val SHIMMER_LOOP_LEVEL = 0.05f
private const val PAD_LOOP_HOLD = 0.4
private const val SHIMMER_LOOP_HOLD = 0.3
private const val PAD_LOOP_VELOCITY = 0.48f
private const val SHIMMER_LOOP_VELOCITY = 0.36f
private const val LOOP_PAN_SPREAD = 0.4f

/** Memory loops recall recent mesh phrasing via [FactorOracle] or node motifs while the mesh is quiet. */
private const val REMEMBERED_NODES = 3
private const val FRAGMENT_NOTES = 2
private const val MIN_ORACLE_EVENTS = 4
private const val MEMORY_VELOCITY = 0.15f
private const val MEMORY_SECONDS = 3.2

/** Maximum Kuramoto coupling (rad/s) for bed loops when link quality is strong and trusted. */
private const val KURAMOTO_MAX_COUPLING = 0.045

private fun <T> MutableList<T>.swap(i: Int, j: Int) {
    val t = this[i]
    this[i] = this[j]
    this[j] = t
}

/**
 * Loops on prime periods that never line up: bed loops that hold chord voices on the pad or shimmer, and memory loops
 * that recall the motifs of recently heard nodes. The period order is shuffled from the seed.
 */
internal class Loops(
    private val score: Score,
    private val rng: Rng,
    private val nodes: NodeRegistry,
    private val motifs: MotifMemory,
    private val oracle: FactorOracle,
    private val voiceOf: (Long) -> Voice,
) {
    private class Loop(var nextFrame: Long, val baseSeconds: Double, val index: Int)

    private val periods = PERIODS.toMutableList().also { list ->
        for (i in list.lastIndex downTo 1) list.swap(i, rng.nextInt(i + 1))
    }
    private val bed = ArrayList<Loop>()
    private val memory = ArrayList<Loop>()
    private var field: KuramotoField? = null
    private var fieldFrame = 0L

    fun start(nowFrame: Long) {
        val bedPeriods = DoubleArray(BED_LOOPS) { periods[it] }
        val initPhases = DoubleArray(BED_LOOPS) { i ->
            val firstSec = rng.range(BED_FIRST_SECONDS, periods[i])
            bed += Loop(nowFrame + score.sec(firstSec), periods[i], i)
            (1.0 - firstSec / periods[i]).coerceIn(0.0, 0.999)
        }
        field = KuramotoField(bedPeriods, initPhases)
        fieldFrame = nowFrame
        for (i in BED_LOOPS until BED_LOOPS + MEMORY_LOOPS) {
            memory += Loop(nowFrame + score.sec(rng.range(MEMORY_FIRST_SECONDS, periods[i])), periods[i], i)
        }
    }

    /** Fires every loop due before [to]. */
    fun run(nowFrame: Long, to: Long, day: DayState) {
        val active = (LOOP_DAY_WEIGHT * day.density + (1 - LOOP_DAY_WEIGHT) * score.mood.density).coerceIn(0.0, 1.0)
        val kuramoto = field
        val dtSec = (to - fieldFrame).coerceAtLeast(0L) / score.sampleRate.toDouble()
        if (kuramoto != null && dtSec > 0.0) {
            val coupling = KURAMOTO_MAX_COUPLING * score.mood.linkQuality * score.mood.linkQualityConfidence
            val scale = Tempo.loopPeriodSeconds(periods[0], day.density, score.phraseSpeed()) / periods[0]
            val startFrame = fieldFrame
            var elapsed = 0.0
            val stepSec = 0.25
            while (elapsed < dtSec) {
                val h = minOf(stepSec, dtSec - elapsed)
                val fireAt = max(startFrame + score.sec(elapsed + h), nowFrame)
                kuramoto.advance(h, coupling, scale) { idx ->
                    val fires = rng.nextDouble() < LOOP_FIRE_BASE + (1 - LOOP_FIRE_BASE) * active
                    if (fires) fireBed(bed[idx], fireAt, day)
                }
                elapsed += h
            }
            fieldFrame = to
        }
        for (loop in memory) {
            while (loop.nextFrame < to) {
                val at = max(loop.nextFrame, nowFrame)
                fireMemory(loop, at)
                loop.nextFrame = at + score.sec(period(loop.baseSeconds, day))
            }
        }
    }

    private fun fireBed(loop: Loop, at: Long, day: DayState) {
        val levels = score.levels(at)
        val tones = score.chord.voiceSemitones
        if (loop.index < PAD_LOOPS) {
            val length = score.clip(at, score.sec(loop.baseSeconds * PAD_LOOP_HOLD))
            if (levels.getValue(Voice.Pad) > PAD_LOOP_LEVEL && length >= score.sec(MIN_LOOP_NOTE_SECONDS)) {
                score.notes += NoteEvent(
                    at, Voice.Pad, score.padHz(tones[loop.index]), PAD_LOOP_VELOCITY,
                    (loop.index - (PAD_LOOPS - 1) / 2f) * LOOP_PAN_SPREAD, Score.LOOP_SEND, length,
                    day.brightness.toFloat(),
                )
            }
        } else {
            val length = score.clip(at, score.sec(loop.baseSeconds * SHIMMER_LOOP_HOLD))
            if (levels.getValue(Voice.Shimmer) > SHIMMER_LOOP_LEVEL && length >= score.sec(MIN_LOOP_NOTE_SECONDS)) {
                score.notes += NoteEvent(
                    at, Voice.Shimmer, score.padHz(tones[TOP_VOICE]), SHIMMER_LOOP_VELOCITY, 0f, Score.SHIMMER_SEND,
                    length, Score.SHIMMER_BRIGHTNESS,
                )
            }
        }
    }

    private fun fireMemory(loop: Loop, at: Long) {
        val recent = nodes.recentlyHeard(REMEMBERED_NODES)
        if (!score.mood.quiet || recent.isEmpty()) return
        val chord = score.chord
        if (oracle.size >= MIN_ORACLE_EVENTS) {
            val phrase = oracle.phrase(FRAGMENT_NOTES, rng)
            var offset = 0.0
            for (j in phrase.indices) {
                val ev = phrase[j]
                if (j > 0) offset += ev.gapSeconds
                score.emit(
                    NoteEvent(
                        at + score.sec(offset), ev.voice, Ornaments.pitchHz(ev.role, ev.band, chord, score.keyHz),
                        MEMORY_VELOCITY, nodes.panOf(ev.node), Score.LOOP_SEND, score.sec(MEMORY_SECONDS),
                        Score.MEMORY_BRIGHTNESS, ev.node, nodes.azimuthOf(ev.node),
                    ),
                )
            }
            return
        }
        val id = recent[loop.index % recent.size]
        val motif = motifs.current(id)
        val from = loop.index % (motif.size - FRAGMENT_NOTES + 1)
        val band = Ornaments.band(id)
        val pan = nodes.panOf(id)
        val azimuth = nodes.azimuthOf(id)
        for (j in 0 until FRAGMENT_NOTES) {
            val k = from + j
            val intended = at + score.sec(if (j == 0) 0.0 else motif.gaps[k])
            score.emit(
                NoteEvent(
                    intended, voiceOf(id), Ornaments.pitchHz(motif.roles[k], band, chord, score.keyHz),
                    MEMORY_VELOCITY, pan, Score.LOOP_SEND, score.sec(MEMORY_SECONDS), Score.MEMORY_BRIGHTNESS, id,
                    azimuth,
                ),
            )
        }
    }

    private fun period(base: Double, day: DayState): Double =
        Tempo.loopPeriodSeconds(base, day.density, score.phraseSpeed())

    private companion object {
        /** Prime loop periods in seconds, so no two loops line up for long. */
        val PERIODS = listOf(17.0, 19.0, 23.0, 29.0, 31.0, 37.0, 41.0, 43.0, 47.0, 53.0, 59.0)
    }
}
