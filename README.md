# KisaanMadad

Mobile decision-support platform for small-scale farmers in Punjab, Pakistan. This is the development repository; the FYP report remains in `../Deliverable 2`.

## Data work

The first data pipeline targets daily mandi prices from AMIS Punjab for wheat, cotton, and rice in Punjab. It preserves annual source exports under `data/raw/amis/`, then writes a normalized sparse CSV and quality sidecars under `data/processed/`. Explicit `NA` prices are recorded separately and omitted from model-ready observations. Data files are excluded from git. The current archive covers 2010-01-01 through 2026-10-22. If a year is fetched again, the cleaner uses the newest annual snapshot for that year.

See [`docs/data-sources.md`](docs/data-sources.md) for source status, limitations, and schema.

### Fetch

Python 3.11+ is recommended. Install dependencies with `python -m pip install -r requirements.txt`, then run:

```sh
python scripts/fetch_amis_history.py --start-year 2010 --end-year 2026
python scripts/clean_amis_history.py
```

The fetcher uses AMIS's public report viewer; no API key is needed. Do not commit downloaded source data.

### Price model

The app policy uses a quantile CNN-LSTM for wheat and cotton when it beats persistence in the 2025 holdout, and last-observation persistence for rice and sparse series. The pooled HistGradientBoosting model remains a comparison candidate. Training excludes rows already flagged for data review. Models are trained centrally; the app queries the backend for forecasts.

```sh
python scripts/benchmark_cnn_lstm.py
python scripts/benchmark_statistical_models.py
python scripts/train_price_model.py
```

The model artifacts and 2025 evaluation reports are written under `artifacts/`. Run the CNN-LSTM benchmark first; the final training script reads its evaluation to set the crop-specific policy. Predictions target the next reported observation, not a calendar-day or multi-day price path. See [`docs/modeling.md`](docs/modeling.md) and [`docs/serving.md`](docs/serving.md) for evaluation, backend integration, and app behavior.

### Run the forecast API

Install the requirements, then start the service from the repository root:

```sh
python -m pip install -r requirements.txt
uvicorn kisaanmadad.api:app --host 0.0.0.0 --port 8000
```

The service loads the model and clean CSV once at startup. Set `KISAANMADAD_MODEL_PATH` or `KISAANMADAD_HISTORY_CSV` to use different artifact/data locations. The full AMIS history is intentionally excluded from git; for production, connect this route to the backend price store or mount a clean CSV. API docs are available at `/docs` when running.
