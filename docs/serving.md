# Backend and app integration

## Deployment

Train centrally with `scripts/train_forecaster.py` (next report) and `scripts/train_outlook.py` (1–12 months), and deploy their versioned artifacts with the backend. The service loads them once at startup and never retrains per request. Each phone only has a partial cache, so central training keeps forecasts consistent across users and lets the team validate and roll back model versions.

Keep these files together in each model release:

- `artifacts/price_forecaster.joblib`: per-crop policy, interval calibration, movement calibration, test coverage, training-data hash
- `artifacts/cnn_lstm_forecaster.pt`: weights; `load_bundle` refuses a checkpoint whose hash does not match the bundle
- `artifacts/forecast_evaluation.json`: design, validation and test metrics shown on the Model insights screen
- `artifacts/outlook.joblib`: long-range served method per crop and horizon, seasonal-norm tables, CQR margins, training-data hash
- `artifacts/outlook_evaluation.json`: the 2019–2025 year-by-year backtest shown with each long-range horizon
- `artifacts/outlook_cnn_lstm_*.pt`: only when a long-range CNN-LSTM is served
- `data/processed/nasa_power_daily.csv`: weather history for the climate context and features; the API refreshes the last 60 days at startup

## API

Start from the repository root with `uvicorn kisaanmadad.api:app --host 0.0.0.0 --port 8000`. Routes are under `/api/v1` and documented in `frontend/BACKEND_API.md` §6. In short:

- `GET /prices/history`: sanitized AMIS reports for 1 month, 6 months or 1 year, with a trailing-average trend and a summary. Repaired reports carry the published value and the reason. Excluded reports are returned flagged and never enter statistics.
- `GET /forecasts`: the next-report forecast, with its 80% interval, movement statement, test-period accuracy and warnings (stale data, unconfirmed jump in the latest report).
- `GET /outlook`: 1, 3, 6 and 12-month p10/p50/p90 prices, the method each horizon serves, its backtest error, and the crop-belt climate and water-balance state.
- `GET /insights`: the summary sentence, KPIs and advice cards, built from per-mandi facts with fixed templates.
- `GET /forecasts/compare`, `GET /prices/latest`, `GET /models/forecast`, `GET /reference/mandis`.

Forecasts are offered only when the mandi's last 21 reports span at most 120 days. The model reads 21 reports, and older ones would make it forecast from stale prices. Other mandis are history-only.

The CSV-backed store is a development adapter. When the database is ready, replace the one-time CSV load in `kisaanmadad/prices.py` with queries, and keep `forecast_next_observation` as the inference boundary.

## Refresh and release

1. `python scripts/fetch_amis_history.py --start-year <year> --end-year <year>` to pull new AMIS exports. Raw exports are kept unchanged under `data/raw/amis/`.
2. `python scripts/clean_amis_history.py` to sanitize. Review `*_sanitization_report.json` and `*_corrections.csv` for unusual counts.
3. `python scripts/fetch_nasa_power.py`, `python scripts/train_forecaster.py` and `python scripts/train_outlook.py`, then `python -m pytest tests`.
4. Before releasing, compare `forecast_evaluation.json` with the previous release: test coverage near 80%, and CNN-LSTM still beating persistence where it is selected. Do the same for `outlook_evaluation.json`: any served model must still pass the bootstrap rule.
