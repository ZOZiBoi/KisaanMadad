# Mandi price forecasting

## Current data and model

The cleaned AMIS Punjab dataset covers **2010-01-01 through 2026-10-22** with **546,159 priced observations**, **123 markets**, and **11 AMIS commodity labels** covering wheat, seed cotton, and rice/paddy. The 2026 archive is partial. The price model uses the clean rows and excludes 125 records flagged for review.

The trained neural candidate is a pooled CNN-LSTM quantile model. It uses the preceding 20 reported prices and report gaps, calendar season, and market/commodity/crop embeddings to estimate p10, p50, and p90 for the next reported price. A pooled `HistGradientBoostingRegressor` trained on log price changes is also retained as a comparison candidate. AMIS reporting gaps mean these models forecast the next **reported** observation, not a guaranteed next-calendar-day price.

## Validation and serving policy

The model is evaluated walk-forward on the held-out 2025 observations. Earlier actual 2025 reports are allowed as history for later predictions, but each target row is withheld from its prediction. A last-observation persistence baseline is evaluated on the same rows.

The 2025 CNN-LSTM holdout uses 31,709 rows with 20 prior observations; the persistence baseline is scored on those same rows. Its overall MAE is **PKR 1.85/kg** versus **PKR 1.84/kg** for persistence, and WAPE is **0.922%** versus **0.918%**. Per-crop, CNN-LSTM improves both MAE and WAPE for cotton (1,463 rows) and wheat (6,513 rows), but not rice (23,733 rows). Its p10–p90 interval coverage is 83.3% for cotton, 81.0% for wheat, and 89.5% for rice. The deployed policy therefore selects CNN-LSTM for cotton and wheat, and persistence for rice. Sparse series fall back to persistence.

The generated serving policy uses a learned model only where both MAE and WAPE beat persistence on the same crop-specific validation rows. CNN-LSTM quantiles provide an 80% prediction interval for cotton and wheat. Persistence forecasts use a held-out absolute-error interval calibrated to 90%, which avoids falsely narrow ranges on stable but occasionally changing rice prices. Per-crop coverage and widths are written to `artifacts/evaluation_2025.json` and `artifacts/cnn_lstm_evaluation_2025.json`.

Run the training and evaluation in this order:

```sh
python scripts/benchmark_cnn_lstm.py
python scripts/benchmark_statistical_models.py
python scripts/train_price_model.py
```

The resulting `artifacts/price_forecaster.joblib` and `artifacts/cnn_lstm_forecaster.pt` are backend artifacts. Load them once at backend startup, then call `kisaanmadad.forecasting.forecast_next_observation()` with the requested market and commodity's clean history from the backend database. The helper returns a point estimate, a calibrated prediction interval, selected method, model version, last observed price/date, and a stale-data flag. The API should expose the horizon as `next_reported_observation` and should not invent a forecast date.

## Training location

Train centrally in a controlled backend or offline training job, then publish a versioned artifact. Do not train the global price model on each phone: each device has only partial market history, model versions would diverge, and a phone cannot validate against the full AMIS archive. The app can call the backend for forecasts and cache the latest response for low-connectivity use. If a later model wins validation and offline inference is a hard requirement, convert that approved inference artifact for each mobile platform; keep training and evaluation centralized. Apple's Core ML supports on-device prediction and can update eligible models with personal data, but that capability does not make local training the right source of truth for a shared mandi-price forecast ([Core ML documentation](https://developer.apple.com/documentation/coreml/)).

## Known requirements still open

Prophet and ARIMA results are in `artifacts/statistical_benchmarks_2025.json`. They use the highest-volume market/commodity series in each crop and a fixed-origin 365-day forecast from the end of 2024, scored on AMIS report dates in 2025. This is a separate long-horizon benchmark and must not be compared directly with the CNN-LSTM next-observation scores. In the fixed-origin comparison Prophet's MAE was PKR 68.42/kg for cotton, PKR 65.80/kg for rice, and PKR 30.48/kg for wheat, substantially worse than persistence. ARIMA was close to persistence for point error (MAE PKR 14.70/kg cotton, 24.70/kg rice, and 10.85/kg wheat), while its 80% interval coverage varied from 16.9% for rice to 96.3% for cotton. These baselines are implemented, but a broader market-by-market study remains open.

The proposal's 30-day forecast requirement is not met by the current inference function. To meet it, define a calendar-day output contract (dates + p10/p50/p90 for each of the next 30 days), train and validate a direct multi-horizon model using only information available at each forecast origin, and compare it with persistence and seasonal baselines on the same 30-day holdouts. Keep unreported AMIS dates as missing labels rather than interpolating them into observed prices. Calibrate interval coverage by crop and horizon, then expose the full path through the API. Market-level interval calibration, a scheduled live data refresh job, and the proposal's anomaly/10% price-alert behavior also remain open.
