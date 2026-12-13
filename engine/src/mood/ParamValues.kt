package org.meshtastic.aether.mood

/**
 * One overlay row. [driver] is the signal that moves it, or null when there is no data and the value is the neutral
 * constant; [reading] is that signal's own value; [hold] is the sentence for the no-data case; [note] is an aside;
 * [key] is the parameter a pin holds.
 */
data class ParamInfo(
    val name: String,
    val value: String,
    val unit: String,
    val driver: String?,
    val reading: String? = null,
    val hold: String? = null,
    val note: String? = null,
    val key: ParamKey? = null,
) {
    /** What the driver column says: the driver with its value and note, or the holding sentence, or "no data". */
    val driverText: String
        get() = if (driver != null) {
            listOfNotNull(if (reading != null) "$driver $reading" else driver, note).joinToString(" - ")
        } else {
            hold ?: "no data"
        }
}

/**
 * Which signal currently drives each parameter; null means no data. [readings] holds each driver's own value by row
 * name.
 */
data class ParamDrivers(
    val rotationSpeed: String? = null,
    val rotationDirection: String? = null,
    val tilt: String? = null,
    val wobble: String? = null,
    val phraseSpeed: String? = null,
    val modeLean: String? = null,
    val scalePentatonicBias: String? = null,
    val gravity: String? = null,
    val breath: String? = null,
    val drift: String? = null,
    val anchor: String? = null,
    val readings: Map<String, String> = emptyMap(),
)

/**
 * The parameters the mesh turns, immutable. A mood with no data equals [NEUTRAL]: the neutral constants, except
 * the wobble, whose neutral sits inside its driven range. [rotationDirection] is the target, +1 clockwise and -1
 * counter-clockwise; [directionStrength] is how far past neutral the evidence for it is, 0..1.
 */
data class ParamValues(
    val rotationPeriodSeconds: Double = RotationTargets.NEUTRAL_PERIOD_SECONDS,
    val rotationDirection: Int = 1,
    val tiltDegrees: Double = RotationTargets.NEUTRAL_TILT_DEGREES,
    val wobbleDegrees: Double = RotationTargets.NEUTRAL_WOBBLE_DEGREES,
    /** Phrase tempo band: 0.5, 0.75, 1.0 or 1.5. */
    val phraseSpeed: Double = 1.0,
    /** -1 (lean dark) to 1 (lean bright); moves the mode by at most one step. */
    val modeLean: Double = 0.0,
    /** 0 (modal) to 1 (open toward pentatonic). */
    val scalePentatonicBias: Double = 0.0,
    val drivers: ParamDrivers = ParamDrivers(),
    val directionStrength: Double = 0.0,
    /** 0 (loose) to 1 (tight): how hard fresh links pull their nodes together and how small the orbits are. */
    val gravity: Double = NEUTRAL_GRAVITY,
    /**
     * The mesh's recent mean hop count, which a packet without a hop count is taken to have travelled; null until
     * enough packets carried one, when such a packet sits at the middle distance.
     */
    val meanHops: Double? = null,
    /** Multiplier on the period of the cloud and orb breathing: below 1 quicker, above 1 slower. */
    val breathPeriodScale: Double = 1.0,
    /** Multiplier on the period of the orbs' slow drift. */
    val driftPeriodScale: Double = 1.0,
    /** Multiplier on the period of the anchor ring's breath. */
    val anchorPeriodScale: Double = 1.0,
    /** Each node's overdue fade and relay share, for the visual, as they stood when these values were made. */
    val rhythm: RhythmLook = RhythmView.NONE,
) {
    /**
     * The overlay table: one row per parameter. [turningDirection] is the way the cloud is actually turning now
     * (the scene knows it); without it the direction row says it shows the target.
     */
    fun describe(turningDirection: Int? = null): List<ParamInfo> {
        fun row(name: String, value: String, unit: String, driver: String?, hold: String, note: String? = null) =
            ParamInfo(
                name,
                value,
                unit,
                driver,
                drivers.readings[name],
                if (driver == null) "holding $hold" else null,
                note,
                ParamKey.entries.firstOrNull { it.label == name },
            )
        val turnTime = formatDecimal(rotationPeriodSeconds, 0)
        val tilt = formatDecimal(tiltDegrees, 1)
        val wobble = formatDecimal(wobbleDegrees, 1)
        val speed = formatDecimal(phraseSpeed, 2)
        val lean = formatDecimal(modeLean, 2)
        val bias = formatDecimal(scalePentatonicBias, 2)
        val pull = formatDecimal(gravity, 2)
        val breath = formatDecimal(breathPeriodScale, 2)
        val drift = formatDecimal(driftPeriodScale, 2)
        val anchor = formatDecimal(anchorPeriodScale, 2)
        val target = directionName(rotationDirection)
        val directionValue = if (turningDirection == null) "target $target" else directionName(turningDirection)
        val turningOtherWay = turningDirection != null && turningDirection != rotationDirection
        val directionNote = if (turningOtherWay) "target $target" else null
        return listOf(
            row("turn time", turnTime, "s", drivers.rotationSpeed, "$turnTime s - no activity data"),
            row(
                "rotation direction",
                directionValue,
                "",
                drivers.rotationDirection,
                "$target - no trend data",
                directionNote,
            ),
            row("tilt", tilt, "deg", drivers.tilt, "$tilt deg - no pressure or hop data"),
            row(
                "wobble",
                wobble,
                "deg",
                drivers.wobble,
                "$wobble deg - no wind, channel or sender data",
                if (drivers.wobble == "senders" || drivers.wobble == "channel use") "no wind reports" else null,
            ),
            row("phrase speed", speed, "x", drivers.phraseSpeed, "$speed x - no activity data"),
            row("mode lean", lean, leanName(modeLean), drivers.modeLean, "$lean - no link or temperature data"),
            row("pentatonic bias", bias, "", drivers.scalePentatonicBias, "$bias - no sender data"),
            row("gravity", pull, "", drivers.gravity, "$pull - no link data"),
            row("breath period", breath, "x", drivers.breath, "$breath x - no activity data"),
            row("drift period", drift, "x", drivers.drift, "$drift x - no activity or link data"),
            row("anchor period", anchor, "x", drivers.anchor, "$anchor x - no link data"),
        )
    }

    private fun directionName(d: Int) = if (d >= 0) "clockwise" else "counter-clockwise"

    private fun leanName(lean: Double) = when {
        lean > LEAN_NAMED -> "bright"
        lean < -LEAN_NAMED -> "dark"
        else -> "neutral"
    }

    companion object {
        /** A mode lean past this either way is named bright or dark; inside it, neutral. */
        private const val LEAN_NAMED = 0.05

        /** Half-bound: a mesh with no link data neither clumps nor scatters. */
        const val NEUTRAL_GRAVITY = 0.5

        val NEUTRAL = ParamValues()
    }
}
