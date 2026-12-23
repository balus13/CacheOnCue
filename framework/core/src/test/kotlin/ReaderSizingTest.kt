package io.github.balus13.cacheoncue

import org.junit.Assert.*
import org.junit.Test

class ReaderSizingTest {
    @Test
    fun budgetLimitsAndInvalidSizes() {
        for (n in listOf(8, 16, 32)) {
            assertEquals(4 * n, StripedMemoryStorage.stripeCount(4096, 512, n))
        }
        assertEquals(128, StripedMemoryStorage.stripeCount(Int.MAX_VALUE, 0, Int.MAX_VALUE))
        assertEquals(2, StripedMemoryStorage.stripeCount(4096, 3, 32))
        assertEquals(1, StripedMemoryStorage.stripeCount(7, 0, 32))
        for (n in listOf(0, -1)) {
            assertThrows(IllegalArgumentException::class.java) {
                StripedMemoryStorage.forReaders<Int, Int>(64, 0, n)
            }
        }
        for (size in 1..256) {
            for (hot in listOf(0, size / 2, size)) {
                val count = StripedMemoryStorage.stripeCount(size, hot, 17)
                assertTrue(count in 1..size && count.countOneBits() == 1)
                assertTrue(hot == 0 || count <= hot)
                StripedMemoryStorage.forReaders<Int, Int>(size, hot, 17)
            }
        }
    }
}
