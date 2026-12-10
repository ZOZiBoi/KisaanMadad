"""Plain-language summaries and advice for the Mandi Prices dashboard.

Every sentence is built from fixed templates over data the API already serves (AMIS reports, the
forecasts, mandi locations, NASA POWER), so the same inputs always produce the same text and
nothing is claimed that the data does not show. Distances are straight-line from the user's
district centroid (or device location), not road distance.
"""
import math
from pathlib import Path

import numpy as np
import pandas as pd

# A mandi's latest report counts as a current price for comparisons only if it is this recent.
CURRENT_WITHIN_DAYS = 14
NEARBY_RADIUS_KM = 100
# Minimum price gap worth pointing out between nearby mandis.
NOTABLE_GAP_PCT = 2.0
# Within this many percentage points, a mandi's move counts as in line with Punjab.
IN_LINE_PP = 5.0
MIN_MANDIS_FOR_PUNJAB = 3


def load_locations(path):
    path = Path(path)
    if not path.is_file():
        return {}
    table = pd.read_csv(path).dropna(subset=["lat", "lon"])
    return {row.mandi_id: (float(row.lat), float(row.lon)) for row in table.itertuples()}


def haversine_km(lat1, lon1, lat2, lon2):
    phi1, phi2 = math.radians(lat1), math.radians(lat2)
    dphi, dlmb = math.radians(lat2 - lat1), math.radians(lon2 - lon1)
    a = math.sin(dphi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(dlmb / 2) ** 2
    return 6371.0 * 2 * math.asin(math.sqrt(a))


def rs(value):
    return f"Rs {value:,.0f}"


def signed_pct(value, digits=0):
    return f"{value:+.{digits}f}%"


def rs_range(low, high):
    return f"Rs {low:,.0f}–{high:,.0f}"


def rank_text(rank, count):
    if rank == 1:
        return f"Highest of {count} mandis"
    if rank == count:
        return f"Lowest of {count} mandis"
    return f"{ordinal(rank)} highest of {count} mandis"


def ordinal(n):
    suffix = "th" if 10 <= n % 100 <= 20 else {1: "st", 2: "nd", 3: "rd"}.get(n % 10, "th")
    return f"{n}{suffix}"


def _date_text(iso):
    return pd.Timestamp(iso).strftime("%-d %b")


LOCAL_MIN_MOVES = 10          # moves needed in the past year to describe a mandi's own behaviour
SEASON_MIN_YEARS = 5          # years needed to describe a mandi's own seasonal pattern
SEASON_WINDOW_DAYS = 10       # a past report counts for a date if it is this close


def _price_near(dates, prices, day, window=SEASON_WINDOW_DAYS):
    if len(dates) == 0:
        return None
    pos = np.searchsorted(dates, day)
    best = None
    for i in (pos - 1, pos):
        if 0 <= i < len(dates) and abs((dates[i] - day).astype(int)) <= window:
            if best is None or abs((dates[i] - day).astype(int)) < abs((dates[best] - day).astype(int)):
                best = i
    return None if best is None else float(prices[best])


def seasonal_history(series, months=6):
    """Past changes from this calendar date to `months` later, one per year, for one series."""
    dates = series["date"].to_numpy(dtype="datetime64[D]")
    prices = series["fqp_pkr_per_kg"].astype(float).to_numpy()
    latest = pd.Timestamp(series["date"].max())
    changes = []
    for back in range(1, 20):
        start = latest - pd.DateOffset(years=back)
        end = start + pd.DateOffset(months=months)
        if end > latest:
            continue
        a = _price_near(dates, prices, np.datetime64(start.date()))
        b = _price_near(dates, prices, np.datetime64(end.date()))
        if a and b:
            changes.append({"year": start.year, "change_pct": (b / a - 1) * 100})
    return changes


def mandi_facts(series, peer_series=(), months=6):
    """Facts specific to one mandi: momentum, year-on-year, its own move pattern over the past
    year, and what happened over the next `months` from this date in past years."""
    s = series.sort_values("date")
    dates = s["date"].to_numpy(dtype="datetime64[D]")
    prices = s["fqp_pkr_per_kg"].astype(float).to_numpy()
    latest_date = pd.Timestamp(dates[-1])
    facts = {}

    changed = np.flatnonzero(np.diff(prices) != 0)
    if len(changed):
        i = changed[-1] + 1
        facts["last_change"] = {
            "date": str(pd.Timestamp(dates[i]).date()),
            "change_pct": (prices[i] / prices[i - 1] - 1) * 100,
            "flat_days": int((latest_date - pd.Timestamp(dates[i])).days),
            "flat_reports": int(len(prices) - 1 - i),
        }
    year_ago = _price_near(dates, prices, np.datetime64((latest_date - pd.DateOffset(years=1)).date()))
    if year_ago:
        facts["year_on_year"] = {"price": year_ago * 40, "change_pct": (prices[-1] / year_ago - 1) * 100}

    recent = s.loc[s["date"] >= latest_date - pd.Timedelta(days=365)]
    gaps = recent["date"].diff().dt.days
    moves = np.log(recent["fqp_pkr_per_kg"].astype(float)).diff()[gaps <= 7].dropna()
    nonzero = moves[moves != 0].abs()
    if len(moves) >= 20 and len(nonzero) >= LOCAL_MIN_MOVES:
        facts["local_moves"] = {
            "unchanged_share": float((moves == 0).mean()),
            "move_80_pct": float(np.expm1(nonzero.quantile(0.8)) * 100),
            "moves": int(len(nonzero)),
            "reports": int(len(moves)),
        }

    own = seasonal_history(s, months)
    source, history = "mandi", own
    if len(own) < SEASON_MIN_YEARS:
        pooled = [h for peer in peer_series for h in seasonal_history(peer, months)]
        if pooled:
            by_year = pd.DataFrame(pooled).groupby("year")["change_pct"].median()
            source, history = "crop", [{"year": int(y), "change_pct": float(v)} for y, v in by_year.items()]
    if len(history) >= SEASON_MIN_YEARS:
        values = np.array([h["change_pct"] for h in history])
        facts["seasonal"] = {
            "source": source, "months": months, "years": len(values),
            "up_years": int((values > 0).sum()), "median_pct": float(np.median(values)),
            "low_pct": float(np.percentile(values, 10)), "high_pct": float(np.percentile(values, 90)),
            "first_year": int(min(h["year"] for h in history)), "last_year": int(max(h["year"] for h in history)),
        }
    return facts


def punjab_position(rows, mandi_id):
    """Median, range and rank among mandis with a current report (the selected one excluded from the median)."""
    current = [r for r in rows if r["current"]]
    others = [r["latest"]["price"] for r in current if r["mandi_id"] != mandi_id]
    if len(others) < MIN_MANDIS_FOR_PUNJAB:
        return None
    ordered = sorted(current, key=lambda r: r["latest"]["price"], reverse=True)
    selected = next((r for r in current if r["mandi_id"] == mandi_id), None)
    return {
        "median": float(np.median(others)),
        "count": len(current),
        "max": {"mandi_id": ordered[0]["mandi_id"], "name": ordered[0]["name"], "price": ordered[0]["latest"]["price"]},
        "min": {"mandi_id": ordered[-1]["mandi_id"], "name": ordered[-1]["name"], "price": ordered[-1]["latest"]["price"]},
        "rank": next((i + 1 for i, r in enumerate(ordered) if r["mandi_id"] == mandi_id), None) if selected else None,
        "vs_median_pct": (selected["latest"]["price"] / np.median(others) - 1) * 100 if selected else None,
    }


def build(commodity_label, selected, rows, history_summary, period_label, forecast, punjab_change_pct,
          recent_change_pct, origin_label, weather_context, uses_weather, facts=None, long_range=None):
    """Headline, outlook sentence, KPIs and insight cards for one mandi.

    `selected` and `rows` are snapshot rows (see prices.market_snapshot); `forecast` is the
    /forecasts response for the mandi or None when it has no forecast.
    """
    name = selected["name"]
    latest = selected["latest"]
    position = punjab_position(rows, selected["mandi_id"])
    s = history_summary or {}
    change = s.get("change_pct")

    # Headline: price, change over the period, and position in Punjab.
    parts = [f"{commodity_label} at {name}: {rs(latest['price'])} per 40 kg ({_date_text(latest['date'])})"]
    if change is not None:
        parts.append(f"{'up' if change >= 0 else 'down'} {abs(change):.0f}% over {period_label}")
    if position and position["vs_median_pct"] is not None:
        gap = position["vs_median_pct"]
        parts.append("level with the Punjab median" if abs(gap) < 0.5 else
                     f"{abs(gap):.0f}% {'above' if gap > 0 else 'below'} the Punjab median of {rs(position['median'])}")
    headline = parts[0] + (", " + " and ".join(parts[1:]) if len(parts) > 1 else "") + "."

    facts = facts or {}
    # Outlook: what to expect at the next report.
    outlook, kpi_outlook = None, {}
    if forecast is not None:
        movement = forecast.get("movement") or {}
        median = forecast["forecast"]["median"]
        local = facts.get("local_moves")
        # Prefer this mandi's own past year; fall back to the crop-wide 2026 test figures.
        if local:
            unchanged, move_pct = local["unchanged_share"], local["move_80_pct"]
            basis = f"at {name}, {unchanged * 100:.0f}% of market days in the past year kept the previous price"
            moves = f"when it does move, it usually stays within ±{move_pct:.1f}%"
        else:
            unchanged, move_pct = movement.get("unchanged_share"), movement.get("move_range_pct")
            basis = f"{unchanged * 100:.0f}% of {commodity_label.lower()} market days this year kept the previous price" if unchanged is not None else None
            moves = (f"if it moves, expect {rs_range(movement['move_lower'], movement['move_upper'])} (±{move_pct:.1f}%)"
                     if movement else None)
        if forecast["model"]["method"] == "cnn_lstm":
            now = forecast["latest"]["price"]
            next_change = (median / now - 1) * 100 if now else 0.0
            outlook = (f"Next market day: about {rs(median)} ({signed_pct(next_change)} from today), "
                       f"likely between {rs_range(forecast['forecast']['lower'], forecast['forecast']['upper'])}.")
            moves = None
        elif unchanged is not None and unchanged >= 0.5:
            outlook = f"Next market day: most likely unchanged at {rs(median)}; {basis}."
        elif unchanged is not None:
            outlook = (f"Next market day: a change is more likely than not; {basis}. "
                       f"Moves go both ways, so {rs(median)} is still the best single estimate.")
        if outlook and moves:
            outlook += f" {moves[0].upper() + moves[1:]}."
        kpi_outlook = {"unchanged_share": unchanged, "move_range_pct": move_pct, "local": bool(local)}


    insights = []

    # Nearest mandi and better prices nearby.
    located = [r for r in rows if r.get("distance_km") is not None and r["current"]]
    if origin_label and located:
        nearest = min(located, key=lambda r: r["distance_km"])
        if nearest["mandi_id"] == selected["mandi_id"]:
            insights.append({
                "kind": "nearest", "tone": "neutral", "title": f"{name} is your nearest mandi",
                "text": f"About {nearest['distance_km']:.0f} km from {origin_label} (straight line), "
                        f"among mandis that reported {commodity_label.lower()} in the last {CURRENT_WITHIN_DAYS} days.",
            })
        else:
            diff = (nearest["latest"]["price"] / latest["price"] - 1) * 100
            insights.append({
                "kind": "nearest", "tone": "neutral",
                "title": f"Nearest mandi: {nearest['name']} ({nearest['distance_km']:.0f} km)",
                "text": f"{rs(nearest['latest']['price'])} on {_date_text(nearest['latest']['date'])}, "
                        f"{abs(diff):.1f}% {'above' if diff >= 0 else 'below'} {name}. Tap to switch.",
                "mandi_id": nearest["mandi_id"],
            })
        nearby = [r for r in located if r["distance_km"] <= NEARBY_RADIUS_KM]
        if len(nearby) >= 2:
            best = max(nearby, key=lambda r: r["latest"]["price"])
            gap = (best["latest"]["price"] / nearest["latest"]["price"] - 1) * 100
            if best["mandi_id"] != nearest["mandi_id"] and gap >= NOTABLE_GAP_PCT:
                insights.append({
                    "kind": "nearby_gap", "tone": "positive",
                    "title": f"Higher price within {NEARBY_RADIUS_KM} km: {best['name']}",
                    "text": f"{rs(best['latest']['price'])} at {best['name']} ({best['distance_km']:.0f} km) is "
                            f"{rs(best['latest']['price'] - nearest['latest']['price'])} ({gap:.1f}%) above {nearest['name']}, "
                            f"your nearest. Weigh transport cost before acting on the gap.",
                    "mandi_id": best["mandi_id"],
                })
            else:
                insights.append({
                    "kind": "nearby_gap", "tone": "neutral",
                    "title": f"No better price within {NEARBY_RADIUS_KM} km",
                    "text": f"{nearest['name']} is within {NOTABLE_GAP_PCT:.0f}% of the highest price among "
                            f"{len(nearby)} mandis within {NEARBY_RADIUS_KM} km of {origin_label}.",
                })

    # Position in Punjab.
    if position and position["rank"]:
        insights.append({
            "kind": "position", "tone": "neutral",
            "title": rank_text(position["rank"], position["count"]),
            "text": f"Current prices across Punjab range from {rs(position['min']['price'])} ({position['min']['name']}) "
                    f"to {rs(position['max']['price'])} ({position['max']['name']}).",
        })

    # Trend, and whether it is local or province-wide.
    if change is not None:
        text = f"From {rs(s['start']['price'])} on {_date_text(s['start']['date'])}."
        if recent_change_pct is not None:
            text += f" Last 30 days: {signed_pct(recent_change_pct, 1)}."
        if punjab_change_pct is not None:
            gap = change - punjab_change_pct
            relation = ("in line with" if abs(gap) < IN_LINE_PP else "ahead of" if gap > 0 else "behind")
            text += (f" The median mandi in Punjab moved {signed_pct(punjab_change_pct)} over the same period, "
                     f"so {name} is {relation} the province.")
        insights.append({
            "kind": "trend", "tone": "neutral",
            "title": f"{'Up' if change >= 0 else 'Down'} {abs(change):.0f}% over {period_label}", "text": text,
        })

    # Momentum and year-on-year.
    last = facts.get("last_change")
    yoy = facts.get("year_on_year")
    if last or yoy:
        parts = []
        if last:
            if last["flat_reports"] >= 3:
                parts.append(f"Unchanged for {last['flat_days']} days ({last['flat_reports']} reports) since a "
                             f"{signed_pct(last['change_pct'], 1)} move on {_date_text(last['date'])}.")
            else:
                parts.append(f"Last moved {signed_pct(last['change_pct'], 1)} on {_date_text(last['date'])}.")
        if yoy:
            parts.append(f"A year ago it was {rs(yoy['price'])}, so it is {signed_pct(yoy['change_pct'])} year on year.")
        title = (f"Flat for {last['flat_days']} days" if last and last["flat_reports"] >= 3
                 else f"{'Up' if yoy and yoy['change_pct'] >= 0 else 'Down'} {abs(yoy['change_pct']):.0f}% on last year" if yoy
                 else "Recent movement")
        insights.append({"kind": "momentum", "tone": "neutral", "title": title, "text": " ".join(parts)})

    # What usually happens from this time of year.
    season = facts.get("seasonal")
    if season:
        where = name if season["source"] == "mandi" else f"{commodity_label.lower()} mandis"
        insights.append({
            "kind": "season", "tone": "neutral",
            "title": f"Next {season['months']} months, in past years",
            "text": f"From this date, {where} rose over the following {season['months']} months in "
                    f"{season['up_years']} of {season['years']} years ({season['first_year']}–{season['last_year']}); "
                    f"median {signed_pct(season['median_pct'])}, most years between {signed_pct(season['low_pct'])} "
                    f"and {signed_pct(season['high_pct'])}.",
        })

    # Six months ahead.
    if long_range:
        six = next((h for h in long_range["horizons"] if h["horizon"] == "6m"), None)
        if six:
            text = (f"Expect about {rs(six['median'])} by {_date_text(six['target_date'])} "
                    f"({signed_pct(six['median_change_pct'])}), most likely between {rs_range(six['lower'], six['upper'])}.")
            trust = six.get("confidence") or {}
            if trust.get("typical_error_pct") is not None:
                text += (f" {trust['label']}: 6-month forecasts like this were off by about "
                         f"{trust['typical_error_pct']:.0f}% on average.")
            tone = "warning" if trust.get("level") == "low" else "neutral"
            insights.append({"kind": "long_range", "tone": tone, "title": "In 6 months", "text": text})

    # Data caveats.
    caveats = []
    if s.get("days_since_latest", 0) > 2:
        caveats.append(f"the latest price is {s['days_since_latest']} days old")
    if s.get("report_count") is not None and s.get("window_days") and s["report_count"] < s["window_days"] / 4:
        caveats.append(f"prices on only {s['report_count']} of {s['window_days']} days")
    gap = s.get("longest_gap")
    if gap and gap["days"] > 14:
        caveats.append(f"no prices for {gap['days']} days ({_date_text(gap['from'])}–{_date_text(gap['to'])})")
    if forecast is not None and any(w["code"] == "LATEST_UNCONFIRMED" for w in forecast.get("warnings", [])):
        caveats.append("the latest price jumped and is not yet confirmed")
    if caveats:
        insights.append({
            "kind": "data", "tone": "warning", "title": "Read with care",
            "text": ("; ".join(caveats)).capitalize() + ".",
        })

    # Weather context.
    if weather_context:
        w = weather_context
        rain_gap = (w["rain_mm"] / w["rain_normal_mm"] - 1) * 100 if w["rain_normal_mm"] >= 1 else None
        # Percentages of small totals mislead (15 vs 11 mm is "+35%"), so dry spells use millimetres.
        rain = (f"{abs(rain_gap):.0f}% {'more' if rain_gap > 0 else 'less'} rain than normal"
                if rain_gap is not None and w["rain_normal_mm"] >= 30
                else f"{w['rain_mm']:.0f} mm of rain (normal {w['rain_normal_mm']:.0f} mm)")
        temp_gap = w["mean_temp_c"] - w["mean_temp_normal_c"]
        deficit = (long_range or {}).get("climate", {}).get("deficit_90")
        area = "across Punjab" if commodity_label.lower() in ("tomato", "onion") else f"in {commodity_label.split(' (')[0].lower()}-growing districts"
        insights.append({
            "kind": "weather", "tone": "neutral",
            "title": f"Weather {area}",
            "text": f"Last 30 days: {rain} and {abs(temp_gap):.1f}°C {'warmer' if temp_gap >= 0 else 'cooler'} than usual."
                    + (f" Crops there need {abs(deficit):.1f} mm/day {'more' if deficit > 0 else 'less'} irrigation than usual."
                       if deficit is not None and abs(deficit) >= 0.1 else ""),
        })

    return {
        "headline": headline,
        "outlook": outlook,
        "kpis": {
            "latest_price": latest["price"],
            "latest_date": latest["date"],
            "change_pct": change,
            "change_since": (s.get("start") or {}).get("date"),
            "vs_punjab_pct": position["vs_median_pct"] if position else None,
            "rank": position["rank"] if position else None,
            "rank_of": position["count"] if position else None,
            "distance_km": selected.get("distance_km"),
            **kpi_outlook,
        },
        "punjab": position,
        "insights": insights,
    }
