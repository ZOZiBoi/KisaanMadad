"""Long-range price outlook (1, 3, 6 and 12 months): features, baselines and inference.

Shared by scripts/train_outlook.py and the API so both build features identically. A forecast
made on origin date `a` uses only reports dated `a` or earlier, and weather published by then
(windows end weather.WEATHER_LAG_DAYS before `a`).

Targets are the log change from the price at `a` to the report nearest `a + horizon` (within
TARGET_WINDOW_DAYS). Months-ahead moves are large, so every method returns quantiles (p10, p50,
p90), and the honest baseline is the seasonal norm: what this crop's price did over the same
horizon from the same calendar month in earlier years.
"""
import numpy as np
import pandas as pd

from . import confidence as trust
from . import market_features, weather

# Crops the price models serve. Fresh potato is in the cleaned archive but not modelled: off-season
# it mixes stored and new-crop potato under one label at very different price levels.
CROPS = ("wheat", "cotton", "rice", "tomato", "onion")
CROP_CODES = {crop: i for i, crop in enumerate(CROPS)}
HORIZONS = {"1m": 30, "3m": 91, "6m": 182, "12m": 365}
QUANTILES = (0.1, 0.5, 0.9)
TARGET_WINDOW_DAYS = 7
CARRY_DAYS = 10            # a market's last price is carried this long between reports
OWN_LAGS = (7, 30, 90, 180, 365)
PUNJAB_LAGS = (30, 90, 180)
SEQUENCE_WEEKS = 52

OWN_FEATURES = [f"own_{k}" for k in OWN_LAGS] + ["doy_sin", "doy_cos"]
PUNJAB_FEATURES = [f"punjab_{k}" for k in PUNJAB_LAGS]
CLIMATE_FEATURES = list(weather.SEASONAL_FEATURE_NAMES)
FEATURE_SETS = {
    "own": OWN_FEATURES,
    "mandis": OWN_FEATURES + PUNJAB_FEATURES,
    "mandis_climate": OWN_FEATURES + PUNJAB_FEATURES + CLIMATE_FEATURES,
}


def daily_prices(series):
    """Daily log price for one market series, carried forward between reports (limited)."""
    s = series.sort_values("date").set_index("date")["fqp_pkr_per_kg"].astype(float)
    s = s[~s.index.duplicated(keep="last")]
    return np.log(s.resample("D").last().ffill(limit=CARRY_DAYS))


def origin_features(log_daily, origins, punjab_index, climate_table):
    """Feature rows for each origin date of one series (DataFrame indexed like `origins`)."""
    origins = pd.DatetimeIndex(origins)
    at = log_daily.reindex(origins).to_numpy()
    out = {}
    for k in OWN_LAGS:
        out[f"own_{k}"] = at - log_daily.reindex(origins - pd.Timedelta(days=k)).to_numpy()
    day = origins.day_of_year.to_numpy()
    out["doy_sin"] = np.sin(2 * np.pi * day / 365.25)
    out["doy_cos"] = np.cos(2 * np.pi * day / 365.25)
    index = punjab_index
    for k in PUNJAB_LAGS:
        out[f"punjab_{k}"] = index.reindex(origins).to_numpy() - index.reindex(origins - pd.Timedelta(days=k)).to_numpy()
    lagged = origins - pd.Timedelta(days=weather.WEATHER_LAG_DAYS)
    climate = climate_table.reindex(lagged)
    for name in CLIMATE_FEATURES:
        out[name] = climate[name].to_numpy()
    return pd.DataFrame(out, index=origins)


def targets(series, origins, horizon_days):
    """Log change to the report nearest origin + horizon (within TARGET_WINDOW_DAYS), else NaN."""
    s = series.sort_values("date").drop_duplicates("date", keep="last")
    dates = s["date"].to_numpy(dtype="datetime64[D]")
    prices = np.log(s["fqp_pkr_per_kg"].astype(float).to_numpy())
    goal = (pd.DatetimeIndex(origins) + pd.Timedelta(days=horizon_days)).to_numpy(dtype="datetime64[D]")
    pos = np.clip(np.searchsorted(dates, goal), 1, len(dates) - 1)
    left, right = dates[pos - 1], dates[pos]
    pick = np.where(np.abs(goal - left) <= np.abs(right - goal), pos - 1, pos)
    ok = np.abs((dates[pick] - goal).astype(int)) <= TARGET_WINDOW_DAYS
    return np.where(ok, prices[pick], np.nan), dates[pick]


def build_dataset(data, weather_data, min_reports=200, weekly=True):
    """Weekly origins for every series of the three crops, with features and all horizon targets."""
    tables = market_features.commodity_tables(data)
    climate = {crop: weather.seasonal_table(weather_data, crop) for crop in weather.CROP_BELTS}
    frames = []
    for (market, commodity), group in data.groupby(["market_slug", "commodity_slug"], sort=False):
        crop = str(group["crop"].iloc[0])
        if crop not in climate or len(group) < min_reports:
            continue
        log_daily = daily_prices(group)
        origins = log_daily.dropna().resample("W").last().index if weekly else pd.DatetimeIndex(group["date"])
        origins = origins[log_daily.reindex(origins).notna().to_numpy()]
        if len(origins) == 0:
            continue
        feats = origin_features(log_daily, origins, tables[str(commodity)]["index"], climate[crop])
        feats["log_price"] = log_daily.reindex(origins).to_numpy()
        for name, days in HORIZONS.items():
            target_log, target_date = targets(group, origins, days)
            feats[f"y_{name}"] = target_log - feats["log_price"].to_numpy()
            feats[f"target_date_{name}"] = pd.to_datetime(target_date)
        feats["market_slug"] = market
        feats["commodity_slug"] = commodity
        feats["crop"] = crop
        frames.append(feats.reset_index(names="date"))
    return pd.concat(frames, ignore_index=True)


def weekly_sequence(log_daily, origin, punjab_index, weeks=SEQUENCE_WEEKS):
    """CNN-LSTM input for one origin: weekly log price and Punjab index relative to the origin,
    plus a mask for weeks with no carried price."""
    days = pd.DatetimeIndex([origin - pd.Timedelta(weeks=k) for k in range(weeks - 1, -1, -1)])
    own = log_daily.reindex(days).to_numpy() - log_daily.get(origin, np.nan)
    idx = punjab_index.reindex(days).to_numpy() - punjab_index.get(origin, np.nan)
    mask = np.isfinite(own).astype(np.float32)
    return np.stack((np.nan_to_num(own), np.nan_to_num(idx), mask), axis=1).astype(np.float32)


def seasonal_quantiles(train, horizon, quantiles=QUANTILES):
    """Seasonal-norm baseline: quantiles of past changes per (crop, origin month)."""
    y = f"y_{horizon}"
    frame = train.dropna(subset=[y]).assign(month=lambda f: pd.DatetimeIndex(f["date"]).month)
    table = frame.groupby(["crop", "month"])[y].quantile(list(quantiles)).unstack()
    fallback = frame.groupby("crop")[y].quantile(list(quantiles)).unstack()
    return table, fallback


def apply_seasonal(table, fallback, crops, months):
    rows = []
    for crop, month in zip(crops, months):
        key = (crop, month)
        rows.append(table.loc[key].to_numpy() if key in table.index else fallback.loc[crop].to_numpy())
    return np.asarray(rows, dtype=float)


def guard(q, norm):
    """Keep a model's median inside the seasonal norm's p10-p90 for the same crop, origin month and
    horizon: a model may shift the expectation within what has happened before, not beyond it.
    Works on one row (3,) or many (n, 3); lower and upper are widened to contain the median."""
    q = np.array(q, dtype=float, copy=True)
    norm = np.asarray(norm, dtype=float)
    q[..., 1] = np.clip(q[..., 1], norm[..., 0], norm[..., 2])
    q[..., 0] = np.minimum(q[..., 0], q[..., 1])
    q[..., 2] = np.maximum(q[..., 2], q[..., 1])
    return q


# ---------------------------------------------------------------------------------------------
# Serving
# ---------------------------------------------------------------------------------------------

METHOD_LABELS = {
    "persistence": "No-change baseline",
    "seasonal": "Seasonal norm",
    "gbm_own": "Gradient boosting (own history)",
    "gbm_mandis": "Gradient boosting (+ other mandis)",
    "gbm_mandis_climate": "Gradient boosting (+ mandis, climate & water)",
    "cnn_lstm_mandis": "CNN-LSTM (+ other mandis)",
    "cnn_lstm_mandis_climate": "CNN-LSTM (+ mandis, climate & water)",
}


class OutlookService:
    """Loads artifacts/outlook.joblib (+ any CNN-LSTM checkpoints) and forecasts one mandi."""

    def __init__(self, bundle_path, evaluation_path=None):
        import json
        from pathlib import Path

        import joblib

        bundle_path = Path(bundle_path)
        self.bundle = joblib.load(bundle_path)
        evaluation_path = Path(evaluation_path) if evaluation_path else None
        self.evaluation = json.loads(evaluation_path.read_text()) if evaluation_path and evaluation_path.is_file() else {}
        self.cnn = {}
        for path in bundle_path.parent.glob("outlook_cnn_lstm_*.pt"):
            import torch

            from .cnn_lstm import OutlookCNNLSTM

            checkpoint = torch.load(path, map_location="cpu", weights_only=False)
            codes = checkpoint["codes"]
            model = OutlookCNNLSTM(len(codes["market"]), len(codes["commodity"]), len(checkpoint["static"]))
            model.load_state_dict(checkpoint["state_dict"])
            model.eval()
            self.cnn[path.stem.removeprefix("outlook_")] = {"model": model, **checkpoint}

    def method(self, crop, horizon):
        return self.bundle["policy"].get(f"{crop}:{horizon}", {}).get("method", "seasonal")

    def tested(self, crop, horizon):
        """Backtest metrics of the served method and the seasonal norm for this crop and horizon."""
        entry = self.evaluation.get("summary", {}).get(f"{crop}:{horizon}", {})
        candidates = entry.get("candidates", {})
        served = entry.get("served", self.method(crop, horizon))
        return {
            "served": candidates.get(served, {}),
            "seasonal": candidates.get("seasonal", {}),
            "skill_vs_best_baseline": entry.get("skill_vs_best_baseline"),
            "skill_lower_95": entry.get("skill_lower_95"),
            "best_model": entry.get("best_model"),
        }

    def _served_mae(self, crop, horizon, method):
        candidates = self.evaluation.get("summary", {}).get(f"{crop}:{horizon}", {}).get("candidates", {})
        return candidates.get(method, {}).get("mae_pct")

    def forecast(self, series, crop, commodity_slug, market_slug, punjab_index, climate_table, today=None):
        """p10/p50/p90 prices (PKR per 40 kg) per horizon from the latest report of `series` (clean rows)."""
        import torch

        log_daily = daily_prices(series)
        origin = pd.Timestamp(series["date"].max())
        feats = origin_features(log_daily, [origin], punjab_index, climate_table)
        latest = float(np.exp(log_daily[origin])) * 40  # PKR per 40 kg, the unit the app shows
        origin_age = None if today is None else (pd.Timestamp(today) - origin).days
        out = []
        for horizon, days in HORIZONS.items():
            method = self.method(crop, horizon)
            policy = self.bundle["policy"].get(f"{crop}:{horizon}", {})
            if method == "seasonal":
                table, fallback = self.bundle["seasonal"][horizon]
                q = apply_seasonal(table, fallback, [crop], [origin.month])[0]
            elif method == "persistence":
                spread = self.bundle["persistence"][horizon]
                q = np.array([spread.loc[crop, 0.1], 0.0, spread.loc[crop, 0.9]])
            elif method.startswith("gbm_"):
                name = method.removeprefix("gbm_")
                x = feats[FEATURE_SETS[name]].copy()
                x["crop_code"] = CROP_CODES[crop]
                q = np.sort([m.predict(x)[0] for m in self.bundle["gbm"][(name, horizon)]])
            else:
                package = self.cnn[method]
                codes = package["codes"]
                if market_slug not in codes["market"] or commodity_slug not in codes["commodity"]:
                    table, fallback = self.bundle["seasonal"][horizon]
                    q, method = apply_seasonal(table, fallback, [crop], [origin.month])[0], "seasonal"
                else:
                    sequence = torch.from_numpy(weekly_sequence(log_daily, origin, punjab_index)[None])
                    static = torch.from_numpy(np.nan_to_num(feats[package["static"]].to_numpy(dtype=np.float32)))
                    with torch.no_grad():
                        raw = package["model"](
                            sequence, torch.tensor([codes["market"][market_slug]]),
                            torch.tensor([codes["commodity"][commodity_slug]]), static,
                        )[0, list(HORIZONS).index(horizon)].numpy()
                    q = np.sort(raw.astype(float))
            seasonal_table, seasonal_fallback = self.bundle["seasonal"][horizon]
            norm = apply_seasonal(seasonal_table, seasonal_fallback, [crop], [origin.month])[0]
            if method not in ("seasonal", "persistence"):
                q = guard(q, norm)
            margin = policy.get("cqr_margin", 0.0) if method == policy.get("method") else 0.0
            lower, median, upper = q[0] - margin, q[1], q[2] + margin
            out.append({
                "horizon": horizon,
                "days": days,
                "target_date": str((origin + pd.Timedelta(days=days)).date()),
                "method": method,
                "method_label": METHOD_LABELS.get(method, method),
                "median": latest * float(np.exp(median)),
                "lower": latest * float(np.exp(min(lower, median))),
                "upper": latest * float(np.exp(max(upper, median))),
                "median_change_pct": float(np.expm1(median) * 100),
                "lower_change_pct": float(np.expm1(min(lower, median)) * 100),
                "upper_change_pct": float(np.expm1(max(upper, median)) * 100),
                "seasonal_norm_change_pct": [float(np.expm1(v) * 100) for v in norm],
                "tested": self.tested(crop, horizon),
                "confidence": trust.outlook_horizon(
                    # A horizon that fell back to the seasonal norm is rated on the norm's record.
                    mae_pct=self._served_mae(crop, horizon, method),
                    level=self.bundle.get("level", 0.8),
                    origin_age_days=origin_age,
                ),
            })
        climate = feats[CLIMATE_FEATURES].iloc[0]
        return {
            "origin_date": str(origin.date()),
            "latest_price": latest,
            "horizons": out,
            "climate": {k: (None if pd.isna(v) else float(v)) for k, v in climate.items()},
        }
