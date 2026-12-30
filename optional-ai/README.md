# Optional CacheOnCue AI for 3.0.0

This is a separate Gradle build. No default core dependency, training, external prediction service or automatic promotion. Run bash gradlew --offline -p optional-ai build from the repository root. The Java 17 classifier runs locally with no ML runtime. The separately gated cacheoncue-ai-onnx adapter is excluded by default. Do not enable it without a network/privacy review. Automatic review detected an attempted telemetry connection from ONNX Runtime in this study. No ONNX engine is required to train, export, validate or run the bundled native Java checks.

## Scoring contracts

| Entry point | Features | Purpose |
|---|---:|---|
| `Forecast.decide` | 10 | Estimate the chance of a first visit in the selected window |
| `CalendarScore.rank` | 15 | Rank invoice-aware jobs using the issue date, readiness and month length |

Only supply a model trained for the matching feature order. The calendar
path uses `training/invoice.py` and a CUE15 export. The ordinary retraining
script produces the ten-feature models. It does not retrain CUE15. LocalModel rejects incompatible feature counts and non-finite inputs.
See [billing readiness and display](../docs/invoice-display.md).

## Integration

Use LocalModel.load with lr.txt, legacy boost.txt or trees.txt from a trusted training directory. Forecast.window takes three prior first-opening days (0 for absent), target month length, estimated latency in milliseconds and automatic-payment flag. The numeric feature order is pinned in training/history.py. A forecast is the probability that a first visit falls in the four-day interval starting one day before the rounded mean of nonzero prior opening days, bounded by the month. It cannot prove freshness or authorize a read.

The optional bridge is a separate Java source adapter to PredictionStrategy. Include bridge/AiStrategy.java in the host with the 3.0.0 API and cacheoncue-ai JARs. Run bash test-bridge.sh with an absolute classpath containing the API and Kotlin standard library. Bind one gate per source and model version. Feed only closed historical dates, a scoped key and trusted zone. Pass the existing strategy adapted to History, and a nonblocking aggregate metrics consumer. CLASSIC leaves the existing plan untouched. SHADOW emits scores and preserves the classic plan. Record matched classic and hypothetical outcomes independently. HYBRID switches after two consecutive improving ShadowGate windows without load or peak regression. Continue feeding matched closed outcomes, including traffic in both arms. Each qualifying window requires the minimum visit count, zero stale candidate results, more fast responses, lower Brier loss and no increase in total or peak loads. A valid losing window resets approval. Invalid or out-of-order windows raise an exception before changing state. Call `disable()` if evidence becomes unreliable. AI explicitly bypasses the gate. Invalid model results fall back to classic. Keep demand validation separate and apply DispatchBudget before scheduling. The example bridge uses a 15% floor and abstains for empty histories. Cohort.bestWindow can assess an aggregate cold-start window separately.

## Training and retraining

Use synthetic inputs in a new private directory. Set T to the absolute
path of optional-ai/training. On Linux x86-64 with CPython 3.12, install
the numerical dependencies into a fresh virtual environment. The CLI
replaces the plotting-dependent Python CatBoost package. Obtain the
[official CatBoost 1.2.10 executable](https://github.com/catboost/catboost/releases/tag/v1.2.10)
for your platform outside the repository and make it executable.
The trainer verifies its SHA-256 against numeric_boost.py before fitting.
Linux ARM64 and macOS universal2 pins are provided separately. The test
results cover Linux x86-64 only. Review the lock for other platforms.

~~~bash
python3.12 -m venv .venv
source .venv/bin/activate
python -m pip install --only-binary=:all: -r "$T/linux-py312-lock.txt"
export CACHEONCUE_CATBOOST=/absolute/path/to/catboost-linux-x86_64-1.2.10
export CACHEONCUE_ORT_JAR=/absolute/path/to/onnxruntime-1.20.0.jar
bash "$T/../test-training.sh"
~~~

Use the reviewed Maven artifact com.microsoft.onnxruntime:onnxruntime:1.20.0
for the Java parity check (SHA-256
`c46608681692b3693914defb42fa3119ad7cb6146870581ece247e0ed5793fe8`).
The check runs two expanding-window refits, validates native scores and
compares the exported models to Java predictions. It does not promote a model.
Neither executable is shipped with the SDK. Review the
[training restrictions](../SECURITY.md#optional-training-review).
The following larger experiments are optional. Run them from a fresh directory.

~~~bash
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=2
python3 "$T/replay.py"
python3 "$T/evaluate.py" models 12000000
python3 "$T/optimize.py" diagnostics
python3 "$T/cold.py"
python3 "$T/retrain.py" --demo versions
~~~

The demo runs two expanding-window refits. Each version is immutable. For a deployment, run retrain.py with a source-specific CSV and a private registry directory. Use schedule.py with the same arguments plus an interval in seconds for polling. Publish the closed CSV atomically to the local filesystem, one writer and scheduler per source. No scheduler is started by the package. The exact header is

~~~
period,coverage,spread,since_last,trend,latest_day,source_latency,automatic,active_last,cold,offset,useful
~~~

Use increasing positive integer periods, all rows for each closed period, no identifiers and binary useful labels including misses. Supply training features exactly as generated by history.features. Hold out the two latest periods. The review selects a candidate only when Brier loss improves and the highest-ranked 30% have a higher event rate in both periods. An empty selection means keep classic. Registry results remain in SHADOW. The host must load the chosen version and provide measured load and freshness evidence. Training is a full refit on accumulated closed history, not a per-request update. Protect model directories and enforce retention externally. Only load trusted models.

## Reproduction limits

The results folder contains generated aggregates. base.csv and compare.csv use the same accounts and event stream. Training uses 50,000 synthetic accounts in April–June. quality.csv uses another population for July–October. Replay uses 12 million different accounts, seven sources, ten simulated months in 2026, with August–October scored. Include up to one visit per month. The comparator ranks by historical spread and coverage. It is a simplified heuristic, not a replay of the entire deployed stack. The estimates assume immediate reliable revision checks, no queueing, and readiness by the selected calendar day. A 65% monthly probability of a source change is modelled. Budgets are identical fractions per source, actual jobs differ after cancellations. Fast sources require no preparation. No account grouping label is provided to the model. New signups are staggered. The original single-month population in population.csv was counted separately with counts.py on the private 950102–950104 binary traces.

ablation.csv is a separate 500,000-account diagnostic. Its skip flag suppresses preparation for an already valid snapshot covering the four-day window and counts the extra version probes. max_day is daily per source, not hourly. cold.csv uses distinct synthetic training and scoring seeds. The fixture models in the Mac package are from the second retraining cycle and are not deployed models.
