# KisaanMadad — Android frontend

Native Android (Kotlin + Jetpack Compose, Material 3) UI for **KisaanMadad**, an integrated decision-support system for agricultural policymakers in Punjab, Pakistan.

## Opening the project

1. Android Studio → **File → Open** → select this folder (`FYP`).
2. Let Gradle sync (AGP 8.8, Kotlin 2.0.21, Compose BOM 2024.10.01, compileSdk 35, minSdk 26).
3. Run the `app` configuration on an emulator/device, **or** open any screen file and use the **Split/Design** view — every screen has `@Preview` functions at the bottom of its file.

## Screens

| Area | Screens | File |
|---|---|---|
| Onboarding & auth | Splash, Onboarding (4 pages), Phone login, OTP verification, Profile setup / edit | `ui/screens/auth/AuthScreens.kt` |
| Home | Dashboard (weather, market pulse, modules, water plan, suitability, finance snapshot), Notifications | `ui/screens/home/HomeScreen.kt` |
| Price forecasting | 30-day probabilistic forecast (interactive chart, intervals, checkpoints, cross-mandi), Model insights (CNN-LSTM vs Prophet vs ARIMA), Price alert rules | `ui/screens/forecast/ForecastScreens.kt` |
| Crop recommendation | MCDM input + ranked results with adjustable weights, Crop detail (criteria, FAO calendar, water balance, production) | `ui/screens/crops/CropScreens.kt` |
| Irrigation | FAO-56 weekly planner (Penman-Monteith with Hargreaves fallback), NASA POWER climate data | `ui/screens/irrigation/IrrigationScreens.kt` |
| Finance | Summary (gross margin / Np), Revenue projection, Expense tracker, Loan EMI & amortisation | `ui/screens/finance/FinanceScreen.kt` |
| Settings | Settings & profile, Language (EN / UR with RTL preview), Data & sync (offline cache) | `ui/screens/settings/SettingsScreens.kt` |

## Notes

- **Backend:** login (email OTP → profile), the Mandi Prices / Model insights screens and the Home market pulse call the FastAPI backend through `data/remote/KisaanApi.kt`. The base URL defaults to `http://10.0.2.2:8000/api/v1/` (the host machine from the emulator); for a phone on the same Wi-Fi, set `kisaanmadad.apiBaseUrl=http://<laptop-ip>:8000/api/v1/` in `~/.gradle/gradle.properties`. Debug builds allow plain HTTP; release builds don't.
- **Still on stand-ins:** the other modules. Data comes from `data/` stand-ins that mirror the report's methodology so numbers on screen are computed, not hardcoded:
  - `IrrigationEngine` — FAO-56 Penman-Monteith, Hargreaves-Samani, ETc = Kc × ET₀, volume and canal-hours.
  - `RecommendationEngine` — additive MCDM, S_c = αW_T + βW_P + γW_M + δW_D.
  - `FinanceEngine` — EMI, revenue, Np.
  - `ForecastEngine` — placeholder prices still used by Finance and Crop detail.
  Replace these with FastAPI calls when the backend is ready.
- **Offline / fallback demos:** Settings → *Offline mode* shows cached-data banners everywhere; Irrigation → *Simulate NASA POWER outage* switches to the Hargreaves fallback.
- OTP codes are emailed; without SMTP configured on the server they appear in the server log.
