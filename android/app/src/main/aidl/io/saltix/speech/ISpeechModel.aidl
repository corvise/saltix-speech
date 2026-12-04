// SPDX-License-Identifier: MIT
package io.saltix.speech;

import io.saltix.speech.ISpeechListener;
import io.saltix.speech.ISpeechLive;
import io.saltix.speech.ISpeechTask;

/**
 * A recogniser of one language group. It does one thing at a time, in the order asked: live audio is heard as it
 * comes, a recording waits for what was asked before it. Gone when it is closed or its caller is.
 */
interface ISpeechModel {
    /** The codes of the languages it recognises, in its file's order ("en", "ru", "uk"). */
    String[] languages();

    /**
     * Live audio. `languages`: the codes to recognise in, comma-separated; null or empty for all of the model's —
     * every full pass then runs in each, and the surest wins, at that many times the cost. `listener` is told what
     * is heard until `done` or `failed`.
     */
    ISpeechLive live(String languages, ISpeechListener listener);

    /**
     * A recording, whole: `audio` is 16 kHz mono PCM, 16 bits little-endian, read to its end and closed here.
     * `listener` is told its words piece by piece, how far the reading is, and `done` or `failed`.
     */
    ISpeechTask read(in ParcelFileDescriptor audio, String languages, ISpeechListener listener);

    /** Lets the recogniser go: what it was doing ends as `failed("closed")`. */
    void close();
}
