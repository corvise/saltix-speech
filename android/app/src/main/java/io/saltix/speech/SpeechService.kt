// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * The program: a service that recognises speech for whoever binds it (ISpeech). It asks Android for no permission:
 * it reaches no network and no storage, shows nothing and starts nothing. A caller hands it a model's two files and
 * the audio; it tells that caller the words. Nothing of what it hears is kept, and nothing of it is logged.
 *
 * It lives while something is bound to it: the last caller leaving closes every recogniser ([Held.close]).
 */
class SpeechService : Service() {
    private val held = Held()

    override fun onBind(intent: Intent?): IBinder = Speech(held)

    override fun onUnbind(intent: Intent?): Boolean {
        held.close()
        return false
    }

    override fun onDestroy() {
        held.close()
        super.onDestroy()
    }
}

/**
 * The recognisers that are open, by who opened each: **one a caller** — a model is some fifty megabytes in memory,
 * and a caller that opens another lets go of the one before, as one that died and came back does —, and [MAX] in
 * all.
 */
internal class Held {
    private val workers = HashMap<Int, Worker>()

    /** [caller]'s recogniser, what [open] gives, in the place of the one it held; `busy` where [MAX] others are open. */
    @Synchronized fun put(caller: Int, open: () -> Worker): Worker {
        workers.remove(caller)?.close()
        check(workers.size < MAX) { "busy" }
        return open().also { workers[caller] = it }
    }

    /** [worker] let go, where it is [caller]'s still. */
    @Synchronized fun let(caller: Int, worker: Worker) {
        if (workers[caller] === worker) workers.remove(caller)
        worker.close()
    }

    /** Every recogniser let go. */
    @Synchronized fun close() {
        workers.values.forEach(Worker::close)
        workers.clear()
    }

    @Synchronized fun count(): Int = workers.size

    companion object {
        const val MAX = 3
    }
}

/** What the service gives whoever binds it. */
internal class Speech(private val held: Held) : ISpeech.Stub() {
    override fun version(): Int = VERSION

    override fun engine(): Int = Recogniser.version

    override fun open(model: ParcelFileDescriptor, vad: ParcelFileDescriptor): ISpeechModel {
        val caller = Binder.getCallingUid()
        return try {
            opened(mapped(model, MODEL_MOST), mapped(vad, VAD_MOST), caller)
        } finally {
            closed(model)
            closed(vad)
        }
    }

    /** [open] of the two files' bytes, for [caller]. */
    internal fun opened(model: ByteBuffer, vad: ByteBuffer, caller: Int): Model {
        val worker = held.put(caller) { Worker(Recogniser.open(model, vad)) }
        return Model(worker) { held.let(caller, worker) }
    }

    companion object {
        /** The interface's version. */
        const val VERSION = 1
        /** The largest model file read: the library's are under forty megabytes. */
        const val MODEL_MOST = 128L shl 20
        /** The largest voice detector's file read: Silero's is two megabytes. */
        const val VAD_MOST = 16L shl 20
    }
}

/** A recogniser as its caller holds it. */
internal class Model(private val worker: Worker, private val release: () -> Unit) : ISpeechModel.Stub() {
    override fun languages(): Array<String> = worker.languages.toTypedArray()

    override fun live(languages: String?, listener: ISpeechListener): ISpeechLive {
        val live = worker.live(languages, Listener(listener))
        gone(listener, live::cancel)
        return object : ISpeechLive.Stub() {
            override fun push(audio: ByteArray) = live.push(audio)
            override fun finish() = live.finish()
            override fun cancel() = live.cancel()
        }
    }

    override fun read(audio: ParcelFileDescriptor, languages: String?, listener: ISpeechListener): ISpeechTask =
        // Mapped when its turn comes, on the recogniser's own thread: a recording that waits holds a descriptor, no memory.
        reading({ try { Recogniser.Audio.of(mapped(audio, 2 * Recogniser.Audio.MAX_SAMPLES)) } finally { closed(audio) } }, languages, listener)

    /** [read] of what [audio] gives when the recording's turn comes. */
    internal fun reading(audio: () -> Recogniser.Audio, languages: String?, listener: ISpeechListener): ISpeechTask {
        val reading = worker.read(audio, languages, Listener(listener))
        gone(listener, reading::cancel)
        return object : ISpeechTask.Stub() {
            override fun cancel() = reading.cancel()
        }
    }

    override fun close() = release()

    /** [drop] once [listener]'s process is gone: nobody is left to tell. */
    private fun gone(listener: ISpeechListener, drop: () -> Unit) {
        try {
            listener.asBinder()?.linkToDeath({ drop() }, 0)
        } catch (_: RemoteException) {
            drop()
        }
    }
}

/** A caller's listener as the worker tells it: a call that does not reach it throws, and the hearing ends there. */
private class Listener(private val listener: ISpeechListener) : Told {
    override fun said(pieces: Array<String>, starts: FloatArray, ends: FloatArray) = listener.said(pieces, starts, ends)
    override fun saying(open: Array<String>, tail: Array<String>) = listener.saying(open, tail)
    override fun language(code: String) = listener.language(code)
    override fun paused(at: Float, finished: Float) = listener.paused(at, finished)
    override fun heard(amount: Float) = listener.heard(amount)
    override fun done() = listener.done()
    override fun failed(why: String) = listener.failed(why)
}

/**
 * A file a caller handed over, mapped to read: a file of one byte to [most]. [IllegalArgumentException] where it is
 * none such, or cannot be read — the one failure a caller is told across the binder.
 */
private fun mapped(file: ParcelFileDescriptor, most: Long): ByteBuffer {
    val size = file.statSize
    require(size in 1..most) { "a file of $size bytes" }
    return try {
        FileInputStream(file.fileDescriptor).channel.use { it.map(FileChannel.MapMode.READ_ONLY, 0, size) }
    } catch (e: IOException) {
        throw IllegalArgumentException("a file that cannot be read")
    }
}

private fun closed(file: ParcelFileDescriptor) {
    try {
        file.close()
    } catch (_: IOException) {
    }
}
