"""Price-alert rules and district climate normals."""
from types import SimpleNamespace

import numpy as np
import pandas as pd

from kisaanmadad import planning


def store_with(prices, start="2026-09-01", step=1):
    dates = pd.date_range(start, periods=len(prices), freq=f"{step}D")
    series = pd.DataFrame({"date": dates, "market": "LAHORE", "market_slug": "lahore", "commodity_slug": "tomato",
                           "crop": "tomato", "fqp_pkr_per_kg": np.asarray(prices, dtype=float) / 40})
    return SimpleNamespace(series={("lahore", "tomato"): series})


def rule(kind, threshold=10.0):
    return SimpleNamespace(rule_id=1, commodity="tomato", mandi_id="lahore", mandi_name="Lahore",
                           kind=kind, threshold_pct=threshold, enabled=True)


def test_rise_compares_with_the_report_about_30_days_earlier():
    store = store_with([5000.0] * 31 + [5600.0])  # +12% over 31 days
    when, title, body = planning.check_rule(store, rule("rise", 10))
    assert str(when) == "2026-10-02"
    assert title == "Tomato up 12% at Lahore"
    assert "Rs 5,600 per 40 kg" in body and "Rs 5,000" in body
    assert planning.check_rule(store, rule("rise", 15)) is None
    assert planning.check_rule(store, rule("fall", 10)) is None


def test_fall_triggers_on_a_drop():
    store = store_with([5000.0] * 31 + [4400.0])
    assert planning.check_rule(store, rule("fall", 10))[1] == "Tomato down 12% at Lahore"


def test_no_reference_report_means_no_alert():
    # Only two reports, 60 days apart: nothing between 20 and 45 days before the latest.
    assert planning.check_rule(store_with([5000.0, 9000.0], step=60), rule("rise", 10)) is None


def test_unknown_commodity_is_ignored():
    r = rule("rise"); r.commodity = "maize"
    assert planning.check_rule(store_with([1.0] * 40), r) is None


def test_season_normals_use_1991_2020_and_split_seasons():
    days = pd.date_range("1990-01-01", "2021-12-31", freq="D")
    table = pd.DataFrame({"date": days, "district": "lahore",
                          "T2M": np.where(days.month.isin([5, 6, 7, 8, 9, 10]), 30.0, 15.0),
                          "PRECTOTCORR": np.where(days.month == 7, 5.0, 0.0)})
    normals = planning.season_normals(table, "lahore")
    assert normals["kharif"]["mean_temp_c"] == 30.0 and normals["rabi"]["mean_temp_c"] == 15.0
    assert normals["kharif"]["rain_mm"] == 155.0 and normals["rabi"]["rain_mm"] == 0.0
    assert normals["kharif"]["years"] == 30
