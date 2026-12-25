package io.github.balus13.cacheoncue.prediction

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class ShadowReviewTest {
    private val m = YearMonth.of(2025, 1)
    private val z = ZoneOffset.UTC

    private fun row(
        age: Int,
        gain: Int,
        group: String = "a",
        delay: Long = 0,
    ): WindowShadow.Result {
        val month = m.minusMonths(age.toLong())
        val closed = month.plusMonths(1).atDay(1).atStartOfDay(z).toInstant()
        val inputs = listOf(9, 14).map { d -> PairedWindows.Input(month.atDay(10), List(6) { d }) }
        return WindowShadow(group, month, z, inputs)
            .score(
                listOf(if (gain < 0) 12 else 9, if (gain > 0) 14 else 0),
                closed.plusSeconds(delay),
            )
    }

    private fun review(vararg rows: WindowShadow.Result) =
        ShadowReview.evaluate("a", m, z, rows.toList())

    @Test
    fun reviewsOnlyCompleteTimelyGroupHistory() {
        val a = row(3, 1)
        val b = row(2, 1)
        assertEquals(
            ShadowReview.Status.POSITIVE,
            review(b, row(1, 0), a, row(1, -1, "b"), row(0, -1)),
        )
        assertEquals(ShadowReview.Status.INSUFFICIENT, review(a, b, row(1, 1, delay = 1)))
        assertEquals(ShadowReview.Status.INSUFFICIENT, review(a, row(1, 1)))
        assertThrows(IllegalArgumentException::class.java) { review(a, a, b) }
    }

    @Test
    fun reportsLossDespitePastGains() {
        assertEquals(ShadowReview.Status.LOSS, review(row(3, 1), row(2, 1), row(1, -1)))
        assertEquals(ShadowReview.Status.LOSS, review(row(3, -1), row(2, -1), row(1, 1)))
        assertEquals(ShadowReview.Status.LOSS, review(row(1, -1)))
    }
}
