// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer

/**
 * The recogniser library's functions (vendor/tinyasr/include/tinyasr.h), bound by JNA's direct mapping: each native
 * method is the library's function of the same name, and the program holds no native code of its own. A length is a
 * `size_t`: a `long` of the processor's, on every system the program or its tests run on. A string the library
 * returns is its own, good until the next call on the same object: [Recogniser] reads it at once.
 */
@Suppress("FunctionName")
internal object Tinyasr {
    init {
        Native.register(Tinyasr::class.java, "tinyasr")
    }

    @JvmStatic external fun tinyasr_version(): Int

    @JvmStatic external fun tinyasr_load(asr: Pointer, asrLen: NativeLong, vad: Pointer, vadLen: NativeLong, err: Pointer, errLen: NativeLong): Pointer?

    @JvmStatic external fun tinyasr_free(models: Pointer)

    @JvmStatic external fun tinyasr_lang_count(models: Pointer): Int

    @JvmStatic external fun tinyasr_lang(models: Pointer, index: Int): Pointer?

    @JvmStatic external fun tinyasr_set_threads(models: Pointer, threads: Int)

    @JvmStatic external fun tinyasr_session_new(models: Pointer, langs: String?, startLang: String?, clock: Pointer?, beam: Int, lowCpu: Int): Pointer?

    @JvmStatic external fun tinyasr_session_push(session: Pointer, pcm: FloatArray, n: NativeLong): Pointer?

    @JvmStatic external fun tinyasr_session_finish(session: Pointer): Pointer?

    @JvmStatic external fun tinyasr_session_free(session: Pointer)

    @JvmStatic external fun tinyasr_file_new(models: Pointer, pcm: Pointer, n: NativeLong, langs: String?, beam: Int): Pointer?

    @JvmStatic external fun tinyasr_file_next(file: Pointer): Pointer?

    @JvmStatic external fun tinyasr_file_progress(file: Pointer): Float

    @JvmStatic external fun tinyasr_file_free(file: Pointer)
}
