"""Long-range outlook features and per-mandi facts."""
import numpy as np
import pandas as pd
import pytest

from kisaanmadad import insights, outlook


def series(prices, start="2015-01-01", step=1, market="m", commodity="wheat"):
    dates = pd.date_range(start, periods=len(prices), freq=f"{step}D")
    return pd.DataFrame({"date": dates, "market_slug": market, "commodity_slug": commodity, "crop": "wheat",
                         "fqp_pkr_per_kg": np.asarray(prices, dtype=float)})


def test_origin_features_use_only_the_past():
    rng = np.random.default_rng(1)
    s = series(100 * np.exp(np.cumsum(rng.normal(0, 0.01, 2000))))
    index = pd.Series(np.cumsum(rng.normal(0, 0.01, 4000)), index=pd.date_range("2014-01-01", periods=4000, freq="D"))
    climate = pd.DataFrame(rng.normal(size=(6000, len(outlook.CLIMATE_FEATURES))), columns=outlook.CLIMATE_FEATURES,
                           index=pd.date_range("2010-01-01", periods=6000, freq="D"))
    origin = pd.Timestamp("2018-06-03")
    full = outlook.origin_features(outlook.daily_prices(s), [origin], index, climate)
    cut = s.loc[s["date"] <= origin]
    past = outlook.origin_features(outlook.daily_prices(cut), [origin], index.loc[:origin],
                                   climate.loc[:origin - pd.Timedelta(days=outlook.weather.WEATHER_LAG_DAYS)])
    pd.testing.assert_frame_equal(full, past)


def test_targets_pick_nearest_report_within_window():
    s = series([100.0, 110.0, 121.0], start="2020-01-01", step=30)
    y, when = outlook.targets(s, [pd.Timestamp("2020-01-01")], 33)
    assert np.exp(y[0]) == pytest.approx(110.0)
    y, _ = outlook.targets(s, [pd.Timestamp("2020-01-01")], 200)
    assert np.isnan(y[0])


def test_mandi_facts_momentum_local_moves_and_season():
    prices = []
    for year in range(2012, 2021):
        prices += [100.0 + year] * 150 + [110.0 + year] * 215  # rises every year in early June
    s = series(prices, start="2012-01-01")
    s = s.loc[s["date"] <= "2020-10-22"]
    facts = insights.mandi_facts(s)
    assert facts["last_change"]["flat_reports"] > 100
    assert facts["seasonal"]["source"] == "mandi" and facts["seasonal"]["years"] >= 5
    # Late October is in the high phase; six months later (April) is the next year's low phase.
    assert facts["seasonal"]["up_years"] == 0 and facts["seasonal"]["median_pct"] < 0
    assert "local_moves" not in facts  # too few moves in the past year to describe


def test_seasonal_quantiles_fall_back_to_crop():
    frame = pd.DataFrame({"date": pd.date_range("2015-01-04", periods=200, freq="W"), "crop": "wheat",
                          "y_6m": np.linspace(-0.1, 0.3, 200)})
    table, fallback = outlook.seasonal_quantiles(frame, "6m")
    q = outlook.apply_seasonal(table, fallback, ["wheat"], [7])[0]
    assert q[0] < q[1] < q[2]


def test_guard_keeps_model_median_within_seasonal_band():
    import numpy as np
    from kisaanmadad.outlook import guard

    norm = np.array([-0.5, 0.0, 0.8])
    q = guard([0.9, 1.4, 2.0], norm)              # median far above anything seen before
    assert q[1] == 0.8 and q[0] <= q[1] <= q[2]
    assert np.allclose(guard([-0.2, 0.1, 0.3], norm), [-0.2, 0.1, 0.3])   # inside: unchanged
    many = guard(np.array([[0.9, 1.4, 2.0], [-0.2, 0.1, 0.3]]), np.vstack([norm, norm]))
    assert many[0, 1] == 0.8 and many[1, 1] == 0.1
