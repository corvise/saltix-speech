// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A word as the recogniser gives it: its text with its capitals and punctuation, when it was said in seconds from
 *  the audio's beginning, and whether it is written with no space before it ([join]). */
internal data class Word(val text: String, val start: Float, val end: Float, val join: Boolean)

/** What the recogniser reports of the audio, in order (the library's `Event`). */
internal sealed interface Heard {
    /** Final words, after all earlier ones; they never change. */
    data class Said(val words: List<Word>) : Heard

    /** The words not final yet, in the place of the ones told so before: [open] from a pass over the whole sentence,
     *  [tail] from the streaming pass after it — the newest, and the least sure. */
    data class Saying(val open: List<Word>, val tail: List<Word>) : Heard

    /** Several languages were asked for, and the recogniser went over to this one. */
    data class Language(val code: String) : Heard

    /** A pause [at] seconds: how sure the recogniser is that the speaker has finished, 0 to 1. */
    data class Paused(val at: Float, val finished: Float) : Heard

    companion object {
        /**
         * The library's events as it writes them: a JSON array of `commit`, `partial`, `language` and `eou`. An event
         * of a type this program does not know is passed over — a later library may tell more —, and a text that is
         * no such array throws [IllegalArgumentException]: the library writes every event whole.
         */
        fun events(json: String): List<Heard> = try {
            val array = JSONArray(json)
            (0 until array.length()).mapNotNull { place ->
                val event = array.getJSONObject(place)
                when (event.getString("type")) {
                    "commit" -> Said(words(event.getJSONArray("words")))
                    "partial" -> Saying(words(event.getJSONArray("open")), words(event.getJSONArray("tail")))
                    "language" -> Language(event.getString("lang"))
                    "eou" -> Paused(event.getDouble("at").toFloat(), event.getDouble("p").toFloat())
                    else -> null
                }
            }
        } catch (e: JSONException) {
            throw IllegalArgumentException("the recogniser's events", e)
        }

        /** A recording's piece as the library writes one: a JSON array of words. */
        fun piece(json: String): List<Word> = try {
            words(JSONArray(json))
        } catch (e: JSONException) {
            throw IllegalArgumentException("the recogniser's words", e)
        }

        private fun words(array: JSONArray): List<Word> = (0 until array.length()).map { place ->
            val word: JSONObject = array.getJSONObject(place)
            Word(word.getString("text"), word.getDouble("start").toFloat(), word.getDouble("end").toFloat(), word.optBoolean("join", false))
        }
    }
}

/**
 * Words as pieces of the text (ISpeechListener): a piece carries the space before it where one belongs, so the
 * pieces told, one after another, are the text as it is written. One of these a hearing: it knows whether anything
 * was told before.
 */
internal class Pieces {
    private var begun = false

    /** Final words as pieces; what comes after them follows text. */
    fun said(words: List<Word>): Array<String> = pieces(words, begun).also { if (words.isNotEmpty()) begun = true }

    /** Words not final yet as pieces, [open] and then [tail], after what was told for good. */
    fun saying(open: List<Word>, tail: List<Word>): Pair<Array<String>, Array<String>> =
        pieces(open, begun) to pieces(tail, begun || open.isNotEmpty())

    private fun pieces(words: List<Word>, after: Boolean): Array<String> =
        Array(words.size) { place -> if (words[place].join || (place == 0 && !after)) words[place].text else " " + words[place].text }
}
