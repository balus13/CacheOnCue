import io.github.balus13.cacheoncue.prediction.*
import java.time.YearMonth
import java.time.ZoneOffset

fun main() {
    val month = YearMonth.of(2027, 3)
    val model = ProbabilityPrefetch.fit(month, ZoneOffset.UTC, emptyList(), 100.0, 1.0)
    val first = PersonalEstimate(month.atDay(5), 0.95, null)
    val second = PersonalEstimate(month.atDay(6), 0.8, null)
    val choices = model.plan(listOf("b" to second, "a" to first), 1)
    check(choices.single { it.reason == PrefetchReason.SELECTED }.key == "a")
    check(choices.single { it.reason == PrefetchReason.BUDGET }.key == "b")
    println("PASS ProbabilityPrefetch factory and ranked plan")
}
