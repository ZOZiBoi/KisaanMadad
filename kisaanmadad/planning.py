"""Price alerts and notifications, the expense tracker, and district climate normals.

Alerts are evaluated on the server against the same cleaned AMIS history the app shows:

- rise / fall: the latest report against the report nearest 30 days earlier (it must be 20-45 days
  earlier), triggered when the change reaches the rule's threshold;
- anomaly: the latest report fell outside the 80% range forecast from the reports before it.

Each rule fires at most once per report date. Rules are evaluated whenever the app asks for its
notifications and after every price-data refresh.
"""
from datetime import date, datetime, timezone
import logging

import numpy as np
import pandas as pd
from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, Field
from sqlalchemy import select
from sqlalchemy.orm import Session

from . import weather
from .auth import current_user
from .db import AlertRule, Expense, Notification, Policymaker, SessionLocal, get_session
from .errors import ApiError
from .forecasting import forecast_next_observation
from .prices import COMMODITIES, KG_PER_MAUND, _store, forecast_availability, mandi_name

log = logging.getLogger("kisaanmadad.planning")
router = APIRouter()

ALERT_KINDS = ("rise", "fall", "anomaly")
CHANGE_WINDOW_DAYS = 30
EARLIEST_REFERENCE_DAYS = 45
LATEST_REFERENCE_DAYS = 20
EXPENSE_CATEGORIES = ("seed", "fertilizer", "pesticide", "irrigation", "labour", "transport", "arthi", "machinery")
# Season months for climate normals: Rabi is sown Oct-Dec and harvested Apr-May; Kharif runs May-Oct.
SEASON_MONTHS = {"rabi": (11, 12, 1, 2, 3, 4), "kharif": (5, 6, 7, 8, 9, 10)}
NORMAL_YEARS = (1991, 2020)  # WMO standard climate normal


def _rs(value):
    return f"Rs {value:,.0f}"


def _day(value):
    return pd.Timestamp(value).strftime("%-d %b")


# ---------------------------------------------------------------------------------------------
# Alert evaluation
# ---------------------------------------------------------------------------------------------

def check_rule(store, rule):
    """Return (report_date, title, body) when `rule` is triggered by the latest report, else None."""
    meta = COMMODITIES.get(rule.commodity)
    series = store.series.get((rule.mandi_id, meta["amis_slug"])) if meta else None
    if series is None or len(series) < 2:
        return None
    label = meta["label"].split(" (")[0]
    latest = series.iloc[-1]
    price = float(latest["fqp_pkr_per_kg"]) * KG_PER_MAUND
    when = pd.Timestamp(latest["date"])
    if rule.kind in ("rise", "fall"):
        window = series.loc[
            (series["date"] <= when - pd.Timedelta(days=LATEST_REFERENCE_DAYS))
            & (series["date"] >= when - pd.Timedelta(days=EARLIEST_REFERENCE_DAYS))
        ]
        if window.empty:
            return None
        target = when - pd.Timedelta(days=CHANGE_WINDOW_DAYS)
        before = window.iloc[int(np.argmin(np.abs((window["date"] - target).dt.days.to_numpy())))]
        before_price = float(before["fqp_pkr_per_kg"]) * KG_PER_MAUND
        change = (price / before_price - 1) * 100
        hit = change >= rule.threshold_pct if rule.kind == "rise" else change <= -rule.threshold_pct
        if not hit:
            return None
        verb = "up" if change > 0 else "down"
        return (when.date(), f"{label} {verb} {abs(change):.0f}% at {rule.mandi_name}",
                f"{_rs(price)} per 40 kg on {_day(when)}, from {_rs(before_price)} on {_day(before['date'])}. "
                f"Your alert: a {'rise' if rule.kind == 'rise' else 'fall'} of {rule.threshold_pct:.0f}% or more within 30 days.")
    prior = series.iloc[:-1]
    if not forecast_availability(prior)["forecast_available"]:
        return None
    try:
        forecast = forecast_next_observation(store.bundle, prior, rule.mandi_id, meta["amis_slug"], store.context())
    except ValueError:
        return None
    lower = forecast["prediction_interval"]["lower_pkr_per_kg"] * KG_PER_MAUND
    upper = forecast["prediction_interval"]["upper_pkr_per_kg"] * KG_PER_MAUND
    if lower <= price <= upper:
        return None
    side = "above" if price > upper else "below"
    return (when.date(), f"Unusual {label.lower()} price at {rule.mandi_name}",
            f"{_rs(price)} per 40 kg on {_day(when)} is {side} the expected range of "
            f"{_rs(lower)}-{_rs(upper)}. Check it against nearby mandis before acting.")


def evaluate(store, session, policymaker_id=None):
    """Create notifications for every triggered enabled rule (once per rule and report date)."""
    query = select(AlertRule).where(AlertRule.enabled.is_(True))
    if policymaker_id is not None:
        query = query.where(AlertRule.policymaker_id == policymaker_id)
    count = 0
    for rule in session.scalars(query):
        try:
            result = check_rule(store, rule)
        except Exception:
            log.exception("Alert rule %s failed", rule.rule_id)
            continue
        if result is None:
            continue
        report_date, title, body = result
        # Rule ids can be reused after a delete, so the key also carries the rule's creation time.
        created = rule.created_at.replace(tzinfo=None).isoformat(timespec="microseconds")
        key = f"{rule.rule_id}@{created}:{report_date.isoformat()}"
        exists = session.scalar(select(Notification.notification_id).where(
            Notification.policymaker_id == rule.policymaker_id, Notification.dedupe_key == key))
        if exists:
            continue
        session.add(Notification(
            policymaker_id=rule.policymaker_id, rule_id=rule.rule_id, kind=rule.kind, commodity=rule.commodity,
            mandi_id=rule.mandi_id, title=title, body=body, report_date=report_date, dedupe_key=key,
        ))
        count += 1
    session.commit()
    return count


def evaluate_all(store):
    """Evaluate every user's rules; called after each price-data refresh."""
    with SessionLocal() as session:
        created = evaluate(store, session)
    log.info("Alert evaluation created %d notifications", created)
    return created


# ---------------------------------------------------------------------------------------------
# Alert rules and notifications
# ---------------------------------------------------------------------------------------------

class RuleIn(BaseModel):
    commodity: str
    mandi_id: str
    kind: str
    threshold_pct: float = Field(10.0, ge=1, le=100)
    enabled: bool = True


class RulePatch(BaseModel):
    enabled: bool | None = None
    threshold_pct: float | None = Field(None, ge=1, le=100)


def _rule_out(rule):
    return {
        "rule_id": rule.rule_id, "commodity": rule.commodity, "mandi_id": rule.mandi_id,
        "mandi_name": rule.mandi_name, "kind": rule.kind, "threshold_pct": rule.threshold_pct,
        "enabled": rule.enabled,
    }


def _own_rule(session, user, rule_id):
    rule = session.get(AlertRule, rule_id)
    if rule is None or rule.policymaker_id != user.policymaker_id:
        raise ApiError(404, "RULE_NOT_FOUND", "No such alert rule")
    return rule


@router.get("/alerts/rules")
def list_rules(user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    rules = session.scalars(select(AlertRule).where(AlertRule.policymaker_id == user.policymaker_id)
                            .order_by(AlertRule.rule_id))
    return [_rule_out(r) for r in rules]


@router.post("/alerts/rules", status_code=201)
def create_rule(body: RuleIn, request: Request, user: Policymaker = Depends(current_user),
                session: Session = Depends(get_session)):
    store = _store(request)
    if body.kind not in ALERT_KINDS:
        raise ApiError(422, "KIND_INVALID", f"kind must be one of {', '.join(ALERT_KINDS)}")
    meta, series = store.resolve(body.commodity, body.mandi_id)
    rule = AlertRule(
        policymaker_id=user.policymaker_id, commodity=body.commodity, mandi_id=body.mandi_id,
        mandi_name=mandi_name(body.mandi_id, series["market"].iloc[-1]), kind=body.kind,
        threshold_pct=body.threshold_pct, enabled=body.enabled,
    )
    session.add(rule)
    session.commit()
    evaluate(store, session, user.policymaker_id)
    return _rule_out(rule)


@router.patch("/alerts/rules/{rule_id}")
def update_rule(rule_id: int, body: RulePatch, user: Policymaker = Depends(current_user),
                session: Session = Depends(get_session)):
    rule = _own_rule(session, user, rule_id)
    if body.enabled is not None:
        rule.enabled = body.enabled
    if body.threshold_pct is not None:
        rule.threshold_pct = body.threshold_pct
    session.commit()
    return _rule_out(rule)


@router.delete("/alerts/rules/{rule_id}", status_code=204)
def delete_rule(rule_id: int, user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    session.delete(_own_rule(session, user, rule_id))
    session.commit()


@router.get("/notifications")
def list_notifications(request: Request, limit: int = Query(30, ge=1, le=100),
                       user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    """Triggered alerts, newest first. Rules are evaluated against the latest data first."""
    evaluate(_store(request), session, user.policymaker_id)
    rows = session.scalars(select(Notification).where(Notification.policymaker_id == user.policymaker_id)
                           .order_by(Notification.created_at.desc(), Notification.notification_id.desc()).limit(limit))
    items = [{
        "notification_id": n.notification_id, "rule_id": n.rule_id, "kind": n.kind, "commodity": n.commodity,
        "mandi_id": n.mandi_id, "title": n.title, "body": n.body, "report_date": n.report_date.isoformat(),
        "created_at": n.created_at.replace(tzinfo=n.created_at.tzinfo or timezone.utc).isoformat(timespec="seconds"),
        "read": n.read,
    } for n in rows]
    unread = sum(1 for n in session.scalars(select(Notification.read).where(
        Notification.policymaker_id == user.policymaker_id)) if not n)
    return {"items": items, "unread_count": unread}


class ReadIn(BaseModel):
    ids: list[int] | None = None  # None marks everything read


@router.post("/notifications/read")
def mark_read(body: ReadIn, user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    query = select(Notification).where(Notification.policymaker_id == user.policymaker_id, Notification.read.is_(False))
    if body.ids is not None:
        query = query.where(Notification.notification_id.in_(body.ids))
    count = 0
    for n in session.scalars(query):
        n.read = True
        count += 1
    session.commit()
    return {"marked": count}


# ---------------------------------------------------------------------------------------------
# Expense tracker
# ---------------------------------------------------------------------------------------------

class ExpenseIn(BaseModel):
    category: str
    amount_pkr: float = Field(gt=0, le=1e11)
    note: str = Field("", max_length=200)
    spent_on: date | None = None


def _expense_out(e):
    return {"expense_id": e.expense_id, "category": e.category, "amount_pkr": e.amount_pkr,
            "note": e.note, "spent_on": e.spent_on.isoformat()}


@router.get("/finance/expenses")
def list_expenses(user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    rows = session.scalars(select(Expense).where(Expense.policymaker_id == user.policymaker_id)
                           .order_by(Expense.spent_on.desc(), Expense.expense_id.desc()))
    return [_expense_out(e) for e in rows]


@router.post("/finance/expenses", status_code=201)
def add_expense(body: ExpenseIn, user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    if body.category not in EXPENSE_CATEGORIES:
        raise ApiError(422, "CATEGORY_INVALID", f"category must be one of {', '.join(EXPENSE_CATEGORIES)}")
    expense = Expense(policymaker_id=user.policymaker_id, category=body.category, amount_pkr=body.amount_pkr,
                      note=body.note.strip() or body.category.capitalize(),
                      spent_on=body.spent_on or datetime.now(timezone.utc).date())
    session.add(expense)
    session.commit()
    return _expense_out(expense)


@router.delete("/finance/expenses/{expense_id}", status_code=204)
def delete_expense(expense_id: int, user: Policymaker = Depends(current_user), session: Session = Depends(get_session)):
    expense = session.get(Expense, expense_id)
    if expense is None or expense.policymaker_id != user.policymaker_id:
        raise ApiError(404, "EXPENSE_NOT_FOUND", "No such expense")
    session.delete(expense)
    session.commit()


# ---------------------------------------------------------------------------------------------
# District climate normals (crop advisor)
# ---------------------------------------------------------------------------------------------

def season_normals(weather_table, district):
    """Mean temperature (deg C) and mean seasonal rain total (mm) per season, NASA POWER 1991-2020."""
    daily = weather_table.loc[weather_table["district"] == district].copy()
    daily["date"] = pd.to_datetime(daily["date"])
    daily = daily.loc[daily["date"].dt.year.between(*NORMAL_YEARS)]
    out = {}
    for season, months in SEASON_MONTHS.items():
        part = daily.loc[daily["date"].dt.month.isin(months)].copy()
        # A Rabi season spans two calendar years; label it by the year it ends in.
        part["season_year"] = part["date"].dt.year + ((season == "rabi") & (part["date"].dt.month >= 11)).astype(int)
        totals = part.groupby("season_year")["PRECTOTCORR"].agg(["sum", "count"])
        totals = totals.loc[totals["count"] >= 0.9 * len(months) * 30]
        out[season] = {
            "mean_temp_c": round(float(part["T2M"].mean()), 1),
            "rain_mm": round(float(totals["sum"].mean()), 0),
            "years": int(len(totals)),
        }
    return out


@router.get("/reference/district-climate")
def district_climate(request: Request, district_id: str):
    store = _store(request)
    if district_id not in weather.DISTRICT_POINTS:
        raise ApiError(404, "UNKNOWN_DISTRICT", f"Unknown district '{district_id}'",
                       {"supported": list(weather.DISTRICT_POINTS)})
    if store.weather is None:
        raise ApiError(503, "WEATHER_UNAVAILABLE", "NASA POWER table not loaded")
    key = ("climate", district_id)
    cache = store.__dict__.setdefault("_climate_cache", {})
    if key not in cache:
        cache[key] = season_normals(store.weather, district_id)
    return {"district_id": district_id, "normal": f"{NORMAL_YEARS[0]}-{NORMAL_YEARS[1]}",
            "source": "NASA POWER", **cache[key]}
