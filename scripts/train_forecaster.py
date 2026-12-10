#!/usr/bin/env python3
"""Train, calibrate, select, and test the next-report mandi price forecaster.

Three CNN-LSTM variants are compared against last-observation persistence:

- base: the mandi's own last 20 reports and report gaps;
- cross: plus the Punjab-wide price index and the mandi's position relative to other mandis
  (kisaanmadad/market_features.py);
- cross_weather: plus NASA POWER weather anomalies in the crop's growing belt
  (kisaanmadad/weather.py).

Three time-ordered stages, so the reported accuracy comes from data no decision has seen:

A. Fit each variant on reports before VALIDATION_START. The validation year picks each variant's
   epoch count (early stopping on pinball loss), chooses per crop the variant to serve (it must
   beat persistence with a one-sided 95% series-bootstrap lower bound above zero; otherwise
   persistence is served), and calibrates the 80% intervals (CQR for CNN-LSTM, a relative
   residual quantile for persistence) and the movement statement.
B. Refit every variant on everything before TEST_START and score all of them and persistence on
   the untouched test period. These are the published metrics, including the ablation.
C. Refit the variants selected for serving on all reports and save the artifacts.

All metrics cover the population the API serves: the 21 reports the model reads span at most
MAX_INPUT_SPAN_DAYS (see kisaanmadad/prices.py).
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
from torch import nn
from torch.utils.data import DataLoader, TensorDataset

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from kisaanmadad import market_features, outlook, weather  # noqa: E402
from kisaanmadad.cnn_lstm import CNNLSTMQuantile  # noqa: E402
from kisaanmadad.forecasting import prepare_observations  # noqa: E402

DATA_PATH = ROOT / "data/processed/mandi_prices_2010_2026.csv"
WEATHER_PATH = ROOT / "data/processed/nasa_power_daily.csv"
ARTIFACT_DIR = ROOT / "artifacts"
VALIDATION_START = "2025-01-01"
TEST_START = "2026-01-01"
SEQUENCE_LENGTH = 20
MAX_INPUT_SPAN_DAYS = 120
MAX_EPOCHS = 20
PATIENCE = 3
BATCH_SIZE = 1024
LEARNING_RATE = 0.0015
INTERVAL_LEVEL = 0.80
# A variant is served for a crop only if its validation MAE improvement over persistence has a
# one-sided 95% block-bootstrap lower bound above zero (blocks = market/commodity series).
BOOTSTRAP_RESAMPLES = 2000
QUANTILES = torch.tensor([0.10, 0.50, 0.90])
SEED = 42
# Series the app shows; reported separately from the pooled crop metrics.
APP_SERIES = {"wheat": "wheat", "cotton": "seed_cotton_phutti", "rice": "rice_basmati_super_new", "tomato": "tomato", "onion": "onion"}
KG_PER_MAUND = 40
CANDIDATES = {
    "base": {"cross": False, "weather": False},
    "cross": {"cross": True, "weather": False},
    "cross_weather": {"cross": True, "weather": True},
}
INPUT_KEYS = ("sequence", "market", "commodity", "crop", "season", "static")


def device():
    return torch.device("mps" if torch.backends.mps.is_available() else "cpu")


def build_samples(data, schema, weather_tables):
    """One sample per report with SEQUENCE_LENGTH prior reports, mirroring forecasting._cnn_lstm_step,
    plus the cross-market and weather features every variant might use."""
    codes = {key: {value: i for i, value in enumerate(schema[key])} for key in schema}
    tables = market_features.commodity_tables(data)
    keys = ("sequence", "cross_sequence", "cross_static", "weather", "market", "commodity", "crop", "season", "target", "anchor", "date", "span")
    pieces = {key: [] for key in keys}
    for (market, commodity), group in data.groupby(["market_slug", "commodity_slug"], sort=False):
        group = group.sort_values("date").reset_index(drop=True)
        prices = group["fqp_pkr_per_kg"].to_numpy(dtype=np.float32)
        dates = group["date"].to_numpy(dtype="datetime64[D]")
        if len(prices) <= SEQUENCE_LENGTH:
            continue
        crop = str(group["crop"].iloc[0])
        windows = np.lib.stride_tricks.sliding_window_view(prices[:-1], SEQUENCE_LENGTH)
        anchor = windows[:, -1]
        log_relative = np.log(windows / anchor[:, None])
        gaps = np.r_[0.0, np.diff(dates).astype("timedelta64[D]").astype(np.float32)]
        gap_windows = np.lib.stride_tricks.sliding_window_view(gaps[:-1], SEQUENCE_LENGTH)
        normalized_gaps = np.log1p(np.clip(gap_windows, 0, 365)) / np.log1p(365.0)
        sequence = np.stack((log_relative, normalized_gaps), axis=2).astype(np.float32)
        anchor_positions = np.arange(SEQUENCE_LENGTH - 1, len(prices) - 1)
        index_at, static = market_features.series_features(group, tables[str(commodity)])
        index_windows = np.lib.stride_tricks.sliding_window_view(index_at[:-1], SEQUENCE_LENGTH)
        cross_sequence = (index_windows - index_windows[:, -1:]).astype(np.float32)
        anchor_dates = dates[anchor_positions]
        first_dates = dates[np.maximum(anchor_positions - SEQUENCE_LENGTH, 0)]
        span = (anchor_dates - first_dates).astype("timedelta64[D]").astype(np.int32)
        day = pd.DatetimeIndex(anchor_dates + np.timedelta64(1, "D")).day_of_year.to_numpy()
        season = np.column_stack((np.sin(2 * np.pi * day / 365.25), np.cos(2 * np.pi * day / 365.25))).astype(np.float32)
        weather_features = np.nan_to_num(weather.features_for(weather_tables[crop], anchor_dates)) if crop in weather_tables \
            else np.zeros((len(anchor), len(weather.FEATURE_NAMES)), dtype=np.float32)
        size = len(anchor)
        pieces["sequence"].append(sequence)
        pieces["cross_sequence"].append(cross_sequence)
        pieces["cross_static"].append(static[anchor_positions])
        pieces["weather"].append(weather_features.astype(np.float32))
        pieces["market"].append(np.full(size, codes["market_slug"][str(market)], dtype=np.int64))
        pieces["commodity"].append(np.full(size, codes["commodity_slug"][str(commodity)], dtype=np.int64))
        pieces["crop"].append(np.full(size, codes["crop"][crop], dtype=np.int64))
        pieces["season"].append(season)
        pieces["target"].append(np.log(prices[SEQUENCE_LENGTH:] / anchor).astype(np.float32))
        pieces["anchor"].append(anchor)
        pieces["date"].append(dates[SEQUENCE_LENGTH:])
        pieces["span"].append(span)
    return {key: np.concatenate(value) for key, value in pieces.items()}


def candidate_inputs(samples, config):
    """Sequence and static arrays for one variant."""
    sequence = samples["sequence"]
    static_parts = []
    if config["cross"]:
        sequence = np.concatenate((sequence, samples["cross_sequence"][:, :, None]), axis=2)
        static_parts.append(samples["cross_static"])
    if config["weather"]:
        static_parts.append(samples["weather"])
    static = np.concatenate(static_parts, axis=1) if static_parts else np.zeros((len(sequence), 0), dtype=np.float32)
    return {**samples, "sequence": np.ascontiguousarray(sequence), "static": np.ascontiguousarray(static)}


def model_for(sizes, inputs):
    return CNNLSTMQuantile(*sizes, sequence_channels=inputs["sequence"].shape[2], static_features=inputs["static"].shape[1])


def pinball(prediction, target):
    errors = target[:, None] - prediction
    qs = QUANTILES.to(device=prediction.device, dtype=prediction.dtype)[None, :]
    return torch.maximum(qs * errors, (qs - 1) * errors).mean()


def predict(model, inputs, mask):
    dev = device()
    model = model.to(dev).eval()
    indices = np.flatnonzero(mask)
    out = []
    with torch.no_grad():
        for start in range(0, len(indices), 8192):
            batch = indices[start:start + 8192]
            tensors = [torch.from_numpy(inputs[key][batch]).to(dev) for key in INPUT_KEYS]
            out.append(model(*tensors).cpu().numpy())
    model.cpu()
    return np.concatenate(out) if out else np.empty((0, 3), dtype=np.float32)


def fit(inputs, train_mask, sizes, epochs, validation_mask=None, label=""):
    """Train; with a validation mask, early-stop on validation pinball loss and return the best epoch."""
    torch.manual_seed(SEED)
    np.random.seed(SEED)
    dev = device()
    generator = torch.Generator().manual_seed(SEED)
    data = TensorDataset(*[torch.from_numpy(inputs[key][train_mask]) for key in (*INPUT_KEYS, "target")])
    loader = DataLoader(data, batch_size=BATCH_SIZE, shuffle=True, generator=generator)
    model = model_for(sizes, inputs).to(dev)
    optimizer = torch.optim.AdamW(model.parameters(), lr=LEARNING_RATE, weight_decay=1e-4)
    best = (np.inf, 0, None)
    history = []
    for epoch in range(1, epochs + 1):
        model.train()
        losses = []
        for batch in loader:
            *features, target = [item.to(dev) for item in batch]
            optimizer.zero_grad(set_to_none=True)
            loss = pinball(model(*features), target)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            losses.append(float(loss.detach().cpu()))
        record = {"variant": label, "epoch": epoch, "train_pinball": float(np.mean(losses))}
        if validation_mask is not None:
            prediction = torch.from_numpy(predict(model, inputs, validation_mask))
            record["validation_pinball"] = float(pinball(prediction, torch.from_numpy(inputs["target"][validation_mask])))
            model.to(dev)
            if record["validation_pinball"] < best[0]:
                best = (record["validation_pinball"], epoch, {k: v.detach().cpu().clone() for k, v in model.state_dict().items()})
        history.append(record)
        print(json.dumps(record), flush=True)
        if validation_mask is not None and epoch - best[1] >= PATIENCE:
            break
    model = model.cpu()
    if validation_mask is not None:
        model.load_state_dict(best[2])
        return model, best[1], history
    return model, epochs, history


def bootstrap_improvement(base_error, model_error, groups, resamples=BOOTSTRAP_RESAMPLES):
    """Relative MAE improvement over persistence and its one-sided 95% lower bound, resampling
    whole market/commodity series because reports within a series are correlated."""
    keys, inverse = np.unique(groups, return_inverse=True)
    base_sum = np.bincount(inverse, weights=base_error)
    model_sum = np.bincount(inverse, weights=model_error)
    rng = np.random.default_rng(SEED)
    draws = rng.integers(0, len(keys), size=(resamples, len(keys)))
    base_b = base_sum[draws].sum(axis=1)
    improvement_b = (base_b - model_sum[draws].sum(axis=1)) / base_b
    point = (base_sum.sum() - model_sum.sum()) / base_sum.sum()
    return float(point), float(np.quantile(improvement_b, 0.05))


def conformal_quantile(scores, level=INTERVAL_LEVEL):
    n = len(scores)
    return float(np.quantile(scores, min(1.0, np.ceil((n + 1) * level) / n), method="higher"))


def movement_calibration(samples, validation, test, schema, level=INTERVAL_LEVEL):
    """Per commodity: how often the next report is unchanged, and the relative range that holds
    `level` of actual moves. Calibrated on validation, checked on test.

    Many AMIS series repeat the same price for days, so a single interval collapses to zero width;
    "X% unchanged; if it moves, Y% of moves stay within +-Z%" is the informative statement.
    """
    commodities = np.asarray(schema["commodity_slug"])[samples["commodity"]]
    out = {}
    for slug in schema["commodity_slug"]:
        val_target = samples["target"][validation & (commodities == slug)]
        moved = np.abs(val_target[val_target != 0])
        if len(moved) < 50:
            continue
        halfwidth = conformal_quantile(moved, level)
        test_target = samples["target"][test & (commodities == slug)]
        test_moved = np.abs(test_target[test_target != 0])
        out[slug] = {
            "level": level,
            "unchanged_share_validation": float(np.mean(val_target == 0)),
            "move_log_halfwidth": halfwidth,
            "unchanged_share_test": float(np.mean(test_target == 0)) if len(test_target) else None,
            "move_coverage_test": float(np.mean(test_moved <= halfwidth)) if len(test_moved) else None,
            "test_reports": int(len(test_target)),
            "test_moves": int(len(test_moved)),
        }
    return out


def score(actual, point, lower, upper):
    actual = np.asarray(actual, dtype=float)
    error = np.abs(actual - point)
    return {
        "observations": int(len(actual)),
        "mae_pkr_per_40kg": float(error.mean() * KG_PER_MAUND),
        "rmse_pkr_per_40kg": float(np.sqrt(np.mean((actual - point) ** 2)) * KG_PER_MAUND),
        "wape_percent": float(error.sum() / np.abs(actual).sum() * 100),
        "mape_percent": float(np.mean(error / actual) * 100),
        "interval_level": INTERVAL_LEVEL,
        "interval_coverage": float(np.mean((actual >= lower) & (actual <= upper))),
        "mean_interval_width_pct": float(np.mean((upper - lower) / point) * 100),
    }


def evaluate(samples, mask, predictions, schema, cqr, halfwidth, policy):
    """Score every variant and persistence per crop and for the app's series."""
    idx = np.flatnonzero(mask)
    anchor = samples["anchor"][idx].astype(float)
    actual = anchor * np.exp(samples["target"][idx])
    crops = np.asarray(schema["crop"])[samples["crop"][idx]]
    commodities = np.asarray(schema["commodity_slug"])[samples["commodity"][idx]]
    hw = np.array([halfwidth.get(c, np.nan) for c in crops])
    groups = {f"crop:{c}": crops == c for c in schema["crop"]}
    groups.update({f"app:{k}": commodities == slug for k, slug in APP_SERIES.items()})
    report = {}
    for name, sel in groups.items():
        if not sel.any():
            continue
        crop = name.split(":")[1]  # app series ids match crop labels
        entry = {"persistence": score(actual[sel], anchor[sel], (anchor * np.exp(-hw))[sel], (anchor * np.exp(hw))[sel])}
        for variant, quantiles in predictions.items():
            adj = np.array([cqr[variant].get(c, 0.0) for c in crops])
            point = anchor * np.exp(quantiles[:, 1])
            lower = np.minimum(anchor * np.exp(quantiles[:, 0] - adj), point)
            upper = np.maximum(anchor * np.exp(quantiles[:, 2] + adj), point)
            entry[variant] = score(actual[sel], point[sel], lower[sel], upper[sel])
        entry["selected_method"] = policy.get(crop)
        report[name] = entry
    return report


def main():
    data = prepare_observations(pd.read_csv(DATA_PATH, low_memory=False))
    data = data.loc[data["crop"].isin(outlook.CROPS)]
    data_hash = hashlib.sha256(DATA_PATH.read_bytes()).hexdigest()
    weather_data = pd.read_csv(WEATHER_PATH, parse_dates=["date"])
    weather_hash = hashlib.sha256(WEATHER_PATH.read_bytes()).hexdigest()
    weather_tables = {crop: weather.anomaly_table(weather_data, crop) for crop in weather.CROP_BELTS}
    schema = {key: sorted(data[key].astype(str).unique().tolist()) for key in ("market_slug", "commodity_slug", "crop")}
    sizes = (len(schema["market_slug"]), len(schema["commodity_slug"]), len(schema["crop"]))
    samples = build_samples(data, schema, weather_tables)
    dates = pd.DatetimeIndex(samples["date"])
    served = samples["span"] <= MAX_INPUT_SPAN_DAYS
    train_a = np.asarray(dates < VALIDATION_START)
    validation = np.asarray((dates >= VALIDATION_START) & (dates < TEST_START)) & served
    train_b = np.asarray(dates < TEST_START)
    test = np.asarray(dates >= TEST_START) & served
    print(f"samples={len(dates):,} train_a={train_a.sum():,} validation={validation.sum():,} test={test.sum():,}", flush=True)

    # Persistence calibration and the movement statement need no model.
    crops_val = np.asarray(schema["crop"])[samples["crop"][validation]]
    target_val = samples["target"][validation]
    anchor_val = samples["anchor"][validation].astype(float)
    actual_val = anchor_val * np.exp(target_val)
    base_error = np.abs(actual_val - anchor_val)
    series_val = samples["market"][validation] * 1000 + samples["commodity"][validation]
    halfwidth = {crop: conformal_quantile(np.abs(target_val[crops_val == crop])) for crop in schema["crop"] if (crops_val == crop).any()}
    movement = movement_calibration(samples, validation, test, schema)

    # Stage A: each variant, early stopping, calibration, and the evidence for selection.
    inputs, best_epoch, cqr, evidence, val_predictions, history = {}, {}, {}, {}, {}, {}
    for variant, config in CANDIDATES.items():
        inputs[variant] = candidate_inputs(samples, config)
        model, best_epoch[variant], history[f"{variant}:a"] = fit(inputs[variant], train_a, sizes, MAX_EPOCHS, validation, variant)
        q = predict(model, inputs[variant], validation)
        val_predictions[variant] = q
        cqr[variant], evidence[variant] = {}, {}
        for crop in halfwidth:
            sel = crops_val == crop
            scores = np.maximum(q[sel, 0] - target_val[sel], target_val[sel] - q[sel, 2])
            cqr[variant][crop] = conformal_quantile(scores)
            model_error = np.abs(actual_val[sel] - anchor_val[sel] * np.exp(q[sel, 1]))
            improvement, lower_bound = bootstrap_improvement(base_error[sel], model_error, series_val[sel])
            evidence[variant][crop] = {
                "mae_pkr_per_40kg": float(model_error.mean() * KG_PER_MAUND),
                "persistence_mae_pkr_per_40kg": float(base_error[sel].mean() * KG_PER_MAUND),
                "relative_mae_improvement": improvement,
                "improvement_lower_95": lower_bound,
            }
        print(json.dumps({"variant": variant, "best_epoch": best_epoch[variant], "evidence": evidence[variant]}), flush=True)

    policy, served_variant, selection = {}, {}, {}
    for crop in halfwidth:
        passing = {v: e[crop] for v, e in evidence.items() if e[crop]["improvement_lower_95"] > 0}
        choice = max(passing, key=lambda v: passing[v]["relative_mae_improvement"]) if passing else None
        policy[crop] = "cnn_lstm" if choice else "last_observation"
        if choice:
            served_variant[crop] = choice
        best_variant = max(evidence, key=lambda v: evidence[v][crop]["relative_mae_improvement"])
        selection[crop] = {
            "selected": policy[crop],
            "variant": choice,
            "best_variant": best_variant,
            **{k: evidence[best_variant][crop][k] for k in ("relative_mae_improvement", "improvement_lower_95")},
            "rule": "serve a CNN-LSTM variant only if the one-sided 95% series-bootstrap lower bound of its MAE improvement over persistence is above 0",
            "variants": {v: evidence[v][crop] for v in evidence},
        }
    validation_report = evaluate(samples, validation, val_predictions, schema, cqr, halfwidth, policy)
    print(json.dumps({"policy": policy, "variants": served_variant}), flush=True)

    # Stage B: refit every variant before the test period; score all of them on it.
    test_predictions = {}
    for variant in CANDIDATES:
        model, _, history[f"{variant}:b"] = fit(inputs[variant], train_b, sizes, best_epoch[variant], label=variant)
        test_predictions[variant] = predict(model, inputs[variant], test)
    test_report = evaluate(samples, test, test_predictions, schema, cqr, halfwidth, policy)
    print(json.dumps({k: {m: v[m]["mae_pkr_per_40kg"] for m in v if m != "selected_method"} for k, v in test_report.items()}, indent=2), flush=True)

    # Stage C: refit the served variants on everything.
    ARTIFACT_DIR.mkdir(parents=True, exist_ok=True)
    created = datetime.now(timezone.utc).isoformat(timespec="seconds")
    for stale in ARTIFACT_DIR.glob("cnn_lstm_*.pt"):
        stale.unlink()
    checkpoints = {}
    for variant in sorted(set(served_variant.values())):
        model, _, history[f"{variant}:c"] = fit(inputs[variant], np.ones(len(dates), dtype=bool), sizes, best_epoch[variant], label=variant)
        path = ARTIFACT_DIR / f"cnn_lstm_{variant}.pt"
        torch.save({
            "state_dict": model.state_dict(), "schema": schema, "sizes": sizes, "variant": variant,
            "config": CANDIDATES[variant], "sequence_channels": inputs[variant]["sequence"].shape[2],
            "static_features": inputs[variant]["static"].shape[1], "sequence_length": SEQUENCE_LENGTH,
            "epochs": best_epoch[variant], "created_at_utc": created,
        }, path)
        checkpoints[variant] = {"file": path.name, "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}
    test_end = str(dates[test].max().date()) if test.any() else None

    def served_coverage(crop):
        method_key = served_variant.get(crop, "persistence")
        return test_report[f"crop:{crop}"][method_key]["interval_coverage"] if f"crop:{crop}" in test_report else None

    bundle = {
        "model_name": "amis_punjab_price_forecast_policy_v3",
        "created_at_utc": created,
        "training_range": {"start": str(dates.min().date()), "end": str(dates.max().date())},
        "training_data_sha256": data_hash,
        "weather_data_sha256": weather_hash,
        "forecast_policy": policy,
        "cnn_lstm_variant": served_variant,
        "cnn_lstm_checkpoints": checkpoints,
        "cnn_lstm_cqr_log_adjustment": {crop: cqr[v][crop] for crop, v in served_variant.items()},
        "interval_level": INTERVAL_LEVEL,
        "persistence_log_halfwidth": halfwidth,
        "test_period": {"start": TEST_START, "end": test_end},
        "test_interval_coverage": {crop: served_coverage(crop) for crop in policy},
        "max_input_span_days": MAX_INPUT_SPAN_DAYS,
        "movement": movement,
    }
    joblib.dump(bundle, ARTIFACT_DIR / "price_forecaster.joblib", compress=3)
    evaluation = {
        "model": bundle["model_name"],
        "created_at_utc": created,
        "training_data": str(DATA_PATH.relative_to(ROOT)),
        "training_data_sha256": data_hash,
        "weather_data": str(WEATHER_PATH.relative_to(ROOT)),
        "weather_data_sha256": weather_hash,
        "design": {
            "target": "next reported AMIS fair-quality price for a market and commodity",
            "variants": {
                "base": "own last 20 reports and gaps",
                "cross": "base + Punjab price index channel and cross-market static features " + ", ".join(market_features.STATIC_NAMES),
                "cross_weather": "cross + NASA POWER belt anomalies " + ", ".join(weather.FEATURE_NAMES)
                                 + f" (window ends {weather.WEATHER_LAG_DAYS} days before the forecast date)",
            },
            "splits": {
                "stage_a_train": f"< {VALIDATION_START}",
                "validation": f"{VALIDATION_START} to {TEST_START} (early stopping, variant selection, interval calibration)",
                "test": f"{TEST_START} to {test_end} (untouched; models refit on data before {TEST_START})",
                "serving": "selected variants refit on all reports",
            },
            "served_population": f"21 input reports span <= {MAX_INPUT_SPAN_DAYS} days",
            "interval": f"{int(INTERVAL_LEVEL * 100)}%: CQR-calibrated CNN-LSTM quantiles; persistence uses a relative residual quantile",
            "walk_forward": "each prediction uses only reports (and weather published) before its target date",
        },
        "architecture": "Conv1D(channels->16)->Conv1D(16->16)->LSTM(16->32)->embeddings+static features->p10/p50/p90 head",
        "best_epoch": best_epoch,
        "training_device": str(device()),
        "samples": {"stage_a_train": int(train_a.sum()), "validation": int(validation.sum()), "test": int(test.sum())},
        "policy": policy,
        "served_variant": served_variant,
        "selection": selection,
        "calibration": {"cnn_lstm_cqr_log_adjustment": cqr, "persistence_log_halfwidth": halfwidth},
        "movement": movement,
        "validation": validation_report,
        "test": test_report,
        "training_history": history,
    }
    (ARTIFACT_DIR / "forecast_evaluation.json").write_text(json.dumps(evaluation, indent=2), encoding="utf-8")
    print(f"Wrote {ARTIFACT_DIR / 'price_forecaster.joblib'}, {', '.join(c['file'] for c in checkpoints.values()) or 'no CNN-LSTM checkpoint (persistence served)'}, "
          f"{ARTIFACT_DIR / 'forecast_evaluation.json'}")


if __name__ == "__main__":
    main()
