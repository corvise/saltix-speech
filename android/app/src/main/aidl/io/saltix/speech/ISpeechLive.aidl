// SPDX-License-Identifier: MIT
package io.saltix.speech;

/** Live audio being heard. */
oneway interface ISpeechLive {
    /** More of it: 16 kHz mono PCM, 16 bits little-endian, as recorded — a second of it at the most a call. */
    void push(in byte[] audio);

    /** No more comes: the last words are told, then `done`. */
    void finish();

    /** Dropped at once: nothing more is told. */
    void cancel();
}
