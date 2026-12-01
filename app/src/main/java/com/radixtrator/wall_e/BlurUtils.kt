package com.radixtrator.wall_e

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlin.math.roundToInt

/**
 * Lock-screen blur. Uses RenderEffect on API 31+ and a software box blur below that.
 *
 * The result is deliberately **smaller than the source**: a blurred image has no detail worth
 * storing at full size, so callers draw it scaled up into the same bounds as the original
 * (a `BitmapDrawable` filters when it scales). That keeps both the work and the cached bitmap
 * to a fraction of a full-screen image.
 */
object BlurUtils {

    private const val TAG = "BlurUtils"

    /** The blur is computed at this fraction of the source's size. */
    private const val WORK_SCALE = 0.25f

    /** Box passes for the software blur; three is a close approximation of a Gaussian. */
    private const val BOX_PASSES = 3

    /**
     * Blurs [bitmap] with strength [radius] (0-100) and darkens it slightly.
     *
     * Returns a new, usually smaller, bitmap the caller owns; [bitmap] is never modified.
     */
    fun applyBlur(context: Context, bitmap: Bitmap, radius: Float): Bitmap {
        if (radius <= 0f) {
            return applyDarkening(bitmap.copy(Bitmap.Config.ARGB_8888, true))
        }

        // Strength is in source pixels; the work happens at WORK_SCALE.
        val workRadius = (radius.coerceIn(1f, 100f) * WORK_SCALE).coerceAtLeast(1f)

        val small = downscale(bitmap)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    blurWithRenderEffect(small, workRadius)?.let { return applyDarkening(it) }
                } catch (e: Exception) {
                    Log.w(TAG, "RenderEffect blur failed, falling back to software", e)
                }
            }
            return applyDarkening(blurInSoftware(small, workRadius))
        } catch (e: Exception) {
            Log.e(TAG, "Error applying blur", e)
            return applyDarkening(bitmap.copy(Bitmap.Config.ARGB_8888, true))
        } finally {
            if (small !== bitmap) small.recycle()
        }
    }

    private fun downscale(bitmap: Bitmap): Bitmap {
        val w = (bitmap.width * WORK_SCALE).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * WORK_SCALE).roundToInt().coerceAtLeast(1)
        // May return the source itself when the size already matches; the caller checks.
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    /**
     * Blurs on the GPU via RenderEffect (API 31+). Returns null if nothing was rendered.
     *
     * Every native resource is released in `finally`: this runs on each new image, and leaking a
     * renderer or buffer per image adds up in a process that lives for weeks.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun blurWithRenderEffect(source: Bitmap, radius: Float): Bitmap? {
        val width = source.width
        val height = source.height

        val renderNode = RenderNode("blur")
        var imageReader: ImageReader? = null
        var renderer: HardwareRenderer? = null
        var image: Image? = null
        var buffer: HardwareBuffer? = null
        var wrapped: Bitmap? = null
        try {
            renderNode.setPosition(0, 0, width, height)
            renderNode.setRenderEffect(
                RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            )
            val canvas = renderNode.beginRecording()
            try {
                canvas.drawBitmap(source, 0f, 0f, null)
            } finally {
                renderNode.endRecording()
            }

            imageReader = ImageReader.newInstance(
                width, height, PixelFormat.RGBA_8888, 1,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
            )
            renderer = HardwareRenderer().apply {
                setSurface(imageReader.surface)
                setContentRoot(renderNode)
            }
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()

            image = imageReader.acquireLatestImage() ?: return null
            buffer = image.hardwareBuffer ?: return null
            wrapped = Bitmap.wrapHardwareBuffer(buffer, null) ?: return null
            return wrapped.copy(Bitmap.Config.ARGB_8888, true)
        } finally {
            wrapped?.recycle()
            buffer?.close()
            image?.close()
            renderer?.destroy()
            imageReader?.close()
            renderNode.discardDisplayList()
        }
    }

    /** Software blur for API 30 and below (and if RenderEffect fails). */
    private fun blurInSoftware(source: Bitmap, radius: Float): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        boxBlur(pixels, width, height, boxRadiusFor(radius), BOX_PASSES)

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }

    /**
     * Box radius whose [BOX_PASSES]-fold repetition roughly matches RenderEffect's blur radius,
     * which Android turns into a Gaussian sigma of about `0.577 * radius + 0.5`.
     */
    internal fun boxRadiusFor(radius: Float): Int =
        (radius * 0.57735f + 0.5f).roundToInt().coerceAtLeast(1)

    /**
     * In-place separable box blur of ARGB [pixels], repeated [passes] times.
     *
     * Each pass reads from one buffer and writes to another, so a pixel is never averaged with
     * values that were already blurred in the same pass (which is what produced streaks before).
     * Edges are clamped. Pure JVM code, so it is unit-tested directly.
     */
    internal fun boxBlur(pixels: IntArray, width: Int, height: Int, radius: Int, passes: Int) {
        require(pixels.size == width * height) { "pixels does not match $width x $height" }
        if (width <= 0 || height <= 0 || radius <= 0 || passes <= 0) return
        val scratch = IntArray(pixels.size)
        repeat(passes) {
            boxPass(pixels, scratch, width, height, radius, horizontal = true)
            boxPass(scratch, pixels, width, height, radius, horizontal = false)
        }
    }

    /** One 1-D box pass from [src] into [dst], along rows or columns. */
    private fun boxPass(
        src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int, horizontal: Boolean
    ) {
        val lineCount = if (horizontal) height else width
        val lineLength = if (horizontal) width else height
        val step = if (horizontal) 1 else width
        val window = 2 * radius + 1
        val last = lineLength - 1

        for (line in 0 until lineCount) {
            val base = if (horizontal) line * width else line
            var a = 0; var r = 0; var g = 0; var b = 0
            // Prime the window centred on index 0, with the edge pixel repeated.
            for (i in -radius..radius) {
                val p = src[base + i.coerceIn(0, last) * step]
                a += p ushr 24; r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
            }
            for (i in 0..last) {
                dst[base + i * step] = ((a / window) shl 24) or ((r / window) shl 16) or
                    ((g / window) shl 8) or (b / window)
                // Slide: drop the pixel leaving on the left, add the one entering on the right.
                val out = src[base + (i - radius).coerceIn(0, last) * step]
                val inn = src[base + (i + radius + 1).coerceIn(0, last) * step]
                a += (inn ushr 24) - (out ushr 24)
                r += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

    /** Applies a 30% darkening overlay to [bitmap] in place. */
    private fun applyDarkening(bitmap: Bitmap): Bitmap {
        val canvas = Canvas(bitmap)
        val paint = Paint()
        paint.color = Color.argb(77, 0, 0, 0) // 30% black overlay
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
        return bitmap
    }
}
