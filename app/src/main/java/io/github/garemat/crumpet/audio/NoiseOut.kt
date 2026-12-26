package io.github.garemat.crumpet.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Takes the noise out of what the wake-word detector hears, somewhere loud. In a car the rumble was louder than the
 *  voice: on one drive "Hey Crumpet" was heard 46% of the time as recorded and 92% with this in front, and it added no false
 *  wake-ups in an hour of other talk. A small model (GTCRN, 0.5 MB, licence in assets/licences) that works on 16 ms at a
 *  time. Only for noticing the name: it eats into the words, so the brain is sent the sound as it was. */
class NoiseOut(model: ByteArray) : AutoCloseable {
    companion object {
        private const val WINDOW = 512
        private const val HOP = 256
        private const val BINS = WINDOW / 2 + 1
        private val STATES = listOf("conv_cache", "tra_cache", "inter_cache")
        private val SHAPES = listOf(longArrayOf(2, 1, 16, 16, 33), longArrayOf(2, 3, 1, 1, 16), longArrayOf(2, 1, 33, 16))
    }

    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(model, OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1)
        setInterOpNumThreads(1)
    })
    private val hann = FloatArray(WINDOW) { sqrt(.5 - .5 * cos(2 * PI * it / WINDOW)).toFloat() }
    private val heard = FloatArray(WINDOW)     // the last two hops of sound
    private val overlap = FloatArray(HOP)      // the second half of the last frame, waiting for the next one's first
    private var states = fresh()

    private fun fresh() = SHAPES.map { s -> FloatArray(s.fold(1L) { a, b -> a * b }.toInt()) }

    /** Cleans [sound] (−1..1, a whole number of 16 ms hops) in place. It comes out one hop late. */
    fun clean(sound: FloatArray) {
        require(sound.size % HOP == 0) { "whole hops only" }
        val re = FloatArray(WINDOW)
        val im = FloatArray(WINDOW)
        val mix = FloatArray(BINS * 2)
        for (at in sound.indices step HOP) {
            System.arraycopy(heard, HOP, heard, 0, HOP)
            System.arraycopy(sound, at, heard, HOP, HOP)
            for (i in 0 until WINDOW) { re[i] = heard[i] * hann[i]; im[i] = 0f }
            Fft.run(re, im)
            for (k in 0 until BINS) { mix[2 * k] = re[k]; mix[2 * k + 1] = im[k] }
            val out = step(mix)
            // Back to sound: the inverse is the same transform with the sign of the imaginary part turned round.
            for (k in 0 until BINS) { re[k] = out[2 * k]; im[k] = -out[2 * k + 1] }
            for (k in BINS until WINDOW) { re[k] = re[WINDOW - k]; im[k] = -im[WINDOW - k] }
            Fft.run(re, im)
            for (i in 0 until HOP) {
                sound[at + i] = overlap[i] + re[i] * hann[i] / WINDOW
                overlap[i] = re[HOP + i] * hann[HOP + i] / WINDOW
            }
        }
    }

    private fun step(mix: FloatArray): FloatArray {
        val inputs = HashMap<String, OnnxTensor>()
        try {
            inputs["mix"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(mix), longArrayOf(1, BINS.toLong(), 1, 2))
            STATES.forEachIndexed { i, name -> inputs[name] = OnnxTensor.createTensor(env, FloatBuffer.wrap(states[i]), SHAPES[i]) }
            session.run(inputs).use { result ->
                fun floats(name: String): FloatArray {
                    val buffer = (result.get(name).get() as OnnxTensor).floatBuffer
                    return FloatArray(buffer.remaining()).also { buffer.get(it) }
                }
                states = STATES.map { floats("${it}_out") }
                return floats("enh")
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    fun reset() {
        heard.fill(0f)
        overlap.fill(0f)
        states = fresh()
    }

    override fun close() = session.close()
}

/** An in-place Fourier transform, for lengths that are powers of two. */
internal object Fft {
    fun run(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            for (k in 0 until half) {
                val angle = -2 * PI * k / len
                val c = cos(angle).toFloat()
                val s = sin(angle).toFloat()
                for (i in k until n step len) {
                    val a = i + half
                    val r = re[a] * c - im[a] * s
                    val m = re[a] * s + im[a] * c
                    re[a] = re[i] - r; im[a] = im[i] - m
                    re[i] += r; im[i] += m
                }
            }
            len *= 2
        }
    }
}

/** Whether it's loud here: even the quiet moments of the last few seconds aren't. The same measure and level as the
 *  brain's (crumpet/core/loud.py): the car was .025 to .114, and home, a family Christmas included, .014 at most. */
class Loudness {
    companion object {
        const val LOUD = .018f
        const val QUIET_AGAIN = .013f    // so it doesn't flick on and off
        private const val KEPT = 40      // 80 ms each
        private const val LEAST = 19
    }

    private val levels = ArrayDeque<Float>()
    private val rumble = Rumble()
    var loud = false
        private set

    fun hear(sound: FloatArray): Boolean {
        var sum = 0f
        for (x in sound) sum += abs(rumble.next(x))
        levels.addLast(sum / sound.size)
        if (levels.size > KEPT) levels.removeFirst()
        if (levels.size >= LEAST) {
            val quiet = levels.sorted()[(levels.size - 1) / 5]
            loud = quiet >= if (loud) QUIET_AGAIN else LOUD
        }
        return loud
    }
}

/** One half of a filter that leaves out what's below 100 Hz, mostly the microphone being knocked. */
internal class HighPass(q: Double) {
    private val w = 2 * PI * 100 / 16000
    private val a = sin(w) / (2 * q)
    private val b0 = ((1 + cos(w)) / 2 / (1 + a)).toFloat()
    private val a1 = (-2 * cos(w) / (1 + a)).toFloat()
    private val a2 = ((1 - a) / (1 + a)).toFloat()
    private var z1 = 0f
    private var z2 = 0f

    fun next(x: Float): Float {
        val y = b0 * x + z1
        z1 = -2 * b0 * x - a1 * y + z2
        z2 = b0 * x - a2 * y
        return y
    }

    fun reset() { z1 = 0f; z2 = 0f }
}

/** Takes out what's below 100 Hz. */
internal class Rumble {
    private val halves = arrayOf(HighPass(.5412), HighPass(1.3066))
    fun next(x: Float) = halves[1].next(halves[0].next(x))
    fun reset() = halves.forEach { it.reset() }
}
