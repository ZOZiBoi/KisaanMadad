"""Inference helpers for the next-report mandi price forecaster (trained by scripts/train_forecaster.py)."""
from pathlib import Path
import hashlib

import joblib
import numpy as np
import pandas as pd

SERIES_KEYS = ["market_slug", "commodity_slug"]


def prepare_observations(frame):
    """Standardize the cleaned CSV fields needed by the model and drop rows held for review."""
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


def load_bundle(path):
    """Load the serving policy and its CNN-LSTM checkpoints, verifying they were trained together."""
    path = Path(path)
    bundle = joblib.load(path)
    bundle["cnn_lstm_models"] = {}
    checkpoints = bundle.get("cnn_lstm_checkpoints", {})
    if checkpoints:
        import torch
        from .cnn_lstm import CNNLSTMQuantile

        for variant, meta in checkpoints.items():
            checkpoint_path = path.with_name(meta["file"])
            if hashlib.sha256(checkpoint_path.read_bytes()).hexdigest() != meta["sha256"]:
                raise ValueError(f"CNN-LSTM checkpoint {checkpoint_path.name} does not match the model bundle")
            checkpoint = torch.load(checkpoint_path, map_location="cpu", weights_only=True)
            model = CNNLSTMQuantile(
                *checkpoint["sizes"],
                sequence_channels=checkpoint["sequence_channels"],
                static_features=checkpoint["static_features"],
            )
            model.load_state_dict(checkpoint["state_dict"])
            model.eval()
            bundle["cnn_lstm_models"][variant] = {"model": model, "schema": checkpoint["schema"], "config": checkpoint["config"]}
    return bundle


def _cnn_lstm_codes(package, last):
    schema = package["schema"]
    codes = []
    for key in ("market_slug", "commodity_slug", "crop"):
        value = str(last[key])
        if value not in schema[key]:
            raise ValueError(f"CNN-LSTM has no trained embedding for {key}={value}")
        codes.append(schema[key].index(value))
    return codes


def _cnn_lstm_step(package, prices, dates, codes, cross_index=None, static=None):
    """Run one CNN-LSTM pass on a price/date series and return the raw p10/p50/p90 prices.

    `cross_index` (Punjab index at each report date) and `static` (cross-market and weather
    features for the latest report) are required by variants trained with them.
    """
    import torch

    recent_prices = prices[-20:]
    relative = np.log(recent_prices / recent_prices[-1])
    recent_dates = dates[-21:]
    gaps = np.diff(recent_dates).astype("timedelta64[D]").astype(np.float32)
    if len(gaps) < 20:
        gaps = np.r_[0.0, gaps]
    normalized_gaps = np.log1p(np.clip(gaps, 0, 365)) / np.log1p(365.0)
    channels = [relative, normalized_gaps]
    if package.get("config", {}).get("cross"):
        recent_index = np.asarray(cross_index[-20:], dtype=np.float32)
        channels.append(recent_index - recent_index[-1])
    sequence = np.stack(channels, axis=1).astype(np.float32)[None, :, :]
    forecast_date = pd.Timestamp(dates[-1]) + pd.Timedelta(days=1)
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
            None if static is None else torch.from_numpy(np.asarray(static, dtype=np.float32)[None, :]),
        ).numpy()[0]
    return {
        "lower": float(prices[-1] * np.exp(output[0])),
        "point": float(prices[-1] * np.exp(output[1])),
        "upper": float(prices[-1] * np.exp(output[2])),
    }


def _predict_cnn_lstm(package, selected, context):
    """Raw quantiles for the latest report of `selected`, building the variant's extra features."""
    from . import market_features, weather

    selected = selected.sort_values("date").reset_index(drop=True)
    if len(selected) < 21:
        raise ValueError("CNN-LSTM requires at least 21 usable observations; use the persistence fallback")
    config = package.get("config", {})
    last = selected.iloc[-1]
    codes = _cnn_lstm_codes(package, last)
    prices = selected["fqp_pkr_per_kg"].astype(float).to_numpy()
    dates = pd.to_datetime(selected["date"]).to_numpy(dtype="datetime64[D]")
    cross_index, static_parts = None, []
    if config.get("cross"):
        table = (context or {}).get("market_tables", {}).get(str(last["commodity_slug"]))
        if table is None:
            raise ValueError("cross-market tables unavailable")
        cross_index, static = market_features.series_features(selected, table)
        static_parts.append(static[-1])
    if config.get("weather"):
        table = (context or {}).get("weather_tables", {}).get(str(last["crop"]))
        features = None if table is None else weather.features_for(table, [pd.Timestamp(last["date"])])[0]
        if features is None or np.isnan(features).any():
            raise ValueError("NASA POWER weather for the forecast window is not available yet")
        static_parts.append(features)
    static = np.concatenate(static_parts) if static_parts else None
    return _cnn_lstm_step(package, prices, dates, codes, cross_index, static)


def forecast_next_observation(bundle, history, market_slug, commodity_slug, context=None):
    """Forecast the next reported price with the crop's selected method and its calibrated interval.

    The caller passes the requested series' clean history and, for variants that need them, a
    context with `market_tables` (market_features.commodity_tables over all mandis) and
    `weather_tables` (weather.anomaly_table per crop). CNN-LSTM quantiles are widened or
    narrowed by the crop's conformal (CQR) adjustment; persistence uses a relative residual
    quantile. Both target the bundle's interval level, and the reported coverage is what the
    method achieved on the untouched test period.
    """
    data = prepare_observations(history)
    selected = data.loc[
        data["market_slug"].astype(str).eq(str(market_slug))
        & data["commodity_slug"].astype(str).eq(str(commodity_slug))
    ].sort_values("date")
    if selected.empty:
        raise ValueError("No usable history found for the requested market and commodity")
    last = selected.iloc[-1]
    crop = str(last["crop"])
    latest = float(last["fqp_pkr_per_kg"])
    method = bundle.get("forecast_policy", {}).get(crop, "last_observation")
    variant = bundle.get("cnn_lstm_variant", {}).get(crop)
    fallback_reason = None
    if method == "cnn_lstm":
        try:
            package = bundle.get("cnn_lstm_models", {}).get(variant)
            if package is None:
                raise ValueError(f"CNN-LSTM variant {variant} is not loaded")
            raw = _predict_cnn_lstm(package, selected, context)
            margin = float(bundle.get("cnn_lstm_cqr_log_adjustment", {}).get(crop, 0.0))
            point = raw["point"]
            lower = min(point, raw["lower"] * np.exp(-margin))
            upper = max(point, raw["upper"] * np.exp(margin))
        except ValueError as error:
            method = "last_observation_fallback"
            fallback_reason = str(error)
    if method != "cnn_lstm":
        halfwidth = bundle.get("persistence_log_halfwidth", {}).get(crop)
        if halfwidth is None:
            raise ValueError(f"Model bundle has no persistence interval for crop {crop}")
        point = latest
        lower, upper = latest * np.exp(-halfwidth), latest * np.exp(halfwidth)
    coverage = bundle.get("test_interval_coverage", {}).get(crop)
    data_age_days = max(0, (pd.Timestamp.now(tz="UTC").date() - pd.Timestamp(last["date"]).date()).days)
    return {
        "market_slug": str(market_slug),
        "commodity_slug": str(commodity_slug),
        "crop": crop,
        "horizon": "next_reported_observation",
        "forecast_date": None,
        "point_estimate_pkr_per_kg": float(point),
        "prediction_interval": {
            "confidence_level": bundle.get("interval_level", 0.8),
            "lower_pkr_per_kg": float(max(0.0, lower)),
            "upper_pkr_per_kg": float(upper),
            "calibration_period": bundle.get("test_period"),
            "calibration_coverage": coverage if method != "last_observation_fallback" else None,
        },
        "selected_method": method,
        "variant": variant if method == "cnn_lstm" else None,
        "fallback_reason": fallback_reason,
        "last_observation": {
            "date": pd.Timestamp(last["date"]).date().isoformat(),
            "price_pkr_per_kg": latest,
            "age_days": data_age_days,
            "is_stale": data_age_days > 45,
        },
        "model_version": f"cnn_lstm_{variant}_v3" if method == "cnn_lstm" else "last_observation_baseline_v3",
        "policy_version": bundle.get("model_name"),
        "source": "AMIS Punjab",
        "trained_through": bundle.get("training_range", {}).get("end"),
    }
