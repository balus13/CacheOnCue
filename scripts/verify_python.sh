#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
cmp LICENSE python/LICENSE.txt
cmp NOTICE python/NOTICE.txt
python3 -m build --wheel --outdir build/python python
wheel="build/python/cacheoncue-$(sed 's/-RC/rc/' VERSION)-py3-none-any.whl"
python3 -m pip install "$wheel[examples,notebook]"
python3 -m unittest discover -s python/tests -v
python3 scripts/run_notebook.py
bash gradlew :cacheoncue-engine:verifyPython
