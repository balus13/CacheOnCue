package io.github.balus13.cacheoncue.billing

import example.cacheoncue.AccountKey
import example.cacheoncue.Action
import example.cacheoncue.Cohort
import example.cacheoncue.Payment
import example.cacheoncue.Window
import example.cacheoncue.predict
import example.cacheoncue.schedule
import io.github.balus13.cacheoncue.PredictionStrategy
import io.github.balus13.cacheoncue.Preparation
import io.github.balus13.cacheoncue.Tier
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

data class BillingHistory(
    val events: List<Payment>,
    val target: YearMonth,
    val zone: ZoneId,
    val overdue: Boolean = false,
)

/** Adapts the reference monthly predictor without changing its eligibility or rounding rules. */
class BillingPlanner(
    private val action: Action = Action.P3R1,
    private val window: Window = Window(),
    private val spread: Int = 7,
) : PredictionStrategy<AccountKey, BillingHistory> {
    override fun plan(
        key: AccountKey,
        history: BillingHistory,
        cutoff: Instant,
    ): List<Preparation<AccountKey>> {
        val cohort =
            predict(
                key,
                history.events,
                cutoff,
                history.target,
                history.zone,
                spread,
                history.overdue,
            )
                as? Cohort ?: return emptyList()
        return schedule(key, cohort, action, 0, 0, window)
            .filter { it.deadline > cutoff }
            .map {
                Preparation(it.key, if (it.hot) Tier.HOT else Tier.BACKING, it.due, it.deadline)
            }
    }
}
