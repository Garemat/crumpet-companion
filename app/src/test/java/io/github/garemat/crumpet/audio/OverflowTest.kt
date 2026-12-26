package io.github.garemat.crumpet.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

class OverflowTest {
    private fun fed(sound: ShortArray, o: Overflow = Overflow(), chunk: Int = 1280): ShortArray {
        val out = sound.copyOf(sound.size + Overflow.LATE)
        for (at in out.indices step chunk) {
            val c = out.copyOfRange(at, minOf(at + chunk, out.size))
            o.clean(c)
            c.copyInto(out, at)
        }
        return out.copyOfRange(Overflow.LATE, out.size)
    }

    /** A voice on top of a car's rumble, both made up. */
    private fun drive(rumble: Float, voice: Float) = FloatArray(16000 * 4) {
        val t = it / 16000.0
        (rumble * (sin(2 * PI * 23 * t) + .5 * sin(2 * PI * 41 * t + 1)) + voice * sin(2 * PI * 440 * t) * sin(2 * PI * 3 * t)).toFloat()
    }
    private fun wrapped(x: Float) = (x * 32768).toInt().toShort()
    private fun voiceOnly(x: FloatArray) = Rumble().let { r -> FloatArray(x.size) { r.next(x[it]) } }
    /** How far off, against the voice: 0 dB is as bad as no voice at all. */
    private fun error(got: ShortArray, want: FloatArray): Double {
        var e = 0.0; var s = 0.0
        for (i in 8000 until want.size) { val d = got[i] / 32768.0 - want[i]; e += d * d; s += want[i] * want[i] }
        return 10 * log10(e / s)
    }

    @Test fun `sound that stays on the scale is left alone`() {
        val r = Random(1)
        val sound = ShortArray(16000) { (sin(it * .2) * 20000 + r.nextGaussian() * 1500).toInt().coerceIn(-32768, 32767).toShort() }
        val o = Overflow()
        assertEquals(sound.toList(), fed(sound, o).toList())
        assertFalse(o.active)
    }

    @Test fun `what came round again is put back`() {
        val x = drive(1.1f, .1f)
        val heard = ShortArray(x.size) { wrapped(x[it]) }
        val want = voiceOnly(x)
        val asIs = voiceOnly(FloatArray(x.size) { heard[it] / 32768f })
        assertTrue("it is that bad", error(ShortArray(x.size) { (asIs[it] * 32767).toInt().coerceIn(-32768, 32767).toShort() }, want) > 0)
        for (chunk in listOf(1280, 2048, 700)) { // wherever the pieces happen to be cut
            val o = Overflow()
            val e = error(fed(heard, o, chunk), want)
            assertTrue("pieces of $chunk: $e dB", e < -20)
            assertTrue(o.active)
        }
    }

    @Test fun `two microphones that go over separately`() {
        val x = drive(1.1f, .1f)
        val heard = ShortArray(x.size) { ((wrapped(x[it]) + wrapped(x[maxOf(0, it - 2)] * .95f)) / 2).toShort() }
        val e = error(fed(heard), voiceOnly(x))
        assertTrue("$e dB", e < -8)
    }

    @Test fun `it stops some time after the sound does`() {
        val o = Overflow()
        val x = drive(1.1f, .1f)
        fed(ShortArray(x.size) { wrapped(x[it]) }, o)
        assertTrue(o.active)
        fed(ShortArray(16000 * 11), o)
        assertFalse(o.active)
    }

    /** Not run by itself: raw 16-bit files, to put side by side with the PC's trial of it. */
    @Test fun `put right some files`() {
        val dir = System.getenv("OVERFLOW_FILES") ?: return
        var spent = 0L; var samples = 0L
        File(dir).listFiles { f -> f.name.endsWith(".in") }!!.forEach { f ->
            val b = java.nio.ByteBuffer.wrap(f.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val sound = ShortArray(b.remaining()).also { b.get(it) }
            val t = System.nanoTime(); val done = fed(sound); spent += System.nanoTime() - t; samples += sound.size
            val out = java.nio.ByteBuffer.allocate(done.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            done.forEach { out.putShort(it) }
            File(dir, f.name.replace(".in", ".out")).writeBytes(out.array())
        }
        File(dir, "speed.txt").writeText("${spent / 1e9 / (samples / 16000.0)} s of work for a second of sound")
    }
}
