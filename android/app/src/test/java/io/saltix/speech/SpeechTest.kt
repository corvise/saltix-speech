// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * What the service gives whoever binds it (SpeechService.kt), its binder's objects called as plain ones — a
 * descriptor's bytes handed over mapped, as the service maps them on a phone.
 */
class SpeechTest {
    private val held = Held()

    @After fun close() { held.close() }

    /** A caller's listener: the binder's, keeping what it is told. */
    private class Listening(val kept: Kept = Kept()) : ISpeechListener.Stub() {
        override fun said(pieces: Array<String>, starts: FloatArray, ends: FloatArray) = kept.said(pieces, starts, ends)
        override fun saying(open: Array<String>, tail: Array<String>) = kept.saying(open, tail)
        override fun language(code: String) = kept.language(code)
        override fun paused(at: Float, finished: Float) = kept.paused(at, finished)
        override fun heard(amount: Float) = kept.heard(amount)
        override fun done() = kept.done()
        override fun failed(why: String) = kept.failed(why)
    }

    @Test fun theServiceSaysItsInterfacesVersionAndTheLibrarys() {
        val speech = Speech(held)
        assertEquals(1, speech.version())
        assertEquals(Recogniser.version, speech.engine())
    }

    @Test fun aCallerHoldsOneRecogniserAndThreeAreOpenAtTheMost() {
        val speech = Speech(held)
        val (model, vad) = Fixtures.files()
        val first = speech.opened(model, vad, caller = 10)
        assertEquals(listOf("en", "ru", "uk"), first.languages().toList())
        // The same caller opens another: the one before is let go, and says so to whoever asks of it still.
        val second = speech.opened(model, vad, caller = 10)
        assertEquals(1, held.count())
        val late = Listening()
        first.live("ru", late)
        assertEquals("failed closed", late.kept.end())
        first.close()
        assertEquals("closing what was let go takes nothing from the one that stands", 1, held.count())
        speech.opened(model, vad, caller = 11)
        speech.opened(model, vad, caller = 12)
        assertEquals(Held.MAX, held.count())
        assertEquals("busy", assertThrows(IllegalStateException::class.java) { speech.opened(model, vad, caller = 13) }.message)
        second.close()
        assertEquals(2, held.count())
        speech.opened(model, vad, caller = 13)
        // A file that is no model opens nothing, and its caller holds none.
        val junk = ByteBuffer.allocateDirect(64)
        assertThrows(IllegalArgumentException::class.java) { speech.opened(junk, vad, caller = 11) }
        assertEquals(2, held.count())
        held.close()
        assertEquals(0, held.count())
    }

    @Test fun aRecogniserHearsLiveAudioAndReadsARecordingForItsCaller() {
        val model = Speech(held).opened(Fixtures.files().first, Fixtures.files().second, caller = 1)
        val hearing = Listening()
        val live = model.live("ru", hearing)
        Fixtures.calls(Fixtures.pcm("ru")).forEach(live::push)
        live.finish()
        assertEquals("done", hearing.kept.end())
        assertEquals(Fixtures.RU, hearing.kept.text)

        val reading = Listening()
        model.reading({ Recogniser.Audio.of(ByteBuffer.wrap(Fixtures.pcm("en"))) }, null, reading)
        assertEquals("done", reading.kept.end())
        assertEquals(Fixtures.EN, reading.kept.text)

        // A recording dropped before its turn tells nothing; closing ends what is heard as closed.
        val dropped = Listening()
        val open = Listening()
        val going = model.live("ru", open)
        going.push(ByteArray(3200))
        model.reading({ Recogniser.Audio.of(ByteBuffer.wrap(Fixtures.pcm("en"))) }, null, dropped).cancel()
        model.close()
        assertEquals("failed closed", open.kept.end())
        assertTrue(dropped.kept.lines.isEmpty())
        assertEquals(0, held.count())
    }
}
