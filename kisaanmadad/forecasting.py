"""Feature construction and inference helpers for the pooled mandi model."""
from pathlib import Path
import hashlib

import joblib
import numpy as np
import pandas as pd

NUMERIC_FEATURES = [
    "log_lag_1", "lag_2_log_ratio", "lag_3_log_ratio", "lag_5_log_ratio", "lag_10_log_ratio",
    "mean_5_log_ratio", "mean_20_log_ratio", "std_5_relative", "days_since_last",
    "day_of_year_sin", "day_of_year_cos", "year_index",
]
CATEGORICAL_FEATURES = ["market_slug", "commodity_slug", "crop"]
FEATURES = NUMERIC_FEATURES + CATEGORICAL_FEATURES
SERIES_KEYS = ["market_slug", "commodity_slug"]


def prepare_observations(frame):
    """Standardize the cleaned CSV fields needed by the model."""
    data = frame.copy()
    data["date"] = pd.to_datetime(data["date"], errors="coerce")
    data["fqp_pkr_per_kg"] = pd.to_numeric(data["fqp_pkr_per_kg"], errors="coerce")
    data = data.dropna(subset=["date", "fqp_pkr_per_kg", *SERIES_KEYS, "crop"])
    data = data.loc[data["fqp_pkr_per_kg"] > 0].copy()
    if "needs_review" in data:
        review = data["needs_review"].astype(str).str.casefold().isin({"true", "1", "yes"})
        data = data.loc[~review].copy()
    data = data.sort_values([*SERIES_KEYS, "date"]).drop_duplicates([*SERIES_KEYS, "date"], keep="last")
    return data.reset_index(drop=True)


def make_features(frame):
    """Build leakage-safe lag features from each series' prior observations."""
    data = prepare_observations(frame)
    frames = []
    for _, group in data.groupby(SERIES_KEYS, sort=False, observed=True):
        group = group.sort_values("date").copy()
        price = group["fqp_pkr_per_kg"].astype(float)
        for lag in (1, 2, 3, 5, 10):
            group[f"lag_{lag}"] = price.shift(lag)
        group["mean_5"] = price.shift(1).rolling(5, min_periods=1).mean()
        group["mean_20"] = price.shift(1).rolling(20, min_periods=1).mean()
        group["std_5"] = price.shift(1).rolling(5, min_periods=2).std()
        previous_date = group["date"].shift(1)
        forecast_date = previous_date + pd.Timedelta(days=1)
        group["days_since_last"] = previous_date.diff().dt.days
        day = forecast_date.dt.dayofyear
        group["day_of_year_sin"] = np.sin(2 * np.pi * day / 365.25)
        group["day_of_year_cos"] = np.cos(2 * np.pi * day / 365.25)
        group["year_index"] = forecast_date.dt.year - 2018
        anchor = price.shift(1)
        group["log_lag_1"] = np.log(anchor)
        for lag in (2, 3, 5, 10):
            group[f"lag_{lag}_log_ratio"] = np.log(price.shift(lag) / anchor)
        group["mean_5_log_ratio"] = np.log(group["mean_5"] / anchor)
        group["mean_20_log_ratio"] = np.log(group["mean_20"] / anchor)
        group["std_5_relative"] = group["std_5"] / anchor
        group["target_log_change"] = np.log(price / anchor)
        group["naive_price"] = group["lag_1"]
        frames.append(group)
    return pd.concat(frames, ignore_index=True) if frames else pd.DataFrame()


def categorical_schema(frame):
    return {column: sorted(frame[column].dropna().astype(str).unique().tolist()) for column in CATEGORICAL_FEATURES}


def apply_categories(features, schema):
    features = features.copy()
    for column in CATEGORICAL_FEATURES:
        categories = schema[column]
        value = features[column].astype(str)
        value = value.where(value.isin(categories), "__unknown__")
        if "__unknown__" not in categories:
            categories = [*categories, "__unknown__"]
        features[column] = pd.Categorical(value, categories=categories)
    return features


def load_bundle(path):
    path = Path(path)
    bundle = joblib.load(path)
    checkpoint_path = path.with_name("cnn_lstm_forecaster.pt")
    if checkpoint_path.exists():
        import torch
        from .cnn_lstm import CNNLSTMQuantile

        expected_hash = bundle.get("cnn_lstm_checkpoint_sha256")
        actual_hash = hashlib.sha256(checkpoint_path.read_bytes()).hexdigest()
        if expected_hash and actual_hash != expected_hash:
            raise ValueError("CNN-LSTM checkpoint does not match the model bundle")
        checkpoint = torch.load(checkpoint_path, map_location="cpu", weights_only=True)
        model = CNNLSTMQuantile(*checkpoint["sizes"])
        model.load_state_dict(checkpoint["state_dict"])
        model.eval()
        bundle["cnn_lstm"] = {"model": model, "schema": checkpoint["schema"]}
    return bundle


def _predict_cnn_lstm(bundle, selected):
    import torch

    package = bundle.get("cnn_lstm")
    if package is None:
        raise ValueError("CNN-LSTM checkpoint is missing; rerun scripts/benchmark_cnn_lstm.py")
    selected = selected.sort_values("date")
    if len(selected) < 21:
        raise ValueError("CNN-LSTM requires at least 21 usable observations; use the persistence fallback")
    schema = package["schema"]
    last = selected.iloc[-1]
    values = [str(last["market_slug"]), str(last["commodity_slug"]), str(last["crop"])]
    schema_keys = ["market_slug", "commodity_slug", "crop"]
    codes = []
    for key, value in zip(schema_keys, values):
        if value not in schema[key]:
            raise ValueError(f"CNN-LSTM has no trained embedding for {key}={value}")
        codes.append(schema[key].index(value))
    prices = selected["fqp_pkr_per_kg"].astype(float).to_numpy()
    dates = pd.to_datetime(selected["date"]).to_numpy(dtype="datetime64[D]")
    recent_prices = prices[-20:]
    relative = np.log(recent_prices / recent_prices[-1])
    recent_dates = dates[-21:]
    gaps = np.diff(recent_dates).astype("timedelta64[D]").astype(np.float32)
    if len(gaps) < 20:
        gaps = np.r_[0.0, gaps]
    normalized_gaps = np.log1p(np.clip(gaps, 0, 365)) / np.log1p(365.0)
    sequence = np.stack((relative, normalized_gaps), axis=1).astype(np.float32)[None, :, :]
    forecast_date = pd.Timestamp(last["date"]) + pd.Timedelta(days=1)
    day = forecast_date.day_of_year
    season = np.asarray([[
        np.sin(2 * np.pi * day / 365.25),
        np.cos(2 * np.pi * day / 365.25),
    ]], dtype=np.float32)
    model = package["model"]
    with torch.inference_mode():
        output = model(
            torch.from_numpy(sequence),
            torch.tensor([codes[0]], dtype=torch.long),
            torch.tensor([codes[1]], dtype=torch.long),
            torch.tensor([codes[2]], dtype=torch.long),
            torch.from_numpy(season),
        ).numpy()[0]
    return {
        "lower": float(prices[-1] * np.exp(output[0])),
        "point": float(prices[-1] * np.exp(output[1])),
        "upper": float(prices[-1] * np.exp(output[2])),
    }


def predict_next_observation(bundle, history, market_slug, commodity_slug):
    """Predict the next reported price using the latest available series history."""
    data = prepare_observations(history)
    selected = data.loc[
        data["market_slug"].astype(str).eq(str(market_slug))
        & data["commodity_slug"].astype(str).eq(str(commodity_slug))
    ].copy()
    if selected.empty:
        raise ValueError("No history found for the requested market and commodity")
    selected = selected.sort_values("date")
    last = selected.iloc[-1]
    last_date = pd.Timestamp(last["date"])
    forecast_date = last_date + pd.Timedelta(days=1)
    prices = selected["fqp_pkr_per_kg"].astype(float).to_numpy()
    doy = forecast_date.dayofyear
    row = pd.DataFrame([{
        "log_lag_1": float(np.log(prices[-1])),
        "lag_2_log_ratio": float(np.log(prices[-2] / prices[-1])) if len(prices) >= 2 else np.nan,
        "lag_3_log_ratio": float(np.log(prices[-3] / prices[-1])) if len(prices) >= 3 else np.nan,
        "lag_5_log_ratio": float(np.log(prices[-5] / prices[-1])) if len(prices) >= 5 else np.nan,
        "lag_10_log_ratio": float(np.log(prices[-10] / prices[-1])) if len(prices) >= 10 else np.nan,
        "mean_5_log_ratio": float(np.log(np.mean(prices[-5:]) / prices[-1])),
        "mean_20_log_ratio": float(np.log(np.mean(prices[-20:]) / prices[-1])),
        "std_5_relative": float(np.std(prices[-5:], ddof=1) / prices[-1]) if len(prices[-5:]) >= 2 else np.nan,
        "days_since_last": float((last_date - pd.Timestamp(selected.iloc[-2]["date"])).days) if len(selected) >= 2 else np.nan,
        "day_of_year_sin": np.sin(2 * np.pi * doy / 365.25),
        "day_of_year_cos": np.cos(2 * np.pi * doy / 365.25),
        "year_index": forecast_date.year - 2018,
        "market_slug": market_slug,
        "commodity_slug": commodity_slug,
        "crop": last["crop"],
    }])
    x = apply_categories(row[FEATURES], bundle["category_schema"])
    prediction = float(np.exp(np.log(prices[-1]) + bundle["model"].predict(x)[0]))
    return {
        "market_slug": str(market_slug),
        "commodity_slug": str(commodity_slug),
        "forecast_date": None,
        "predicted_price_pkr_per_kg": prediction,
        "predicted_price_pkr_per_100kg": prediction * 100,
        "last_observation_date": last_date.date().isoformat(),
        "last_observation_price_pkr_per_kg": float(last["fqp_pkr_per_kg"]),
        "forecast_type": "next_reported_market_observation",
    }


def forecast_next_observation(bundle, history, market_slug, commodity_slug):
    """Return the validated per-crop point forecast and a calibrated 80% interval.

    The caller should pass the requested series' complete clean history from its
    own database. This keeps data access and endpoint policy in the backend.
    """
    data = prepare_observations(history)
    selected = data.loc[
        data["market_slug"].astype(str).eq(str(market_slug))
        & data["commodity_slug"].astype(str).eq(str(commodity_slug))
    ].sort_values("date")
    if selected.empty:
        raise ValueError("No usable history found for the requested market and commodity")
    crop = str(selected.iloc[-1]["crop"])
    last = selected.iloc[-1]
    method = bundle.get("forecast_policy", {}).get(crop, "last_observation")
    cnn_interval = None
    if method == "cnn_lstm":
        try:
            cnn_interval = _predict_cnn_lstm(bundle, selected)
            point = cnn_interval["point"]
        except ValueError:
            method = "last_observation_fallback"
            point = float(last["fqp_pkr_per_kg"])
    elif method == "gradient_boosting":
        candidate = predict_next_observation(bundle, selected, market_slug, commodity_slug)
        point = candidate["predicted_price_pkr_per_kg"]
    else:
        point = float(last["fqp_pkr_per_kg"])
    if cnn_interval is not None:
        lower, upper = max(0.0, cnn_interval["lower"]), max(point, cnn_interval["upper"])
        confidence_level = 0.80
        calibration_coverage = bundle.get("cnn_lstm_validation_coverage", {}).get(crop)
        calibration_year = 2025
    else:
        calibration_group = "residual_intervals" if method == "gradient_boosting" else "baseline_residual_intervals"
        calibration = bundle.get(calibration_group, {}).get(crop) or bundle.get(calibration_group, {}).get("__overall__")
        if calibration is None:
            raise ValueError("Model bundle has no held-out residual calibration interval")
        half_width = float(calibration["absolute_residual_quantile_pkr_per_kg"])
        lower = max(0.0, point - half_width)
        upper = point + half_width
        confidence_level = calibration["confidence_level"]
        calibration_coverage = calibration["empirical_coverage"]
        calibration_year = calibration["validation_year"]
    data_age_days = max(0, (pd.Timestamp.now(tz="UTC").date() - pd.Timestamp(last["date"]).date()).days)
    return {
        "market_slug": str(market_slug),
        "commodity_slug": str(commodity_slug),
        "crop": crop,
        "horizon": "next_reported_observation",
        "forecast_date": None,
        "point_estimate_pkr_per_kg": point,
        "prediction_interval": {
            "confidence_level": confidence_level,
            "lower_pkr_per_kg": lower,
            "upper_pkr_per_kg": upper,
            "calibration_year": calibration_year,
            "calibration_coverage": calibration_coverage,
        },
        "selected_method": method,
        "last_observation": {
            "date": pd.Timestamp(last["date"]).date().isoformat(),
            "price_pkr_per_kg": float(last["fqp_pkr_per_kg"]),
            "age_days": data_age_days,
            "is_stale": data_age_days > 45,
        },
        "model_version": (
            "cnn_lstm_quantile_v1" if method == "cnn_lstm"
            else bundle.get("model_name", "hist_gradient_boosting_v1") if method == "gradient_boosting"
            else "last_observation_baseline_v1"
        ),
        "source": "AMIS Punjab",
        "trained_through": bundle.get("training_range", {}).get("end"),
    }
