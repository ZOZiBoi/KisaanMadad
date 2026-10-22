# Mandi price data: source and handling

## Source status

1. **Primary publisher: AMIS Punjab** (`http://www.amis.pk/`). PITB describes AMIS as a public daily-price service collecting rates through Punjab market committees and storing historical closing prices. The HTTP pages work from the development environment; HTTPS currently fails TLS negotiation. Its historical navigation links to `Reports/YearMonthWiseDrillDown.aspx`, a public ASP.NET ReportViewer with Year, Month, City, and Crop filters and CSV export. `scripts/fetch_amis_history.py` automates this export for the selected year range and the project's wheat, cotton (Phutti), and rice/paddy variants. The current local archive spans 2010–2026, with 2026 partial through October 22, 2026. AMIS labels its standard price basis as Rs/100Kg unless otherwise specified.
2. **Fallback: PakDataHub** (`https://pakdatahub.com/docs/api-agri`, dataset notes at `https://pakdatahub.com/docs/data-agri-prices`). It attributes records to AMIS Punjab and exposes market/commodity catalogs. A supplied key authenticated successfully. However, direct price requests for Lahore wheat in 2018, 2020, 2023, and 2025 returned zero rows; a documented Faisalabad wheat observation for 2026-10-05 returned one row. Despite its docs reporting FQP history from May 2007, the observed API response does not supply the required 2018–2023 training history. It is not used for this historical dataset. The provider also says it quarantines some apparent one-day outliers, so its output is not an untouched source archive.

Before using downloaded data in a model or public app, retain source attribution, retrieval time, raw response, and license/terms evidence. The AMIS source exports are retained unchanged under `data/raw/amis/`. The cleaned file keeps missing market-days absent rather than filling them with zero. Explicit `NA` prices are preserved in a missing-price sidecar and excluded from model-ready observations; structurally invalid rows and duplicate conflicts are tracked separately. Price anomalies are flagged for review, not automatically clipped or discarded.

## PAMRA and the separate Mandi App data

PAMRA is the regulator/administrative body; it is not currently a second independent historical-price feed in this repository. Punjab government material describes the Agriculture Economics & Marketing wing (the PAMRA secretariat) as collecting market data through AMIS. Therefore, the cleaned AMIS history is the project's available official historical mandi-price source, even where the proposal says “PAMRA and AMIS.” Cite the actual publisher as AMIS Punjab and describe the institutional relationship accurately.

Punjab's separate Mandi App records operational auction, commodity-arrival, and market-fee data. PITB's public descriptions establish those fields and its operational purpose, but the public materials reviewed so far do not provide a bulk historical download or documented public API. No such data has been added to the model dataset. Treat it as a potential exogenous-data source only after an authorized export/API and its field definitions are obtained. Auction prices, AMIS fair-quality prices, arrivals, and fees are different measures and must not be merged as if they were the same price series.

## Scope

The project report scopes forecasting to Punjab and wheat, cotton, and rice, with AMIS/PAMRA mandi data and a 2018–2023 training period. This dataset retains wheat, seed cotton, and the rice/paddy varieties published by AMIS.

## Canonical cleaned columns

- `date` (ISO `YYYY-MM-DD`)
- `market_id`, `market`, `market_slug`, `district`, `province`, `region`
- `commodity_id`, `commodity`, `commodity_slug`, `crop`, `category`
- `fqp`, `min_price`, `max_price`, `quantity` (numeric; missing stays null)
- `unit` (source unit, e.g. `pkr_per_100kg`; never silently mix units)
- `fqp_pkr_per_kg` (derived only for per-weight units; null for count-based units)
- `source`, `source_url`, `retrieved_at_utc`

AMIS reports are sparse: an absent market-commodity-date row means no reported observation, not a zero price. Deduplication key is `(date, market_slug, commodity_slug)`. Market and commodity IDs are not present in the exported report, so normalized slugs are used. Suspicious values are flagged for review rather than automatically deleted or winsorized.
