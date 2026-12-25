package com.soswitch.app.sensing.audio

import kotlin.math.log10
import kotlin.math.sqrt

// the published YAMNet parameters, from research/audioset/yamnet/params.py in
// tensorflow/models, read on 25 December 2026. they were used to train the model, so they are
// fixed here rather than configurable
object YamnetParams {
    const val SAMPLE_RATE_HZ = 16_000
    const val STFT_WINDOW_SAMPLES = 400      // 0.025 s
    const val STFT_HOP_SAMPLES = 160         // 0.010 s
    const val FFT_LENGTH = 512               // next power of two above 400
    const val SPECTROGRAM_BINS = FFT_LENGTH / 2 + 1
    const val MEL_BANDS = 64
    const val MEL_MIN_HZ = 125.0
    const val MEL_MAX_HZ = 7500.0
    const val LOG_OFFSET = 0.001
    const val PATCH_FRAMES = 96              // 0.96 s of 10 ms frames
    const val PATCH_HOP_FRAMES = 48          // 0.48 s, the one parameter params.py says may change

    // a patch of 96 frames starting at frame 48k uses samples from 160 x 48k to
    // 160 x (48k + 95) + 400, which is a window of 15600 samples starting every 7680. that is
    // exactly the 0.975 s input the LiteRT model takes, so cutting the waveform this way gives
    // the LiteRT model the same patches the full model would make itself
    const val WINDOW_SAMPLES = STFT_HOP_SAMPLES * (PATCH_FRAMES - 1) + STFT_WINDOW_SAMPLES
    const val WINDOW_HOP_SAMPLES = STFT_HOP_SAMPLES * PATCH_HOP_FRAMES
}

object Pcm {
    // 16 bit pcm to the [-1, 1] range YAMNet expects. inference.py in the YAMNet repository
    // divides by 32768, so -32768 becomes exactly -1 and 32767 becomes just under 1
    fun toFloat(sample: Short): Float = sample / 32768f

    fun toFloat(samples: ShortArray, count: Int = samples.size): FloatArray =
        FloatArray(count) { samples[it] / 32768f }

    // the mean of the channels, as inference.py does for a stereo file
    fun downmix(interleaved: FloatArray, channels: Int): FloatArray {
        require(channels > 0) { "channels must be positive" }
        require(interleaved.size % channels == 0) { "a frame is missing a channel" }
        return FloatArray(interleaved.size / channels) { i ->
            var sum = 0f
            for (c in 0 until channels) sum += interleaved[i * channels + c]
            sum / channels
        }
    }

    // root mean square level in dB relative to full scale, where a full scale square wave is
    // 0 dBFS. silence has no finite level, so it returns negative infinity rather than a
    // made up floor. this is a measurement only; no gate threshold is chosen here
    fun rmsDbfs(samples: FloatArray, from: Int = 0, to: Int = samples.size): Double {
        require(from in 0..to && to <= samples.size) { "range out of bounds" }
        if (to == from) return Double.NEGATIVE_INFINITY
        var sum = 0.0
        for (i in from until to) sum += samples[i].toDouble() * samples[i]
        val rms = sqrt(sum / (to - from))
        return if (rms == 0.0) Double.NEGATIVE_INFINITY else 20.0 * log10(rms)
    }
}

data class AudioWindow(
    // index of the window's first sample in the stream since the framer started
    val startSample: Long,
    val samples: FloatArray
) {
    override fun equals(other: Any?): Boolean =
        other is AudioWindow && startSample == other.startSample && samples.contentEquals(other.samples)

    override fun hashCode(): Int = 31 * startSample.hashCode() + samples.contentHashCode()
}

// cuts a continuous 16 kHz mono stream into 0.975 s windows every 0.48 s, holding no more
// than one window of audio, so memory stays bounded and raw audio never accumulates. a gap in
// capture must call reset, because a window spliced across a gap would be a sound that never
// happened. only whole windows are emitted, so the last fraction of a second before a reset is
// dropped rather than padded with invented silence
class YamnetFramer(
    private val windowSamples: Int = YamnetParams.WINDOW_SAMPLES,
    private val hopSamples: Int = YamnetParams.WINDOW_HOP_SAMPLES
) {
    init {
        require(windowSamples > 0 && hopSamples in 1..windowSamples) { "bad window or hop" }
    }

    private val ring = FloatArray(windowSamples)
    private var filled = 0
    private var nextWindowStart = 0L
    private var streamPosition = 0L

    var resets = 0
        private set

    fun push(samples: FloatArray, count: Int = samples.size): List<AudioWindow> {
        require(count in 0..samples.size) { "count out of bounds" }
        val out = ArrayList<AudioWindow>(1)
        for (i in 0 until count) {
            ring[(streamPosition % windowSamples).toInt()] = samples[i]
            streamPosition++
            if (filled < windowSamples) filled++
            if (filled == windowSamples && streamPosition - nextWindowStart == windowSamples.toLong()) {
                out += AudioWindow(nextWindowStart, copyWindow())
                nextWindowStart += hopSamples
            }
        }
        return out
    }

    fun reset() {
        resets++
        filled = 0
        nextWindowStart = streamPosition
    }

    private fun copyWindow(): FloatArray {
        val start = (nextWindowStart % windowSamples).toInt()
        return FloatArray(windowSamples) { ring[(start + it) % windowSamples] }
    }
}
