package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

class SceneLayoutTest {
    /**
     * A crowd heavier than the disc holds at [SceneModel.MIN_SEPARATION],
     * so some spiral walks run their full length.
     */
    private fun crowd(n: Int, seed: Int): List<Orb> {
        val rnd = Random(seed)
        return List(n) { i ->
            val p = if (i % 5 == 0) {
                null
            } else {
                GeoPoint(
                    41.8 + rnd.nextDouble(-1.0, 1.0),
                    -87.6 + rnd.nextDouble(-1.0, 1.0),
                )
            }
            Orb(rnd.nextLong(1, 1L shl 32), null, p)
        }
    }

    @Test
    fun theGridKeepsTheSamePlacesAsCheckingEveryPair() {
        val orbs = crowd(600, 7)
        SceneLayout(AmbientLook()).layout(orbs, GeoPoint(41.8, -87.6), 1.6)
        val expected = crowd(600, 7)
        BruteForceLayout.layout(expected, GeoPoint(41.8, -87.6), 1.6)
        for ((a, b) in orbs.sortedBy { it.node }.zip(expected.sortedBy { it.node })) {
            assertEquals(b.x, a.x, 0.0, "x of ${a.node}")
            assertEquals(b.y, a.y, 0.0, "y of ${a.node}")
        }
    }

    @Test
    fun theSpacingHoldsUntilACrowdWouldFillTheDisc() {
        assertEquals(SceneModel.MIN_SEPARATION, separationFor(0, 1.78))
        assertEquals(SceneModel.MIN_SEPARATION, separationFor(1000, 1.78))
        val tighter = separationFor(2000, 1.78)
        assertTrue(tighter < SceneModel.MIN_SEPARATION, "2000 orbs at $tighter")
        assertTrue(separationFor(8000, 1.78) < tighter)
    }

    // Before the spacing adapted, a crowd past what the disc holds left hundreds of orbs piled where they landed.
    @Test
    fun aCrowdPastTheDiscsRoomStillGetsApart() {
        val orbs = crowd(2500, 11)
        val aspect = 1.78
        SceneLayout(AmbientLook()).layout(orbs, GeoPoint(41.8, -87.6), aspect)
        val sep = separationFor(orbs.size, aspect)
        var crowded = 0
        for (i in orbs.indices) {
            val near = orbs.indices.any { j ->
                val dx = (orbs[j].x - orbs[i].x) * aspect
                val dy = orbs[j].y - orbs[i].y
                j != i && dx * dx + dy * dy < sep * sep
            }
            if (near) crowded++
        }
        assertTrue(crowded < orbs.size / 100, "$crowded of ${orbs.size} orbs still crowd a neighbour")
    }

    @Test
    fun aRegionsWorthOfNodesLaysOutQuickly() {
        val orbs = crowd(3000, 3)
        val layout = SceneLayout(AmbientLook())
        layout.layout(orbs, null, 1.78)
        val took = measureTime { layout.layout(orbs, null, 1.78) }
        // Generous for unoptimized Kotlin/Native test builds on CI: about 3 s on the iOS simulator, under 0.2 s on the
        // JVM. Checking every pair takes several times longer, and the stall this guards against longer still.
        assertTrue(took.inWholeMilliseconds < 10_000, "3000 orbs took $took")
        println("SceneLayout 3000 orbs: $took")
    }
}
