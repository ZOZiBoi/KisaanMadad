"""FastAPI service for KisaanMadad: auth, profile, and mandi price forecasts."""

from contextlib import asynccontextmanager
from datetime import datetime, timezone
import logging
import os
import threading

from fastapi import APIRouter, FastAPI, HTTPException, Request
from fastapi.middleware.gzip import GZipMiddleware

from . import auth, live_weather, planning, prices, refresh
from .config import settings
from .db import init_db
from .errors import install_error_handlers
from .forecasting import forecast_next_observation

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
log = logging.getLogger("kisaanmadad.api")
VERSION = "1.1.0"


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Load the model and clean history once when the service starts."""
    if not settings.model_path.is_file():
        raise RuntimeError(f"Model bundle not found: {settings.model_path}")
    if not settings.history_path.is_file():
        raise RuntimeError(
            f"Price history not found: {settings.history_path}. Set KISAANMADAD_HISTORY_CSV "
            "to a clean AMIS CSV or connect the route to the backend price store."
        )
    if not os.environ.get("KISAANMADAD_JWT_SECRET"):
        log.warning("KISAANMADAD_JWT_SECRET is unset; tokens are invalidated on every restart")
    init_db()
    app.state.store = prices.PriceStore(settings.model_path, settings.history_path)
    store = app.state.store

    def warm_up():
        store.refresh_weather()
        store.warm()

    threading.Thread(target=warm_up, name="forecast-warmup", daemon=True).start()
    stop_refresh = refresh.start(app)
    yield
    if stop_refresh is not None:
        stop_refresh.set()
    app.state.store = None


app = FastAPI(
    title="KisaanMadad API",
    description="Email-OTP auth, policymaker profile, and AMIS Punjab mandi price forecasts.",
    version=VERSION,
    lifespan=lifespan,
)
app.add_middleware(GZipMiddleware, minimum_size=1000)
install_error_handlers(app)

v1 = APIRouter(prefix="/api/v1")
v1.include_router(auth.router)
v1.include_router(prices.router)
v1.include_router(live_weather.router)
v1.include_router(planning.router)


@v1.get("/health")
@app.get("/health")
def health(request: Request):
    """Readiness check for deployment probes."""
    store = getattr(request.app.state, "store", None)
    return {
        "status": "ok" if store is not None else "starting",
        "data_as_of": str(store.data_end.date()) if store is not None else None,
        "refresh": getattr(request.app.state, "refresh", None),
        "version": VERSION,
        "demo_mode": settings.demo_mode,
        "time": datetime.now(timezone.utc).isoformat(timespec="seconds"),
    }


app.include_router(v1)


@app.get("/v1/markets/{market_slug}/commodities/{commodity_slug}/forecast")
def get_next_observation_forecast(market_slug: str, commodity_slug: str, request: Request):
    """Return the current policy's next-reported-observation forecast (PKR/kg)."""
    selected = request.app.state.store.series.get((market_slug, commodity_slug))
    if selected is None:
        raise HTTPException(status_code=404, detail="No clean AMIS history for this market and commodity")
    try:
        return forecast_next_observation(
            request.app.state.store.bundle,
            selected,
            market_slug=market_slug,
            commodity_slug=commodity_slug,
        )
    except ValueError as error:
        raise HTTPException(status_code=422, detail=str(error)) from error
