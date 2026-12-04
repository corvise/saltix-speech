// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The library's events as this program reads them, and words as the pieces of a text (Heard.kt). */
class HeardTest {
    @Test fun eachKindOfEventIsReadAndOneOfALaterLibraryIsPassedOver() {
        val events = Heard.events(
            """[{"type":"commit","words":[{"text":"Hello,","start":0.52,"end":0.90},{"text":"world.","start":0.95,"end":1.40}]},""" +
                """{"type":"partial","open":[{"text":"How","start":2.00,"end":2.20}],"tail":[{"text":"are","start":2.25,"end":2.40}]},""" +
                """{"type":"language","lang":"uk"},{"type":"eou","at":3.10,"p":0.930},{"type":"of a later library","x":1}]""",
        )
        assertEquals(
            listOf(
                Heard.Said(listOf(Word("Hello,", 0.52f, 0.90f, false), Word("world.", 0.95f, 1.40f, false))),
                Heard.Saying(listOf(Word("How", 2.00f, 2.20f, false)), listOf(Word("are", 2.25f, 2.40f, false))),
                Heard.Language("uk"),
                Heard.Paused(3.10f, 0.930f),
            ),
            events,
        )
        assertEquals(emptyList<Heard>(), Heard.events("[]"))
        assertEquals(listOf(Word("你", 0f, 0.2f, false), Word("好", 0.2f, 0.4f, true)), Heard.piece("""[{"text":"你","start":0.00,"end":0.20},{"text":"好","start":0.20,"end":0.40,"join":true}]"""))
    }

    @Test fun whatIsNoEventOfTheLibrarysIsRefusedWhole() {
        for (text in listOf("", "{}", "[1]", """[{"type":"commit"}]""", """[{"type":"commit","words":[{"text":"a"}]}]""", """[{"words":[]}]""", "nothing")) {
            assertThrows(text, IllegalArgumentException::class.java) { Heard.events(text) }
        }
        assertThrows(IllegalArgumentException::class.java) { Heard.piece("""{"text":"a"}""") }
    }

    @Test fun thePiecesToldOneAfterAnotherAreTheTextAsItIsWritten() {
        val pieces = Pieces()
        fun words(vararg texts: String) = texts.map { Word(it.removePrefix("+"), 0f, 0f, join = it.startsWith("+")) }
        // Nothing was told yet: the first word of what is not final has no space before it, the tail follows it.
        pieces.saying(words("Hello"), words("wor")).let { (open, tail) ->
            assertArrayEquals(arrayOf("Hello"), open)
            assertArrayEquals(arrayOf(" wor"), tail)
        }
        pieces.saying(emptyList(), words("He")).let { (open, tail) ->
            assertArrayEquals(emptyArray<String>(), open)
            assertArrayEquals(arrayOf("He"), tail)
        }
        assertArrayEquals(emptyArray<String>(), pieces.said(emptyList()))
        // The first final word begins the text; what comes after it is written after a space.
        assertArrayEquals(arrayOf("Hello,", " world."), pieces.said(words("Hello,", "world.")))
        assertArrayEquals(arrayOf(" How"), pieces.said(words("How")))
        pieces.saying(words("are"), words("you")).let { (open, tail) ->
            assertArrayEquals(arrayOf(" are"), open)
            assertArrayEquals(arrayOf(" you"), tail)
        }
        // A word written with no space before it — a character of a language that has none — is joined.
        assertArrayEquals(arrayOf("你", "好", " ok"), pieces.said(words("+你", "+好", "ok")))
    }
}
