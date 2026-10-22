"""FastAPI service for the KisaanMadad mandi price forecasting pipeline."""

from contextlib import asynccontextmanager
import os
from pathlib import Path

import pandas as pd
from fastapi import FastAPI, HTTPException, Request

from .forecasting import forecast_next_observation, load_bundle, prepare_observations

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_MODEL_PATH = ROOT / "artifacts" / "price_forecaster.joblib"
DEFAULT_HISTORY_PATH = ROOT / "data" / "processed" / "mandi_prices_2010_2026.csv"


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Load the model and clean history once when the service starts."""
    model_path = Path(os.environ.get("KISAANMADAD_MODEL_PATH", DEFAULT_MODEL_PATH))
    history_path = Path(os.environ.get("KISAANMADAD_HISTORY_CSV", DEFAULT_HISTORY_PATH))
    if not model_path.is_file():
        raise RuntimeError(f"Model bundle not found: {model_path}")
    if not history_path.is_file():
        raise RuntimeError(
            f"Price history not found: {history_path}. Set KISAANMADAD_HISTORY_CSV "
            "to a clean AMIS CSV or connect the route to the backend price store."
        )

    app.state.bundle = load_bundle(model_path)
    # Keep only the fields required by inference; the CSV is read once per process.
    history = prepare_observations(pd.read_csv(history_path, low_memory=False))
    app.state.history_index = {
        (str(market), str(commodity)): group
        for (market, commodity), group in history.groupby(["market_slug", "commodity_slug"], sort=False)
    }
    app.state.history_path = str(history_path)
    yield
    app.state.bundle = None
    app.state.history_index = None


app = FastAPI(
    title="KisaanMadad Price Forecast API",
    description="Probabilistic next-reported-observation forecasts from AMIS Punjab mandi prices.",
    version="1.0.0",
    lifespan=lifespan,
)


@app.get("/health")
def health(request: Request):
    """Readiness check for deployment probes."""
    return {
        "status": "ok" if getattr(request.app.state, "bundle", None) is not None else "starting",
        "service": "kisaanmadad-price-forecast",
    }


@app.get("/v1/markets/{market_slug}/commodities/{commodity_slug}/forecast")
def get_forecast(market_slug: str, commodity_slug: str, request: Request):
    """Return the current policy forecast for a market and commodity."""
    selected = request.app.state.history_index.get((market_slug, commodity_slug))
    if selected is None:
        raise HTTPException(status_code=404, detail="No clean AMIS history for this market and commodity")
    try:
        return forecast_next_observation(
            request.app.state.bundle,
            selected,
            market_slug=market_slug,
            commodity_slug=commodity_slug,
        )
    except ValueError as error:
        raise HTTPException(status_code=422, detail=str(error)) from error
