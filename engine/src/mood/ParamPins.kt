package org.meshtastic.aether.mood

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * One row of the Debug Panel that can be pinned: [label] is the row's name in [ParamValues.describe], [flag] the
 * `--tune` key (the label with dashes), and [min]..[max] the comfort range a pin is held in, the same range the mesh
 * drives the parameter through. [step] is how far one Lower or Raise moves a pin.
 */
enum class ParamKey(val label: String, val min: Double, val max: Double, val step: Double) {
    TurnTime("turn time", RotationTargets.MIN_PERIOD_SECONDS, RotationTargets.QUIET_PERIOD_SECONDS, TURN_STEP_S),
    RotationDirection("rotation direction", -1.0, 1.0, 2.0),
    Tilt("tilt", 0.0, RotationIntegrator.MAX_OFFSET_DEGREES, 1.0),
    Wobble("wobble", 0.0, RotationIntegrator.MAX_OFFSET_DEGREES, HALF_STEP),
    PhraseSpeed("phrase speed", PHRASE_SPEED_BANDS.first(), PHRASE_SPEED_BANDS.last(), 1.0),
    ModeLean("mode lean", -1.0, 1.0, UNIT_STEP),
    PentatonicBias("pentatonic bias", 0.0, 1.0, UNIT_STEP),
    Gravity("gravity", 0.0, 1.0, UNIT_STEP),
    BreathPeriod(
        "breath period",
        octaves(-VisualClocks.BREATH_OCTAVES),
        octaves(VisualClocks.BREATH_OCTAVES),
        SCALE_STEP,
    ),
    DriftPeriod("drift period", octaves(-VisualClocks.DRIFT_OCTAVES), octaves(VisualClocks.DRIFT_OCTAVES), SCALE_STEP),
    AnchorPeriod(
        "anchor period",
        octaves(-VisualClocks.ANCHOR_OCTAVES),
        octaves(VisualClocks.ANCHOR_OCTAVES),
        SCALE_STEP,
    ),
    ;

    val flag: String get() = label.replace(' ', '-')

    /**
     * [value] held in this parameter's comfort range: a direction is its sign, a phrase speed the nearest band, and
     * anything else clamped to [min]..[max]. Null for a value that is not finite.
     */
    fun hold(value: Double): Double? = when {
        !value.isFinite() -> null
        this == RotationDirection -> if (value < 0.0) -1.0 else 1.0
        this == PhraseSpeed -> PHRASE_SPEED_BANDS.minBy { abs(it - value) }
        else -> value.coerceIn(min, max)
    }

    /** [value] moved [steps] steps (negative lowers): a direction flips, a phrase speed moves band by band. */
    fun nudge(value: Double, steps: Int): Double {
        val held = hold(value) ?: return requireNotNull(hold(min))
        return when (this) {
            RotationDirection -> if (steps % 2 == 0) held else -held

            PhraseSpeed -> {
                val at = PHRASE_SPEED_BANDS.indexOfFirst { it == held }
                PHRASE_SPEED_BANDS[(at + steps).coerceIn(0, PHRASE_SPEED_BANDS.lastIndex)]
            }

            // Rounded to the step so repeated presses land on tidy values and not on float drift.
            else -> requireNotNull(hold(((held + steps * step) / step).roundToInt() * step))
        }
    }

    /** This parameter's value in [p]. */
    fun of(p: ParamValues): Double = when (this) {
        TurnTime -> p.rotationPeriodSeconds
        RotationDirection -> p.rotationDirection.toDouble()
        Tilt -> p.tiltDegrees
        Wobble -> p.wobbleDegrees
        PhraseSpeed -> p.phraseSpeed
        ModeLean -> p.modeLean
        PentatonicBias -> p.scalePentatonicBias
        Gravity -> p.gravity
        BreathPeriod -> p.breathPeriodScale
        DriftPeriod -> p.driftPeriodScale
        AnchorPeriod -> p.anchorPeriodScale
    }

    companion object {
        /** The key whose [flag] is [name], ignoring case; null for none. */
        fun byFlag(name: String): ParamKey? = entries.firstOrNull { it.flag.equals(name.trim(), ignoreCase = true) }

        /** The `--tune` keys, for an error message. */
        fun flagList(): String = entries.joinToString(", ") { it.flag }
    }
}

private fun octaves(n: Double) = 2.0.pow(n)

/** One press moves a turn time 30 s, a degree of wobble a half, a 0..1 value a tenth and a clock period 5 percent. */
private const val TURN_STEP_S = 30.0
private const val HALF_STEP = 0.5
private const val UNIT_STEP = 0.1
private const val SCALE_STEP = 0.05

/**
 * The parameters held at a value for this session, in place of what the mesh drives. Each pin is kept inside its
 * [ParamKey] comfort range, and tilt and wobble together never pass [RotationIntegrator.MAX_OFFSET_DEGREES], as the
 * engine holds them. Immutable: [pin] and [unpin] return a new set.
 */
class ParamPins private constructor(private val values: Map<ParamKey, Double>) {
    val keys: Set<ParamKey> get() = values.keys

    val isEmpty: Boolean get() = values.isEmpty()

    operator fun get(key: ParamKey): Double? = values[key]

    operator fun contains(key: ParamKey): Boolean = key in values

    /** These pins with [key] held at [value] in its range; a non-finite value leaves the set as it was. */
    fun pin(key: ParamKey, value: Double): ParamPins {
        val held = key.hold(value) ?: return this
        return ParamPins(values + (key to held))
    }

    fun unpin(key: ParamKey): ParamPins = if (key in values) ParamPins(values - key) else this

    /**
     * [p] with every pinned parameter replaced by its pin and its driver named "pinned". A pinned tilt or wobble is
     * held so the two together stay inside the engine's 20 degree cap, the tilt first.
     */
    fun applyTo(p: ParamValues): ParamValues {
        if (values.isEmpty()) return p
        fun held(key: ParamKey) = values.getOrElse(key) { key.of(p) }
        val tilt = held(ParamKey.Tilt)
        // Only a pinned tilt or wobble is re-capped, so a driven pair is left exactly as the mesh set it.
        val rotating = ParamKey.Tilt in values || ParamKey.Wobble in values
        return p.copy(
            rotationPeriodSeconds = held(ParamKey.TurnTime),
            rotationDirection = held(ParamKey.RotationDirection).toInt(),
            directionStrength = if (ParamKey.RotationDirection in values) 1.0 else p.directionStrength,
            tiltDegrees = if (rotating) RotationTargets.cappedTilt(tilt) else p.tiltDegrees,
            wobbleDegrees = if (rotating) {
                RotationTargets.cappedWobble(
                    tilt,
                    held(ParamKey.Wobble),
                )
            } else {
                p.wobbleDegrees
            },
            phraseSpeed = held(ParamKey.PhraseSpeed),
            modeLean = held(ParamKey.ModeLean),
            scalePentatonicBias = held(ParamKey.PentatonicBias),
            gravity = held(ParamKey.Gravity),
            breathPeriodScale = held(ParamKey.BreathPeriod),
            driftPeriodScale = held(ParamKey.DriftPeriod),
            anchorPeriodScale = held(ParamKey.AnchorPeriod),
            drivers = pinnedDrivers(p.drivers),
        )
    }

    private fun pinnedDrivers(d: ParamDrivers): ParamDrivers {
        fun of(key: ParamKey, driver: String?) = if (key in values) PINNED else driver
        return d.copy(
            rotationSpeed = of(ParamKey.TurnTime, d.rotationSpeed),
            rotationDirection = of(ParamKey.RotationDirection, d.rotationDirection),
            tilt = of(ParamKey.Tilt, d.tilt),
            wobble = of(ParamKey.Wobble, d.wobble),
            phraseSpeed = of(ParamKey.PhraseSpeed, d.phraseSpeed),
            modeLean = of(ParamKey.ModeLean, d.modeLean),
            scalePentatonicBias = of(ParamKey.PentatonicBias, d.scalePentatonicBias),
            gravity = of(ParamKey.Gravity, d.gravity),
            breath = of(ParamKey.BreathPeriod, d.breath),
            drift = of(ParamKey.DriftPeriod, d.drift),
            anchor = of(ParamKey.AnchorPeriod, d.anchor),
            readings = d.readings - values.keys.map { it.label }.toSet(),
        )
    }

    /** The pins as `--tune` takes them, `key=value` joined by commas; empty with none. */
    fun format(): String = values.entries.sortedBy { it.key.ordinal }.joinToString(",") { (k, v) ->
        "${k.flag}=${formatDecimal(v, 2)}"
    }

    override fun equals(other: Any?): Boolean = other is ParamPins && other.values == values

    override fun hashCode(): Int = values.hashCode()

    override fun toString(): String = "ParamPins(${format()})"

    companion object {
        /** The driver a pinned row shows. */
        const val PINNED = "pinned"

        val NONE = ParamPins(emptyMap())

        /**
         * `--tune` values, each `key=value` with several joined by commas (`tilt=8,wobble=2`), later keys winning.
         * A direction also takes `clockwise` or `counter-clockwise`. Returns the pins, or the error to show.
         */
        fun parse(texts: List<String>): Result<ParamPins> = runCatching {
            texts.flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }.fold(NONE) { pins, entry ->
                val eq = entry.indexOf('=')
                val name = if (eq > 0) entry.substring(0, eq) else entry
                val key = requireNotNull(ParamKey.byFlag(name)) { "unknown key \"$name\"" }
                val raw = if (eq > 0) entry.substring(eq + 1).trim() else ""
                pins.pin(key, requireNotNull(valueOf(key, raw)) { "\"$raw\" is not a value for ${key.flag}" })
            }
        }

        private fun valueOf(key: ParamKey, raw: String): Double? = when {
            key == ParamKey.RotationDirection && raw.equals("clockwise", ignoreCase = true) -> 1.0
            key == ParamKey.RotationDirection && raw.equals("counter-clockwise", ignoreCase = true) -> -1.0
            else -> raw.toDoubleOrNull()?.takeIf { it.isFinite() }
        }

        /** The usage line for a bad `--tune` value. */
        fun usage(): String = "expected key=value with keys ${ParamKey.flagList()}"
    }
}
