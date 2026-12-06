package com.radixtrator.wall_e

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShuffleHistoryTest {

    private val images = listOf("a", "b", "c", "d", "e")

    /** Plays the shuffle the way the engine does: pick, show, record. */
    private fun play(rounds: Int, seed: Int): List<String> {
        val random = Random(seed)
        val shown = mutableSetOf<String>()
        var current: String? = null
        val out = mutableListOf<String>()
        repeat(images.size * rounds) {
            val pick = pickShuffled(images, shown, current, random = random)!!
            out += pick
            shown += pick
            if (shown.containsAll(images)) { shown.clear(); shown += pick }
            current = pick
        }
        return out
    }

    @Test
    fun everyPhotoOncePerRound() {
        repeat(200) { seed ->
            val shown = play(rounds = 1, seed = seed)
            assertEquals("seed $seed", images.sorted(), shown.sorted())
        }
    }

    @Test
    fun neverTheSamePhotoTwiceInARow() {
        repeat(200) { seed ->
            play(rounds = 6, seed = seed).zipWithNext().forEach { (a, b) ->
                assertNotEquals("seed $seed", a, b)
            }
        }
    }

    @Test
    fun skipsShownCurrentAndExcluded() {
        repeat(200) { seed ->
            val pick = pickShuffled(images, setOf("a", "b"), "c", setOf("d"), Random(seed))
            assertEquals("e", pick)
        }
    }

    @Test
    fun finishedRoundStillAvoidsTheCurrentPhoto() {
        repeat(200) { seed ->
            val pick = pickShuffled(images, images.toSet(), "c", random = Random(seed))
            assertTrue(pick in images && pick != "c")
        }
    }

    @Test
    fun singlePhotoAndEmptySet() {
        assertEquals("a", pickShuffled(listOf("a"), setOf("a"), "a"))
        assertEquals(null, pickShuffled(emptyList(), emptySet(), null))
    }
}
