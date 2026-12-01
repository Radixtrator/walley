package com.radixtrator.wall_e

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class ShuffleDeckTest {

    private val images = listOf("a", "b", "c", "d", "e")

    @Test
    fun neverOpensWithTheAvoidedImage() {
        repeat(500) { seed ->
            val deck = dealShuffledDeck(images, avoidFirst = "c", random = Random(seed))
            assertNotEquals("seed $seed", "c", deck.first())
            assertEquals(images.sorted(), deck.sorted())
        }
    }

    @Test
    fun singleImageDeckIsLeftAlone() {
        assertEquals(listOf("a"), dealShuffledDeck(listOf("a"), avoidFirst = "a"))
    }

    @Test
    fun noAvoidedImageIsAPlainShuffle() {
        val deck = dealShuffledDeck(images, avoidFirst = null, random = Random(1))
        assertEquals(images.sorted(), deck.sorted())
    }
}
