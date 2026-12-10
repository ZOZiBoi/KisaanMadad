"""Confidence ratings: tested accuracy sets the level, today's cautions lower it."""
from kisaanmadad import confidence


def test_level_follows_tested_error():
    assert confidence.rate(4.0)["level"] == "high"
    assert confidence.rate(18.0)["level"] == "medium"
    assert confidence.rate(63.0)["level"] == "low"
    assert confidence.rate(None)["level"] == "low"


def test_score_is_tested_accuracy_and_ignores_cautions():
    clean = confidence.next_report(wape_pct=6.7, coverage=0.82, days_since_latest=1)
    stale = confidence.next_report(wape_pct=6.7, coverage=0.82, days_since_latest=20)
    assert clean["score"] == stale["score"] == 93
    assert clean["level"] == "high" and clean["cautions"] == []
    assert stale["level"] == "medium" and "20 days old" in stale["cautions"][0]


def test_each_caution_lowers_one_step_and_floors_at_low():
    rated = confidence.next_report(
        wape_pct=2.0, coverage=0.8, days_since_latest=30, unconfirmed_jump_pct=40.0,
        fell_back=True, typical_gap_days=14, width_pct=60, tested_width_pct=20,
    )
    assert rated["level"] == "low" and len(rated["cautions"]) == 5
    assert rated["tested_level"] == "high"


def test_wide_range_needs_to_clearly_exceed_testing():
    assert confidence.next_report(wape_pct=5, coverage=0.8, days_since_latest=0, width_pct=29, tested_width_pct=20)["cautions"] == []
    assert confidence.next_report(wape_pct=5, coverage=0.8, days_since_latest=0, width_pct=31, tested_width_pct=20)["cautions"]


def test_summary_is_plain_language():
    text = confidence.outlook_horizon(mae_pct=62.9, level=0.8)["summary"]
    assert text == "Past forecasts like this were off by about 63% on average. 8 in 10 actual prices fell inside the range."
