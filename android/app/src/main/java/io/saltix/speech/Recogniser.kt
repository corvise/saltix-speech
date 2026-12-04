// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A recogniser of one language group: the library's models, opened from a model file's bytes and the voice
 * detector's. **One thread calls it and whatever it makes** ([Worker]'s): the library's objects are not to be shared
 * between threads, and what it makes — a [Live], a [Reading] — is closed before it is.
 */
internal class Recogniser private constructor(private var models: Pointer?) : AutoCloseable {
    /** The codes of the languages it recognises, in its file's order. */
    val languages: List<String> = held().let { models ->
        (0 until Tinyasr.tinyasr_lang_count(models)).mapNotNull { Tinyasr.tinyasr_lang(models, it)?.getString(0, "UTF-8") }
    }

    /**
     * The larger steps of a pass shared out among [threads] threads: the calling one and the library's own, which
     * start from it and stay on the cores it is kept to ([Cores.keep]). Asked while nothing of the recogniser runs.
     */
    fun threads(threads: Int) = Tinyasr.tinyasr_set_threads(held(), threads.coerceAtLeast(1))

    /**
     * Live audio in [languages] — codes comma-separated, all of the model's where null or blank. [sparing]: the
     * library's way for a processor that cannot keep up — fewer passes over a sentence being said, each the cheap
     * way.
     */
    fun live(languages: String?, sparing: Boolean): Live =
        Live(Tinyasr.tinyasr_session_new(held(), languages?.takeIf(String::isNotBlank), null, null, 0, if (sparing) 1 else 0) ?: error("the library began no session"))

    /** A recording read whole: [audio], which the library copies — it may be let go once this returns. */
    fun reading(audio: Audio, languages: String?): Reading =
        Reading(Tinyasr.tinyasr_file_new(held(), audio.samples, NativeLong(audio.count), languages?.takeIf(String::isNotBlank), 0) ?: error("the library began no reading"))

    override fun close() {
        models?.let(Tinyasr::tinyasr_free)
        models = null
    }

    private fun held(): Pointer = models ?: error("the recogniser is closed")

    /** Live audio being heard: 16 kHz mono samples in, what was heard of them out. */
    class Live internal constructor(private var session: Pointer?) : AutoCloseable {
        /** The first [count] of [samples] taken in. */
        fun push(samples: FloatArray, count: Int): List<Heard> = told(Tinyasr.tinyasr_session_push(held(), samples, NativeLong(count.toLong())))

        /** No more audio: everything is final now. */
        fun finish(): List<Heard> = told(Tinyasr.tinyasr_session_finish(held()))

        override fun close() {
            session?.let(Tinyasr::tinyasr_session_free)
            session = null
        }

        private fun held(): Pointer = session ?: error("the session is closed")

        private fun told(events: Pointer?): List<Heard> = Heard.events((events ?: error("the library told nothing")).getString(0, "UTF-8"))
    }

    /** A recording being read, piece by piece. */
    class Reading internal constructor(private var file: Pointer?) : AutoCloseable {
        /** The next piece's words, final; null at the recording's end. */
        fun next(): List<Word>? = Tinyasr.tinyasr_file_next(held())?.getString(0, "UTF-8")?.let(Heard::piece)

        /** How far the reading is, 0 to 1. */
        val progress: Float get() = Tinyasr.tinyasr_file_progress(held()).coerceIn(0f, 1f)

        override fun close() {
            file?.let(Tinyasr::tinyasr_file_free)
            file = null
        }

        private fun held(): Pointer = file ?: error("the reading is closed")
    }

    /** A recording's samples as the library takes them: [count] floats of 16 kHz mono audio in native memory. */
    class Audio private constructor(private val memory: Memory, val count: Long) : AutoCloseable {
        val samples: Pointer get() = memory

        override fun close() = memory.close()

        companion object {
            /** The longest recording read: sixteen minutes. */
            const val MAX_SAMPLES = 16L * 60 * RATE

            /**
             * [pcm] — 16 kHz mono, 16 bits little-endian, from its position to its limit — as the library's floats.
             * [IllegalArgumentException] where it is no such audio: empty, half a sample, or longer than
             * [MAX_SAMPLES].
             */
            fun of(pcm: ByteBuffer): Audio {
                val bytes = pcm.remaining()
                require(bytes > 0 && bytes % 2 == 0 && bytes / 2 <= MAX_SAMPLES) { "a recording of $bytes bytes" }
                val shorts = pcm.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val memory = Memory(shorts.remaining() * 4L)
                try {
                    val floats = memory.getByteBuffer(0, memory.size()).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    while (shorts.hasRemaining()) floats.put(shorts.get() / 32768f)
                    return Audio(memory, shorts.capacity().toLong())
                } catch (e: Throwable) {
                    memory.close()
                    throw e
                }
            }
        }
    }

    companion object {
        /** The samples a second of everything the library hears. */
        const val RATE = 16_000

        /** The library's version: which model files it reads. */
        val version: Int get() = Tinyasr.tinyasr_version()

        /**
         * The recogniser of [model], a language group's file, with the voice detector [vad]: two direct buffers,
         * read from their positions to their limits and copied by the library — they may be let go once this
         * returns. [IllegalArgumentException] with the library's reason where a file is not one it reads.
         */
        fun open(model: ByteBuffer, vad: ByteBuffer): Recogniser {
            require(model.isDirect && vad.isDirect) { "the files are mapped" }
            require(model.hasRemaining() && vad.hasRemaining()) { "an empty file" }
            Memory(REASON).use { reason ->
                reason.clear()
                val models = Tinyasr.tinyasr_load(
                    Native.getDirectBufferPointer(model.slice()), NativeLong(model.remaining().toLong()),
                    Native.getDirectBufferPointer(vad.slice()), NativeLong(vad.remaining().toLong()),
                    reason, NativeLong(REASON - 1),
                ) ?: throw IllegalArgumentException(reason.getString(0, "UTF-8").ifBlank { "not a model the library reads" })
                return Recogniser(models)
            }
        }

        private const val REASON = 256L
    }
}
