package com.ridelink.data.mirroring

import android.graphics.Bitmap
import com.ridelink.domain.session.FrameEncoder
import java.io.ByteArrayOutputStream

class WebpFrameEncoder(
    private val quality: Int = 72
) : FrameEncoder {

    private val stream = ByteArrayOutputStream(96 * 1024)

    override fun encode(bitmap: Bitmap): ByteArray {
        stream.reset()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
        return stream.toByteArray()
    }
}
