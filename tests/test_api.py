"""End-to-end API checks against the cleaned AMIS archive and the trained artifacts.

Skipped when the (git-ignored) cleaned CSV is not present.
"""
import os
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
HISTORY = ROOT / "data" / "processed" / "mandi_prices_2010_2026.csv"
pytestmark = pytest.mark.skipif(not HISTORY.is_file(), reason="cleaned AMIS archive not available")


@pytest.fixture(scope="module")
def client(tmp_path_factory):
    # The temporary database, JWT secret and disabled refresh are set in conftest.py.
    from fastapi.testclient import TestClient

    import kisaanmadad.auth as auth
    from kisaanmadad.api import app

    codes = {}
    auth.send_otp_email = lambda to, code, ttl: codes.__setitem__(to, code)
    with TestClient(app) as test_client:
        request_id = test_client.post("/api/v1/auth/otp/request", json={"email": "officer@example.com"}).json()["request_id"]
        tokens = test_client.post(
            "/api/v1/auth/otp/verify",
            json={"request_id": request_id, "email": "officer@example.com", "code": codes["officer@example.com"]},
        ).json()
        test_client.headers["Authorization"] = f"Bearer {tokens['access_token']}"
        yield test_client


def test_price_routes_require_auth(client):
    response = client.get("/api/v1/forecasts?commodity=wheat&mandi_id=faisalabad", headers={"Authorization": ""})
    assert response.status_code == 401


@pytest.mark.parametrize("period", ["1m", "6m", "1y"])
def test_history_is_sorted_clean_and_summarised(client, period):
    body = client.get(f"/api/v1/prices/history?commodity=wheat&mandi_id=faisalabad&period={period}").json()
    dates = [point["date"] for point in body["points"]]
    assert dates == sorted(dates)
    assert all(body["from"] <= day <= body["to"] for day in dates)
    clean = [p["price"] for p in body["points"] if not p["flagged"]]
    summary = body["summary"]
    assert summary["report_count"] == len(clean)
    assert summary["low"]["price"] == min(clean) and summary["high"]["price"] == max(clean)
    assert sum(p["flagged"] for p in body["points"]) == summary["excluded_count"]


def test_corrected_points_carry_the_published_value(client):
    # Gujrat wheat had a run of extra-zero entries in April 2024.
    body = client.get("/api/v1/prices/history?commodity=wheat&mandi_id=gujrat&from=2024-04-15&to=2024-04-25").json()
    corrected = [p for p in body["points"] if "corrected_from" in p]
    assert corrected
    for point in corrected:
        assert point["corrected_from"] == pytest.approx(point["price"] * 10, rel=0.01)


@pytest.mark.parametrize("commodity, mandi", [("wheat", "faisalabad"), ("cotton", "vehari"), ("rice", "lahore")])
def test_forecast_is_next_report_with_ordered_interval(client, commodity, mandi):
    body = client.get(f"/api/v1/forecasts?commodity={commodity}&mandi_id={mandi}").json()
    f = body["forecast"]
    assert body["horizon"] == "next_reported_observation"
    assert f["lower"] <= f["median"] <= f["upper"]
    assert 0 < f["tested_coverage"] <= 1
    c = body["confidence"]
    assert c["level"] in ("high", "medium", "low") and 0 <= c["score"] <= 100
    assert c["summary"].startswith("Past forecasts like this")
    m = body["movement"]
    assert m["move_lower"] < body["latest"]["price"] < m["move_upper"]
    assert 0 <= m["unchanged_share"] <= 1
    assert body["model"]["uses_weather"] == bool(body["model"]["variant"] and "weather" in body["model"]["variant"])
    w = body["weather_context"]
    assert w["source"] == "NASA POWER" and w["climatology"] == "1991-2009"
    assert 0 <= w["rain_mm"] < 1000 and 0 <= w["rain_normal_mm"] < 1000
    assert -5 < w["mean_temp_c"] < 50


def test_sparse_mandi_has_no_forecast(client):
    # Which mandis are history-only depends on recent reporting, so search every crop.
    sparse = [
        (commodity, m["mandi_id"])
        for commodity in ("wheat", "cotton", "rice", "tomato", "onion")
        for m in client.get(f"/api/v1/reference/mandis?commodity={commodity}").json()
        if not m["forecast_available"]
    ]
    if not sparse:
        pytest.skip("every active mandi currently reports often enough to forecast")
    commodity, mandi_id = sparse[0]
    response = client.get(f"/api/v1/forecasts?commodity={commodity}&mandi_id={mandi_id}")
    assert response.status_code == 422
    assert response.json()["error"]["code"] == "FORECAST_UNAVAILABLE"


def test_model_insights_report_test_period_metrics(client):
    body = client.get("/api/v1/models/forecast?commodity=wheat").json()
    assert {row["model"] for row in body["benchmarks"]} >= {"Persistence", "CNN-LSTM"}
    assert sum(row["selected"] for row in body["benchmarks"]) == 1
    assert body["validation"]["test_start"] == "2026-01-01"
    assert all(row["observations"] > 0 for row in body["benchmarks"])


def test_insights_summarise_and_rank_nearby_mandis(client):
    body = client.get("/api/v1/insights?commodity=wheat&mandi_id=faisalabad&period=6m"
                      "&lat=31.52&lon=74.36&origin_label=Lahore%20district").json()
    assert body["headline"].startswith("Wheat at Faisalabad: Rs ")
    # Uses this mandi's own past year when it has enough moves, else the crop-wide range.
    assert body["outlook"] and ("past year" in body["outlook"] or "If it moves" in body["outlook"])
    distances = [row["distance_km"] for row in body["nearby"]]
    assert distances == sorted(distances)
    assert body["kpis"]["distance_km"] == pytest.approx(121, abs=5)
    assert {i["kind"] for i in body["insights"]} >= {"nearest", "position", "trend"}


def test_mandis_sorted_by_distance_when_location_given(client):
    rows = client.get("/api/v1/reference/mandis?commodity=cotton&lat=30.20&lon=71.47").json()
    assert all(r["distance_km"] is not None for r in rows)
    assert [r["distance_km"] for r in rows] == sorted(r["distance_km"] for r in rows)


def test_weather_shapes_forecast_and_recent_observations(client, monkeypatch):
    import kisaanmadad.live_weather as live_weather

    raw = {
        "elevation": 219.0,
        "current": {"time": "2026-10-23T13:15", "temperature_2m": 27.9, "relative_humidity_2m": 48,
                    "weather_code": 0, "wind_speed_10m": 2.0, "is_day": 1},
        "daily": {"time": ["2026-10-23", "2026-10-24"], "weather_code": [53, 3],
                  "temperature_2m_max": [28.3, 28.9], "temperature_2m_min": [17.6, 17.9],
                  "precipitation_sum": [0.9, 0.0], "precipitation_probability_max": [40, 5],
                  "shortwave_radiation_sum": [14.1, 15.0], "et0_fao_evapotranspiration": [3.1, 3.3],
                  "relative_humidity_2m_mean": [60, 55], "wind_speed_10m_mean": [2.0, 1.0]},
    }
    monkeypatch.setattr(live_weather, "fetch_forecast", lambda lat, lon, days, session=None: raw)
    live_weather._cache.clear()
    body = client.get("/api/v1/weather?district_id=lahore&days=2").json()
    assert body["current"]["condition"] == "Clear sky" and body["current"]["wind_u2_ms"] == 1.5
    assert [d["date"] for d in body["days"]] == ["2026-10-23", "2026-10-24"]
    assert body["days"][0]["condition"] == "Drizzle" and body["days"][0]["et0_mm"] == 3.1
    assert body["stale"] is False
    if body["recent"] is not None:
        assert body["recent"]["source"] == "NASA POWER" and body["recent"]["days"] == 30


def test_weather_rejects_unknown_district(client):
    response = client.get("/api/v1/weather?district_id=atlantis")
    assert response.status_code == 404 and response.json()["error"]["code"] == "UNKNOWN_DISTRICT"


@pytest.mark.parametrize("commodity", ["tomato", "onion"])
def test_vegetable_insights_and_outlook(client, commodity):
    body = client.get(f"/api/v1/insights?commodity={commodity}&mandi_id=lahore&period=6m&lat=31.52&lon=74.36").json()
    assert body["headline"] and body["outlook"].startswith("Next market day")
    outlook = client.get(f"/api/v1/outlook?commodity={commodity}&mandi_id=lahore").json()
    assert [h["horizon"] for h in outlook["horizons"]] == ["1m", "3m", "6m", "12m"]
    for h in outlook["horizons"]:
        assert h["confidence"]["level"] in ("high", "medium", "low")
        assert h["confidence"]["typical_error_pct"] is not None


def test_vegetable_trend_card_matches_headline(client):
    body = client.get("/api/v1/insights?commodity=tomato&mandi_id=lahore&period=6m").json()
    trend = next(i for i in body["insights"] if i["kind"] == "trend")
    assert trend["title"].split(" over")[0].lower() in body["headline"]


def test_alert_rules_notifications_and_expenses_round_trip(client):
    created = client.post("/api/v1/alerts/rules", json={"commodity": "tomato", "mandi_id": "lahore", "kind": "rise",
                                                        "threshold_pct": 1}).json()
    assert created["mandi_name"] == "Lahore" and created["enabled"]
    assert client.post("/api/v1/alerts/rules", json={"commodity": "tomato", "mandi_id": "lahore", "kind": "boom"}).status_code == 422
    rules = client.get("/api/v1/alerts/rules").json()
    assert [r["rule_id"] for r in rules] == [created["rule_id"]]
    first = client.get("/api/v1/notifications").json()
    again = client.get("/api/v1/notifications").json()
    assert len(again["items"]) == len(first["items"])  # one alert per rule and report date
    for item in first["items"]:
        assert item["title"] and item["report_date"] and not item["read"]
    client.post("/api/v1/notifications/read", json={})
    assert client.get("/api/v1/notifications").json()["unread_count"] == 0
    assert client.patch(f"/api/v1/alerts/rules/{created['rule_id']}", json={"enabled": False}).json()["enabled"] is False
    assert client.delete(f"/api/v1/alerts/rules/{created['rule_id']}").status_code == 204

    expense = client.post("/api/v1/finance/expenses", json={"category": "seed", "amount_pkr": 1850000, "note": "Wheat seed"}).json()
    assert expense["amount_pkr"] == 1850000 and expense["spent_on"]
    assert client.post("/api/v1/finance/expenses", json={"category": "gold", "amount_pkr": 1}).status_code == 422
    assert [e["expense_id"] for e in client.get("/api/v1/finance/expenses").json()] == [expense["expense_id"]]
    assert client.delete(f"/api/v1/finance/expenses/{expense['expense_id']}").status_code == 204
    assert client.get("/api/v1/finance/expenses").json() == []


def test_district_climate_normals(client):
    body = client.get("/api/v1/reference/district-climate?district_id=faisalabad").json()
    assert body["normal"] == "1991-2020" and body["source"] == "NASA POWER"
    assert 10 < body["rabi"]["mean_temp_c"] < 25 < body["kharif"]["mean_temp_c"] < 40
    assert body["kharif"]["rain_mm"] > body["rabi"]["rain_mm"] > 0
    assert client.get("/api/v1/reference/district-climate?district_id=atlantis").status_code == 404


def test_a_recreated_rule_alerts_again_after_its_id_is_reused(client):
    rule = {"commodity": "tomato", "mandi_id": "lahore", "kind": "rise", "threshold_pct": 1}
    count = lambda: len(client.get("/api/v1/notifications").json()["items"])
    start = count()
    first = client.post("/api/v1/alerts/rules", json=rule).json()
    after_first = count()
    client.delete(f"/api/v1/alerts/rules/{first['rule_id']}")
    second = client.post("/api/v1/alerts/rules", json=rule).json()
    # Whether the rule triggers depends on the data; if the first did, the recreated one must too.
    assert count() - after_first == after_first - start
    client.delete(f"/api/v1/alerts/rules/{second['rule_id']}")


def test_demo_sign_in_is_refused_when_off(client, monkeypatch):
    from dataclasses import replace

    import kisaanmadad.api as api
    import kisaanmadad.auth as auth

    # Set explicitly: a developer's .env may turn demo mode on.
    monkeypatch.setattr(auth, "settings", replace(auth.settings, demo_mode=False))
    monkeypatch.setattr(api, "settings", replace(api.settings, demo_mode=False))
    response = client.post("/api/v1/auth/demo", headers={"Authorization": ""})
    assert response.status_code == 404
    assert response.json()["error"]["code"] == "DEMO_DISABLED"
    assert client.get("/api/v1/health").json()["demo_mode"] is False


def test_demo_mode_is_off_by_default(monkeypatch):
    from kisaanmadad.config import _env_bool

    monkeypatch.delenv("KISAANMADAD_DEMO_MODE", raising=False)
    assert _env_bool("KISAANMADAD_DEMO_MODE") is False


def test_demo_sign_in_gives_a_complete_profile(client, monkeypatch):
    from dataclasses import replace

    import kisaanmadad.auth as auth

    monkeypatch.setattr(auth, "settings", replace(auth.settings, demo_mode=True, demo_email="demo@example.com"))
    body = client.post("/api/v1/auth/demo", headers={"Authorization": ""}).json()
    assert body["is_new_user"] is False
    assert body["policymaker"]["email"] == "demo@example.com"
    assert body["policymaker"]["district_id"] == "faisalabad" and body["policymaker"]["consent"]["pii"]
    me = client.get("/api/v1/me", headers={"Authorization": f"Bearer {body['access_token']}"})
    assert me.status_code == 200 and me.json()["name"] == "Demo Officer"
    again = client.post("/api/v1/auth/demo", headers={"Authorization": ""}).json()
    assert again["policymaker"]["policymaker_id"] == body["policymaker"]["policymaker_id"]
