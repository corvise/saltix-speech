// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What the tests of recognition itself hear and read by: this module's own two recordings (resources `fleurs/`), and
 * the model files a run names the directory of — `-Pspeech.models=DIR`, with `en-ru-uk.tzf` and `silero_vad.onnx` in
 * it (scripts/fetch-models.sh). A test that needs them is skipped where a run names none, and says so.
 */
internal object Fixtures {
    const val RU = "О первых случаях заболевания в этом сезоне было сообщено в июле."
    const val EN = "The major religion in Moldova is Orthodox Christian."

    private val models: File? = System.getProperty("speech.models")?.let(::File)

    fun mapped(file: File): ByteBuffer = FileChannel.open(file.toPath(), StandardOpenOption.READ).use { it.map(FileChannel.MapMode.READ_ONLY, 0, it.size()) }

    /** The model's two files, mapped. */
    fun files(): Pair<ByteBuffer, ByteBuffer> {
        assumeTrue("the model files, named with -Pspeech.models=DIR", models != null)
        return mapped(File(models, "en-ru-uk.tzf")) to mapped(File(models, "silero_vad.onnx"))
    }

    fun recogniser(): Recogniser = files().let { (model, vad) -> Recogniser.open(model, vad) }

    /** A recording's samples as it carries them: 16 kHz mono PCM, 16 bits little-endian — its `data` chunk. */
    fun pcm(name: String): ByteArray {
        val wav = checkNotNull(javaClass.getResourceAsStream("/fleurs/$name.wav")) { "no recording $name" }.use { it.readBytes() }
        val bytes = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var at = 12
        while (at + 8 <= wav.size) {
            val size = bytes.getInt(at + 4)
            if (String(wav, at, 4, Charsets.US_ASCII) == "data") return wav.copyOfRange(at + 8, at + 8 + size)
            at += 8 + size + (size and 1)
        }
        error("no samples in $name")
    }

    /** [pcm] in calls of [bytes] bytes each, as a recorder hands audio over. */
    fun calls(pcm: ByteArray, bytes: Int = 3200): List<ByteArray> = (pcm.indices step bytes).map { pcm.copyOfRange(it, minOf(it + bytes, pcm.size)) }
}

/**
 * A listener that keeps what it is told, in order, as lines — `said …`, `saying …|…`, `language ru`, `paused`,
 * `heard 1.5`, `done`, `failed why` — and waits for the last word with a deadline: a test fails, it never hangs.
 */
internal class Kept(private val gone: () -> Boolean = { false }) : Told {
    val lines = CopyOnWriteArrayList<String>()
    private val ended = CountDownLatch(1)

    private fun line(text: String) {
        if (gone()) throw IllegalStateException("the listener is gone")
        lines += text
    }

    override fun said(pieces: Array<String>, starts: FloatArray, ends: FloatArray) {
        check(pieces.size == starts.size && pieces.size == ends.size) { "a piece without its time" }
        check(pieces.indices.all { starts[it] <= ends[it] }) { "a word that ends before it begins" }
        line("said " + pieces.joinToString(""))
    }
    override fun saying(open: Array<String>, tail: Array<String>) = line("saying " + open.joinToString("") + "|" + tail.joinToString(""))
    override fun language(code: String) = line("language $code")
    override fun paused(at: Float, finished: Float) = line("paused")
    override fun heard(amount: Float) = line("heard $amount")
    override fun done() { line("done"); ended.countDown() }
    override fun failed(why: String) { line("failed $why"); ended.countDown() }

    /** The text told for good: every `said`, one after another. */
    val text: String get() = lines.filter { it.startsWith("said ") }.joinToString("") { it.removePrefix("said ") }

    /** The last word — `done`, or `failed why` — waited for [ms] at the most. */
    fun end(ms: Long = 30_000): String {
        if (!ended.await(ms, TimeUnit.MILLISECONDS)) fail("no last word within $ms ms; told so far: ${lines.takeLast(5)}")
        return lines.last { it == "done" || it.startsWith("failed ") }
    }

    /** Whether a last word came within [ms]. */
    fun ended(ms: Long): Boolean = ended.await(ms, TimeUnit.MILLISECONDS)
}
