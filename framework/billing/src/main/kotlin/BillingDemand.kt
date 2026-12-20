package io.github.balus13.cacheoncue.billing

import example.cacheoncue.AccountKey
import io.github.balus13.cacheoncue.cohorts.*
import io.github.balus13.cacheoncue.prediction.*
import java.time.Instant

/** The account id stays in the member list, never in the grouping criterion. */
data class BillingPartition(
    val tenant: String,
    val source: String,
    val scope: String,
    val schema: Int,
) {
    override fun toString() = "BillingPartition(redacted)"
}

fun billingPartition(key: AccountKey) =
    BillingPartition(key.tenantId, key.billingId, key.scopeId, key.schemaVersion)

class Visit(
    val key: AccountKey,
    val id: String,
    val occurredAt: Instant,
    val knownAt: Instant,
    val retracted: Boolean = false,
)

class BillingDemand(private val predictor: MonthlyPredictor = MonthlyPredictor()) {
    fun forecast(
        key: AccountKey,
        history: BillingHistory,
        cutoff: Instant,
        visits: Iterable<Visit> = emptyList(),
    ): Prediction {
        val events = sequence {
            for (payment in history.events) {
                if (payment.key != key) {
                    continue
                }
                yield(
                    Observation(
                        key,
                        payment.id,
                        payment.paid,
                        payment.known,
                        retracted = payment.cancelled || !payment.successful,
                        automatic = payment.automatic,
                    )
                )
            }
            for (visit in visits) {
                if (visit.key != key) {
                    continue
                }
                yield(
                    Observation(
                        key,
                        visit.id,
                        visit.occurredAt,
                        visit.knownAt,
                        Signal.VISIT,
                        visit.retracted,
                    )
                )
            }
        }
        return predictor.predict(
            key,
            events.asIterable(),
            ForecastWindow(cutoff, history.target, history.zone),
            history.overdue,
        )
    }
}
