// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The processor's fast cores as the system tells them, and how many threads the library is given (Cores.kt). */
class CoresTest {
    private val root: File = Files.createTempDirectory("cores").toFile()

    @After fun clean() { root.deleteRecursively() }

    private fun cores(name: String, vararg measures: Int?) {
        for ((core, measure) in measures.withIndex()) {
            val file = File(root, "cpu$core/$name")
            checkNotNull(file.parentFile).mkdirs()
            if (measure != null) file.writeText("$measure\n")
        }
    }

    @Test fun theFastClusterIsTheCoresWithinATenthOfTheLargestMeasure() {
        cores("cpu_capacity", 250, 250, 250, 250, 700, 700, 1024, 1000)
        // A directory that is no core ends nothing and counts for nothing.
        File(root, "cpufreq").mkdirs()
        assertEquals(listOf(250, 250, 250, 250, 700, 700, 1024, 1000), Cores.measures(root))
        assertEquals(listOf(6, 7), Cores.fast(Cores.measures(root)))
        assertEquals(listOf(0, 1, 2), Cores.fast(listOf(90, 100, 95, 89)))
        assertEquals(emptyList<Int>(), Cores.fast(emptyList()))
        assertEquals(emptyList<Int>(), Cores.fast(listOf(0, 0)))
    }

    @Test fun whereTheKernelRatesNoCoreItsHighestFrequencyIsTheMeasure() {
        cores("cpu_capacity", null, null, null, null)
        cores("cpufreq/cpuinfo_max_freq", 1_800_000, 1_800_000, 2_400_000, null)
        assertEquals(listOf(1_800_000, 1_800_000, 2_400_000, 0), Cores.measures(root))
        assertEquals(listOf(2), Cores.fast(Cores.measures(root)))
    }

    @Test fun aSystemThatTellsNothingOfItsCoresGivesNone() {
        assertEquals(emptyList<Int>(), Cores.measures(root))
        cores("cpu_capacity", null, null)
        assertEquals(emptyList<Int>(), Cores.measures(root))
        File(root, "cpu0/cpu_capacity").writeText("not a number")
        assertEquals(emptyList<Int>(), Cores.measures(root))
    }

    @Test fun theLibraryIsGivenTheFastClustersCoresFourAtTheMostAndOneWhereTheThreadIsNotKept() {
        val kept = ArrayList<List<Int>>()
        val keep = { cores: List<Int> -> kept += cores; true }
        assertEquals(2, Cores.settle(listOf(250, 250, 1024, 1024), keep))
        assertEquals(listOf(listOf(2, 3)), kept)
        assertEquals("eight cores alike: four threads, the thread kept to all eight", 4, Cores.settle(List(8) { 500 }, keep))
        assertEquals((0..7).toList(), kept.last())
        assertEquals("nothing told: one thread, and nothing asked of the system", 1, Cores.settle(emptyList(), keep))
        assertEquals(2, kept.size)
        assertEquals("the system keeps the thread where it likes: one thread", 1, Cores.settle(listOf(250, 1024)) { false })
    }

    @Test fun aMaskNamesEachCoreByItsBit() {
        assertEquals(listOf<Byte>(0b0000_0101, 0, 0b0000_0010) + List(13) { 0.toByte() }, Cores.mask(listOf(0, 2, 17)).toList())
        assertEquals(0x80.toByte(), Cores.mask(listOf(127))[15])
        assertEquals("a core past the mask's room is left out", List(16) { 0.toByte() }, Cores.mask(listOf(128, 4000)).toList())
    }
}
