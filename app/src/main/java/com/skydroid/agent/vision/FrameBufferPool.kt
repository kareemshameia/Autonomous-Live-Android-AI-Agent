package com.skydroid.agent.vision

import android.graphics.Bitmap
import java.util.ArrayDeque

/**
 * Fixed-size reusable Bitmap buffer pool to prevent GC churn and keep active vision streaming
 * strictly within the <80 MB RAM budget.
 */
class FrameBufferPool(private val maxPoolSize: Int = 3) {

    private val lock = Any()
    private val pool = ArrayDeque<Bitmap>(maxPoolSize)

    fun acquire(width: Int, height: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        synchronized(lock) {
            val iterator = pool.iterator()
            while (iterator.hasNext()) {
                val candidate = iterator.next()
                if (!candidate.isRecycled &&
                    candidate.width == safeW &&
                    candidate.height == safeH &&
                    candidate.config == config &&
                    candidate.isMutable
                ) {
                    iterator.remove()
                    return candidate
                }
            }
        }
        return Bitmap.createBitmap(safeW, safeH, config)
    }

    fun release(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled || !bitmap.isMutable) return
        synchronized(lock) {
            if (pool.size < maxPoolSize) {
                pool.addLast(bitmap)
            } else {
                bitmap.recycle()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            while (pool.isNotEmpty()) {
                val bmp = pool.removeFirst()
                if (!bmp.isRecycled) {
                    bmp.recycle()
                }
            }
        }
    }
}
