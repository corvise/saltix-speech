// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * What a hearing tells (ISpeechListener, apart from the binder). A call that throws means the listener is gone: the
 * hearing ends there, and nothing more is told.
 */
internal interface Told {
    fun said(pieces: Array<String>, starts: FloatArray, ends: FloatArray)
    fun saying(open: Array<String>, tail: Array<String>)
    fun language(code: String)
    fun paused(at: Float, finished: Float)
    fun heard(amount: Float)
    fun done()
    fun failed(why: String)
}

/**
 * A recogniser at work: one thread of its own calls the library — kept to the processor's fast cores ([Cores]) —
 * and does one thing at a time, in the order asked: live audio is heard as it comes, a recording waits for what was
 * asked before it. Nothing here blocks whoever asks: a call only puts what it brings in a queue.
 *
 * - **Live audio is heard within what is kept of it** ([behind]): where it comes faster than it is heard for longer
 *   than that, the hearing ends as `behind` — the caller records on, and reads the recording when it is whole.
 * - **Live audio that stops coming ends** ([idle]) as `idle`: a caller that never finishes holds the recogniser from
 *   whoever asked next.
 * - **How live audio is heard follows the processor**: after one that took more than half its own length to hear,
 *   the next is heard the library's sparing way ([Recogniser.live]).
 * - What it tells of the audio is words and times, to the listener alone: nothing of it is logged or kept.
 */
internal class Worker(
    private val recogniser: Recogniser,
    /** The most live audio kept unheard, in samples. */
    private val behind: Long = 20L * Recogniser.RATE,
    /** How long live audio may stop coming, ms. */
    private val idle: Long = 60_000,
    /** Settles the worker's thread on its cores and says how many threads the library uses ([Cores.settle]). */
    private val settle: () -> Int = { Cores.settle() },
    private val clock: () -> Long = System::nanoTime,
) : AutoCloseable {
    /** The recogniser's languages. */
    val languages: List<String> = recogniser.languages

    private val jobs = LinkedBlockingQueue<Job>()
    private val closed = AtomicBoolean()
    /** The live audio being heard now: what a close wakes. */
    @Volatile private var hearing: Live? = null
    /** Whether the next live audio is heard the sparing way: what the last one's hearing said of the processor. */
    @Volatile internal var sparing = false
        private set
    private val thread = Thread(::run, "speech").apply { isDaemon = true; start() }

    private sealed interface Job {
        val told: Told
        val dropped: AtomicBoolean
    }

    /** Live audio asked to be heard: what the caller holds of it. */
    inner class Live internal constructor(internal val languages: String?, override val told: Told) : Job {
        override val dropped = AtomicBoolean()
        internal val audio = LinkedBlockingQueue<ByteArray>()
        internal val waiting = AtomicLong()
        @Volatile internal var overrun = false

        /** More of it: 16 kHz mono PCM, 16 bits little-endian. More than a second a call, or more unheard than is
         *  kept, ends the hearing — as `audio`, as `behind`. */
        fun push(pcm: ByteArray) {
            if (dropped.get() || overrun) return
            if (pcm.size > 2 * Recogniser.RATE || waiting.addAndGet(pcm.size / 2L) > behind) overrun = true
            audio.put(if (overrun) if (pcm.size > 2 * Recogniser.RATE) TOO_MUCH else BEHIND else pcm)
        }

        /** No more comes: the last words are told, then `done`. */
        fun finish() = audio.put(FINISH)

        /** Dropped at once: nothing more is told. */
        fun cancel() {
            dropped.set(true)
            audio.put(FINISH)
        }
    }

    /** A recording asked to be read. */
    inner class Reading internal constructor(internal val audio: () -> Recogniser.Audio, internal val languages: String?, override val told: Told) : Job {
        override val dropped = AtomicBoolean()

        /** Dropped at once: nothing more is told. */
        fun cancel() = dropped.set(true)
    }

    private object Stop : Job {
        override val told: Told get() = error("no listener")
        override val dropped = AtomicBoolean()
    }

    /** Live audio in [languages], told to [told] until `done` or `failed`. */
    fun live(languages: String?, told: Told): Live = Live(languages, told).also(::ask)

    /**
     * A recording — what [audio] gives when its turn comes, on the worker's thread; where it throws
     * [IllegalArgumentException] the reading fails as `audio` — in [languages], told to [told].
     */
    fun read(audio: () -> Recogniser.Audio, languages: String?, told: Told): Reading = Reading(audio, languages, told).also(::ask)

    private fun ask(job: Job) {
        jobs.put(job)
        // Closed meanwhile: the thread may have left before it saw the job.
        if (closed.get()) drain()
    }

    /** Lets the recogniser go: what it was doing and what waited end as `closed`. Waits for the thread to leave the
     *  library — a step of a pass at the most. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        jobs.put(Stop)
        hearing?.audio?.put(FINISH)
        if (Thread.currentThread() !== thread) thread.join()
        drain()
    }

    private fun drain() {
        while (true) {
            val job = jobs.poll() ?: return
            if (job !== Stop) end(job, "closed")
        }
    }

    private fun run() {
        try {
            recogniser.threads(settle())
            while (!closed.get()) {
                val job = jobs.take()
                try {
                    when (job) {
                        is Live -> hear(job)
                        is Reading -> read(job)
                        Stop -> break
                    }
                } catch (_: Throwable) {
                    // Whatever a job broke on — the memory a long recording asks for, among it —, the next is served.
                    end(job, "engine")
                }
            }
        } finally {
            recogniser.close()
        }
    }

    /** [say] to the job's listener, unless the job was dropped; a listener that is gone drops the job. */
    private inline fun tell(job: Job, say: Told.() -> Unit): Boolean {
        if (job.dropped.get()) return false
        return try {
            job.told.say()
            true
        } catch (_: Exception) {
            job.dropped.set(true)
            false
        }
    }

    /** The job's last word, said once: `done`, or `failed` with [why]. Nothing where the job was dropped. */
    private fun end(job: Job, why: String?) {
        if (!job.dropped.getAndSet(true)) try { if (why == null) job.told.done() else job.told.failed(why) } catch (_: Exception) {}
    }

    private fun hear(job: Live) {
        if (job.dropped.get()) return
        val pieces = Pieces()
        var samples = FloatArray(0)
        var taken = 0L
        var spent = 0L
        var half: Byte? = null
        var why: String? = "engine"
        hearing = job
        try {
            recogniser.live(job.languages, sparing).use { session ->
                while (true) {
                    val pcm = job.audio.poll(idle, TimeUnit.MILLISECONDS)
                    if (closed.get()) { why = "closed"; break }
                    if (job.dropped.get()) return
                    if (pcm == null) { why = "idle"; break }
                    if (pcm === BEHIND) { why = "behind"; break }
                    if (pcm === TOO_MUCH) { why = "audio"; break }
                    val began = clock()
                    if (pcm === FINISH) {
                        if (!told(job, pieces, session.finish())) return
                        spent += clock() - began
                        why = null
                        break
                    }
                    job.waiting.addAndGet(-(pcm.size / 2L))
                    // A call may end in the middle of a sample: its odd byte waits for the next call's first.
                    val bytes = half?.let { byteArrayOf(it) + pcm } ?: pcm
                    half = if (bytes.size % 2 == 1) bytes.last() else null
                    val whole = bytes.size / 2
                    if (whole == 0) continue
                    if (samples.size < whole) samples = FloatArray(whole)
                    for (sample in 0 until whole) samples[sample] = ((bytes[2 * sample + 1].toInt() shl 8) or (bytes[2 * sample].toInt() and 0xff)) / 32768f
                    val heard = session.push(samples, whole)
                    taken += whole
                    spent += clock() - began
                    if (!told(job, pieces, heard) || !tell(job) { heard(taken.toFloat() / Recogniser.RATE) }) return
                }
            }
        } catch (_: RuntimeException) {
            // The library told what this program does not read, or began nothing: the hearing fails, the worker goes on.
            why = "engine"
        } finally {
            hearing = null
            // Five seconds say how the processor keeps up: more than half the audio's own length is too near to none left.
            if (taken >= 5L * Recogniser.RATE) sparing = spent > taken * (1_000_000_000L / Recogniser.RATE) / 2
        }
        end(job, why)
    }

    private fun told(job: Job, pieces: Pieces, heard: List<Heard>): Boolean = heard.all { event ->
        when (event) {
            is Heard.Said -> tell(job) { said(pieces.said(event.words), FloatArray(event.words.size) { event.words[it].start }, FloatArray(event.words.size) { event.words[it].end }) }
            is Heard.Saying -> pieces.saying(event.open, event.tail).let { (open, tail) -> tell(job) { saying(open, tail) } }
            is Heard.Language -> tell(job) { language(event.code) }
            is Heard.Paused -> tell(job) { paused(event.at, event.finished) }
        }
    }

    private fun read(job: Reading) {
        if (job.dropped.get()) return
        var why: String? = "engine"
        try {
            val reading = try {
                job.audio().use { audio -> recogniser.reading(audio, job.languages) }
            } catch (_: IllegalArgumentException) {
                return end(job, "audio")
            } catch (_: OutOfMemoryError) {
                return end(job, "audio")
            }
            reading.use {
                val pieces = Pieces()
                while (true) {
                    if (closed.get()) { why = "closed"; break }
                    if (job.dropped.get()) return
                    val words = reading.next()
                    if (words == null) {
                        // The library counts to its last word: the silence after it is read too, once it says the end.
                        if (!tell(job) { heard(1f) }) return
                        why = null
                        break
                    }
                    if (!told(job, pieces, listOf(Heard.Said(words))) || !tell(job) { heard(reading.progress) }) return
                }
            }
        } catch (_: RuntimeException) {
            why = "engine"
        }
        end(job, why)
    }

    private companion object {
        /** In a hearing's queue: no more audio comes. */
        val FINISH = ByteArray(0)
        /** In a hearing's queue: more came unheard than is kept. */
        val BEHIND = ByteArray(0)
        /** In a hearing's queue: a call brought more than a second. */
        val TOO_MUCH = ByteArray(0)
    }
}
