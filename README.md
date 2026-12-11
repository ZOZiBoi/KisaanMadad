# KisaanMadad

An integrated decision-support system for agricultural policymakers in Punjab, Pakistan: mandi price forecasts, crop advice, irrigation planning and financial planning in one Android app, backed by a FastAPI server on public AMIS, NASA POWER and Open-Meteo data. FYP-II, FAST-NUCES Lahore.

| Folder | What it holds |
| --- | --- |
| `kisaanmadad/` | FastAPI backend: data cleaning, forecasting, auth, alerts, finance |
| `frontend/` | Android app (Kotlin, Jetpack Compose) |
| `scripts/` | Data download, cleaning and model training |
| `artifacts/` | Trained models, committed so you don't need to retrain |
| `reference/` | Mandi coordinates |
| `tests/` | Unit and integration tests |
| `docs/` | Data sources, modelling and serving notes |

## Getting started (first launch)

### Prerequisites

- Python 3.11 or newer
- Android Studio with JDK 17 and Android SDK 35, plus an emulator on Android 8.0 (API 26) or newer (we test on a Pixel 8 image)
- About 2 GB of free disk space for the price archive

### 1. Set up the backend

```sh
git clone <this repository> KisaanMadad && cd KisaanMadad
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
cp .env.example .env
```

Then edit `.env`:

- **`KISAANMADAD_JWT_SECRET`:** paste the output of `python3 -c "import secrets; print(secrets.token_urlsafe(48))"`. Without it, everyone is signed out whenever the server restarts.
- **`KISAANMADAD_SMTP_HOST`:** for local use, set it to nothing (`KISAANMADAD_SMTP_HOST=`). Sign-in codes are then printed in the server log instead of emailed. To send real emails, fill in the SMTP username and a Gmail App Password.
- **`KISAANMADAD_AUTO_REFRESH=false`** (optional): add this to stop the server re-downloading AMIS prices at start-up and every 24 hours.

### 2. Download the data (not in git)

The price archive and weather history are too large for git, so build them once:

```sh
.venv/bin/python scripts/fetch_amis_history.py --start-year 2010 --end-year 2026                      # wheat, cotton, rice
.venv/bin/python scripts/fetch_amis_history.py --scope vegetables --start-year 2010 --end-year 2026   # tomato, onion
.venv/bin/python scripts/clean_amis_history.py                                                        # writes data/processed/mandi_prices_2010_2026.csv
.venv/bin/python scripts/fetch_nasa_power.py                                                          # weather history for the crop belts
```

The downloads take a while. No API keys are needed. You don't need to train anything, because the trained models are in `artifacts/`.

### 3. Start the server

```sh
.venv/bin/uvicorn kisaanmadad.api:app --host 0.0.0.0 --port 8000
```

Check that it is running: <http://localhost:8000/health> should show `data_as_of` with the latest AMIS date, and <http://localhost:8000/docs> lists every route. To run the tests: `.venv/bin/python -m pytest tests`. The integration tests fail when the data is more than 14 days old; repeat step 2 to refresh it.

### 4. Run the Android app

**In Android Studio:** open the `frontend/` folder, let Gradle sync, start an emulator and press Run.

**From the command line:**

```sh
cd frontend
sh ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The emulator reaches your computer's server at `http://10.0.2.2:8000/api/v1/`, the default. For a physical phone on the same Wi-Fi, build with your computer's local IP address:

```sh
sh ./gradlew assembleDebug -Pkisaanmadad.apiBaseUrl=http://192.168.1.20:8000/api/v1/
```

**For a live demo, use the `demo` build.** Debug builds run Jetpack Compose several times slower, which can make screens stutter or show "isn't responding" on a busy emulator. The `demo` build is optimised like a release build but can still reach a local HTTP server:

```sh
sh ./gradlew assembleDemo
adb install -r app/build/outputs/apk/demo/app-demo.apk
```

Give the emulator at least 4 GB of RAM (Device Manager → Edit → Advanced → RAM).

### 5. Sign in for the first time

1. Enter any email address in the app and request a code.
2. Copy the 6-digit code from the server log (see step 1, `KISAANMADAD_SMTP_HOST`).
3. Complete your profile: name, designation and district.

**Demo mode (no email code).** Add `KISAANMADAD_DEMO_MODE=true` to `.env` and restart the server. The sign-in screen then shows **Continue in demo mode**, which signs in to one demo account (`KISAANMADAD_DEMO_EMAIL`, default `demo@kisaanmadad.app`) with a filled-in profile. Signing out returns to the onboarding screens, so the whole first-launch flow can be shown again. Never enable demo mode on a server with real users.

### Troubleshooting

| Problem | Fix |
| --- | --- |
| Server stops with "Price history not found" | Run step 2. |
| Everyone is signed out after a restart | Set `KISAANMADAD_JWT_SECRET` in `.env`. |
| The app says it is offline or can't connect | Check the server is running on port 8000. On a physical phone, build with your computer's IP address (step 4). |
| Screens freeze or show "isn't responding" | Use the `demo` build and give the emulator 4 GB of RAM (step 4). |
| The sign-in code never arrives | Leave `KISAANMADAD_SMTP_HOST` empty and read the code from the server log. |

## Project details

## Data work

The data pipeline collects daily mandi prices from AMIS Punjab for wheat, cotton and rice, plus tomato and onion. The vegetables move 15–30% a month, so they test the forecasting models properly; fresh potato is archived but not modelled. It preserves annual source exports under `data/raw/amis/`, then writes a normalized sparse CSV and quality sidecars under `data/processed/`. Explicit `NA` prices are recorded separately and omitted from model-ready observations. Data files are excluded from git. The archive used for the final evaluation covers 2010-01-01 through 2026-12-10. If a year is fetched again, the cleaner uses the newest snapshot for that scope and year.

See [`docs/data-sources.md`](docs/data-sources.md) for source status, limitations, and schema.

### Fetch

Python 3.11+ is recommended. Install dependencies with `python -m pip install -r requirements.txt`, then run:

```sh
python scripts/fetch_amis_history.py --start-year 2010 --end-year 2026                      # grains
python scripts/fetch_amis_history.py --scope vegetables --start-year 2010 --end-year 2026   # tomato, onion, potato
python scripts/clean_amis_history.py
```

The fetcher uses AMIS's public report viewer; no API key is needed. Do not commit downloaded source data.

### Data cleaning

`scripts/clean_amis_history.py` deduplicates the exports and runs `kisaanmadad/sanitize.py`. That step repairs provable entry slips (extra or missing zeros, prices entered per 40 kg) and excludes prices that cannot be explained (with much wider tolerances for perishables, whose real moves are large), keeping the published value and a reason for every change. Gaps are never interpolated. See [`docs/data-sources.md`](docs/data-sources.md#sanitization).

### Weather

`scripts/fetch_nasa_power.py` pulls daily NASA POWER weather for the app's district centroids and corrects a POWER precipitation unit bug. The API refreshes the last 60 days at startup. Weather and the FAO-56 water balance are tested as forecast inputs and shown in the app as growing-belt conditions against the 1991–2009 normal. See [`docs/data-sources.md`](docs/data-sources.md#weather-nasa-power).

### Mandi locations

AMIS gives no coordinates, so `scripts/geocode_mandis.py` looks up each market once with OpenStreetMap Nominatim. Lookups are restricted to Punjab settlements, and the script applies spelling fixes for AMIS names (e.g. DGKHAN → Dera Ghazi Khan). Results go to the committed `reference/mandi_locations.csv`, which records the matched OSM place for each row so it can be reviewed. The app uses these for nearest-mandi advice and straight-line distances from the user's district.

### Price model

`scripts/train_forecaster.py` trains a pooled CNN-LSTM quantile model for the **next AMIS report**:
- **Per crop:** it chooses between CNN-LSTM and last-observation persistence on 2025 data, and calibrates 80% intervals there.
- **Accuracy:** it publishes accuracy measured on Jan–Oct 2026, which no training or selection step saw.
- **Serving:** it refits on everything for the served model.

`scripts/train_outlook.py` trains the **1, 3, 6 and 12-month outlook**. It backtests persistence, the seasonal norm, gradient-boosted and CNN-LSTM quantile models (with and without NASA POWER climate and FAO-56 water-balance inputs) year by year over 2019–2025. A model is served only where it reliably beats the baselines; elsewhere the seasonal norm or persistence is served, with an 80% range calibrated on the backtest.

See [`docs/modeling.md`](docs/modeling.md) for the design and results, and [`docs/serving.md`](docs/serving.md) for release steps.

```sh
python scripts/clean_amis_history.py
python scripts/fetch_nasa_power.py               # NASA POWER weather for the crop belts (1991-today)
python scripts/train_forecaster.py
python scripts/train_outlook.py                 # 1/3/6/12-month outlook backtest and serving bundle
python scripts/benchmark_statistical_models.py   # optional long-horizon ARIMA/Prophet comparison
python -m pytest tests
```

### Run the API

From the repository root:

```sh
python3 -m venv .venv --system-site-packages   # reuses an existing torch install
.venv/bin/pip install -r requirements.txt
cp .env.example .env                           # set KISAANMADAD_JWT_SECRET; SMTP is optional
.venv/bin/uvicorn kisaanmadad.api:app --host 0.0.0.0 --port 8000
```

The service loads the model and clean CSV once at startup, then precomputes 30-day forecast paths in the background. Routes live under `/api/v1` (see `frontend/BACKEND_API.md`); interactive docs are at `/docs`.

- **Auth:** email OTP (`POST /api/v1/auth/otp/request`, `/auth/otp/verify`), JWT access tokens, and rotating refresh tokens. Without `KISAANMADAD_SMTP_HOST`, OTP codes are printed in the server log instead of emailed. Users and tokens are stored in SQLite (`kisaanmadad.db`) unless `KISAANMADAD_DATABASE_URL` points elsewhere.
- **Prices:** `GET /api/v1/prices/history` (1-month, 6-month and 1-year AMIS history with a trailing-average trend), `/forecasts` (validated next-report forecast), `/forecasts/compare`, `/prices/latest`, `/models/forecast` and `/reference/mandis`. Likely entry errors are flagged, not removed. Forecasts are offered only where the model's input reports are recent. See `frontend/BACKEND_API.md` §6 for the rules.
- The original `GET /v1/markets/{market_slug}/commodities/{commodity_slug}/forecast` route is unchanged.

- **Daily data refresh:** while running, the service re-downloads the current year from AMIS every 24 hours (and at start-up if the data are more than a day old), re-cleans, reloads and evaluates price alerts (`kisaanmadad/refresh.py`). Set `KISAANMADAD_AUTO_REFRESH=false` to disable it or `KISAANMADAD_REFRESH_HOURS` to change the interval. `/health` reports `data_as_of`.
- **Alerts, notifications, expenses, climate:** `/alerts/rules`, `/notifications`, `/finance/expenses` and `/reference/district-climate` (`kisaanmadad/planning.py`; see `frontend/BACKEND_API.md` §7–8).
- **HTTPS:** pass `--ssl-keyfile` and `--ssl-certfile` to uvicorn.

Set `KISAANMADAD_MODEL_PATH` or `KISAANMADAD_HISTORY_CSV` to use different artifact/data locations. The full AMIS history is intentionally excluded from git; for production, connect these routes to the backend price store or mount a clean CSV.
