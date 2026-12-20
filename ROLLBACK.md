# Rollback

Disable future preparation for affected sources and stop dispatch before changing schedules. Keep the normal authorization, generation checks and payment invalidation path enabled. Use direct reads within the available source quota. Monitor timeouts and error rates.

Preserve the current store and pending work for diagnosis. Restore a known compatible build and its configuration in isolation. Verify schema, tenant boundaries and retained snapshot age. Reconcile pending work against the current generation before resuming one source at a time. Do not replay obsolete jobs or restore pre-payment data.
