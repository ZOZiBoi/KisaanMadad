# Backend and app integration

## Recommended deployment

Train the shared price model in a controlled backend/CI job, then deploy its versioned artifacts with the backend. Load them once when the service starts; do not retrain for each request. The training inputs are AMIS market histories across Punjab, while each phone only has a partial cache. Central training keeps forecasts consistent across users and lets the team validate and roll back model versions.

On each forecast request, the backend should query its own price store for the requested market and commodity and call the shared forecasting helper:

```python
from kisaanmadad.forecasting import forecast_next_observation, load_bundle

bundle = load_bundle("artifacts/price_forecaster.joblib")  # startup only

def make_forecast(history_rows, market_slug, commodity_slug):
    return forecast_next_observation(
        bundle,
        history_rows,
        market_slug=market_slug,
        commodity_slug=commodity_slug,
    )
```

`history_rows` must contain `date`, `market_slug`, `commodity_slug`, `crop`, `fqp_pkr_per_kg`, and optionally `needs_review`. Pass the clean observations for the selected series, not data from a different market or commodity. The app should receive the response from the backend; it should not upload a full series on each request.

## Forecast API

This repository exposes the forecast helper through FastAPI. Start it from the repository root with `uvicorn kisaanmadad.api:app --host 0.0.0.0 --port 8000`. The service loads its model and clean AMIS history once at startup. Configure paths with `KISAANMADAD_MODEL_PATH` and `KISAANMADAD_HISTORY_CSV`; the default CSV is git-ignored and must be downloaded or mounted in deployment.

The route is:

```text
GET /v1/markets/{market_slug}/commodities/{commodity_slug}/forecast
```

Return the helper result, which includes:

- `horizon`: `next_reported_observation` (AMIS may not publish on every calendar day)
- `point_estimate_pkr_per_kg` and a method-specific prediction interval
- `selected_method`, `model_version`, and `trained_through`
- `last_observation` date, price, age, and a stale flag
- `source`: `AMIS Punjab`

There is also a `GET /health` readiness route and interactive OpenAPI documentation at `/docs`. The current CSV-backed history provider is a development adapter; when the app backend's database is ready, replace the one-time CSV load and route filter with a database query for the requested series while keeping `forecast_next_observation` as the inference boundary.

Keep the stale flag in the API response and show the last update time in the UI. For stale observations, the backend should avoid describing the result as a current market quote. The app can cache a previously returned result for low-connectivity use; the displayed result should retain its source date.

## Model policy

The validated CNN-LSTM quantile model is selected for wheat and cotton when the series has at least 21 clean observations. Its 2025 holdout p10/p50/p90 predictions achieved 80% interval coverage of 81.0% for wheat and 83.3% for cotton. Rice uses last-observation persistence because CNN-LSTM did not beat it on both MAE and WAPE. Sparse or unseen series also fall back to persistence with a historical 90% absolute-residual interval. These are pooled crop-level results, so log live errors by crop and market before expanding the learned policy.

## Refresh and release

Run AMIS collection and cleaning on a scheduled backend/CI job when the source archive is refreshed. Re-run the CNN-LSTM validation, statistical benchmarks, and policy training before releasing a new artifact set. Keep these files versioned together in each model release:

- `artifacts/price_forecaster.joblib`
- `artifacts/cnn_lstm_forecaster.pt`
- `artifacts/evaluation_2025.json`
- `artifacts/cnn_lstm_evaluation_2025.json`
- `artifacts/statistical_benchmarks_2025.json`

Raw source exports and full cleaned CSVs are intentionally git-ignored; the backend's production data store must supply the history used for predictions. The model artifacts are small and must be included in the backend release image or artifact store.
