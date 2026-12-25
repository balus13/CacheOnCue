#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git archive HEAD | tar -x -C "$tmp"
cd "$tmp"
source_name=$1
fetch() {
    curl -fsSL --proto '=https' --proto-redir '=https' --retry 2 --max-time 90 --max-filesize 70000000 "$1" -o data.zip
}
case "$source_name" in
atl | den)
    for i in {1..12}; do
        fetch "https://transtats.bts.gov/PREZIP/On_Time_Reporting_Carrier_On_Time_Performance_1987_present_2019_$i.zip"
        mv data.zip "$i.zip"
    done
    ;;
houston) fetch https://raw.githubusercontent.com/cran/hflights/master/data/hflights.rda ;;
nyc23) fetch https://raw.githubusercontent.com/cran/nycflights23/master/data/flights.rda ;;
flights) fetch https://raw.githubusercontent.com/tidyverse/nycflights13/main/data/flights.rda ;;
alpha | otc) fetch "https://snap.stanford.edu/data/soc-sign-bitcoin${source_name}.csv.gz" ;;
email) fetch https://snap.stanford.edu/data/email-Eu-core-temporal.txt.gz ;;
math) fetch https://snap.stanford.edu/data/sx-mathoverflow.txt.gz ;;
ubuntu) fetch https://snap.stanford.edu/data/sx-askubuntu.txt.gz ;;
superuser) fetch https://snap.stanford.edu/data/sx-superuser.txt.gz ;;
stack | stack[1-5]) curl -fsSL --proto "=https" --proto-redir "=https" --retry 2 --max-time 300 --max-filesize 650000000 https://snap.stanford.edu/data/sx-stackoverflow.txt.gz -o data.zip ;;
titles) curl -fsSL --proto "=https" --proto-redir "=https" --retry 2 --max-time 300 --max-filesize 650000000 https://snap.stanford.edu/data/soc-redditHyperlinks-title.tsv -o data.zip ;;
wiki) fetch https://snap.stanford.edu/data/wiki-talk-temporal.txt.gz ;;
cdnow) fetch https://www.brucehardie.com/datasets/CDNOW_master.zip || fetch https://brucehardie.com/datasets/CDNOW_master.zip ;;
retail) fetch https://archive.ics.uci.edu/static/public/352/online+retail.zip || fetch https://archive.ics.uci.edu/static/public/352/online%2Bretail.zip ;;
retail2010) fetch https://archive.ics.uci.edu/static/public/502/online+retail+ii.zip ;;
movielens | movielens1999 | movielens2000 | movielens2001 | movielens2002 | movielens2003 | movielens2004 | movielens2005 | movielens2006 | movielens2008) fetch https://files.grouplens.org/datasets/movielens/ml-10m.zip ;;
*) exit 2 ;;
esac
python3 -m venv env
if [[ "$source_name" == retail* ]]; then
    env/bin/pip install --quiet openpyxl==3.1.5 et-xmlfile==2.0.0
fi
if [[ "$source_name" =~ ^(flights|alpha|otc|houston|nyc23)$ ]]; then
    if [[ "$source_name" =~ ^(flights|houston|nyc23)$ ]]; then
        env/bin/pip install --quiet pyreadr==0.5.9 pandas==2.3.3
    fi
    env/bin/python validation/domain_cases.py "$source_name" data.zip "$tmp"
    export PERIODS=6 CASES="$tmp/$source_name-6" PRIOR_CASES="$tmp/$source_name-3"
elif [[ "$source_name" =~ ^(atl|den)$ ]]; then
    env/bin/python validation/bts_cases.py "$tmp" "$tmp"
    export PERIODS=6 CASES="$tmp/$source_name-6" PRIOR_CASES="$tmp/$source_name-3"
elif [[ "$source_name" == titles ]]; then
    env/bin/python validation/title_cases.py data.zip "$tmp"
    export PERIODS=6 CASES="$tmp/titles-6" PRIOR_CASES="$tmp/titles-3"
elif [[ "$source_name" =~ ^stack[1-4]$ ]]; then
    env/bin/python validation/snap_cases.py stack-extra data.zip "$tmp"
    export PERIODS=6 CASES="$tmp/$source_name-6" PRIOR_CASES="$tmp/$source_name-3"
elif [[ "$source_name" =~ ^(email|math|ubuntu|superuser|stack|stack5|wiki)$ ]]; then
    env/bin/python validation/snap_cases.py "$source_name" data.zip "$tmp"
    export PERIODS=6 CASES="$tmp/$source_name-6" PRIOR_CASES="$tmp/$source_name-3"
else
    export CASES="$tmp/cases.txt"
    env/bin/python validation/prepare.py "$source_name" data.zip "$CASES"
    if [[ "${PERIODS:-6}" == 6 ]]; then
        export PRIOR_CASES="$tmp/prior.txt"
        PERIODS=3 env/bin/python validation/prepare.py "$source_name" data.zip "$PRIOR_CASES"
    fi
fi
cp validation/Replay.kt examples/consumer/src/forecast/kotlin/Forecast.kt
bash gradlew :cacheoncue-api:publish :cacheoncue-prediction:publish :cacheoncue-cohorts:publish :cacheoncue-billing:publish
bash gradlew -p examples/consumer forecast
