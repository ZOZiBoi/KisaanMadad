"""NASA POWER weather for the crop growing belts: climatology, anomalies, and model features.

Shared by training and serving so both compute features identically. Prices respond to weather
in the growing areas rather than at the mandi itself, so features are belt averages over the
app's district centroids. Anomalies are measured against a 1991-2009 climatology, which
predates the price-training period and so leaks nothing from it.
"""
import time

import numpy as np
import pandas as pd
import requests

PARAMETERS = ["T2M", "T2M_MAX", "T2M_MIN", "PRECTOTCORR", "RH2M"]

# District centroids, identical to the app's `Districts` list (frontend data/Models.kt).
DISTRICT_POINTS = {
    "lahore": (31.52, 74.36),
    "faisalabad": (31.42, 73.08),
    "multan": (30.20, 71.47),
    "bahawalpur": (29.40, 71.68),
    "sahiwal": (30.66, 73.11),
    "gujranwala": (32.19, 74.19),
    "sargodha": (32.08, 72.67),
    "okara": (30.81, 73.45),
    "rahim-yar-khan": (28.42, 70.30),
    "sheikhupura": (31.71, 73.99),
}

# Main growing belts per crop (Punjab cotton is southern; rice is the north-eastern Kallar tract).
CROP_BELTS = {
    "cotton": ["multan", "bahawalpur", "rahim-yar-khan"],
    "wheat": ["faisalabad", "sahiwal", "sargodha", "okara", "multan", "bahawalpur"],
    "rice": ["gujranwala", "sheikhupura", "lahore"],
    # Vegetables are grown across Punjab (and supplied from Sindh and imports), so all districts.
    "tomato": list(DISTRICT_POINTS),
    "onion": list(DISTRICT_POINTS),
}

POWER_API = "https://power.larc.nasa.gov/api/temporal/daily/point"
# POWER API v2.10.1 returns PRECTOTCORR 24x too large (still labelled mm/day) for every day of a
# response that includes near-real-time GEOS-IT data (observed 2026-10-23: Lahore 2022-07-01 was
# 432.72 in a mixed request and 18.03 alone). MERRA-2-only responses are correct.
PRECIP_SCALE_SOURCE = "GEOSIT"

CLIMATOLOGY_YEARS = (1991, 2009)
# NASA POWER publishes with a ~4-day lag; features stop this many days before the forecast date.
WEATHER_LAG_DAYS = 5
# Feature scales keep the network inputs near unit range.
FEATURES = {
    "rain_30d_anomaly": ("PRECTOTCORR", 30, "sum", 50.0),
    "rain_7d_anomaly": ("PRECTOTCORR", 7, "sum", 20.0),
    "tmax_7d_anomaly": ("T2M_MAX", 7, "mean", 5.0),
    "t2m_30d_anomaly": ("T2M", 30, "mean", 3.0),
}
FEATURE_NAMES = list(FEATURES)


def fetch_daily(session, district, start, end, retries=4):
    """One district's daily POWER data for start..end (dates), tidy, with the precipitation fix.

    Callers should request at most one calendar year at a time so a GEOS-IT response never mixes
    with a long MERRA-2 history; the whole response is rescaled when GEOS-IT is a source.
    """
    lat, lon = DISTRICT_POINTS[district]
    params = {
        "parameters": ",".join(PARAMETERS), "community": "AG", "latitude": lat, "longitude": lon,
        "start": start.strftime("%Y%m%d"), "end": end.strftime("%Y%m%d"), "format": "JSON",
    }
    for attempt in range(retries):
        try:
            response = session.get(POWER_API, params=params, timeout=180)
            response.raise_for_status()
            payload = response.json()
            break
        except requests.RequestException:
            if attempt == retries - 1:
                raise
            time.sleep(5 * (attempt + 1))
    header = payload.get("header", {})
    frame = pd.DataFrame(payload["properties"]["parameter"])
    frame.index = pd.to_datetime(frame.index, format="%Y%m%d")
    frame = frame.mask(frame == header.get("fill_value", -999.0))
    corrected = PRECIP_SCALE_SOURCE in header.get("sources", [])
    if corrected:
        frame["PRECTOTCORR"] = frame["PRECTOTCORR"] / 24
    frame.index.name = "date"
    return payload, frame.reset_index().assign(district=district, precip_scale_corrected=corrected)


def belt_daily(weather, crop):
    """Daily belt average of each parameter for a crop (NaN where no district has data)."""
    districts = CROP_BELTS[crop]
    subset = weather.loc[weather["district"].isin(districts)]
    return subset.groupby("date")[PARAMETERS].mean().sort_index()


def _climatology(daily):
    """Smoothed day-of-year mean over the baseline years."""
    base = daily.loc[(daily.index.year >= CLIMATOLOGY_YEARS[0]) & (daily.index.year <= CLIMATOLOGY_YEARS[1])]
    by_day = base.groupby(base.index.day_of_year).mean().reindex(range(1, 367)).interpolate(limit_direction="both")
    padded = pd.concat([by_day.iloc[-15:], by_day, by_day.iloc[:15]])
    smooth = padded.rolling(31, center=True).mean().iloc[15:-15]
    smooth.index = range(1, 367)
    return smooth


def anomaly_table(weather, crop):
    """Per day: belt anomalies over trailing windows, ending on that day, scaled for the model.

    A window with any missing day yields NaN, never a partial value.
    """
    daily = belt_daily(weather, crop)
    daily = daily.reindex(pd.date_range(daily.index.min(), daily.index.max(), freq="D"))
    clim = _climatology(daily)
    normal = clim.reindex(daily.index.day_of_year).set_axis(daily.index)
    out = pd.DataFrame(index=daily.index)
    for name, (parameter, days, how, scale) in FEATURES.items():
        actual = daily[parameter].rolling(days, min_periods=days)
        expected = normal[parameter].rolling(days, min_periods=days)
        delta = (actual.sum() - expected.sum()) if how == "sum" else (actual.mean() - expected.mean())
        out[name] = delta / scale
    return out


def features_for(table, anchor_dates):
    """Weather features for forecasts whose latest price report is on each anchor date.

    Uses the window ending WEATHER_LAG_DAYS before the anchor, which is published in time.
    """
    lagged = pd.DatetimeIndex(anchor_dates) - pd.Timedelta(days=WEATHER_LAG_DAYS)
    return table.reindex(lagged)[FEATURE_NAMES].to_numpy(dtype=np.float32)


def context_summary(weather, crop, as_of):
    """Human-readable belt conditions for the app: last 30 days vs the 1991-2009 normal."""
    daily = belt_daily(weather, crop)
    available = daily.dropna(subset=["PRECTOTCORR", "T2M"])
    available = available.loc[available.index <= pd.Timestamp(as_of)]
    if available.empty:
        return None
    end = available.index.max()
    window = daily.loc[end - pd.Timedelta(days=29):end]
    if window[["PRECTOTCORR", "T2M"]].isna().any().any() or len(window) < 30:
        return None
    clim = _climatology(daily.reindex(pd.date_range(daily.index.min(), daily.index.max(), freq="D")))
    normal = clim.reindex(window.index.day_of_year)
    rain, rain_normal = float(window["PRECTOTCORR"].sum()), float(normal["PRECTOTCORR"].sum())
    return {
        "belt": CROP_BELTS[crop],
        "window_start": str((end - pd.Timedelta(days=29)).date()),
        "window_end": str(end.date()),
        "rain_mm": round(rain, 1),
        "rain_normal_mm": round(rain_normal, 1),
        "mean_temp_c": round(float(window["T2M"].mean()), 1),
        "mean_temp_normal_c": round(float(normal["T2M"].mean()), 1),
        "max_temp_c": round(float(window["T2M_MAX"].max()), 1),
        "climatology": f"{CLIMATOLOGY_YEARS[0]}-{CLIMATOLOGY_YEARS[1]}",
        "source": "NASA POWER",
    }


# ---------------------------------------------------------------------------------------------
# FAO-56 water balance for the growing belts (irrigation-demand proxy for long-range outlooks)
# ---------------------------------------------------------------------------------------------

def extraterrestrial_radiation(lat_deg, day_of_year):
    """FAO-56 eq. 21: Ra in MJ m-2 day-1 for a latitude and day of year."""
    lat = np.radians(lat_deg)
    j = np.asarray(day_of_year, dtype=float)
    dr = 1 + 0.033 * np.cos(2 * np.pi * j / 365)
    dec = 0.409 * np.sin(2 * np.pi * j / 365 - 1.39)
    ws = np.arccos(np.clip(-np.tan(lat) * np.tan(dec), -1, 1))
    return 24 * 60 / np.pi * 0.0820 * dr * (ws * np.sin(lat) * np.sin(dec) + np.cos(lat) * np.cos(dec) * np.sin(ws))


def hargreaves_et0(tmax, tmin, ra):
    """FAO-56 eq. 52 (Hargreaves-Samani), mm/day; the irrigation module's fallback ET0."""
    tmean = (tmax + tmin) / 2
    return 0.0023 * 0.408 * ra * (tmean + 17.8) * np.sqrt(np.clip(tmax - tmin, 0, None))


def water_balance(weather, crop):
    """Daily belt ET0, effective rain (0.8 x P when P > 2 mm, as in the irrigation module) and the
    climatic water deficit ET0 - effective rain: the water irrigation must supply."""
    daily = belt_daily(weather, crop)
    daily = daily.reindex(pd.date_range(daily.index.min(), daily.index.max(), freq="D"))
    lat = float(np.mean([DISTRICT_POINTS[d][0] for d in CROP_BELTS[crop]]))
    ra = extraterrestrial_radiation(lat, daily.index.day_of_year.to_numpy())
    et0 = hargreaves_et0(daily["T2M_MAX"], daily["T2M_MIN"], ra)
    effective = daily["PRECTOTCORR"].where(daily["PRECTOTCORR"] > 2, 0.0) * 0.8
    return pd.DataFrame({"et0": et0, "effective_rain": effective, "deficit": et0 - effective,
                         "rain": daily["PRECTOTCORR"], "t2m": daily["T2M"], "tmax": daily["T2M_MAX"]})


def _anomaly(series):
    base = series[(series.index.year >= CLIMATOLOGY_YEARS[0]) & (series.index.year <= CLIMATOLOGY_YEARS[1])]
    normal = base.groupby(base.index.day_of_year).mean().reindex(range(1, 367)).interpolate(limit_direction="both")
    return series - normal.reindex(series.index.day_of_year).to_numpy()


# Long-range features: seasonal-scale anomalies against 1991-2009 (same baseline as above).
SEASONAL_FEATURE_NAMES = [
    "deficit_30", "deficit_90", "deficit_180", "rain_30", "rain_90", "rain_180",
    "temp_30", "temp_90", "temp_180", "heat_days_30",
]


def seasonal_table(weather, crop):
    """Per day: belt water-deficit, rainfall and temperature anomalies over 30/90/180-day windows
    ending that day (mm/day, mm, deg C), and days above 40 deg C in the last 30. Windows with any
    unpublished day are NaN."""
    wb = water_balance(weather, crop)
    deficit, rain, temp = _anomaly(wb["deficit"]), _anomaly(wb["rain"]), _anomaly(wb["t2m"])
    out = pd.DataFrame(index=wb.index)
    for k in (30, 90, 180):
        out[f"deficit_{k}"] = deficit.rolling(k, min_periods=k).mean()
        out[f"rain_{k}"] = rain.rolling(k, min_periods=k).sum()
        out[f"temp_{k}"] = temp.rolling(k, min_periods=k).mean()
    out["heat_days_30"] = (wb["tmax"] > 40).astype(float).where(wb["tmax"].notna()).rolling(30, min_periods=30).sum()
    return out[SEASONAL_FEATURE_NAMES]
