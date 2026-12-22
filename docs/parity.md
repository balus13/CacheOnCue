# Cross-language cache policy

Since 1.5.1 background refresh is opt-in. JVM callers previously relying on the default should set refreshAfter to Duration.ofMinutes(15). Python callers should pass refresh_after=900. Go, Node.js and .NET keep their existing disabled default. Explicitly configure max age, loader timeout, capacity and concurrency for comparable workloads.

The age interval is closed at both ends. A future verification timestamp requires a reload. Pending and concurrency are independently positive. Effective source parallelism cannot exceed either bound. Invalidating a key removes the entry immediately and prevents a detached result from restoring it. Detached work continues to count toward pending until it settles. JVM also attempts cancellation. Loader code must cooperate with timeout and shutdown. The Python SDK checks the monotonic deadline before committing even if cancellation is suppressed.

Send canonical UTC job timestamps ending in Z with at most three fractional digits. A job is eligible from its due instant up to, but excluding, its deadline. Invalid plans cannot trigger dispatch. HTTP 409 on a claim now means skipped (false). JVM FAILED_PRECONDITION means no preparation. Plan submission errors retain native return and exception conventions. On transport errors, stop speculative work and never automatically replay an ambiguous claim.

Use npm ci with the checked-in lockfiles and --install-links for the separate NestJS consumer. Run bash scripts/verify_typescript.sh from the checkout root.
