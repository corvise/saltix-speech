// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A recogniser at work (Worker.kt), on the library itself and this module's two recordings: what a listener is told
 * of live audio and of a recording, in which order, and how each hearing ends — done, dropped, behind, idle, closed,
 * its listener gone.
 */
class WorkerTest {
    private val workers = ArrayList<Worker>()

    @After fun close() { workers.forEach(Worker::close) }

    private fun worker(behind: Long = 20L * Recogniser.RATE, idle: Long = 60_000, clock: () -> Long = System::nanoTime) =
        Worker(Fixtures.recogniser(), behind, idle, settle = { 2 }, clock = clock).also { workers += it }

    private fun english() = Recogniser.Audio.of(ByteBuffer.wrap(Fixtures.pcm("en")))

    private fun heard(kept: Kept) = kept.lines.filter { it.startsWith("heard ") }.map { it.removePrefix("heard ").toFloat() }

    @Test fun liveAudioIsToldAsItIsSaidAndEndsWithDone() {
        val pcm = Fixtures.pcm("ru")
        val kept = Kept()
        val live = worker().live("ru", kept)
        Fixtures.calls(pcm).forEach(live::push)
        live.finish()
        assertEquals("done", kept.end())
        assertEquals(Fixtures.RU, kept.text)
        val lines = kept.lines.toList()
        assertEquals("the last word is the last thing told", "done", lines.last())
        assertTrue("words that were not final yet came before the final ones", lines.indexOfFirst { it.startsWith("saying ") && it.length > "saying |".length } in 0 until lines.indexOfLast { it.startsWith("said ") })
        val amounts = heard(kept)
        assertTrue("how far it has heard only grows: $amounts", amounts.zipWithNext().all { (one, next) -> one < next })
        assertEquals("to the audio's whole length", pcm.size / 32_000f, amounts.last(), 0.001f)
        // What comes after the last word is nobody's to hear.
        live.push(ByteArray(3200))
        live.finish()
        assertEquals(lines, kept.lines.toList())
    }

    @Test fun aCallThatEndsInTheMiddleOfASampleIsJoinedToTheNext() {
        val kept = Kept()
        val live = worker().live("ru", kept)
        Fixtures.calls(Fixtures.pcm("ru"), bytes = 3333).forEach(live::push)
        live.push(ByteArray(0))
        live.finish()
        assertEquals("done", kept.end())
        assertEquals(Fixtures.RU, kept.text)
    }

    @Test fun whatIsDroppedTellsNothingMoreAndTheNextIsServed() {
        val worker = worker()
        val dropped = Kept()
        val live = worker.live("ru", dropped)
        Fixtures.calls(Fixtures.pcm("ru")).take(20).forEach(live::push)
        live.cancel()
        val read = Kept()
        worker.read(::english, "en", read)
        assertEquals("done", read.end())
        assertEquals(Fixtures.EN, read.text)
        assertFalse("no last word for what was dropped", dropped.ended(300))
        assertTrue(dropped.lines.none { it == "done" || it.startsWith("failed") })
    }

    @Test fun moreAudioUnheardThanIsKeptEndsItAsBehind() {
        val worker = worker(behind = Recogniser.RATE.toLong())
        // The recogniser is held by a recording that is not there yet: nothing of the live audio is heard meanwhile.
        val held = CountDownLatch(1)
        val waiting = Kept()
        worker.read({ held.await(20, TimeUnit.SECONDS); throw IllegalArgumentException("no recording") }, null, waiting)
        val kept = Kept()
        val live = worker.live("ru", kept)
        Fixtures.calls(Fixtures.pcm("ru")).take(12).forEach(live::push)
        held.countDown()
        assertEquals("failed audio", waiting.end())
        assertEquals("a second is kept, and more than a second came", "failed behind", kept.end())
        assertEquals("failed behind", kept.lines.last())
    }

    @Test fun aCallOfMoreThanASecondEndsItAsAudio() {
        val kept = Kept()
        val live = worker().live("ru", kept)
        live.push(ByteArray(2 * Recogniser.RATE))
        live.push(ByteArray(2 * Recogniser.RATE + 2))
        assertEquals("failed audio", kept.end())
    }

    @Test fun liveAudioThatStopsComingEndsAsIdle() {
        val worker = worker(idle = 300)
        val kept = Kept()
        worker.live("ru", kept).push(ByteArray(3200))
        assertEquals("failed idle", kept.end(10_000))
        // And the recogniser is whoever asks next's.
        val read = Kept()
        worker.read(::english, null, read)
        assertEquals("done", read.end())
    }

    @Test fun recordingsAreReadInTheOrderAskedAndOneThatIsNoAudioFails() {
        val worker = worker()
        val first = Kept()
        val none = Kept()
        val second = Kept()
        worker.read(::english, "en", first)
        worker.read({ Recogniser.Audio.of(ByteBuffer.allocate(3)) }, "en", none)
        worker.read(::english, null, second)
        assertEquals("done", second.end())
        assertEquals("done", first.end(1))
        assertEquals("failed audio", none.end(1))
        assertEquals(Fixtures.EN, first.text)
        assertEquals(Fixtures.EN, second.text)
        heard(first).let { amounts ->
            assertTrue("how far the reading is only grows: $amounts", amounts.size >= 2 && amounts.zipWithNext().all { (one, next) -> one <= next })
            assertEquals("and its end is the recording's whole, the silence after the last word with it", 1f, amounts.last(), 0f)
        }
        assertEquals("the whole is told before the last word", listOf("heard 1.0", "done"), first.lines.takeLast(2))
        assertTrue("a recording has no words that are not final", first.lines.none { it.startsWith("saying") })
    }

    @Test fun closingEndsWhatRunsAndWhatWaitsAsClosed() {
        val worker = worker()
        val running = Kept()
        val live = worker.live("ru", running)
        Fixtures.calls(Fixtures.pcm("ru")).take(10).forEach(live::push)
        val waiting = Kept()
        worker.read(::english, null, waiting)
        worker.close()
        assertEquals("failed closed", running.end(1))
        assertEquals("failed closed", waiting.end(1))
        val late = Kept()
        worker.live("ru", late)
        assertEquals("failed closed", late.end(1))
        worker.close()
    }

    @Test fun aListenerThatIsGoneEndsItsHearingAndTheNextIsServed() {
        val worker = worker()
        var gone = false
        val leaving = Kept { gone }
        val live = worker.live("ru", leaving)
        Fixtures.calls(Fixtures.pcm("ru")).take(5).forEach(live::push)
        gone = true
        Fixtures.calls(Fixtures.pcm("ru")).drop(5).forEach(live::push)
        live.finish()
        val next = Kept()
        worker.read(::english, null, next)
        assertEquals("done", next.end())
        assertTrue("nothing was kept of what a gone listener was told", leaving.lines.none { it == "done" || it.startsWith("failed") })
    }

    @Test fun aProcessorThatBarelyKeepsUpIsSparedTheNextTime() {
        // A clock by which every step of the hearing takes a second, or no time at all.
        var step = 1_000_000_000L
        var now = 0L
        val worker = worker(clock = { now += step; now })
        fun hear(times: Int): String {
            val kept = Kept()
            val live = worker.live("ru", kept)
            repeat(times) { Fixtures.calls(Fixtures.pcm("ru")).forEach(live::push) }
            live.finish()
            assertEquals("done", kept.end())
            return kept.text
        }
        assertFalse(worker.sparing)
        hear(1)
        assertFalse("under five seconds say nothing of the processor", worker.sparing)
        hear(2)
        assertTrue("nine seconds that took far longer to hear than to say", worker.sparing)
        assertTrue("heard the sparing way, the words are the words still", hear(1).startsWith(Fixtures.RU))
        assertTrue("and too short to say otherwise", worker.sparing)
        step = 0
        hear(2)
        assertFalse("a processor that keeps up is asked for the whole again", worker.sparing)
    }
}
