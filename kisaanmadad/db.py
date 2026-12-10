"""SQLAlchemy models and session handling for users and authentication state.

SQLite is the development default; point ``KISAANMADAD_DATABASE_URL`` at PostgreSQL for deployment.
"""
from datetime import date, datetime, timezone
import uuid

from sqlalchemy import Boolean, Date, DateTime, Float, ForeignKey, Integer, String, UniqueConstraint, create_engine
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, sessionmaker

from .config import settings


def utcnow():
    return datetime.now(timezone.utc)


class Base(DeclarativeBase):
    pass


class Policymaker(Base):
    __tablename__ = "policymaker"

    policymaker_id: Mapped[str] = mapped_column(String(36), primary_key=True, default=lambda: str(uuid.uuid4()))
    email: Mapped[str] = mapped_column(String(254), unique=True, index=True)
    name: Mapped[str | None] = mapped_column(String(120))
    designation: Mapped[str | None] = mapped_column(String(100))
    department: Mapped[str | None] = mapped_column(String(150))
    district_id: Mapped[str | None] = mapped_column(String(64))
    jurisdiction_ha: Mapped[float | None] = mapped_column(Float)
    pref_language: Mapped[str] = mapped_column(String(2), default="en")
    share_location: Mapped[bool] = mapped_column(Boolean, default=False)
    location_lat: Mapped[float | None] = mapped_column(Float)
    location_long: Mapped[float | None] = mapped_column(Float)
    consent_accepted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)


class OtpRequest(Base):
    __tablename__ = "otp_request"

    request_id: Mapped[str] = mapped_column(String(64), primary_key=True)
    email: Mapped[str] = mapped_column(String(254), index=True)
    code_hash: Mapped[str] = mapped_column(String(64))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, index=True)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    attempts: Mapped[int] = mapped_column(Integer, default=0)
    consumed: Mapped[bool] = mapped_column(Boolean, default=False)
    requester_ip: Mapped[str | None] = mapped_column(String(64))


class RefreshToken(Base):
    __tablename__ = "refresh_token"

    token_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    policymaker_id: Mapped[str] = mapped_column(ForeignKey("policymaker.policymaker_id"), index=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    revoked: Mapped[bool] = mapped_column(Boolean, default=False)


class AlertRule(Base):
    """A policymaker's price alert: rise or fall over 30 days, or an out-of-range report."""
    __tablename__ = "alert_rule"

    rule_id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    policymaker_id: Mapped[str] = mapped_column(ForeignKey("policymaker.policymaker_id"), index=True)
    commodity: Mapped[str] = mapped_column(String(32))
    mandi_id: Mapped[str] = mapped_column(String(64))
    mandi_name: Mapped[str] = mapped_column(String(100))
    kind: Mapped[str] = mapped_column(String(16))  # rise | fall | anomaly
    threshold_pct: Mapped[float] = mapped_column(Float, default=10.0)
    enabled: Mapped[bool] = mapped_column(Boolean, default=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)


class Notification(Base):
    """One triggered alert. `dedupe_key` (rule and report date) stops the same report firing twice."""
    __tablename__ = "notification"
    __table_args__ = (UniqueConstraint("policymaker_id", "dedupe_key"),)

    notification_id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    policymaker_id: Mapped[str] = mapped_column(ForeignKey("policymaker.policymaker_id"), index=True)
    rule_id: Mapped[int | None] = mapped_column(Integer)
    kind: Mapped[str] = mapped_column(String(16))
    commodity: Mapped[str] = mapped_column(String(32))
    mandi_id: Mapped[str] = mapped_column(String(64))
    title: Mapped[str] = mapped_column(String(160))
    body: Mapped[str] = mapped_column(String(500))
    report_date: Mapped[date] = mapped_column(Date)
    dedupe_key: Mapped[str] = mapped_column(String(120))
    read: Mapped[bool] = mapped_column(Boolean, default=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, index=True)


class Expense(Base):
    """An expense entry in the financial planner's tracker."""
    __tablename__ = "expense"

    expense_id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    policymaker_id: Mapped[str] = mapped_column(ForeignKey("policymaker.policymaker_id"), index=True)
    category: Mapped[str] = mapped_column(String(32))
    amount_pkr: Mapped[float] = mapped_column(Float)
    note: Mapped[str] = mapped_column(String(200))
    spent_on: Mapped[date] = mapped_column(Date)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow)


_connect_args = {"check_same_thread": False} if settings.database_url.startswith("sqlite") else {}
engine = create_engine(settings.database_url, connect_args=_connect_args)
SessionLocal = sessionmaker(bind=engine, expire_on_commit=False)


def init_db():
    Base.metadata.create_all(engine)


def get_session():
    """FastAPI dependency yielding one session per request."""
    with SessionLocal() as session:
        yield session


def as_utc(value):
    """SQLite drops tzinfo on read; treat stored naive datetimes as UTC."""
    return value if value is None or value.tzinfo else value.replace(tzinfo=timezone.utc)
