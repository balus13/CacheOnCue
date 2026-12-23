import io.github.balus13.cacheoncue.prediction.*
import java.io.File
import java.time.*

private class Scores {
    var active = 0
    var returned = 0
    var complete = 0
    var issued = 0
    var realized = 0
    var exact = 0
    var near = 0
    var absolute = 0
    var priorAbsolute = 0
    var priorNear = 0
    var firstAbsolute = 0

    fun record(history: List<Int>, forecast: Int?, actual: Int, lastDay: Int) {
        active++
        if (actual > 0) returned++
        if (history.all { it > 0 }) complete++
        if (forecast == null) return
        issued++
        if (actual == 0) return
        realized++
        val delta = kotlin.math.abs(forecast - actual)
        val baseline = kotlin.math.abs(minOf(lastDay, history.last()) - actual)
        absolute += delta
        priorAbsolute += baseline
        firstAbsolute += actual - 1
        if (delta == 0) exact++
        if (delta <= 3) near++
        if (baseline <= 3) priorNear++
    }

    fun report(period: String) {
        check(near <= realized && realized <= issued && issued <= complete && complete <= active)
        println("SCORE $period $active $returned $complete $issued $realized $exact $near $absolute $priorAbsolute $priorNear $firstAbsolute")
    }
}

fun main() {
    val predictor = MonthlyPredictor()
    val zone = ZoneOffset.UTC
    val all = Scores()
    val alternative = Scores()
    val byMonth = sortedMapOf<String, Scores>()
    File(System.getenv("CASES")).forEachLine { line ->
        val row = line.split(' ')
        val month = YearMonth.parse(row.first())
        val start = month.atDay(1).atStartOfDay().toInstant(zone)
        val history = row.subList(1, 4).map(String::toInt)
        val events = history.mapIndexedNotNull { index, day ->
            if (day == 0) return@mapIndexedNotNull null
            val time = month.minusMonths(3L - index).atDay(day).atTime(12, 0).toInstant(zone)
            check(time < start)
            Observation("anonymous", index.toString(), time, time)
        }
        val prediction = predictor.predict("anonymous", events, ForecastWindow(start, month, zone))
        val day = (prediction as? Prediction.Expected)?.date?.dayOfMonth
        check((day != null) == (0 !in history && history.max() - history.min() <= 7))
        val dates = history.mapIndexedNotNull { i, d ->
            if (d == 0) null else month.minusMonths(3L - i).atDay(d)
        }
        val candidate = Cadence.predict(month.atDay(1), dates).orElse(null)?.date
        val proposed = candidate?.takeIf { YearMonth.from(it) == month }?.dayOfMonth
        val actual = row.last().toInt()
        byMonth.getOrPut(row.first()) { Scores() }.record(history, day, actual, month.lengthOfMonth())
        alternative.record(history, proposed, actual, month.lengthOfMonth())
        all.record(history, day, actual, month.lengthOfMonth())
    }
    check(byMonth.size == 6 && all.realized > 0)
    byMonth.forEach { (key, score) -> score.report(key) }
    all.report("all")
    alternative.report("cadence")
}
