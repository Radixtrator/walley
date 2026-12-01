package com.radixtrator.wall_e

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoxBlurTest {

    private fun gray(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun red(p: Int) = (p shr 16) and 0xFF

    @Test
    fun uniformImageIsUnchanged() {
        val pixels = IntArray(7 * 5) { gray(123) }
        val expected = pixels.copyOf()
        BlurUtils.boxBlur(pixels, 7, 5, radius = 2, passes = 3)
        assertArrayEquals(expected, pixels)
    }

    @Test
    fun singlePassIsAPlainWindowAverage() {
        // One row: a single bright pixel in the middle, radius 1 -> spread evenly over 3 pixels.
        val pixels = intArrayOf(gray(0), gray(0), gray(90), gray(0), gray(0))
        BlurUtils.boxBlur(pixels, 5, 1, radius = 1, passes = 1)
        assertEquals(listOf(0, 30, 30, 30, 0), pixels.map(::red))
    }

    @Test
    fun blurIsSymmetricWithoutStreaks() {
        // A centred dot must blur into a symmetric blob; the old in-place version smeared
        // values along the scan direction.
        val w = 21
        val h = 21
        val pixels = IntArray(w * h) { gray(0) }
        pixels[10 * w + 10] = gray(255)
        BlurUtils.boxBlur(pixels, w, h, radius = 3, passes = 3)
        for (y in 0 until h) for (x in 0 until w) {
            val v = red(pixels[y * w + x])
            assertEquals("mirror x at $x,$y", v, red(pixels[y * w + (w - 1 - x)]))
            assertEquals("mirror y at $x,$y", v, red(pixels[(h - 1 - y) * w + x]))        }
        assertTrue(red(pixels[10 * w + 10]) < 255)
        assertTrue(red(pixels[10 * w + 10]) >= red(pixels[10 * w + 13]))
    }

    @Test
    fun alphaIsPreserved() {
        val pixels = IntArray(4 * 4) { gray(10 * it) }
        BlurUtils.boxBlur(pixels, 4, 4, radius = 2, passes = 3)
        pixels.forEach { assertEquals(0xFF, it ushr 24) }
    }

    @Test
    fun boxRadiusIsAtLeastOne() {
        assertEquals(1, BlurUtils.boxRadiusFor(0.1f))
        assertTrue(BlurUtils.boxRadiusFor(25f) > BlurUtils.boxRadiusFor(5f))
    }
}
