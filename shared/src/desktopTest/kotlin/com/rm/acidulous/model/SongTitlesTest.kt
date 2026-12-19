package com.rm.acidulous.model

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongTitlesTest {

    private fun titleCased(t: String) = t.split(' ').all { it.isNotEmpty() && it.first().isUpperCase() }

    @Test fun englishTitlesAreTitleCased() {
        val g = SongTitles(Random(1))
        repeat(500) {
            val t = g.next()
            assertTrue(t, t.isNotBlank() && titleCased(t))
            assertTrue(t, t.split(' ').size in 1..2)
        }
    }

    @Test fun frenchTitlesAreTitleCasedAndAgree() {
        val g = SongTitles(Random(2))
        repeat(500) {
            val t = g.next(french = true)
            assertTrue(t, t.isNotBlank() && titleCased(t))
            val words = t.split(' ')
            if (words.size == 2) {
                val noun = SongTitles.FR_NOUNS.first { it.substring(2) == words[0] }
                val forms = SongTitles.FR_ADJECTIVES.first { a -> a.split('/').any { SongTitles.titleCase(it) == words[1] } }.split('/')
                val want = if (noun.startsWith("f:")) forms.last() else forms.first()
                assertEquals(t, SongTitles.titleCase(want), words[1])
            }
        }
        assertEquals("Marée Cuivrée", "Marée " + SongTitles.titleCase("cuivré/cuivrée".split('/').last()))
    }

    @Test fun noRepeatOfTheLastFew() {
        val g = SongTitles(Random(3))
        val out = List(2000) { g.next() }
        for (i in out.indices) {
            val before = out.subList(maxOf(0, i - SongTitles.RECENT), i)
            assertFalse(out[i], out[i] in before)
        }
    }

    @Test fun avoidsTakenNames() {
        // Every single word taken: only two-word titles can come back.
        val taken = SongTitles.EN_SINGLE.toSet()
        val g = SongTitles(Random(4))
        repeat(300) { assertFalse(g.next { it in taken } in taken) }
    }

    @Test fun listsHaveNoRepeats() {
        for (l in listOf(SongTitles.EN_SINGLE, SongTitles.EN_ADJECTIVES, SongTitles.EN_NOUNS,
                         SongTitles.FR_SINGLE, SongTitles.FR_NOUNS, SongTitles.FR_ADJECTIVES)) {
            assertEquals(l.size, l.toSet().size)
        }
        assertTrue(SongTitles.FR_NOUNS.all { it.startsWith("m:") || it.startsWith("f:") })
    }

    @Test fun seededIsRepeatable() {
        val a = SongTitles(Random(5)); val b = SongTitles(Random(5))
        repeat(50) { assertEquals(a.next(it % 2 == 0), b.next(it % 2 == 0)) }
    }

    @Test fun printSamples() {
        val g = SongTitles(Random(7))
        println("EN: " + List(15) { g.next() }.joinToString(", "))
        println("FR: " + List(15) { g.next(french = true) }.joinToString(", "))
    }
}
