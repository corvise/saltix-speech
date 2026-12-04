// SPDX-License-Identifier: MIT
package io.saltix.speech;

/** A recording being read. */
oneway interface ISpeechTask {
    /** Dropped at once: nothing more is told. */
    void cancel();
}
