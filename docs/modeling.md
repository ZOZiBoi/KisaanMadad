# Mandi price forecasting

## What is forecast

The engine forecasts the **next AMIS report** for a market and commodity: the fair-quality price the market committee publishes next, usually the next market day. It does not produce multi-day paths. Months-ahead direction comes from the separate [long-range outlook](#long-range-outlook-1-3-6-and-12-months) and from the real 1-month, 6-month and 1-year history.

Each forecast has three parts:

- a median (CNN-LSTM p50, or the last price where persistence was selected);
- an 80% interval, calibrated so that about 80% of actual next reports fall inside it;
- a movement statement: the share of next reports that are unchanged, and the range that held 80% of actual moves when the price did change. Many AMIS series repeat the same price for days (85% of rice basmati super reports in 2025–26), so this says more than an interval that collapses to zero width.

## Data

Training uses the sanitized AMIS archive (`data/processed/mandi_prices_2010_2026.csv`; rules in [`data-sources.md`](data-sources.md#sanitization)). Excluded rows are never used. Repaired rows use the repaired price.

## Model

`kisaanmadad/cnn_lstm.py`: two Conv1D layers and an LSTM over the last 20 reports (log price relative to the latest report, plus the gap in days between reports), concatenated with market, commodity and crop embeddings and a day-of-year encoding. The model outputs p10/p50/p90 of the next report's log change. A single pooled model is trained across all 123 markets and 11 AMIS commodity labels.

## Training, selection and testing

`scripts/train_forecaster.py` runs three time-ordered stages, so the published accuracy comes from reports that no decision has seen:

| Stage | Trains on | Uses | Produces |
|---|---|---|---|
| A | reports before 2025 | 2025 reports | best epoch (early stopping on pinball loss), per-crop choice between CNN-LSTM and persistence (CNN-LSTM must beat persistence on both MAE and WAPE), interval calibration |
| B | reports before 2026 | Jan–Oct 2026 reports (test) | the published metrics |
| C | all reports | none | the serving artifacts |

Every prediction uses only reports before its target date. Validation and test metrics cover only what the API serves: series whose last 21 reports span at most 120 days.

Interval calibration:

- CNN-LSTM: conformalized quantile regression (CQR) per crop, which widens or narrows the p10–p90 band by a log-space margin chosen on 2025 so that 80% of reports fall inside.
- Persistence: the 80% quantile of absolute log changes per crop.
- Movement range: per commodity, the 80% quantile of absolute log changes among reports that changed.

## Results

Run of 2026-10-23 (`artifacts/forecast_evaluation.json`). Test = Jan–Oct 2026, never used for training or any decision. MAE / WAPE are in PKR per 40 kg for the series the app shows, on mandis the API forecasts.

| Series (test reports) | Persistence | CNN-LSTM | + other mandis | + other mandis + weather | Served | 80% range held (served) |
|---|---|---|---|---|---|---|
| Wheat (4,245) | **42.1 / 1.11%** | 43.4 / 1.14% | 43.6 / 1.15% | 43.5 / 1.15% | persistence | 81.8% |
| Cotton (553) | **172.9 / 2.06%** | 173.3 / 2.06% | 174.5 / 2.08% | 173.8 / 2.07% | persistence | 84.3% |
| Rice basmati super (4,326) | **31.5 / 0.27%** | 37.7 / 0.32% | 34.5 / 0.29% | 36.7 / 0.31% | persistence | 88.9% |
| Tomato (19,876) | 258.9 / 7.01% | 259.0 / 7.02% | 249.5 / 6.76% | **247.8 / 6.71%** | CNN-LSTM + mandis + weather | 82.3% |
| Onion (20,065) | 121.3 / 3.88% | 121.8 / 3.89% | 121.0 / 3.87% | **120.4 / 3.85%** | CNN-LSTM + mandis + weather | 82.6% |

Selection on 2025: MAE improvement over persistence, with the one-sided 95% series-bootstrap lower bound in brackets. A variant is served only if that bound is above zero.

| Crop | CNN-LSTM | + other mandis | + weather |
|---|---|---|---|
| Wheat | −0.0% (−0.9%) | +1.2% (−1.9%) | −1.4% (−4.8%) |
| Cotton | +0.1% (−0.2%) | −0.2% (−3.1%) | −0.0% (−2.0%) |
| Rice | −1.3% (−1.6%) | −2.9% (−3.8%) | −9.3% (−12.0%) |
| Tomato | −0.2% (−0.4%) | +4.3% (+3.0%) | **+4.5% (+3.4%)** |
| Onion | +0.3% (+0.1%) | +2.4% (+1.1%) | **+2.5% (+1.5%)** |

The CNN-LSTM is served for tomato and onion, the two crops whose prices move often enough for a model to learn from. On the 2026 test it is 4.3% better than persistence for tomato and 0.7% for onion. It needs the other mandis' prices to get there: on the mandi's own history alone it only ties persistence, which fits how vegetable price shocks spread from mandi to mandi. Weather adds about 0.2 points. For the grains no variant is significantly better than persistence, so persistence is served. Results shift slightly between runs because of training randomness. Without the significance rule, earlier runs flipped between crops on margins as small as PKR 0.2.

An earlier version of the cross-market index used the *median* of mandis' daily changes. Because most mandis report an unchanged price on any given day, that index stayed near zero. It now uses the mean of clipped changes, and the table above uses the corrected index.

Movement statement (calibrated on 2025, checked on 2026):

| Series | Next report unchanged (2026) | "If it moves" range | Moves inside the range (2026) |
|---|---|---|---|
| Wheat | 70.9% | ±3.5% | 71.1% (below the 80% target: wheat moved more in 2026) |
| Cotton | 44.1% | ±4.5% | 79.3% |
| Rice basmati super | 88.9% | ±4.3% | 86.9% |
| Tomato | 31.6% | ±16.0% | 77.5% |
| Onion | 45.4% | ±11.5% | 81.5% |

The app shows these tested figures, not the targets.

**Why grain forecasts do not beat persistence.** After sanitization, 44–89% of grain next reports equal the last one. The error-minimising forecast is therefore "no change" unless a move is more likely than not, and no feature tested gets there. Cross-market signals do carry information: a mandi's 7-day move relative to the Punjab index correlates −0.20 with its next move, a pull back towards Punjab. That information concerns the direction of moves, which a point forecast cannot use.

**Direction is predictable (exploratory, not served).** A gradient-boosted classifier for down / unchanged / up, trained before 2025, beat per-commodity base rates on the 2026 test with log-loss skill of +19% to +29%. Among reports that moved, it called the direction correctly 60–76% of the time (wheat 64%, cotton 62%, rice 75%). Most of the skill comes from the mandi's own recent history, such as how long its price has been unchanged. Cross-market and weather features add at most 0.4 points. A served "chance of rise / unchanged / fall" would need the same select-calibrate-test pipeline as the point forecast.

Run:

```sh
python scripts/clean_amis_history.py      # sanitize (see data-sources.md)
python scripts/train_forecaster.py        # stages A-C, ~45 min on Apple MPS
python scripts/benchmark_statistical_models.py   # separate long-horizon ARIMA/Prophet benchmark
python -m pytest tests
```

Artifacts: `artifacts/price_forecaster.joblib` (policy, calibration, test coverage, data hash), `artifacts/cnn_lstm_forecaster.pt` (weights; its hash is checked against the bundle at load), and `artifacts/forecast_evaluation.json` (design, validation and test metrics, and training history).

## Long-horizon benchmark

`artifacts/statistical_benchmarks_2025.json` compares ARIMA(1,1,1), Prophet and persistence over a fixed-origin 365-day horizon from the end of 2024, for the highest-volume series per crop. It is a different design from the next-report engine and must not be compared with it. Prophet was far worse than persistence (wheat MAE PKR 30.3/kg vs 10.8/kg), and ARIMA was close to persistence. The long-range outlook below replaces this single-origin comparison with a year-by-year backtest.

## Long-range outlook (1, 3, 6 and 12 months)

`scripts/train_outlook.py` and `kisaanmadad/outlook.py` forecast the price 30, 91, 182 and 365 days after the latest report, as p10/p50/p90, for wheat, cotton, rice, tomato and onion. A target is the report nearest the horizon date, within ±7 days.

**Candidates**, all trained on weekly origins from every mandi series of the crop:

| Candidate | Inputs |
|---|---|
| Persistence | last price; spread from the crop's past changes over the horizon |
| Seasonal norm | quantiles of the crop's past changes over the same horizon from the same calendar month |
| GBM `own` | gradient-boosted quantile regression on own log changes over 7–365 days and day of year |
| GBM `mandis` | `own` plus the Punjab cross-market index over 30/90/180 days |
| GBM `mandis_climate` | `mandis` plus NASA POWER crop-belt anomalies against 1991–2009 (rain, temperature over 30/90/180 days, heat days) and the FAO-56 Hargreaves water deficit (ET0 − 0.8 × effective rain, over 30/90/180 days) |
| CNN-LSTM `mandis` / `mandis_climate` | 52 weekly steps of own price and Punjab index, plus the same static inputs; one network outputs all four horizons |

Weather windows end 5 days before the origin, matching NASA POWER's publication lag.

**Backtest.** For each test year 2019–2025, every candidate is trained only on origins whose targets resolve before that year, then scored on that year's origins for the app's three series. The score is pinball loss averaged over the three quantiles.

**Selection.** A model is served only if its pinball skill over the better of persistence and the seasonal norm has a one-sided 95% year-bootstrap lower bound above zero. Otherwise the better baseline is served.

**Limit on extreme medians.** A model's median is kept inside the seasonal norm's p10–p90 for the same crop, origin month and horizon (`outlook.guard`), and the band is widened to contain it. A model may shift the expectation within what has happened before, not beyond it. Before this limit the tomato model forecast Rs 12,230 for Lahore 12 months ahead (+292%), when Lahore's highest October median on record is Rs 7,280. The backtest applies the same limit, so the published errors include it; tomato's 12-month gain rose slightly, from +15.7% to +15.9%.

**Intervals.** The served method's p10–p90 band is widened by a CQR margin from its backtest predictions, so that 80% of past outcomes fall inside. Raw p10–p90 coverage is low at long horizons (for example 48% for wheat at 6 months), so the margin matters.

### Results (pinball ×1000 / median MAE %, 2019–2025)

All candidates are pooled across the five crops (wheat, cotton, rice, tomato, onion), so grain scores differ slightly from the grain-only run.

| Crop · horizon | Persistence | Seasonal | GBM own | GBM mandis | GBM +climate | CNN-LSTM mandis | CNN-LSTM +climate | Served |
|---|---|---|---|---|---|---|---|---|
| Wheat 1m | 23.3 / 6.1 | 21.6 / 6.1 | 21.7 / 6.0 | 21.3 / 6.1 | 21.4 / 6.1 | 23.1 / 6.3 | 24.9 / 6.5 | Seasonal norm |
| Wheat 3m | 43.1 / 12.4 | 38.1 / 11.1 | 42.7 / 12.3 | 42.2 / 12.0 | 43.4 / 12.0 | 43.8 / 12.2 | 51.5 / 13.8 | Seasonal norm |
| Wheat 6m | 66.7 / 19.9 | 61.5 / 17.7 | 68.8 / 19.5 | 73.3 / 20.6 | 78.4 / 22.3 | 73.0 / 20.4 | 72.3 / 20.1 | Seasonal norm |
| Wheat 12m | 115.4 / 35.4 | 114.6 / 34.7 | 119.8 / 35.9 | 118.4 / 35.4 | 130.0 / 38.0 | 116.3 / 34.8 | 126.4 / 37.0 | Seasonal norm |
| Cotton 1m | 33.3 / 10.1 | 34.1 / 10.2 | 36.5 / 11.7 | 35.3 / 11.4 | 39.3 / 13.8 | 33.3 / 10.3 | 36.8 / 10.9 | Persistence |
| Cotton 3m | 42.6 / 13.2 | 43.7 / 13.6 | 44.2 / 13.5 | 46.7 / 14.5 | 49.5 / 15.1 | 44.4 / 14.1 | 70.6 / 19.0 | Persistence |
| Cotton 6m | 62.6 / 22.3 | 60.8 / 20.4 | 65.1 / 21.6 | 63.9 / 22.5 | 67.5 / 22.8 | 61.7 / 21.9 | 88.4 / 25.5 | Seasonal norm |
| Cotton 12m | 65.3 / 21.8 | 65.8 / 22.0 | 71.0 / 24.8 | 68.0 / 24.1 | 75.3 / 27.1 | 64.8 / 22.7 | 92.2 / 27.1 | Persistence |
| Rice 1m | 16.3 / 4.3 | 16.3 / 4.3 | 16.4 / 4.3 | **15.6 / 4.3** | 16.0 / 4.3 | 16.7 / 4.7 | 21.4 / 5.9 | **GBM mandis** |
| Rice 3m | 30.2 / 9.3 | 30.3 / 9.3 | 32.4 / 10.1 | 30.0 / 9.2 | 32.4 / 10.0 | 30.4 / 9.4 | 47.1 / 13.0 | Persistence |
| Rice 6m | 46.6 / 15.4 | 46.6 / 15.2 | 50.5 / 16.5 | 49.2 / 15.7 | 52.5 / 16.2 | 46.8 / 15.1 | 73.7 / 21.1 | Seasonal norm |
| Rice 12m | 77.5 / 28.1 | 75.9 / 27.0 | 81.2 / 28.3 | 81.7 / 28.2 | 90.4 / 29.5 | 81.0 / 27.4 | 91.8 / 29.9 | Seasonal norm |
| Tomato 1m | 145.8 / 54.0 | 128.9 / 48.0 | **119.7 / 43.8** | 122.9 / 44.0 | 130.7 / 46.7 | 129.2 / 44.0 | 129.7 / 45.8 | **GBM own** |
| Tomato 3m | 210.6 / 82.6 | 162.7 / 63.8 | **139.5 / 52.8** | 142.7 / 52.6 | 156.6 / 56.8 | 156.4 / 56.1 | 163.2 / 56.3 | **GBM own** |
| Tomato 6m | 256.1 / 111.5 | 169.6 / 79.3 | **133.4 / 62.9** | 137.8 / 63.3 | 155.9 / 70.3 | 145.7 / 66.9 | 169.3 / 74.0 | **GBM own** |
| Tomato 12m | 168.9 / 68.4 | 171.7 / 67.6 | **142.0 / 57.1** | 151.0 / 58.0 | 158.2 / 59.4 | 166.4 / 60.0 | 164.7 / 58.2 | **GBM own** |
| Onion 1m | 81.2 / 27.2 | 77.7 / 26.0 | 83.6 / 26.9 | 82.9 / 26.4 | 87.7 / 28.8 | 85.4 / 26.5 | 88.5 / 28.7 | Seasonal norm |
| Onion 3m | 155.6 / 56.7 | 141.0 / 48.1 | 144.6 / 46.2 | 146.9 / 46.2 | 157.3 / 48.8 | 149.1 / 44.3 | 179.3 / 55.6 | Seasonal norm |
| Onion 6m | 207.4 / 82.4 | 179.1 / 71.6 | 168.8 / 63.0 | 180.4 / 63.4 | 197.7 / 64.9 | 176.3 / 58.7 | 189.1 / 66.5 | Seasonal norm |
| Onion 12m | 202.1 / 94.2 | 205.9 / 92.1 | 197.3 / 81.4 | 204.5 / 80.2 | 223.2 / 86.3 | 224.1 / 83.8 | 222.4 / 89.3 | Persistence |

Findings:

- **Tomato is where the models earn their place.** The GBM on the mandi's own price history beats the better baseline at every horizon, and every gain holds at the 95% lower bound:

  | Horizon | Gain | 95% lower bound | Typical error, GBM | Seasonal norm | Persistence |
  |---|---|---|---|---|---|
  | 1 month | +7.1% | +1.8% | 44% | 48% | 54% |
  | 3 months | +14.3% | +5.4% | 53% | 64% | 83% |
  | 6 months | +21.3% | +15.2% | 63% | 79% | 112% |
  | 12 months | +15.9% | +4.6% | 57% | 68% | 68% |

  Tomato moves in multi-month boom and bust cycles: a glut after a high price, and a spike after a glut. The baselines cannot see where a mandi sits in that cycle; the model reads it from the last year of prices.
- Onion: the GBM and CNN-LSTM have lower median errors than both baselines from 3 months on (for example 59–63% against 72% at 6 months), but the pinball gain is not significant over seven test years, so the seasonal norm is served.
- Rice at 1 month still passes selection (GBM mandis +4.7%, lower bound +2.9%). Wheat and cotton serve the seasonal norm or persistence at every horizon.
- **Climate and water-balance inputs still make the models worse** in almost every row, including tomato. The one exception is the CNN-LSTM for tomato at 12 months, which is still worse than the GBM without climate. The inputs stay in the pipeline and are re-tested at each retrain.
- Typical errors are very large for vegetables: about 44–63% for tomato and 26–81% for onion, depending on horizon. The app shows them, with the 80% range, next to every median.

Artifacts: `artifacts/outlook.joblib` (seasonal tables, served models, CQR margins, data hash), `artifacts/outlook_evaluation.json` (design, per-year scores, selection), and `artifacts/outlook_cnn_lstm_*.pt` only when a CNN-LSTM is served (none is at present).

## Confidence rating

Every forecast the API serves carries a `confidence` object (`kisaanmadad/confidence.py`), shown in the app as High / Medium / Low with one plain sentence.

- **Starting level from testing.** The served method's typical error on data it never saw: the 2026 test WAPE for the next report, the 2019–2025 backtest MAE % for each outlook horizon. Up to 10% is high, up to 25% medium, above that low.
- **Score.** 100 minus that typical error, shown as "tested accuracy". It never changes with today's conditions.
- **Cautions lower the level by one step each:** a latest report more than 7 days old; a latest report that jumped 15% or more and is not yet confirmed; a fallback to the last price because the usual model could not run; a mandi that reports only every 7+ days; a next-report range more than 1.5× wider than the average range in testing. For the outlook, a latest report more than 30 days old.
- **Hit rate.** The share of actual prices that landed inside the shown range: tested 2026 coverage for the next report, and the 80% calibration level for the outlook.

Typical ratings: next market day is high for all five crops (WAPE 0.3–6.7%). Months ahead, rice is high at 1–3 months, wheat and cotton medium to low by 6–12 months, and tomato and onion low at every horizon (typical error 26–94%).

## Open work

- A calibrated direction model (chance of rise / unchanged / fall), which tested well in exploration.
- Arrivals data, if an authorised feed becomes available. Arrivals drive daily moves more directly than weather.
- Climate inputs that act through supply: district sowing area and yield estimates, which may carry the weather signal better than raw anomalies.
- Market-level interval calibration; the current calibration is per crop or commodity.
- Live error logging per market once the daily AMIS refresh job runs.
