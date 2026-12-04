// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The library behind this program's face of it (Recogniser.kt), on the library itself as this machine built it: a
 * recording's samples as it takes them, a model opened and refused, live audio heard and a recording read.
 */
class RecogniserTest {
    @Test fun aRecordingsSamplesAreTheLibrarysFloats() {
        val pcm = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in shortArrayOf(-1, 0, 32767, -32768, 16384)) pcm.putShort(sample)
        pcm.flip().position(2)
        Recogniser.Audio.of(pcm).use { audio ->
            assertEquals("from its position to its limit", 4L, audio.count)
            assertEquals(listOf(0f, 32767 / 32768f, -1f, 0.5f), (0 until 4).map { audio.samples.getFloat(it * 4L) })
        }
        assertEquals("the buffer is the caller's still", 2, pcm.position())
        for (bytes in listOf(0, 1, 3)) {
            assertThrows("$bytes bytes are no samples", IllegalArgumentException::class.java) { Recogniser.Audio.of(ByteBuffer.allocate(bytes)) }
        }
        assertEquals(16L * 60 * 16_000, Recogniser.Audio.MAX_SAMPLES)
    }

    @Test fun aFileThatIsNoModelIsRefusedWithTheLibrarysReason() {
        val (model, vad) = Fixtures.files()
        val junk = ByteBuffer.allocateDirect(4096).apply { while (hasRemaining()) put(7) }.flip() as ByteBuffer
        val refused = assertThrows(IllegalArgumentException::class.java) { Recogniser.open(junk, vad) }
        assertTrue("the library says why: ${refused.message}", !refused.message.isNullOrBlank())
        assertThrows("the detector's file in the model's place", IllegalArgumentException::class.java) { Recogniser.open(vad, model) }
        assertThrows("a model with no detector", IllegalArgumentException::class.java) { Recogniser.open(model, junk.duplicate()) }
        assertThrows("an empty file", IllegalArgumentException::class.java) { Recogniser.open(model, ByteBuffer.allocateDirect(0)) }
        assertThrows("bytes that are not mapped", IllegalArgumentException::class.java) { Recogniser.open(ByteBuffer.allocate(16), vad) }
        // The same buffers open a recogniser still: a refusal took nothing of them.
        Recogniser.open(model, vad).close()
    }

    @Test fun liveAudioIsHeardAsItComesAndARecordingIsReadWhole() {
        assertTrue("the library's version says which files it reads: ${Recogniser.version}", Recogniser.version >= 7)
        Fixtures.recogniser().use { recogniser ->
            assertEquals(listOf("en", "ru", "uk"), recogniser.languages)
            recogniser.threads(2)
            // Live, a tenth of a second a call: words that are not final come first, and the end makes all final.
            val pcm = Fixtures.pcm("ru")
            val heard = ArrayList<Heard>()
            recogniser.live("ru", sparing = false).use { live ->
                for (call in Fixtures.calls(pcm)) {
                    val samples = FloatArray(call.size / 2) { ((call[2 * it + 1].toInt() shl 8) or (call[2 * it].toInt() and 0xff)) / 32768f }
                    heard += live.push(samples, samples.size)
                }
                assertTrue("words came while it was said", heard.any { it is Heard.Saying && (it.open.isNotEmpty() || it.tail.isNotEmpty()) })
                heard += live.finish()
            }
            val pieces = Pieces()
            assertEquals(Fixtures.RU, heard.filterIsInstance<Heard.Said>().joinToString("") { pieces.said(it.words).joinToString("") })
            val words = heard.filterIsInstance<Heard.Said>().flatMap { it.words }
            assertTrue("each word is timed within the recording", words.all { it.start <= it.end && it.end <= pcm.size / 32_000f + 0.5f })
            assertTrue("and they come in the order said", words.zipWithNext().all { (one, next) -> one.start <= next.start })

            // A recording, whole, in the other language of the two — by the model's own choice among all of its.
            Recogniser.Audio.of(ByteBuffer.wrap(Fixtures.pcm("en"))).use { audio ->
                recogniser.reading(audio, null).use { reading ->
                    val read = ArrayList<Word>()
                    val progress = ArrayList<Float>()
                    while (true) {
                        read += reading.next() ?: break
                        progress += reading.progress
                    }
                    assertEquals(Fixtures.EN, Pieces().said(read).joinToString(""))
                    // The library counts how far its words reach: on, and never past the whole.
                    assertTrue("$progress", progress.isNotEmpty() && progress.all { it > 0f && it <= 1f } && progress.zipWithNext().all { (one, next) -> one <= next })
                    assertNull("the end stays the end", reading.next())
                }
            }
            assertNotNull(recogniser.languages)
        }
    }

    @Test fun whatIsClosedIsUsedNoMore() {
        val recogniser = Fixtures.recogniser()
        val live = recogniser.live("en", sparing = true)
        live.close()
        live.close()
        assertThrows(IllegalStateException::class.java) { live.push(FloatArray(160), 160) }
        recogniser.close()
        recogniser.close()
        assertThrows(IllegalStateException::class.java) { recogniser.live(null, sparing = false) }
    }
}
