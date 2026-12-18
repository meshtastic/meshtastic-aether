package org.meshtastic.aether.fireplace

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.mood.MeshMood
import org.meshtastic.aether.mood.MoodSnapshot
import org.meshtastic.aether.mood.ParamPins
import org.meshtastic.aether.mood.ParamValues
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.Day
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.MusicComposer
import org.meshtastic.aether.music.MusicStatus
import org.meshtastic.aether.music.NodeFade
import org.meshtastic.aether.music.NodeRegistry
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Ornaments
import org.meshtastic.aether.music.Rng

/** The composer's own random stream. */
private const val RNG_STREAM = 23
private const val MAX_PENDING_PACKETS = 64
private const val HEARD_ENERGY = 1f
private const val WELCOME_ENERGY = 0.6f
private const val TOPOLOGY_ENERGY = 0.7f
private const val TEXTURE_SECONDS = 2.0
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3600L
private const val MILLIS_PER_MINUTE = 60_000L

/**
 * Pure, deterministic fireside sound with no music: the hearth crackles at random moments (livelier on a busy mesh), a
 * log knocks now and then and settles on the hour, and each packet is the fire's sound for its node (role picks the
 * class, hardware the member, node number the band) on a quarter-second grid. Weekday picks the wood, time of day the
 * brightness. Key, mode and form are waived for this genre.
 */
class FireplaceComposer(seed: Long, private val sampleRate: Int) : MusicComposer {
    private val rng = Rng.stream(seed, RNG_STREAM)
    private val mood = MeshMood()
    private val nodes = NodeRegistry()
    private val cast = FireplaceNodes()
    private val pending = ArrayDeque<MeshEvent.PacketHeard>()
    private val emitter = FireplaceEmitter(nodes, rng, sampleRate)
    private val gridFrames = (Ornaments.GRID_SECONDS * sampleRate).toLong().coerceAtLeast(1L)

    private var snapshot = MoodSnapshot.NEUTRAL
    private var started = false

    // Where the next texture, cooling and hour fall: kept, so overlapping lookahead windows play each once.
    private var nextTexture = 0L
    private var nextCool = 0L
    private var nextHour = 0L

    // The last grid point a packet took and how many it holds, so a later window never stacks a fourth on it.
    private var lastPoint = -1L
    private var onLastPoint = 0

    override var origin: GeoPoint?
        get() = nodes.origin
        set(value) {
            nodes.origin = value
        }

    /** The embers heard nodes have lit; they cool every few seconds. */
    internal val embers: EmberBed get() = cast.embers

    override fun moodSnapshot(): MoodSnapshot = snapshot

    override fun params(): ParamValues = snapshot.params

    override var pins: ParamPins by mood::pins

    override fun onEvent(e: MeshEvent) {
        mood.onEvent(e)
        when (e) {
            is MeshEvent.Self -> {
                nodes.selfNode = e.node
                e.position?.let { nodes.origin = it }
            }

            is MeshEvent.NodeSeen -> {
                nodes.place(e.node, e.position)
                cast.seen(e.node, e.role, e.hardware)
                if (e.firstThisSession && !mood.warmingUp) cast.claim(e.node, WELCOME_ENERGY)
            }

            is MeshEvent.NodeGone -> {
                nodes.remove(e.node)
                cast.gone(e.node)
            }

            is MeshEvent.PacketHeard -> onPacket(e)

            is MeshEvent.Neighbors ->
                if (e.neighbors.isNotEmpty() && !mood.warmingUp) cast.claim(e.node, TOPOLOGY_ENERGY)

            is MeshEvent.Route ->
                e.nodes.firstOrNull()?.takeIf { !mood.warmingUp }?.let { cast.claim(it, TOPOLOGY_ENERGY) }

            is MeshEvent.Connection, is MeshEvent.Environment, is MeshEvent.Health,
            is MeshEvent.Stats, is MeshEvent.Vitals, is MeshEvent.Hearing,
            -> Unit
        }
    }

    private fun onPacket(e: MeshEvent.PacketHeard) {
        if (mood.warmingUp) return
        nodes.heard(e.from, e.atMillis)
        val limit = if (e.kind == PacketKind.Encrypted) Ornaments.BREATH_THIN_RATE else Ornaments.THIN_RATE
        val keep = !e.limited && (mood.fastRate <= limit || rng.nextDouble() < limit / mood.fastRate)
        // The mood took it already; a sender over its rate or thinned out is alive but sounds nothing, text or not.
        if (!keep) return
        if (!FireplacePatterns.isBreath(e.kind)) cast.claim(e.from, HEARD_ENERGY)
        pending.addLast(e)
        if (pending.size > MAX_PENDING_PACKETS) pending.removeFirst()
    }

    override fun advance(nowFrame: Long, lookaheadFrames: Long, moment: LocalMoment): ComposerOutput {
        val windowEnd = nowFrame + lookaheadFrames
        val day = Day.at(moment)
        snapshot = mood.advance(moment.epochMillis)
        if (!started) {
            started = true
            nextTexture = nowFrame
            nextCool = nowFrame + (FireplacePatterns.EMBER_COOL_SECONDS * sampleRate).toLong()
            nextHour = nowFrame + (secondsToHour(moment) * sampleRate).toLong()
        }
        val notes = ArrayList<NoteEvent>()
        val controls = ArrayList<ControlEvent>()
        val wood = FireplacePatterns.woodFor(day.rootSemitones)
        emitter.hearth.woodTarget = wood
        emitter.hearth.brightness = day.brightness.toFloat()
        while (nextTexture < windowEnd) {
            val t = emitter.buildTexture(maxOf(nextTexture, nowFrame), day, snapshot, cast.embers.share())
            controls += ControlEvent.SetTexture(t.at, t.texture)
            nextTexture += (TEXTURE_SECONDS * sampleRate).toLong()
        }
        while (nextCool <= nowFrame) {
            val seconds = FireplacePatterns.EMBER_COOL_SECONDS
            cast.embers.cool(NodeFade.decay(EmberBed.COOL_DECAY, EmberBed.ENERGY_FLOOR, seconds, mood.packetsPerMinute))
            nextCool += (seconds * sampleRate).toLong()
        }
        while (nextHour < windowEnd) {
            emitter.hearth.settle(maxOf(nextHour, nowFrame), notes)
            nextHour += SECONDS_PER_HOUR * sampleRate
        }
        placePackets(nowFrame, moment, notes)
        emitter.hearth.emit(nowFrame, windowEnd, FireplacePatterns.crackleRate(snapshot), notes)
        notes.sortBy { it.atFrame }
        return ComposerOutput(notes, controls)
    }

    /** Seconds from [moment] to the next whole hour. */
    private fun secondsToHour(moment: LocalMoment): Double {
        val minute = Day.minuteOf(moment) % SECONDS_PER_MINUTE
        val into = (moment.epochMillis % MILLIS_PER_MINUTE) / MILLIS_PER_SECOND.toDouble()
        return (SECONDS_PER_MINUTE - minute) * SECONDS_PER_MINUTE - into
    }

    /**
     * Places every waiting packet from the next grid point on, at most [FireplacePatterns.PACKETS_PER_POINT] to a
     * point, so a burst rolls over the points after it; a packet that would sound past the ornament TTL is dropped.
     */
    private fun placePackets(nowFrame: Long, moment: LocalMoment, notes: MutableList<NoteEvent>) {
        if (pending.isEmpty()) return
        val ttlMs = (Ornaments.TTL_SECONDS * MILLIS_PER_SECOND).toLong()
        var at = -((-nowFrame).floorDiv(gridFrames)) * gridFrames
        var onPoint = 0
        if (lastPoint >= at) {
            at = lastPoint
            onPoint = onLastPoint
        }
        while (pending.isNotEmpty()) {
            val e = pending.removeFirst()
            if (onPoint == FireplacePatterns.PACKETS_PER_POINT) {
                at += gridFrames
                onPoint = 0
            }
            val left = ttlMs - emitter.ageMillis(e, moment.epochMillis, nowFrame, at)
            if (left < 0) continue
            emitter.emitPacket(at, e, cast.voiceFor(e), left, notes)
            onPoint++
            lastPoint = at
            onLastPoint = onPoint
        }
    }

    override fun statusAt(nowFrame: Long, moment: LocalMoment): MusicStatus = MusicStatus(
        key = "",
        mode = "",
        section = cast.embers.size.let { if (it == 1) "1 ember" else "$it embers" },
        headline = FireplacePatterns.headline(FireplacePatterns.burn(snapshot)),
    )
}
