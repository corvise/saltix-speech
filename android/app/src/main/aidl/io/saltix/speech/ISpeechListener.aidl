// SPDX-License-Identifier: MIT
package io.saltix.speech;

/**
 * What a recogniser tells of the audio it hears, in order. Words come as pieces of the text: a piece carries the
 * space before it where one belongs, so the pieces told, one after another, are the text as it is written — with its
 * capitals and its punctuation.
 */
oneway interface ISpeechListener {
    /**
     * Final words, after all told before; they never change. `starts` and `ends`: when each was said, in seconds
     * from the audio's beginning.
     */
    void said(in String[] pieces, in float[] starts, in float[] ends);

    /**
     * Live audio only: the words not final yet, in the place of those told so before — `open`, the sentence being
     * said as a pass over all of it reads it, then `tail`, the newest words and the least sure.
     */
    void saying(in String[] open, in String[] tail);

    /** Several languages were asked for, and the recogniser went over to this one: the words from here on are in it. */
    void language(String code);

    /** Live audio only: a pause `at` seconds, and how sure the recogniser is that the speaker has finished (0 to 1). */
    void paused(float at, float finished);

    /** How far it has heard: of live audio, the seconds taken in; of a recording, the part read, 0 to 1. */
    void heard(float amount);

    /** Everything was told. */
    void done();

    /**
     * It ended, and nothing more is told: "behind" — live audio came faster than it is heard, for longer than is
     * kept —, "audio" — a recording that is not PCM as asked, or longer than is read —, "closed" — its recogniser
     * was closed —, "engine" — the library gave no answer.
     */
    void failed(String why);
}
