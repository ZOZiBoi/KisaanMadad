"""How far to trust a forecast, in one word and one sentence.

Every rating starts from what the forecast's own method achieved on data it never saw: the
typical error (WAPE for the next report, mean absolute % error for the months-ahead outlook) and
how often the actual price landed inside the shown range. That fixes a starting level:

    typical error <= 10%  -> high
    typical error <= 25%  -> medium
    otherwise             -> low

Conditions today that testing did not cover (an old latest report, an unconfirmed jump, sparse
reporting, a range much wider than usual, a fallback method) each lower the level by one step,
and are listed as cautions so the user can see why. The score (0-100) is the tested accuracy,
100 minus the typical error, so it never moves with today's conditions; only the level does.
"""
import math

LEVELS = ("low", "medium", "high")
LABELS = {"high": "High confidence", "medium": "Medium confidence", "low": "Low confidence"}
HIGH_MAX_ERROR_PCT = 10.0
MEDIUM_MAX_ERROR_PCT = 25.0

# Next market day
OLD_REPORT_DAYS = 7          # the model reads the latest reports; older than this, the market may have moved
IRREGULAR_GAP_DAYS = 7       # median gap between reports over the last 90 days
WIDE_RANGE_FACTOR = 1.5      # this range vs the average range width in testing

# Months ahead
OLD_ORIGIN_DAYS = 30


def _level_from_error(error_pct):
    if error_pct is None or not math.isfinite(error_pct):
        return "low"
    if error_pct <= HIGH_MAX_ERROR_PCT:
        return "high"
    if error_pct <= MEDIUM_MAX_ERROR_PCT:
        return "medium"
    return "low"


def _pct_text(value):
    return f"{value:.0f}%" if value >= 9.5 else f"{value:.1f}%".replace(".0%", "%")


def _in_ten(share):
    return max(0, min(10, round(share * 10)))


def rate(typical_error_pct, hit_rate=None, cautions=()):
    """Combine tested accuracy with today's cautions into a level, a score and plain sentences."""
    base = _level_from_error(typical_error_pct)
    level = LEVELS[max(0, LEVELS.index(base) - len(cautions))]
    score = None if typical_error_pct is None else int(round(max(0.0, min(100.0, 100.0 - typical_error_pct))))
    parts = []
    if typical_error_pct is not None:
        parts.append(f"Past forecasts like this were off by about {_pct_text(typical_error_pct)} on average")
    if hit_rate is not None:
        parts.append(f"{_in_ten(hit_rate)} in 10 actual prices fell inside the range")
    summary = (". ".join(parts) + ".") if parts else "Not enough tested forecasts to judge accuracy."
    return {
        "level": level,
        "label": LABELS[level],
        "score": score,
        "tested_level": base,
        "typical_error_pct": None if typical_error_pct is None else round(float(typical_error_pct), 1),
        "hit_rate": None if hit_rate is None else round(float(hit_rate), 3),
        "summary": summary,
        "cautions": list(cautions),
    }


def next_report(*, wape_pct, coverage, days_since_latest, unconfirmed_jump_pct=None, fell_back=False,
                typical_gap_days=None, width_pct=None, tested_width_pct=None):
    """Confidence in the next-market-day forecast for one mandi."""
    cautions = []
    if fell_back:
        cautions.append("The usual forecast could not run for this mandi, so it shows the last price.")
    if days_since_latest is not None and days_since_latest > OLD_REPORT_DAYS:
        cautions.append(f"The latest report is {days_since_latest} days old; prices may have moved since.")
    if unconfirmed_jump_pct is not None:
        cautions.append(f"The latest report jumped {unconfirmed_jump_pct:+.0f}% and is not yet confirmed.")
    if typical_gap_days is not None and typical_gap_days > IRREGULAR_GAP_DAYS:
        cautions.append(f"This mandi reports only every {typical_gap_days:.0f} days or so.")
    if width_pct and tested_width_pct and width_pct > WIDE_RANGE_FACTOR * tested_width_pct:
        cautions.append("Prices here are swinging more than usual, so the likely range is wider.")
    return rate(wape_pct, coverage, cautions)


def outlook_horizon(*, mae_pct, level, origin_age_days=None):
    """Confidence in one months-ahead horizon. The range is calibrated to `level` on the backtest."""
    cautions = []
    if origin_age_days is not None and origin_age_days > OLD_ORIGIN_DAYS:
        cautions.append(f"Starts from a report {origin_age_days} days old.")
    return rate(mae_pct, level, cautions)
