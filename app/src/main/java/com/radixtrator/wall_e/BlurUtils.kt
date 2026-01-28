package com.radixtrator.wall_e

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Modern blur utility that replaces deprecated RenderScript.
 * Uses RenderEffect on API 31+ and StackBlur algorithm for older devices.
 */
object BlurUtils {
    
    private const val TAG = "BlurUtils"
    
    /**
     * Apply blur to a bitmap with the given radius (0-100).
     * The radius is normalized to work with both implementations.
     */
    fun applyBlur(context: Context, bitmap: Bitmap, radius: Float): Bitmap {
        if (radius <= 0f) {
            return applyDarkening(bitmap.copy(Bitmap.Config.ARGB_8888, true))
        }
        
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                applyBlurWithRenderEffect(bitmap, radius)
            } else {
                applyBlurWithStackBlur(bitmap, radius)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error applying blur", e)
            applyDarkening(bitmap.copy(Bitmap.Config.ARGB_8888, true))
        }
    }
    
    /**
     * Modern blur using RenderEffect (API 31+).
     * RenderEffect requires hardware acceleration, so we use a workaround with HardwareBuffer.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyBlurWithRenderEffect(bitmap: Bitmap, radius: Float): Bitmap {
        // For blur strength > 25, we downscale first for stronger effect
        val scaleFactor = if (radius > 25f) {
            0.25f + (0.75f * (100f - radius) / 75f)
        } else {
            1f
        }
        
        // RenderEffect blur radius is limited, so we use downscaling for stronger blur
        val actualRadius = radius.coerceIn(1f, 25f)
        
        // Downscale if needed
        val scaledBitmap = if (scaleFactor < 1f) {
            val scaledWidth = (bitmap.width * scaleFactor).toInt().coerceAtLeast(1)
            val scaledHeight = (bitmap.height * scaleFactor).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)
        } else {
            bitmap
        }
        
        // Create a RenderNode with the blur effect
        val renderNode = RenderNode("blur")
        renderNode.setPosition(0, 0, scaledBitmap.width, scaledBitmap.height)
        
        // Apply blur effect
        val blurEffect = RenderEffect.createBlurEffect(
            actualRadius, actualRadius,
            Shader.TileMode.CLAMP
        )
        renderNode.setRenderEffect(blurEffect)
        
        // Draw the bitmap to the render node
        val canvas = renderNode.beginRecording()
        canvas.drawBitmap(scaledBitmap, 0f, 0f, null)
        renderNode.endRecording()
        
        // Create output bitmap and render to it using HardwareRenderer
        val outputBitmap = Bitmap.createBitmap(
            scaledBitmap.width, scaledBitmap.height,
            Bitmap.Config.ARGB_8888
        )
        
        // Use ImageReader with HardwareBuffer to render
        val imageReader = ImageReader.newInstance(
            scaledBitmap.width, scaledBitmap.height,
            android.graphics.PixelFormat.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        )
        
        val hardwareRenderer = android.graphics.HardwareRenderer()
        hardwareRenderer.setSurface(imageReader.surface)
        hardwareRenderer.setContentRoot(renderNode)
        
        hardwareRenderer.createRenderRequest()
            .setWaitForPresent(true)
            .syncAndDraw()
        
        // Get the result
        val image = imageReader.acquireLatestImage()
        if (image != null) {
            val hardwareBuffer = image.hardwareBuffer
            if (hardwareBuffer != null) {
                val resultBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, null)
                    ?.copy(Bitmap.Config.ARGB_8888, true)
                hardwareBuffer.close()
                image.close()
                
                if (resultBitmap != null) {
                    // Apply darkening
                    applyDarkening(resultBitmap)
                    
                    // Upscale if we downscaled
                    val finalBitmap = if (scaleFactor < 1f) {
                        val upscaled = Bitmap.createScaledBitmap(resultBitmap, bitmap.width, bitmap.height, true)
                        if (scaledBitmap != bitmap) scaledBitmap.recycle()
                        resultBitmap.recycle()
                        upscaled
                    } else {
                        resultBitmap
                    }
                    
                    hardwareRenderer.destroy()
                    imageReader.close()
                    return finalBitmap
                }
            }
            image.close()
        }
        
        hardwareRenderer.destroy()
        imageReader.close()
        
        // Fallback to StackBlur if RenderEffect fails
        return applyBlurWithStackBlur(bitmap, radius)
    }
    
    /**
     * StackBlur algorithm - fast software blur that works on all API levels.
     * Based on Mario Klingemann's StackBlur algorithm.
     */
    private fun applyBlurWithStackBlur(bitmap: Bitmap, radius: Float): Bitmap {
        // For blur strength > 25, we downscale first for stronger effect
        val scaleFactor = if (radius > 25f) {
            0.25f + (0.75f * (100f - radius) / 75f)
        } else {
            1f
        }
        
        // StackBlur works well with larger radius values
        val actualRadius = ((radius / 100f) * 25f).toInt().coerceIn(1, 25)
        
        // Downscale if needed
        val scaledBitmap = if (scaleFactor < 1f) {
            val scaledWidth = (bitmap.width * scaleFactor).toInt().coerceAtLeast(1)
            val scaledHeight = (bitmap.height * scaleFactor).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bitmap, scaledWidth, scaledHeight, true)
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, true)
        }
        
        val width = scaledBitmap.width
        val height = scaledBitmap.height
        val pixels = IntArray(width * height)
        scaledBitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        
        // Apply horizontal blur
        blurHorizontal(pixels, width, height, actualRadius)
        
        // Apply vertical blur
        blurVertical(pixels, width, height, actualRadius)
        
        // Put pixels back
        scaledBitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        
        // Apply darkening
        applyDarkening(scaledBitmap)
        
        // Upscale if we downscaled
        return if (scaleFactor < 1f) {
            val upscaled = Bitmap.createScaledBitmap(scaledBitmap, bitmap.width, bitmap.height, true)
            scaledBitmap.recycle()
            upscaled
        } else {
            scaledBitmap
        }
    }
    
    private fun blurHorizontal(pixels: IntArray, width: Int, height: Int, radius: Int) {
        val div = radius * 2 + 1
        val divSum = (radius + 1) * (radius + 1)
        
        val rSum = IntArray(width)
        val gSum = IntArray(width)
        val bSum = IntArray(width)
        
        for (y in 0 until height) {
            var rRunning = 0
            var gRunning = 0
            var bRunning = 0
            
            // Initialize the running sum for the first pixel
            for (i in -radius..radius) {
                val x = i.coerceIn(0, width - 1)
                val pixel = pixels[y * width + x]
                val weight = radius + 1 - kotlin.math.abs(i)
                rRunning += ((pixel shr 16) and 0xFF) * weight
                gRunning += ((pixel shr 8) and 0xFF) * weight
                bRunning += (pixel and 0xFF) * weight
            }
            
            for (x in 0 until width) {
                pixels[y * width + x] = (0xFF shl 24) or
                        ((rRunning / divSum).coerceIn(0, 255) shl 16) or
                        ((gRunning / divSum).coerceIn(0, 255) shl 8) or
                        (bRunning / divSum).coerceIn(0, 255)
                
                if (x < width - 1) {
                    // Update running sum
                    val leftX = (x - radius).coerceIn(0, width - 1)
                    val rightX = (x + radius + 1).coerceIn(0, width - 1)
                    val leftPixel = pixels[y * width + leftX]
                    val rightPixel = pixels[y * width + rightX]
                    
                    rRunning += ((rightPixel shr 16) and 0xFF) - ((leftPixel shr 16) and 0xFF)
                    gRunning += ((rightPixel shr 8) and 0xFF) - ((leftPixel shr 8) and 0xFF)
                    bRunning += (rightPixel and 0xFF) - (leftPixel and 0xFF)
                }
            }
        }
    }
    
    private fun blurVertical(pixels: IntArray, width: Int, height: Int, radius: Int) {
        val div = radius * 2 + 1
        val divSum = (radius + 1) * (radius + 1)
        
        for (x in 0 until width) {
            var rRunning = 0
            var gRunning = 0
            var bRunning = 0
            
            // Initialize the running sum for the first pixel
            for (i in -radius..radius) {
                val y = i.coerceIn(0, height - 1)
                val pixel = pixels[y * width + x]
                val weight = radius + 1 - kotlin.math.abs(i)
                rRunning += ((pixel shr 16) and 0xFF) * weight
                gRunning += ((pixel shr 8) and 0xFF) * weight
                bRunning += (pixel and 0xFF) * weight
            }
            
            for (y in 0 until height) {
                pixels[y * width + x] = (0xFF shl 24) or
                        ((rRunning / divSum).coerceIn(0, 255) shl 16) or
                        ((gRunning / divSum).coerceIn(0, 255) shl 8) or
                        (bRunning / divSum).coerceIn(0, 255)
                
                if (y < height - 1) {
                    // Update running sum
                    val topY = (y - radius).coerceIn(0, height - 1)
                    val bottomY = (y + radius + 1).coerceIn(0, height - 1)
                    val topPixel = pixels[topY * width + x]
                    val bottomPixel = pixels[bottomY * width + x]
                    
                    rRunning += ((bottomPixel shr 16) and 0xFF) - ((topPixel shr 16) and 0xFF)
                    gRunning += ((bottomPixel shr 8) and 0xFF) - ((topPixel shr 8) and 0xFF)
                    bRunning += (bottomPixel and 0xFF) - (topPixel and 0xFF)
                }
            }
        }
    }
    
    /**
     * Apply a 30% darkening overlay to the bitmap.
     */
    private fun applyDarkening(bitmap: Bitmap): Bitmap {
        val canvas = Canvas(bitmap)
        val paint = Paint()
        paint.color = Color.argb(77, 0, 0, 0) // 30% black overlay
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
        return bitmap
    }
}
