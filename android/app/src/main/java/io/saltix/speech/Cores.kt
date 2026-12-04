// SPDX-License-Identifier: GPL-3.0-or-later
package io.saltix.speech

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import java.io.File

/**
 * The C library's one call this program makes itself, bound as the recogniser's are ([Tinyasr]). Touched only where
 * the system told its cores ([Cores.measures]): a system without the call never loads it.
 */
@Suppress("FunctionName")
internal object Libc {
    init {
        Native.register(Libc::class.java, "c")
    }

    @JvmStatic external fun sched_setaffinity(pid: Int, size: NativeLong, mask: Pointer): Int
}

/**
 * The processor's fast cores, and the recogniser's thread kept to them. A step of a pass waits for its slowest part,
 * so a phone's fast cores alone hear faster than all of its cores together (the library's own advice for Android,
 * vendor/tinyasr/include/tinyasr.h): the thread that calls the library is kept to the fastest cluster, and the
 * library is given as many threads as that cluster has cores, [MAX_THREADS] at the most — the phone has a screen to
 * draw meanwhile.
 */
internal object Cores {
    const val MAX_THREADS = 4

    /** A mask's bytes: room for 128 cores, in whole words of either size a processor has. */
    private const val MASK = 16L

    /**
     * Each core's measure by its number: its capacity as the kernel rates it or, where the kernel tells none, its
     * highest frequency; 0 for a core that tells neither. Empty where the system tells nothing of its cores.
     */
    fun measures(root: File = File("/sys/devices/system/cpu")): List<Int> {
        val cores = generateSequence(0) { it + 1 }.map { File(root, "cpu$it") }.takeWhile { it.isDirectory }.take((MASK * 8).toInt()).toList()
        for (name in listOf("cpu_capacity", "cpufreq/cpuinfo_max_freq")) {
            val read = cores.map { core -> runCatching { File(core, name).readText().trim().toInt() }.getOrDefault(0).coerceAtLeast(0) }
            if (read.any { it > 0 }) return read
        }
        return emptyList()
    }

    /** The cores of the fastest cluster: those whose measure is within a tenth of the largest. */
    fun fast(measures: List<Int>): List<Int> {
        val largest = measures.maxOrNull()?.takeIf { it > 0 } ?: return emptyList()
        return measures.indices.filter { measures[it] * 10L >= largest * 9L }
    }

    /**
     * Keeps the calling thread to the fastest cluster and says how many threads the library is to use: that
     * cluster's cores, [MAX_THREADS] at the most; one where the system tells nothing of its cores or keeps the
     * thread where it likes — the thread then runs wherever the system puts it.
     */
    fun settle(measures: List<Int> = measures(), keep: (List<Int>) -> Boolean = ::keep): Int {
        val fast = fast(measures)
        return if (fast.isNotEmpty() && keep(fast)) minOf(fast.size, MAX_THREADS) else 1
    }

    /** [cores] as the system takes them: a bit a core, by its number; a core past the mask's room is left out. */
    fun mask(cores: List<Int>): ByteArray {
        val mask = ByteArray(MASK.toInt())
        for (core in cores) if (core in 0 until MASK * 8) mask[core / 8] = (mask[core / 8].toInt() or (1 shl (core % 8))).toByte()
        return mask
    }

    /** Keeps the calling thread to [cores]; false where the system has no such call or refused it. */
    fun keep(cores: List<Int>): Boolean = try {
        Memory(MASK).use { memory ->
            memory.write(0, mask(cores), 0, MASK.toInt())
            Libc.sched_setaffinity(0, NativeLong(MASK), memory) == 0
        }
    } catch (_: LinkageError) {
        // No such call in this system's C library: the first try says so by one name, a later one by another.
        false
    }
}
