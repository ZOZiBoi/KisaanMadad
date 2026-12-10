"""Leakage and correctness checks for cross-market and weather features."""
import numpy as np
import pandas as pd
import pytest

from kisaanmadad import market_features, weather


def market(name, prices, start="2025-01-01", commodity="wheat"):
    dates = pd.date_range(start, periods=len(prices), freq="D")
    return pd.DataFrame({"date": dates, "market_slug": name, "commodity_slug": commodity, "crop": "wheat",
                         "fqp_pkr_per_kg": np.asarray(prices, dtype=float)})


@pytest.fixture
def panel():
    rng = np.random.default_rng(0)
    frames = [market(f"m{i}", 100 * np.exp(np.cumsum(rng.normal(0, 0.01, 120)))) for i in range(6)]
    return pd.concat(frames, ignore_index=True)


def test_cross_features_do_not_use_reports_after_the_anchor(panel):
    cutoff = pd.Timestamp("2025-03-01")
    full_tables = market_features.commodity_tables(panel)
    past_tables = market_features.commodity_tables(panel.loc[panel["date"] <= cutoff])
    series_full = panel.loc[panel["market_slug"] == "m0"].reset_index(drop=True)
    series_past = series_full.loc[series_full["date"] <= cutoff].reset_index(drop=True)
    index_full, static_full = market_features.series_features(series_full, full_tables["wheat"])
    index_past, static_past = market_features.series_features(series_past, past_tables["wheat"])
    n = len(series_past)
    assert np.allclose(static_full[:n], static_past)
    # The index is cumulative from the first day, so compare changes relative to the anchor.
    assert np.allclose(index_full[:n] - index_full[n - 1], index_past - index_past[-1])


def test_relative_level_sign(panel):
    high = market("high", np.full(120, 150.0))
    tables = market_features.commodity_tables(pd.concat([panel, high], ignore_index=True))
    _, static = market_features.series_features(high, tables["wheat"])
    relative = static[:, market_features.STATIC_NAMES.index("relative_level")]
    assert (relative[10:] > 0.2).all()


def test_weather_features_respect_publication_lag():
    days = pd.date_range("1991-01-01", "2026-10-19", freq="D")
    rows = []
    for district in weather.CROP_BELTS["wheat"]:
        rows.append(pd.DataFrame({"date": days, "district": district, "T2M": 20.0, "T2M_MAX": 28.0,
                                  "T2M_MIN": 12.0, "PRECTOTCORR": 1.0, "RH2M": 50.0}))
    data = pd.concat(rows, ignore_index=True)
    # A heavy rain day 3 days before the anchor must not be visible (lag is 5 days).
    data.loc[data["date"] == "2026-10-17", "PRECTOTCORR"] = 100.0
    table = weather.anomaly_table(data, "wheat")
    features = weather.features_for(table, [pd.Timestamp("2026-10-20")])[0]
    assert features[weather.FEATURE_NAMES.index("rain_7d_anomaly")] == pytest.approx(0.0, abs=1e-6)
    later = weather.features_for(table, [pd.Timestamp("2026-10-23")])[0]
    assert later[weather.FEATURE_NAMES.index("rain_7d_anomaly")] > 4
    # Weather not yet published gives NaN, never a partial window.
    assert np.isnan(weather.features_for(table, [pd.Timestamp("2026-10-30")])[0]).all()


def test_precipitation_unit_fix_applies_only_to_geos_it_responses(monkeypatch):
    class Response:
        def __init__(self, sources):
            self.sources = sources

        def raise_for_status(self):
            pass

        def json(self):
            return {"header": {"fill_value": -999.0, "sources": self.sources},
                    "properties": {"parameter": {p: {"20261010": 48.0} for p in weather.PARAMETERS}}}

    class Session:
        def __init__(self, sources):
            self.sources = sources

        def get(self, *args, **kwargs):
            return Response(self.sources)

    _, merra = weather.fetch_daily(Session(["MERRA2"]), "lahore", pd.Timestamp("2026-10-10"), pd.Timestamp("2026-10-10"))
    _, mixed = weather.fetch_daily(Session(["MERRA2", "GEOSIT"]), "lahore", pd.Timestamp("2026-10-10"), pd.Timestamp("2026-10-10"))
    assert merra["PRECTOTCORR"].iat[0] == 48.0
    assert mixed["PRECTOTCORR"].iat[0] == 2.0
    assert mixed["T2M"].iat[0] == 48.0
