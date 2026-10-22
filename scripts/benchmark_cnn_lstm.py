#!/usr/bin/env python3
"""Train and temporally evaluate the report-required probabilistic CNN-LSTM."""
import json
import hashlib
import sys
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
import pandas as pd
import torch
from torch import nn
from torch.utils.data import DataLoader, TensorDataset
from sklearn.metrics import mean_absolute_error, mean_squared_error

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from kisaanmadad.cnn_lstm import CNNLSTMQuantile  # noqa: E402
from kisaanmadad.forecasting import prepare_observations  # noqa: E402

DATA_PATH = ROOT / "data/processed/mandi_prices_2010_2026.csv"
ARTIFACT_DIR = ROOT / "artifacts"
VALIDATION_YEAR = 2025
SEQUENCE_LENGTH = 20
EPOCHS = 8
BATCH_SIZE = 1024
QUANTILES = torch.tensor([0.10, 0.50, 0.90])


def build_samples(frame, schema):
    data = prepare_observations(frame)
    market_code = {value: i for i, value in enumerate(schema["market_slug"])}
    commodity_code = {value: i for i, value in enumerate(schema["commodity_slug"])}
    crop_code = {value: i for i, value in enumerate(schema["crop"])}
    pieces = {key: [] for key in ("sequence", "market", "commodity", "crop", "season", "target", "anchor", "date")}
    for (market, commodity), group in data.groupby(["market_slug", "commodity_slug"], sort=False, observed=True):
        group = group.sort_values("date")
        prices = group["fqp_pkr_per_kg"].to_numpy(dtype=np.float32)
        dates = group["date"].to_numpy(dtype="datetime64[D]")
        n = len(prices)
        if n <= SEQUENCE_LENGTH:
            continue
        windows = np.lib.stride_tricks.sliding_window_view(prices[:-1], SEQUENCE_LENGTH)
        anchor = windows[:, -1]
        target = prices[SEQUENCE_LENGTH:]
        log_relative = np.log(windows / anchor[:, None])
        gaps = np.r_[0.0, np.diff(dates).astype("timedelta64[D]").astype(np.float32)]
        gap_windows = np.lib.stride_tricks.sliding_window_view(gaps[:-1], SEQUENCE_LENGTH)
        normalized_gaps = np.log1p(np.clip(gap_windows, 0, 365)) / np.log1p(365.0)
        sequence = np.stack((log_relative, normalized_gaps), axis=2)
        forecast_dates = dates[SEQUENCE_LENGTH - 1:-1] + np.timedelta64(1, "D")
        day_of_year = pd.DatetimeIndex(forecast_dates).day_of_year.to_numpy()
        season = np.column_stack((
            np.sin(2 * np.pi * day_of_year / 365.25),
            np.cos(2 * np.pi * day_of_year / 365.25),
        )).astype(np.float32)
        target_dates = dates[SEQUENCE_LENGTH:]
        size = len(target)
        pieces["sequence"].append(sequence.astype(np.float32))
        pieces["market"].append(np.full(size, market_code[str(market)], dtype=np.int64))
        pieces["commodity"].append(np.full(size, commodity_code[str(commodity)], dtype=np.int64))
        pieces["crop"].append(np.full(size, crop_code[str(group["crop"].iloc[0])], dtype=np.int64))
        pieces["season"].append(season)
        pieces["target"].append(np.log(target / anchor).astype(np.float32))
        pieces["anchor"].append(anchor)
        pieces["date"].append(target_dates)
    return {key: np.concatenate(value) for key, value in pieces.items() if value}


def quantile_loss(prediction, target):
    errors = target[:, None] - prediction
    qs = QUANTILES.to(device=prediction.device, dtype=prediction.dtype)[None, :]
    return torch.maximum(qs * errors, (qs - 1) * errors).mean()


def fit_model(samples, train_mask, sizes, *, epochs=EPOCHS):
    tensors = [
        torch.from_numpy(samples[key][train_mask])
        for key in ("sequence", "market", "commodity", "crop", "season", "target")
    ]
    loader = DataLoader(TensorDataset(*tensors), batch_size=BATCH_SIZE, shuffle=True, num_workers=0)
    device = torch.device("mps" if torch.backends.mps.is_available() else "cpu")
    model = CNNLSTMQuantile(*sizes).to(device)
    optimizer = torch.optim.AdamW(model.parameters(), lr=0.0015, weight_decay=1e-4)
    model.train()
    for epoch in range(epochs):
        losses = []
        for batch in loader:
            sequence, market, commodity, crop, season, target = [item.to(device) for item in batch]
            optimizer.zero_grad(set_to_none=True)
            prediction = model(sequence, market, commodity, crop, season)
            loss = quantile_loss(prediction, target)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            losses.append(float(loss.detach().cpu()))
        print(f"epoch {epoch + 1}/{epochs}: pinball_loss={np.mean(losses):.6f}", flush=True)
    return model.cpu(), str(device)


def predict(model, samples, mask):
    device = torch.device("mps" if torch.backends.mps.is_available() else "cpu")
    model = model.to(device).eval()
    result = []
    with torch.no_grad():
        for start in range(0, int(mask.sum()), 4096):
            indices = np.flatnonzero(mask)[start:start + 4096]
            batch = [torch.from_numpy(samples[key][indices]).to(device) for key in ("sequence", "market", "commodity", "crop", "season")]
            result.append(model(*batch).cpu().numpy())
    return np.concatenate(result)


def score(actual, point, lower, upper, baseline):
    return {
        "observations": int(len(actual)),
        "mae_pkr_per_kg": float(mean_absolute_error(actual, point)),
        "rmse_pkr_per_kg": float(np.sqrt(mean_squared_error(actual, point))),
        "wape_percent": float(np.abs(actual - point).sum() / np.abs(actual).sum() * 100),
        "interval_coverage_80": float(np.mean((actual >= lower) & (actual <= upper))),
        "mean_interval_width_pkr_per_kg": float(np.mean(upper - lower)),
        "last_observation_baseline_mae_pkr_per_kg": float(mean_absolute_error(actual, baseline)),
        "last_observation_baseline_wape_percent": float(np.abs(actual - baseline).sum() / np.abs(actual).sum() * 100),
    }


def main():
    torch.manual_seed(42)
    np.random.seed(42)
    data = pd.read_csv(DATA_PATH, low_memory=False)
    clean = prepare_observations(data)
    schema = {key: sorted(clean[key].astype(str).unique().tolist()) for key in ("market_slug", "commodity_slug", "crop")}
    samples = build_samples(clean, schema)
    dates = pd.to_datetime(samples["date"])
    train_mask = dates < f"{VALIDATION_YEAR}-01-01"
    validation_mask = (dates >= f"{VALIDATION_YEAR}-01-01") & (dates < f"{VALIDATION_YEAR + 1}-01-01")
    sizes = (len(schema["market_slug"]), len(schema["commodity_slug"]), len(schema["crop"]))
    model, device = fit_model(samples, train_mask, sizes)
    quantiles = predict(model, samples, validation_mask)
    indexes = np.flatnonzero(validation_mask)
    anchor = samples["anchor"][indexes]
    actual = anchor * np.exp(samples["target"][indexes])
    lower, point, upper = (anchor * np.exp(quantiles[:, i]) for i in range(3))
    report = {
        "model": "cnn_lstm_quantile_v1",
        "architecture": "Conv1D(2->16)->Conv1D(16->16)->LSTM(16->32)->market/commodity/crop embeddings->quantile head",
        "target": "next reported observation log change from last price",
        "quantiles": [0.10, 0.50, 0.90],
        "sequence_length_observations": SEQUENCE_LENGTH,
        "validation_year": VALIDATION_YEAR,
        "training_data": str(DATA_PATH.relative_to(ROOT)),
        "training_data_sha256": hashlib.sha256(DATA_PATH.read_bytes()).hexdigest(),
        "training_samples": int(train_mask.sum()),
        "validation_samples": int(validation_mask.sum()),
        "training_device": device,
        "metrics": score(actual, point, lower, upper, anchor),
        "by_crop": {},
    }
    for crop in schema["crop"]:
        crop_idx = np.flatnonzero(validation_mask & (samples["crop"] == schema["crop"].index(crop)))
        if len(crop_idx):
            local = np.searchsorted(indexes, crop_idx)
            y = anchor[local] * np.exp(samples["target"][crop_idx])
            lo, mid, hi = (anchor[local] * np.exp(quantiles[local, i]) for i in range(3))
            report["by_crop"][crop] = score(y, mid, lo, hi, anchor[local])
    ARTIFACT_DIR.mkdir(parents=True, exist_ok=True)
    final_model, final_device = fit_model(samples, np.ones(len(samples["date"]), dtype=bool), sizes)
    torch.save({"state_dict": final_model.state_dict(), "schema": schema, "sizes": sizes,
                "sequence_length": SEQUENCE_LENGTH, "training_range": [str(pd.Timestamp(dates.min()).date()), str(pd.Timestamp(dates.max()).date())],
                "training_device": final_device, "created_at_utc": datetime.now(timezone.utc).isoformat()},
               ARTIFACT_DIR / "cnn_lstm_forecaster.pt")
    (ARTIFACT_DIR / "cnn_lstm_evaluation_2025.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
