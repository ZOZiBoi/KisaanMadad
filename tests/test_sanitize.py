import numpy as np
import pandas as pd
import pytest

from kisaanmadad.sanitize import resolve_conflicts, sanitize


def series(prices, market="m1", commodity="wheat", start="2025-01-01", step_days=1):
    dates = pd.date_range(start, periods=len(prices), freq=f"{step_days}D")
    return pd.DataFrame({
        "date": dates,
        "market_slug": market,
        "commodity_slug": commodity,
        "crop": "wheat",
        "fqp": np.asarray(prices, dtype=float),
    })


def row(result, day):
    return result.loc[result["date"] == pd.Timestamp(day)].iloc[0]


def flat(level=4000.0, n=30):
    return [level] * n


@pytest.mark.parametrize("reported, correction", [
    (40000.0, "decimal_x0.1"),          # extra zero
    (400.0, "decimal_x10"),             # missing zero
    (1600.0, "per_40kg_to_100kg"),      # entered per maund
])
def test_repairs_known_slips_to_the_true_value(reported, correction):
    prices = flat()
    prices[15] = reported
    result = sanitize(series(prices))
    fixed = row(result, "2025-01-16")
    assert fixed["correction"] == correction
    assert fixed["fqp"] == pytest.approx(4000.0)
    assert fixed["fqp_source"] == reported
    assert not fixed["needs_review"]


def test_excludes_unexplained_isolated_deviation_without_inventing_a_value():
    prices = flat()
    prices[15] = 5200.0  # +30%, not a known slip
    result = sanitize(series(prices))
    bad = row(result, "2025-01-16")
    assert bad["needs_review"]
    assert bad["review_reason"] == "isolated_deviation"
    assert bad["fqp"] == 5200.0
    assert len(result) == 30  # nothing added or removed


def test_keeps_genuine_level_shift():
    prices = [4000.0] * 15 + [4800.0] * 15  # +20% step that persists
    result = sanitize(series(prices))
    assert not result["needs_review"].any()
    assert result["correction"].eq("").all()


def test_keeps_moves_when_neighbours_disagree():
    prices = [4000, 4050, 4100, 4500, 5000, 5600, 5000, 5100, 5050, 5000] * 3
    result = sanitize(series(prices))
    assert not result["needs_review"].any()


def test_repairs_a_run_of_decimal_slips_using_cross_market_reference():
    markets = [series(flat(), market=f"m{i}") for i in range(6)]
    run = flat()
    run[10:13] = [40000.0] * 3  # three consecutive extra zeros
    markets.append(series(run, market="bad"))
    result = sanitize(pd.concat(markets, ignore_index=True))
    bad = result.loc[result["market_slug"] == "bad"].iloc[10:13]
    assert (bad["correction"] == "decimal_x0.1").all()
    assert bad["fqp"].tolist() == pytest.approx([4000.0] * 3)


def test_sparse_series_is_left_alone():
    # Reports months apart have no trustworthy neighbours; nothing is changed.
    result = sanitize(series([4000.0, 6000.0, 4100.0, 5000.0], step_days=90))
    assert not result["needs_review"].any()
    assert result["correction"].eq("").all()


def test_conflicting_duplicate_resolved_only_when_one_value_clearly_fits():
    clean = sanitize(series(flat()))
    conflicts = pd.DataFrame({
        "date": [pd.Timestamp("2025-01-16")] * 2,
        "market_slug": "m1", "commodity_slug": "wheat", "crop": "wheat",
        "fqp": [4010.0, 9000.0], "fqp_source": [4010.0, 9000.0],
        "needs_review": True, "review_reason": "conflicting_duplicate_prices", "correction": "",
    })
    resolved, unresolved = resolve_conflicts(clean, conflicts)
    assert resolved["fqp"].tolist() == [4010.0]
    assert resolved["correction"].tolist() == ["duplicate_resolved"]
    assert unresolved["fqp"].tolist() == [9000.0]


def test_conflicting_duplicate_left_unresolved_when_ambiguous():
    clean = sanitize(series(flat()))
    conflicts = pd.DataFrame({
        "date": [pd.Timestamp("2025-01-16")] * 2,
        "market_slug": "m1", "commodity_slug": "wheat", "crop": "wheat",
        "fqp": [4010.0, 4090.0], "fqp_source": [4010.0, 4090.0],
        "needs_review": True, "review_reason": "conflicting_duplicate_prices", "correction": "",
    })
    resolved, unresolved = resolve_conflicts(clean, conflicts)
    assert resolved.empty
    assert len(unresolved) == 2


def test_long_run_of_slips_does_not_corrupt_a_correct_report():
    # A market reports 10x too high for weeks; one correct report sits inside the run.
    markets = [series(flat(9500.0, 60), market=f"m{i}", commodity="paddy") for i in range(5)]
    run = [92000.0] * 60
    run[30] = 10000.0
    markets.append(series(run, market="bad", commodity="paddy"))
    result = sanitize(pd.concat(markets, ignore_index=True))
    bad = result.loc[result["market_slug"] == "bad"].reset_index(drop=True)
    assert bad.loc[30, "fqp"] == 10000.0
    assert bad.loc[30, "correction"] == ""
    assert (bad.drop(index=30)["correction"] == "decimal_x0.1").all()
    assert bad.drop(index=30)["fqp"].tolist() == pytest.approx([9200.0] * 59)


def test_month_reported_per_maund_is_repaired_and_implausible_month_excluded():
    others = [series(flat(10000.0, 60), market=f"m{i}", commodity="cotton") for i in range(5)]
    maund = series([4000.0] * 60, market="maund", commodity="cotton")       # 0.4x all along
    wild = series([37000.0] * 60, market="wild", commodity="cotton")        # 3.7x, no unit explains it
    result = sanitize(pd.concat([*others, maund, wild], ignore_index=True))
    fixed = result.loc[result["market_slug"] == "maund"]
    assert (fixed["correction"] == "month_per_40kg_to_100kg").all()
    assert fixed["fqp"].tolist() == pytest.approx([10000.0] * 60)
    excluded = result.loc[result["market_slug"] == "wild"]
    assert excluded["needs_review"].all()
    assert (excluded["review_reason"] == "month_level_implausible").all()
    assert not result.loc[result["market_slug"].str.startswith("m")]["needs_review"].any()


def test_punjab_wide_move_alone_does_not_trigger_month_repair():
    # A stale market sits at 11000 while Punjab jumps for one month: no unit slip happened.
    others = []
    for i in range(5):
        prices = [18000.0] * 31 + [26000.0] * 30 + [18500.0] * 31   # Jan, Feb spike (30 of Feb/Mar), Mar/Apr
        others.append(series(prices, market=f"m{i}", commodity="rice"))
    stale = series([11000.0] * 92, market="stale", commodity="rice")
    result = sanitize(pd.concat([*others, stale], ignore_index=True))
    assert result.loc[result["market_slug"] == "stale", "correction"].eq("").all()


def test_slips_at_the_start_of_a_run_are_repaired_against_both_references():
    # A market resumes after a long gap with two per-maund entries, then reports normally.
    others = [series(flat(22000.0, 40), market=f"m{i}", commodity="cotton", start="2026-09-01") for i in range(5)]
    resumed = series([8800.0, 8800.0] + [22250.0] * 20, market="resumed", commodity="cotton", start="2026-09-16")
    old = series([15000.0] * 10, market="resumed", commodity="cotton", start="2025-11-01")
    result = sanitize(pd.concat([*others, old, resumed], ignore_index=True))
    first = result.loc[(result["market_slug"] == "resumed") & (result["date"] >= "2026-09-16")].iloc[:2]
    assert (first["correction"] == "per_40kg_to_100kg").all()
    assert first["fqp"].tolist() == pytest.approx([22000.0, 22000.0])


def test_one_sided_rule_never_repairs_without_punjab_agreement():
    # Same pattern, but the Punjab level agrees with the low price: a genuine move, left alone.
    others = [series(flat(8800.0, 40), market=f"m{i}", commodity="cotton", start="2026-09-01") for i in range(5)]
    resumed = series([8800.0, 8800.0] + [22250.0] * 20, market="resumed", commodity="cotton", start="2026-09-16")
    result = sanitize(pd.concat([*others, resumed], ignore_index=True))
    first = result.loc[result["market_slug"] == "resumed"].iloc[:2]
    assert (first["correction"] == "").all()


def test_edge_repair_follows_the_whole_run():
    others = [series(flat(7000.0, 60), market=f"m{i}", commodity="cotton", start="2014-01-01") for i in range(5)]
    run = [2900.0, 3000.0, 2900.0, 3200.0, 2900.0, 2950.0, 2900.0, 3000.0] + [7100.0] * 30
    result = sanitize(pd.concat([*others, series(run, market="dg", commodity="cotton", start="2014-01-01")], ignore_index=True))
    dg = result.loc[result["market_slug"] == "dg"].reset_index(drop=True)
    assert (dg.loc[:7, "correction"] == "per_40kg_to_100kg").all()
    assert (dg.loc[8:, "correction"] == "").all()


def test_month_repair_skips_correct_reports_when_units_switch_mid_month():
    others = [series(flat(7600.0, 30), market=f"m{i}", commodity="cotton", start="2016-11-01") for i in range(5)]
    switch = series([7750.0] * 5 + [3100.0] * 25, market="khanpur", commodity="cotton", start="2016-11-01")
    result = sanitize(pd.concat([*others, switch], ignore_index=True))
    k = result.loc[result["market_slug"] == "khanpur"].reset_index(drop=True)
    assert (k.loc[:4, "correction"] == "").all() and (k.loc[:4, "fqp"] == 7750.0).all()
    assert k.loc[5:, "fqp"].tolist() == pytest.approx([7750.0] * 25)


def punjab(commodity, prices_by_market, start="2025-01-01"):
    return pd.concat([series(p, market=m, commodity=commodity, start=start) for m, p in prices_by_market.items()], ignore_index=True)


def test_perishable_spike_shared_across_punjab_is_kept():
    # Tomato jumps 45% for one day at every market (e.g. rain cuts arrivals): a real move.
    markets = {}
    for k in range(6):
        prices = flat(6000.0 + 100 * k)
        prices[15] *= 1.45
        markets[f"m{k}"] = prices
    result = sanitize(punjab("tomato", markets))
    assert not result["needs_review"].any()
    assert result["correction"].eq("").all()


def test_perishable_spike_at_one_market_needs_a_much_larger_gap():
    markets = {f"m{k}": flat(6000.0 + 100 * k) for k in range(6)}
    markets["m0"][10] = 6000.0 * 1.45   # +45% at one market only: kept for a perishable
    markets["m0"][20] = 6000.0 * 1.9    # +90% at one market only: excluded
    result = sanitize(punjab("tomato", markets))
    m0 = result[result["market_slug"] == "m0"]
    assert not row(m0, "2025-01-11")["needs_review"]
    assert row(m0, "2025-01-21")["review_reason"] == "isolated_deviation"


def test_perishable_unit_slips_are_still_repaired():
    markets = {f"m{k}": flat(6000.0 + 100 * k) for k in range(6)}
    markets["m0"][15] = 600.0   # missing zero
    result = sanitize(punjab("onion", markets))
    fixed = row(result[result["market_slug"] == "m0"], "2025-01-16")
    assert fixed["correction"] == "decimal_x10" and fixed["fqp"] == pytest.approx(6000.0)
