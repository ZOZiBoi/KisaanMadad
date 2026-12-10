"""Deterministic, auditable sanitization of AMIS fair-quality prices.

AMIS publishes one hand-entered price per market, commodity and day. The common entry errors
are unit and digit slips, which can be repaired exactly, and one-off wrong values, which cannot.
This module:

- repairs a price only when a known slip explains it: an extra or missing zero (x10, x0.1,
  x100, x0.01) or a price entered per 40 kg instead of per 100 kg (x0.4). The repaired value
  must land close to independent references (the market's own neighbouring reports or the
  same-day median across Punjab markets);
- excludes prices that deviate sharply from stable surroundings without such an explanation;
- never invents prices. Days AMIS did not report stay missing.

Every repaired or excluded row keeps its source value (`fqp_source`) and a reason, so the
original export can always be reconstructed.
"""
import numpy as np
import pandas as pd

SERIES = ["market_slug", "commodity_slug"]

# Decimal slips: an extra or missing zero. The factor multiplies the reported value back to truth.
DECIMAL_FACTORS = {"x0.1": 0.1, "x0.01": 0.01, "x10": 10.0, "x100": 100.0}
# A price entered per 40 kg (maund) instead of per 100 kg is 0.4 of the true value.
MAUND_FACTOR = {"per_40kg_to_100kg": 2.5}

# A deviation this large from the wide reference cannot be a market move.
GROSS_LOG = np.log(4.0)
# Repaired values must land this close to the reference they are checked against.
GROSS_REPAIR_TOL = np.log(1.25)
LOCAL_REPAIR_TOL = np.log(1.07)
# Local rule: a report this far from neighbours that agree among themselves is an entry error.
LOCAL_DEVIATION = np.log(1.20)
LOCAL_NEIGHBOUR_SPREAD = np.log(1.10)
LOCAL_NEIGHBOURS = 3          # reports considered on each side
LOCAL_MIN_NEIGHBOURS = 4      # need at least this many, with at least one on each side
LOCAL_MAX_DAYS = 30           # neighbours further away than this are ignored
# Wide reference for gross slips that come in runs (several consecutive x10 entries).
WIDE_DAYS = 45
WIDE_MIN_REPORTS = 8
# Punjab reference: weekly median across markets for the commodity. It outranks a market's own
# history, which a long run of slips can corrupt. Markets legitimately differ in level, so
# repairs against it use a looser tolerance.
CROSS_MARKET_MIN = 4
CROSS_REPAIR_TOL = np.log(1.6)
# Month-level check of a market against the median of other Punjab markets. Some markets
# reported per 40 kg for whole seasons, which no neighbour-based rule can see.
MONTH_MIN_REPORTS = 3
MONTH_MIN_OTHER_MARKETS = 4
MONTH_MAUND_RATIO = (0.35, 0.46)      # x2.5 lands within roughly 0.875-1.15 of Punjab
MONTH_IMPLAUSIBLE_RATIO = (1 / 3, 2.5)
MONTH_NEIGHBOUR_TOL = np.log(1.3)
# Perishables (AMIS vegetables) genuinely move 20-60% within days, so for them an unexplained
# deviation must be far larger, from looser neighbours, and also away from the Punjab weekly
# level before it is excluded. Known slips (x10, x2.5, ...) are repaired exactly as for grains.
VOLATILE_COMMODITIES = {"tomato", "onion", "potato_fresh"}
VOLATILE_LOCAL_DEVIATION = np.log(1.6)
VOLATILE_NEIGHBOUR_SPREAD = np.log(1.25)
VOLATILE_REPAIR_TOL = np.log(1.15)
# One-sided (edge-of-run) repairs: a run of slips drifts like real prices, so the side's reports
# may spread up to 15% and the repaired value must land within 15% of them (and within
# CROSS_REPAIR_TOL of the Punjab level).
EDGE_REPAIR_TOL = np.log(1.15)


def _wide_reference(series):
    """Centred rolling median over +-WIDE_DAYS of the series' currently valid prices, excluding self."""
    log_price = np.log(series["fqp"].astype(float).where(series["_valid"]))
    dates = series["date"].to_numpy(dtype="datetime64[D]").astype(np.int64)
    values = log_price.to_numpy()
    ref = np.full(len(series), np.nan)
    start = end = 0
    for i, day in enumerate(dates):
        while dates[start] < day - WIDE_DAYS:
            start += 1
        while end < len(dates) and dates[end] <= day + WIDE_DAYS:
            end += 1
        window = np.r_[values[start:i], values[i + 1:end]]
        window = window[~np.isnan(window)]
        if len(window) >= WIDE_MIN_REPORTS:
            ref[i] = np.median(window)
    return ref


def _local_reference(series):
    """Median, spread, and side counts of up to LOCAL_NEIGHBOURS valid reports on each side within LOCAL_MAX_DAYS."""
    valid_idx = np.flatnonzero(series["_valid"].to_numpy())
    log_price = np.log(series["fqp"].astype(float).to_numpy())
    days = series["date"].to_numpy(dtype="datetime64[D]").astype(np.int64)
    n = len(series)
    ref = np.full(n, np.nan)
    spread = np.full(n, np.nan)
    for i in range(n):
        pos = np.searchsorted(valid_idx, i)
        before = valid_idx[max(0, pos - LOCAL_NEIGHBOURS):pos]
        after_start = pos + 1 if pos < len(valid_idx) and valid_idx[pos] == i else pos
        after = valid_idx[after_start:after_start + LOCAL_NEIGHBOURS]
        before = before[days[i] - days[before] <= LOCAL_MAX_DAYS]
        after = after[days[after] - days[i] <= LOCAL_MAX_DAYS]
        if len(before) == 0 or len(after) == 0 or len(before) + len(after) < LOCAL_MIN_NEIGHBOURS:
            continue
        neighbours = log_price[np.r_[before, after]]
        ref[i] = np.median(neighbours)
        spread[i] = neighbours.max() - neighbours.min()
    return ref, spread


def _cross_market_reference(data):
    """Log median, per commodity and calendar week, of each market's weekly median price."""
    valid = data.loc[data["_valid"], ["commodity_slug", "market_slug", "date", "fqp"]]
    week = valid["date"] - pd.to_timedelta(valid["date"].dt.day_of_week, unit="D")
    per_market = valid.assign(week=week).groupby(["commodity_slug", "week", "market_slug"])["fqp"].median()
    weekly = per_market.groupby(level=["commodity_slug", "week"]).agg(["median", "count"])
    all_weeks = data["date"] - pd.to_timedelta(data["date"].dt.day_of_week, unit="D")
    keys = pd.MultiIndex.from_arrays([data["commodity_slug"], all_weeks])
    aligned = weekly.reindex(keys)
    ref = np.log(aligned["median"].to_numpy(dtype=float))
    ref[aligned["count"].fillna(0).to_numpy() < CROSS_MARKET_MIN] = np.nan
    return ref


def _month_table(data):
    """Per market-month: median, report count, and ratio to the median of other Punjab markets."""
    valid = data.loc[data["_valid"], ["commodity_slug", "market_slug", "date", "fqp"]]
    month = valid["date"].dt.to_period("M")
    table = valid.assign(month=month).groupby(["commodity_slug", "market_slug", "month"])["fqp"].agg(["median", "count"])
    table["ratio"] = np.nan
    for _, group in table.groupby(level=["commodity_slug", "month"]):
        medians = group["median"].to_numpy()
        if len(medians) - 1 < MONTH_MIN_OTHER_MARKETS:
            continue
        others = np.array([np.median(np.delete(medians, i)) for i in range(len(medians))])
        table.loc[group.index, "ratio"] = medians / others
    return table


def _maund_months(table):
    """Market-months reported per 40 kg: at the maund ratio versus Punjab, and consistent with the
    market's own adjacent months once repaired (so a Punjab-wide move alone never triggers it)."""
    candidate = table["ratio"].between(*MONTH_MAUND_RATIO)
    repaired = set()
    for _, group in table.groupby(level=["commodity_slug", "market_slug"]):
        months = group.index.get_level_values("month")
        medians = group["median"].to_numpy()
        flags = candidate.loc[group.index].to_numpy()
        for i in np.flatnonzero(flags):
            level = medians[i] * MAUND_FACTOR["per_40kg_to_100kg"]
            consistent = True
            for j in (i - 1, i + 1):
                if 0 <= j < len(months) and abs((months[j] - months[i]).n) <= 3:
                    expected = medians[j] * (MAUND_FACTOR["per_40kg_to_100kg"] if flags[j] else 1.0)
                    consistent &= abs(np.log(level / expected)) <= MONTH_NEIGHBOUR_TOL
            if consistent:
                repaired.add(group.index[i])
    return repaired


def _one_sided_references(series):
    """Median of the next (and previous) LOCAL_NEIGHBOURS valid reports within LOCAL_MAX_DAYS,
    each only when those reports agree within EDGE_REPAIR_TOL; NaN otherwise."""
    valid_idx = np.flatnonzero(series["_valid"].to_numpy())
    log_price = np.log(series["fqp"].astype(float).to_numpy())
    days = series["date"].to_numpy(dtype="datetime64[D]").astype(np.int64)
    n = len(series)
    refs = np.full((n, 2), np.nan)
    for i in range(n):
        pos = np.searchsorted(valid_idx, i)
        after_start = pos + 1 if pos < len(valid_idx) and valid_idx[pos] == i else pos
        sides = (valid_idx[max(0, pos - LOCAL_NEIGHBOURS):pos], valid_idx[after_start:after_start + LOCAL_NEIGHBOURS])
        for k, side in enumerate(sides):
            side = side[np.abs(days[side] - days[i]) <= LOCAL_MAX_DAYS]
            if len(side) == LOCAL_NEIGHBOURS:
                values = log_price[side]
                if values.max() - values.min() <= EDGE_REPAIR_TOL:
                    refs[i, k] = np.median(values)
    return refs


def _repair_factor(log_price, log_ref, factors, tolerance):
    """Name and factor of the slip that maps the price onto the reference, if exactly one fits."""
    fits = [(name, f) for name, f in factors.items() if abs(log_price + np.log(f) - log_ref) <= tolerance]
    return fits[0] if len(fits) == 1 else (None, None)


def sanitize(data):
    """Repair or exclude erroneous prices. Expects one row per (date, market, commodity).

    Adds `fqp_source`, `correction`, `needs_review` and `review_reason`; updates `fqp` and
    `fqp_pkr_per_kg` for repaired rows. Rows already marked `needs_review` are left alone.
    """
    data = data.sort_values([*SERIES, "date"]).reset_index(drop=True).copy()
    data["date"] = pd.to_datetime(data["date"])
    if "fqp_source" not in data:
        data["fqp_source"] = data["fqp"]
    data["correction"] = data.get("correction", pd.Series("", index=data.index)).fillna("")
    data["needs_review"] = data.get("needs_review", pd.Series(False, index=data.index)).fillna(False).astype(bool)
    data["review_reason"] = data.get("review_reason", pd.Series("", index=data.index)).fillna("")
    data["_valid"] = ~data["needs_review"] & data["fqp"].gt(0)
    volatile = data["commodity_slug"].isin(VOLATILE_COMMODITIES).to_numpy()
    local_deviation = np.where(volatile, VOLATILE_LOCAL_DEVIATION, LOCAL_DEVIATION)
    neighbour_spread = np.where(volatile, VOLATILE_NEIGHBOUR_SPREAD, LOCAL_NEIGHBOUR_SPREAD)
    local_repair_tol = np.where(volatile, VOLATILE_REPAIR_TOL, LOCAL_REPAIR_TOL)

    def repair(index, name, factor):
        data.loc[index, "fqp"] = data.loc[index, "fqp_source"] * factor
        data.loc[index, "correction"] = name

    def exclude(index, reason):
        data.loc[index, "needs_review"] = True
        data.loc[index, "review_reason"] = reason
        data.loc[index, "_valid"] = False

    # Pass 1: gross slips (x10, x0.1, ...). The Punjab weekly reference decides when available,
    # because a market's own history can be a long run of the same slip; otherwise the market's
    # wide rolling median is used.
    for _ in range(3):
        cross = _cross_market_reference(data)
        wide = np.concatenate([_wide_reference(group) for _, group in data.groupby(SERIES, sort=False)])
        log_price = np.log(data["fqp"].astype(float)).to_numpy()
        changed = False
        for i in np.flatnonzero(data["_valid"].to_numpy()):
            if not np.isnan(cross[i]):
                ref, tolerance = cross[i], CROSS_REPAIR_TOL
            elif not np.isnan(wide[i]):
                ref, tolerance = wide[i], GROSS_REPAIR_TOL
            else:
                continue
            if abs(log_price[i] - ref) < GROSS_LOG:
                continue
            name, factor = _repair_factor(log_price[i], ref, DECIMAL_FACTORS, tolerance)
            if name is not None:
                repair(data.index[i], f"decimal_{name}", factor)
            else:
                exclude(data.index[i], "gross_deviation")
            changed = True
        if not changed:
            break

    # Pass 2: whole market-months at the wrong level versus the rest of Punjab.
    table = _month_table(data)
    maund_months = _maund_months(table)
    out_of_bounds = {
        key for key, row in table.iterrows()
        if key not in maund_months and not np.isnan(row["ratio"])
        and not MONTH_IMPLAUSIBLE_RATIO[0] <= row["ratio"] <= MONTH_IMPLAUSIBLE_RATIO[1]
    }
    # Exclude well-reported months; sparse months only when an adjacent month is excluded too.
    implausible_months = {key for key in out_of_bounds if table.loc[key, "count"] >= MONTH_MIN_REPORTS}
    implausible_months |= {
        key for key in out_of_bounds
        if (key[0], key[1], key[2] - 1) in implausible_months or (key[0], key[1], key[2] + 1) in implausible_months
    }
    month_keys = list(zip(data["commodity_slug"], data["market_slug"], data["date"].dt.to_period("M")))
    # Some markets switch units mid-month, so each report is checked individually too: it must sit
    # with its month's (per-40 kg) median, and the repair must move it towards the Punjab level.
    weekly = _cross_market_reference(data)
    log_price = np.log(data["fqp"].astype(float)).to_numpy()
    maund_log = np.log(MAUND_FACTOR["per_40kg_to_100kg"])
    for i, key in enumerate(month_keys):
        if not data["_valid"].iat[i]:
            continue
        if key in maund_months:
            near_month = abs(log_price[i] - np.log(table.loc[key, "median"])) <= EDGE_REPAIR_TOL
            towards_punjab = np.isnan(weekly[i]) or abs(log_price[i] + maund_log - weekly[i]) < abs(log_price[i] - weekly[i])
            if near_month and towards_punjab:
                repair(data.index[i], "month_per_40kg_to_100kg", MAUND_FACTOR["per_40kg_to_100kg"])
        elif key in implausible_months:
            exclude(data.index[i], "month_level_implausible")

    # Pass 3: isolated deviations from stable neighbours. Repeat so that a fixed or excluded
    # report no longer distorts its neighbours' references.
    for _ in range(3):
        refs, spreads = [], []
        for _, group in data.groupby(SERIES, sort=False):
            ref, spread = _local_reference(group)
            refs.append(ref)
            spreads.append(spread)
        ref = np.concatenate(refs)
        spread = np.concatenate(spreads)
        log_price = np.log(data["fqp"].astype(float)).to_numpy()
        deviation = np.abs(log_price - ref)
        candidates = np.flatnonzero(
            data["_valid"].to_numpy()
            & ~np.isnan(ref)
            & (spread <= neighbour_spread)
            & (deviation >= local_deviation)
        )
        if len(candidates) == 0:
            break
        cross = _cross_market_reference(data)
        for i in candidates:
            name, factor = _repair_factor(log_price[i], ref[i], {**DECIMAL_FACTORS, **MAUND_FACTOR}, local_repair_tol[i])
            # A repair must move the price towards the Punjab level, never away from it.
            if name is not None and not np.isnan(cross[i]) and (
                abs(log_price[i] + np.log(factor) - cross[i]) > abs(log_price[i] - cross[i])
            ):
                name = None
            if name is not None:
                repair(data.index[i], f"decimal_{name}" if name in DECIMAL_FACTORS else name, factor)
            elif not volatile[i] or (not np.isnan(cross[i]) and abs(log_price[i] - cross[i]) >= local_deviation[i]):
                # A perishable price that moved with the rest of Punjab is a market move, not an error.
                exclude(data.index[i], "isolated_deviation")

    # Pass 4: slips at the edge of a run (e.g. the first reports after a long gap), where only one
    # side has stable neighbours. Repair only when a known slip maps the report onto that side
    # AND onto the Punjab weekly level, two independent references; never exclude on one side.
    # Each repair can expose the next report of the run, so each series is iterated to a fixed point.
    cross = pd.Series(_cross_market_reference(data), index=data.index)
    factors = {**DECIMAL_FACTORS, **MAUND_FACTOR}
    for _, group in data.groupby(SERIES, sort=False):
        group_cross = cross.loc[group.index].to_numpy()
        if np.isnan(group_cross).all():
            continue
        for _ in range(len(group)):
            current = data.loc[group.index]
            sided = _one_sided_references(current)
            log_price = np.log(current["fqp"].astype(float)).to_numpy()
            valid = current["_valid"].to_numpy()
            changed = False
            for i in np.flatnonzero(valid & ~np.isnan(group_cross)):
                for ref in sided[i]:
                    if np.isnan(ref) or abs(log_price[i] - ref) < local_deviation[group.index[i]]:
                        continue
                    name, factor = _repair_factor(log_price[i], ref, factors, EDGE_REPAIR_TOL)
                    if name is not None and abs(log_price[i] + np.log(factor) - group_cross[i]) <= CROSS_REPAIR_TOL:
                        repair(group.index[i], f"decimal_{name}" if name in DECIMAL_FACTORS else name, factor)
                        changed = True
                        break
            if not changed:
                break

    data["fqp_pkr_per_kg"] = data["fqp"] / 100
    return data.drop(columns="_valid")


def resolve_conflicts(clean, conflicts):
    """Pick one value for (date, market, commodity) keys AMIS reported with different prices.

    A value is kept only if it is within 5% of the mean of the nearest clean reports on both
    sides (within 14 days) and every other candidate is more than 10% away. Otherwise all
    candidates stay excluded.
    """
    if conflicts.empty:
        return conflicts.iloc[0:0], conflicts
    valid = clean.loc[~clean["needs_review"]].sort_values("date")
    by_series = {key: group for key, group in valid.groupby(SERIES, sort=False)}
    resolved, unresolved = [], []
    for key, group in conflicts.groupby(["date", *SERIES], sort=False):
        day, market, commodity = key
        series = by_series.get((market, commodity))
        reference = None
        if series is not None:
            before = series.loc[(series["date"] < day) & (series["date"] >= day - pd.Timedelta(days=14)), "fqp"]
            after = series.loc[(series["date"] > day) & (series["date"] <= day + pd.Timedelta(days=14)), "fqp"]
            if len(before) and len(after):
                reference = np.log((before.iloc[-1] + after.iloc[0]) / 2)
        if reference is None:
            unresolved.append(group)
            continue
        distance = (np.log(group["fqp"].astype(float)) - reference).abs()
        best = distance.idxmin()
        others = distance.drop(best)
        if distance[best] <= np.log(1.05) and (others > np.log(1.10)).all():
            row = group.loc[[best]].copy()
            row["needs_review"] = False
            row["review_reason"] = ""
            row["correction"] = "duplicate_resolved"
            resolved.append(row)
            unresolved.append(group.drop(best))
        else:
            unresolved.append(group)
    resolved = pd.concat(resolved) if resolved else conflicts.iloc[0:0]
    unresolved = pd.concat(unresolved) if unresolved else conflicts.iloc[0:0]
    return resolved, unresolved
