"""Template checks for the dashboard summaries and advice."""
import pytest

from kisaanmadad import insights


def row(mandi_id, price, distance=None, current=True, change=10.0):
    return {"mandi_id": mandi_id, "name": mandi_id.title(), "distance_km": distance, "current": current,
            "latest": {"date": "2026-10-22", "price": price}, "period_change_pct": change}


def test_haversine_matches_known_distance():
    # Lahore to Faisalabad city centres: about 120 km.
    assert insights.haversine_km(31.52, 74.36, 31.42, 73.08) == pytest.approx(121, abs=3)


@pytest.mark.parametrize("rank, count, text", [(1, 10, "Highest of 10 mandis"), (10, 10, "Lowest of 10 mandis"),
                                               (2, 15, "2nd highest of 15 mandis"), (13, 20, "13th highest of 20 mandis")])
def test_rank_wording(rank, count, text):
    assert insights.rank_text(rank, count) == text


def test_position_ignores_stale_mandis_and_excludes_self_from_median():
    rows = [row("a", 100), row("b", 120), row("c", 140), row("d", 160), row("stale", 999, current=False)]
    position = insights.punjab_position(rows, "a")
    assert position["median"] == 140          # median of b, c, d only
    assert position["rank"] == 4 and position["count"] == 4
    assert position["max"]["name"] == "D"


def build(rows, selected="near", origin="Test district", weather=None, forecast=None):
    chosen = next(r for r in rows if r["mandi_id"] == selected)
    summary = {"change_pct": 10.0, "start": {"date": "2026-04-24", "price": 90.0}, "days_since_latest": 1,
               "report_count": 150, "window_days": 183, "longest_gap": None}
    return insights.build("Wheat", chosen, rows, summary, "6 months", forecast, 8.0, 1.0, origin, weather, False)


def test_points_to_a_better_price_nearby_with_a_transport_caveat():
    rows = [row("near", 100, 20), row("better", 110, 80), row("far", 130, 300), row("other", 95, 60)]
    kinds = {i["kind"]: i for i in build(rows)["insights"]}
    gap = kinds["nearby_gap"]
    assert gap["tone"] == "positive" and gap["mandi_id"] == "better"
    assert "10.0%" in gap["text"] and "transport" in gap["text"]
    assert kinds["nearest"]["title"] == "Near is your nearest mandi"


def test_no_location_means_no_distance_advice():
    rows = [row("near", 100), row("better", 110), row("other", 95), row("x", 90)]
    kinds = {i["kind"] for i in build(rows, origin=None)["insights"]}
    assert "nearest" not in kinds and "nearby_gap" not in kinds


def test_small_rain_totals_are_given_in_millimetres():
    weather = {"rain_mm": 16.0, "rain_normal_mm": 11.5, "mean_temp_c": 31.0, "mean_temp_normal_c": 29.5}
    rows = [row("near", 100, 20), row("b", 105, 30), row("c", 98, 40), row("d", 97, 50)]
    text = next(i for i in build(rows, weather=weather)["insights"] if i["kind"] == "weather")["text"]
    assert "16 mm of rain (normal 12 mm)" in text and "%" not in text.split("rain")[0]


@pytest.mark.parametrize("share, phrase", [(0.71, "most likely unchanged"), (0.44, "a change is more likely than not")])
def test_outlook_wording_follows_the_unchanged_share(share, phrase):
    forecast = {"forecast": {"median": 100.0, "lower": 99.0, "upper": 101.0}, "model": {"method": "last_observation"},
                "movement": {"unchanged_share": share, "move_lower": 96.0, "move_upper": 104.0, "move_range_pct": 4.0},
                "warnings": []}
    rows = [row("near", 100, 20), row("b", 101, 30), row("c", 99, 40), row("d", 98, 50)]
    assert phrase in build(rows, forecast=forecast)["outlook"]
