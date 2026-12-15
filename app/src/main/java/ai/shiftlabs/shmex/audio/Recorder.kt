package ai.shiftlabs.shmex.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** One finished recording: 16 kHz mono 16-bit samples. */
class Recording(val pcm: ByteArray, val peak: Int) {
    val millis: Long get() = pcm.size / 2 * 1000L / Recorder.SAMPLE_RATE

    fun toWav(): ByteArray {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        header.putInt(Recorder.SAMPLE_RATE).putInt(Recorder.SAMPLE_RATE * 2).putShort(2).putShort(16)
        header.put("data".toByteArray()).putInt(pcm.size)
        return header.array() + pcm
    }
}

class Recorder {

    @Volatile private var stopRequested = false

    /**
     * Records until [stop] is called or [maxMillis] passes. [onAudio] gets each 40 ms slice as it
     * is captured and [onLevel] its loudness, 0 to 1, both on a background thread.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(maxMillis: Long, onAudio: (ByteArray) -> Unit = {}, onLevel: (Float) -> Unit): Recording = withContext(Dispatchers.IO) {
        stopRequested = false
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, SAMPLE_RATE),
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("microphone unavailable")
        }

        val out = ByteArrayOutputStream()
        val slice = ShortArray(SAMPLE_RATE / 25) // 40 ms
        val bytes = ByteBuffer.allocate(slice.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        val maxBytes = maxMillis * SAMPLE_RATE / 1000 * 2
        var peak = 0
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("microphone busy")
            }
            // After "stop", keep going for a moment: the microphone runs slightly behind the
            // voice, and a quick tap shouldn't cost the last syllable.
            var tailSlices = 4
            while (out.size() < maxBytes) {
                if (stopRequested && tailSlices-- <= 0) break
                val read = record.read(slice, 0, slice.size)
                if (read <= 0) break
                var sum = 0.0
                for (i in 0 until read) {
                    val sample = slice[i].toInt()
                    val magnitude = abs(sample)
                    if (magnitude > peak) peak = magnitude
                    sum += sample.toDouble() * sample
                }
                bytes.clear()
                bytes.asShortBuffer().put(slice, 0, read)
                out.write(bytes.array(), 0, read * 2)
                onAudio(bytes.array().copyOf(read * 2))
                // Speech sits far below full scale, so stretch it to fill the meter.
                val rms = sqrt(sum / read) / Short.MAX_VALUE
                onLevel((rms * 9).toFloat().coerceIn(0f, 1f))
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
        Recording(out.toByteArray(), peak)
    }

    fun stop() {
        stopRequested = true
    }

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}
