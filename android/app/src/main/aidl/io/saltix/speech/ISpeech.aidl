// SPDX-License-Identifier: MIT
package io.saltix.speech;

import io.saltix.speech.ISpeechModel;

/**
 * What the service gives whoever binds it: a recogniser opened from two files the caller holds. The service asks
 * Android for no permission — it reaches no network and no storage — and hears only the audio it is handed.
 */
interface ISpeech {
    /** This interface's version: 1. A later one keeps every method of those before it. */
    int version();

    /** The version of the library that recognises: it says which model files it reads. */
    int engine();

    /**
     * A recogniser of the languages `model` holds — a language group's file (.tzf, not compressed) — with the voice
     * detector `vad` (silero_vad.onnx). Both are read whole and closed before this returns; the service keeps
     * neither. IllegalArgumentException with the library's reason where a file is not one it reads;
     * IllegalStateException("busy") where the caller holds as many recognisers as one caller may.
     */
    ISpeechModel open(in ParcelFileDescriptor model, in ParcelFileDescriptor vad);
}
