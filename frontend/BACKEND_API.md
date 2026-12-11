# KisaanMadad — Backend API & Functionality Specification

This document lists the backend endpoints and server-side functionality that the Android frontend (`app/`) needs. It is derived directly from the screens and data models in the frontend code, and follows the architecture in the project report (FastAPI + PostgreSQL, NASA POWER, AMIS Punjab, CNN-LSTM).

Today the frontend runs on **in-app stand-ins** in `app/src/main/java/com/kisaanmadad/app/data/`. Each section below names the stand-in that the endpoint replaces, so wiring the backend means swapping those calls for HTTP requests.

---

## 1. Conventions

| Item | Convention |
|---|---|
| Base URL | `https://<host>/api/v1` |
| Transport | HTTPS only (TLS — SRS 4.4.4). JSON bodies, `gzip` responses. |
| Auth | `Authorization: Bearer <access_token>` (JWT) on every endpoint except `/auth/*`, `/health`, and `/reference/*`. |
| IDs | UUID for users; integer/slug for reference data (e.g. `mandi_id: "faisalabad-grain"`). |
| Dates | ISO-8601 (`2026-10-22`, `2026-10-22T09:42:00Z`). |
| Prices | **PKR per 40 kg (maund)**. 1 tonne = 25 maunds. |
| Area | Hectares (`_ha`) for irrigation/jurisdiction; acres (`_acres`) for crop/finance inputs. |
| Water | Millimetres (`_mm`) for depths, cubic metres (`_m3`) for volumes, cusecs for discharge. |
| Enums | lower_snake_case strings: `wheat`, `cotton`, `rice`; `rabi`, `kharif`; `initial`, `development`, `mid`, `late`. |
| Caching | Every GET returns `ETag` and `Last-Modified`; the client sends `If-None-Match` to support offline-first sync (Sec. 6.4.1). |
| Errors | `{"error": {"code": "OTP_EXPIRED", "message": "…", "details": {}}}` with an appropriate 4xx/5xx status. |

**Data provenance fields.** Any response built from external data should include `data_as_of` (timestamp of the underlying source data) and `source` (e.g. `"AMIS Punjab"`, `"NASA_POWER"`). The UI shows "updated …" labels and stale-data banners based on these.

---

## 2. Screen → endpoint map

| Screen (frontend file) | Endpoints used |
|---|---|
| Splash, Onboarding (`auth/AuthScreens.kt`) | `GET /health`, `GET /sync/status` (optional warm-up) |
| Phone login, OTP (`auth/AuthScreens.kt`) | `POST /auth/otp/request`, `POST /auth/otp/verify` |
| Profile setup / Edit profile (`auth/AuthScreens.kt`) | `GET /reference/districts`, `GET /me`, `PUT /me` |
| Home dashboard (`home/HomeScreen.kt`) | `GET /dashboard` (or the individual endpoints it aggregates) |
| Notifications (`home/HomeScreen.kt`) | `GET /notifications`, `POST /notifications/read` |
| Price forecast (`forecast/ForecastScreens.kt`) | `GET /reference/mandis`, `GET /prices/history`, `GET /forecasts`, `GET /outlook`, `GET /insights`, `GET /forecasts/compare` |
| Price alerts (`forecast/ForecastScreens.kt`) | `GET/POST/PATCH/DELETE /alerts/rules`, `GET /notifications?type=price` |
| Crop advisor (`crops/CropScreens.kt`) | `GET /reference/districts`, `POST /recommendations` |
| Crop detail (`crops/CropScreens.kt`) | `GET /recommendations/{run_id}`, `GET /reference/crops`, `GET /prices/latest` |
| Irrigation planner (`irrigation/IrrigationScreens.kt`) | `POST /irrigation/schedules` |
| Climate data (`irrigation/IrrigationScreens.kt`) | `GET /weather` |
| Finance — Summary/Revenue/Expenses/Loan (`finance/FinanceScreen.kt`) | `GET /prices/latest`, `GET /forecasts`, `/finance/expenses`, `/finance/loans`, `/finance/revenue-plan`, `GET /reference/loan-products` |
| Settings (`settings/SettingsScreens.kt`) | `GET/PUT /me`, `PUT /me/preferences`, `POST /auth/logout` |
| Language (`settings/SettingsScreens.kt`) | `PUT /me` (`pref_language`) |
| Data & sync (`settings/SettingsScreens.kt`) | `GET /sync/status`, `GET /sync/bundle`, `GET /models/forecast/tflite` |

---

## 3. Authentication (SRS 4.2.5-1)

The app signs users in with their email address plus a 6-digit OTP delivered by email (SMS was dropped: it needs a paid gateway). The UI shows the server's `resend_after` countdown. **Implemented** in `kisaanmadad/auth.py`.

### `POST /auth/otp/request`
```json
// request
{ "email": "officer@agripunjab.gov.pk" }
// 200
{ "request_id": "otp_8f2c…", "expires_in": 300, "resend_after": 45 }
```
- Sent over SMTP (`KISAANMADAD_SMTP_*`); without SMTP config the code is written to the server log.
- Requesting a new code invalidates earlier ones. Limits: one request per 45 s (`429 OTP_RESEND_TOO_SOON`) and 5 per hour per email and per IP (`429 OTP_RATE_LIMITED`), both with `retry_after`.
- Errors: `EMAIL_INVALID`, `OTP_DELIVERY_FAILED` (502).

### `POST /auth/otp/verify`
```json
// request
{ "request_id": "otp_8f2c…", "email": "officer@agripunjab.gov.pk", "code": "123456" }
// 200
{
  "access_token": "…", "refresh_token": "…", "token_type": "bearer", "expires_in": 3600,
  "is_new_user": true,
  "policymaker": null            // populated when is_new_user = false
}
```
- `is_new_user` is true until the profile has been created with consent (`PUT /me`). True sends the app to **Profile setup**; false sends it to **Home**.
- Errors: `OTP_INVALID` (with `attempts_remaining`), `OTP_EXPIRED`, `OTP_TOO_MANY_ATTEMPTS` (after 5 wrong codes).

### `POST /auth/demo`
Demo mode only (`KISAANMADAD_DEMO_MODE=true`; otherwise `404 DEMO_DISABLED`). Signs in to the demo account without an emailed code and returns the same body as `/auth/otp/verify`, with `is_new_user: false` and a complete profile. `GET /health` reports `demo_mode` so the sign-in screen knows whether to offer it.

### `POST /auth/refresh`
Takes `{ "refresh_token": "…" }` and returns a new token pair. Refresh tokens rotate: each one works once (`401 REFRESH_INVALID` afterwards).

### `POST /auth/logout`
Takes `{ "refresh_token": "…" }` and revokes it (204). Triggered from **Settings → Sign out**. Device push-token cleanup is still to do.

## 4. Policymaker profile & preferences (SRS 4.2.5-2/3, Use case 4.6)

### `GET /me` · `PUT /me`
```json
{
  "policymaker_id": "6b1d…",
  "email": "officer@agripunjab.gov.pk",
  "name": "Naail Rayaan",
  "designation": "Deputy Director, Planning",
  "department": "Agriculture Department, Punjab",
  "district_id": "faisalabad",
  "jurisdiction_ha": 12500,
  "pref_language": "en",              // "en" | "ur"
  "share_location": true,
  "location_lat": 31.42, "location_long": 73.08,   // only when share_location = true
  "consent": { "pii": true, "accepted_at": "2026-10-22T09:40:00Z" }
}
```
- `PUT` must reject a request without `consent.pii = true` on first creation. The UI does not let users submit without ticking consent.
- **Offline behaviour:** the client saves the profile locally first and retries the `PUT` when connectivity returns (Use case 4.6, alt. flow 3a). Make `PUT /me` idempotent.

### `PUT /me/preferences`
```json
{
  "push_enabled": true,
  "irrigation_reminders": true,
  "weekly_digest": false,
  "refresh_interval": "6h"          // "1h" | "6h" | "24h" | "manual"
}
```

### `POST /me/devices`
Registers an FCM token so the backend can send push notifications: `{ "fcm_token": "…", "platform": "android", "app_version": "1.0.0" }`.

> Replaces: `AppState` profile fields and notification toggles.

---

## 5. Reference data

These endpoints are read-mostly. The client caches them for offline use and they change rarely.

### `GET /reference/districts`
District centroids are what the backend uses to query NASA POWER.
```json
[{
  "district_id": "faisalabad", "name": "Faisalabad",
  "lat": 31.42, "lon": 73.08, "elevation_m": 184,
  "climatology": {
    "rabi":   { "mean_temp_c": 17.2, "rain_mm": 95 },
    "kharif": { "mean_temp_c": 31.9, "rain_mm": 310 }
  },
  "nearest_mandi_km": 8
}]
```

### `GET /reference/mandis`
`[{ "mandi_id": "faisalabad-grain", "name": "Faisalabad Grain Market", "district_id": "faisalabad" }]`

### `GET /reference/commodities`
`[{ "commodity": "wheat", "label": "Wheat", "unit": "PKR/40kg" }, …]` — covers wheat, cotton (phutti), and rice (basmati).

### `GET /reference/crops`
Candidate crops with their FAO crop-calendar thresholds. The MCDM engine and the Crop detail calendar both use this data.
```json
[{
  "crop_id": "wheat", "name": "Wheat", "season": "rabi",
  "t_opt_min_c": 12, "t_opt_max_c": 25,
  "water_need_mm": 450,
  "sow_start_month": 11, "sow_end_month": 12,
  "harvest": "Apr – May", "duration_days": 150,
  "demand_index": 0.94, "yield_t_per_acre": 1.35,
  "kc": { "initial": 0.40, "development": 0.775, "mid": 1.15, "late": 0.40 },
  "note": "Staple with assured MSP procurement…"
}]
```
The frontend currently has 8 candidates (Wheat, Canola, Chickpea, Potato, Rice, Cotton, Maize, Mung Bean) and Kc values for Wheat, Cotton, Rice, Maize, and Sugarcane.

### `GET /reference/loan-products`
Supplies the loan preset chips on the Loan tab, which are currently hardcoded:
`[{ "name": "ZTBL", "annual_rate_pct": 14.5 }, { "name": "Kissan Package", "annual_rate_pct": 0 }, { "name": "Commercial", "annual_rate_pct": 21 }]`

> Replaces: `Districts`, `Mandis`, `Commodity`, `CandidateCrops`, and `IrrigatedCrop` in `Models.kt` / `RecommendationEngine.kt` / `IrrigationEngine.kt`.

---

## 6. Price history and forecasting (SRS 4.2.1, Use case 4.2)

**Implemented** in `kisaanmadad/prices.py`. Rules that keep the numbers decision-grade:

- History is every AMIS report after sanitization (`kisaanmadad/sanitize.py`, documented in `docs/data-sources.md`). Nothing is interpolated, and reporting gaps stay gaps.
- **Repaired** reports (provable extra/missing zero or per-40 kg entry) carry `corrected_from` (the published value) and `correction`. **Excluded** reports are returned with `flagged: true` and a `reason`, and never enter the trend, statistics or model.
- **Forecasts cover only the next AMIS report**, the horizon the model was tested on. There are no multi-day paths.
- A forecast is offered only when the model's 21 input reports fall within 120 days. Mandis that report a few times a year are history-only, with `forecast_available: false` and a `forecast_note`.

### `GET /reference/mandis?commodity=wheat`
Mandis with an AMIS report in the last 30 days:
`[{ "mandi_id": "faisalabad", "name": "Faisalabad", "commodities": ["wheat"], "forecast_available": true, "forecast_note": null }]`

### `GET /prices/history?commodity=wheat&mandi_id=faisalabad&period=6m`
`period` is `1m`, `6m` or `1y`, ending today (PKT); `from`/`to` (YYYY-MM-DD) override it.
```json
{
  "mandi_name": "Faisalabad", "unit": "PKR/40kg", "price_basis": "AMIS fair-quality price (FQP)",
  "from": "2026-04-24", "to": "2026-10-23",
  "points": [{ "date": "2026-08-27", "price": 6300.0, "flagged": true, "reason": "isolated_deviation" },
             { "date": "2024-04-20", "price": 3440.0, "flagged": false, "corrected_from": 34400.0, "correction": "decimal_x0.1" }, …],
  "trend": [{ "date": "2026-08-28", "price": 4700.0 }, …],   // trailing mean, omitted where too few reports
  "trend_window_days": 30,                                    // 7 for 1m
  "summary": {
    "report_count": 169, "window_days": 183, "excluded_count": 1, "corrected_count": 0,   // report_count = clean reports
    "latest": { "date": "2026-10-22", "price": 5150.0 }, "days_since_latest": 1,
    "longest_gap": { "days": 4, "from": "2026-05-26", "to": "2026-05-30" },
    "start": { "date": "2026-04-24", "price": 3450.0 }, "change_pct": 49.28,   // null with fewer than 2 reports
    "high": {…}, "low": {…}, "mean": 4215.3
  },
  "data_as_of": "2026-10-22", "source": "AMIS Punjab"
}
```

### `GET /forecasts?commodity=wheat&mandi_id=faisalabad`
```json
{
  "horizon": "next_reported_observation", "typical_gap_days": 1.0,
  "latest": { "date": "2026-10-22", "price": 5150.0 },
  "forecast": { "median": 5150.2, "lower": 5101.0, "upper": 5190.5, "confidence_level": 0.8,
                "tested_coverage": 0.81, "test_period": { "start": "2026-01-01", "end": "2026-10-22" } },
  "movement": { "level": 0.8, "unchanged_share": 0.65, "move_range_pct": 4.0,
                "move_lower": 4951.9, "move_upper": 5356.0, "move_coverage": 0.8 },
  "confidence": { "level": "high", "label": "High confidence", "score": 99, "tested_level": "high",
                  "typical_error_pct": 1.1, "hit_rate": 0.818,
                  "summary": "Past forecasts like this were off by about 1.1% on average. 8 in 10 actual prices fell inside the range.",
                  "cautions": [] },
  "weather_context": { "belt": ["faisalabad", "sahiwal", "sargodha", "okara", "multan", "bahawalpur"],
                       "window_start": "2026-09-20", "window_end": "2026-10-19", "rain_mm": 15.5, "rain_normal_mm": 11.5,
                       "mean_temp_c": 31.1, "mean_temp_normal_c": 29.7, "max_temp_c": 42.1,
                       "climatology": "1991-2009", "source": "NASA POWER" },   // latest published 30 days
  "change_pct": 0.0, "alert_triggered": false,
  "model": { "name": "Persistence", "method": "last_observation", "variant": null, "uses_weather": false,
             "uses_other_mandis": false, "version": "last_observation_baseline_v3", "mae": 43.1, "wape": 1.13 },  // test-period metrics
  "warnings": [{ "code": "LATEST_UNCONFIRMED", "message": "…" }],   // also STALE, MODEL_FALLBACK
  "data_as_of": "2026-10-22", "days_since_latest": 1, "is_stale": false, "source": "AMIS Punjab"
}
```
- The method per crop (CNN-LSTM or last-observation persistence) is chosen on 2025 reports; `tested_coverage`, `mae`, `wape` and `move_coverage` come from Jan–Oct 2026 reports that no training or selection step saw (see `docs/modeling.md`).
- `confidence`: how far to trust this forecast (`kisaanmadad/confidence.py`). `typical_error_pct` is the served method's 2026 test WAPE and sets `tested_level` (≤10% high, ≤25% medium, else low); `score` = 100 − that error. Each entry in `cautions` (latest report >7 days old, unconfirmed ≥15% jump, model fallback, reports only every 7+ days, range >1.5× wider than in testing) lowers `level` one step. The app shows `label`, `score`, `summary` and `cautions`.
- `movement`: share of next reports that were unchanged, and the range holding 80% of actual moves. Many series repeat prices for days, which can make the 80% interval zero-width.
- `422 FORECAST_UNAVAILABLE` for history-only mandis.
- `LATEST_UNCONFIRMED` fires when the latest report moved ≥15%. The newest report has no later neighbour, so the sanitizer cannot fully check it yet.

### `GET /forecasts/compare?commodity=wheat&period=6m`
One row per mandi, sorted by latest price: `{ mandi_id, name, latest, period_change_pct, period_start, next_change_pct, report_count, sparkline }`. `next_change_pct` is null for history-only mandis.

### `GET /insights?commodity=wheat&mandi_id=faisalabad&period=6m&lat=31.52&lon=74.36&origin_label=Lahore%20district`
Feeds the Mandi Prices dashboard. All text comes from fixed templates in `kisaanmadad/insights.py` over data the other endpoints serve, so it is reproducible and tested (`tests/test_insights.py`). `lat`/`lon` are the user's district centre (or device location). Distances are straight-line km, not road distance.
```json
{
  "headline": "Wheat at Faisalabad: Rs 5,150 per 40 kg (22 Oct), up 49% over 6 months and 8% above the Punjab median of Rs 4,770.",
  "outlook": "Next report: most likely unchanged at Rs 5,150; 71% of next reports did not change in 2026. If it moves, expect Rs 4,976–5,330 (±3.5%).",
  "kpis": { "latest_price": 5150, "latest_date": "2026-10-22", "change_pct": 49.3, "change_since": "2026-04-25",
            "vs_punjab_pct": 8.0, "rank": 2, "rank_of": 15, "distance_km": 120.7, "unchanged_share": 0.709, "move_range_pct": 3.5 },
  "punjab": { "median": 4770, "count": 15, "max": {…}, "min": {…}, "rank": 2, "vs_median_pct": 8.0 },
  "insights": [
    { "kind": "nearest", "tone": "neutral", "title": "Faisalabad is your nearest mandi", "text": "…" },
    { "kind": "nearby_gap", "tone": "positive", "title": "Higher price within 100 km: …", "text": "…", "mandi_id": "…" },
    { "kind": "position" | "trend" | "data" | "weather", … }
  ],
  "nearby": [ /* /forecasts/compare rows plus distance_km, current, forecast_available; nearest first */ ],
  "forecast_note": null,
  "distance_note": "Straight-line distance from your district centre (or device location), not road distance."
}
```
- **Comparisons:** a mandi counts as "current" only if it reported in the last 14 days. The Punjab median excludes the selected mandi.
- **Trend:** the trend card compares the mandi's change with the median of other mandis' changes over the same period (local vs province-wide).
- **Advice:** "Higher price within 100 km" appears only for a gap of at least 2%, and always carries a transport-cost caveat. Cards with `mandi_id` switch the dashboard to that mandi.
- **Outlook wording:** follows the tested unchanged share. "Most likely unchanged" is used only when at least 50% of 2026 next reports were unchanged.

`GET /reference/mandis` and `GET /forecasts/compare` also accept `lat`/`lon` and then return `distance_km`. Mandi coordinates come from `reference/mandi_locations.csv`: OpenStreetMap Nominatim, settlements only, reviewed. All 54 mandis reporting in the last year are located. 5 inactive names are not found.

### `GET /outlook?commodity=wheat&mandi_id=faisalabad`
Long-range outlook from the latest report: 1, 3, 6 and 12 months. Prices are PKR/40kg. `horizons` always has four entries (one shown):
```json
{
  "commodity": "wheat", "mandi_id": "faisalabad", "unit": "PKR/40kg",
  "origin_date": "2026-10-22", "latest_price": 5150.0,
  "horizons": [
    { "horizon": "6m", "days": 182, "target_date": "2027-04-22",
      "method": "seasonal", "method_label": "Seasonal norm",
      "median": 5168.9, "lower": 3822.6, "upper": 6970.2,
      "median_change_pct": 0.37, "lower_change_pct": -25.8, "upper_change_pct": 35.3,
      "seasonal_norm_change_pct": [-13.4, 0.37, 16.0],
      "tested": {
        "served":   { "pinball": 0.0615, "mae_pct": 17.7, "coverage": 0.478, "width_pct": 24.2 },
        "seasonal": { "pinball": 0.0615, "mae_pct": 17.7, "coverage": 0.478, "width_pct": 24.2 },
        "skill_vs_best_baseline": 0.005, "skill_lower_95": -0.062, "best_model": "cnn_lstm_mandis" },
      "confidence": { "level": "medium", "label": "Medium confidence", "score": 82, "typical_error_pct": 17.7,
                      "hit_rate": 0.8, "summary": "…", "cautions": [] } }
  ],
  "climate": { "rain_90": 123.1, "temp_30": 0.99, "deficit_90": -1.40, "heat_days_30": 8.0, "…": "…" },
  "backtest": "Yearly rolling origin 2019–2025: each year forecast using only data available before it.",
  "source": "AMIS Punjab; NASA POWER (FAO-56 water balance)"
}
```
- `method`: `persistence`, `seasonal` or a model name (`gbm_mandis`, `cnn_lstm_mandis`, …). A model is served only where it beat both baselines with a 95% year-bootstrap lower bound above zero; see `docs/modeling.md`.
- `lower`/`upper`: the 80% range, widened by a CQR margin from the backtest. `tested.*.coverage` is the raw p10–p90 coverage before that margin.
- `tested.served.mae_pct`: typical error of the median. `confidence` rates each horizon from it with the same thresholds as `/forecasts`; its only caution is a latest report more than 30 days old.
- `seasonal_norm_change_pct`: p10/p50/p90 of the crop's past changes over this horizon from the same calendar month.
- `climate`: crop-belt anomalies against 1991–2009. `rain_*` in mm, `temp_*` in °C, `deficit_*` (FAO-56 ET0 − 0.8 × effective rain) in mm/day, `heat_days_30` as a count; windows of 30, 90 and 180 days ending 5 days before `origin_date`.

### `GET /prices/latest?commodity=wheat&mandi_id=faisalabad`
`{ "price": 5150.0, "record_date": "2026-10-22", "unit": "PKR/40kg", "source": "AMIS Punjab" }`

### `GET /models/forecast?commodity=wheat`
Not used by the app (the Model insights screen was removed); kept for evaluation tooling. Both rows are scored on the same Jan–Oct 2026 test reports for the commodity's app series.
```json
{
  "active_model": { "name": "Persistence", "version": "last_observation_baseline_v2", "training_start": "2010-01-05",
                    "training_end": "2026-10-22", "training_device": "mps", "updated_at": "…" },
  "validation": { "test_start": "2026-01-01", "test_end": "2026-10-22", "unit": "PKR/40kg", "design": "…" },
  "benchmarks": [
    { "model": "Persistence", "mae": 43.1, "wape": 1.13, "mape": 1.16, "interval_level": 0.8, "interval_coverage": 0.817, "observations": 4245, "selected": true },
    { "model": "CNN-LSTM",    "mae": 43.6, "wape": 1.15, "mape": 1.18, "interval_level": 0.8, "interval_coverage": 0.848, "observations": 4245, "selected": false }
  ],
  "selection": { "relative_mae_improvement": -0.0053, "improvement_lower_95": -0.0149, "rule": "…" },
  "notes": ["…"]
}
```

### `GET /models/forecast/tflite`
`{ "version": "1.3", "size_bytes": 5033164, "sha256": "…", "download_url": "…" }` — on-device TensorFlow Lite weights for offline inference (SRS Table 4.8).

> Replaces: `ForecastEngine.forecast()`, `ForecastEngine.latestPrice()`, and `ForecastEngine.benchmarks()`.

---

## 7. Price alerts (SRS 4.2.1-4) — implemented (`kisaanmadad/planning.py`)

### `GET /alerts/rules` · `POST /alerts/rules` · `PATCH /alerts/rules/{rule_id}` · `DELETE /alerts/rules/{rule_id}`
```json
{ "rule_id": 3, "commodity": "tomato", "mandi_id": "faisalabad", "mandi_name": "Faisalabad",
  "kind": "rise", "threshold_pct": 10.0, "enabled": true }
```
- `POST` body: `{ commodity, mandi_id, kind, threshold_pct, enabled }`; `kind` is `rise` | `fall` | `anomaly` (422 `KIND_INVALID` otherwise). The mandi name comes from AMIS. A new rule is evaluated at once.
- `PATCH` body: `{ "enabled": false }` and/or `{ "threshold_pct": 8 }`. `DELETE` returns 204.
- Evaluation (server-side, after every daily AMIS refresh and on every `GET /notifications`):
  - `rise` / `fall`: latest report vs the report nearest 30 days earlier (20–45 days back); fires when the change reaches `threshold_pct`.
  - `anomaly`: the latest report is outside the 80% range forecast from the reports before it.
  - Each rule fires at most once per report date (`dedupe_key` = rule id, rule creation time, report date).

---

## 8. Notifications — implemented

### `GET /notifications?limit=30`
Evaluates the user's enabled rules against the latest reports, then returns triggered alerts, newest first:
```json
{
  "unread_count": 1,
  "items": [{
    "notification_id": 1, "rule_id": 3, "kind": "rise", "commodity": "tomato", "mandi_id": "faisalabad",
    "title": "Tomato up 64% at Faisalabad",
    "body": "Rs 7,400 per 40 kg on 15 Nov, from Rs 4,500 on 16 Oct. Your alert: a rise of 10% or more within 30 days.",
    "report_date": "2026-11-15", "created_at": "2026-11-15T14:19:02+00:00", "read": false
  }]
}
```
The app's `AlertWorker` (WorkManager, every 6/12/24 h while connected, and when the app opens) calls this and shows each new item once as an Android notification.

### `POST /notifications/read`
`{ "ids": [1, 2] }`, or `{}` to mark everything read. Returns `{ "marked": n }`.

### `GET /reference/district-climate?district_id=faisalabad`
Crop-advisor inputs: NASA POWER 1991–2020 season normals (Rabi Nov–Apr, Kharif May–Oct).
`{ "district_id": "faisalabad", "normal": "1991-2020", "source": "NASA POWER", "rabi": { "mean_temp_c": 19.0, "rain_mm": 97.0, "years": 29 }, "kharif": { "mean_temp_c": 33.7, "rain_mm": 274.0, "years": 30 } }`; 404 `UNKNOWN_DISTRICT`.

---

## 9. Crop recommendation — MCDM (SRS 4.2.2, Use case 4.3, Eq. 5.1)

### `POST /recommendations`
```json
// request
{
  "district_id": "faisalabad",
  "season": "rabi",
  "sowing_month": 11,
  "land_acres": 1000,
  "water_availability": "medium",            // low | medium | high
  "weights": { "alpha": 0.30, "beta": 0.30, "gamma": 0.25, "delta": 0.15 }   // optional; defaults if omitted
}
// 200
{
  "run_id": "rec_5c1e…",
  "inputs": {
    "season_mean_temp_c": 17.2,
    "rainfall_mm": 95,
    "canal_allocation_mm": 480,
    "water_available_mm": 575,
    "source": "NASA_POWER", "lat": 31.42, "lon": 73.08, "data_as_of": "2026-10-21"
  },
  "weights_normalized": { "alpha": 0.30, "beta": 0.30, "gamma": 0.25, "delta": 0.15 },
  "results": [{
    "rank": 1, "crop_id": "wheat",
    "score": 91.4,                          // 0–100
    "w_t": 1.00, "w_p": 0.99, "w_m": 0.88, "w_d": 1.00,
    "expected_output_t": 1350,
    "explanations": {
      "thermal": "Season mean 17.2°C vs FAO optimum 12–25°C",
      "water":   "575 mm available vs 450 mm requirement",
      "market":  "Demand index 94 · nearest mandi 8 km",
      "window":  "Target Nov vs FAO window Nov–Dec"
    }
  }]
}
```
**Scoring rules the backend must implement.** These are the current frontend logic in `RecommendationEngine.rank()`:
- Filter candidates by `season`.
- **W_T:** 1 inside `[t_opt_min, t_opt_max]`; otherwise `max(0, 1 − distance/8)`.
- **W_P:** `ratio = water_available / water_need`. If `ratio ≥ 1`, score `1 − min(0.15, (ratio−1)·0.05)`; else `ratio^1.3`. Water available = seasonal rainfall + canal allocation (low 220 / medium 480 / high 900 mm).
- **W_M:** `0.7·demand_index + 0.3·(1 − min(0.35, mandi_km/60))`.
- **W_D:** 1 inside the sowing window; 0.6 at one month off; 0.35 at two months; otherwise 0.15 (circular month distance).
- **S_c** = `(αW_T + βW_P + γW_M + δW_D) × 100` with weights normalised to sum to 1. Sort descending.
- **Errors:** `400 WEIGHTS_INVALID` if any weight is negative (matches unit test UT-03 in the report). `422` if `land_acres ≤ 0`.
- **Location fallback:** if location polling fails, the UI asks for manual district confirmation (Use case 4.3, alt. flow 2a). The API always takes an explicit `district_id`.

### `GET /recommendations/{run_id}`
Returns the stored run. The Crop detail screen re-opens a result by `run_id` + `crop_id`, then combines it with `/reference/crops` (calendar) and `/prices/latest` (revenue estimate for wheat/cotton/rice).

> Replaces: `RecommendationEngine.rank()` and `AppState.lastRecommendation`.

---

## 10. Weather — forecast and recent observations

### `GET /weather?district_id=lahore&days=7`
Today and the next `days` (1–16) for the district centroid, plus the last 30 observed days. The backend caches each district for 30 minutes; the app never calls the sources directly.

- **Forecast:** Open-Meteo (a blend of ECMWF, GFS and other national models). NASA POWER only publishes observations, a few days late, so it cannot supply today or the coming week.
- **Recent:** NASA POWER, the same table the price outlook uses, against the 1991–2009 normal.

```json
{
  "district_id": "lahore", "lat": 31.52, "lon": 74.36, "elevation_m": 219.0,
  "current": { "time": "2026-10-23T13:15", "temp_c": 27.9, "rh_pct": 48, "wind_u2_ms": 0.59,
               "weather_code": 0, "condition": "Clear sky", "is_day": true },
  "days": [{
    "date": "2026-10-23", "weather_code": 53, "condition": "Drizzle",
    "t_max_c": 28.3, "t_min_c": 17.6, "precip_mm": 0.9, "precip_probability_pct": 20,
    "rh_mean_pct": 71, "wind_u2_ms": 1.2, "solar_rs_mj_m2": 13.9, "et0_mm": 2.6
  }],
  "stale": false,
  "source": "Open-Meteo forecast (ECMWF, GFS and other national models)",
  "data_as_of": "2026-10-23T08:20:11+00:00",
  "recent": { "source": "NASA POWER", "through": "2026-10-20", "days": 30, "rain_mm": 18.4, "rain_normal_mm": 13.1,
              "temp_mean_c": 29.1, "temp_anomaly_c": 1.1, "normal_period": "1991-2009" }
}
```
- `wind_u2_ms` is the 10 m wind converted to 2 m (FAO-56 Eq. 47, × 0.748).
- `et0_mm` is Open-Meteo's own FAO-56 estimate. The app's irrigation planner computes its own Penman-Monteith from the same inputs.
- Any value can be `null`. When humidity, wind or radiation is missing, the planner falls back to Hargreaves.
- If Open-Meteo is unreachable, the last cached forecast (up to 12 h old) is served with `"stale": true`; otherwise the response is `503 WEATHER_UNAVAILABLE`.
- `recent` is `null` when no NASA POWER table is loaded.
- Districts are the app's ten district centroids (`kisaanmadad/weather.py`); any other id returns `404 UNKNOWN_DISTRICT`.
- Used by: Home weather hero, Climate data screen, Irrigation planner.

---

## 11. Irrigation scheduling — FAO-56 (SRS 4.2.3, Use case 4.4, Eq. 5.2–5.4)

### `POST /irrigation/schedules`
```json
// request
{
  "district_id": "faisalabad",                 // or "lat"/"lon" when share_location = true
  "crop": "wheat",
  "growth_stage": "development",
  "area_ha": 12500,
  "method": "flood",                           // flood (η 0.60) | furrow (0.70) | sprinkler (0.80) | drip (0.90)
  "discharge_cusec": 450,
  "start_date": "2026-10-22"
}
// 200
{
  "schedule_id": "irr_77…",
  "et0_method": "penman_monteith",             // or "hargreaves"
  "fallback_reason": null,                     // e.g. "WS2M and RH2M unavailable from NASA POWER"
  "kc": 0.775,
  "summary": {
    "weekly_et0_mm": 31.2, "weekly_etc_mm": 24.2, "weekly_net_mm": 21.4,
    "gross_m3": 1932000, "events": 1, "flow_hours": 42.1
  },
  "days": [{
    "date": "2026-10-24",
    "weather": { /* same shape as /weather day */ },
    "et0_mm": 3.9, "etc_mm": 3.0,
    "effective_rain_mm": 0.0, "net_mm": 3.0,
    "irrigate": true,
    "gross_m3": 1932000, "flow_hours": 42.1,
    "window": { "start": "06:00", "end": "00:06+2d" }
  }]
}
```
**Computation the backend must implement.** This mirrors `IrrigationEngine`:
1. Fetch the 7-day weather from the NASA POWER cache (§10).
2. **ET₀:** use FAO-56 Penman-Monteith (Eq. 5.2) when Rs, T, RH, and u₂ are all present. Compute pressure from elevation, γ, Δ, es/ea, Ra (FAO-56 Eq. 21), Rso, Rns = 0.77·Rs, Rnl, and Rn, with G = 0.
3. **Fallback:** if wind or humidity is missing, or the NASA call fails, use **Hargreaves-Samani** (Eq. 5.3): `0.0023 · 0.408·Ra · (Tmean + 17.8) · √(Tmax − Tmin)`. Set `et0_method` and `fallback_reason` (SRS 4.4.3, Sec. 6.4.2, unit test UT-02).
4. **ETc** = Kc(stage) × ET₀ (Eq. 5.4). Effective rain = 0.8 × P when P > 2 mm.
5. **Trigger:** track the soil-water deficit and irrigate when it reaches the stage threshold (initial 10, development 16, mid 24, late 20 mm). Starting deficit is 55% of the threshold.
6. **Volume:** `gross_m3 = deficit_mm × 10 × area_ha / η`. **Duration:** `gross_m3 / (discharge_cusec × 101.94)` hours.
7. Persist to `IrrigationSchedule` (ER diagram), including `et0_value`, `etc_value`, `water_volume`, `schedule_date`, and `status`.

**Offline:** the client keeps a local Hargreaves implementation so scheduling still works without connectivity (Sec. 6.2.3). Server and client must produce the same numbers for the same inputs, so keep both implementations aligned.

### `GET /irrigation/schedules?limit=10` *(optional)*
History of generated schedules for the user.

> Replaces: `IrrigationEngine.plan()`, `penmanMonteith()`, `hargreaves()`, and `weekWeather()`.

---

## 12. Financial planning (SRS 4.2.4, Use case 4.5, Eq. 5.5–5.6)

The calculators are **deterministic and must work offline** (Sec. 6.2.3), so EMI, revenue, Np, and margin stay computed **on the device** (`FinanceEngine`). The backend's job is to **persist** the user's records (`LoanRecord` and `ExpenseRecord` in the ER diagram) and supply live prices.

### Expenses — `GET /finance/expenses` · `POST` · `DELETE /{expense_id}` (implemented)
```json
{ "expense_id": 1, "category": "seed", "amount_pkr": 1850000.0, "note": "Certified wheat seed", "spent_on": "2026-11-15" }
```
`category` is `seed | fertilizer | pesticide | irrigation | labour | transport | arthi | machinery` (422 `CATEGORY_INVALID` otherwise); `spent_on` defaults to today.
`POST` must be idempotent: the client sends a `client_id` so offline-queued inserts are not duplicated when they sync.

### Saved loan scenarios — `GET /finance/loans` · `POST` · `DELETE /{id}`
```json
{ "loan_id": "ln_3", "principal": 25000000, "interest_rate": 14.5, "tenure_months": 36,
  "emi": 860524, "product": "ZTBL", "created_at": "2026-10-22T10:00:00Z" }
```
The server recomputes `emi` to validate the client value. Formula: `EMI = P·r(1+r)ⁿ / ((1+r)ⁿ − 1)`, with `r` = annual rate ÷ 12 ÷ 100.

### Revenue plan — `GET /finance/revenue-plan` · `PUT /finance/revenue-plan`
```json
{ "commodity": "wheat", "mandi_id": "faisalabad-grain", "area_acres": 5000,
  "yield_t_per_acre": 1.65, "price_override": null }
```
The plan currently lives only in memory (`RevenueState`). Persisting it lets the Summary tab and Home "Financial snapshot" survive restarts.
- **Live rate:** comes from `GET /prices/latest`.
- **Scenarios:** pessimistic / median / optimistic come from the day-30 `lower` / `median` / `upper` values in `GET /forecasts`.

### `GET /finance/summary?season=rabi-2026` *(optional)*
`{ "revenue": …, "expenses": …, "net_profit": …, "gross_margin_pct": …, "break_even_price": …, "cost_per_acre": … }`
This is a server-side mirror of the Summary tab, useful for the weekly digest and future web dashboards.

---

## 13. Home dashboard aggregate

### `GET /dashboard?district_id=faisalabad`
A single round-trip for the Home screen. Recommended because of the 3G performance target.
```json
{
  "weather_today": { /* /weather day */, "et0_mm": 4.1, "condition": "Sunny, clear skies" },
  "priority_alert": { /* newest unread price notification or null */ },
  "market_pulse": [{ "commodity": "wheat", "current_price": 3982, "change_pct_30d": 4.4, "sparkline": [ … ] }],
  "top_recommendations": [{ "crop_id": "wheat", "score": 91 }],     // top 3, current season
  "water_plan": { "crop": "wheat", "stage": "development", "gross_m3": 1932000,
                  "daily_etc_mm": [ … 7 ], "irrigate_days": [2], "et0_method": "penman_monteith" },
  "finance_snapshot": { "projected_revenue": …, "tracked_expenses": …, "gross_margin_pct": … },
  "sources": { "AMIS": "ok", "NASA_POWER": "ok", "FAO56": "ok" },
  "unread_notifications": 3
}
```

---

## 14. Sync & offline cache (Sec. 6.4.1)

### `GET /sync/status`
Feeds the **Data & sync** screen.
```json
{
  "last_sync": "2026-10-22T09:42:00Z",
  "sources": [
    { "name": "AMIS",        "status": "ok",       "new_records": 642,  "total_records": 94000,  "updated_at": "…" },
    { "name": "NASA_POWER",  "status": "degraded", "detail": "WS2M missing for 2026-10-20", "updated_at": "…" },
    { "name": "FAO_CALENDARS", "status": "ok", "version": "2026.1" },
    { "name": "CNN_LSTM",    "status": "ok", "version": "1.3", "size_bytes": 5033164 }
  ]
}
```

### `GET /sync/bundle?since=2026-10-21T09:42:00Z&district_id=faisalabad`
Returns a gzip-compressed JSON delta of everything the client caches in SQLite: new prices and forecasts, weather for the user's district, reference-data changes, and the current model version. The **Sync now** button calls this, and the UI shows "Downloading compressed JSON deltas…".

### `GET /health`
`{ "status": "ok", "data_as_of": "2026-11-15", "refresh": { "running": false, "last_success": "…", "data_as_of": "2026-11-15" }, "version": "1.1.0", "time": "…" }` — `refresh` is null until the first automatic AMIS refresh.

---

## 15. Background jobs (no endpoint, but required)

| Job | Schedule | What it does |
|---|---|---|
| **AMIS ingestion** | Daily | Fetch the AMIS fair-quality price for wheat, cotton and rice (`scripts/fetch_amis_history.py`), then clean and sanitize it (`scripts/clean_amis_history.py` → `kisaanmadad/sanitize.py`): repair provable unit/decimal slips, exclude unexplained deviations, and keep the source value and reason for every change. Gaps are **not** interpolated. |
| **NASA POWER fetch** | Daily, plus on demand with caching | For each district centroid, pull T2M_MAX, T2M_MIN, RH2M, WS2M, ALLSKY_SFC_SW_DWN, and PRECTOTCORR, then store in `WeatherData`. Record missing parameters so irrigation knows when to fall back. Retry with backoff. |
| **Forecast inference** | Nightly, after ingestion | For each commodity × mandi: Min-Max normalise, run CNN-LSTM with **Monte-Carlo dropout** (N stochastic passes) to get the median and σ → 95% bounds, then store a `Forecast` row per day for 30 days. |
| **Model retraining & benchmarking** | Monthly or manual | Retrain on the latest data, compute RMSE/MAE/MAPE against ARIMA and Prophet, store `ModelVersion` + metrics, and export a new TFLite artifact. |
| **Alert evaluation** | After each forecast run | For each enabled `AlertRule`: a spike (median rise ≥ threshold), a drop, or an anomaly (today's observed price outside yesterday's 95% band) creates a `Notification` and sends an FCM push if `push_enabled`. Do not re-alert on the same rule within 24 h. |
| **Irrigation reminders** | Daily | For users with `irrigation_reminders`, send a push the day before a scheduled `irrigate = true` day. |
| **Weekly digest** | Mondays | For users with `weekly_digest`, send a summary across modules. |
| **OTP cleanup** | Hourly | Expire old OTP requests and purge failed attempts. |

---

## 16. Database changes implied by the frontend

The report's ER diagram (Fig. 4.7) and data dictionary (Tables 4.9–4.10) cover `Policymaker`, `Crop`, `MandiPrice`, `IrrigationSchedule`, `WeatherData`, `LoanRecord`, and `ExpenseRecord`. The frontend needs these changes:

**Fix existing tables**
- `Policymaker.farm_size DECIMAL(5,2)` caps at 999.99, but the UI captures **jurisdiction area in hectares** (default 12,500). Rename it to `jurisdiction_ha` and widen it to `DECIMAL(10,2)`.
- Add `designation VARCHAR(100)`, `department VARCHAR(150)`, `district_id`, `share_location BOOLEAN`, and `consent_accepted_at TIMESTAMPTZ` to `Policymaker`. The profile screen collects all of these.
- `pref_language` defaults to `'UR'` in the data dictionary, but the app is English-first. Change the default to `'EN'`.
- `MandiPrice.mandi_loc VARCHAR` should become a foreign key `mandi_id` → `Mandi`.

**New tables**
- `District` (centroid, elevation, climatology), `Mandi`, `Commodity`, `CandidateCrop` (FAO thresholds + Kc), and `LoanProduct`: reference data.
- `Forecast` (commodity, mandi_id, target_date, median, lower, upper, model_version, generated_at).
- `ModelVersion` (version, trained_at, metrics JSON, tflite_url, is_active).
- `AlertRule` and `Notification`.
- `Device` (FCM tokens).
- `OtpRequest` and `RefreshToken`.
- `RecommendationRun` (inputs JSON, weights, results JSON).
- `RevenuePlan` (one per user per season).

**Indexes**
- `MandiPrice (commodity, mandi_id, record_date)`
- `Forecast (commodity, mandi_id, generated_at DESC)`
- `WeatherData (district_id, record_date)`
- `Notification (policymaker_id, read, created_at DESC)`

---

## 17. Non-functional requirements the backend owns

| Requirement (SRS) | Backend implication |
|---|---|
| Forecast + chart ≤ 3 s on 3G/4G (4.4.1) | Precompute forecasts, gzip responses, and use the `/dashboard` aggregate to cut round-trips. |
| 99.9% availability in harvest months (4.4.3) | Health checks, at least 2 instances behind a load balancer, managed PostgreSQL with backups. |
| Graceful degradation (4.4.3) | Hargreaves fallback server-side plus `et0_method`/`fallback_reason` in responses. Never return 5xx just because NASA POWER is down. |
| No PII without consent (4.4.4) | Store only name, phone, designation/department, and jurisdiction after consent. Location only when `share_location = true`. |
| TLS everywhere (4.4.4) | HTTPS-only, HSTS, no plaintext endpoints. |
| Offline-first (6.4.1) | ETags, `/sync/bundle` deltas, and idempotent writes using `client_id`. |
| Dependency injection / testability (6.6.2) | Wrap the NASA POWER client, AMIS fetcher, model runner, and DB session as FastAPI dependencies so tests can swap in mocks. |

---

## 18. Suggested build order

1. `/health`, auth (OTP + JWT), `/me`, `/reference/*`. This unblocks login and profile.
2. Ingestion jobs (AMIS, NASA POWER), then `/weather` and `/prices/latest`.
3. `/irrigation/schedules`. This is pure computation over cached weather, so it's quick to deliver.
4. `/recommendations`.
5. Forecast pipeline, then `/forecasts`, `/forecasts/compare`, and `/models/forecast`.
6. Alerts + notifications + FCM.
7. Finance persistence, `/dashboard`, `/sync/*`.
