#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
python3 scripts/check_v2.py
python3 scripts/private_audit.py
python3 scripts/test_release_policy.py
python3 scripts/test_registry_guards.py
python3 scripts/test_central_bundle.py
python3 scripts/test_build_evidence.py
python3 scripts/test_compare_jvm.py
python3 scripts/test_package_mode.py
python3 scripts/history_audit.py
python3 validation/check_calendar.py
python3 validation/history_ties.py
python3 validation/check_recent.py
python3 validation/rolling_choice.py
python3 validation/check_center.py
python3 validation/check_windows.py
python3 validation/check_comparison.py
python3 validation/check_gate.py
python3 validation/check_personal.py
python3 validation/check_shadow.py
python3 validation/test_shadow.py
python3 validation/check_forecast_audit.py
python3 validation/test_forecast_audit.py
python3 validation/check_budgets.py
python3 validation/test_budgets.py
python3 validation/check_transfers.py
python3 validation/check_extra_pairs.py
python3 validation/check_peaks.py
python3 validation/check_risk.py
python3 validation/test_risk.py
python3 validation/check_strategy.py
python3 validation/test_strategy.py
python3 validation/test_transfer.py
python3 integration/test_refresh.py
python3 integration/test_soak.py
python3 integration/test_latency.py
python3 integration/test_identity.py
python3 integration/test_analyze.py
python3 scripts/test_mac_suite.py
python3 scripts/test_private_kit.py
python3 scripts/test_spring_host.py
python3 scripts/test_advisories.py
CACHEONCUE_REFRESH_CYCLES=32 python3 integration/verify_refresh.py verification/refresh-rc12.csv
PYTHONPATH=python/src python3 examples/local_read.py
