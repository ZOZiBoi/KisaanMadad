# Mandi price data: source and handling

## Source status

1. **Primary publisher: AMIS Punjab** (`http://www.amis.pk/`). PITB describes AMIS as a public daily-price service collecting rates through Punjab market committees and storing historical closing prices. The HTTP pages work from the development environment; HTTPS currently fails TLS negotiation. Its historical navigation links to `Reports/YearMonthWiseDrillDown.aspx`, a public ASP.NET ReportViewer with Year, Month, City, and Crop filters and CSV export. `scripts/fetch_amis_history.py` automates this export for the selected year range and one commodity scope: `grains` (wheat, cotton (Phutti), and rice/paddy variants) or `vegetables` (tomato, onion, fresh potato). Each scope has its own file prefix. The current local archive spans 2010–2026, with 2026 partial through October 22, 2026. AMIS labels its standard price basis as Rs/100Kg unless otherwise specified.
2. **Fallback: PakDataHub** (`https://pakdatahub.com/docs/api-agri`, dataset notes at `https://pakdatahub.com/docs/data-agri-prices`). It attributes records to AMIS Punjab and exposes market/commodity catalogs. A supplied key authenticated successfully. However, direct price requests for Lahore wheat in 2018, 2020, 2023, and 2025 returned zero rows; a documented Faisalabad wheat observation for 2026-10-05 returned one row. Despite its docs reporting FQP history from May 2007, the observed API response does not supply the required 2018–2023 training history. It is not used for this historical dataset. The provider also says it quarantines some apparent one-day outliers, so its output is not an untouched source archive.

Before using downloaded data in a model or public app, retain source attribution, retrieval time, raw response, and license/terms evidence. The AMIS source exports are retained unchanged under `data/raw/amis/`. The cleaned file keeps missing market-days absent rather than filling them with zero. Explicit `NA` prices are preserved in a missing-price sidecar and excluded from model-ready observations; structurally invalid rows and duplicate conflicts are tracked separately. Price anomalies are flagged for review, not automatically clipped or discarded.

## PAMRA and the separate Mandi App data

PAMRA is the regulator/administrative body; it is not currently a second independent historical-price feed in this repository. Punjab government material describes the Agriculture Economics & Marketing wing (the PAMRA secretariat) as collecting market data through AMIS. Therefore, the cleaned AMIS history is the project's available official historical mandi-price source, even where the proposal says “PAMRA and AMIS.” Cite the actual publisher as AMIS Punjab and describe the institutional relationship accurately.

Punjab's separate Mandi App records operational auction, commodity-arrival, and market-fee data. PITB's public descriptions establish those fields and its operational purpose, but the public materials reviewed so far do not provide a bulk historical download or documented public API. No such data has been added to the model dataset. Treat it as a potential exogenous-data source only after an authorized export/API and its field definitions are obtained. Auction prices, AMIS fair-quality prices, arrivals, and fees are different measures and must not be merged as if they were the same price series.

## Scope

The project report scopes forecasting to Punjab and wheat, cotton, and rice, with AMIS/PAMRA mandi data and a 2018–2023 training period. This dataset retains wheat, seed cotton, and the rice/paddy varieties published by AMIS.

**Vegetables (added 2026-10-23).** Wheat, cotton and rice prices barely move: in 2023–2025 the typical 30-day move was 3% for wheat and under 1% for basmati, and 59–83% of reports repeated the previous price. A forecasting model has little to show on them. Tomato, onion and fresh potato are reported daily by about 100 Punjab mandis, with typical 30-day moves of 30%, 24% and 15%. Only 35–54% of those moves are explained by the calendar month. The archive now also holds AMIS `Tomato`, `Onion` and `Potato Fresh` for 2010–2026.

Fresh potato is kept in the archive but **not modelled or shown**. From July to October, few markets report it, and at two levels about 3× apart: around Rs 2,900/100 kg (Faisalabad, Gujranwala) and Rs 9,500–11,800 (Vehari, Pakpattan, Arifwala). Lahore stops reporting it after June. These look like different products (stored versus new-crop or imported potato) under one label, which no cleaning rule can separate.

## Canonical cleaned columns

- `date` (ISO `YYYY-MM-DD`)
- `market_id`, `market`, `market_slug`, `district`, `province`, `region`
- `commodity_id`, `commodity`, `commodity_slug`, `crop`, `category`
- `fqp` (sanitized fair-quality price), `fqp_source` (the value AMIS published), `correction` (empty unless repaired)
- `min_price`, `max_price`, `quantity` (numeric; missing stays null; the AMIS export provides only `fqp`)
- `unit` (source unit, e.g. `pkr_per_100kg`; never silently mix units)
- `fqp_pkr_per_kg` (derived only for per-weight units; null for count-based units)
- `source`, `source_url`, `retrieved_at_utc`, `raw_file`
- `needs_review`, `review_reason` (excluded rows stay in the file with their reason)

AMIS reports are sparse: an absent market-commodity-date row means no reported observation, not a zero price. Deduplication key is `(date, market_slug, commodity_slug)`. Market and commodity IDs are not present in the exported report, so normalized slugs are used. Suspicious values are repaired only when a known entry slip explains them, otherwise excluded with a reason; nothing is deleted from the file, winsorized or interpolated.

## Sanitization

`scripts/clean_amis_history.py` runs `kisaanmadad/sanitize.py` (unit-tested in `tests/test_sanitize.py`) after deduplication. AMIS prices are hand-entered, and the common errors are unit and digit slips. Every rule compares a report with independent references: the market's own neighbouring reports, its wider ±45-day history, and the median of other Punjab markets for the same commodity (weekly, or monthly for whole-month checks). The rules are deliberately conservative:

| Rule | Action | Rows, grains (2010–2026 archive) |
|---|---|---|
| Report ≥4× away from the Punjab weekly median (or its own ±45-day median when fewer than 4 markets report), where an extra/missing zero maps it back within tolerance | Repair ×0.1 / ×10 / ×100 (`decimal_*`) | 144 |
| Same check, no decimal slip fits | Exclude (`gross_deviation`) | 79 |
| Whole market-month at 0.35–0.46× of other markets (prices entered per 40 kg), and the repaired level agrees with the market's adjacent months. Each report must also sit with its month's median and move towards the Punjab level, because some markets switched units mid-month | Repair ×2.5 (`month_per_40kg_to_100kg`) | 898 |
| Whole market-month above 2.5× or below ⅓ of other markets, with no unit explanation | Exclude (`month_level_implausible`) | 100 |
| Report ≥20% from neighbours (3 each side within 30 days) that agree within 10%, explained by a decimal slip or a per-40 kg entry | Repair (`decimal_*`, `per_40kg_to_100kg`) | — |
| Same, unexplained | Exclude (`isolated_deviation`) | 892 |
| Edge of a run (e.g. the first reports after a long gap): only one side has 3 stable reports (within 15%); repaired only if the slip maps the report within 15% of that side **and** within 1.6× of the Punjab weekly level. Iterated along the run; never excludes | Repair (`per_40kg_to_100kg`, `decimal_*`) | 432 per-40 kg repairs across this and the row above |
| Conflicting duplicate prices for one day | Keep the value matching both neighbours, else exclude | 0 in this archive |

**Perishables.** Tomato, onion and fresh potato genuinely move 20–60% within days, so the isolated-deviation rule is much stricter for them. A report is acted on only when it is ≥60% from neighbours that agree within 25%. A known slip must map it within 15% of them. Without a slip, it is excluded only if it is also ≥60% from the Punjab weekly level, so a move the whole province shared is kept. All other rules (decimal and per-40 kg repairs, whole-month checks) are the same as for grains. Adding vegetables left every grain row unchanged. For tomato and onion, 0.16% and 0.08% of rows are excluded, and 0.14% and 0.07% repaired.

After sanitization, every repaired report lies within 0.63–1.57× of the Punjab weekly median for its commodity (median 1.00; 98% within 0.81–1.23×). 137 of 536,963 clean rows remain outside 0.4–2.5× of Punjab. These are left as reported, because the surrounding evidence is too inconsistent to act on safely.

A repair also has to move the value towards the Punjab level, never away from it. Sparse series with no trustworthy neighbours are left alone. The run writes `*_corrections.csv`, `*_review.csv` and `*_sanitization_report.json` next to the cleaned CSV. Re-pulling 2024–2026 from AMIS on 2026-10-23 returned exports identical to the previous snapshot, so no missing reports could be recovered from the source; days AMIS did not report (or reported as `NA`) stay missing. Long runs of identical prices (about 15% of rows sit in runs of 60+ reports) are kept as reported, because AMIS may genuinely carry prices forward.

## Weather: NASA POWER

`scripts/fetch_nasa_power.py` pulls daily NASA POWER agro-meteorology (`T2M`, `T2M_MAX`, `T2M_MIN`, `PRECTOTCORR`, `RH2M`; community `AG`) from 1991 to today for the ten district centroids the app uses. Raw responses go under `data/raw/nasa_power/`, and a tidy table goes to `data/processed/nasa_power_daily.csv`. The API server also refreshes the last 60 days at startup (`PriceStore.refresh_weather`); if the refresh fails, it keeps serving the stored table.

- **Growing belts** (`kisaanmadad/weather.py`). Prices respond to weather where a crop is grown, not at the mandi, so features are belt averages: cotton = Multan, Bahawalpur, Rahim Yar Khan; wheat = Faisalabad, Sahiwal, Sargodha, Okara, Multan, Bahawalpur; rice = Gujranwala, Sheikhupura, Lahore.
- **Anomalies** are measured against a 1991–2009 day-of-year climatology (±15-day smoothing). This baseline predates the 2010+ price data, so it carries no information from the training period.
- **Publication lag.** POWER publishes about 4 days late (on 2026-10-23 the latest day was 2026-10-19). Model features therefore end 5 days before the forecast date, and a window with any unpublished day is missing, never partial.
- **Precipitation unit bug.** POWER API v2.10.1 returns `PRECTOTCORR` 24× too large, still labelled mm/day, for every day of a response that includes near-real-time GEOS-IT data. This was observed on 2026-10-23: Lahore 2022-07-01 came back as 432.72 in a 1991–2026 request and 18.03 in a 2022-only request. MERRA-2-only responses are correct. The fetcher requests one year at a time and divides by 24 whenever GEOS-IT is a source. Corrected values match MERRA-2-only requests exactly. The fetch refuses to write if Lahore's 1991–2009 median annual rainfall falls outside 300–1,200 mm; it is currently 485 mm.
