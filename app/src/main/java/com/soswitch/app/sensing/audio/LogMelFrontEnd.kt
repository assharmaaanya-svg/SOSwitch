package com.soswitch.app.sensing.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// the YAMNet log mel front end written out in Kotlin, following features.py in the YAMNet
// repository and tf.signal.linear_to_mel_weight_matrix in tensorflow's mel_ops.py, both read on
// 25 December 2026. both published models compute these features inside themselves from the
// waveform, so this is not on the inference path. it exists so that the features the model
// sees can be checked and logged on the phone, and so that the audio gate of Part IV can use
// the same spectrum the model does
//
// computed in double precision. the models compute in float32, so parity with a model's own
// log mel output is expected to about 1e-5 relative, not exactly
object LogMelFrontEnd {

    // periodic hann, 0.5 - 0.5 cos(2 pi n / N) for n in 0 until N, which is what tf.signal.stft
    // uses by default and what the tflite path of features.py builds by hand
    val hannWindow: DoubleArray = DoubleArray(YamnetParams.STFT_WINDOW_SAMPLES) { n ->
        0.5 - 0.5 * cos(2.0 * PI * n / YamnetParams.STFT_WINDOW_SAMPLES)
    }

    // htk mel scale with tensorflow's constants, mel = 1127 ln(1 + f / 700)
    fun hertzToMel(hz: Double): Double = 1127.0 * ln(1.0 + hz / 700.0)
    fun melToHertz(mel: Double): Double = 700.0 * (exp(mel / 1127.0) - 1.0)

    // a [spectrogramBins][melBands] matrix of triangles that are linear in mel and peak at 1.
    // the DC bin is left at zero as htk does, and the band edges are numBands + 2 points spaced
    // evenly in mel from the lower to the upper edge
    fun melWeights(
        melBands: Int = YamnetParams.MEL_BANDS,
        spectrogramBins: Int = YamnetParams.SPECTROGRAM_BINS,
        sampleRate: Double = YamnetParams.SAMPLE_RATE_HZ.toDouble(),
        lowerHz: Double = YamnetParams.MEL_MIN_HZ,
        upperHz: Double = YamnetParams.MEL_MAX_HZ
    ): Array<DoubleArray> {
        require(melBands > 0 && spectrogramBins > 1) { "bad sizes" }
        require(lowerHz >= 0 && lowerHz < upperHz && upperHz <= sampleRate / 2) { "bad edges" }
        val lowMel = hertzToMel(lowerHz)
        val highMel = hertzToMel(upperHz)
        val edges = DoubleArray(melBands + 2) { lowMel + it * (highMel - lowMel) / (melBands + 1) }
        val nyquist = sampleRate / 2
        return Array(spectrogramBins) { bin ->
            val row = DoubleArray(melBands)
            if (bin == 0) return@Array row
            val binMel = hertzToMel(bin * nyquist / (spectrogramBins - 1))
            for (b in 0 until melBands) {
                val lower = (binMel - edges[b]) / (edges[b + 1] - edges[b])
                val upper = (edges[b + 2] - binMel) / (edges[b + 2] - edges[b + 1])
                row[b] = max(0.0, min(lower, upper))
            }
            row
        }
    }

    private val weights: Array<DoubleArray> by lazy { melWeights() }

    // magnitude of the 512 point real dft of one 400 sample frame after the window. the frame
    // is zero padded at the end as tf.signal.stft does; the tflite path pads half before and
    // half after, which changes only the phase, so the magnitudes are the same
    fun magnitudeSpectrum(frame: DoubleArray): DoubleArray {
        require(frame.size == YamnetParams.STFT_WINDOW_SAMPLES) { "a frame is 400 samples" }
        val n = YamnetParams.FFT_LENGTH
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        for (i in frame.indices) re[i] = frame[i] * hannWindow[i]
        fft(re, im)
        return DoubleArray(YamnetParams.SPECTROGRAM_BINS) { sqrt(re[it] * re[it] + im[it] * im[it]) }
    }

    // log mel frames for a waveform, one per 160 samples while a full 400 sample frame fits,
    // with no padding at the end, as tf.signal.stft does with its default pad_end false
    fun logMel(waveform: FloatArray): Array<DoubleArray> {
        val w = YamnetParams.STFT_WINDOW_SAMPLES
        val h = YamnetParams.STFT_HOP_SAMPLES
        if (waveform.size < w) return emptyArray()
        val frames = 1 + (waveform.size - w) / h
        val frame = DoubleArray(w)
        return Array(frames) { f ->
            for (i in 0 until w) frame[i] = waveform[f * h + i].toDouble()
            val mag = magnitudeSpectrum(frame)
            DoubleArray(YamnetParams.MEL_BANDS) { b ->
                var sum = 0.0
                for (k in mag.indices) sum += mag[k] * weights[k][b]
                ln(sum + YamnetParams.LOG_OFFSET)
            }
        }
    }

    // iterative radix 2 cooley tukey, in place. n must be a power of two
    internal fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        require(n == im.size && n > 0 && n and (n - 1) == 0) { "size must be a power of two" }
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            for (start in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val c = cos(angle * k)
                    val s = sin(angle * k)
                    val a = start + k
                    val b = a + len / 2
                    val tr = re[b] * c - im[b] * s
                    val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
            }
            len = len shl 1
        }
    }
}
