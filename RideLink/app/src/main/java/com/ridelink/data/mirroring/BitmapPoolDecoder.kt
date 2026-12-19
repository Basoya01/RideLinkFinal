package com.ridelink.data.mirroring

import android.graphics.Bitmap
import android.graphics.BitmapFactory

class BitmapPoolDecoder {

    private val ring = arrayOfNulls<Bitmap>(3)
    private var nextSlot = 0
    private var lastWidth = 0
    private var lastHeight = 0

    @Synchronized
    fun decode(bytes: ByteArray, expectedWidth: Int, expectedHeight: Int): Bitmap? {
        if (expectedWidth != lastWidth || expectedHeight != lastHeight) {
            clear()
            lastWidth = expectedWidth
            lastHeight = expectedHeight
        }

        val slot = nextSlot
        nextSlot = (nextSlot + 1) % ring.size
        val reusable = ring[slot]

        val options = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = 1
            if (reusable != null && !reusable.isRecycled &&
                reusable.width == expectedWidth && reusable.height == expectedHeight
            ) {
                inBitmap = reusable
            }
        }

        val decoded = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }.getOrElse {
            val fallbackOptions = BitmapFactory.Options().apply {
                inMutable = true
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            runCatching {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, fallbackOptions)
            }.getOrNull()
        }

        if (decoded != null) {
            ring[slot] = decoded
        }
        return decoded
    }

    @Synchronized
    fun clear() {
        for (i in ring.indices) {
            ring[i] = null
        }
        lastWidth = 0
        lastHeight = 0
        nextSlot = 0
    }
}
