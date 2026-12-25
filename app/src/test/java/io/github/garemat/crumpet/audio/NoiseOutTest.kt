package io.github.garemat.crumpet.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class NoiseOutTest {
    private fun remover() = NoiseOut(File("src/main/assets/oww/noise_out.onnx").readBytes())
    private fun level(x: List<Float>) = sqrt(x.sumOf { (it * it).toDouble() } / x.size)

    /** Rumble with some road on top. */
    private fun drive(n: Int, loud: Float): FloatArray {
        val r = Random(4)
        var low = 0f
        return FloatArray(n) { low = .97f * low + .24f * r.nextGaussian().toFloat(); loud * (low + .35f * r.nextGaussian().toFloat()) }
    }

    @Test fun `the transform is the textbook one`() {
        val re = FloatArray(16) { sin(it * 1.3).toFloat() }
        val was = re.copyOf()
        val im = FloatArray(16)
        Fft.run(re, im)
        for (k in 0 until 16) {
            assertEquals((0 until 16).sumOf { was[it] * cos(2 * PI * k * it / 16) }, re[k].toDouble(), 1e-4)
            assertEquals((0 until 16).sumOf { -was[it] * sin(2 * PI * k * it / 16) }, im[k].toDouble(), 1e-4)
        }
    }

    @Test fun `a car is taken out`() {
        val sound = drive(16000 * 4 / 1280 * 1280, .1f)
        val before = level(sound.toList().takeLast(32000))
        remover().use { r -> for (at in sound.indices step 1280) sound.copyOfRange(at, at + 1280).also { r.clean(it); it.copyInto(sound, at) } }
        val after = level(sound.toList().takeLast(32000))
        assertTrue("$before to $after", after < before / 5)
    }

    @Test fun `loud means loud all the time`() {
        fun after(sound: FloatArray, l: Loudness = Loudness()) = l.also { for (at in 0..sound.size - 1280 step 1280) it.hear(sound.copyOfRange(at, at + 1280)) }
        val car = after(drive(16000 * 4, .1f))
        assertTrue(car.loud)
        assertFalse("and quiet again once parked", after(drive(16000 * 4, .002f), car).loud)
        // Someone talking in a quiet room: loud, with gaps.
        val talk = drive(16000 * 4, .1f)
        for (i in talk.indices) if (i / 8000 % 2 == 1) talk[i] *= .01f
        assertFalse(after(talk).loud)
        assertFalse("too soon to say", after(drive(16000, .1f)).loud)
    }

    /** Not run by itself: cleans raw float32 files, to put side by side with the PC's own. */
    @Test fun `clean some files`() {
        val dir = System.getenv("NOISE_OUT_FILES") ?: return
        File(dir).listFiles { f -> f.name.endsWith(".in") }!!.forEach { f ->
            val b = java.nio.ByteBuffer.wrap(f.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val all = FloatArray(b.remaining() / 1280 * 1280).also { b.get(it) }
            remover().use { r -> for (at in all.indices step 1280) all.copyOfRange(at, at + 1280).also { r.clean(it); it.copyInto(all, at) } }
            val out = java.nio.ByteBuffer.allocate(all.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(all) }
            File(f.path.removeSuffix(".in") + ".out").writeBytes(out.array())
        }
    }
}
