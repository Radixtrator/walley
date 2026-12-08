package com.radixtrator.wall_e

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class SlideshowQueueTest {

    private class MemoryStore : SlideshowQueue.Store {
        var saved = SlideshowQueue.Saved()
        override fun load() = saved
        override fun save(saved: SlideshowQueue.Saved) { this.saved = saved }
    }

    private val images = listOf("a", "b", "c", "d", "e")

    private fun SlideshowQueue.showNext(): String =
        peek(randomOrder = true)!!.also { markShown(it) }

    @Test
    fun everyImageOnceBeforeAnyRepeats() {
        repeat(200) { seed ->
            val queue = SlideshowQueue(MemoryStore(), Random(seed))
            queue.setImages(images, images.toSet())
            repeat(4) { round ->
                val shown = List(images.size) { queue.showNext() }
                assertEquals("seed $seed round $round", images.sorted(), shown.sorted())
            }
        }
    }

    @Test
    fun newRoundDoesNotOpenWithTheImageThatIsUp() {
        repeat(200) { seed ->
            val queue = SlideshowQueue(MemoryStore(), Random(seed))
            queue.setImages(images, images.toSet())
            val firstRound = List(images.size) { queue.showNext() }
            assertNotEquals("seed $seed", firstRound.last(), queue.showNext())
        }
    }

    @Test
    fun peekDoesNotUseTheImageUp() {
        val queue = SlideshowQueue(MemoryStore(), Random(3))
        queue.setImages(images, images.toSet())
        val next = queue.peek(randomOrder = true)
        assertEquals(next, queue.peek(randomOrder = true))
        assertEquals(next, queue.showNext())
    }

    @Test
    fun roundSurvivesARestart() {
        val store = MemoryStore()
        val first = SlideshowQueue(store, Random(1))
        first.setImages(images, images.toSet())
        val before = List(2) { first.showNext() }

        // A new process: same saved state, fresh queue object.
        val second = SlideshowQueue(store, Random(2))
        second.setImages(images, images.toSet())
        val after = List(3) { second.showNext() }

        assertEquals(images.sorted(), (before + after).sorted())
    }

    @Test
    fun addedImageJoinsTheCurrentRound() {
        val queue = SlideshowQueue(MemoryStore(), Random(5))
        queue.setImages(images, images.toSet())
        val before = List(2) { queue.showNext() }

        val more = images + "f"
        queue.setImages(more, more.toSet())
        val after = List(4) { queue.showNext() }

        assertEquals(more.sorted(), (before + after).sorted())
    }

    @Test
    fun switchedOffAlbumKeepsItsPlace() {
        val albumA = listOf("a1", "a2", "a3")
        val albumB = listOf("b1", "b2")
        val all = (albumA + albumB).toSet()
        val queue = SlideshowQueue(MemoryStore(), Random(7))

        queue.setImages(albumA, all)
        val firstA = queue.showNext()
        queue.setImages(albumB, all)
        List(albumB.size) { queue.showNext() }
        queue.setImages(albumA, all)
        val restOfA = List(albumA.size - 1) { queue.showNext() }

        assertEquals(albumA.sorted(), (listOf(firstA) + restOfA).sorted())
    }

    @Test
    fun duplicatesAcrossAlbumsCountOnce() {
        val queue = SlideshowQueue(MemoryStore(), Random(9))
        queue.setImages(listOf("a", "b", "a"), setOf("a", "b"))
        val round = List(2) { queue.showNext() }
        assertEquals(listOf("a", "b"), round.sorted())
    }

    @Test
    fun albumOrderFollowsTheLastShownImage() {
        val queue = SlideshowQueue(MemoryStore())
        queue.setImages(images, images.toSet())
        queue.markShown("c")
        assertEquals("d", queue.peek(randomOrder = false))
        queue.markShown("e")
        assertEquals("a", queue.peek(randomOrder = false))
    }

    @Test
    fun onlyTheFirstEngineSeesAChange() {
        val queue = SlideshowQueue(MemoryStore())
        assertEquals(true, queue.setImages(images, images.toSet()))
        assertEquals(false, queue.setImages(images, images.toSet()))
    }
}
