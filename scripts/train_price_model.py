#!/usr/bin/env python3
"""Evaluate and train the initial pooled mandi price forecaster."""
import json
import hashlib
import sys
from datetime import datetime, timezone
from pathlib import Path

import numpy as np
import pandas as pd
import sklearn
from sklearn.ensemble import HistGradientBoostingRegressor
from sklearn.metrics import mean_absolute_error, mean_squared_error

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from kisaanmadad.forecasting import (  # noqa: E402
    CATEGORICAL_FEATURES,
    FEATURES,
    apply_categories,
    categorical_schema,
    make_features,
    prepare_observations,
)

DATA_PATH = ROOT / "data/processed/mandi_prices_2010_2026.csv"
VALIDATION_YEAR = 2025
ARTIFACT_DIR = ROOT / "artifacts"


def metrics(actual, predicted):
    actual = np.asarray(actual, dtype=float)
    predicted = np.asarray(predicted, dtype=float)
    return {
        "observations": int(len(actual)),
        "mae_pkr_per_kg": float(mean_absolute_error(actual, predicted)),
        "rmse_pkr_per_kg": float(np.sqrt(mean_squared_error(actual, predicted))),
        "wape_percent": float(np.abs(actual - predicted).sum() / np.abs(actual).sum() * 100),
        "mean_absolute_percentage_error_percent": float(np.mean(np.abs((actual - predicted) / actual)) * 100),
    }


def interval_metrics(actual, predicted, residuals, confidence=0.90):
    half_width = float(np.quantile(np.abs(residuals), confidence, method="higher"))
    lower = np.maximum(0, np.asarray(predicted, dtype=float) - half_width)
    upper = np.asarray(predicted, dtype=float) + half_width
    actual = np.asarray(actual, dtype=float)
    return {
        "confidence_level": confidence,
        "absolute_residual_quantile_pkr_per_kg": half_width,
        "empirical_coverage": float(np.mean((actual >= lower) & (actual <= upper))),
        "mean_interval_width_pkr_per_kg": float(np.mean(upper - lower)),
    }


def build_model():
    return HistGradientBoostingRegressor(
        loss="squared_error",
        learning_rate=0.08,
        max_iter=180,
        max_leaf_nodes=31,
        min_samples_leaf=30,
        l2_regularization=2.0,
        categorical_features="from_dtype",
        random_state=42,
    )


def main():
    if not DATA_PATH.exists():
        raise SystemExit(f"Cleaned dataset not found: {DATA_PATH}")
    raw = pd.read_csv(DATA_PATH, low_memory=False)
    feature_data = make_features(raw)
    feature_data["date"] = pd.to_datetime(feature_data["date"])
    usable = feature_data.dropna(subset=["lag_1"]).copy()
    train = usable.loc[usable.date < f"{VALIDATION_YEAR}-01-01"].copy()
    validation = usable.loc[(usable.date >= f"{VALIDATION_YEAR}-01-01") & (usable.date < f"{VALIDATION_YEAR + 1}-01-01")].copy()
    if train.empty or validation.empty:
        raise SystemExit("Need usable observations both before 2023 and in 2023 for the configured temporal evaluation")

    # A walk-forward next-observation evaluation: each prediction uses prior
    # observed AMIS values, including earlier actual 2023 values, never its target.
    eval_schema = categorical_schema(train)
    model = build_model()
    model.fit(apply_categories(train[FEATURES], eval_schema), train["target_log_change"])
    prediction = validation["naive_price"].to_numpy(dtype=float) * np.exp(
        model.predict(apply_categories(validation[FEATURES], eval_schema))
    )
    actual = validation["fqp_pkr_per_kg"].to_numpy(dtype=float)
    naive = validation["naive_price"].to_numpy(dtype=float)
    evaluation = {
        "validation_period": {"start": f"{VALIDATION_YEAR}-01-01", "end": f"{VALIDATION_YEAR}-12-31"},
        "evaluation_design": "walk_forward_next_reported_observation; prior actual reported observations are available for each validation prediction",
        "training_rows": int(len(train)),
        "validation_rows": int(len(validation)),
        "overall": {"model": metrics(actual, prediction), "last_observation_baseline": metrics(actual, naive)},
        "by_crop": {},
    }
    forecast_policy = {}
    residual_intervals = {}
    baseline_residual_intervals = {}
    for crop, indexes in validation.groupby("crop", observed=True).groups.items():
        idx = validation.index.get_indexer(indexes)
        crop_actual = actual[idx]
        crop_prediction = prediction[idx]
        crop_naive = naive[idx]
        candidate_metrics = metrics(crop_actual, crop_prediction)
        baseline_metrics = metrics(crop_actual, crop_naive)
        selected_method = "gradient_boosting" if (
            candidate_metrics["mae_pkr_per_kg"] <= baseline_metrics["mae_pkr_per_kg"]
            and candidate_metrics["wape_percent"] <= baseline_metrics["wape_percent"]
        ) else "last_observation"
        selected_prediction = crop_prediction if selected_method == "gradient_boosting" else crop_naive
        residual = crop_actual - selected_prediction
        interval = interval_metrics(crop_actual, selected_prediction, residual)
        baseline_interval = interval_metrics(crop_actual, crop_naive, crop_actual - crop_naive)
        baseline_residual_intervals[str(crop)] = {
            "confidence_level": baseline_interval["confidence_level"],
            "absolute_residual_quantile_pkr_per_kg": baseline_interval["absolute_residual_quantile_pkr_per_kg"],
            "calibration_observations": int(len(crop_actual)),
            "validation_year": VALIDATION_YEAR,
            "empirical_coverage": baseline_interval["empirical_coverage"],
        }
        forecast_policy[str(crop)] = selected_method
        residual_intervals[str(crop)] = {
            "confidence_level": interval["confidence_level"],
            "absolute_residual_quantile_pkr_per_kg": interval["absolute_residual_quantile_pkr_per_kg"],
            "calibration_observations": int(len(residual)),
            "validation_year": VALIDATION_YEAR,
            "empirical_coverage": interval["empirical_coverage"],
        }
        evaluation["by_crop"][str(crop)] = {
            "model": candidate_metrics,
            "last_observation_baseline": baseline_metrics,
            "selected_method": selected_method,
            "selected_method_interval": interval,
        }

    overall_residual = actual - naive
    overall_interval = interval_metrics(actual, naive, overall_residual)
    residual_intervals["__overall__"] = {
        "confidence_level": overall_interval["confidence_level"],
        "absolute_residual_quantile_pkr_per_kg": overall_interval["absolute_residual_quantile_pkr_per_kg"],
        "calibration_observations": int(len(overall_residual)),
        "validation_year": VALIDATION_YEAR,
        "empirical_coverage": overall_interval["empirical_coverage"],
    }

    cnn_report_path = ARTIFACT_DIR / f"cnn_lstm_evaluation_{VALIDATION_YEAR}.json"
    cnn_lstm_coverage = {}
    if cnn_report_path.exists():
        cnn_report = json.loads(cnn_report_path.read_text(encoding="utf-8"))
        current_data_hash = hashlib.sha256(DATA_PATH.read_bytes()).hexdigest()
        if cnn_report.get("training_data_sha256") != current_data_hash:
            raise SystemExit("CNN-LSTM evaluation does not match the current cleaned dataset; rerun scripts/benchmark_cnn_lstm.py first.")
        for crop, crop_report in cnn_report.get("by_crop", {}).items():
            cnn_metrics = crop_report
            cnn_lstm_coverage[crop] = cnn_metrics["interval_coverage_80"]
            base_metrics = {
                "mae_pkr_per_kg": cnn_metrics["last_observation_baseline_mae_pkr_per_kg"],
                "wape_percent": cnn_metrics["last_observation_baseline_wape_percent"],
            }
            cnn_beats_base = (
                cnn_metrics["mae_pkr_per_kg"] <= base_metrics.get("mae_pkr_per_kg", float("inf"))
                and cnn_metrics["wape_percent"] <= base_metrics.get("wape_percent", float("inf"))
            )
            if cnn_beats_base:
                forecast_policy[crop] = "cnn_lstm"
                evaluation["by_crop"].setdefault(crop, {})["selected_method_interval"] = {
                    "confidence_level": 0.80,
                    "empirical_coverage": cnn_metrics["interval_coverage_80"],
                    "mean_interval_width_pkr_per_kg": cnn_metrics["mean_interval_width_pkr_per_kg"],
                }
            evaluation["by_crop"].setdefault(crop, {})["selected_method"] = forecast_policy.get(crop, "last_observation")
            evaluation["by_crop"][crop]["cnn_lstm"] = cnn_metrics
        evaluation["cnn_lstm_model"] = cnn_report.get("model")
        evaluation["cnn_lstm_validation_samples"] = cnn_report.get("validation_samples")

    # Refit the candidate artifacts using all eligible observations through the latest export.
    final_frame = usable.loc[usable.date < f"{usable.date.max().year + 1}-01-01"].copy()
    schema = categorical_schema(final_frame)
    final_model = build_model()
    final_model.fit(apply_categories(final_frame[FEATURES], schema), final_frame["target_log_change"])
    ARTIFACT_DIR.mkdir(parents=True, exist_ok=True)
    import joblib

    cnn_checkpoint_path = ARTIFACT_DIR / "cnn_lstm_forecaster.pt"
    cnn_checkpoint_hash = hashlib.sha256(cnn_checkpoint_path.read_bytes()).hexdigest() if cnn_checkpoint_path.exists() else None
    bundle = {
        "model": final_model,
        "category_schema": schema,
        "features": FEATURES,
        "target_transform": "natural_log_of_next_price_over_last_observed_price",
        "training_range": {"start": str(final_frame.date.min().date()), "end": str(final_frame.date.max().date())},
        "training_rows": int(len(final_frame)),
        "sklearn_version": sklearn.__version__,
        "created_at_utc": datetime.now(timezone.utc).isoformat(),
        "model_name": "amis_punjab_price_forecast_policy_v1",
        "cnn_lstm_checkpoint_sha256": cnn_checkpoint_hash,
        "forecast_policy": forecast_policy,
        "residual_intervals": residual_intervals,
        "baseline_residual_intervals": baseline_residual_intervals,
        "cnn_lstm_validation_coverage": cnn_lstm_coverage,
    }
    joblib.dump(bundle, ARTIFACT_DIR / "price_forecaster.joblib", compress=3)
    evaluation["model"] = bundle["model_name"]
    evaluation["training_data"] = str(DATA_PATH.relative_to(ROOT))
    evaluation["training_rows_final"] = int(len(final_frame))
    evaluation["forecast_policy"] = forecast_policy
    evaluation["sklearn_version"] = sklearn.__version__
    evaluation["created_at_utc"] = bundle["created_at_utc"]
    (ARTIFACT_DIR / f"evaluation_{VALIDATION_YEAR}.json").write_text(json.dumps(evaluation, indent=2), encoding="utf-8")
    print(json.dumps(evaluation, indent=2))
    print(f"Model artifact: {ARTIFACT_DIR / 'price_forecaster.joblib'}")


if __name__ == "__main__":
    main()
