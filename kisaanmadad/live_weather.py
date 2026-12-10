"""District weather for the app: today and a 7-day forecast, plus the last 30 observed days.

The forecast comes from Open-Meteo (a blend of ECMWF, GFS and other national weather models),
because NASA POWER only publishes observations, a few days late. The recent block is NASA
POWER's last 30 published days against the 1991-2009 normal, from the table the price
outlook already uses. Responses are cached per district; the app never calls either source.
"""
import logging
import threading
import time
from datetime import datetime, timezone

import pandas as pd
import requests
from fastapi import APIRouter, Depends, Query, Request

from . import weather
from .auth import current_user
from .errors import ApiError

log = logging.getLogger(__name__)
router = APIRouter()

FORECAST_API = "https://api.open-meteo.com/v1/forecast"
SOURCE = "Open-Meteo forecast (ECMWF, GFS and other national models)"
CACHE_SECONDS = 30 * 60
STALE_LIMIT_SECONDS = 12 * 60 * 60
# FAO-56 Eq. 47: wind at 10 m to 2 m over short grass, u2 = u10 * 4.87 / ln(67.8 * 10 - 5.42).
U10_TO_U2 = 0.748
DAILY = [
    "weather_code", "temperature_2m_max", "temperature_2m_min", "precipitation_sum",
    "precipitation_probability_max", "shortwave_radiation_sum", "et0_fao_evapotranspiration",
    "relative_humidity_2m_mean", "wind_speed_10m_mean",
]
CURRENT = ["temperature_2m", "relative_humidity_2m", "weather_code", "wind_speed_10m", "is_day"]

# WMO weather interpretation codes, as Open-Meteo documents them.
CONDITIONS = {
    0: "Clear sky", 1: "Mainly clear", 2: "Partly cloudy", 3: "Overcast", 45: "Fog", 48: "Fog",
    51: "Light drizzle", 53: "Drizzle", 55: "Heavy drizzle", 56: "Freezing drizzle", 57: "Freezing drizzle",
    61: "Light rain", 63: "Rain", 65: "Heavy rain", 66: "Freezing rain", 67: "Freezing rain",
    71: "Light snow", 73: "Snow", 75: "Heavy snow", 77: "Snow grains",
    80: "Light showers", 81: "Showers", 82: "Heavy showers", 85: "Snow showers", 86: "Snow showers",
    95: "Thunderstorm", 96: "Thunderstorm with hail", 99: "Thunderstorm with hail",
}

_cache = {}
_lock = threading.Lock()


def condition(code):
    return CONDITIONS.get(int(code), "Unknown") if code is not None else None


def _u2(u10):
    return None if u10 is None else round(u10 * U10_TO_U2, 2)


def fetch_forecast(lat, lon, days, session=requests):
    response = session.get(FORECAST_API, params={
        "latitude": lat, "longitude": lon, "timezone": "Asia/Karachi", "forecast_days": days,
        "wind_speed_unit": "ms", "daily": ",".join(DAILY), "current": ",".join(CURRENT),
    }, timeout=20)
    response.raise_for_status()
    return response.json()


def shape_forecast(raw):
    """Open-Meteo JSON -> the /weather `current` and `days` blocks (wind converted to 2 m)."""
    daily = raw["daily"]
    days = []
    for i, day in enumerate(daily["time"]):
        value = {name: daily[name][i] for name in DAILY}
        days.append({
            "date": day,
            "weather_code": value["weather_code"],
            "condition": condition(value["weather_code"]),
            "t_max_c": value["temperature_2m_max"],
            "t_min_c": value["temperature_2m_min"],
            "precip_mm": value["precipitation_sum"],
            "precip_probability_pct": value["precipitation_probability_max"],
            "rh_mean_pct": value["relative_humidity_2m_mean"],
            "wind_u2_ms": _u2(value["wind_speed_10m_mean"]),
            "solar_rs_mj_m2": value["shortwave_radiation_sum"],
            "et0_mm": value["et0_fao_evapotranspiration"],
        })
    now = raw["current"]
    current = {
        "time": now["time"],
        "temp_c": now["temperature_2m"],
        "rh_pct": now["relative_humidity_2m"],
        "wind_u2_ms": _u2(now["wind_speed_10m"]),
        "weather_code": now["weather_code"],
        "condition": condition(now["weather_code"]),
        "is_day": bool(now["is_day"]),
    }
    return current, days, raw.get("elevation")


def recent_summary(table, district, days=30):
    """Last `days` published NASA POWER days for one district vs the same window in 1991-2009."""
    if table is None:
        return None
    d = table[table["district"] == district].set_index("date").sort_index()
    if d.empty:
        return None
    end = d.index.max()
    window = d.loc[end - pd.Timedelta(days=days - 1):end]
    normals = []
    for year in range(weather.CLIMATOLOGY_YEARS[0], weather.CLIMATOLOGY_YEARS[1] + 1):
        past_end = end - pd.DateOffset(years=end.year - year)
        past = d.loc[past_end - pd.Timedelta(days=days - 1):past_end]
        if len(past) >= days - 1:
            normals.append((past["PRECTOTCORR"].sum(), past["T2M"].mean()))
    if not normals:
        return None
    rain_normal = sum(r for r, _ in normals) / len(normals)
    temp_normal = sum(t for _, t in normals) / len(normals)
    return {
        "source": "NASA POWER",
        "through": end.date().isoformat(),
        "days": days,
        "rain_mm": round(float(window["PRECTOTCORR"].sum()), 1),
        "rain_normal_mm": round(float(rain_normal), 1),
        "temp_mean_c": round(float(window["T2M"].mean()), 1),
        "temp_anomaly_c": round(float(window["T2M"].mean() - temp_normal), 1),
        "normal_period": f"{weather.CLIMATOLOGY_YEARS[0]}-{weather.CLIMATOLOGY_YEARS[1]}",
    }


@router.get("/weather", dependencies=[Depends(current_user)])
def get_weather(request: Request, district_id: str = Query(...), days: int = Query(7, ge=1, le=16)):
    if district_id not in weather.DISTRICT_POINTS:
        raise ApiError(404, "UNKNOWN_DISTRICT", f"No weather point for district '{district_id}'",
                       {"districts": sorted(weather.DISTRICT_POINTS)})
    lat, lon = weather.DISTRICT_POINTS[district_id]
    key = (district_id, days)
    with _lock:
        cached = _cache.get(key)
    stale = False
    if cached is None or time.time() - cached[0] > CACHE_SECONDS:
        try:
            current, forecast, elevation = shape_forecast(fetch_forecast(lat, lon, days))
            fetched = {"current": current, "days": forecast, "elevation_m": elevation,
                       "data_as_of": datetime.now(timezone.utc).isoformat(timespec="seconds")}
            cached = (time.time(), fetched)
            with _lock:
                _cache[key] = cached
        except (requests.RequestException, KeyError, ValueError):
            log.exception("Open-Meteo forecast failed for %s", district_id)
            if cached is None or time.time() - cached[0] > STALE_LIMIT_SECONDS:
                raise ApiError(503, "WEATHER_UNAVAILABLE", "The weather forecast service is unreachable; try again shortly.")
            stale = True
    store = getattr(request.app.state, "store", None)
    return {
        "district_id": district_id,
        "lat": lat,
        "lon": lon,
        **cached[1],
        "stale": stale,
        "source": SOURCE,
        "recent": recent_summary(store.weather if store is not None else None, district_id),
    }
