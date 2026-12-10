"""Cross-market features: what other Punjab mandis did before a mandi's next report.

Price changes spread between markets, so the model can see a Punjab-wide price index per
commodity alongside the mandi's own history. Every feature for a forecast whose latest report
is on anchor date `a` uses only reports dated `a` or earlier, so training sees nothing the
service would not have.

Shared by scripts/train_forecaster.py and serving so both compute features identically.
"""
import numpy as np
import pandas as pd

SERIES = ["market_slug", "commodity_slug"]
# Report-to-report changes further apart than this are not attributed to a single day.
MAX_CHANGE_GAP_DAYS = 7
# Single-report changes are clipped to this log size so one bad entry cannot move the index.
MAX_DAILY_LOG_CHANGE = 0.2
MIN_MARKETS_FOR_INDEX = 3
LEVEL_CARRY_DAYS = 7
STATIC_NAMES = ["punjab_change_1d", "punjab_change_7d", "own_vs_punjab_7d", "relative_level", "markets_reporting"]


def commodity_tables(data):
    """Per commodity, a daily frame with the cumulative Punjab change index (log), the number of
    markets whose change entered it, and the median log price level across markets.

    The daily index change is the *mean* (not median) of reporting markets' clipped log changes:
    most markets report an unchanged price on any given day, so a median stays at zero even while
    every market steps up on a different day.
    """
    d = data.sort_values([*SERIES, "date"]).copy()
    d["log_price"] = np.log(d["fqp_pkr_per_kg"].astype(float))
    grouped = d.groupby(SERIES, sort=False)
    d["change"] = d["log_price"] - grouped["log_price"].shift(1)
    gap = (d["date"] - grouped["date"].shift(1)).dt.days
    d.loc[gap > MAX_CHANGE_GAP_DAYS, "change"] = np.nan
    tables = {}
    for commodity, group in d.groupby("commodity_slug", sort=False):
        days = pd.date_range(group["date"].min(), group["date"].max(), freq="D")
        clipped = group.dropna(subset=["change"]).assign(change=lambda f: f["change"].clip(-MAX_DAILY_LOG_CHANGE, MAX_DAILY_LOG_CHANGE))
        changes = clipped.groupby("date")["change"].agg(["mean", "count"]).reindex(days)
        daily = changes["mean"].where(changes["count"] >= MIN_MARKETS_FOR_INDEX, 0.0).fillna(0.0)
        levels = group.pivot_table(index="date", columns="market_slug", values="log_price", aggfunc="last")
        levels = levels.reindex(days).ffill(limit=LEVEL_CARRY_DAYS)
        tables[commodity] = pd.DataFrame({
            "index": daily.cumsum(),
            "reporting": changes["count"].fillna(0).to_numpy(),
            "level": levels.median(axis=1, skipna=True),
        }, index=days)
    return tables


def series_features(series, table):
    """Features for every position of one market's sorted series, as if that report were the anchor.

    Returns (index_at_report, static) where index_at_report[i] is the Punjab index on report i's
    date (the sequence channel is index_at_report[window] - index_at_report[anchor]) and static[i]
    holds STATIC_NAMES for anchor i.
    """
    dates = pd.DatetimeIndex(series["date"])
    log_price = np.log(series["fqp_pkr_per_kg"].astype(float).to_numpy())
    index = table["index"]
    at = index.reindex(dates).to_numpy()
    before_1 = index.reindex(dates - pd.Timedelta(days=1)).to_numpy()
    before_7 = index.reindex(dates - pd.Timedelta(days=7)).to_numpy()
    change_1 = np.nan_to_num(at - before_1)
    change_7 = np.nan_to_num(at - before_7)
    # Own move over the same 7 days: latest report on or before a-7.
    day_numbers = dates.to_numpy(dtype="datetime64[D]").astype(np.int64)
    prior = np.searchsorted(day_numbers, day_numbers - 7, side="right") - 1
    own_7 = np.where(prior >= 0, log_price - log_price[np.maximum(prior, 0)], 0.0)
    level = table["level"].reindex(dates).to_numpy()
    relative = np.clip(np.nan_to_num(log_price - level), -1.0, 1.0)
    reporting = np.log1p(table["reporting"].reindex(dates).fillna(0).to_numpy()) / np.log(50.0)
    static = np.column_stack((change_1, change_7, own_7 - change_7, relative, reporting)).astype(np.float32)
    return np.nan_to_num(at).astype(np.float32), static
