# KisaanMadad — Backend API & Functionality Specification

This document lists the backend endpoints and server-side functionality that the Android frontend (`app/`) needs. It is derived directly from the screens and data models in the frontend code, and follows the architecture in the project report (FastAPI + PostgreSQL, NASA POWER, PAMRA/AMIS, CNN-LSTM).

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

**Data provenance fields.** Any response built from external data should include `data_as_of` (timestamp of the underlying source data) and `source` (e.g. `"PAMRA"`, `"NASA_POWER"`). The UI shows "updated …" labels and stale-data banners based on these.

---

## 2. Screen → endpoint map

| Screen (frontend file) | Endpoints used |
|---|---|
| Splash, Onboarding (`auth/AuthScreens.kt`) | `GET /health`, `GET /sync/status` (optional warm-up) |
| Phone login, OTP (`auth/AuthScreens.kt`) | `POST /auth/otp/request`, `POST /auth/otp/verify` |
| Profile setup / Edit profile (`auth/AuthScreens.kt`) | `GET /reference/districts`, `GET /me`, `PUT /me` |
| Home dashboard (`home/HomeScreen.kt`) | `GET /dashboard` (or the individual endpoints it aggregates) |
| Notifications (`home/HomeScreen.kt`) | `GET /notifications`, `POST /notifications/read` |
| Price forecast (`forecast/ForecastScreens.kt`) | `GET /reference/mandis`, `GET /forecasts`, `GET /forecasts/compare` |
| Model insights (`forecast/ForecastScreens.kt`) | `GET /models/forecast` |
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

The app signs users in with their Pakistani mobile number plus a 6-digit OTP. The UI enforces a 10-digit number starting with `3` (it prepends `+92`) and a 45-second resend timer.

### `POST /auth/otp/request`
```json
// request
{ "phone": "+923001234567" }
// 200
{ "request_id": "otp_8f2c…", "expires_in": 300, "resend_after": 45 }
```
- Send the SMS through a gateway such as Twilio or a local aggregator.
- Rate-limit by phone and IP (e.g. 5 requests/hour). Return `429` with a `retry_after` value.

### `POST /auth/otp/verify`
```json
// request
{ "request_id": "otp_8f2c…", "phone": "+923001234567", "code": "123456" }
// 200
{
  "access_token": "…", "refresh_token": "…", "expires_in": 3600,
  "is_new_user": true,
  "policymaker": null            // populated when is_new_user = false
}
```
- `is_new_user: true` sends the app to **Profile setup**; `false` sends it straight to **Home**.
- Errors: `OTP_INVALID`, `OTP_EXPIRED`, `OTP_TOO_MANY_ATTEMPTS`.

### `POST /auth/refresh`
Takes `{ "refresh_token": "…" }` and returns a new token pair.

### `POST /auth/logout`
Revokes the refresh token and unregisters the device's push token. Triggered from **Settings → Sign out**.

> Replaces: the simulated delays in `LoginScreen` / `OtpScreen` (the demo accepts any 6 digits).

---

## 4. Policymaker profile & preferences (SRS 4.2.5-2/3, Use case 4.6)

### `GET /me` · `PUT /me`
```json
{
  "policymaker_id": "6b1d…",
  "phone_number": "+923001234567",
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

## 6. Price forecasting (SRS 4.2.1, Use case 4.2)

### `GET /forecasts?commodity=wheat&mandi_id=faisalabad-grain&horizon=30`
`horizon` accepts `7`, `14`, or `30`. The response includes 60 days of history so the chart can draw the observed line.
```json
{
  "commodity": "wheat", "mandi_id": "faisalabad-grain",
  "unit": "PKR/40kg",
  "current_price": 3982,
  "history":  [{ "date": "2026-08-24", "avg_price": 3890 }, …],          // 60 points
  "forecast": [{ "date": "2026-10-23", "median": 3990, "lower": 3920, "upper": 4060 }, …],
  "change_pct": 4.4,                 // (median at horizon − current) / current
  "band_width_pct": 11.3,            // (upper − lower) / median at horizon
  "risk_level": "moderate",          // low (<10%) | moderate (10–18%) | high (>18%)
  "alert_triggered": false,          // true when change_pct ≥ user threshold (UI banner)
  "model": { "name": "CNN-LSTM", "version": "1.3", "mape": 4.2, "rmse": 1.89, "mae": 1.45 },
  "generated_at": "2026-10-22T02:00:00Z",
  "data_as_of": "2026-10-21"
}
```
- **Performance:** the SRS requires a forecast plus chart in ≤ 3 s on 3G/4G (NFR 4.4.1). Serve **precomputed** forecasts from the nightly job (§13) instead of running inference per request.
- **Stale data:** if `data_as_of` is older than about 2 days, the UI shows the "Price history may be stale" banner (Use case 4.2, alt. flow 2a).

### `GET /forecasts/compare?commodity=wheat&horizon=30`
Feeds the "Across Punjab mandis" ranking: one row per mandi.
```json
[{ "mandi_id": "lahore-badami-bagh", "name": "Lahore (Badami Bagh)", "district": "Lahore",
   "current_price": 4121, "change_pct": 4.1, "sparkline": [ /* last 20 obs + 30 forecast */ ] }]
```

### `GET /prices/latest?commodity=wheat&mandi_id=faisalabad-grain`
`{ "price": 3982, "min_price": 3900, "max_price": 4050, "record_date": "2026-10-21", "source": "PAMRA" }`
Used by the Finance revenue calculator ("live" mandi rate) and the Crop detail revenue estimate.

### `GET /prices/history?commodity=&mandi_id=&from=&to=`
Returns raw `MandiPrice` rows (`min_price`, `max_price`, `avg_price`, `record_date`). Used for offline cache sync and any future export.

### `GET /models/forecast?commodity=wheat`
Feeds the Model insights screen.
```json
{
  "active_model": { "name": "CNN-LSTM", "version": "1.3", "trained_on": "PAMRA & AMIS 2018–2023",
                    "training_window_years": 6, "hardware": "NVIDIA Tesla T4", "updated_at": "2026-10-12" },
  "benchmarks": [
    { "model": "ARIMA",    "rmse": 4.12, "mae": 3.05, "mape": 12.4 },
    { "model": "Prophet",  "rmse": 3.55, "mae": 2.80, "mape": 9.8  },
    { "model": "CNN-LSTM", "rmse": 1.89, "mae": 1.45, "mape": 4.2  }
  ]
}
```

### `GET /models/forecast/tflite`
`{ "version": "1.3", "size_bytes": 5033164, "sha256": "…", "download_url": "…" }` — on-device TensorFlow Lite weights for offline inference (SRS Table 4.8).

> Replaces: `ForecastEngine.forecast()`, `ForecastEngine.latestPrice()`, and `ForecastEngine.benchmarks()`.

---

## 7. Price alerts (SRS 4.2.1-4)

### `GET /alerts/rules` · `POST /alerts/rules` · `PATCH /alerts/rules/{id}` · `DELETE /alerts/rules/{id}`
```json
{
  "id": 12,
  "commodity": "cotton",
  "mandi_id": "multan-ghalla",
  "kind": "price_spike",       // price_spike | price_drop | anomaly
  "threshold_pct": 10,         // ignored for anomaly
  "enabled": true
}
```
- `PATCH` is used for the enable/disable switch.
- Evaluating rules and sending pushes happens server-side (§13).

---

## 8. Notifications

### `GET /notifications?type=price&cursor=…&limit=20`
```json
{
  "unread_count": 3,
  "items": [{
    "id": "n_91", "type": "price",          // price | irrigation | recommendation | system
    "title": "Cotton forecast +10.6% in 30 days",
    "body": "Multan Ghalla Mandi median forecast crossed your 10% threshold…",
    "created_at": "2026-10-22T09:30:00Z",
    "read": false,
    "deep_link": "forecast?commodity=cotton&mandi_id=multan-ghalla"
  }],
  "next_cursor": "…"
}
```
The UI filters map to `type`: **Price** → `price`, **Irrigation** → `irrigation`, **System** → `system` plus `recommendation`.

### `POST /notifications/read`
`{ "ids": ["n_91"] }` or `{ "all": true }` (the "Mark all read" action).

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

## 10. Weather — NASA POWER proxy

### `GET /weather?district_id=faisalabad&days=7`
The backend proxies and caches NASA POWER. The app never calls NASA directly.
```json
{
  "district_id": "faisalabad", "lat": 31.42, "lon": 73.08, "elevation_m": 184,
  "ra_mj_m2_day": 25.1,                       // extraterrestrial radiation for today
  "parameters": {
    "T2M_MAX": "available", "T2M_MIN": "available",
    "ALLSKY_SFC_SW_DWN": "available", "PRECTOTCORR": "available",
    "RH2M": "available", "WS2M": "missing"
  },
  "days": [{
    "date": "2026-10-22",
    "t_max_c": 33.4, "t_min_c": 18.2,
    "rh_mean_pct": 52, "wind_u2_ms": 1.6,
    "solar_rs_mj_m2": 17.8, "precip_mm": 0.0
  }],
  "data_as_of": "2026-10-22T06:00:00Z"
}
```
- Return `null` for any missing value and mark it `"missing"` in `parameters`. The UI shows "— (missing)" and a "Partial feed" banner.
- Used by: Home weather hero, Climate data screen, and as input to irrigation.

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

### Expenses — `GET /finance/expenses` · `POST` · `PATCH /{id}` · `DELETE /{id}`
```json
{
  "expense_id": "exp_1",
  "category": "fertilizer",     // seed | fertilizer | pesticide | irrigation | labour | transport | arthi | machinery
  "amount": 3420000,
  "description": "DAP at sowing + Urea split",
  "record_date": "2026-11-05",
  "season": "rabi-2026"         // optional grouping
}
```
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
  "sources": { "PAMRA": "ok", "AMIS": "ok", "NASA_POWER": "ok", "FAO56": "ok" },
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
    { "name": "PAMRA",       "status": "ok",       "new_records": 1248, "total_records": 186000, "updated_at": "…" },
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
`{ "status": "ok", "version": "1.0.0", "time": "…" }`

---

## 15. Background jobs (no endpoint, but required)

| Job | Schedule | What it does |
|---|---|---|
| **PAMRA/AMIS ingestion** | Daily | Fetch or scrape daily mandi prices (min/max/avg) for wheat, cotton, and rice. Validate, de-duplicate, fill gaps with linear interpolation (Sec. 5.1.1), and upsert into `MandiPrice`. |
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
| Dependency injection / testability (6.6.2) | Wrap the NASA POWER client, PAMRA scraper, model runner, and DB session as FastAPI dependencies so tests can swap in mocks. |

---

## 18. Suggested build order

1. `/health`, auth (OTP + JWT), `/me`, `/reference/*`. This unblocks login and profile.
2. Ingestion jobs (PAMRA/AMIS, NASA POWER), then `/weather` and `/prices/latest`.
3. `/irrigation/schedules`. This is pure computation over cached weather, so it's quick to deliver.
4. `/recommendations`.
5. Forecast pipeline, then `/forecasts`, `/forecasts/compare`, and `/models/forecast`.
6. Alerts + notifications + FCM.
7. Finance persistence, `/dashboard`, `/sync/*`.
