package com.vabugeode.app.ui

import android.media.AudioTrack
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack

// Robolectric 4.14 models native_write_byte but not native_write_short. Use the same
// PCM and delegate to its byte implementation. The actual AudioTrack wrapper stays in use.
@Implements(AudioTrack::class)
class ImprintTrackShadow : ShadowAudioTrack() {
    @Implementation
    protected fun native_write_short(
        samples: ShortArray, offset: Int, length: Int, encoding: Int, blocking: Boolean,
    ): Int {
        val bytes = ByteBuffer.allocate(length * 2).order(ByteOrder.nativeOrder())
        bytes.asShortBuffer().put(samples, offset, length)
        val count = native_write_byte(bytes.array(), 0, bytes.capacity(), encoding, blocking)
        return if (count < 0) count else count / 2
    }
}
