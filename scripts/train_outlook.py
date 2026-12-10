#!/usr/bin/env python3
"""Backtest, select, calibrate and fit the long-range (1/3/6/12-month) price outlook.

Candidates, each giving p10/p50/p90 of the log price change at each horizon:
- persistence: median = no change, range from past changes of the crop;
- seasonal: the seasonal norm, past changes for the same crop and starting month;
- gbm_own / gbm_mandis / gbm_mandis_climate: gradient-boosted quantile models on own history and
  seasonality, plus the Punjab price index, plus NASA POWER / FAO-56 belt anomalies;
- cnn_lstm_mandis / cnn_lstm_mandis_climate: a multi-horizon quantile CNN-LSTM over the last 52
  weeks of the mandi's and Punjab's prices, with the same static features.

Evaluation is a yearly rolling origin: for each test year 2019-2025, models are trained only on
examples whose target date is before 1 January of that year, then forecast every weekly origin
in that year. Scores are pinball loss (averaged over the three quantiles), MAE of the median and
80% coverage, on the app's three series. A model is served for a crop and horizon only if its
pinball skill over the better baseline has a one-sided 95% bootstrap lower bound above zero,
resampling whole test years; otherwise the better baseline is served. Interval width is then
calibrated on the backtest (CQR) and the result is refit on all data.
"""
import hashlib
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
import torch
from sklearn.ensemble import HistGradientBoostingRegressor
from torch import nn

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from kisaanmadad import market_features, outlook  # noqa: E402
from kisaanmadad.cnn_lstm import OutlookCNNLSTM  # noqa: E402
from kisaanmadad.forecasting import prepare_observations  # noqa: E402

DATA_PATH = ROOT / "data/processed/mandi_prices_2010_2026.csv"
WEATHER_PATH = ROOT / "data/processed/nasa_power_daily.csv"
ARTIFACT_DIR = ROOT / "artifacts"
TEST_YEARS = list(range(2019, 2026))
APP_SERIES = {"wheat": "wheat", "seed_cotton_phutti": "cotton", "rice_basmati_super_new": "rice", "tomato": "tomato", "onion": "onion"}
HORIZONS = list(outlook.HORIZONS)
Q = np.array(outlook.QUANTILES)
LEVEL = 0.8
SEED = 42
BOOTSTRAP = 4000
CNN_EPOCHS = 8


def pinball(y, q):
    """Mean pinball loss over the quantile columns of q (n x 3) for targets y (n)."""
    e = y[:, None] - q
    return np.mean(np.maximum(Q * e, (Q - 1) * e), axis=1)


def sort_quantiles(q):
    return np.sort(q, axis=1)


# ---------------------------------------------------------------------------------------------
# Candidates
# ---------------------------------------------------------------------------------------------

def fit_persistence(train, h):
    y = train.dropna(subset=[f"y_{h}"])
    spread = y.groupby("crop")[f"y_{h}"].quantile([0.1, 0.9]).unstack()
    return spread


def predict_persistence(spread, test):
    lo = spread.reindex(test["crop"])[0.1].to_numpy()
    hi = spread.reindex(test["crop"])[0.9].to_numpy()
    return np.column_stack((lo, np.zeros(len(test)), hi))


def gbm_design(frame, features):
    x = frame[features].copy()
    x["crop_code"] = frame["crop"].map(outlook.CROP_CODES).to_numpy()
    return x


def fit_gbm(train, h, features):
    rows = train.dropna(subset=[f"y_{h}"])
    x = gbm_design(rows, features)
    models = []
    for q in Q:
        model = HistGradientBoostingRegressor(
            loss="quantile", quantile=float(q), max_iter=250, learning_rate=0.05, max_leaf_nodes=15,
            min_samples_leaf=300, l2_regularization=1.0, categorical_features=[x.columns.get_loc("crop_code")],
            random_state=SEED,
        )
        model.fit(x, rows[f"y_{h}"])
        models.append(model)
    return models


def predict_gbm(models, test, features):
    x = gbm_design(test, features)
    return sort_quantiles(np.column_stack([m.predict(x) for m in models]))


def cnn_tensors(frame, static_cols, codes):
    static = np.nan_to_num(frame[static_cols].to_numpy(dtype=np.float32))
    y = frame[[f"y_{h}" for h in HORIZONS]].to_numpy(dtype=np.float32)
    return (
        torch.from_numpy(np.stack(frame["sequence"].to_numpy())),
        torch.from_numpy(frame["market_slug"].map(codes["market"]).to_numpy().astype(np.int64)),
        torch.from_numpy(frame["commodity_slug"].map(codes["commodity"]).to_numpy().astype(np.int64)),
        torch.from_numpy(static),
        torch.from_numpy(y),
    )


def fit_cnn(train, static_cols, codes, fold_start=None):
    torch.manual_seed(SEED)
    frame = train.copy()
    if fold_start is not None:  # hide targets that resolve on or after the fold start
        for h in HORIZONS:
            frame.loc[frame[f"target_date_{h}"] >= fold_start, f"y_{h}"] = np.nan
    frame = frame.loc[frame[[f"y_{h}" for h in HORIZONS]].notna().any(axis=1)]
    seq, market, commodity, static, y = cnn_tensors(frame, static_cols, codes)
    device = torch.device("mps" if torch.backends.mps.is_available() else "cpu")
    model = OutlookCNNLSTM(len(codes["market"]), len(codes["commodity"]), static.shape[1]).to(device)
    opt = torch.optim.AdamW(model.parameters(), lr=0.002, weight_decay=1e-4)
    qs = torch.tensor(Q, dtype=torch.float32, device=device)
    n = len(y)
    gen = torch.Generator().manual_seed(SEED)
    for _ in range(CNN_EPOCHS):
        model.train()
        for idx in torch.randperm(n, generator=gen).split(512):
            out = model(seq[idx].to(device), market[idx].to(device), commodity[idx].to(device), static[idx].to(device))
            target = y[idx].to(device)
            mask = torch.isfinite(target)
            err = torch.nan_to_num(target)[:, :, None] - out
            loss = torch.maximum(qs * err, (qs - 1) * err) * mask[:, :, None]
            loss = loss.sum() / (mask.sum() * 3).clamp(min=1)
            opt.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            opt.step()
    return model.cpu().eval()


def predict_cnn(model, test, static_cols, codes):
    seq, market, commodity, static, _ = cnn_tensors(test, static_cols, codes)
    with torch.no_grad():
        out = torch.cat([model(seq[i:i + 4096], market[i:i + 4096], commodity[i:i + 4096], static[i:i + 4096]) for i in range(0, len(seq), 4096)])
    return {h: sort_quantiles(out[:, k, :].numpy().astype(float)) for k, h in enumerate(HORIZONS)}


# ---------------------------------------------------------------------------------------------
# Data
# ---------------------------------------------------------------------------------------------

def add_sequences(dataset, data):
    """Attach the 52-week CNN-LSTM input to every origin (vectorised per series)."""
    tables = market_features.commodity_tables(data)
    sequences = np.empty(len(dataset), dtype=object)
    for (market, commodity), rows in dataset.groupby(["market_slug", "commodity_slug"], sort=False):
        group = data.loc[(data["market_slug"] == market) & (data["commodity_slug"] == commodity)]
        log_daily = outlook.daily_prices(group)
        index = tables[commodity]["index"]
        for i, origin in zip(rows.index, rows["date"]):
            sequences[i] = outlook.weekly_sequence(log_daily, origin, index)
    dataset["sequence"] = sequences
    return dataset


# ---------------------------------------------------------------------------------------------
# Backtest
# ---------------------------------------------------------------------------------------------

def main():
    np.random.seed(SEED)
    data = prepare_observations(pd.read_csv(DATA_PATH, low_memory=False))
    data = data.loc[data["crop"].isin(outlook.CROPS)]
    weather_data = pd.read_csv(WEATHER_PATH, parse_dates=["date"])
    dataset = outlook.build_dataset(data, weather_data)
    dataset = add_sequences(dataset, data)
    codes = {
        "market": {m: i for i, m in enumerate(sorted(dataset["market_slug"].unique()))},
        "commodity": {c: i for i, c in enumerate(sorted(dataset["commodity_slug"].unique()))},
    }
    app = dataset["commodity_slug"].isin(APP_SERIES)
    print(f"origins={len(dataset):,} (app series {app.sum():,}); targets:",
          {h: int(dataset[f'y_{h}'].notna().sum()) for h in HORIZONS}, flush=True)

    static_mandis = outlook.FEATURE_SETS["mandis"]
    static_climate = outlook.FEATURE_SETS["mandis_climate"]
    records = []          # per fold, crop, horizon, candidate
    held = {}             # backtest predictions for calibration: (candidate, crop, h) -> list of (y, q)
    for year in TEST_YEARS:
        start, end = pd.Timestamp(f"{year}-01-01"), pd.Timestamp(f"{year + 1}-01-01")
        test = dataset.loc[app & (dataset["date"] >= start) & (dataset["date"] < end)]
        cnn = {
            "cnn_lstm_mandis": predict_cnn(fit_cnn(dataset.loc[dataset["date"] < start], static_mandis, codes, start), test, static_mandis, codes),
            "cnn_lstm_mandis_climate": predict_cnn(fit_cnn(dataset.loc[dataset["date"] < start], static_climate, codes, start), test, static_climate, codes),
        }
        for h in HORIZONS:
            train = dataset.loc[dataset[f"target_date_{h}"] < start]
            seasonal_table, seasonal_fallback = outlook.seasonal_quantiles(train, h)
            preds = {
                "persistence": predict_persistence(fit_persistence(train, h), test),
                "seasonal": outlook.apply_seasonal(seasonal_table, seasonal_fallback, test["crop"], test["date"].dt.month),
            }
            for name, cols in outlook.FEATURE_SETS.items():
                preds[f"gbm_{name}"] = predict_gbm(fit_gbm(train, h, cols), test, cols)
            for name, by_h in cnn.items():
                preds[name] = by_h[h]
            # Models are scored exactly as served: median held inside the seasonal norm's p10-p90.
            for name in preds:
                if name not in ("persistence", "seasonal"):
                    preds[name] = outlook.guard(preds[name], preds["seasonal"])
            y_all = test[f"y_{h}"].to_numpy()
            for crop in outlook.CROPS:
                sel = (test["crop"] == crop).to_numpy() & np.isfinite(y_all)
                if not sel.any():
                    continue
                y = y_all[sel]
                for name, q in preds.items():
                    qq = q[sel]
                    records.append({
                        "year": year, "crop": crop, "horizon": h, "candidate": name, "n": int(sel.sum()),
                        "pinball": float(pinball(y, qq).mean()),
                        "mae_pct": float(np.mean(np.abs(np.expm1(y) - np.expm1(qq[:, 1]))) * 100),
                        "coverage": float(np.mean((y >= qq[:, 0]) & (y <= qq[:, 2]))),
                        "width_pct": float(np.mean(np.expm1(qq[:, 2]) - np.expm1(qq[:, 0])) * 100),
                    })
                    held.setdefault((name, crop, h), []).append((y, qq))
        print(f"fold {year} done", flush=True)

    results = pd.DataFrame(records)
    rng = np.random.default_rng(SEED)
    policy, summary = {}, {}
    for crop in outlook.CROPS:
        for h in HORIZONS:
            r = results.loc[(results["crop"] == crop) & (results["horizon"] == h)]
            if r.empty:
                continue
            pivot = r.pivot(index="year", columns="candidate", values="pinball")
            weights = r.pivot(index="year", columns="candidate", values="n").iloc[:, 0]
            mean = {c: float(np.average(pivot[c], weights=weights)) for c in pivot.columns}
            best_base = min(("persistence", "seasonal"), key=lambda c: mean[c])
            models = [c for c in pivot.columns if c not in ("persistence", "seasonal")]
            best_model = min(models, key=lambda c: mean[c])
            years = pivot.index.to_numpy()
            draws = rng.integers(0, len(years), size=(BOOTSTRAP, len(years)))
            base_b = (pivot[best_base].to_numpy()[draws] * weights.to_numpy()[draws]).sum(1)
            model_b = (pivot[best_model].to_numpy()[draws] * weights.to_numpy()[draws]).sum(1)
            lower = float(np.quantile((base_b - model_b) / base_b, 0.05))
            served = best_model if lower > 0 else best_base
            agg = r.groupby("candidate").apply(lambda f: pd.Series({
                "pinball": np.average(f["pinball"], weights=f["n"]),
                "mae_pct": np.average(f["mae_pct"], weights=f["n"]),
                "coverage": np.average(f["coverage"], weights=f["n"]),
                "width_pct": np.average(f["width_pct"], weights=f["n"]),
                "years_beating_best_baseline": int((pivot[f.name] < pivot[best_base]).sum()) if f.name in models else None,
            }), include_groups=False)
            # CQR margin from the backtest predictions of the served method.
            y = np.concatenate([a for a, _ in held[(served, crop, h)]])
            q = np.concatenate([b for _, b in held[(served, crop, h)]])
            scores = np.maximum(q[:, 0] - y, y - q[:, 2])
            k = min(1.0, np.ceil((len(scores) + 1) * LEVEL) / len(scores))
            margin = float(np.quantile(scores, k, method="higher"))
            policy[f"{crop}:{h}"] = {"method": served, "cqr_margin": margin}
            summary[f"{crop}:{h}"] = {
                "served": served, "best_baseline": best_base, "best_model": best_model,
                "skill_vs_best_baseline": (mean[best_base] - mean[best_model]) / mean[best_base],
                "skill_lower_95": lower,
                "candidates": json.loads(agg.to_json(orient="index")),
            }
            print(f"{crop:6} {h:3}: served={served:24} best model={best_model:24} skill={summary[f'{crop}:{h}']['skill_vs_best_baseline']*100:+5.1f}% (lower {lower*100:+5.1f}%)", flush=True)

    # Final fit on all data for whatever is served.
    final = {"seasonal": {}, "persistence": {}, "gbm": {}}
    for h in HORIZONS:
        final["seasonal"][h] = outlook.seasonal_quantiles(dataset, h)
        final["persistence"][h] = fit_persistence(dataset, h)
        for name, cols in outlook.FEATURE_SETS.items():
            if any(p["method"] == f"gbm_{name}" and key.endswith(f":{h}") for key, p in policy.items()):
                final["gbm"][(name, h)] = fit_gbm(dataset, h, cols)
    cnn_needed = {p["method"] for p in policy.values() if p["method"].startswith("cnn_lstm")}
    ARTIFACT_DIR.mkdir(parents=True, exist_ok=True)
    for stale in ARTIFACT_DIR.glob("outlook_cnn_*.pt"):
        stale.unlink()
    for name in cnn_needed:
        cols = static_climate if name.endswith("climate") else static_mandis
        model = fit_cnn(dataset, cols, codes)
        torch.save({"state_dict": model.state_dict(), "static": cols, "codes": codes}, ARTIFACT_DIR / f"outlook_{name}.pt")
    created = datetime.now(timezone.utc).isoformat(timespec="seconds")
    bundle = {
        "created_at_utc": created,
        "horizons": outlook.HORIZONS,
        "level": LEVEL,
        "policy": policy,
        "seasonal": final["seasonal"],
        "persistence": final["persistence"],
        "gbm": final["gbm"],
        "data_end": str(dataset["date"].max().date()),
        "training_data_sha256": hashlib.sha256(DATA_PATH.read_bytes()).hexdigest(),
        "weather_data_sha256": hashlib.sha256(WEATHER_PATH.read_bytes()).hexdigest(),
    }
    joblib.dump(bundle, ARTIFACT_DIR / "outlook.joblib", compress=3)
    evaluation = {
        "created_at_utc": created,
        "design": {
            "horizons_days": outlook.HORIZONS,
            "backtest": f"yearly rolling origin, test years {TEST_YEARS[0]}-{TEST_YEARS[-1]}; training targets resolve before each test year",
            "origins": "weekly, per mandi series; scored on the app's three series",
            "selection": "served only if pinball skill over the better of persistence / seasonal norm has a one-sided 95% year-bootstrap lower bound > 0",
            "interval": "p10-p90, then CQR margin from the backtest for 80% coverage",
            "climate": "NASA POWER belt anomalies vs 1991-2009 and FAO-56 Hargreaves water deficit, windows ending 5 days before the origin",
        },
        "summary": summary,
        "per_year": records,
    }
    (ARTIFACT_DIR / "outlook_evaluation.json").write_text(json.dumps(evaluation, indent=2, default=str), encoding="utf-8")
    print("Wrote artifacts/outlook.joblib and artifacts/outlook_evaluation.json", flush=True)


if __name__ == "__main__":
    main()
