# Out-of-time evaluation

Run bash validation/run.sh retail and bash validation/run.sh cdnow in a full checkout. Both download the original archives on demand and print SHA-256 identifiers. No raw datasets or customer identifiers are redistributed. Use an isolated machine with Python 3.11+, venv, curl and JDK 21.

- [D. Chen, Online Retail, UCI, DOI 10.24432/C5BW33](https://archive.ics.uci.edu/dataset/352/online+retail), CC BY 4.0. June through November 2011. Exclude cancellations, nonpositive units or price and missing customers.
- [CDNOW master, Fader and Hardie](https://www.brucehardie.com/notes/026/notes_on_CDNOW_master.pdf). January through June 1998. Exclude nonpositive units or value.

Use the first qualifying purchase day in each month. Each target includes customer-months with activity in the preceding three months. The original MonthlyPredictor sees only those prior dates. No target values, fitting or hyperparameter selection enter prediction. The forecast is issued at midnight UTC on day one, treating source calendar dates as nominal UTC. Incomplete history or a spread over seven days causes abstention. Previous month and day-one baselines use exactly the same issued-and-returned subset.

SCORE fields after period are active, returned, three-month history complete, issued, issued with return, exact, within three days, total absolute error, previous-day baseline error sum, previous-day hits within three days, and day-one error sum. Date error is conditional on a return. Report coverage and useful forecasts per issued attempt alongside error. Repeated customer-months are correlated. These purchases are external proxies and cannot establish telecom visit accuracy or production hit rates.

## Window evaluation

SCORE all is the original monthly mean. SCORE window uses the same issued forecasts with a three-day radius. PAIRED counts changed centers, new hits and lost hits. SCORE cadence is a separate model with different coverage. Use PERIODS=3 for the preceding three months per dataset. See [paired results and limitations](../docs/monthly-window.md).
