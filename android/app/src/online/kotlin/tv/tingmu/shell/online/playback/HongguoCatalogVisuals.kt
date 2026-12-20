package tv.tingmu.shell.online.playback

import android.graphics.Bitmap

/** The approved provider may supply a bounded, already decoded, non-secret thumbnail. No UI
 * URL resolver or IO. The provider must not recycle or replace its pixels during this session. */
internal class HongguoPoster private constructor(val image: Bitmap) {
    val bytes: Int get() = image.allocationByteCount

    companion object {
        fun fromProvider(image: Bitmap): HongguoPoster? = image.takeIf {
            !it.isRecycled && !it.isMutable && it.width in 1..512 && it.height in 1..640 &&
                it.allocationByteCount in 1..1_310_720
        }?.let(::HongguoPoster)
    }

}
