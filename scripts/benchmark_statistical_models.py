#!/usr/bin/env python3
"""Compare Prophet and ARIMA with persistence on representative AMIS series."""
import json
import hashlib
from pathlib import Path

import numpy as np
import pandas as pd
from prophet import Prophet
from sklearn.metrics import mean_absolute_error, mean_squared_error
from statsmodels.tsa.arima.model import ARIMA

ROOT = Path(__file__).resolve().parents[1]
DATA_PATH = ROOT / "data/processed/mandi_prices_2010_2026.csv"
ARTIFACT_DIR = ROOT / "artifacts"
VALIDATION_YEAR = 2025


def score(actual, predicted):
    actual = np.asarray(actual, dtype=float)
    predicted = np.asarray(predicted, dtype=float)
    return {
        "observations": int(len(actual)),
        "mae_pkr_per_kg": float(mean_absolute_error(actual, predicted)),
        "rmse_pkr_per_kg": float(np.sqrt(mean_squared_error(actual, predicted))),
        "wape_percent": float(np.abs(actual - predicted).sum() / np.abs(actual).sum() * 100),
    }


def main():
    frame = pd.read_csv(DATA_PATH, low_memory=False)
    frame["date"] = pd.to_datetime(frame["date"])
    frame["fqp_pkr_per_kg"] = pd.to_numeric(frame["fqp_pkr_per_kg"], errors="coerce")
    frame = frame.dropna(subset=["date", "fqp_pkr_per_kg"])
    if "needs_review" in frame:
        flagged = frame["needs_review"].astype(str).str.casefold().isin({"true", "1", "yes"})
        frame = frame.loc[~flagged].copy()
    train_end = pd.Timestamp(f"{VALIDATION_YEAR}-01-01")
    validation_end = pd.Timestamp(f"{VALIDATION_YEAR + 1}-01-01")
    train = frame.loc[frame.date < train_end]
    counts = train.groupby(["crop", "market_slug", "commodity_slug"]).size().sort_values(ascending=False)
    selected = []
    for crop in sorted(train.crop.unique()):
        crop_series = counts.loc[counts.index.get_level_values("crop") == crop]
        if len(crop_series):
            selected.append((crop, *crop_series.index[0][1:]))
    report = {
        "validation_year": VALIDATION_YEAR,
        "training_data": str(DATA_PATH.relative_to(ROOT)),
        "training_data_sha256": hashlib.sha256(DATA_PATH.read_bytes()).hexdigest(),
        "design": "fixed_origin_365_day_forecast_from_2024-12-31; scores use AMIS-reported validation dates in 2025",
        "selection": "highest-observation-count market/commodity series per crop using pre-validation data",
        "series": {},
    }
    for crop, market, commodity in selected:
        group = frame.loc[
            frame.crop.eq(crop) & frame.market_slug.eq(market) & frame.commodity_slug.eq(commodity)
        ].sort_values("date")
        historical = group.loc[group.date < train_end].drop_duplicates("date", keep="last")
        actual_rows = group.loc[(group.date >= train_end) & (group.date < validation_end)].drop_duplicates("date", keep="last")
        if len(historical) < 365 or actual_rows.empty:
            continue
        daily = historical.set_index("date")["fqp_pkr_per_kg"].resample("D").last().ffill()
        future_dates = pd.date_range(train_end, validation_end - pd.Timedelta(days=1), freq="D")
        baseline = np.full(len(actual_rows), float(daily.iloc[-1]))
        actual = actual_rows.fqp_pkr_per_kg.to_numpy(float)
        date_index = actual_rows.date

        pframe = pd.DataFrame({"ds": daily.index, "y": daily.to_numpy(float)})
        prophet = Prophet(yearly_seasonality=True, weekly_seasonality=True, daily_seasonality=False, interval_width=0.80)
        prophet.fit(pframe)
        prophet_future = prophet.predict(pd.DataFrame({"ds": future_dates}))
        prophet_future = prophet_future.set_index("ds").loc[date_index]

        arima = ARIMA(daily.to_numpy(float), order=(1, 1, 1), enforce_stationarity=False, enforce_invertibility=False).fit()
        arima_forecast = arima.get_forecast(steps=len(future_dates))
        arima_frame = pd.DataFrame({"date": future_dates, "yhat": arima_forecast.predicted_mean})
        arima_frame = arima_frame.set_index("date").loc[date_index]
        arima_intervals = arima_forecast.conf_int(alpha=0.20)
        arima_interval_frame = pd.DataFrame({"date": future_dates, "lower": arima_intervals[:, 0], "upper": arima_intervals[:, 1]}).set_index("date").loc[date_index]

        report["series"][f"{crop}:{market}:{commodity}"] = {
            "train_observations": int(len(historical)),
            "validation_observations": int(len(actual_rows)),
            "last_train_date": historical.date.max().date().isoformat(),
            "last_train_price_pkr_per_kg": float(daily.iloc[-1]),
            "persistence": score(actual, baseline),
            "prophet": score(actual, prophet_future.yhat.to_numpy(float)),
            "prophet_interval_coverage_80": float(np.mean(
                (actual >= prophet_future.yhat_lower.to_numpy(float))
                & (actual <= prophet_future.yhat_upper.to_numpy(float))
            )),
            "arima_1_1_1": score(actual, arima_frame.yhat.to_numpy(float)),
            "arima_interval_coverage_80": float(np.mean(
                (actual >= arima_interval_frame.lower.to_numpy(float))
                & (actual <= arima_interval_frame.upper.to_numpy(float))
            )),
        }
        print(f"Compared {crop} {market} {commodity}: {len(actual_rows)} validation observations", flush=True)
    ARTIFACT_DIR.mkdir(parents=True, exist_ok=True)
    output = ARTIFACT_DIR / f"statistical_benchmarks_{VALIDATION_YEAR}.json"
    output.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(output)
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
