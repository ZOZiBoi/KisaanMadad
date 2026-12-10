"""Price history, next-report forecasts, and model-insight routes.

Everything served here is either an AMIS report or a tested model output:

- History returns every AMIS report in the window after sanitization (kisaanmadad/sanitize.py).
  Repaired reports carry their source value and the reason. Excluded reports are returned
  flagged, with the reason, and never enter trends, statistics or the model. Nothing is
  interpolated; reporting gaps stay gaps.
- Forecasts cover only the next reported observation, the horizon the model was tested on.

All prices leaving this module are PKR per 40 kg (maund), the unit the app displays.
"""
from datetime import date, datetime, timezone
import json
import logging
import threading
from zoneinfo import ZoneInfo

import numpy as np
import pandas as pd
from fastapi import APIRouter, Depends, Query, Request

from .auth import current_user
from .config import ROOT
from .errors import ApiError
from . import confidence as trust
from . import insights as insight_text
from . import market_features, weather
from .outlook import OutlookService
from .forecasting import forecast_next_observation, load_bundle, prepare_observations

log = logging.getLogger("kisaanmadad.prices")
router = APIRouter()

KG_PER_MAUND = 40
LOCAL_TZ = ZoneInfo("Asia/Karachi")
STALE_AFTER_DAYS = 2
# A mandi is listed for a commodity only if AMIS has reported it within this many days.
ACTIVE_WITHIN_DAYS = 30
# The CNN-LSTM reads the last 20 prices and 21 report dates. A forecast is offered only when
# those reports are recent; a series whose last 21 reports stretch back years (some mandis
# report a few times a year) would be forecast from stale prices.
MODEL_INPUT_REPORTS = 21
MAX_INPUT_SPAN_DAYS = 120
ALERT_THRESHOLD_PCT = 10.0

# A latest report this far from the previous one cannot be confirmed until the next report arrives.
UNCONFIRMED_JUMP_LOG = np.log(1.15)

# period -> (calendar months, trailing trend window in days, minimum reports for a trend value)
PERIODS = {
    "1m": (1, 7, 3),
    "6m": (6, 30, 4),
    "1y": (12, 30, 4),
}

# App commodity id -> the AMIS series that represents it.
COMMODITIES = {
    "wheat": {"label": "Wheat", "amis_slug": "wheat"},
    "cotton": {"label": "Cotton (Phutti)", "amis_slug": "seed_cotton_phutti"},
    "rice": {"label": "Rice (Basmati Super)", "amis_slug": "rice_basmati_super_new"},
    "tomato": {"label": "Tomato", "amis_slug": "tomato"},
    "onion": {"label": "Onion", "amis_slug": "onion"},
}
# Rows of the Model insights comparison: evaluation key, short label, description.
BENCHMARK_ROWS = [
    ("persistence", "Persistence", "Repeat the latest report"),
    ("base", "CNN-LSTM", "Mandi's own last 20 reports"),
    ("cross", "+ Mandis", "Adds the Punjab price index and other mandis' levels"),
    ("cross_weather", "+ Weather", "Adds NASA POWER growing-belt weather"),
]
METHOD_NAMES = {
    "cnn_lstm": "CNN-LSTM",
    "last_observation": "Persistence",
    "last_observation_fallback": "Persistence",
}
# AMIS spells some market names inconsistently; everything else is shown in title case.
MANDI_NAMES = {
    "dgkhan": "D.G. Khan",
    "ttsingh": "Toba Tek Singh",
    "rahimyarkhan": "Rahim Yar Khan",
    "sraialamgir": "Sarai Alamgir",
    "fortabas": "Fort Abbas",
    "bhakhar": "Bhakkar",
    "badomalhi": "Baddomalhi",
}
HISTORY_COLUMNS = [
    "date", "market", "market_slug", "commodity", "commodity_slug", "crop",
    "fqp", "fqp_source", "correction", "fqp_pkr_per_kg", "unit", "needs_review", "review_reason",
]
EVALUATION_PATH = ROOT / "artifacts" / "forecast_evaluation.json"
WEATHER_PATH = ROOT / "data" / "processed" / "nasa_power_daily.csv"
LOCATIONS_PATH = ROOT / "reference" / "mandi_locations.csv"
OUTLOOK_PATH = ROOT / "artifacts" / "outlook.joblib"
OUTLOOK_EVALUATION_PATH = ROOT / "artifacts" / "outlook_evaluation.json"
# Recent NASA POWER days fetched at startup so belt weather stays current between full refreshes.
WEATHER_REFRESH_DAYS = 60


def mandi_name(slug, raw):
    return MANDI_NAMES.get(slug) or str(raw).strip().capitalize()


def _maund(value):
    return None if value is None or pd.isna(value) else round(float(value) * KG_PER_MAUND, 1)


def _round(value, digits=2):
    return None if value is None or pd.isna(value) else round(float(value), digits)


def _iso(value):
    return pd.Timestamp(value).date().isoformat()


def _point(row):
    return {"date": _iso(row["date"]), "price": _maund(row["fqp_pkr_per_kg"])}


def today_local():
    return datetime.now(LOCAL_TZ).date()


def forecast_availability(series):
    """Whether the model's input window for this series is recent enough to forecast from."""
    if len(series) < MODEL_INPUT_REPORTS:
        return {
            "forecast_available": False,
            "forecast_note": f"AMIS has only {len(series)} reports for this mandi; the model needs {MODEL_INPUT_REPORTS}.",
        }
    span = (series["date"].iloc[-1] - series["date"].iloc[-MODEL_INPUT_REPORTS]).days
    if span > MAX_INPUT_SPAN_DAYS:
        start = _iso(series["date"].iloc[-MODEL_INPUT_REPORTS])
        return {
            "forecast_available": False,
            "forecast_note": (
                f"This mandi reports too rarely to forecast: its last {MODEL_INPUT_REPORTS} reports go back to {start}. "
                f"A forecast needs them within {MAX_INPUT_SPAN_DAYS} days."
            ),
        }
    return {"forecast_available": True, "forecast_note": None}


class PriceStore:
    """In-memory AMIS history plus a per-process cache of next-report forecasts."""

    def __init__(self, model_path, history_path):
        self.bundle = load_bundle(model_path)
        frame = pd.read_csv(history_path, usecols=lambda c: c in HISTORY_COLUMNS, low_memory=False, keep_default_na=False, na_values=[""])
        frame["correction"] = frame["correction"].fillna("") if "correction" in frame else ""
        # Reports the cleaner excluded are kept for display only, with their source value.
        review = frame["needs_review"].astype(str).str.casefold().isin({"true", "1", "yes"})
        excluded = frame.loc[review, ["date", "market_slug", "commodity_slug", "fqp_source", "review_reason"]].copy()
        excluded["date"] = pd.to_datetime(excluded["date"], errors="coerce")
        excluded["price_pkr_per_kg"] = pd.to_numeric(excluded["fqp_source"], errors="coerce") / 100
        self.excluded = {
            (str(m), str(c)): group.sort_values("date").reset_index(drop=True)
            for (m, c), group in excluded.dropna(subset=["date"]).groupby(["market_slug", "commodity_slug"], sort=False)
        }
        history = prepare_observations(frame)
        history["fqp_source"] = pd.to_numeric(history["fqp_source"], errors="coerce")
        self.series = {
            (str(market), str(commodity)): group.reset_index(drop=True)
            for (market, commodity), group in history.groupby(["market_slug", "commodity_slug"], sort=False)
        }
        self.data_end = history["date"].max()
        self._forecasts = {}
        self._lock = threading.Lock()
        self.evaluation = self._read_json(EVALUATION_PATH)
        self.locations = insight_text.load_locations(LOCATIONS_PATH)
        self.mandis = {commodity: self._active_mandis(meta["amis_slug"]) for commodity, meta in COMMODITIES.items()}
        # Cross-market index over every mandi, used by variants that read other markets.
        self.market_tables = market_features.commodity_tables(history)
        self.weather = pd.read_csv(WEATHER_PATH, parse_dates=["date"]) if WEATHER_PATH.is_file() else None
        self.weather_tables = self._weather_tables()
        self._weather_context = {}
        self.outlook = OutlookService(OUTLOOK_PATH, OUTLOOK_EVALUATION_PATH) if OUTLOOK_PATH.is_file() else None
        self._outlooks = {}

    def _weather_tables(self):
        if self.weather is None:
            return {}
        self.seasonal_tables = {crop: weather.seasonal_table(self.weather, crop) for crop in weather.CROP_BELTS}
        return {crop: weather.anomaly_table(self.weather, crop) for crop in weather.CROP_BELTS}

    def long_range(self, commodity, mandi_id):
        """1/3/6/12-month outlook for one mandi (cached until the weather or data refreshes)."""
        if self.outlook is None or self.weather is None:
            return None
        meta = COMMODITIES[commodity]
        key = (mandi_id, meta["amis_slug"], self.weather["date"].max(), today_local())
        if key not in self._outlooks:
            series = self.series[(mandi_id, meta["amis_slug"])]
            self._outlooks[key] = self.outlook.forecast(
                series, commodity, meta["amis_slug"], mandi_id,
                self.market_tables[meta["amis_slug"]]["index"], self.seasonal_tables[commodity], today_local(),
            )
        return self._outlooks[key]

    def refresh_weather(self):
        """Fetch the last WEATHER_REFRESH_DAYS from NASA POWER and merge them in. Failures only log:
        the stored table still serves, and forecasts that need fresher weather fall back."""
        import requests

        if self.weather is None:
            log.warning("No stored NASA POWER table; run scripts/fetch_nasa_power.py")
            return
        end = today_local()
        start = end - pd.Timedelta(days=WEATHER_REFRESH_DAYS)
        session = requests.Session()
        fresh = []
        try:
            for district in weather.DISTRICT_POINTS:
                for year in sorted({start.year, end.year}):
                    chunk_start = max(start, date(year, 1, 1))
                    chunk_end = min(end, date(year, 12, 31))
                    fresh.append(weather.fetch_daily(session, district, chunk_start, chunk_end, retries=2)[1])
        except Exception:
            log.exception("NASA POWER refresh failed; serving stored weather through %s", self.weather["date"].max().date())
            return
        merged = pd.concat([self.weather, *fresh], ignore_index=True)
        merged = merged.dropna(subset=["T2M"]).drop_duplicates(["district", "date"], keep="last")
        self.weather = merged.sort_values(["district", "date"]).reset_index(drop=True)
        self.weather_tables = self._weather_tables()
        self._weather_context = {}
        self._outlooks = {}
        with self._lock:
            self._forecasts.clear()
        log.info("NASA POWER weather refreshed through %s", self.weather["date"].max().date())

    def weather_context(self, crop):
        """Belt weather over the last 30 published days vs the 1991-2009 normal (cached until refresh)."""
        if self.weather is None:
            return None
        key = (crop, self.weather["date"].max())
        if key not in self._weather_context:
            self._weather_context[key] = weather.context_summary(self.weather, crop, today_local())
        return self._weather_context[key]

    def context(self):
        return {"market_tables": self.market_tables, "weather_tables": self.weather_tables}

    @staticmethod
    def _read_json(path):
        try:
            return json.loads(path.read_text())
        except FileNotFoundError:
            log.warning("Evaluation report missing: %s", path)
            return {}

    def _active_mandis(self, amis_slug):
        cutoff = self.data_end - pd.Timedelta(days=ACTIVE_WITHIN_DAYS)
        rows = []
        for (market, commodity), group in self.series.items():
            if commodity == amis_slug and group["date"].iloc[-1] >= cutoff:
                lat, lon = self.locations.get(market, (None, None))
                rows.append({
                    "mandi_id": market,
                    "name": mandi_name(market, group["market"].iloc[-1]),
                    "lat": lat,
                    "lon": lon,
                    **forecast_availability(group),
                })
        return sorted(rows, key=lambda row: row["name"])

    def resolve(self, commodity, mandi_id):
        meta = COMMODITIES.get(commodity)
        if meta is None:
            raise ApiError(404, "COMMODITY_NOT_FOUND", f"Unknown commodity '{commodity}'",
                           {"supported": list(COMMODITIES)})
        selected = self.series.get((mandi_id, meta["amis_slug"]))
        if selected is None or selected.empty:
            raise ApiError(404, "SERIES_NOT_FOUND", f"No AMIS {meta['label']} prices for mandi '{mandi_id}'")
        return meta, selected

    def forecast(self, mandi_id, amis_slug):
        """The validated next-report forecast, computed once per series per process."""
        key = (mandi_id, amis_slug)
        availability = forecast_availability(self.series[key])
        if not availability["forecast_available"]:
            raise ApiError(422, "FORECAST_UNAVAILABLE", availability["forecast_note"])
        cached = self._forecasts.get(key)
        if cached is not None:
            return cached
        with self._lock:
            cached = self._forecasts.get(key)
            if cached is None:
                cached = forecast_next_observation(self.bundle, self.series[key], mandi_id, amis_slug, self.context())
                cached["generated_at"] = datetime.now(timezone.utc).isoformat(timespec="seconds")
                self._forecasts[key] = cached
            return cached

    def warm(self):
        """Precompute every offered series so first requests don't pay for inference."""
        for commodity, mandis in self.mandis.items():
            slug = COMMODITIES[commodity]["amis_slug"]
            for mandi in mandis:
                if not mandi["forecast_available"]:
                    continue
                try:
                    self.forecast(mandi["mandi_id"], slug)
                except Exception:
                    log.exception("Forecast warm-up failed for %s/%s", mandi["mandi_id"], slug)
        log.info("Forecast cache warmed: %d series", len(self._forecasts))

    def test_metrics(self, commodity, method, variant=None):
        """Untouched test-period metrics for the app's series of this commodity, by method."""
        key = variant if method == "cnn_lstm" and variant else "persistence"
        return self.evaluation.get("test", {}).get(f"app:{commodity}", {}).get(key, {})


def _origin(lat, lon):
    if lat is None or lon is None:
        return None
    if not (-90 <= lat <= 90 and -180 <= lon <= 180):
        raise ApiError(422, "LOCATION_INVALID", "lat/lon out of range")
    return lat, lon


def _distance(row, origin):
    if origin is None or row.get("lat") is None:
        return None
    return round(insight_text.haversine_km(origin[0], origin[1], row["lat"], row["lon"]), 1)


def _store(request: Request) -> PriceStore:
    store = getattr(request.app.state, "store", None)
    if store is None:
        raise ApiError(503, "NOT_READY", "Price data is still loading")
    return store


def _parse_date(value, name):
    try:
        return date.fromisoformat(value)
    except ValueError as error:
        raise ApiError(422, "DATE_INVALID", f"{name} must be YYYY-MM-DD") from error


def _window(period, start, end):
    """Resolve the requested window; `from`/`to` override `period`. Ends default to today (PKT)."""
    if period not in PERIODS:
        raise ApiError(422, "PERIOD_INVALID", f"period must be one of {', '.join(PERIODS)}")
    months, trend_days, trend_min = PERIODS[period]
    end_date = _parse_date(end, "to") if end else today_local()
    start_date = (
        _parse_date(start, "from") if start
        else (pd.Timestamp(end_date) - pd.DateOffset(months=months) + pd.Timedelta(days=1)).date()
    )
    if start_date > end_date:
        raise ApiError(422, "DATE_RANGE_INVALID", "from must be on or before to")
    return start_date, end_date, trend_days, trend_min


def _slice(selected, start_date, end_date):
    mask = (selected["date"] >= pd.Timestamp(start_date)) & (selected["date"] <= pd.Timestamp(end_date))
    return selected.loc[mask]


def _trend(selected, start_date, end_date, trend_days, trend_min):
    """Trailing mean of clean reports over `trend_days` calendar days, at each report date.

    Uses reports before the window too, so the line is valid from the first day shown. Points
    with fewer than `trend_min` reports in their trailing window are omitted rather than guessed.
    """
    clean = selected.set_index("date")["fqp_pkr_per_kg"].astype(float)
    rolling = clean.rolling(f"{trend_days}D")
    trend = pd.DataFrame({"mean": rolling.mean(), "count": rolling.count()})
    trend = trend.loc[(trend.index >= pd.Timestamp(start_date)) & (trend.index <= pd.Timestamp(end_date))]
    return [
        {"date": _iso(day), "price": _maund(row["mean"])}
        for day, row in trend.iterrows()
        if row["count"] >= trend_min
    ]


def _summary(window, excluded_count, today, window_days):
    """Statistics over clean reports only; excluded reports are counted, never used."""
    if window.empty:
        return None
    clean = window
    latest = window.iloc[-1]
    gaps = window["date"].diff().dt.days.reset_index(drop=True)
    dates = window["date"].reset_index(drop=True)
    longest = None
    if len(window) > 1 and gaps.max() > 1:
        end = int(gaps.idxmax())
        longest = {"days": int(gaps[end]), "from": _iso(dates[end - 1]), "to": _iso(dates[end])}
    summary = {
        "report_count": int(len(window)),
        "window_days": int(window_days),
        "excluded_count": int(excluded_count),
        "corrected_count": int(window["correction"].ne("").sum()) if "correction" in window else 0,
        "latest": _point(latest),
        "days_since_latest": (today - pd.Timestamp(latest["date"]).date()).days,
        "longest_gap": longest,
        "start": None, "change_pct": None, "high": None, "low": None, "mean": None,
    }
    if clean.empty:
        return summary
    prices = clean["fqp_pkr_per_kg"].astype(float)
    summary.update({
        "high": _point(clean.loc[prices.idxmax()]),
        "low": _point(clean.loc[prices.idxmin()]),
        "mean": _maund(prices.mean()),
    })
    # A change needs two reports on different dates; one report is not a trend.
    if len(clean) < 2 or clean["date"].iloc[0] == latest["date"]:
        return summary
    start = clean.iloc[0]
    summary.update({
        "start": _point(start),
        "change_pct": _round((float(latest["fqp_pkr_per_kg"]) / float(start["fqp_pkr_per_kg"]) - 1) * 100),
    })
    return summary


def _excluded_in(store, mandi_id, amis_slug, start_date, end_date):
    rows = store.excluded.get((mandi_id, amis_slug))
    if rows is None:
        return rows
    return rows.loc[(rows["date"] >= pd.Timestamp(start_date)) & (rows["date"] <= pd.Timestamp(end_date))]


# ---------------------------------------------------------------------------------------------
# Reference data (no auth)
# ---------------------------------------------------------------------------------------------

@router.get("/reference/commodities")
def reference_commodities():
    return [
        {"commodity": key, "label": meta["label"], "unit": "PKR/40kg", "amis_slug": meta["amis_slug"]}
        for key, meta in COMMODITIES.items()
    ]


@router.get("/reference/mandis")
def reference_mandis(request: Request, commodity: str | None = None, lat: float | None = None, lon: float | None = None):
    """Mandis with recent AMIS reports; filter by commodity to get the forecastable ones.

    With lat/lon (the user's district centroid or device location), rows carry the straight-line
    `distance_km` and are sorted nearest first; otherwise by name.
    """
    store = _store(request)
    origin = _origin(lat, lon)
    if commodity is not None:
        if commodity not in COMMODITIES:
            raise ApiError(404, "COMMODITY_NOT_FOUND", f"Unknown commodity '{commodity}'")
        rows = [{**row, "commodities": [commodity]} for row in store.mandis[commodity]]
    else:
        merged = {}
        for key, group in store.mandis.items():
            for row in group:
                merged.setdefault(row["mandi_id"], {**row, "commodities": []})["commodities"].append(key)
        rows = list(merged.values())
    for row in rows:
        row["distance_km"] = _distance(row, origin)
    if origin is None:
        return sorted(rows, key=lambda row: row["name"])
    return sorted(rows, key=lambda row: (row["distance_km"] is None, row["distance_km"] or 0, row["name"]))


# ---------------------------------------------------------------------------------------------
# History, forecasts and prices (auth required)
# ---------------------------------------------------------------------------------------------

@router.get("/prices/history", dependencies=[Depends(current_user)])
def price_history(
    request: Request,
    commodity: str,
    mandi_id: str,
    period: str = "6m",
    start: str | None = Query(None, alias="from"),
    end: str | None = Query(None, alias="to"),
):
    store = _store(request)
    meta, selected = store.resolve(commodity, mandi_id)
    start_date, end_date, trend_days, trend_min = _window(period, start, end)
    window = _slice(selected, start_date, end_date)
    excluded = _excluded_in(store, mandi_id, meta["amis_slug"], start_date, end_date)
    points = [
        {
            **_point(row),
            "flagged": False,
            **({"corrected_from": _maund(row["fqp_source"] / 100), "correction": row["correction"]} if row["correction"] else {}),
        }
        for _, row in window.iterrows()
    ]
    if excluded is not None:
        points += [
            {"date": _iso(row["date"]), "price": _maund(row["price_pkr_per_kg"]), "flagged": True, "reason": row["review_reason"]}
            for _, row in excluded.iterrows()
        ]
    points.sort(key=lambda point: point["date"])
    return {
        "commodity": commodity,
        "mandi_id": mandi_id,
        "mandi_name": mandi_name(mandi_id, selected["market"].iloc[-1]),
        "unit": "PKR/40kg",
        "price_basis": "AMIS fair-quality price (FQP)",
        "period": "custom" if (start or end) else period,
        "from": start_date.isoformat(),
        "to": end_date.isoformat(),
        "points": points,
        "trend": _trend(selected, start_date, end_date, trend_days, trend_min),
        "trend_window_days": trend_days,
        "summary": _summary(window, 0 if excluded is None else len(excluded), today_local(), (end_date - start_date).days + 1),
        "data_as_of": _iso(selected["date"].iloc[-1]),
        "source": "AMIS Punjab",
    }


@router.get("/forecasts", dependencies=[Depends(current_user)])
def get_forecast(request: Request, commodity: str, mandi_id: str):
    """Validated forecast of the next AMIS report for this mandi, with its calibrated interval."""
    return forecast_payload(_store(request), commodity, mandi_id)


def forecast_payload(store, commodity, mandi_id):
    meta, selected = store.resolve(commodity, mandi_id)
    result = store.forecast(mandi_id, meta["amis_slug"])
    interval = result["prediction_interval"]
    method = result["selected_method"]
    latest = selected.iloc[-1]
    latest_price = float(latest["fqp_pkr_per_kg"])
    days_since = (today_local() - pd.Timestamp(latest["date"]).date()).days
    recent = selected.loc[selected["date"] >= latest["date"] - pd.Timedelta(days=90), "date"]
    recent_gaps = recent.diff().dt.days.dropna()

    warnings = []
    unconfirmed_jump_pct = None
    if len(selected) >= 2:
        jump = np.log(latest_price / float(selected["fqp_pkr_per_kg"].iloc[-2]))
        if abs(jump) >= UNCONFIRMED_JUMP_LOG:
            unconfirmed_jump_pct = float(np.expm1(jump) * 100)
            warnings.append({
                "code": "LATEST_UNCONFIRMED",
                "message": (
                    f"The latest report moved {np.expm1(jump) * 100:+.0f}% from the one before. "
                    "It cannot be confirmed until AMIS publishes the next report."
                ),
            })
    if result.get("fallback_reason"):
        warnings.append({
            "code": "MODEL_FALLBACK",
            "message": f"Showing the last price instead of the CNN-LSTM forecast: {result['fallback_reason']}.",
        })
    if days_since > STALE_AFTER_DAYS:
        warnings.append({
            "code": "STALE",
            "message": f"The latest AMIS report for this mandi is {days_since} days old.",
        })

    change_pct = (result["point_estimate_pkr_per_kg"] / latest_price - 1) * 100
    tested = store.test_metrics(commodity, method, result.get("variant"))
    typical_gap = float(recent_gaps.median()) if not recent_gaps.empty else None
    point = result["point_estimate_pkr_per_kg"]
    confidence = trust.next_report(
        wape_pct=tested.get("wape_percent"),
        coverage=tested.get("interval_coverage"),
        days_since_latest=days_since,
        unconfirmed_jump_pct=unconfirmed_jump_pct,
        fell_back=bool(result.get("fallback_reason")),
        typical_gap_days=typical_gap,
        width_pct=(interval["upper_pkr_per_kg"] - interval["lower_pkr_per_kg"]) / point * 100 if point else None,
        tested_width_pct=tested.get("mean_interval_width_pct"),
    )
    movement = None
    move = store.bundle.get("movement", {}).get(meta["amis_slug"])
    if move:
        halfwidth = move["move_log_halfwidth"]
        unchanged = move["unchanged_share_test"] if move["unchanged_share_test"] is not None else move["unchanged_share_validation"]
        movement = {
            "level": move["level"],
            "unchanged_share": _round(unchanged, 3),
            "move_range_pct": round(float(np.expm1(halfwidth)) * 100, 1),
            "move_lower": _maund(latest_price * np.exp(-halfwidth)),
            "move_upper": _maund(latest_price * np.exp(halfwidth)),
            "move_coverage": _round(move["move_coverage_test"], 3),
        }
    return {
        "commodity": commodity,
        "mandi_id": mandi_id,
        "mandi_name": mandi_name(mandi_id, latest["market"]),
        "unit": "PKR/40kg",
        "horizon": "next_reported_observation",
        "typical_gap_days": _round(typical_gap, 1),
        "latest": _point(latest),
        "forecast": {
            "median": _maund(result["point_estimate_pkr_per_kg"]),
            "lower": _maund(interval["lower_pkr_per_kg"]),
            "upper": _maund(interval["upper_pkr_per_kg"]),
            "confidence_level": interval["confidence_level"],
            "tested_coverage": _round(tested.get("interval_coverage"), 3),
            "test_period": interval["calibration_period"],
        },
        # Many series repeat the same price for days: how often the next report is unchanged, and
        # the range that held most actual moves when it did change (calibrated 2025, tested 2026).
        "movement": movement,
        "confidence": confidence,
        "weather_context": store.weather_context(commodity),  # app commodity ids match crop belt keys
        "change_pct": round(change_pct, 2),
        "alert_triggered": change_pct >= ALERT_THRESHOLD_PCT,
        "model": {
            "name": METHOD_NAMES.get(method, method),
            "method": method,
            "variant": result.get("variant"),
            "uses_weather": bool(result.get("variant") and "weather" in result["variant"]),
            "uses_other_mandis": bool(result.get("variant") and "cross" in result["variant"]),
            "version": result["model_version"],
            "trained_through": result["trained_through"],
            "mae": _round(tested.get("mae_pkr_per_40kg"), 1),
            "wape": _round(tested.get("wape_percent")),
        },
        "warnings": warnings,
        "generated_at": result["generated_at"],
        "data_as_of": _iso(latest["date"]),
        "days_since_latest": days_since,
        "is_stale": days_since > STALE_AFTER_DAYS,
        "source": "AMIS Punjab",
    }


def market_snapshot(store, commodity, period, origin=None):
    """One row per active mandi: latest report, change over the period, next-report change, distance."""
    if commodity not in COMMODITIES:
        raise ApiError(404, "COMMODITY_NOT_FOUND", f"Unknown commodity '{commodity}'")
    slug = COMMODITIES[commodity]["amis_slug"]
    start_date, end_date, _, _ = _window(period, None, None)
    today = today_local()
    rows = []
    for mandi in store.mandis[commodity]:
        selected = store.series[(mandi["mandi_id"], slug)]
        window = _slice(selected, start_date, end_date)
        summary = _summary(window, 0, today, (end_date - start_date).days + 1)
        if summary is None:
            continue
        latest_price = float(selected["fqp_pkr_per_kg"].iloc[-1])
        forecast = store.forecast(mandi["mandi_id"], slug) if mandi["forecast_available"] else None
        rows.append({
            "mandi_id": mandi["mandi_id"],
            "name": mandi["name"],
            "lat": mandi["lat"],
            "lon": mandi["lon"],
            "distance_km": _distance(mandi, origin),
            "latest": summary["latest"],
            "current": summary["days_since_latest"] <= insight_text.CURRENT_WITHIN_DAYS,
            "period_change_pct": summary["change_pct"],
            "period_start": summary["start"],
            "forecast_available": mandi["forecast_available"],
            "next_change_pct": (
                round((forecast["point_estimate_pkr_per_kg"] / latest_price - 1) * 100, 2) if forecast else None
            ),
            "report_count": summary["report_count"],
            "sparkline": [_maund(p) for p in window["fqp_pkr_per_kg"]],
        })
    return rows


@router.get("/forecasts/compare", dependencies=[Depends(current_user)])
def compare_mandis(request: Request, commodity: str, period: str = "6m", lat: float | None = None, lon: float | None = None):
    """One row per active mandi, by latest price (highest first), with distance when lat/lon is given."""
    rows = market_snapshot(_store(request), commodity, period, _origin(lat, lon))
    return sorted(rows, key=lambda row: row["latest"]["price"], reverse=True)


@router.get("/insights", dependencies=[Depends(current_user)])
def mandi_insights(
    request: Request,
    commodity: str,
    mandi_id: str,
    period: str = "6m",
    lat: float | None = None,
    lon: float | None = None,
    origin_label: str | None = Query(None, max_length=80),
):
    """Dashboard summary for one mandi: headline and outlook sentences, KPIs, advice cards, and
    nearby mandis (nearest first when the user's location is given)."""
    store = _store(request)
    origin = _origin(lat, lon)
    meta, series = store.resolve(commodity, mandi_id)
    rows = market_snapshot(store, commodity, period, origin)
    selected = next((row for row in rows if row["mandi_id"] == mandi_id), None)
    if selected is None:
        raise ApiError(404, "SERIES_NOT_FOUND", f"{mandi_id} has no {meta['label']} reports in this period")
    start_date, end_date, _, _ = _window(period, None, None)
    window = _slice(series, start_date, end_date)
    excluded = _excluded_in(store, mandi_id, meta["amis_slug"], start_date, end_date)
    summary = _summary(window, 0 if excluded is None else len(excluded), today_local(), (end_date - start_date).days + 1)

    try:
        forecast = forecast_payload(store, commodity, mandi_id)
        forecast_note = None
    except ApiError as error:
        if error.code != "FORECAST_UNAVAILABLE":
            raise
        forecast, forecast_note = None, error.message

    # Punjab-wide move over the same period: the median of other mandis' own period changes.
    others = [row["period_change_pct"] for row in rows
              if row["mandi_id"] != mandi_id and row["current"] and row["period_change_pct"] is not None]
    punjab_change = float(np.median(others)) if len(others) >= insight_text.MIN_MANDIS_FOR_PUNJAB else None
    latest = series.iloc[-1]
    month_ago = series.loc[series["date"] <= latest["date"] - pd.Timedelta(days=30)]
    recent_change = (
        float(latest["fqp_pkr_per_kg"] / month_ago["fqp_pkr_per_kg"].iloc[-1] - 1) * 100
        if not month_ago.empty and (latest["date"] - month_ago["date"].iloc[-1]).days <= 45 else None
    )
    period_label = {"1m": "1 month", "6m": "6 months", "1y": "1 year"}[period]
    peers = [store.series[(m["mandi_id"], meta["amis_slug"])] for m in store.mandis[commodity] if m["mandi_id"] != mandi_id]
    facts = insight_text.mandi_facts(series, peers)
    try:
        long_range = store.long_range(commodity, mandi_id)
    except Exception:
        log.exception("Long-range outlook failed for %s/%s", commodity, mandi_id)
        long_range = None
    body = insight_text.build(
        meta["label"].split(" (")[0], selected, rows, summary, period_label, forecast,
        punjab_change, recent_change, origin_label if origin else None,
        store.weather_context(commodity), bool(forecast and forecast["model"]["uses_weather"]),
        facts, long_range,
    )
    nearby = sorted(rows, key=lambda row: (row["distance_km"] is None, row["distance_km"] or 0)) if origin \
        else sorted(rows, key=lambda row: row["latest"]["price"], reverse=True)
    return {
        "commodity": commodity,
        "mandi_id": mandi_id,
        "mandi_name": selected["name"],
        "period": period,
        "origin": {"label": origin_label, "lat": origin[0], "lon": origin[1]} if origin else None,
        **body,
        "forecast_note": forecast_note,
        "facts": facts,
        "nearby": [{k: v for k, v in row.items() if k not in ("lat", "lon")} for row in nearby],
        "distance_note": "Straight-line distance from your district centre (or device location), not road distance.",
        "source": "AMIS Punjab",
    }


@router.get("/outlook", dependencies=[Depends(current_user)])
def long_range_outlook(request: Request, commodity: str, mandi_id: str):
    """1/3/6/12-month p10/p50/p90 outlook for one mandi, with each horizon's method and backtest
    metrics, the seasonal norm for comparison, and the belt climate / water-balance anomalies used."""
    store = _store(request)
    store.resolve(commodity, mandi_id)
    result = store.long_range(commodity, mandi_id)
    if result is None:
        raise ApiError(503, "OUTLOOK_UNAVAILABLE", "The long-range outlook model is not loaded")
    return {
        "commodity": commodity,
        "mandi_id": mandi_id,
        "unit": "PKR/40kg",
        **{**result, "latest_price": round(result["latest_price"], 1),
           "horizons": [{**h, "median": round(h["median"], 1), "lower": round(h["lower"], 1),
                         "upper": round(h["upper"], 1)} for h in result["horizons"]]},
        "backtest": "Yearly rolling origin 2019–2025: each year forecast using only data available before it.",
        "source": "AMIS Punjab; NASA POWER (FAO-56 water balance)",
    }


@router.get("/prices/latest", dependencies=[Depends(current_user)])
def latest_price(request: Request, commodity: str, mandi_id: str):
    _, selected = _store(request).resolve(commodity, mandi_id)
    last = selected.iloc[-1]
    return {
        "price": _maund(last["fqp_pkr_per_kg"]),
        "record_date": _iso(last["date"]),
        "unit": "PKR/40kg",
        "source": "AMIS Punjab",
    }


@router.get("/models/forecast", dependencies=[Depends(current_user)])
def model_insights(request: Request, commodity: str = "wheat"):
    store = _store(request)
    if commodity not in COMMODITIES:
        raise ApiError(404, "COMMODITY_NOT_FOUND", f"Unknown commodity '{commodity}'")
    crop = commodity  # app commodity ids match the model's crop labels
    method = store.bundle.get("forecast_policy", {}).get(crop, "last_observation")
    training = store.bundle.get("training_range", {})
    selected_name = METHOD_NAMES.get(method, method)
    evaluation = store.evaluation
    # All rows are scored on the same untouched test-period reports for this commodity's series.
    test = evaluation.get("test", {}).get(f"app:{commodity}", {})
    served_variant = store.bundle.get("cnn_lstm_variant", {}).get(crop)
    benchmarks = []
    for key, name, description in BENCHMARK_ROWS:
        metrics = test.get(key)
        if not metrics:
            continue
        benchmarks.append({
            "model": name,
            "description": description,
            "mae": _round(metrics.get("mae_pkr_per_40kg"), 1),
            "wape": _round(metrics.get("wape_percent")),
            "mape": _round(metrics.get("mape_percent")),
            "interval_level": metrics.get("interval_level"),
            "interval_coverage": _round(metrics.get("interval_coverage"), 3),
            "observations": metrics.get("observations"),
            "selected": (key == "persistence" and method != "cnn_lstm") or key == served_variant,
        })
    test_period = store.bundle.get("test_period", {})
    return {
        "commodity": commodity,
        "active_model": {
            "name": selected_name,
            "version": f"cnn_lstm_{served_variant}_v3" if method == "cnn_lstm" else "last_observation_baseline_v3",
            "policy_version": store.bundle.get("model_name"),
            "trained_on": "AMIS Punjab daily mandi prices",
            "training_start": training.get("start"),
            "training_end": training.get("end"),
            "training_device": evaluation.get("training_device"),
            "updated_at": store.bundle.get("created_at_utc"),
        },
        "validation": {
            "design": "Trained before 2025; 2025 used for early stopping, method choice and interval calibration; "
                      "scored on later reports no decision saw",
            "test_start": test_period.get("start"),
            "test_end": test_period.get("end"),
            "unit": "PKR/40kg",
        },
        "benchmarks": benchmarks,
        "selection": {
            key: evaluation.get("selection", {}).get(crop, {}).get(key)
            for key in ("relative_mae_improvement", "improvement_lower_95", "rule")
        } | {"best_variant": next(
            (name for key, name, _ in BENCHMARK_ROWS if key == evaluation.get("selection", {}).get(crop, {}).get("best_variant")), None)},
        "notes": [
            "Forecasts cover the next AMIS report for a mandi, which is usually the next market day.",
            "Metrics are for the app's series and for mandis whose recent reports are frequent enough to forecast.",
            "Multi-day forecasts are not offered because no multi-day model has been validated yet.",
        ],
    }
